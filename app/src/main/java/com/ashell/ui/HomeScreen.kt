package com.ashell.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ashell.TerminalActivity
import com.ashell.data.AppSettings
import com.ashell.data.ImportResult
import com.ashell.data.ForwardRuntime
import com.ashell.data.HostSection
import com.ashell.data.MobaSyncConfig
import com.ashell.data.PortForward
import com.ashell.data.PortForwardStore
import com.ashell.data.SessionProtocol
import com.ashell.data.ShellShortcut
import com.ashell.data.ShellShortcutStore
import com.ashell.data.ShortcutKind
import com.ashell.data.SshSession
import com.ashell.data.Vault
import com.ashell.sftp.SftpActivity
import com.ashell.sftp.SftpSyncRunner
import com.ashell.ssh.KnownHostsStore
import com.ashell.shortcut.AdbRemoteActivity
import com.ashell.shortcut.ShortcutPublisher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private data class PendingImport(val uri: Uri, val name: String)

private sealed interface EditTarget {
    data class New(val section: HostSection) : EditTarget
    data class Existing(val session: SshSession, val section: HostSection) : EditTarget
}

private data class GroupNode(
    val name: String,
    val path: List<String>,
    val key: String,
    val children: List<GroupNode>,
    val sessions: List<SshSession>,
    val totalCount: Int
)

private class GroupBuilder {
    val children = LinkedHashMap<String, GroupBuilder>()
    val sessions = mutableListOf<SshSession>()
    var total = 0
}

private sealed interface HomeRow {
    data class Group(val node: GroupNode, val depth: Int, val expanded: Boolean) : HomeRow
    data class Session(val session: SshSession, val depth: Int) : HomeRow
}

