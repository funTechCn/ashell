package com.ashell

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.ashell.data.HistoryEntry
import com.ashell.data.ForwardRuntime
import com.ashell.data.PortForward
import com.ashell.data.QuickCommand
import com.ashell.data.SessionProtocol
import com.ashell.data.SshSession
import com.ashell.ssh.MultiTerminalViewModel
import com.ashell.ssh.MultiTerminalUiState
import com.ashell.ssh.OutputChunk
import com.ashell.ssh.SshStatus
import com.ashell.ssh.TerminalSnapshot
import com.ashell.ssh.TerminalTab
import com.ashell.ssh.TerminalUiState
import com.ashell.sftp.SftpActivity
import com.ashell.ui.AshellTheme
import com.ashell.ui.OrientationSetting
import com.ashell.ui.PortForwardSheet
import com.ashell.ui.TerminalColors
import com.ashell.ui.TerminalIcons
import com.ashell.ui.TerminalTextSelectionDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONTokener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TerminalActivity : ComponentActivity() {
    private val viewModel: MultiTerminalViewModel by viewModels()
    private lateinit var terminalWebView: TerminalWebView
    private val terminalAtBottom = MutableStateFlow(true)
    private var attachedSessionId: String? = null
    private var lastSeq = 0L
    private var outputJob: Job? = null
    private var selectionText = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OrientationSetting.apply(this)
        if (!BuildConfig.DEBUG) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false

        terminalWebView = TerminalWebView(
            context = this,
            callbacks = object : TerminalWebView.Callbacks {
                override fun onReady(reloaded: Boolean) {
                    attachActiveSession(replay = true)
                    if (BuildConfig.ENABLE_TERMINAL_DIAGNOSTICS) {
                        terminalWebView.evaluateJavascript(
                            "window.markBridgeReady && window.markBridgeReady()",
                            null
                        )
                    }
                    terminalWebView.postDelayed({ terminalWebView.focusTerminal() }, 80)
                }

                override fun onInput(bytes: ByteArray) {
                    viewModel.active()?.send(bytes)
                }

                override fun onResize(cols: Int, rows: Int) {
                    viewModel.active()?.resize(cols, rows)
                }

                override fun onScroll(atBottom: Boolean) {
                    terminalAtBottom.value = atBottom
                }

                override fun onSelectionChange(text: String) {
                    terminalWebView.post { selectionText = text }
                }
            }
        )

        setContent {
            val multi by viewModel.state.collectAsStateWithLifecycle()
            val activeVm = viewModel.active()
            val state by (activeVm?.state ?: MutableStateFlow(TerminalUiState())).collectAsStateWithLifecycle()
            val history by (activeVm?.history ?: MutableStateFlow(emptyList())).collectAsStateWithLifecycle()
            val quickCommands by viewModel.quickCommands.collectAsStateWithLifecycle()
            val forwards by (activeVm?.forwards ?: MutableStateFlow(emptyList<ForwardRuntime>()))
                .collectAsStateWithLifecycle()
            val atBottom by terminalAtBottom.collectAsStateWithLifecycle()
            val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            // Tablets (pad127 etc.) keep the terminal toolbar visible while the soft
            // keyboard is open: hiding it there left the whole CLI screen without any
            // title/actions (IME is often open on large screens). Phones keep the
            // existing compact behaviour.
            val largeScreen = LocalConfiguration.current.smallestScreenWidthDp >= 600
            var sessionPicker by remember { mutableStateOf(false) }
            var forwardSheet by remember { mutableStateOf(false) }
            var textSelectionDialog by remember { mutableStateOf<String?>(null) }
            val sftpLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) { result ->
                val content = result.data?.getStringExtra(SftpActivity.RESULT_SCRIPT_CONTENT)
                if (result.resultCode == android.app.Activity.RESULT_OK && content != null) {
                    viewModel.setDraft(content)
                }
                terminalWebView.postDelayed({ terminalWebView.focusTerminal() }, 150)
            }
            LaunchedEffect(multi.activeId) {
                attachActiveSession(replay = true)
            }
            AshellTheme {
                TerminalScreen(
                    multi = multi,
                    state = state,
                    history = history,
                    quickCommands = quickCommands,
                    draft = multi.draft,
                    // Tablets keep the terminal toolbar visible at all times (including
                    // while the soft keyboard is open or scrollback is being read).  On
                    // pad127 the old IME/scroll auto-hide left the CLI screen with no
                    // toolbar at all. Phones keep the existing compact auto-hide.
                    topVisible = largeScreen || (atBottom && !imeVisible),
                    terminalWebView = terminalWebView,
                    onBack = { finish() },
                    onRetry = { viewModel.reconnectActive() },
                    onAcceptHostKey = { activeVm?.respondHostKey(true) },
                    onRejectHostKey = { activeVm?.respondHostKey(false) },
                    onInputText = { terminalWebView.inputText(it) },
                    onPaste = { terminalWebView.pasteText(it) },
                    onOpenSftp = {
                        if (state.session?.protocol != SessionProtocol.SSH) return@TerminalScreen
                        val id = state.session?.id ?: return@TerminalScreen
                        sftpLauncher.launch(
                            Intent(this, SftpActivity::class.java)
                                .putExtra(SftpActivity.EXTRA_SESSION_ID, id)
                        )
                    },
                    onSyncHistory = { viewModel.syncActiveHistory() },
                    onExecuteHistory = { command ->
                        activeVm?.executeHistoryCommand(command)
                        terminalWebView.focusTerminal()
                    },
                    onHistoryToQuick = { command -> viewModel.quickCommandFromHistory(command) },
                    onFillCommand = { command -> viewModel.setDraft(command) },
                    onDraftChange = { viewModel.setDraft(it) },
                    onExecuteDraft = {
                        viewModel.executeDraft()
                        terminalWebView.focusTerminal()
                    },
                    onClearDraft = { viewModel.clearDraft() },
                    onSaveQuick = { name, command, id -> viewModel.saveQuickCommand(name, command, id) },
                    onDeleteQuick = { id -> viewModel.deleteQuickCommand(id) },
                    onUseQuick = { command -> viewModel.setDraft(command) },
                    onClearHistory = { viewModel.clearActiveHistory() },
                    onDismissNotice = { activeVm?.dismissHistoryNotice() },
                    onOpenSessionPicker = { sessionPicker = true },
                    onOpenForwards = { forwardSheet = true },
                    onPair = { port, code -> activeVm?.pair(port, code) },
                    onDismissPairing = { activeVm?.dismissPairing() },
                    onCopySelection = { copySelection() },
                    onSelectAll = { selectAll() },
                    onPasteClipboard = { pasteClipboard() },
                    onOpenTextSelection = {
                        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        imm?.hideSoftInputFromWindow(terminalWebView.windowToken, 0)
                        terminalWebView.clearFocus()
                        terminalWebView.requestAllText { all -> textSelectionDialog = all }
                    }
                )
                if (sessionPicker) {
                    SessionPickerSheet(
                        sessions = multi.sessions,
                        tabs = multi.tabs,
                        activeId = multi.activeId,
                        onDismiss = { sessionPicker = false },
                        onSelect = { id ->
                            sessionPicker = false
                            viewModel.open(id)
                        },
                        onClose = { id -> viewModel.close(id) }
                    )
                }
                if (forwardSheet && activeVm != null && state.session?.protocol == SessionProtocol.SSH) {
                    PortForwardSheet(
                        title = state.session?.name ?: "SSH 会话",
                        forwards = forwards,
                        connected = state.status == SshStatus.Connected,
                        onDismiss = { forwardSheet = false },
                        onSave = { rule: PortForward -> activeVm.saveForward(rule) },
                        onDelete = { ruleId: String -> activeVm.deleteForward(ruleId) },
                        onToggle = { rule: PortForward -> activeVm.setForwardEnabled(rule.id, !rule.enabled) }
                    )
                }
                textSelectionDialog?.let { terminalText ->
                    TerminalTextSelectionDialog(
                        text = terminalText,
                        onDismiss = {
                            textSelectionDialog = null
                            refocusTerminalSoon()
                        }
                    )
                }
            }
        }

        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        viewModel.start(sessionId)
    }

    private fun attachActiveSession(replay: Boolean) {
        val vm = viewModel.active() ?: return
        val id = vm.state.value.session?.id ?: return
        val same = attachedSessionId == id
        val snapshot: TerminalSnapshot? = if (replay || !same) vm.snapshotState() else null
        attachedSessionId = id
        outputJob?.cancel()
        if (snapshot != null) {
            lastSeq = snapshot.seq
            if (snapshot.bytes.isNotEmpty()) {
                terminalWebView.replaceOutput(snapshot.bytes)
            } else {
                terminalWebView.reset()
            }
        }
        outputJob = lifecycleScope.launch {
            vm.output.collect { chunk ->
                if (chunk.generation != vm.state.value.generation) return@collect
                if (chunk.seq <= lastSeq) return@collect
                lastSeq = chunk.seq
                terminalWebView.writeBytes(chunk.bytes)
            }
        }
    }

    private fun copySelection() {
        terminalWebView.requestSelection { text ->
            val content = text.ifBlank { selectionText }
            if (content.isBlank()) return@requestSelection
            getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("Ashell terminal", content))
            selectionText = content
            terminalWebView.clearSelection()
        }
    }

    private fun selectAll() {
        terminalWebView.selectAllAndCopy { text ->
            selectionText = text
            if (text.isBlank()) return@selectAllAndCopy
            getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("Ashell terminal", text))
        }
    }

    private fun pasteClipboard() {
        val text = getSystemService(ClipboardManager::class.java)?.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(this)
            ?.toString()
            .orEmpty()
        if (text.isNotEmpty()) terminalWebView.pasteText(text)
    }

    override fun onResume() {
        super.onResume()
        OrientationSetting.apply(this)
        refocusTerminalSoon()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::terminalWebView.isInitialized) {
            refocusTerminalSoon()
        }
    }

    /** Focus can be swallowed while the window is still resuming; retry a few times. */
    private fun refocusTerminalSoon() {
        listOf(120L, 450L, 1000L).forEach { delay ->
            terminalWebView.postDelayed({ terminalWebView.focusTerminal() }, delay)
        }
    }

    override fun onDestroy() {
        outputJob?.cancel()
        if (::terminalWebView.isInitialized) {
            terminalWebView.destroyTerminal()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SESSION_ID = "session_id"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionPickerSheet(
    sessions: List<SshSession>,
    tabs: List<TerminalTab>,
    activeId: String?,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit
) {
    val openIds = tabs.map { it.id }.toSet()
    var adding by remember { mutableStateOf(false) }
    val openTabs = tabs
    val visible = if (adding) sessions else sessions.filter { it.id in openIds }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp)
                .padding(bottom = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (adding) "选择要新增连接的主机（${sessions.size} 个）"
                    else "切换终端会话（${openTabs.size} 个已打开）",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp)
                )
                if (adding) {
                    TextButton(onClick = { adding = false }) { Text("返回") }
                } else {
                    TextButton(onClick = { adding = true }) { Text("＋ 新增") }
                }
            }
            if (adding) {
                Text(
                    "从已保存连接中选择一个，将在当前终端新增一条并发连接；不会新建连接。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
            if (visible.isEmpty()) {
                Text(
                    if (adding) "还没有已保存的主机，请先在首页新建或导入 MobaXterm 配置。"
                    else "当前没有已打开的会话，点击「＋ 新增」选择主机。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }
            LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                items(visible, key = { it.id }) { item ->
                    val isOpen = item.id in openIds
                    val isActive = item.id == activeId
                    Surface(
                        onClick = { onSelect(item.id) },
                        color = if (isActive) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${item.identity} · ${item.groupLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isOpen) {
                                Text(
                                    if (isActive && !adding) "当前"
                                    else tabs.firstOrNull { it.id == item.id }?.statusText?.ifBlank { "已打开" }
                                        ?: "已打开",
                                    color = TerminalColors.Accent,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                )
                            }
                            if (isOpen && !isActive && !adding) {
                                IconButton(onClick = { onClose(item.id) }, modifier = Modifier.size(32.dp)) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "关闭会话",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalScreen(
    multi: MultiTerminalUiState,
    state: TerminalUiState,
    history: List<HistoryEntry>,
    quickCommands: List<QuickCommand>,
    draft: String,
    topVisible: Boolean,
    terminalWebView: TerminalWebView,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onAcceptHostKey: () -> Unit,
    onRejectHostKey: () -> Unit,
    onInputText: (String) -> Unit,
    onPaste: (String) -> Unit,
    onOpenSftp: () -> Unit,
    onSyncHistory: () -> Unit,
    onExecuteHistory: (String) -> Unit,
    onHistoryToQuick: (String) -> Boolean,
    onFillCommand: (String) -> Unit,
    onDraftChange: (String) -> Unit,
    onExecuteDraft: () -> Unit,
    onClearDraft: () -> Unit,
    onSaveQuick: (String, String, String?) -> Result<List<QuickCommand>>,
    onDeleteQuick: (String) -> Unit,
    onUseQuick: (String) -> Unit,
    onClearHistory: () -> Unit,
    onDismissNotice: () -> Unit,
    onOpenSessionPicker: () -> Unit,
    onOpenForwards: () -> Unit,
    onPair: (Int, String) -> Unit,
    onDismissPairing: () -> Unit,
    onCopySelection: () -> Unit,
    onSelectAll: () -> Unit,
    onPasteClipboard: () -> Unit,
    onOpenTextSelection: () -> Unit
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var confirmExit by remember { mutableStateOf(false) }
    var historySheet by remember { mutableStateOf(false) }
    var quickSheet by remember { mutableStateOf(false) }
    var selectionMenu by remember { mutableStateOf(false) }
    val connected = state.status == SshStatus.Connected
    val active = connected || state.status == SshStatus.Connecting
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    LaunchedEffect(state.historyNotice) {
        val notice = state.historyNotice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(notice)
        onDismissNotice()
    }
    LaunchedEffect(state.status) {
        if (state.status == SshStatus.Connected) {
            terminalWebView.focusTerminal()
        }
    }

    BackHandler(enabled = active) {
        confirmExit = true
    }

    Scaffold(
        containerColor = TerminalColors.Background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(TerminalColors.Background)
                .imePadding()
        ) {
            if (topVisible) {
                TerminalTopBar(
                    state = state,
                    connected = connected,
                    historyCount = history.size,
                    quickCount = quickCommands.size,
                    onBack = { confirmExit = true },
                    onRetry = onRetry,
                    onOpenSftp = onOpenSftp,
                    onSyncHistory = onSyncHistory,
                    onOpenHistory = { historySheet = true },
                    onOpenQuick = { quickSheet = true },
                    onCopy = onCopySelection,
                    onSelectAll = onSelectAll,
                    onPaste = onPasteClipboard,
                    openCount = multi.tabs.size,
                    onOpenSessions = onOpenSessionPicker,
                    onOpenForwards = onOpenForwards,
                    showSshActions = state.session?.protocol == SessionProtocol.SSH
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    // When the top bar is hidden (IME visible or reading scrollback) keep
                    // the terminal below the system status bar so prompt text is not covered.
                    .then(if (topVisible) Modifier else Modifier.statusBarsPadding())
            ) {
                AndroidView(
                    factory = { terminalWebView },
                    modifier = Modifier.fillMaxSize()
                )

                when (state.status) {
                    SshStatus.Idle, SshStatus.Connecting -> {
                        ConnectionOverlay(
                            title = if (state.loading) "正在读取会话…" else "正在连接",
                            body = state.session?.identity ?: "准备中",
                            progress = true,
                            primaryLabel = null,
                            onPrimary = null,
                            onBack = onBack
                        )
                    }

                    SshStatus.Failed, SshStatus.Disconnected -> {
                        ConnectionOverlay(
                            title = if (state.status == SshStatus.Disconnected) "连接已断开" else "连接失败",
                            body = state.error ?: "连接未建立。",
                            progress = false,
                            primaryLabel = "重试",
                            onPrimary = onRetry,
                            onBack = onBack
                        )
                    }

                    SshStatus.Connected -> Unit
                }
            }

            if (draft.isNotEmpty() && state.session != null) {
                CommandDraftBar(
                    draft = draft,
                    connected = connected,
                    onChange = onDraftChange,
                    onExecute = onExecuteDraft,
                    onClear = onClearDraft
                )
            }

            if (connected) {
                ExtraKeysBar(
                    imeVisible = imeVisible,
                    onKey = onInputText,
                    onPasteClick = onPasteClipboard,
                    onSelectionMenu = {
                        selectionMenu = !selectionMenu
                    }
                )
                if (selectionMenu) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(TerminalColors.Surface)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ExtraKey(label = "选择文本", onClick = {
                            onOpenTextSelection()
                            selectionMenu = false
                        })
                        ExtraKey(label = "复制全部", onClick = {
                            onSelectAll()
                            selectionMenu = false
                        })
                        ExtraKey(label = "复制选中", onClick = {
                            onCopySelection()
                            selectionMenu = false
                        })
                        ExtraKey(label = "粘贴", onClick = {
                            onPasteClipboard()
                            selectionMenu = false
                        })
                    }
                }
            }
        }
    }

    if (historySheet) {
        HistoryCommandSheet(
            history = history,
            connected = connected,
            onDismiss = { historySheet = false },
            onExecute = { command ->
                historySheet = false
                onExecuteHistory(command)
            },
            onFill = { command ->
                historySheet = false
                onFillCommand(command)
            },
            onToQuick = onHistoryToQuick,
            onClear = onClearHistory
        )
    }
    if (quickSheet) {
        QuickCommandSheet(
            quickCommands = quickCommands,
            connected = connected,
            onDismiss = { quickSheet = false },
            onUse = { command ->
                quickSheet = false
                onUseQuick(command)
            },
            onExecute = { command ->
                quickSheet = false
                onExecuteHistory(command)
            },
            onSave = onSaveQuick,
            onDelete = onDeleteQuick
        )
    }

    if (state.pairingRequired) {
        var pairPort by remember { mutableStateOf("") }
        var pairCode by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onDismissPairing,
            title = { Text("无线调试配对") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "目标设备要求先配对。请在目标设备的「无线调试」页面查看配对端口和 6 位配对码。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "目标：${state.session?.host.orEmpty()}:${state.session?.port ?: 0}",
                        style = MaterialTheme.typography.labelMedium,
                        color = TerminalColors.Muted
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = pairPort,
                        onValueChange = { pairPort = it.filter { ch -> ch.isDigit() }.take(5) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("配对端口") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pairCode,
                        onValueChange = { pairCode = it.filter { ch -> ch.isDigit() }.take(6) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("6 位配对码") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    state.pairingMessage?.let { message ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = TerminalColors.Error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val port = pairPort.trim().toIntOrNull()
                        if (port != null && pairCode.isNotBlank()) onPair(port, pairCode.trim())
                    },
                    enabled = !state.pairingBusy &&
                        pairPort.trim().toIntOrNull() in 1..65535 && pairCode.isNotBlank()
                ) { Text(if (state.pairingBusy) "配对中…" else "配对并连接") }
            },
            dismissButton = {
                TextButton(onClick = onDismissPairing) { Text("取消") }
            }
        )
    }

    if (state.hostKeyPrompt != null) {
        AlertDialog(
            onDismissRequest = onRejectHostKey,
            title = { Text("确认服务器身份") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text("首次连接这台服务器，请核对下面的主机指纹。", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    Surface(color = TerminalColors.Surface, shape = RoundedCornerShape(12.dp)) {
                        Text(
                            text = state.hostKeyPrompt,
                            modifier = Modifier.padding(12.dp),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp,
                            color = TerminalColors.Text
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("接受后会记住这台服务器的密钥；之后密钥若变化，Ashell 会拒绝连接。", style = MaterialTheme.typography.bodySmall, color = TerminalColors.Muted)
                }
            },
            confirmButton = { TextButton(onClick = onAcceptHostKey) { Text("信任并继续") } },
            dismissButton = { TextButton(onClick = onRejectHostKey) { Text("取消") } }
        )
    }

    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("断开全部连接？") },
            text = { Text("返回后 ${multi.tabs.size} 个已打开会话都会断开。") },
            confirmButton = {
                TextButton(onClick = { confirmExit = false; onBack() }) { Text("断开并返回") }
            },
            dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("继续连接") } }
        )
    }
}

@Composable
private fun TerminalTopBar(
    state: TerminalUiState,
    connected: Boolean,
    historyCount: Int,
    quickCount: Int,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpenSftp: () -> Unit,
    onSyncHistory: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenQuick: () -> Unit,
    onCopy: () -> Unit,
    onSelectAll: () -> Unit,
    onPaste: () -> Unit,
    openCount: Int,
    onOpenSessions: () -> Unit,
    onOpenForwards: () -> Unit,
    showSshActions: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(TerminalColors.Surface)
            .statusBarsPadding()
            .padding(start = 2.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
            Icon(
                imageVector = Icons.Default.ArrowBack,
                contentDescription = "返回",
                tint = TerminalColors.Text,
                modifier = Modifier.size(20.dp)
            )
        }
        // The title is the session switcher: tap to pick another open SSH session
        // or start a new one; there is deliberately no extra tab strip.
        Surface(
            onClick = onOpenSessions,
            color = ComposeColor.Transparent,
            modifier = Modifier.weight(1f)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, top = 3.dp, bottom = 3.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = state.session?.name ?: "终端",
                    color = TerminalColors.Text,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = "切换或新建会话",
                    tint = TerminalColors.Accent,
                    modifier = Modifier.size(18.dp)
                )
                if (openCount > 1) {
                    Spacer(Modifier.width(4.dp))
                    Surface(
                        color = TerminalColors.Accent.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = "$openCount",
                            color = TerminalColors.Accent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                }
            }
        }
        TopBarAction(icon = TerminalIcons.History, label = "历史命令 ($historyCount)", onClick = onOpenHistory)
        TopBarAction(icon = TerminalIcons.Quick, label = "快速命令 ($quickCount)", onClick = onOpenQuick)
        if (showSshActions) {
            TopBarAction(icon = TerminalIcons.Folder, label = "SFTP 文件", enabled = connected, onClick = onOpenSftp)
            TopBarAction(icon = TerminalIcons.Forward, label = "端口转发", onClick = onOpenForwards)
            TopBarAction(
                icon = TerminalIcons.Sync,
                label = if (state.historySyncing) "正在合并 history…" else "同步 history",
                enabled = !state.historySyncing,
                highlighted = state.historySyncing,
                onClick = onSyncHistory
            )
        }
        TopBarAction(icon = Icons.Default.Refresh, label = "重新连接", onClick = onRetry)
        Spacer(Modifier.width(4.dp))
        StatusBadge(state.status, state.statusText)
    }
}

