package com.ashell.shortcut

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.ashell.BuildConfig
import com.ashell.data.ShellShortcut
import com.ashell.data.ShellShortcutStore
import com.ashell.data.ShortcutKind
import com.ashell.data.SshSession
import com.ashell.data.VaultStore
import com.ashell.ssh.KnownHostsStore
import com.ashell.ui.AshellTheme
import com.ashell.ui.OrientationSetting
import com.ashell.ui.TerminalColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

/**
 * Public entry point for command shortcuts:
 *  - launcher dynamic shortcuts / pinned shortcuts,
 *  - other apps: Intent action "com.ashell.action.RUN_SHORTCUT" + extra "shortcut_id"=<id>,
 *    or URI "ashell://shortcut/<id>" (also supports query parameter ?id=<id>).
 *
 * Extras supported: auto_close=true (finish as soon as execution ends, useful with
 * startActivityForResult). Result extras: success, exit_code, output, error.
 */
class ShortcutRunActivity : ComponentActivity() {
    private var shortcutState by mutableStateOf<ShellShortcut?>(null)
    private var sessionState by mutableStateOf<SshSession?>(null)
    private var runningState by mutableStateOf(false)
    private var outcomeState by mutableStateOf<ShortcutRunResult?>(null)
    private var errorState by mutableStateOf<String?>(null)
    private var hostKeyPromptState by mutableStateOf<String?>(null)

    private val pendingHostKey = AtomicReference<CompletableDeferred<Boolean>?>(null)
    private var runJob: Job? = null
    private var runGeneration = 0
    private var autoClose = false
    private var requestedShortcutId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OrientationSetting.apply(this)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        if (!BuildConfig.DEBUG) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        requestedShortcutId = resolveShortcutId(intent)
        autoClose = intent.getBooleanExtra(ShortcutPublisher.EXTRA_AUTO_CLOSE, false)

