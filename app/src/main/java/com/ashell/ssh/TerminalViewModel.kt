package com.ashell.ssh

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ashell.adb.AdbRuntime
import com.ashell.adb.AdbTerminalSession
import com.ashell.data.AppSettings
import com.ashell.data.SessionProtocol
import com.ashell.data.SshSession
import com.ashell.data.VaultStore
import com.ashell.data.CommandLineAccumulator
import com.ashell.data.HistoryEntry
import com.ashell.data.ForwardRuntime
import com.ashell.data.ForwardType
import com.ashell.data.PortForward
import com.ashell.data.PortForwardStore
import com.ashell.data.QuickCommand
import com.ashell.data.QuickCommandStore
import com.ashell.data.SessionHistoryStore
import com.ashell.sftp.SftpDispatchers
import com.ashell.terminal.InteractiveTerminal
import com.ashell.terminal.LocalShellSession
import com.ashell.terminal.TelnetTerminalSession
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import io.github.muntashirakon.adb.AdbPairingRequiredException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

enum class SshStatus { Idle, Connecting, Connected, Disconnected, Failed }

data class TerminalUiState(
    val session: SshSession? = null,
    val loading: Boolean = true,
    val status: SshStatus = SshStatus.Idle,
    val statusText: String = "",
    val error: String? = null,
    val hostKeyPrompt: String? = null,
    val generation: Int = 0,
    val historySyncing: Boolean = false,
    val historyNotice: String? = null,
    val pairingRequired: Boolean = false,
    val pairingBusy: Boolean = false,
    val pairingMessage: String? = null
)

data class OutputChunk(val generation: Int, val bytes: ByteArray, val seq: Long = 0L)

/** Terminal buffer plus the sequence number of the last chunk it contains. */
data class TerminalSnapshot(val bytes: ByteArray, val seq: Long, val generation: Int)

class TerminalViewModel(application: Application) : AndroidViewModel(application) {
    private val store = VaultStore(application)
    private val knownHosts = KnownHostsStore(application)
    private val historyStore = SessionHistoryStore(application)
    private val quickStore = QuickCommandStore(application)
    private val forwardStore = PortForwardStore(application)
    private val _state = MutableStateFlow(TerminalUiState())
    val state: StateFlow<TerminalUiState> = _state.asStateFlow()
    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history.asStateFlow()
    private val _quickCommands = MutableStateFlow<List<QuickCommand>>(quickStore.load())
    val quickCommands: StateFlow<List<QuickCommand>> = _quickCommands.asStateFlow()
    private val _draft = MutableStateFlow("")
    val draft: StateFlow<String> = _draft.asStateFlow()
    private val _forwards = MutableStateFlow<List<ForwardRuntime>>(emptyList())
    val forwards: StateFlow<List<ForwardRuntime>> = _forwards.asStateFlow()

