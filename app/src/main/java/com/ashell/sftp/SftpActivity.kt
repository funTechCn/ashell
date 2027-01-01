package com.ashell.sftp

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import com.ashell.ui.rememberTopVisible
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashell.BuildConfig
import com.ashell.data.SftpEntry
import com.ashell.ui.AshellTheme
import com.ashell.ui.OrientationSetting
import com.ashell.ui.TerminalColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SftpActivity : ComponentActivity() {
    private val viewModel: SftpViewModel by viewModels()

    private val uploadPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.upload(uri)
    }

    private val editorLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.reload()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OrientationSetting.apply(this)
        if (!BuildConfig.DEBUG) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        enableEdgeToEdge()

        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        val initialPath = intent.getStringExtra(EXTRA_INITIAL_PATH)
        val pickMode = intent.getBooleanExtra(EXTRA_PICK_MODE, false)
        var scriptRequest by mutableStateOf<TextEditRequest?>(null)
        var editError by mutableStateOf<String?>(null)

        viewModel.onPickPath = { path ->
            setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_PATH, path))
            finish()
        }
        viewModel.onScriptContent = { text ->
            setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_SCRIPT_CONTENT, text))
            finish()
        }
        viewModel.start(sessionId, initialPath, pickMode)

        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            AshellTheme {
                SftpScreen(
                    state = state,
                    onBack = { finish() },
                    onNavigate = { viewModel.navigate(it) },
                    onUp = { viewModel.up() },
                    onReload = { viewModel.reload() },
                    onDownload = { viewModel.download(it) },
                    onUpload = { uploadPicker.launch(arrayOf("*/*")) },
                    onDelete = { viewModel.delete(it) },
                    onRename = { entry, name -> viewModel.rename(entry, name) },
                    onMkdir = { viewModel.mkdir(it) },
                    onPick = { viewModel.pick(it) },
                    onSyncHistory = { viewModel.syncHistory() },
                    onEditText = { entry ->
                        editorLauncher.launch(
                            TextEditorActivity.intent(
                                this@SftpActivity,
                                sessionId,
                                entry.path,
                                entry.name
                            )
                        )
                    },
                    onSendScript = { entry ->
                        viewModel.readText(entry) { result ->
                            result.onSuccess { text ->
                                scriptRequest = TextEditRequest(entry, text)
                            }.onFailure {
                                editError = it.message ?: "无法读取脚本文件"
                            }
                        }
                    },
                    onDismissMessage = { viewModel.dismissMessage() },
                    onAcceptHostKey = { viewModel.respondHostKey(true) },
                    onRejectHostKey = { viewModel.respondHostKey(false) }
                )
            }
            scriptRequest?.let { request ->
                ScriptSendDialog(
                    request = request,
                    onDismiss = { scriptRequest = null },
                    onSend = { text ->
                        viewModel.onScriptContent?.invoke(text)
                        scriptRequest = null
                    }
                )
            }
            editError?.let { message ->
                AlertDialog(
                    onDismissRequest = { editError = null },
                    title = { Text("文件操作失败") },
                    text = { Text(message) },
                    confirmButton = { TextButton(onClick = { editError = null }) { Text("关闭") } }
                )
            }
        }
    }

    companion object {
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_INITIAL_PATH = "initial_path"
        const val EXTRA_PICK_MODE = "pick_mode"
        const val RESULT_PATH = "remote_path"
        const val RESULT_SCRIPT_CONTENT = "script_content"
    }
}

data class TextEditRequest(val entry: SftpEntry, val content: String)