        setContent {
            AshellTheme(darkTheme = true) {
                ShortcutRunScreen(
                    shortcutName = shortcutState?.name ?: "快捷指令",
                    session = sessionState,
                    command = shortcutState?.command.orEmpty(),
                    running = runningState,
                    result = outcomeState,
                    error = errorState,
                    hostKeyPrompt = hostKeyPromptState,
                    canRetry = requestedShortcutId != null && !runningState,
                    onClose = { finish() },
                    onRetry = { requestedShortcutId?.let { runShortcut(it) } },
                    onCopyOutput = { copyOutputToClipboard() },
                    onAcceptHostKey = { respondHostKey(true) },
                    onRejectHostKey = { respondHostKey(false) }
                )
            }
        }
        val id = requestedShortcutId
        if (id.isNullOrBlank()) {
            failWithoutRun("缺少 shortcut_id。请通过 action=com.ashell.action.RUN_SHORTCUT 并附加 shortcut_id=<ID>，或使用 ashell://shortcut/<ID> 调用。")
        } else {
            runShortcut(id)
        }
    }

    private fun resolveShortcutId(intent: Intent): String? {
        val fromExtra = intent.getStringExtra(ShortcutPublisher.EXTRA_SHORTCUT_ID)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: intent.getStringExtra("shortcutId")?.trim()?.takeIf { it.isNotEmpty() }
        if (fromExtra != null) return fromExtra
        val uri = intent.data ?: return null
        return uri.lastPathSegment?.trim()?.takeIf { it.isNotEmpty() }
            ?: uri.getQueryParameter("id")?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun runShortcut(id: String) {
        val generation = ++runGeneration
        runJob?.cancel()
        pendingHostKey.getAndSet(null)?.complete(false)
        hostKeyPromptState = null
        runningState = true
        outcomeState = null
        errorState = null
        shortcutState = null
        sessionState = null
        val app = applicationContext
        runJob = lifecycleScope.launch {
            val store = ShellShortcutStore(app)
            val shortcut = withContext(Dispatchers.IO) { store.get(id) }
            if (shortcut == null) {
                if (generation == runGeneration) {
                    runningState = false
                    failWithoutRun("找不到该快捷指令（$id），它可能已被删除。")
                }
                return@launch
            }
            if (generation != runGeneration) return@launch
            shortcutState = shortcut
            ShortcutPublisher.reportUsed(app, shortcut.id)
            if (shortcut.kind == ShortcutKind.AdbRemote) {
                val target = withContext(Dispatchers.IO) { VaultStore(app).load() }
                    ?.sessions?.firstOrNull { it.id == shortcut.sessionId }
                if (generation == runGeneration && target != null) {
                    startActivity(
                        AdbRemoteActivity.intent(
                            this@ShortcutRunActivity, shortcut.id, target.id,
                            target.name, target.host, target.port
                        )
                    )
                    finish()
                } else if (generation == runGeneration) {
                    runningState = false
                    failWithoutRun("找不到快捷指令绑定的 ADB 设备，请在 Ashell 中重新选择。")
                }
                return@launch
            }

            val vault = withContext(Dispatchers.IO) { VaultStore(app).load() }
            val target = vault?.sessions?.firstOrNull { it.id == shortcut.sessionId }
            if (target == null) {
                if (generation == runGeneration) {
                    runningState = false
                    failWithoutRun("找不到快捷指令绑定的 SSH 主机，请在 Ashell 中编辑快捷指令重新选择主机。")
                }
                return@launch
            }
            if (generation != runGeneration) return@launch
            sessionState = target
            val startedAt = System.currentTimeMillis()
            try {
                val output = ShellShortcutRunner(KnownHostsStore(app)).execute(target, shortcut.command) { message ->
                    awaitHostKeyDecision(message)
                }
                if (generation != runGeneration) return@launch
                val result = ShortcutRunResult(
                    shortcutId = shortcut.id,
                    shortcutName = shortcut.name,
                    sessionName = target.name,
                    command = shortcut.command,
                    exitCode = output.exitCode,
                    stdout = output.stdout,
                    stderr = output.stderr,
                    error = null,
                    durationMs = System.currentTimeMillis() - startedAt
                )
                outcomeState = result
                runningState = false
                deliverResult(result)
                if (autoClose) {
                    delay(150)
                    finish()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (generation != runGeneration) return@launch
                val message = e.message?.take(320) ?: "执行失败"
                errorState = message
                runningState = false
                deliverFailure(message)
                if (autoClose) {
                    delay(150)
                    finish()
                }
            }
        }
    }

    private fun failWithoutRun(message: String) {
        errorState = message
        deliverFailure(message)
    }

    private fun deliverResult(result: ShortcutRunResult) {
        setResult(
            Activity.RESULT_OK,
            Intent()
                .putExtra(ShortcutPublisher.EXTRA_SUCCESS, result.success)
                .putExtra(ShortcutPublisher.EXTRA_EXIT_CODE, result.exitCode ?: -1)
                .putExtra(ShortcutPublisher.EXTRA_OUTPUT, result.output)
                .putExtra(ShortcutPublisher.EXTRA_ERROR, result.error ?: "")
        )
    }

    private fun deliverFailure(message: String) {
        setResult(
            Activity.RESULT_OK,
            Intent()
                .putExtra(ShortcutPublisher.EXTRA_SUCCESS, false)
                .putExtra(ShortcutPublisher.EXTRA_EXIT_CODE, -1)
                .putExtra(ShortcutPublisher.EXTRA_OUTPUT, "")
                .putExtra(ShortcutPublisher.EXTRA_ERROR, message)
        )
    }

    private suspend fun awaitHostKeyDecision(message: String): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main) {
            pendingHostKey.getAndSet(deferred)?.complete(false)
            hostKeyPromptState = message
        }
        return deferred.await()
    }

    private fun respondHostKey(accept: Boolean) {
        pendingHostKey.getAndSet(null)?.complete(accept)
        hostKeyPromptState = null
    }

    private fun copyOutputToClipboard() {
        val text = outcomeState?.output?.takeIf { it.isNotBlank() } ?: errorState ?: return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Ashell shortcut output", text))
        Toast.makeText(this, "已复制输出", Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        runGeneration++
        runJob?.cancel()
        pendingHostKey.getAndSet(null)?.complete(false)
        super.onDestroy()
    }
}