@Composable
private fun TopBarAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(30.dp)) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = when {
                highlighted -> TerminalColors.Accent
                enabled -> TerminalColors.Text
                else -> TerminalColors.Muted.copy(alpha = 0.35f)
            },
            modifier = Modifier.size(17.dp)
        )
    }
}

@Composable
private fun StatusBadge(status: SshStatus, label: String) {
    val color = when (status) {
        SshStatus.Connected -> TerminalColors.Success
        SshStatus.Connecting -> TerminalColors.Warning
        SshStatus.Failed -> TerminalColors.Error
        SshStatus.Disconnected, SshStatus.Idle -> TerminalColors.Muted
    }
    Surface(color = color.copy(alpha = 0.14f), shape = RoundedCornerShape(50)) {
        Row(modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(6.dp).background(color, CircleShape))
            Spacer(Modifier.width(5.dp))
            Text(
                text = label.ifBlank { "空闲" },
                color = color,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ConnectionOverlay(
    title: String,
    body: String,
    progress: Boolean,
    primaryLabel: String?,
    onPrimary: (() -> Unit)?,
    onBack: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TerminalColors.Background.copy(alpha = 0.92f)),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = TerminalColors.Surface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (progress) {
                    CircularProgressIndicator(color = TerminalColors.Accent, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.height(14.dp))
                }
                Text(title, color = TerminalColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(body, color = TerminalColors.Muted, fontSize = 12.5.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onBack) { Text("返回") }
                    if (primaryLabel != null && onPrimary != null) {
                        Button(onClick = onPrimary) { Text(primaryLabel) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtraKeysBar(
    imeVisible: Boolean,
    onKey: (String) -> Unit,
    onPasteClick: () -> Unit,
    onSelectionMenu: () -> Unit
) {
    val keys = listOf(
        "Esc" to "\u001B",
        "Tab" to "\t",
        "Ctrl+C" to "\u0003",
        "Ctrl+D" to "\u0004",
        "Ctrl+L" to "\u000C",
        "←" to "\u001B[D",
        "↑" to "\u001B[A",
        "↓" to "\u001B[B",
        "→" to "\u001B[C"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(TerminalColors.Surface)
            .then(if (imeVisible) Modifier else Modifier.navigationBarsPadding())
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        keys.forEach { (label, value) -> ExtraKey(label = label) { onKey(value) } }
        ExtraKey(label = "选择/复制", onClick = onSelectionMenu)
        ExtraKey(label = "粘贴", onClick = onPasteClick)
    }
}

@Composable
private fun ExtraKey(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        color = TerminalColors.Key,
        contentColor = TerminalColors.Text
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

class TerminalWebView(
    context: Context,
    private val callbacks: Callbacks
) : WebView(context) {
    interface Callbacks {
        fun onReady(reloaded: Boolean)
        fun onInput(bytes: ByteArray)
        fun onResize(cols: Int, rows: Int)
        fun onScroll(atBottom: Boolean)
        fun onSelectionChange(text: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pending = ArrayDeque<ByteArray>()
    private var ready = false
    private var loadedOnce = false
    private var reloading = false
    private var focusToken = 0

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(Color.rgb(11, 15, 20))
        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            allowFileAccess = true
            allowContentAccess = false
            blockNetworkLoads = true
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(false)
            mediaPlaybackRequiresUserGesture = true
        }
        webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                ready = false
                if (loadedOnce) {
                    pending.clear()
                    reloading = true
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                super.onReceivedError(view, request, error)
            }
        }
        addJavascriptInterface(Bridge(), "Ashell")
        loadUrl("file:///android_asset/terminal.html")
    }

    inner class Bridge {
        @JavascriptInterface
        fun onReady() {
            mainHandler.post {
                val reloaded = loadedOnce
                loadedOnce = true
                ready = true
                reloading = false
                if (reloaded) pending.clear() else flushPending()
                callbacks.onReady(reloaded)
            }
        }

        @JavascriptInterface
        fun onInput(base64: String) {
            val bytes = try {
                Base64.decode(base64, Base64.DEFAULT)
            } catch (_: Exception) {
                return
            }
            callbacks.onInput(bytes)
        }

        @JavascriptInterface
        fun onResize(cols: Int, rows: Int) {
            callbacks.onResize(cols, rows)
        }

        @JavascriptInterface
        fun onTerminalScroll(atBottom: Boolean) {
            mainHandler.post { callbacks.onScroll(atBottom) }
        }

        @JavascriptInterface
        fun onSelectionChange(text: String) {
            mainHandler.post { callbacks.onSelectionChange(text) }
        }

        @JavascriptInterface
        fun onDebug(message: String) {
            if (BuildConfig.ENABLE_TERMINAL_DIAGNOSTICS) {
                android.util.Log.d("AshellTerminal", message)
            }
        }
    }

    fun writeBytes(bytes: ByteArray) {
        if (!ready) {
            if (!loadedOnce) pending.addLast(bytes.copyOf())
            return
        }
        evaluateJavascript(
            "window.termWriteBase64('${Base64.encodeToString(bytes, Base64.NO_WRAP)}')",
            null
        )
    }

    /** Replaces the active terminal buffer when switching sessions. */
    fun replaceOutput(bytes: ByteArray) {
        if (!ready) return
        val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
        evaluateJavascript(
            "(function(){try{window.termReset();window.termWriteBase64('$encoded');return 'ok';}catch(e){return 'ERR:'+e.message;}})()",
            null
        )
    }

    fun reset() {
        pending.clear()
        if (ready) evaluateJavascript("window.termReset()", null)
    }

    fun inputText(text: String) {
        if (!ready) return
        val encoded = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        evaluateJavascript("window.termInputBase64('$encoded')", null)
    }

    fun pasteText(text: String) {
        if (!ready) return
        val encoded = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        evaluateJavascript("window.termPasteBase64('$encoded')", null)
    }

    private fun decodeJsString(value: String?): String {
        if (value == null) return ""
        return runCatching {
            val parsed = JSONTokener(value).nextValue()
            if (parsed is String) parsed else value
        }.getOrDefault(value)
    }

    fun requestSelection(onResult: (String) -> Unit) {
        if (!ready) {
            onResult("")
            return
        }
        evaluateJavascript("window.termGetSelection && window.termGetSelection()") { value ->
            onResult(decodeJsString(value))
        }
    }

    fun selectAllAndCopy(onResult: (String) -> Unit) {
        if (!ready) {
            onResult("")
            return
        }
        evaluateJavascript("window.termSelectAll && window.termSelectAll()") { value ->
            onResult(decodeJsString(value))
        }
    }

    /** Fetches the whole terminal buffer (including scrollback) for detailed text selection. */
    fun requestAllText(onResult: (String) -> Unit) {
        if (!ready) {
            onResult("")
            return
        }
        evaluateJavascript("window.termAllText ? window.termAllText() : ''") { value ->
            onResult(decodeJsString(value))
        }
    }

    fun clearSelection() {
        if (ready) evaluateJavascript("window.termClearSelection && window.termClearSelection()", null)
    }

    fun focusTerminal() {
        if (!ready || reloading) return
        requestFocus()
        val token = ++focusToken
        var answered = false
        postDelayed({
            if (!answered && token == focusToken && ready && !reloading) {
                reloadPage()
            }
        }, 700)
        evaluateJavascript(
            "(function(){try{if(typeof window.termFocus!=='function'){return 'MISSING';}window.termFocus();var a=document.activeElement;return JSON.stringify({tag:a&&a.tagName,cls:a&&a.className});}catch(e){return 'ERR:'+e.message;}})()"
        ) { value ->
            answered = true
            if (token != focusToken) return@evaluateJavascript
            if (value == null || value.contains("MISSING") || value.contains("ERR:")) {
                reloadPage()
            } else {
                postDelayed({ showSoftKeyboard(0) }, 120)
            }
        }
    }

    private fun showSoftKeyboard(attempt: Int) {
        if (!ready || reloading || !isFocused) return
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        if (attempt < 2) {
            postDelayed({
                if (ready && isFocused && !imm.isAcceptingText) showSoftKeyboard(attempt + 1)
            }, 220)
        }
    }

    private fun reloadPage() {
        if (reloading || !loadedOnce) return
        reloading = true
        ready = false
        pending.clear()
        reload()
    }

    fun destroyTerminal() {
        removeJavascriptInterface("Ashell")
        stopLoading()
        destroy()
    }

    private fun flushPending() {
        while (pending.isNotEmpty()) {
            val bytes = pending.removeFirst()
            evaluateJavascript(
                "window.termWriteBase64('${Base64.encodeToString(bytes, Base64.NO_WRAP)}')",
                null
            )
        }
    }
}
