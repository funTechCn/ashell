package com.ashell.sftp

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import com.ashell.BuildConfig
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ashell.data.SftpEntry
import com.ashell.data.SshSession
import com.ashell.data.TextFileTools
import com.ashell.data.SessionHistoryStore
import com.ashell.data.VaultStore
import com.ashell.ssh.KnownHostsStore
import com.ashell.ssh.SshSessionFactory
import com.ashell.ssh.SessionHistorySync
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

data class SftpUiState(
    val session: SshSession? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val path: String = "/",
    val home: String = "/",
    val entries: List<SftpEntry> = emptyList(),
    val error: String? = null,
    val message: String? = null,
    val hostKeyPrompt: String? = null,
    val pickMode: Boolean = false,
    val candidatePaths: List<String> = emptyList(),
    val historyNotice: String? = null
)

class SftpViewModel(application: Application) : AndroidViewModel(application) {
    private val store = VaultStore(application)
    private val knownHosts = KnownHostsStore(application)
    private val historyStore = SessionHistoryStore(application)
    private val _state = MutableStateFlow(SftpUiState())
    val state: StateFlow<SftpUiState> = _state.asStateFlow()

    @Volatile private var client: SftpClient? = null
    private var startedId: String? = null
    private var pendingHostKey: CompletableDeferred<Boolean>? = null

    var onPickPath: ((String) -> Unit)? = null
    var onScriptContent: ((String) -> Unit)? = null

    fun start(sessionId: String, initialPath: String?, pickMode: Boolean) {
        if (startedId == sessionId) return
        startedId = sessionId
        _state.update { it.copy(pickMode = pickMode, loading = true) }
        viewModelScope.launch {
            val session = withContext(Dispatchers.IO) {
                store.load()?.sessions?.firstOrNull { it.id == sessionId }
            }
            if (session == null) {
                _state.update {
                    it.copy(loading = false, error = "找不到这个 SSH 会话，可能已被删除或重新导入。")
                }
                return@launch
            }
            _state.update { it.copy(session = session, loading = false) }
            withContext(SftpDispatchers.sftp) {
                val failure = runCatching {
                    ensureClient()
                    val target = initialPath?.takeIf { it.isNotBlank() }
                    runCatching { navigateInternal(target ?: ".") }.onFailure {
                        navigateInternal(".")
                    }
                    val candidates = SftpSyncRunner(knownHosts).findCandidates(client!!)
                    _state.update { it.copy(candidatePaths = candidates) }
                }.exceptionOrNull()
                if (failure != null) {
                    _state.update { it.copy(error = friendlyError(failure)) }
                    if (BuildConfig.DEBUG) Log.e("AshellSftp", "SFTP init failed", failure)
                }
            }
        }
    }

    fun navigate(path: String) = runBusy {
        ensureClient()
        navigateInternal(path)
    }

    fun up() = runBusy {
        val current = _state.value.path
        navigateInternal(SftpPaths.parent(current))
    }

    fun reload() = runBusy {
        closeClient()
        ensureClient()
        navigateInternal(_state.value.path)
    }

    fun download(entry: SftpEntry) = runBusy {
        ensureClient()
        val data = client!!.readFile(entry.path)
        val saved = DownloadSaver.save(getApplication(), entry.name, data)
        _state.update { it.copy(message = "已下载 ${entry.name} → $saved") }
    }

    fun upload(uri: Uri) = runBusy {
        ensureClient()
        val name = queryName(uri) ?: "upload_${System.currentTimeMillis()}"
        val bytes = readUri(uri)
        val target = SftpPaths.joinRemote(_state.value.path, name)
        client!!.writeFile(target, bytes)
        navigateInternal(_state.value.path)
        _state.update { it.copy(message = "已上传 $target（${formatBytes(bytes.size.toLong())}）") }
    }

    fun delete(entry: SftpEntry) = runBusy {
        ensureClient()
        client!!.delete(entry.path)
        navigateInternal(_state.value.path)
        _state.update { it.copy(message = "已删除 ${entry.name}") }
    }

    fun rename(entry: SftpEntry, newName: String) = runBusy {
        ensureClient()
        val target = SftpPaths.joinRemote(SftpPaths.parent(entry.path), newName)
        client!!.rename(entry.path, target)
        navigateInternal(_state.value.path)
        _state.update { it.copy(message = "已重命名为 $newName") }
    }

    fun mkdir(name: String) = runBusy {
        ensureClient()
        val target = SftpPaths.joinRemote(_state.value.path, name)
        client!!.mkdir(target)
        navigateInternal(_state.value.path)
        _state.update { it.copy(message = "已创建目录 $name") }
    }

