package com.ashell.shortcut

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.ashell.BuildConfig
import com.ashell.adb.AdbRemoteController
import com.ashell.adb.AdbRuntime
import com.ashell.data.ShellShortcutStore
import com.ashell.data.VaultStore
import com.ashell.ui.AshellTheme
import com.ashell.ui.OrientationSetting
import com.ashell.ui.TerminalIcons
import io.github.muntashirakon.adb.AdbPairingRequiredException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Circular remote-control screen for one saved ADB device. Reached from an
 * "ADB 遥控" shortcut (in-app panel, launcher shortcut or external intent).
 */
class AdbRemoteActivity : ComponentActivity() {
    private val controller by lazy { AdbRemoteController(applicationContext) }
    private var released = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OrientationSetting.apply(this)
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        if (!BuildConfig.DEBUG) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        val shortcutId = intent.getStringExtra(ShortcutPublisher.EXTRA_SHORTCUT_ID)
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)
        val initialName = intent.getStringExtra(EXTRA_NAME).orEmpty()
        val initialHost = intent.getStringExtra(EXTRA_HOST).orEmpty()
        val initialPort = intent.getIntExtra(EXTRA_PORT, 5555)

        setContent {
            AshellTheme(darkTheme = true) {
                AdbRemoteScreen(
                    initialName = initialName,
                    shortcutId = shortcutId,
                    sessionId = sessionId,
                    initialHost = initialHost,
                    initialPort = initialPort,
                    controller = controller,
                    onClose = { finish() }
                )
            }
        }
    }

    override fun onDestroy() {
        releaseOnce()
        super.onDestroy()
    }

    private fun releaseOnce() {
        if (released) return
        released = true
        Log.d("AshellAdbRemote", "releasing remote lease")
        controller.disconnect()
    }

    companion object {
        const val EXTRA_SESSION_ID = "adb_remote_session_id"
        const val EXTRA_HOST = "adb_remote_host"
        const val EXTRA_PORT = "adb_remote_port"
        const val EXTRA_NAME = "adb_remote_name"

        fun intent(
            context: Context,
            shortcutId: String,
            sessionId: String,
            name: String,
            host: String,
            port: Int
        ): Intent = Intent(context, AdbRemoteActivity::class.java)
            .setAction(ShortcutPublisher.ACTION_RUN_SHORTCUT)
            .putExtra(ShortcutPublisher.EXTRA_SHORTCUT_ID, shortcutId)
            .putExtra(EXTRA_SESSION_ID, sessionId)
            .putExtra(EXTRA_NAME, name)
            .putExtra(EXTRA_HOST, host)
            .putExtra(EXTRA_PORT, port)
    }
}