@Composable
private fun ScriptSendDialog(
    request: TextEditRequest,
    onDismiss: () -> Unit,
    onSend: (String) -> Unit
) {
    var text by remember(request) { mutableStateOf(request.content) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("发送脚本到终端命令行") },
        text = {
            Column {
                Text(
                    request.entry.path,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 300.dp),
                    label = { Text("脚本内容（可修改后发送）") },
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "脚本只会填入终端命令行，不会自动回车执行；你可以在终端里检查、修改后再按回车。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSend(text) }) { Text("填入命令行") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun SftpScreen(
    state: SftpUiState,
    onBack: () -> Unit,
    onNavigate: (String) -> Unit,
    onUp: () -> Unit,
    onReload: () -> Unit,
    onDownload: (SftpEntry) -> Unit,
    onUpload: () -> Unit,
    onDelete: (SftpEntry) -> Unit,
    onRename: (SftpEntry, String) -> Unit,
    onMkdir: (String) -> Unit,
    onPick: (String) -> Unit,
    onSyncHistory: () -> Unit,
    onEditText: (SftpEntry) -> Unit,
    onSendScript: (SftpEntry) -> Unit,
    onDismissMessage: () -> Unit,
    onAcceptHostKey: () -> Unit,
    onRejectHostKey: () -> Unit
) {
    var pathText by remember { mutableStateOf(state.path) }
    var selectedEntry by remember { mutableStateOf<SftpEntry?>(null) }
    var renameEntry by remember { mutableStateOf<SftpEntry?>(null) }
    var mkdirDialog by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val topVisible = rememberTopVisible(listState)

    LaunchedEffect(state.path) {
        pathText = state.path
    }
    BackHandler { onBack() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        if (topVisible) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "返回", tint = MaterialTheme.colorScheme.onSurface)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (state.pickMode) "选择 MobaXterm 配置" else "SFTP 文件浏览",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                    Text(
                        text = state.session?.identity.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onSyncHistory, enabled = !state.loading && !state.busy) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = "同步 SSH history 到会话历史",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(onClick = onReload, enabled = !state.loading && !state.busy) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新", tint = MaterialTheme.colorScheme.onSurface)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = pathText,
                    onValueChange = { pathText = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("远端路径（支持 ~ 与 Windows 盘符）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { onNavigate(pathText) }, enabled = !state.busy) {
                    Text("前往")
                }
            }

            if (state.pickMode && state.candidatePaths.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.candidatePaths.take(8).forEach { candidate ->
                        Surface(
                            onClick = { onPick(candidate) },
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = SftpPaths.name(candidate),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }
        }

        if (state.busy) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary
            )
        }

        state.error?.let { error ->
            ErrorBanner(error, onDismissMessage)
        }
        state.message?.let { message ->
            MessageBanner(message, onDismissMessage)
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading || (state.busy && state.entries.isEmpty()) -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "正在连接 SFTP…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                state.entries.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "目录为空",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(state.entries, key = { it.path }) { entry ->
                            SftpEntryRow(
                                entry = entry,
                                pickMode = state.pickMode,
                                onClick = {
                                    when {
                                        entry.isDir -> onNavigate(entry.path)
                                        state.pickMode && entry.isMobaIni -> onPick(entry.path)
                                        else -> selectedEntry = entry
                                    }
                                },
                                onMore = { selectedEntry = entry }
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = onUp, enabled = !state.busy) { Text("上级") }
            OutlinedButton(onClick = onUpload, enabled = !state.busy) { Text("上传") }
            OutlinedButton(onClick = { mkdirDialog = true }, enabled = !state.busy) {
                Text("新建目录")
            }
            if (state.pickMode) {
                Button(
                    onClick = { onPick(state.path) },
                    enabled = !state.busy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("选当前目录", maxLines = 1)
                }
            }
        }
    }

    selectedEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { selectedEntry = null },
            title = {
                Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            },
            text = {
                Column {
                    Text(
                        text = entry.path,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "${if (entry.isDir) "目录" else formatBytes(entry.size)} · ${entry.permissions} · ${formatTime(entry.modified)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (state.pickMode && entry.isMobaIni) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "MobaXterm 配置文件，可直接设为同步源。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    if (state.pickMode && entry.isMobaIni) {
                        TextButton(onClick = {
                            selectedEntry = null
                            onPick(entry.path)
                        }) { Text("设为同步配置源") }
                    }
                    if (!entry.isDir) {
                        TextButton(onClick = {
                            selectedEntry = null
                            onDownload(entry)
                        }) { Text("下载到手机") }
                        TextButton(onClick = {
                            selectedEntry = null
                            onEditText(entry)
                        }) { Text("编辑文本文件") }
                        TextButton(onClick = {
                            selectedEntry = null
                            onSendScript(entry)
                        }) { Text("发送脚本到终端命令行") }
                    }
                    TextButton(onClick = {
                        renameEntry = entry
                        selectedEntry = null
                    }) { Text("重命名") }
                    TextButton(onClick = {
                        selectedEntry = null
                        onDelete(entry)
                    }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedEntry = null }) { Text("关闭") }
            }
        )
    }

    renameEntry?.let { entry ->
        var newName by remember(entry) { mutableStateOf(entry.name) }
        AlertDialog(
            onDismissRequest = { renameEntry = null },
            title = { Text("重命名") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    label = { Text("新名称") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = newName.trim()
                        renameEntry = null
                        if (target.isNotEmpty() && target != entry.name) onRename(entry, target)
                    }
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { renameEntry = null }) { Text("取消") }
            }
        )
    }

    if (mkdirDialog) {
        var dirName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { mkdirDialog = false },
            title = { Text("新建远端目录") },
            text = {
                OutlinedTextField(
                    value = dirName,
                    onValueChange = { dirName = it },
                    singleLine = true,
                    label = { Text("目录名") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = dirName.trim()
                        mkdirDialog = false
                        if (name.isNotEmpty()) onMkdir(name)
                    }
                ) { Text("创建") }
            },
            dismissButton = {
                TextButton(onClick = { mkdirDialog = false }) { Text("取消") }
            }
        )
    }

    state.hostKeyPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = onRejectHostKey,
            title = { Text("确认服务器身份") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(prompt, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp)
                }
            },
            confirmButton = { TextButton(onClick = onAcceptHostKey) { Text("信任并继续") } },
            dismissButton = { TextButton(onClick = onRejectHostKey) { Text("取消") } }
        )
    }
}

@Composable
private fun SftpEntryRow(
    entry: SftpEntry,
    pickMode: Boolean,
    onClick: () -> Unit,
    onMore: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        color = colors.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (entry.isDir) Icons.Default.KeyboardArrowRight else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = if (entry.isDir) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (entry.isMobaIni) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            color = colors.primary.copy(alpha = 0.15f),
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                "配置",
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.primary
                            )
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${if (entry.isDir) "目录" else formatBytes(entry.size)} · ${entry.permissions}" +
                        if (entry.isLink) " · 链接" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace
                )
            }
            IconButton(onClick = onMore, modifier = Modifier.size(34.dp)) {
                Text(
                    "···",
                    color = colors.onSurfaceVariant,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun ErrorBanner(message: String, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clickable(onClick = onDismiss)
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer
        )
    }
}

@Composable
private fun MessageBanner(message: String, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clickable(onClick = onDismiss)
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
}

private fun formatTime(seconds: Long): String {
    if (seconds <= 0L) return "未知时间"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(seconds * 1000))
}