@Composable
fun AshellApp(viewModel: VaultViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    val homeListState = rememberLazyListState()
    val homeTopVisible = rememberTopVisible(homeListState)
    var forceLandscape by remember { mutableStateOf(OrientationSetting.isForced(context)) }

    var query by rememberSaveable { mutableStateOf("") }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var editorTarget by remember { mutableStateOf<EditTarget?>(null) }
    var pendingImport by remember { mutableStateOf<PendingImport?>(null) }
    var pendingOverwrite by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var importNotes by remember { mutableStateOf<List<String>?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var clearSectionConfirm by remember { mutableStateOf<HostSection?>(null) }
    var showSyncConfig by remember { mutableStateOf(false) }
    var pendingSyncConfig by remember { mutableStateOf<MobaSyncConfig?>(null) }
    var showShortcuts by remember { mutableStateOf(false) }
    var autoHistorySync by remember { mutableStateOf(AppSettings.autoHistorySync(context)) }
    var shortcutsRevision by remember { mutableStateOf(0) }
    var syncBusy by remember { mutableStateOf(false) }
    var pickedSyncPath by remember { mutableStateOf<String?>(null) }
    var hostKeyPrompt by remember { mutableStateOf<String?>(null) }
    val pendingHostKey = remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val syncRunner = remember(context) { SftpSyncRunner(KnownHostsStore(context.applicationContext)) }
    val forwardStore = remember(context) { PortForwardStore(context.applicationContext) }
    val shortcutStore = remember(context) { ShellShortcutStore(context.applicationContext) }
    val shortcuts = remember(shortcutsRevision) { shortcutStore.load() }
    var forwardSession by remember { mutableStateOf<SshSession?>(null) }
    var forwardRevision by remember { mutableStateOf(0) }

    val vault = state.vault
    val activeSessions = vault?.sessions.orEmpty()
    val selected = vault?.sessions?.firstOrNull { it.id == selectedId }

    fun sectionOf(session: SshSession): HostSection =
        if (vault?.localSessions?.any { it.id == session.id } == true) {
            HostSection.Local
        } else {
            HostSection.Moba
        }

    fun launchShortcut(shortcut: ShellShortcut) {
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            if (shortcut.kind == ShortcutKind.Command) Intent.FLAG_ACTIVITY_MULTIPLE_TASK else 0
        context.startActivity(
            ShortcutPublisher.runIntent(context, shortcut.id)
                .addFlags(flags)
        )
    }

    val syncPicker = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            pickedSyncPath = result.data?.getStringExtra(SftpActivity.RESULT_PATH)
        }
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingImport = PendingImport(
                uri = uri,
                name = queryDisplayName(context, uri) ?: "MobaXterm.ini"
            )
        }
    }

    fun launchPicker() {
        picker.launch(arrayOf("*/*"))
    }

    fun launchSyncBrowser(sessionId: String, initialPath: String) {
        syncPicker.launch(
            Intent(context, SftpActivity::class.java)
                .putExtra(SftpActivity.EXTRA_SESSION_ID, sessionId)
                .putExtra(SftpActivity.EXTRA_INITIAL_PATH, initialPath)
                .putExtra(SftpActivity.EXTRA_PICK_MODE, true)
        )
    }

    fun executeSync(source: MobaSyncConfig) {
        val current = viewModel.state.value.vault ?: return
        syncBusy = true
        scope.launch {
            val result = syncRunner.sync(current.copy(syncConfig = source)) { message ->
                val deferred = CompletableDeferred<Boolean>()
                pendingHostKey.value?.complete(false)
                pendingHostKey.value = deferred
                hostKeyPrompt = message
                try {
                    deferred.await()
                } finally {
                    hostKeyPrompt = null
                    pendingHostKey.value = null
                }
            }
            syncBusy = false
            result.onSuccess { imported ->
                    viewModel.applySyncedVault(imported.vault, imported.portForwards)
                    query = ""
                    expanded.clear()
                scope.launch { snackbarHostState.showSnackbar(imported.summary) }
                if (imported.vault.importWarnings.isNotEmpty()) {
                    importNotes = imported.vault.importWarnings
                }
            }.onFailure {
                errorMessage = "SFTP 同步失败：${it.message ?: "未知错误"}"
            }
        }
    }

    fun runOneTapSync(configOverride: MobaSyncConfig? = null) {
        val current = viewModel.state.value.vault ?: return
        if (syncBusy) return
        val source = configOverride ?: current.syncConfig ?: return
        if (source.masterPassword.isEmpty()) {
            pendingSyncConfig = source
            return
        }
        executeSync(source)
    }

    fun startImport(pending: PendingImport, masterPassword: String) {
        pendingImport = null
        scope.launch {
            val bytesResult = withContext(Dispatchers.IO) {
                runCatching {
                    val input = context.contentResolver.openInputStream(pending.uri)
                        ?: error("无法打开所选文件。")
                    input.use { stream ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_CONFIG_BYTES) {
                                error("配置文件超过 10 MB，已拒绝导入。")
                            }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                }
            }
            bytesResult.onSuccess { bytes ->
                viewModel.importConfig(bytes, pending.name, masterPassword) { result ->
                    result.onSuccess { imported ->
                        query = ""
                        expanded.clear()
                        scope.launch { snackbarHostState.showSnackbar(imported.summary) }
                        if (imported.vault.importWarnings.isNotEmpty()) {
                            importNotes = imported.vault.importWarnings
                        }
                    }.onFailure {
                        errorMessage = it.message ?: "导入失败。"
                    }
                }
            }.onFailure {
                errorMessage = it.message ?: "无法读取配置文件。"
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (homeTopVisible || vault == null) HomeTopBar(
                importing = state.importing,
                syncBusy = syncBusy,
                hasSyncConfig = vault?.syncConfig != null,
                onImport = {
                    if (vault != null && vault.mobaSessions.isNotEmpty()) {
                        pendingOverwrite = true
                    } else {
                        launchPicker()
                    }
                },
                onNew = { editorTarget = EditTarget.New(HostSection.Local) },
                onAbout = { showAbout = true },
                onClear = { showClearConfirm = true },
                onSync = { runOneTapSync() },
                onSyncSettings = { showSyncConfig = true },
                onClearLocal = { clearSectionConfirm = HostSection.Local },
                onClearImported = { clearSectionConfirm = HostSection.Moba },
                onShortcuts = { showShortcuts = true },
                autoHistorySync = autoHistorySync,
                onAutoHistorySyncChange = { enabled ->
                    autoHistorySync = enabled
                    AppSettings.setAutoHistorySync(context, enabled)
                },
                forceLandscape = forceLandscape,
                onForceLandscapeChange = { enabled ->
                    forceLandscape = enabled
                    OrientationSetting.setForced(context, enabled)
                    OrientationSetting.applyTo(context)
                }
            )
        },
        floatingActionButton = {
            if (vault != null) {
                ExtendedFloatingActionButton(
                    onClick = { editorTarget = EditTarget.New(HostSection.Local) },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = {
                        Text("新建连接")
                    },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                state.loading -> LoadingVault()
                vault == null || activeSessions.isEmpty() -> EmptyVault(
                    onImport = { launchPicker() },
                    onNew = { editorTarget = EditTarget.New(HostSection.Local) }
                )
                else -> VaultContent(
                    vault = vault,
                    sessions = activeSessions,
                    shortcuts = shortcuts,
                    listState = homeListState,
                    query = query,
                    onQueryChange = { query = it },
                    expanded = expanded,
                    onToggleGroup = { key ->
                        expanded[key] = !(expanded[key] ?: false)
                    },
                    onSessionClick = { selectedId = it.id },
                    onRunShortcut = { launchShortcut(it) },
                    onManageShortcuts = { showShortcuts = true }
                )
            }

            if (state.importing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x99000000)),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 3.dp
                            )
                            Spacer(Modifier.width(14.dp))
                            Text("正在解密并导入…", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }

    if (pendingImport != null) {
        ImportPasswordDialog(
            pending = pendingImport!!,
            onDismiss = { pendingImport = null },
            onConfirm = { password ->
                val pending = pendingImport ?: return@ImportPasswordDialog
                startImport(pending, password)
            }
        )
    }

    if (selected != null) {
        val forwardCount = remember(selected.id, forwardRevision) { forwardStore.load(selected.id).size }
        val selectedSection = sectionOf(selected)
        SessionDetailSheet(
            session = selected,
            section = selectedSection,
            forwardCount = forwardCount,
            localCopyExists = vault?.localSessions?.any {
                it.protocol == selected.protocol && it.host == selected.host &&
                    it.port == selected.port && it.username == selected.username
            } == true,
            onDismiss = { selectedId = null },
            onConnect = {
                val id = selected.id
                selectedId = null
                context.startActivity(
                    Intent(context, TerminalActivity::class.java)
                        .putExtra(TerminalActivity.EXTRA_SESSION_ID, id)
                )
            },
            onEdit = {
                editorTarget = EditTarget.Existing(selected, selectedSection)
                selectedId = null
            },
            onPortForwards = {
                forwardSession = selected
                selectedId = null
            },
            onCopyToLocal = {
                val id = selected.id
                selectedId = null
                viewModel.copyToLocal(id) {
                    scope.launch {
                        snackbarHostState.showSnackbar("已复制到「本地」分组，不受导入同步影响")
                    }
                }
            }
        )
    }

    forwardSession?.let { target ->
        val rules = remember(target.id, forwardRevision) { forwardStore.load(target.id) }
        PortForwardSheet(
            title = target.name,
            forwards = rules.map { rule ->
                ForwardRuntime(
                    rule = rule,
                    active = false,
                    message = if (rule.enabled) "连接会话后自动启动" else "已停用"
                )
            },
            connected = false,
            onDismiss = {
                forwardSession = null
                forwardRevision++
            },
            onSave = { rule: PortForward ->
                forwardStore.upsert(target.id, rule)
                forwardRevision++
            },
            onDelete = { ruleId: String ->
                forwardStore.delete(target.id, ruleId)
                forwardRevision++
            },
            onToggle = { rule: PortForward ->
                forwardStore.upsert(target.id, rule.copy(enabled = !rule.enabled))
                forwardRevision++
            }
        )
    }

    if (showShortcuts) {
        ShellShortcutPanel(
            sessions = vault?.sessions.orEmpty(),
            onDismiss = {
                showShortcuts = false
                shortcutsRevision++
            },
            onChanged = { shortcutsRevision++ }
        )
    }

    editorTarget?.let { target ->
        val targetSection = when (target) {
            is EditTarget.New -> target.section
            is EditTarget.Existing -> sectionOf(target.session)
        }
        SessionEditorSheet(
            target = target,
            section = targetSection,
            onDismiss = { editorTarget = null },
            onSave = { session ->
                viewModel.saveSession(session, targetSection) {
                    editorTarget = null
                    scope.launch { snackbarHostState.showSnackbar("会话已保存") }
                }
            },
            onDelete = { id ->
                viewModel.deleteSession(id, targetSection)
                editorTarget = null
                selectedId = null
                scope.launch { snackbarHostState.showSnackbar("会话已删除") }
            }
        )
    }

    if (pendingOverwrite) {
        AlertDialog(
            onDismissRequest = { pendingOverwrite = false },
            title = { Text("重新导入 MobaXterm 配置？") },
            text = { Text("只会替换「导入」分组中的会话；「本地」分组中的连接不会被覆盖。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingOverwrite = false
                        launchPicker()
                    }
                ) { Text("继续导入") }
            },
            dismissButton = {
                TextButton(onClick = { pendingOverwrite = false }) { Text("取消") }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("清空本地数据？") },
            text = { Text("会删除已导入的会话、手工修改和已信任的服务器主机密钥。原始 MobaXterm.ini 不会被修改。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        viewModel.clearAll()
                        selectedId = null
                        editorTarget = null
                        query = ""
                        expanded.clear()
                        scope.launch { snackbarHostState.showSnackbar("本地数据已清空") }
                    }
                ) { Text("清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            }
        )
    }

    importNotes?.let { notes ->
        AlertDialog(
            onDismissRequest = { importNotes = null },
            title = { Text("导入完成") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    notes.forEach { note ->
                        Row(modifier = Modifier.padding(vertical = 4.dp)) {
                            Icon(
                                Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(note, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { importNotes = null }) { Text("知道了") }
            }
        )
    }

    if (showAbout) {
        AboutDialog(onDismiss = { showAbout = false })
    }

    if (showSyncConfig) {
        SyncConfigDialog(
            vault = vault,
            pickedPath = pickedSyncPath,
            onDismiss = {
                showSyncConfig = false
                pickedSyncPath = null
            },
            onBrowseRemote = { sessionId, path -> launchSyncBrowser(sessionId, path) },
            onSave = { config ->
                viewModel.saveSyncConfig(config)
                showSyncConfig = false
                pickedSyncPath = null
                scope.launch { snackbarHostState.showSnackbar("同步源已保存，可点顶部「同步」一键导入") }
            },
            onSaveAndSync = { config ->
                viewModel.saveSyncConfig(config)
                showSyncConfig = false
                pickedSyncPath = null
                runOneTapSync(config)
            }
        )
    }

    pendingSyncConfig?.let { config ->
        SyncPasswordDialog(
            config = config,
            onDismiss = { pendingSyncConfig = null },
            onConfirm = { masterPassword ->
                pendingSyncConfig = null
                executeSync(config.copy(masterPassword = masterPassword))
            }
        )
    }

    hostKeyPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { pendingHostKey.value?.complete(false) },
            title = { Text("确认同步源服务器") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = prompt,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingHostKey.value?.complete(true) }) {
                    Text("信任并继续")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingHostKey.value?.complete(false) }) { Text("取消") }
            }
        )
    }

    if (syncBusy) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99000000)),
            contentAlignment = Alignment.Center
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(14.dp))
                    Text("正在通过 SFTP 同步 MobaXterm 配置…", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }

    errorMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { errorMessage = null },
            title = { Text("导入失败") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { errorMessage = null }) { Text("关闭") }
            }
        )
    }

    clearSectionConfirm?.let { targetSection ->
        AlertDialog(
            onDismissRequest = { clearSectionConfirm = null },
            title = {
                Text(
            if (targetSection == HostSection.Local) "清空「本地」分组？"
                    else "清空 MobaXterm 分区？"
                )
            },
            text = {
                Text(
                    if (targetSection == HostSection.Local) {
                        "会删除安卓本地分区中的所有主机和复制到本地的副本，MobaXterm 分区不受影响。"
                    } else {
                        "会清空已导入的 MobaXterm 会话和同步设置，安卓本地分区不受影响。"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearSection(targetSection)
                        clearSectionConfirm = null
                        selectedId = null
                        editorTarget = null
                        query = ""
                        expanded.clear()
                        scope.launch { snackbarHostState.showSnackbar("已清空该分区") }
                    }
                ) { Text("清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { clearSectionConfirm = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun HomeTopBar(
    importing: Boolean,
    syncBusy: Boolean,
    hasSyncConfig: Boolean,
    onImport: () -> Unit,
    onNew: () -> Unit,
    onAbout: () -> Unit,
    onClear: () -> Unit,
    onSync: () -> Unit,
    onSyncSettings: () -> Unit,
    onClearLocal: () -> Unit,
    onClearImported: () -> Unit,
    onShortcuts: () -> Unit,
    autoHistorySync: Boolean,
    onAutoHistorySyncChange: (Boolean) -> Unit,
    forceLandscape: Boolean,
    onForceLandscapeChange: (Boolean) -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Ashell",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "SSH / Telnet / ADB 连接管理",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (hasSyncConfig) {
                Surface(
                    onClick = onSync,
                    enabled = !syncBusy && !importing,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.padding(end = 4.dp)
                ) {
                    Text(
                        text = if (syncBusy) "同步中…" else "一键同步",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            IconButton(onClick = onImport, enabled = !importing) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = "导入 MobaXterm 配置",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            IconButton(onClick = onShortcuts) {
                Icon(
                    TerminalIcons.Quick,
                    contentDescription = "管理快捷指令",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }, enabled = !importing) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = "更多",
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("一键同步设置") },
                        onClick = {
                            menuOpen = false
                            onSyncSettings()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("重新导入 MobaXterm.ini") },
                        onClick = {
                            menuOpen = false
                            onImport()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("手动新建连接") },
                        onClick = {
                            menuOpen = false
                            onNew()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("自动同步 history") },
                        trailingIcon = {
                            Switch(
                                checked = autoHistorySync,
                                onCheckedChange = null
                            )
                        },
                        onClick = { onAutoHistorySyncChange(!autoHistorySync) }
                    )
                    DropdownMenuItem(
                        text = { Text("强制横屏") },
                        trailingIcon = {
                            Switch(
                                checked = forceLandscape,
                                onCheckedChange = null
                            )
                        },
                        onClick = { onForceLandscapeChange(!forceLandscape) }
                    )
                    DropdownMenuItem(
                        text = { Text("导入说明与限制") },
                        onClick = {
                            menuOpen = false
                            onAbout()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text("清空「本地」分组")
                        },
                        onClick = {
                            menuOpen = false
                            onClearLocal()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("清空「导入」分组") },
                        onClick = {
                            menuOpen = false
                            onClearImported()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("清空全部数据") },
                        onClick = {
                            menuOpen = false
                            onClear()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun LoadingVault() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(14.dp))
            Text(
                "正在打开本地配置库…",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun EmptyVault(
    onImport: () -> Unit,
    onNew: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(82.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                ">_",
                color = MaterialTheme.colorScheme.primary,
                fontFamily = FontFamily.Monospace,
                fontSize = 27.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(22.dp))
        Text(
            "连接与快捷指令",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "新建 SSH / Telnet / ADB / 安卓本机连接，或导入 MobaXterm.ini；所有连接按「本地」和「导入」分组显示。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 21.sp
        )
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = onImport,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(15.dp)
        ) {
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("导入 MobaXterm.ini")
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onNew,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(15.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("新建连接")
        }
        Spacer(Modifier.height(26.dp))
        FeatureLine("分组类别", "「本地」与「导入」并列展示，导入保留原有文件夹层级")
        FeatureLine("账号与密码", "支持 [Credentials] / [Passwords]，主密码只用于本次解密")
        FeatureLine("本机加密保存", "会话和密码由 Android Keystore 密钥加密，不上传到云端")
        Spacer(Modifier.height(12.dp))
        Text(
            "仅导入 SSH（#109#）会话；RDP、串口、本地终端等会跳过。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FeatureLine(title: String, body: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            Icons.Default.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(17.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun VaultContent(
    vault: Vault,
    sessions: List<SshSession>,
    shortcuts: List<ShellShortcut>,
    listState: LazyListState,
    query: String,
    onQueryChange: (String) -> Unit,
    expanded: MutableMap<String, Boolean>,
    onToggleGroup: (String) -> Unit,
    onSessionClick: (SshSession) -> Unit,
    onRunShortcut: (ShellShortcut) -> Unit,
    onManageShortcuts: () -> Unit
) {
    val localIds = remember(vault) { vault.localSessions.map { it.id }.toSet() }
    val filtered = remember(sessions, query) {
        val needle = query.trim()
        if (needle.isEmpty()) {
            sessions
        } else {
            sessions.filter { session ->
                (if (session.id in localIds) "本地" else "导入").contains(needle, ignoreCase = true) ||
                    session.name.contains(needle, ignoreCase = true) ||
                    session.host.contains(needle, ignoreCase = true) ||
                    session.username.contains(needle, ignoreCase = true) ||
                    session.groupLabel.contains(needle, ignoreCase = true) ||
                    session.port.toString().contains(needle)
            }
        }
    }
    val categorized = remember(filtered, localIds) {
        filtered.map { session ->
            val category = if (session.id in localIds) "本地" else "导入"
            category to session
        }
    }
    val root = remember(categorized) { buildGroupTree(categorized) }
    val expandedSnapshot = expanded.toMap()
    val searching = query.isNotBlank()
    val rows = remember(root, expandedSnapshot, searching) {
        flattenTree(root, expandedSnapshot, searching)
    }
    val allGroupKeys = remember(root) { collectGroupKeys(root) }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 144.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item(key = "summary") {
            VaultSummaryCard(vault, sessions)
        }
        item(key = "shortcuts") {
            ShortcutMatrixCard(
                shortcuts = shortcuts,
                sessions = sessions,
                onRun = onRunShortcut,
                onManage = onManageShortcuts
            )
        }
        item(key = "search") {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text("搜索别名、地址、分组或账号") },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null)
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Default.Clear, contentDescription = "清空搜索")
                        }
                    }
                }
            )
        }
        item(key = "toolbar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (searching) "搜索结果 · ${filtered.size}" else "会话分组",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
                if (!searching) {
                    TextButton(
                        onClick = {
                            allGroupKeys.forEach { expanded[it] = true }
                        }
                    ) { Text("全部展开") }
                    TextButton(
                        onClick = {
                            allGroupKeys.forEach { expanded[it] = false }
                        }
                    ) { Text("全部收起") }
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "no-results") {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 22.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(30.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("没有匹配的会话", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "试试别名、IP、端口、账号或分组名。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        items(
            items = rows,
            key = { row ->
                when (row) {
                    is HomeRow.Group -> "group:${row.node.key}"
                    is HomeRow.Session -> "session:${row.session.id}"
                }
            }
        ) { row ->
            when (row) {
                is HomeRow.Group -> GroupRow(
                    node = row.node,
                    depth = row.depth,
                    expanded = row.expanded,
                    onClick = { onToggleGroup(row.node.key) }
                )
                is HomeRow.Session -> SessionRow(
                    session = row.session,
                    depth = row.depth,
                    hasLocalCopy = row.session.id !in localIds &&
                        vault.localSessions.any {
                            it.host == row.session.host &&
                                it.port == row.session.port &&
                                it.username == row.session.username
                        },
                    onClick = { onSessionClick(row.session) }
                )
            }
        }
    }
}

@Composable
private fun VaultSummaryCard(vault: Vault, sessions: List<SshSession>) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        colors.primaryContainer,
                        colors.surfaceVariant
                    )
                )
            )
            .padding(18.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = sessions.size.toString(),
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onPrimaryContainer
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "个连接 · ${vault.localSessions.size} 本地 · ${vault.mobaSessions.size} 导入",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onPrimaryContainer,
                    modifier = Modifier.padding(bottom = 5.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryPill("${sessions.count { it.hasPassword }} 个带密码")
                SummaryPill("${sessions.map { it.groupPath.joinToString("/") }.distinct().size} 个原有分组")
            }
        }
    }
}