    // replay lets a newly selected session catch chunks emitted while its snapshot is
    // being attached; the activity filters duplicates by the chunk sequence number.
    private val _output = MutableSharedFlow<OutputChunk>(
        replay = 256,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val output: SharedFlow<OutputChunk> = _output.asSharedFlow()

    private var startedId: String? = null
    private var historySessionId: String? = null
    private var generationCounter = 0
    private val commandBuffer = StringBuilder()
    private val outputBuffer = java.io.ByteArrayOutputStream()
    private var outputSeq = 0L
    private var shutDown = false
    private val forwardLock = Any()
    private val dynamicForwarders = HashMap<String, Socks5Forwarder>()
    private var appliedForwards: List<PortForward> = emptyList()
    private var connectJob: Job? = null
    private val autoSynced = HashSet<String>()
    @Volatile private var jschSession: Session? = null
    @Volatile private var shellChannel: ChannelShell? = null
    @Volatile private var inputChannel: Channel<ByteArray>? = null
    @Volatile private var resizeChannel: Channel<Pair<Int, Int>>? = null
    @Volatile private var interactive: InteractiveTerminal? = null
    @Volatile private var pendingHostKey: CompletableDeferred<Boolean>? = null

    fun start(sessionId: String) {
        if (startedId == sessionId) return
        startedId = sessionId
        viewModelScope.launch {
            val vault = withContext(Dispatchers.IO) { store.load() }
            val session = vault?.sessions?.firstOrNull { it.id == sessionId }
            if (session == null) {
                _state.update {
                    it.copy(
                        loading = false,
                        status = SshStatus.Failed,
                        statusText = "会话不存在",
                        error = "找不到这个会话，可能已被重新导入或删除。"
                    )
                }
                return@launch
            }
            _state.update { it.copy(session = session, loading = false) }
            loadHistory(session.id)
            if (session.protocol == SessionProtocol.SSH) {
                refreshForwardsAndReapply(session.id)
            } else {
                _forwards.value = emptyList()
            }
            connect(session)
        }
    }

    private fun loadHistory(sessionId: String) {
        if (historySessionId == sessionId) return
        historySessionId = sessionId
        viewModelScope.launch(Dispatchers.IO) {
            _history.value = historyStore.load(sessionId)
        }
    }

    fun reconnect() {
        state.value.session?.let { connect(it) }
    }

    fun disconnect() {
        val generation = state.value.generation
        val session = state.value.session
        if (session != null && state.value.status == SshStatus.Connected) {
            autoSyncHistory(session, generation, "disconnect")
        }
        disconnectInternal()
        _state.update {
            if (it.generation == generation) {
                it.copy(
                    status = SshStatus.Disconnected,
                    statusText = "已断开",
                    error = "已断开连接。",
                    hostKeyPrompt = null,
                    pairingRequired = false,
                    pairingBusy = false,
                    pairingMessage = null
                )
            } else {
                it
            }
        }
    }

    fun send(bytes: ByteArray, record: Boolean = true) {
        if (bytes.isEmpty() || state.value.status != SshStatus.Connected) return
        val sessionId = state.value.session?.id
        if (record && sessionId != null) {
            // Telnet login prompts often contain credentials; never record them.
            if (state.value.session?.protocol != SessionProtocol.Telnet) {
                val commands = CommandLineAccumulator.feed(
                    commandBuffer,
                    String(bytes, Charsets.UTF_8)
                )
                if (commands.isNotEmpty()) {
                    _history.value = historyStore.append(sessionId, commands, "exec")
                    _state.update { it.copy(historyNotice = null) }
                }
            }
        }
        inputChannel?.trySend(bytes)
    }

    fun resize(cols: Int, rows: Int) {
        if (cols !in 1..500 || rows !in 1..500) return
        resizeChannel?.trySend(cols to rows)
    }

    fun respondHostKey(accept: Boolean) {
        pendingHostKey?.complete(accept)
        pendingHostKey = null
        _state.update { it.copy(hostKeyPrompt = null) }
    }

    fun syncHistory() {
        val session = state.value.session ?: return
        if (session.protocol != SessionProtocol.SSH) {
            _state.update { it.copy(historyNotice = "仅 SSH 会话支持同步远端 history") }
            return
        }
        if (state.value.historySyncing) return
        syncHistoryInternal(session, showEmptyNotice = true)
    }

    /** Automatic history merge on connect/disconnect when the user enabled it. */
    private fun autoSyncHistory(session: SshSession, generation: Int, phase: String) {
        if (session.protocol != SessionProtocol.SSH) return
        if (!AppSettings.autoHistorySync(getApplication())) return
        if (state.value.generation != generation) return
        if (!autoSynced.add("$generation:$phase")) return
        syncHistoryInternal(session, showEmptyNotice = false)
    }

    private fun syncHistoryInternal(session: SshSession, showEmptyNotice: Boolean) {
        if (state.value.historySyncing) return
        viewModelScope.launch {
            _state.update { it.copy(historySyncing = true) }
            val result = SessionHistorySync.sync(
                session,
                knownHosts,
                historyStore
            ) { message -> awaitHostKeyDecision(message) }
            _history.value = historyStore.load(session.id)
            _state.update {
                it.copy(
                    historySyncing = false,
                    historyNotice = result.fold(
                        onSuccess = { count ->
                            when {
                                count > 0 -> "已合并 $count 条远端命令到当前会话历史"
                                showEmptyNotice -> "远端没有可合并的 history 命令"
                                else -> null
                            }
                        },
                        onFailure = { e ->
                            "同步远端 history 失败：${e.message ?: "未知错误"}"
                        }
                    )
                )
            }
        }
    }

    fun executeHistoryCommand(command: String) {
        if (state.value.status != SshStatus.Connected) return
        val payload = CommandLineAccumulator.normalizeForTerminal(command)
        if (payload.isEmpty()) return
        send(payload.toByteArray(Charsets.UTF_8), record = false)
        val sessionId = state.value.session?.id
        if (sessionId != null) {
            _history.value = historyStore.append(sessionId, listOf(command), "exec")
        }
    }

    /** Puts a script/command into the editable command draft without sending it. */
    fun setDraft(text: String) {
        _draft.value = text.replace("\r\n", "\n").replace('\r', '\n').trimEnd('\n')
    }

    fun clearDraft() {
        _draft.value = ""
    }

    /** Sends the current draft to the terminal as a complete command and clears the draft. */
    fun executeDraft() {
        val text = _draft.value
        if (text.isBlank() || state.value.status != SshStatus.Connected) return
        val payload = CommandLineAccumulator.normalizeForTerminal(text)
        if (payload.isEmpty()) return
        send(payload.toByteArray(Charsets.UTF_8), record = false)
        val sessionId = state.value.session?.id
        if (sessionId != null) {
            _history.value = historyStore.append(sessionId, listOf(text.trim()), "exec")
        }
        _draft.value = ""
    }

    fun dismissHistoryNotice() {
        _state.update { it.copy(historyNotice = null) }
    }

    /** Adds or updates one forwarding rule and applies it immediately when connected. */
    fun saveForward(rule: PortForward) {
        if (state.value.session?.protocol != SessionProtocol.SSH) return
        val sessionId = state.value.session?.id ?: return
        viewModelScope.launch(Dispatchers.IO) {
            forwardStore.upsert(sessionId, rule)
            refreshForwardsAndReapply(sessionId)
        }
    }

    fun deleteForward(ruleId: String) {
        if (state.value.session?.protocol != SessionProtocol.SSH) return
        val sessionId = state.value.session?.id ?: return
        viewModelScope.launch(Dispatchers.IO) {
            forwardStore.delete(sessionId, ruleId)
            refreshForwardsAndReapply(sessionId)
        }
    }

    fun setForwardEnabled(ruleId: String, enabled: Boolean) {
        if (state.value.session?.protocol != SessionProtocol.SSH) return
        val sessionId = state.value.session?.id ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val rule = _forwards.value.firstOrNull { it.rule.id == ruleId }?.rule ?: return@launch
            forwardStore.upsert(sessionId, rule.copy(enabled = enabled))
            refreshForwardsAndReapply(sessionId)
        }
    }