    fun syncHistory() {
        val session = _state.value.session ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = SessionHistorySync.sync(session, knownHosts, historyStore) { message ->
                val deferred = CompletableDeferred<Boolean>()
                pendingHostKey?.complete(false)
                pendingHostKey = deferred
                _state.update { it.copy(hostKeyPrompt = message) }
                runBlocking { deferred.await() }
            }
            _state.update {
                it.copy(
                    busy = false,
                    message = result.fold(
                        onSuccess = { count ->
                            if (count > 0) "已合并 $count 条远端命令到当前会话历史" else "远端没有可合并的 history 命令"
                        },
                        onFailure = { e -> "同步 history 失败：${e.message ?: "未知错误"}" }
                    )
                )
            }
        }
    }

    fun pick(path: String) {
        onPickPath?.invoke(path)
    }

    fun readText(entry: SftpEntry, onResult: (Result<String>) -> Unit) {
        viewModelScope.launch {
            val result = withContext(SftpDispatchers.sftp) {
                runCatching {
                    ensureClient()
                    val bytes = client!!.readFile(entry.path)
                    TextFileTools.decode(bytes)
                        ?: error("这不是可编辑的 UTF-8 文本文件（可能包含二进制内容或超过 2 MB）。")
                }
            }
            onResult(result)
        }
    }

    fun writeText(entry: SftpEntry, text: String, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch {
            val result = withContext(SftpDispatchers.sftp) {
                runCatching {
                    ensureClient()
                    client!!.writeFile(entry.path, text.toByteArray(Charsets.UTF_8))
                }
            }
            if (result.isSuccess) {
                runBusy {
                    navigateInternal(_state.value.path)
                }
            }
            onResult(result)
        }
    }

    fun sendScriptToTerminal(entry: SftpEntry) {
        readText(entry) { result ->
            result.onSuccess { text ->
                onScriptContent?.invoke(text)
                dismissMessage()
            }.onFailure {
                _state.update { state -> state.copy(message = it.message ?: "无法读取脚本文件") }
            }
        }
    }

    fun dismissMessage() {
        _state.update { it.copy(message = null, error = null) }
    }

    fun respondHostKey(accept: Boolean) {
        pendingHostKey?.complete(accept)
        pendingHostKey = null
        _state.update { it.copy(hostKeyPrompt = null) }
    }

    private fun navigateInternal(raw: String) {
        val c = client ?: return
        val path = SftpPaths.normalize(raw, c.cwd, c.home)
        val entries = c.list(path)
        _state.update { it.copy(path = path, home = c.home, entries = entries, error = null) }
    }

    private fun ensureClient() {
        if (client != null) return
        val session = _state.value.session
            ?: throw IllegalStateException("会话未加载。")
        client = SftpClient(session, knownHosts, { message ->
            val deferred = CompletableDeferred<Boolean>()
            pendingHostKey?.complete(false)
            pendingHostKey = deferred
            _state.update { it.copy(hostKeyPrompt = message) }
            runBlocking { deferred.await() }
        })
        _state.update { it.copy(home = client!!.home) }
    }

    private fun closeClient() {
        try {
            client?.close()
        } catch (_: Exception) {
        }
        client = null
    }

    private fun runBusy(block: () -> Unit) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val failure = withContext(SftpDispatchers.sftp) {
                runCatching(block).exceptionOrNull()
            }
            _state.update {
                it.copy(
                    busy = false,
                    error = failure?.let { e -> friendlyError(e) }
                )
            }
            if (failure != null && BuildConfig.DEBUG) {
                Log.e("AshellSftp", "SFTP operation failed", failure)
            }
        }
    }

    private fun friendlyError(error: Throwable): String {
        val session = _state.value.session
        if (session != null) {
            SshSessionFactory.friendlyError(error, session)?.let { return it }
        }
        val raw = error.message.orEmpty().removePrefix("java.lang.")
        return raw.take(300).ifBlank { error.javaClass.simpleName }
    }

    private fun queryName(uri: Uri): String? {
        return try {
            getApplication<Application>().contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readUri(uri: Uri): ByteArray {
        val input = getApplication<Application>().contentResolver.openInputStream(uri)
            ?: error("无法打开所选文件。")
        return input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                if (total > 25 * 1024 * 1024) error("上传文件不能超过 25 MB。")
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
    }

    override fun onCleared() {
        pendingHostKey?.complete(false)
        closeClient()
        super.onCleared()
    }
}
