package com.ashell.sftp

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ashell.data.VaultStore
import com.ashell.ssh.KnownHostsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.nio.charset.Charset

enum class LineEnding(val label: String, val sequence: String) {
    LF("Linux / Unix (LF)", "\n"),
    CRLF("Windows (CRLF)", "\r\n")
}

data class EditorUiState(
    val loading: Boolean = true,
    val saving: Boolean = false,
    val sessionId: String = "",
    val path: String = "",
    val name: String = "",
    val text: String = "",
    val original: String = "",
    val encoding: String = "UTF-8",
    val lineEnding: LineEnding = LineEnding.LF,
    val error: String? = null,
    val notice: String? = null,
    val hostKeyPrompt: String? = null,
    val undoDepth: Int = 0,
    val redoDepth: Int = 0
) {
    val modified: Boolean get() = text != original
    val lineCount: Int get() = if (text.isEmpty()) 1 else text.count { it == '\n' } + 1
}

class TextEditorViewModel(application: Application) : AndroidViewModel(application) {
    private val vaultStore = VaultStore(application)
    private val knownHosts = KnownHostsStore(application)
    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var lastEditTime = 0L
    private var client: SftpClient? = null
    private var pendingHostKey: CompletableDeferred<Boolean>? = null
    private var initialized = false

    fun start(sessionId: String, path: String, name: String) {
        if (initialized) return
        initialized = true
        _state.update { it.copy(sessionId = sessionId, path = path, name = name) }
        load()
    }

    fun load() {
        val current = _state.value
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            val result = withContext(SftpDispatchers.sftp) {
                runCatching {
                    val session = vaultStore.load()?.sessions?.firstOrNull { it.id == current.sessionId }
                        ?: error("找不到这个 SSH 会话。")
                    val sftp = client ?: SftpClient(session, knownHosts, { message ->
                        val deferred = CompletableDeferred<Boolean>()
                        pendingHostKey?.complete(false)
                        pendingHostKey = deferred
                        _state.update { it.copy(hostKeyPrompt = message) }
                        runBlocking { deferred.await() }
                    }).also { client = it }
                    val bytes = sftp.readFile(current.path)
                    val detected = EditorTextCodec.detectEncoding(bytes)
                    val ending = EditorTextCodec.detectLineEnding(String(bytes, Charset.forName(detected)))
                    val normalized = EditorTextCodec.decode(bytes, detected)
                    Loaded(normalized, detected, ending)
                }
            }
            result.onSuccess { loaded ->
                undoStack.clear()
                redoStack.clear()
                lastEditTime = 0L
                _state.update {
                    it.copy(
                        loading = false,
                        text = loaded.text,
                        original = loaded.text,
                        encoding = loaded.encoding,
                        lineEnding = loaded.lineEnding,
                        undoDepth = 0,
                        redoDepth = 0,
                        notice = "已从远端打开"
                    )
                }
            }.onFailure { e ->
                _state.update { it.copy(loading = false, error = friendly(e)) }
            }
        }
    }

    fun onTextChange(newText: String) {
        val current = _state.value
        if (newText == current.text) return
        val now = System.currentTimeMillis()
        // Coalesce rapid typing into one undo step, but keep paste/delete as separate steps.
        val rapidTyping = now - lastEditTime < 900L && kotlin.math.abs(newText.length - current.text.length) == 1
        if (!rapidTyping) {
            undoStack.addLast(current.text)
            while (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        }
        redoStack.clear()
        lastEditTime = now
        _state.update {
            it.copy(text = newText, undoDepth = undoStack.size, redoDepth = 0, notice = null)
        }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val current = _state.value
        redoStack.addLast(current.text)
        val previous = undoStack.removeLast()
        lastEditTime = 0L
        _state.update {
            it.copy(
                text = previous,
                undoDepth = undoStack.size,
                redoDepth = redoStack.size,
                notice = "已撤销"
            )
        }
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val current = _state.value
        undoStack.addLast(current.text)
        val next = redoStack.removeLast()
        lastEditTime = 0L
        _state.update {
            it.copy(
                text = next,
                undoDepth = undoStack.size,
                redoDepth = redoStack.size,
                notice = "已重做"
            )
        }
    }

    fun setEncoding(name: String) {
        _state.update { it.copy(encoding = name, notice = "编码已设为 $name（保存时生效）") }
    }

    fun setLineEnding(ending: LineEnding) {
        _state.update { it.copy(lineEnding = ending, notice = "换行已设为 ${ending.label}（保存时生效）") }
    }

    fun save() {
        val current = _state.value
        if (current.saving) return
        viewModelScope.launch {
            _state.update { it.copy(saving = true, error = null) }
            val result = withContext(SftpDispatchers.sftp) {
                runCatching {
                    val sftp = client ?: error("SFTP 连接未建立，请重新打开文件。")
                    val bytes = EditorTextCodec.encodeForSave(
                        current.text, current.encoding, current.lineEnding
                    )
                    sftp.writeFile(current.path, bytes)
                }
            }
            result.onSuccess {
                undoStack.clear()
                redoStack.clear()
                _state.update {
                    it.copy(
                        saving = false,
                        original = it.text,
                        undoDepth = 0,
                        redoDepth = 0,
                        notice = "已保存到远端（${it.encoding} · ${it.lineEnding.label}）"
                    )
                }
            }.onFailure { e ->
                _state.update { it.copy(saving = false, error = "保存失败：${friendly(e)}") }
            }
        }
    }

    fun dismissMessage() {
        _state.update { it.copy(error = null, notice = null) }
    }

    fun respondHostKey(accept: Boolean) {
        pendingHostKey?.complete(accept)
        pendingHostKey = null
        _state.update { it.copy(hostKeyPrompt = null) }
    }

    private fun friendly(error: Throwable): String =
        error.message?.take(240) ?: error.javaClass.simpleName

    override fun onCleared() {
        pendingHostKey?.complete(false)
        try {
            client?.close()
        } catch (_: Exception) {
        }
        client = null
        super.onCleared()
    }

    private data class Loaded(val text: String, val encoding: String, val lineEnding: LineEnding)

    companion object {
        private const val MAX_UNDO = 200
        val ENCODINGS = listOf("UTF-8", "GBK", "GB18030", "UTF-16LE", "UTF-16BE", "ISO-8859-1")
    }
}