    private fun refreshForwardsAndReapply(sessionId: String) {
        if (state.value.session?.protocol != SessionProtocol.SSH) {
            _forwards.value = emptyList()
            return
        }
        val rules = forwardStore.load(sessionId)
        val runtime = HashMap<String, ForwardRuntime>()
        synchronized(forwardLock) {
            clearAppliedForwardsLocked()
            val ssh = jschSession
            val connected = ssh != null && ssh.isConnected && state.value.session?.id == sessionId
            for (rule in rules) {
                runtime[rule.id] = when {
                    !rule.enabled -> ForwardRuntime(rule, active = false, message = "已停用")
                    !connected -> ForwardRuntime(rule, active = false, message = "连接后自动启动")
                    else -> applyForwardLocked(ssh!!, rule)
                }
            }
        }
        _forwards.value = rules.map { runtime[it.id] ?: ForwardRuntime(it, false, "未启动") }
    }

    private fun applyForwardLocked(ssh: Session, rule: PortForward): ForwardRuntime = try {
        when (rule.type) {
            ForwardType.Local -> {
                ssh.setPortForwardingL(rule.bindHost, rule.bindPort, rule.targetHost, rule.targetPort)
                appliedForwards = appliedForwards + rule
                ForwardRuntime(rule, active = true, message = "运行中")
            }

            ForwardType.Remote -> {
                ssh.setPortForwardingR(rule.bindHost, rule.bindPort, rule.targetHost, rule.targetPort)
                appliedForwards = appliedForwards + rule
                ForwardRuntime(rule, active = true, message = "运行中")
            }

            ForwardType.Dynamic -> {
                val forwarder = Socks5Forwarder(ssh, rule.bindHost, rule.bindPort)
                forwarder.start()
                dynamicForwarders[rule.id] = forwarder
                appliedForwards = appliedForwards + rule
                ForwardRuntime(rule, active = true, message = "SOCKS5 运行中")
            }
        }
    } catch (e: Throwable) {
        ForwardRuntime(rule, active = false, message = forwardError(e, rule))
    }