@Composable
private fun AdbRemoteScreen(
    initialName: String,
    shortcutId: String?,
    sessionId: String?,
    initialHost: String,
    initialPort: Int,
    controller: AdbRemoteController,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initialName) }
    var host by remember { mutableStateOf(initialHost) }
    var port by remember { mutableStateOf(initialPort) }
    var status by remember { mutableStateOf("正在连接…") }
    var connected by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    var inputOpen by remember { mutableStateOf(false) }
    var inputText by remember { mutableStateOf("") }
    var pairingOpen by remember { mutableStateOf(false) }
    var pairPort by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }
    var pairError by remember { mutableStateOf<String?>(null) }
    var pairBusy by remember { mutableStateOf(false) }
    var flashKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(attempt, sessionId, host, port) {
        if (host.isBlank() || port !in 1..65535) {
            val resolved = withContext(Dispatchers.IO) {
                val vault = VaultStore(context).load()
                val shortcut = shortcutId?.let { ShellShortcutStore(context).get(it) }
                val target = vault?.sessions?.firstOrNull {
                    it.id == (sessionId ?: shortcut?.sessionId)
                }
                target?.let { Triple(it.name, it.host, it.port) }
            }
            if (resolved == null) {
                connecting = false
                connected = false
                status = "未找到 ADB 设备"
                error = "请先在 Ashell 中新建 ADB 连接并绑定遥控器快捷指令。"
                return@LaunchedEffect
            }
            name = resolved.first
            host = resolved.second
            port = resolved.third
            return@LaunchedEffect
        }
        connecting = true
        connected = false
        error = null
        status = "正在连接…"
        val activeJob = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
        try {
            controller.connect(
                host = host,
                port = port,
                onStatus = { status = it },
                cancelled = { activeJob?.isActive != true }
            )
            connected = true
            status = "已连接"
        } catch (e: AdbPairingRequiredException) {
            connecting = false
            status = "需要配对"
            pairingOpen = true
            pairError = null
        } catch (e: Throwable) {
            connecting = false
            status = "连接失败"
            error = e.message ?: "无法连接 ADB 设备"
        } finally {
            connecting = false
        }
    }

    fun vibrate() {
        runCatching {
            val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(10, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(10)
            }
        }
    }

    fun press(label: String, keyCode: Int) {
        vibrate()
        flashKey = label
        scope.launch {
            val result = controller.keyevent(keyCode)
            result.onFailure {
                connected = false
                status = "连接已断开"
                error = it.message ?: "发送按键失败"
            }
            kotlinx.coroutines.delay(140)
            if (flashKey == label) flashKey = null
        }
    }

    fun sendInput(withEnter: Boolean) {
        val text = inputText
        if (text.isBlank()) return
        vibrate()
        scope.launch {
            val result = controller.sendText(text)
            if (result.isSuccess && withEnter) controller.keyevent(AdbRemoteController.KEY_ENTER)
            result.onFailure {
                connected = false
                status = "连接已断开"
                error = it.message ?: "发送文本失败"
            }.onSuccess {
                inputText = ""
                inputOpen = false
            }
        }
    }

    fun submitPairing() {
        val p = pairPort.trim().toIntOrNull()
        val c = pairCode.trim()
        if (p == null || p !in 1..65535 || c.isBlank()) {
            pairError = "请输入有效的配对端口和 6 位配对码。"
            return
        }
        pairBusy = true
        pairError = null
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { AdbRuntime.pair(context, host, p, c) }
            }
            pairBusy = false
            result.onSuccess {
                pairingOpen = false
                attempt++
            }.onFailure { pairError = it.message ?: "配对失败" }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Transparent upper half: the previous app remains visible; tapping it closes the panel.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.5f)
                .pointerInput(Unit) { detectTapGestures { onClose() } }
        )

        Surface(
            color = RemoteColors.Background,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            shadowElevation = 12.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.5f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 6.dp, bottom = 4.dp)
                        .size(width = 32.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(RemoteColors.Muted.copy(alpha = 0.35f))
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            name.ifBlank { "ADB 遥控" },
                            color = RemoteColors.Text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            if (host.isNotBlank()) "$host:$port · 30 分钟空闲自动断开" else "ADB 设备",
                            color = RemoteColors.Muted,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(color = statusColor(connected, connecting), shape = RoundedCornerShape(50)) {
                        Text(
                            status,
                            color = RemoteColors.Background,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    IconButton(onClick = { attempt++ }, enabled = !connecting, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = "重新连接", tint = RemoteColors.Accent,
                            modifier = Modifier.size(18.dp))
                    }
                }
                if (error != null) {
                    Text(
                        error ?: "",
                        color = RemoteColors.Error,
                        fontSize = 11.sp,
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                BoxWithConstraints(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    val disc = minOf(210.dp, maxWidth * 0.68f, maxHeight * 0.94f)
                    CircularDpad(
                        discSize = disc,
                        enabled = connected,
                        flashKey = flashKey,
                        onPress = { label, code -> press(label, code) }
                    )
                    if (connecting) {
                        CircularProgressIndicator(
                            color = RemoteColors.Accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 4.dp)
                                .size(20.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RemoteActionButton(
                        icon = Icons.Default.ArrowBack,
                        label = "返回",
                        enabled = connected,
                        modifier = Modifier.weight(1f)
                    ) { press("back", AdbRemoteController.KEY_BACK) }
                    RemoteActionButton(
                        icon = Icons.Default.Home,
                        label = "主页",
                        enabled = connected,
                        modifier = Modifier.weight(1f)
                    ) { press("home", AdbRemoteController.KEY_HOME) }
                    RemoteActionButton(
                        icon = TerminalIcons.Keyboard,
                        label = "输入",
                        enabled = connected,
                        modifier = Modifier.weight(1f)
                    ) { inputOpen = true }
                }
            }
        }
    }

    if (inputOpen) {
        AlertDialog(
            onDismissRequest = { inputOpen = false },
            title = { Text("输入文字到 ADB 设备") },
            text = {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("发送内容") },
                    placeholder = { Text("通过 adb input text 发送") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { sendInput(false) }),
                    shape = RoundedCornerShape(12.dp)
                )
            },
            confirmButton = {
                TextButton(onClick = { sendInput(false) }, enabled = inputText.isNotBlank()) {
                    Text("发送")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { sendInput(true) }, enabled = inputText.isNotBlank()) {
                        Text("发送并回车")
                    }
                    TextButton(onClick = { inputOpen = false }) { Text("取消") }
                }
            }
        )
    }

    if (pairingOpen) {
        AlertDialog(
            onDismissRequest = { pairingOpen = false },
            title = { Text("无线调试配对") },
            text = {
                Column {
                    Text("请在目标设备「无线调试」中查看配对端口与 6 位配对码。", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pairPort,
                        onValueChange = { pairPort = it.filter { ch -> ch.isDigit() }.take(5) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("配对端口") },
                        keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = pairCode,
                        onValueChange = { pairCode = it.filter { ch -> ch.isDigit() }.take(6) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("6 位配对码") },
                        keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
                    )
                    pairError?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, color = RemoteColors.Error, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { submitPairing() },
                    enabled = !pairBusy && pairPort.trim().toIntOrNull() in 1..65535 && pairCode.isNotBlank()
                ) { Text(if (pairBusy) "配对中…" else "配对并连接") }
            },
            dismissButton = { TextButton(onClick = { pairingOpen = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun CircularDpad(
    discSize: androidx.compose.ui.unit.Dp,
    enabled: Boolean,
    flashKey: String?,
    onPress: (String, Int) -> Unit
) {
    val offset = discSize * 0.34f
    val buttonSize = discSize * 0.24f
    val centerSize = discSize * 0.29f
    Box(
        modifier = Modifier.size(discSize),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF35415F),
                        Color(0xFF1E2740),
                        Color(0xFF111726)
                    ),
                    center = center,
                    radius = radius
                ),
                radius = radius,
                center = center
            )
            // Diagonal cross dividers between the four sectors.
            val d = radius * 0.72f
            val stroke = Color(0x33A9C6FF)
            drawLine(stroke, Offset(center.x - d, center.y - d), Offset(center.x + d, center.y + d), 1.5.dp.toPx())
            drawLine(stroke, Offset(center.x - d, center.y + d), Offset(center.x + d, center.y - d), 1.5.dp.toPx())
            drawCircle(Color(0x3300D2FF), radius = radius, center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
        }

        DpadCircleButton(
            icon = Icons.Default.KeyboardArrowUp,
            highlighted = flashKey == "up",
            enabled = enabled,
            size = buttonSize,
            modifier = Modifier.offset(y = -offset)
        ) { onPress("up", AdbRemoteController.KEY_UP) }
        DpadCircleButton(
            icon = Icons.Default.KeyboardArrowDown,
            highlighted = flashKey == "down",
            enabled = enabled,
            size = buttonSize,
            modifier = Modifier.offset(y = offset)
        ) { onPress("down", AdbRemoteController.KEY_DOWN) }
        DpadCircleButton(
            icon = Icons.Default.KeyboardArrowLeft,
            highlighted = flashKey == "left",
            enabled = enabled,
            size = buttonSize,
            modifier = Modifier.offset(x = -offset)
        ) { onPress("left", AdbRemoteController.KEY_LEFT) }
        DpadCircleButton(
            icon = Icons.Default.KeyboardArrowRight,
            highlighted = flashKey == "right",
            enabled = enabled,
            size = buttonSize,
            modifier = Modifier.offset(x = offset)
        ) { onPress("right", AdbRemoteController.KEY_RIGHT) }

        Surface(
            onClick = { if (enabled) onPress("ok", AdbRemoteController.KEY_OK) },
            enabled = enabled,
            shape = CircleShape,
            color = if (flashKey == "ok") RemoteColors.Accent.copy(alpha = 0.85f)
            else RemoteColors.Accent.copy(alpha = 0.22f),
            modifier = Modifier.size(centerSize)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    "OK",
                    color = RemoteColors.Accent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun DpadCircleButton(
    icon: ImageVector,
    highlighted: Boolean,
    enabled: Boolean,
    size: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (highlighted) RemoteColors.Accent.copy(alpha = 0.45f)
        else Color.White.copy(alpha = 0.06f),
        modifier = modifier.size(size)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (highlighted) Color.White else RemoteColors.Accent,
                modifier = Modifier.size(size * 0.52f)
            )
        }
    }
}

@Composable
private fun RemoteActionButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        color = RemoteColors.Card,
        modifier = modifier.height(48.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (enabled) RemoteColors.Accent else RemoteColors.Muted,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                label,
                color = if (enabled) RemoteColors.Text else RemoteColors.Muted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

private fun statusColor(connected: Boolean, connecting: Boolean): Color = when {
    connected -> Color(0xFF35D6A4)
    connecting -> Color(0xFFF2C14E)
    else -> Color(0xFFF07178)
}

private object RemoteColors {
    val Background = Color(0xFF101018)
    val Card = Color(0xFF1A1A2E)
    val Accent = Color(0xFF00D2FF)
    val Text = Color(0xFFE8ECF5)
    val Muted = Color(0xFF93A2BE)
    val Error = Color(0xFFFF8A80)
}