@Composable
private fun ShortcutMatrixCard(
    shortcuts: List<ShellShortcut>,
    sessions: List<SshSession>,
    onRun: (ShellShortcut) -> Unit,
    onManage: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "快捷指令（${shortcuts.size}）",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onManage) { Text("管理") }
            }
            if (shortcuts.isEmpty()) {
                Text(
                    "还没有快捷指令。点「管理」新建 SSH 命令或 ADB 圆盘遥控。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
            } else {
                val columns = 2
                shortcuts.chunked(columns).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowItems.forEach { shortcut ->
                            val target = sessions.firstOrNull { it.id == shortcut.sessionId }
                            Surface(
                                onClick = { onRun(shortcut) },
                                color = colors.primaryContainer.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 9.dp)
                                ) {
                                    Text(
                                        shortcut.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        if (shortcut.kind == ShortcutKind.AdbRemote) "ADB 圆盘遥控"
                                        else shortcut.command.replace('\n', '⏎'),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.5.sp,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (target != null) {
                                        Text(
                                            target.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                        if (rowItems.size < columns) {
                            Spacer(Modifier.weight((columns - rowItems.size).toFloat()))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryPill(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.58f),
        shape = RoundedCornerShape(50)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun GroupRow(
    node: GroupNode,
    depth: Int,
    expanded: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = Color.Transparent,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (depth * 14).dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (expanded) Icons.Default.KeyboardArrowDown
                else Icons.Default.KeyboardArrowRight,
                contentDescription = if (expanded) "收起分组" else "展开分组",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = node.name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(50)
            ) {
                Text(
                    text = node.totalCount.toString(),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SessionRow(
    session: SshSession,
    depth: Int,
    hasLocalCopy: Boolean = false,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        color = colors.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (depth * 14).dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(colors.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = ">_",
                    color = colors.primary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = session.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = session.identity,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AuthBadge(session.protocol.label, colors.primary)
                    when (session.protocol) {
                        SessionProtocol.SSH -> {
                            AuthBadge(
                                text = if (session.hasPassword) "已存密码" else "无密码",
                                color = if (session.hasPassword) colors.primary else colors.error
                            )
                            if (session.username.isBlank()) {
                                AuthBadge("缺账号", colors.error)
                            }
                        }

                        SessionProtocol.Telnet -> AuthBadge("交互登录", colors.secondary)
                        SessionProtocol.ADB -> AuthBadge("RSA 密钥", colors.secondary)
                        SessionProtocol.Local -> AuthBadge("本地 Shell", colors.secondary)
                    }
                    if (session.warnings.isNotEmpty()) {
                        AuthBadge("${session.warnings.size} 项提示", colors.tertiary)
                    }
                    if (hasLocalCopy) {
                        AuthBadge("本地已有副本", colors.secondary)
                    }
                }
            }
            Icon(
                Icons.Default.KeyboardArrowRight,
                contentDescription = "打开会话",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun AuthBadge(text: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.13f),
        shape = RoundedCornerShape(50)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontSize = 10.sp
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionDetailSheet(
    session: SshSession,
    section: HostSection,
    forwardCount: Int,
    localCopyExists: Boolean,
    onDismiss: () -> Unit,
    onConnect: () -> Unit,
    onEdit: () -> Unit,
    onPortForwards: () -> Unit,
    onCopyToLocal: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(bottom = 22.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = session.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = session.groupLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AuthBadge(
                            text = session.protocol.label,
                            color = MaterialTheme.colorScheme.primary
                        )
                        AuthBadge(
                            text = if (section == HostSection.Local) "本地" else "导入",
                            color = if (section == HostSection.Local) MaterialTheme.colorScheme.secondary
                            else MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                if (session.protocol == SessionProtocol.SSH) {
                    AuthBadge(
                        text = if (session.hasPassword) "已存密码" else "无密码",
                        color = if (session.hasPassword) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            InfoRow("协议", session.protocol.label)
            if (session.protocol != SessionProtocol.Local) {
                InfoRow("地址", session.host)
                InfoRow("端口", session.port.toString())
            }
            when (session.protocol) {
                SessionProtocol.SSH -> {
                    InfoRow("账号", session.username.ifBlank { "未填写" })
                    InfoRow(
                        "密码",
                        if (session.hasPassword) "已加密保存在本机（Android Keystore）"
                        else "未找到已保存密码，可在编辑中补全"
                    )
                    session.jumpHost?.let { InfoRow("跳板机", it) }
                }

                SessionProtocol.Telnet ->
                    InfoRow("登录", "在终端中交互输入账号和密码，不保存 Telnet 登录信息")

                SessionProtocol.ADB ->
                    InfoRow("认证", "RSA 密钥；首次连接需在目标设备确认 USB 调试授权")

                SessionProtocol.Local ->
                    InfoRow("说明", "在安卓本机运行交互式 Shell，权限与 Ashell 应用相同")
            }

            if (session.warnings.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Surface(
                    color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.09f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            "导入提示",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(7.dp))
                        session.warnings.forEach { warning ->
                            Row(modifier = Modifier.padding(vertical = 3.dp)) {
                                Icon(
                                    Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier
                                        .padding(top = 1.dp)
                                        .size(15.dp)
                                )
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    warning,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Button(
                onClick = if (session.isUsable) onConnect else onEdit,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(15.dp)
            ) {
                Text(
                    when {
                        session.isUsable -> "连接"
                        session.protocol == SessionProtocol.SSH -> "补全账号密码"
                        else -> "编辑连接"
                    }
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("编辑")
                }
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("关闭")
                }
            }
            if (session.protocol == SessionProtocol.SSH) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onPortForwards,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(TerminalIcons.Forward, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("端口转发（$forwardCount）")
                }
            }
            if (section == HostSection.Moba) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onCopyToLocal,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (localCopyExists) "再复制一份到安卓本地（双存储）" else "复制到安卓本地（双存储）")
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "复制后会在「本地」分组生成独立副本；重新导入或同步不会覆盖本地副本。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(56.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontFamily = if (label == "密码") FontFamily.Default else FontFamily.Monospace,
            modifier = Modifier.weight(1f)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionEditorSheet(
    target: EditTarget,
    section: HostSection,
    onDismiss: () -> Unit,
    onSave: (SshSession) -> Unit,
    onDelete: (String) -> Unit
) {
    val existing = (target as? EditTarget.Existing)?.session
    val newId = remember(target) { "manual-${UUID.randomUUID()}" }
    var name by remember(target) { mutableStateOf(existing?.name.orEmpty()) }
    var groupText by remember(target) { mutableStateOf(existing?.groupPath?.joinToString(" / ").orEmpty()) }
    var protocol by remember(target) { mutableStateOf(existing?.protocol ?: SessionProtocol.SSH) }
    var host by remember(target) { mutableStateOf(existing?.host.orEmpty()) }
    var portText by remember(target) { mutableStateOf((existing?.port ?: 22).toString()) }
    var username by remember(target) { mutableStateOf(existing?.username.orEmpty()) }
    var password by remember(target) { mutableStateOf(existing?.password.orEmpty()) }
    var showPassword by remember(target) { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val isLocal = protocol == SessionProtocol.Local
    val port = if (isLocal) 0 else portText.trim().toIntOrNull()?.takeIf { it in 1..65535 }
    val portError = !isLocal && portText.isNotBlank() && port == null
    val canSave = if (isLocal) true else host.isNotBlank() && port != null

    fun defaultPort(value: SessionProtocol): Int = when (value) {
        SessionProtocol.SSH -> 22
        SessionProtocol.Telnet -> 23
        SessionProtocol.ADB -> 5555
        SessionProtocol.Local -> 0
    }

    fun selectProtocol(next: SessionProtocol) {
        val previous = protocol
        if (next == previous) return
        val currentPort = portText.trim().toIntOrNull()
        protocol = next
        when (next) {
            SessionProtocol.Local -> {
                host = "localhost"
                portText = "0"
            }

            else -> {
                if (previous == SessionProtocol.Local) {
                    host = ""
                    portText = defaultPort(next).toString()
                } else if (currentPort == null || currentPort == defaultPort(previous)) {
                    portText = defaultPort(next).toString()
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
                .padding(bottom = 22.dp)
        ) {
            Text(
                text = if (existing == null) {
                    "新建连接"
                } else {
                    "编辑连接"
                },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(4.dp))
            AuthBadge(
                text = if (section == HostSection.Local) "本地" else "导入",
                color = if (section == HostSection.Local) MaterialTheme.colorScheme.secondary
                else MaterialTheme.colorScheme.primary
            )
            if (existing != null && existing.sourceEntry.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "来源：${existing.sourceSection} / ${existing.sourceEntry}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(16.dp))

            EditorField(
                value = name,
                onValueChange = { name = it },
                label = "别名",
                placeholder = "例如：生产环境 nginx"
            )
            Spacer(Modifier.height(10.dp))
            EditorField(
                value = groupText,
                onValueChange = { groupText = it },
                label = "分组",
                placeholder = "未分组（可用 / 分隔层级）",
                supporting = "层级用 / 分隔，例如：正式环境 / 2023 / iip"
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "连接类型",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SessionProtocol.values().forEach { item ->
                    FilterChip(
                        selected = protocol == item,
                        onClick = { selectProtocol(item) },
                        label = { Text(item.label) }
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            if (!isLocal) {
                EditorField(
                    value = host,
                    onValueChange = { host = it },
                    label = "地址",
                    placeholder = "IP 或域名",
                    keyboardType = KeyboardType.Uri
                )
                Spacer(Modifier.height(10.dp))
                EditorField(
                    value = portText,
                    onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = "端口",
                    placeholder = defaultPort(protocol).toString(),
                    isError = portError,
                    supporting = if (portError) "端口范围是 1–65535" else null,
                    keyboardType = KeyboardType.Number
                )
                Spacer(Modifier.height(10.dp))
            }
            if (protocol == SessionProtocol.SSH) {
                EditorField(
                    value = username,
                    onValueChange = { username = it },
                    label = "账号",
                    placeholder = "SSH 用户名"
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("密码") },
                    placeholder = { Text("留空表示没有保存密码") },
                    supportingText = {
                        Text("密码只保存在本机的加密仓库中，不会写入日志。")
                    },
                    visualTransformation = if (showPassword) VisualTransformation.None
                    else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        TextButton(onClick = { showPassword = !showPassword }) {
                            Text(if (showPassword) "隐藏" else "显示")
                        }
                    },
                    shape = RoundedCornerShape(14.dp)
                )

                if (existing?.jumpHost != null || existing?.usesKey == true) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = buildString {
                            if (existing?.jumpHost != null) append("源配置使用跳板机；")
                            if (existing?.usesKey == true) append("源配置使用密钥登录；")
                            append("当前版本仅支持密码直连。")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
            } else {
                Text(
                    text = when (protocol) {
                        SessionProtocol.Telnet ->
                            "Telnet 登录在终端中交互输入；账号密码不会保存，也不会自动发送。"
                        SessionProtocol.ADB ->
                            "ADB 使用 RSA 密钥认证；首次连接需在目标设备允许 USB 调试。无线调试设备如提示需要配对，连接时会要求输入配对端口和配对码。"
                        SessionProtocol.Local ->
                            "在安卓本机运行交互式 Shell（/system/bin/sh），权限与 Ashell 应用相同，无需网络。"
                        SessionProtocol.SSH -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(18.dp))
            Button(
                onClick = {
                    val parsedPort = if (isLocal) 0 else (port ?: return@Button)
                    val groupPath = groupText.split('/', '\\')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                    val finalName = name.trim().ifEmpty {
                        if (isLocal) "安卓本机" else host.trim()
                    }
                    val warnings = if (protocol == SessionProtocol.SSH) buildList {
                        if (existing?.jumpHost != null) add("源配置含跳板机；当前版本仅直连目标主机")
                        if (existing?.usesKey == true) add("源配置使用密钥登录；当前仅支持密码认证")
                        if (username.isBlank()) add("缺少用户名")
                        if (password.isEmpty()) add("未找到已保存密码")
                    } else {
                        emptyList()
                    }
                    onSave(
                        SshSession(
                            id = existing?.id ?: newId,
                            name = finalName,
                            host = if (isLocal) "localhost" else host.trim(),
                            port = parsedPort,
                            username = if (protocol == SessionProtocol.SSH) username.trim() else "",
                            password = if (protocol == SessionProtocol.SSH) password.ifEmpty { null } else null,
                            groupPath = groupPath,
                            jumpHost = if (protocol == SessionProtocol.SSH) existing?.jumpHost else null,
                            usesKey = protocol == SessionProtocol.SSH && existing?.usesKey == true,
                            sourceSection = existing?.sourceSection.orEmpty(),
                            sourceEntry = existing?.sourceEntry.orEmpty(),
                            warnings = warnings,
                            protocol = protocol
                        )
                    )
                },
                enabled = canSave,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(15.dp)
            ) {
                Text("保存")
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("取消")
                }
                if (existing != null) {
                    OutlinedButton(
                        onClick = { confirmDelete = true },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除这个会话？") },
            text = { Text("“${existing.name}” 会从本机配置库中移除，原始 MobaXterm.ini 不会被修改。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete(existing.id)
                    }
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun EditorField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    supporting: String? = null,
    isError: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        supportingText = supporting?.let { { Text(it) } },
        isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        shape = RoundedCornerShape(14.dp)
    )
}

@Composable
private fun ImportPasswordDialog(
    pending: PendingImport,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var password by remember(pending) { mutableStateOf("") }
    var showPassword by remember(pending) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入 MobaXterm 配置") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = pending.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "输入 MobaXterm 主密码用于本次解密，不会被保存。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("MobaXterm 主密码") },
                    placeholder = { Text("必填") },
                    visualTransformation = if (showPassword) VisualTransformation.None
                    else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        TextButton(onClick = { showPassword = !showPassword }) {
                            Text(if (showPassword) "隐藏" else "显示")
                        }
                    },
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "免责声明：仅导入你自己有权使用的配置。MobaXterm® 是 Mobatek 的注册商标；Ashell 为独立第三方项目，与 Mobatek 无关联、未获其背书，也不包含 MobaXterm 的任何代码或素材。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Ashell 只读取你选择的文件，不会修改原始 MobaXterm.ini。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(password) }, enabled = password.isNotEmpty()) { Text("解密并导入") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入说明与限制") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                AboutLine("1", "在 MobaXterm 中确认主密码：Settings → Configuration → General → Master password。")
                AboutLine("2", "选择便携版目录中的 MobaXterm.ini，输入主密码后导入。")
                AboutLine("3", "主密码只在本次解密时使用；解密后的会话和密码立即用 Android Keystore 密钥加密保存。")
                AboutLine("4", "导入分组（Bookmarks / SubRep）、别名、地址、端口、账号、[Credentials] 凭据引用和 [Passwords] 密码。")
                AboutLine("5", "仅支持 SSH（#109#）；RDP、串口、本地终端等非 SSH 条目会跳过。")
                AboutLine("6", "带跳板机或密钥登录的会话也会导入并提示，但当前版本只支持密码直连目标主机，不支持跳板机和私钥。")
                AboutLine("7", "终端页可打开 SFTP 浏览器（浏览、下载、上传、删除、重命名、新建目录），也可一键下载远端 shell 的 history 记录到下载目录。")
                AboutLine("8", "「一键同步」通过指定 SSH 会话的 SFTP 读取远端 MobaXterm.ini，可浏览配置目录后直接导入；主密码可选择性加密记住，未记住则每次同步时要求输入。")
                AboutLine("9", "连接按「本地」和「导入」分组展示：导入/同步只更新「导入」分组；在导入会话详情中点「复制到安卓本地」即可生成不受同步覆盖的本地副本。")
            AboutLine("10", "终端会话只在前台保持；返回或退出应用会断开连接。")
                Spacer(Modifier.height(10.dp))
                Text(
                    "免责声明：仅导入你自己有权使用的配置。MobaXterm® 是 Mobatek 的注册商标；Ashell 为独立第三方项目，与 Mobatek 无关联、未获其背书，也不包含 MobaXterm 的任何代码或素材。配置与密码不会上传到任何服务器。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SyncConfigDialog(
    vault: Vault?,
    pickedPath: String?,
    onDismiss: () -> Unit,
    onBrowseRemote: (String, String) -> Unit,
    onSave: (MobaSyncConfig) -> Unit,
    onSaveAndSync: (MobaSyncConfig) -> Unit
) {
    val candidates = vault?.sessions?.filter {
        it.protocol == SessionProtocol.SSH && it.isUsable
    }.orEmpty()
    val existing = vault?.syncConfig
    var sessionId by remember(vault) {
        mutableStateOf(
            existing?.sessionId?.takeIf { id -> candidates.any { it.id == id } }
                ?: candidates.firstOrNull()?.id.orEmpty()
        )
    }
    var remotePath by remember(vault) {
        mutableStateOf(existing?.remotePath ?: "D:/soft/MobaXterm_Portable_v24.2/MobaXterm.ini")
    }
    var masterPassword by remember(vault) {
        mutableStateOf(existing?.masterPassword.orEmpty())
    }
    var showPassword by remember { mutableStateOf(false) }
    var rememberPassword by remember(vault) { mutableStateOf(existing?.hasMasterPassword == true) }
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(pickedPath) {
        if (!pickedPath.isNullOrBlank()) remotePath = pickedPath
    }

    val selectedSession = candidates.firstOrNull { it.id == sessionId }
    val canSave = selectedSession != null && remotePath.isNotBlank() && masterPassword.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("MobaXterm 配置一键同步") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    "选择一台可通过 SSH/SFTP 访问的机器，浏览并读取它上面的 MobaXterm.ini，解密后一键导入。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))

                Text("同步源 SSH 会话", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(6.dp))
                Box {
                    OutlinedButton(
                        onClick = { menuOpen = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = selectedSession?.let { "${it.name}  (${it.identity})" }
                                ?: "请先导入或补全一个带密码的 SSH 会话",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        candidates.forEach { session ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "${session.name} · ${session.identity}",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                onClick = {
                                    sessionId = session.id
                                    menuOpen = false
                                }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text("远端 MobaXterm.ini 路径或所在目录", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = remotePath,
                    onValueChange = { remotePath = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("例如 D:/soft/MobaXterm_Portable_v24.2/MobaXterm.ini") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            selectedSession?.let { onBrowseRemote(it.id, remotePath.ifBlank { "~" }) }
                        },
                        enabled = selectedSession != null
                    ) {
                        Text("浏览远端目录选择")
                    }
                    if (existing != null) {
                        TextButton(
                            onClick = {
                                rememberPassword = false
                                masterPassword = ""
                                onSave(
                                    existing.copy(
                                        sessionId = sessionId,
                                        remotePath = remotePath.trim(),
                                        masterPassword = "",
                                        sourceSession = selectedSession
                                    )
                                )
                            }
                        ) {
                            Text("清除已记住密码（同步时要求输入）")
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text("MobaXterm 主密码", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = masterPassword,
                    onValueChange = { masterPassword = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("用于解密该配置的主密码") },
                    placeholder = { Text("必填；不勾选记住则每次同步时输入") },
                    visualTransformation = if (showPassword) VisualTransformation.None
                    else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        TextButton(onClick = { showPassword = !showPassword }) {
                            Text(if (showPassword) "隐藏" else "显示")
                        }
                    },
                    shape = RoundedCornerShape(12.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    androidx.compose.material3.Checkbox(
                        checked = rememberPassword,
                        onCheckedChange = { rememberPassword = it }
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "记住主密码以实现真正一键同步（与会话密码一起加密保存在本机）；不勾选则每次同步前要求输入主密码",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    "免责声明：仅同步你自己有权使用的配置。MobaXterm® 是 Mobatek 的注册商标；Ashell 为独立第三方项目，与 Mobatek 无关联、未获其背书，也不包含 MobaXterm 的任何代码或素材。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (existing?.lastSyncedAt != null && existing.lastSyncedAt > 0) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "上次同步：${formatImportedAt(existing.lastSyncedAt)}\n${existing.lastSummary}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    onSaveAndSync(
                        MobaSyncConfig(
                            sessionId = sessionId,
                            remotePath = remotePath.trim(),
                            masterPassword = if (rememberPassword) masterPassword else "",
                            lastSyncedAt = existing?.lastSyncedAt ?: 0L,
                            lastSummary = existing?.lastSummary.orEmpty(),
                            sourceSession = selectedSession
                        )
                    )
                }
            ) { Text("保存并立即同步") }
        },
        dismissButton = {
            Row {
                TextButton(
                    enabled = canSave,
                    onClick = {
                        onSave(
                            MobaSyncConfig(
                                sessionId = sessionId,
                                remotePath = remotePath.trim(),
                                masterPassword = if (rememberPassword) masterPassword else "",
                                lastSyncedAt = existing?.lastSyncedAt ?: 0L,
                                lastSummary = existing?.lastSummary.orEmpty(),
                                sourceSession = selectedSession
                            )
                        )
                    }
                ) { Text("仅保存") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}

@Composable
private fun SyncPasswordDialog(
    config: MobaSyncConfig,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("输入 MobaXterm 主密码") },
        text = {
            Column {
                Text(
                    "同步源：${config.remotePath}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "输入主密码解密远端配置；本次输入只用于此次同步，不会被保存。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("MobaXterm 主密码") },
                    placeholder = { Text("必填") },
                    visualTransformation = if (showPassword) VisualTransformation.None
                    else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        TextButton(onClick = { showPassword = !showPassword }) {
                            Text(if (showPassword) "隐藏" else "显示")
                        }
                    },
                    shape = RoundedCornerShape(14.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(password) }, enabled = password.isNotEmpty()) {
                Text("解密并同步")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun AboutLine(number: String, text: String) {
    Row(modifier = Modifier.padding(vertical = 5.dp)) {
        Box(
            modifier = Modifier
                .size(21.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                number,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.width(9.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun buildGroupTree(items: List<Pair<String, SshSession>>): GroupNode {
    val root = GroupBuilder()
    for ((category, session) in items) {
        root.total++
        var builder = root.children.getOrPut(category) { GroupBuilder() }
        builder.total++
        for (segment in session.groupPath) {
            builder = builder.children.getOrPut(segment) { GroupBuilder() }
            builder.total++
        }
        builder.sessions += session
    }

    fun freeze(name: String, path: List<String>, builder: GroupBuilder): GroupNode {
        val children = builder.children.map { (childName, childBuilder) ->
            freeze(childName, path + childName, childBuilder)
        }
        return GroupNode(
            name = name,
            path = path,
            key = path.joinToString("/"),
            children = children,
            sessions = builder.sessions.toList(),
            totalCount = builder.total
        )
    }
    return freeze("", emptyList(), root)
}

private fun collectGroupKeys(root: GroupNode): List<String> {
    val keys = mutableListOf<String>()
    if (root.sessions.isNotEmpty()) keys += "__root__"
    fun visit(node: GroupNode) {
        for (child in node.children) {
            keys += child.key
            visit(child)
        }
    }
    visit(root)
    return keys
}

private fun flattenTree(
    root: GroupNode,
    expanded: Map<String, Boolean>,
    searching: Boolean
): List<HomeRow> {
    val rows = mutableListOf<HomeRow>()

    if (root.sessions.isNotEmpty()) {
        val ungrouped = GroupNode(
            name = "未分组",
            path = emptyList(),
            key = "__root__",
            children = emptyList(),
            sessions = root.sessions,
            totalCount = root.sessions.size
        )
        val open = searching || (expanded["__root__"] ?: false)
        rows += HomeRow.Group(ungrouped, 0, open)
        if (open) {
            root.sessions.forEach { rows += HomeRow.Session(it, 1) }
        }
    }

    fun addGroup(node: GroupNode, depth: Int) {
        val open = searching || (expanded[node.key] ?: false)
        rows += HomeRow.Group(node, depth, open)
        if (!open) return
        node.sessions.forEach { rows += HomeRow.Session(it, depth + 1) }
        node.children.forEach { addGroup(it, depth + 1) }
    }
    root.children.forEach { addGroup(it, 0) }
    return rows
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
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

private fun formatImportedAt(time: Long): String {
    if (time <= 0L) return "未知时间"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(time))
}

private fun modeLabel(mode: String): String = when (mode) {
    "master" -> "主密码模式"
    "legacy" -> "历史配置"
    else -> "未解密凭据"
}

private const val MAX_CONFIG_BYTES = 10 * 1024 * 1024