    private fun clearAppliedForwardsLocked() {
        dynamicForwarders.values.forEach { runCatching { it.stop() } }
        dynamicForwarders.clear()
        val ssh = jschSession
        if (ssh != null && ssh.isConnected) {
            appliedForwards.forEach { rule ->
                when (rule.type) {
                    ForwardType.Local -> runCatching { ssh.delPortForwardingL(rule.bindHost, rule.bindPort) }
                    ForwardType.Remote -> runCatching { ssh.delPortForwardingR(rule.bindHost, rule.bindPort) }
                    ForwardType.Dynamic -> Unit
                }
            }
        }
        appliedForwards = emptyList()
    }

    private fun forwardError(error: Throwable, rule: PortForward): String {
        val raw = error.message.orEmpty()
        val lower = raw.lowercase()
        return when {
            lower.contains("address already in use") || lower.contains("bind failed") ->
                "端口 ${rule.bindPort} 已被占用"
            lower.contains("cannot assign requested address") -> "绑定地址不可用：${rule.bindHost}"
            lower.contains("forwarding request failed") || lower.contains("remote port forwarding failed") ->
                "远端转发失败：${raw.take(120).ifBlank { "服务器拒绝请求" }}"
            lower.contains("session is down") || lower.contains("not connected") -> "SSH 未连接"
            else -> raw.take(140).ifBlank { error.javaClass.simpleName }
        }
    }

    fun clearHistory() {
        val sessionId = state.value.session?.id ?: return
        viewModelScope.launch(Dispatchers.IO) {
            historyStore.clear(sessionId)
            _history.value = emptyList()
        }
    }

    fun saveQuickCommand(name: String, command: String, id: String? = null): Result<List<QuickCommand>> =
        runCatching { quickStore.upsert(name, command, id) }.onSuccess { _quickCommands.value = it }

    fun quickCommandFromHistory(command: String, name: String = ""): Boolean {
        val (items, added) = quickStore.addFromHistory(command, name)
        _quickCommands.value = items
        return added
    }

    fun deleteQuickCommand(id: String) {
        _quickCommands.value = quickStore.delete(id)
    }

    private fun connect(session: SshSession) {
        disconnectInternal()
        synchronized(outputBuffer) {
            outputBuffer.reset()
            outputSeq = 0L
        }
        val generation = ++generationCounter
        autoSynced.clear()
        val input = Channel<ByteArray>(Channel.UNLIMITED)
        val resize = Channel<Pair<Int, Int>>(Channel.CONFLATED)
        inputChannel = input
        resizeChannel = resize
        _state.update {
            it.copy(
                generation = generation,
                status = SshStatus.Connecting,
                statusText = "正在连接…",
                error = null,
                hostKeyPrompt = null,
                pairingRequired = false,
                pairingBusy = false,
                pairingMessage = null
            )
        }
        if (session.protocol == SessionProtocol.SSH) {
            refreshForwardsAndReapply(session.id)
        } else {
            _forwards.value = emptyList()
        }
        connectJob = viewModelScope.launch(Dispatchers.IO) {
            when (session.protocol) {
                SessionProtocol.SSH -> runConnection(session, generation, input, resize)
                SessionProtocol.Telnet -> runTelnet(session, generation, input, resize)
                SessionProtocol.ADB -> runAdb(session, generation, input, resize)
                SessionProtocol.Local -> runLocal(generation, input, resize)
            }
        }
    }