@Composable
private fun ShortcutRunScreen(
    shortcutName: String,
    session: SshSession?,
    command: String,
    running: Boolean,
    result: ShortcutRunResult?,
    error: String?,
    hostKeyPrompt: String?,
    canRetry: Boolean,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onCopyOutput: () -> Unit,
    onAcceptHostKey: () -> Unit,
    onRejectHostKey: () -> Unit
) {
    val failed = error != null || result?.success == false
    val statusColor = when {
        running -> TerminalColors.Accent
        failed -> TerminalColors.Error
        result?.success == true -> TerminalColors.Success
        else -> TerminalColors.Muted
    }
    val statusText = when {
        running -> "执行中…"
        error != null -> "失败"
        result != null -> buildString {
            result.exitCode?.let { append("退出码 $it · ") }
            append("${result.durationMs} ms")
        }
        else -> "准备中…"
    }
    val output = result?.output.orEmpty()
    val displayOutput = when {
        output.isNotBlank() -> output
        result?.success == true -> "无输出"
        else -> ""
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Transparent upper half: the previous app stays visible through the translucent
        // window, and tapping outside the panel closes it.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.5f)
                .pointerInput(Unit) { detectTapGestures { onClose() } }
        )

        // The actual shortcut window: compact panel on the bottom half of the screen.
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.5f),
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            color = TerminalColors.Background,
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 8.dp, bottom = 4.dp)
                        .size(width = 32.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(TerminalColors.Muted.copy(alpha = 0.35f))
                        .align(Alignment.CenterHorizontally)
                )
                Text(
                    shortcutName,
                    color = TerminalColors.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        session?.let { "${it.name} · ${it.identity}" } ?: "正在读取主机…",
                        color = TerminalColors.Muted.copy(alpha = 0.85f),
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (running) {
                        CircularProgressIndicator(
                            color = TerminalColors.Muted,
                            strokeWidth = 1.5.dp,
                            modifier = Modifier.size(10.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                    } else if (result != null || error != null) {
                        Box(
                            Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        statusText,
                        color = if (failed) TerminalColors.Error else TerminalColors.Muted,
                        fontSize = 10.5.sp
                    )
                }
                if (command.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        command.trim(),
                        color = TerminalColors.Muted.copy(alpha = 0.75f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(TerminalColors.Surface)
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp)
                ) {
                    when {
                        running && output.isBlank() -> Text(
                            "等待输出…",
                            color = TerminalColors.Muted,
                            fontSize = 11.sp
                        )
                        displayOutput.isNotBlank() -> SelectionContainer {
                            Text(
                                displayOutput,
                                color = when {
                                    failed -> TerminalColors.Error
                                    displayOutput == "无输出" -> TerminalColors.Muted
                                    else -> TerminalColors.Text
                                },
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                        error != null -> Text(error, color = TerminalColors.Error, fontSize = 12.sp)
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 2.dp)
                        .height(52.dp)
                ) {
                    TextButton(
                        onClick = onRetry,
                        enabled = canRetry,
                        modifier = Modifier.align(Alignment.CenterStart)
                    ) {
                        Text("重试", fontSize = 12.sp)
                    }
                    // Large primary close control at the bottom center (replaces the old
                    // small top-right X).
                    Button(
                        onClick = onClose,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .height(44.dp)
                            .width(160.dp),
                        shape = RoundedCornerShape(22.dp),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TerminalColors.Accent,
                            contentColor = TerminalColors.Background
                        )
                    ) {
                        Text("关闭", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    TextButton(
                        onClick = onCopyOutput,
                        enabled = outcomeStateOutput(result, error).isNotBlank(),
                        modifier = Modifier.align(Alignment.CenterEnd)
                    ) {
                        Text("复制", fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (hostKeyPrompt != null) {
        AlertDialog(
            onDismissRequest = onRejectHostKey,
            title = { Text("确认服务器身份") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text("首次连接这台服务器或主机密钥变化，请核对指纹。", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(10.dp))
                    Surface(color = TerminalColors.Surface, shape = RoundedCornerShape(10.dp)) {
                        Text(
                            hostKeyPrompt,
                            modifier = Modifier.padding(10.dp),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = TerminalColors.Text
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("接受后会写入本机 known_hosts。", style = MaterialTheme.typography.bodySmall, color = TerminalColors.Muted)
                }
            },
            confirmButton = { TextButton(onClick = onAcceptHostKey) { Text("信任并继续") } },
            dismissButton = { TextButton(onClick = onRejectHostKey) { Text("取消") } }
        )
    }
}

private fun outcomeStateOutput(result: ShortcutRunResult?, error: String?): String =
    result?.output?.takeIf { it.isNotBlank() } ?: error.orEmpty()
