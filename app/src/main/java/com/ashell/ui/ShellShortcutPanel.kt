package com.ashell.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ashell.data.ShellShortcut
import com.ashell.data.ShellShortcutStore
import com.ashell.data.SessionProtocol
import com.ashell.data.ShortcutKind
import com.ashell.data.SshSession
import com.ashell.shortcut.AdbRemoteActivity
import com.ashell.shortcut.ShortcutPublisher
import java.util.UUID

/**
 * In-app management panel for custom SSH command shortcuts. Each shortcut binds one
 * saved host to one shell command; tapping 运行 opens the standalone ShortcutRunActivity
 * window instead of running inside the main activity.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShellShortcutPanel(
    sessions: List<SshSession>,
    onDismiss: () -> Unit,
    onChanged: () -> Unit = {}
) {
    val context = LocalContext.current
    val store = remember(context) { ShellShortcutStore(context.applicationContext) }
    var shortcuts by remember { mutableStateOf(store.load()) }
    var editorVisible by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ShellShortcut?>(null) }
    var deleting by remember { mutableStateOf<ShellShortcut?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    DisposableEffect(Unit) {
        ShortcutPublisher.publish(context, shortcuts)
        onDispose { }
    }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    fun copyText(label: String, value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, value))
        toast("已复制$label")
    }

    fun openShortcut(shortcut: ShellShortcut) {
        if (shortcut.kind == ShortcutKind.AdbRemote) {
            val target = sessions.firstOrNull {
                it.id == shortcut.sessionId && it.protocol == SessionProtocol.ADB
            }
            if (target == null) {
                toast("找不到该遥控绑定的 ADB 设备，请编辑快捷指令重新选择设备。")
                return
            }
            context.startActivity(
                AdbRemoteActivity.intent(
                    context, shortcut.id, target.id, target.name, target.host, target.port
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            onDismiss()
            return
        }
        val target = sessions.firstOrNull {
            it.id == shortcut.sessionId && it.protocol == SessionProtocol.SSH
        }
        if (target == null) {
            toast("找不到该快捷指令绑定的 SSH 主机，请编辑快捷指令重新选择主机。")
            return
        }
        val intent = ShortcutPublisher.runIntent(context, shortcut.id).apply {
            // Standalone task/window: do not share the Ashell main activity's task.
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        }
        context.startActivity(intent)
        onDismiss()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        if (editorVisible) {
            ShortcutEditor(
                initial = editing,
                sessions = sessions,
                onCancel = {
                    editorVisible = false
                    editing = null
                },
                onSave = { shortcut ->
                    shortcuts = store.upsert(shortcut)
                    editorVisible = false
                    editing = null
                    ShortcutPublisher.publish(context, shortcuts)
                    onChanged()
                },
                onCopyId = { id -> copyText("快捷指令 ID", id) },
                toast = { message -> toast(message) }
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        Text(
                            "快捷指令（${shortcuts.size}）",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            "SSH 命令 / ADB 圆盘遥控 · 可添加到桌面",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = {
                        editing = null
                        editorVisible = true
                    }) { Text("＋ 新建") }
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
                Spacer(Modifier.height(4.dp))
                if (shortcuts.isEmpty()) {
                    Text(
                        "还没有快捷指令。点击「＋ 新建」，可创建 SSH 命令快捷指令或连接指定 ADB 设备的圆盘遥控器。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 325.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(shortcuts, key = { it.id }) { shortcut ->
                            val session = sessions.firstOrNull { it.id == shortcut.sessionId }
                            ShortcutRow(
                                shortcut = shortcut,
                                session = session,
                                onRun = { openShortcut(shortcut) },
                                onEdit = {
                                    editing = shortcut
                                    editorVisible = true
                                },
                                onCopyId = { copyText("快捷指令 ID", shortcut.id) },
                                onPin = {
                                    ShortcutPublisher.publish(context, shortcuts)
                                    val activity = findActivity(context)
                                    if (activity != null && ShortcutPublisher.requestPin(activity, shortcut)) {
                                        toast("已请求添加到桌面，请在桌面确认")
                                    } else {
                                        toast("当前桌面不支持固定快捷方式；可长按桌面 Ashell 图标查看快捷方式")
                                    }
                                },
                                onDelete = { deleting = shortcut }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    "外部调用：其他 App 在「快捷方式」选择器里选「Ashell 快捷指令」即可获取；也可发送 action=com.ashell.action.RUN_SHORTCUT 并附加 shortcut_id=<上方 ⋯→复制 ID>，或打开 URI ashell://shortcut/<ID>；可加 auto_close=true 在执行结束后自动返回结果。命令将在目标主机上无确认执行。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (deleting != null) {
        val target = deleting!!
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除快捷指令？") },
            text = { Text("“${target.name}”将从本机和桌面快捷方式中移除，不会影响目标 SSH 主机上的任何内容。") },
            confirmButton = {
                TextButton(onClick = {
                    shortcuts = store.delete(target.id)
                    deleting = null
                    ShortcutPublisher.publish(context, shortcuts)
                    onChanged()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("取消") }
            }
        )
    }

}

@Composable
private fun ShortcutRow(
    shortcut: ShellShortcut,
    session: SshSession?,
    onRun: () -> Unit,
    onEdit: () -> Unit,
    onCopyId: () -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    Surface(
        color = colors.surfaceVariant.copy(alpha = 0.4f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    shortcut.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (session != null) "${session.name} · ${session.identity}"
                    else "目标不存在（请编辑重新选择）",
                    color = if (session != null) colors.primary else colors.error,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (shortcut.kind == ShortcutKind.AdbRemote) "ADB 圆盘遥控（方向/确定/返回/主页/输入）"
                    else shortcut.command.replace('\n', '⏎'),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = onRun,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(32.dp),
                shape = RoundedCornerShape(8.dp)
            ) { Text("运行", fontSize = 11.5.sp) }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(34.dp)) {
                    Text("⋯", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.onSurfaceVariant)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("编辑") }, onClick = {
                        menuOpen = false
                        onEdit()
                    })
                    DropdownMenuItem(text = { Text("复制快捷指令 ID") }, onClick = {
                        menuOpen = false
                        onCopyId()
                    })
                    DropdownMenuItem(text = { Text("添加到桌面") }, onClick = {
                        menuOpen = false
                        onPin()
                    })
                    DropdownMenuItem(text = {
                        Text("删除", color = colors.error)
                    }, onClick = {
                        menuOpen = false
                        onDelete()
                    })
                }
            }
        }
    }
}

@Composable
private fun ShortcutEditor(
    initial: ShellShortcut?,
    sessions: List<SshSession>,
    onCancel: () -> Unit,
    onSave: (ShellShortcut) -> Unit,
    onCopyId: (String) -> Unit,
    toast: (String) -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val newId = remember(initial) { initial?.id ?: "sc-${UUID.randomUUID()}" }
    val createdAt = remember(initial) { initial?.createdAt ?: System.currentTimeMillis() }
    var kind by remember(initial) { mutableStateOf(initial?.kind ?: ShortcutKind.Command) }
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var selectedSessionId by remember(initial) { mutableStateOf(initial?.sessionId) }
    var command by remember(initial) { mutableStateOf(initial?.command.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    var pickingHost by remember { mutableStateOf(false) }
    var hostQuery by remember { mutableStateOf("") }
    val neededProtocol = when (kind) {
        ShortcutKind.Command -> SessionProtocol.SSH
        ShortcutKind.AdbRemote -> SessionProtocol.ADB
    }
    val availableSessions = sessions.filter { it.protocol == neededProtocol }
    val selectedSession = availableSessions.firstOrNull { it.id == selectedSessionId }

    if (pickingHost) {
        val filtered = remember(availableSessions, hostQuery) {
            val needle = hostQuery.trim()
            if (needle.isEmpty()) availableSessions
            else availableSessions.filter {
                it.name.contains(needle, true) || it.host.contains(needle, true) ||
                    it.identity.contains(needle, true) || it.groupLabel.contains(needle, true)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    "选择 ${neededProtocol.label} 目标（${availableSessions.size}）",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { pickingHost = false }) { Text("返回") }
            }
            OutlinedTextField(
                value = hostQuery,
                onValueChange = { hostQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("搜索名称、地址、账号或分组") },
                shape = RoundedCornerShape(12.dp)
            )
            Spacer(Modifier.height(6.dp))
            if (filtered.isEmpty()) {
                Text(
                    if (availableSessions.isEmpty()) "还没有已保存的 ${neededProtocol.label} 连接，请先回首页新建。" else "没有匹配的目标",
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    items(filtered, key = { it.id }) { session ->
                        Surface(
                            onClick = {
                                selectedSessionId = session.id
                                pickingHost = false
                                error = null
                            },
                            color = if (session.id == selectedSessionId) colors.primaryContainer
                            else colors.surfaceVariant.copy(alpha = 0.4f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                                Text(session.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${session.identity} · ${session.groupLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp)
            .padding(bottom = 16.dp)
    ) {
        Text(
            if (initial == null) "新建快捷指令" else "编辑快捷指令",
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ShortcutKind.values().forEach { item ->
                FilterChip(
                    selected = kind == item,
                    onClick = {
                        if (kind != item) {
                            kind = item
                            selectedSessionId = null
                            error = null
                        }
                    },
                    label = { Text(if (item == ShortcutKind.Command) "SSH 命令" else "ADB 遥控") }
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("名称（显示在快捷面板和桌面快捷方式）") },
            shape = RoundedCornerShape(10.dp)
        )
        Spacer(Modifier.height(6.dp))
        Surface(
            onClick = { pickingHost = true },
            shape = RoundedCornerShape(10.dp),
            color = colors.surfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (kind == ShortcutKind.AdbRemote) "目标 ADB 设备" else "目标 SSH 主机",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                    Text(
                        if (selectedSession != null) "${selectedSession.name} · ${selectedSession.identity}"
                        else if (availableSessions.isEmpty()) "还没有已保存的 ${neededProtocol.label} 连接，请先回首页新建"
                        else "点击选择${neededProtocol.label}目标",
                        color = if (selectedSession != null) colors.onSurface else colors.error,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text("更换", color = colors.primary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(6.dp))
        if (kind == ShortcutKind.Command) {
            OutlinedTextField(
                value = command,
                onValueChange = { command = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 200.dp),
                label = { Text("Shell 命令（支持多行）") },
                placeholder = { Text("例如：uptime 或 systemctl restart nginx", fontSize = 12.sp) },
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = colors.onSurface
                ),
                minLines = 3,
                maxLines = 8,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                shape = RoundedCornerShape(10.dp)
            )
        } else {
            Text(
                "运行后显示圆盘遥控器：上/下/左/右/确定、返回、主页通过 ADB keyevent 发送；点「输入」弹出输入法，文字经 adb input text 发送到目标设备。支持添加到桌面快捷方式。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        error?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                "调用 ID：$newId",
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("Ashell shortcut id", newId))
                toast("已复制快捷指令 ID")
            }) { Text("复制 ID", fontSize = 11.sp) }
        }
        Text(
            "保存后立即注册为系统动态快捷方式（桌面长按 Ashell 图标可见），也可在列表里选择「添加到桌面」。其他 App 可在「快捷方式」选择器里选「Ashell 快捷指令」获取，也可用 action=com.ashell.action.RUN_SHORTCUT + shortcut_id 或 URI ashell://shortcut/<ID> 调用。命令将以保存的 SSH 账号直接执行，没有二次确认。",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    val trimmedName = name.trim()
                    val trimmedCommand = command.trim()
                    error = when {
                        trimmedName.isEmpty() -> "请填写快捷指令名称。"
                        selectedSessionId == null || selectedSession == null ->
                            if (kind == ShortcutKind.AdbRemote) "请选择目标 ADB 设备。" else "请选择目标 SSH 主机。"
                        kind == ShortcutKind.Command && trimmedCommand.isEmpty() -> "请填写要执行的 Shell 命令。"
                        else -> null
                    }
                    if (error == null) {
                        onSave(
                            ShellShortcut(
                                id = newId,
                                name = trimmedName,
                                sessionId = selectedSessionId!!,
                                command = if (kind == ShortcutKind.Command) trimmedCommand else "",
                                createdAt = createdAt,
                                updatedAt = System.currentTimeMillis(),
                                kind = kind
                            )
                        )
                    }
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) { Text("保存") }
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) { Text("取消") }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "提示：SSH 命令在执行瞬间连接目标主机；ADB 遥控会保持一条 ADB 连接直到关闭遥控界面。",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
    }
}

private fun findActivity(context: Context): Activity? {
    var current: Context? = context
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