    private suspend fun runConnection(
        target: SshSession,
        generation: Int,
        input: Channel<ByteArray>,
        resize: Channel<Pair<Int, Int>>
    ) {
        if (target.username.isBlank()) {
            fail(generation, "缺少用户名。请返回并编辑会话，补全账号后再连接。")
            return
        }
        if (target.password.isNullOrEmpty()) {
            fail(generation, "这个会话没有已保存的密码。请返回并编辑会话，补全密码后再连接。")
            return
        }

        val jsch = JSch()
        jsch.hostKeyRepository = knownHosts
        var ssh: Session? = null
        var shell: ChannelShell? = null

        try {
            val session = jsch.getSession(target.username, target.host, target.port)
            session.setPassword(target.password)
            session.userInfo = TerminalUserInfo(target.password) { message ->
                awaitHostKeyDecision(message)
            }
            session.setConfig("StrictHostKeyChecking", "ask")
            session.setConfig("HashKnownHosts", "no")
            session.setConfig("PreferredAuthentications", "password,keyboard-interactive")
            session.setServerAliveInterval(30_000)
            session.setServerAliveCountMax(3)
            ssh = session
            jschSession = session

            currentCoroutineContext().ensureActive()
            session.connect(15_000)
            currentCoroutineContext().ensureActive()
            if (state.value.generation == generation) {
                refreshForwardsAndReapply(target.id)
            }

            val channel = session.openChannel("shell") as ChannelShell
            channel.setPtyType("xterm-256color")
            channel.setPty(true)
            val channelInput = channel.inputStream
            val channelOutput = channel.outputStream
            channel.connect(10_000)
            shell = channel
            shellChannel = channel

            _state.update {
                if (it.generation == generation) {
                    it.copy(
                        status = SshStatus.Connected,
                        statusText = "已连接",
                        error = null,
                        hostKeyPrompt = null
                    )
                } else {
                    it
                }
            }
            autoSyncHistory(target, generation, "connect")

            coroutineScope {
                val readJob = launch(Dispatchers.IO) {
                    readLoop(generation) { buffer -> channelInput.read(buffer) }
                }
                val writeJob = launch(Dispatchers.IO) {
                    for (bytes in input) {
                        channelOutput.write(bytes)
                        channelOutput.flush()
                    }
                }
                val resizeJob = launch(Dispatchers.IO) {
                    for ((cols, rows) in resize) {
                        channel.setPtySize(cols, rows, 0, 0)
                    }
                }
                readJob.join()
                writeJob.cancel()
                resizeJob.cancel()
            }

            if (currentCoroutineContext().isActive) {
                autoSyncHistory(target, generation, "disconnect")
                fail(generation, "连接已断开。", disconnected = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (currentCoroutineContext().isActive) {
                fail(generation, friendlyError(e, target))
            }
        } finally {
            if (state.value.generation == generation) {
                synchronized(forwardLock) { clearAppliedForwardsLocked() }
                _forwards.value = _forwards.value.map { runtime ->
                    runtime.copy(active = false, message = if (runtime.rule.enabled) "连接已断开" else "已停用")
                }
            }
            try {
                shell?.disconnect()
            } catch (_: Exception) {
            }
            try {
                ssh?.disconnect()
            } catch (_: Exception) {
            }
            if (jschSession === ssh) jschSession = null
            if (shellChannel === shell) shellChannel = null
        }
    }

    private suspend fun runTelnet(
        target: SshSession,
        generation: Int,
        input: Channel<ByteArray>,
        resize: Channel<Pair<Int, Int>>
    ) {
        var session: TelnetTerminalSession? = null
        try {
            session = TelnetTerminalSession()
            session.connect(target.host, target.port)
            if (state.value.generation != generation) return
            interactive = session
            _state.update {
                if (it.generation == generation) {
                    it.copy(status = SshStatus.Connected, statusText = "已连接", error = null, hostKeyPrompt = null)
                } else it
            }
            runInteractiveLoops(generation, session, input, resize)
            if (currentCoroutineContext().isActive) {
                fail(generation, "连接已断开。", disconnected = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (currentCoroutineContext().isActive) {
                fail(generation, friendlyError(e, target))
            }
        } finally {
            if (interactive === session) interactive = null
            runCatching { session?.close() }
        }
    }

    private suspend fun runAdb(
        target: SshSession,
        generation: Int,
        input: Channel<ByteArray>,
        resize: Channel<Pair<Int, Int>>
    ) {
        var session: AdbTerminalSession? = null
        val currentJob = connectJob
        try {
            session = AdbTerminalSession(getApplication())
            session.connect(
                host = target.host,
                port = target.port,
                onStatus = { message ->
                    _state.update {
                        if (it.generation == generation) it.copy(statusText = message) else it
                    }
                },
                cancelled = {
                    currentJob?.isActive != true || state.value.generation != generation
                }
            )
            if (state.value.generation != generation) return
            interactive = session
            _state.update {
                if (it.generation == generation) {
                    it.copy(
                        status = SshStatus.Connected,
                        statusText = "已连接",
                        error = null,
                        hostKeyPrompt = null,
                        pairingRequired = false
                    )
                } else it
            }
            runInteractiveLoops(generation, session, input, resize)
            if (currentCoroutineContext().isActive) {
                fail(generation, "连接已断开。", disconnected = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AdbPairingRequiredException) {
            if (state.value.generation == generation && currentCoroutineContext().isActive) {
                _state.update {
                    it.copy(
                        status = SshStatus.Failed,
                        statusText = "需要配对",
                        error = "此设备需要无线调试配对。请输入配对端口和 6 位配对码。",
                        pairingRequired = true,
                        pairingMessage = null
                    )
                }
            }
        } catch (e: Throwable) {
            if (currentCoroutineContext().isActive) {
                fail(generation, friendlyError(e, target))
            }
        } finally {
            if (interactive === session) interactive = null
            runCatching { session?.close() }
        }
    }

    private suspend fun runLocal(
        generation: Int,
        input: Channel<ByteArray>,
        resize: Channel<Pair<Int, Int>>
    ) {
        var session: LocalShellSession? = null
        try {
            session = LocalShellSession()
            session.connect()
            if (state.value.generation != generation) return
            interactive = session
            _state.update {
                if (it.generation == generation) {
                    it.copy(status = SshStatus.Connected, statusText = "已连接", error = null, hostKeyPrompt = null)
                } else it
            }
            runInteractiveLoops(generation, session, input, resize)
            if (currentCoroutineContext().isActive) {
                fail(generation, "本地 Shell 已退出。", disconnected = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (currentCoroutineContext().isActive) {
                fail(generation, "本地 Shell 启动失败：${e.message ?: e.javaClass.simpleName}")
            }
        } finally {
            if (interactive === session) interactive = null
            runCatching { session?.close() }
        }
    }

    private suspend fun runInteractiveLoops(
        generation: Int,
        session: InteractiveTerminal,
        input: Channel<ByteArray>,
        resize: Channel<Pair<Int, Int>>
    ) {
        coroutineScope {
            val readJob = launch(Dispatchers.IO) {
                readLoop(generation) { buffer -> session.read(buffer, 0, buffer.size) }
            }
            val writeJob = launch(Dispatchers.IO) {
                for (bytes in input) session.write(bytes)
            }
            val resizeJob = launch(Dispatchers.IO) {
                for ((cols, rows) in resize) session.resize(cols, rows)
            }
            readJob.join()
            writeJob.cancel()
            resizeJob.cancel()
        }
    }

    /** Pairs with a wireless-debugging endpoint, then reconnects the ADB session. */
    fun pair(port: Int, code: String) {
        val target = state.value.session ?: return
        if (target.protocol != SessionProtocol.ADB || state.value.pairingBusy) return
        if (port !in 1..65535 || code.isBlank()) {
            _state.update { it.copy(pairingMessage = "请输入有效的配对端口和 6 位配对码") }
            return
        }
        _state.update { it.copy(pairingBusy = true, pairingMessage = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { AdbRuntime.pair(getApplication(), target.host, port, code.trim()) }
            }
            if (state.value.session?.id != target.id) return@launch
            _state.update { it.copy(pairingBusy = false) }
            result.onSuccess {
                _state.update { it.copy(pairingRequired = false, pairingMessage = null) }
                connect(target)
            }.onFailure { error ->
                _state.update {
                    it.copy(pairingMessage = "配对失败：${error.message ?: "未知错误"}")
                }
            }
        }
    }

    fun dismissPairing() {
        _state.update {
            it.copy(pairingRequired = false, pairingBusy = false, pairingMessage = null)
        }
    }

    private suspend fun readLoop(generation: Int, read: (ByteArray) -> Int) {
        val buffer = ByteArray(8192)
        while (currentCoroutineContext().isActive) {
            val count = read(buffer)
            if (count < 0) break
            if (count > 0) {
                val chunk = synchronized(outputBuffer) {
                    outputBuffer.write(buffer, 0, count)
                    if (outputBuffer.size() > MAX_OUTPUT_BUFFER) {
                        val all = outputBuffer.toByteArray()
                        outputBuffer.reset()
                        outputBuffer.write(all, all.size - MAX_OUTPUT_BUFFER, MAX_OUTPUT_BUFFER)
                    }
                    outputSeq += 1
                    OutputChunk(generation, buffer.copyOf(count), outputSeq)
                }
                _output.tryEmit(chunk)
            }
        }
    }

    /** Recent terminal output, replayed when the terminal page is recreated. */
    fun snapshotState(): TerminalSnapshot = synchronized(outputBuffer) {
        val all = outputBuffer.toByteArray()
        val bytes = if (all.size <= SNAPSHOT_LIMIT) all else all.copyOfRange(all.size - SNAPSHOT_LIMIT, all.size)
        TerminalSnapshot(bytes, outputSeq, state.value.generation)
    }

    fun snapshot(): ByteArray = snapshotState().bytes

    private fun awaitHostKeyDecision(message: String): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        pendingHostKey?.complete(false)
        pendingHostKey = deferred
        _state.update { it.copy(hostKeyPrompt = message) }
        return runBlocking { deferred.await() }
    }

    private fun fail(generation: Int, message: String, disconnected: Boolean = false) {
        _state.update {
            if (it.generation != generation) {
                it
            } else {
                it.copy(
                    status = if (disconnected) SshStatus.Disconnected else SshStatus.Failed,
                    statusText = if (disconnected) "已断开" else "连接失败",
                    error = message,
                    hostKeyPrompt = null,
                    pairingRequired = false,
                    pairingBusy = false,
                    pairingMessage = null
                )
            }
        }
    }

    private fun disconnectInternal() {
        connectJob?.cancel()
        connectJob = null
        pendingHostKey?.complete(false)
        pendingHostKey = null
        synchronized(forwardLock) { clearAppliedForwardsLocked() }
        try {
            shellChannel?.disconnect()
        } catch (_: Exception) {
        }
        try {
            jschSession?.disconnect()
        } catch (_: Exception) {
        }
        runCatching { interactive?.close() }
        interactive = null
        shellChannel = null
        jschSession = null
        inputChannel?.close()
        inputChannel = null
        resizeChannel?.close()
        resizeChannel = null
    }

    private fun friendlyError(error: Throwable, target: SshSession): String {
        val raw = error.message.orEmpty()
        val lower = raw.lowercase()
        if (target.protocol == SessionProtocol.Local) {
            return "本地 Shell 启动失败：${raw.take(220).ifBlank { error.javaClass.simpleName }}"
        }
        if (target.protocol == SessionProtocol.Telnet || target.protocol == SessionProtocol.ADB) {
            val service = if (target.protocol == SessionProtocol.Telnet) "Telnet" else "ADB"
            return when {
                error is UnknownHostException || lower.contains("unknownhost") ->
                    "找不到主机 ${target.host}，请检查地址和网络。"
                error is ConnectException || lower.contains("connection refused") ->
                    "连接被拒绝：${target.host}:${target.port} 没有可用的 $service 服务。"
                error is SocketTimeoutException || lower.contains("timeout") ||
                    lower.contains("timed out") ->
                    "连接超时：${target.host}:${target.port} 在 15 秒内没有响应。"
                error is NoRouteToHostException || lower.contains("no route to host") ->
                    "网络不可达：无法到达 ${target.host}。"
                target.protocol == SessionProtocol.ADB && (
                    lower.contains("connection failed") || lower.contains("stream open actively rejected") ||
                        lower.contains("not connected to adb") || lower.contains("socket closed") ||
                        lower.contains("broken pipe") || lower.contains("connection reset")
                    ) ->
                    "ADB 连接失败：目标设备拒绝连接、未授权或已断开。首次连接请在目标设备允许 USB 调试。"
                lower.contains("connection is closed") || lower.contains("eof") ->
                    "连接被服务器关闭。"
                else -> "$service 连接失败：${raw.take(220).ifBlank { error.javaClass.simpleName }}"
            }
        }
        val base = when {
            lower.contains("auth fail") || lower.contains("auth cancel") ->
                "认证失败：账号或密码不正确，或服务器不允许密码登录。"
            lower.contains("unknownhostkey") || lower.contains("reject hostkey") ||
                lower.contains("unknown host key") ->
                "未信任服务器主机密钥，连接已取消。"
            lower.contains("hostkey has been changed") || lower.contains("host key has been changed") ->
                "服务器主机密钥已变化，已拒绝连接。如确认是服务器更换了密钥，请先清除本机的主机记录。"
            error is UnknownHostException || lower.contains("unknownhost") ->
                "找不到主机 ${target.host}，请检查地址和网络。"
            error is ConnectException || lower.contains("connection refused") ->
                "连接被拒绝：${target.host}:${target.port} 没有可用的 SSH 服务。"
            error is SocketTimeoutException || lower.contains("timeout") ||
                lower.contains("timed out") ->
                "连接超时：${target.host}:${target.port} 在 15 秒内没有响应。"
            error is NoRouteToHostException || lower.contains("no route to host") ->
                "网络不可达：无法到达 ${target.host}。"
            lower.contains("connection is closed") -> "连接被服务器关闭。"
            lower.contains("algorithm negotiation fail") ->
                "SSH 算法协商失败：服务器与客户端没有共同支持的算法。"
            error is JSchException && raw.isBlank() -> "SSH 连接失败。"
            else -> "连接失败：${raw.take(220).ifBlank { error.javaClass.simpleName }}"
        }

        val extra = buildList {
            if (target.jumpHost != null) {
                add("此会话在 MobaXterm 中配置了跳板机，Ashell 当前仅尝试直连 ${target.host}。")
            }
            if (target.usesKey) {
                add("源会话使用密钥登录；请确认服务器同时允许密码认证。")
            }
        }
        return if (extra.isEmpty()) base else base + "\n\n" + extra.joinToString("\n")
    }

    /** Releases the SSH connection and coroutines for a session managed outside a ViewModelStore. */
    fun shutdown() {
        if (shutDown) return
        shutDown = true
        disconnectInternal()
        viewModelScope.cancel()
    }

    override fun onCleared() {
        shutdown()
        super.onCleared()
    }

    private companion object {
        const val MAX_OUTPUT_BUFFER = 1_000_000
        const val SNAPSHOT_LIMIT = 200_000
    }
}

private class TerminalUserInfo(
    private val password: String,
    private val hostKeyPrompt: (String) -> Boolean
) : UserInfo, UIKeyboardInteractive {
    override fun getPassword(): String? = password
    override fun promptPassword(message: String?): Boolean = true
    override fun promptPassphrase(message: String?): Boolean = true
    override fun getPassphrase(): String? = null
    override fun promptYesNo(message: String?): Boolean = hostKeyPrompt(message.orEmpty())
    override fun showMessage(message: String?) {
        // JSch informational messages are intentionally not written to logs.
    }

    override fun promptKeyboardInteractive(
        destination: String?,
        name: String?,
        instruction: String?,
        prompt: Array<out String>?,
        echo: BooleanArray?
    ): Array<String>? {
        if (prompt == null) return null
        return Array(prompt.size) { index ->
            if (echo?.getOrNull(index) == true) "" else password
        }
    }
}
