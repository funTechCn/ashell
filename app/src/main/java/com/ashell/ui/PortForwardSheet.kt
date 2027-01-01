package com.ashell.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ashell.data.ForwardRuntime
import com.ashell.data.ForwardType
import com.ashell.data.PortForward
import java.util.UUID

/**
 * Manage SSH port-forwarding rules of one session. Used both from the connected terminal
 * (live apply/reload via TerminalViewModel) and from a saved session in the host list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PortForwardSheet(
    title: String,
    forwards: List<ForwardRuntime>,
    connected: Boolean,
    onDismiss: () -> Unit,
    onSave: (PortForward) -> Unit,
    onDelete: (String) -> Unit,
    onToggle: (PortForward) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var editing by remember { mutableStateOf<PortForward?>(null) }
    var editorVisible by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        if (editorVisible) {
            ForwardEditor(
                initial = editing,
                connected = connected,
                onCancel = {
                    editorVisible = false
                    editing = null
                },
                onSave = { rule ->
                    onSave(rule)
                    editorVisible = false
                    editing = null
                }
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        Text(
                            "端口转发 · $title",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            if (connected) "修改立即生效并保存到该会话" else "保存后将在连接该会话时自动启动",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = {
                        editing = null
                        editorVisible = true
                    }) { Text("＋ 新建转发") }
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
                Spacer(Modifier.height(4.dp))
                if (forwards.isEmpty()) {
                    Text(
                        "还没有端口转发规则。支持本地转发 -L、远程转发 -R 和动态 SOCKS5 代理 -D。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 330.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(forwards, key = { it.rule.id }) { runtime ->
                            ForwardRow(
                                runtime = runtime,
                                onToggle = { onToggle(runtime.rule) },
                                onEdit = {
                                    editing = runtime.rule
                                    editorVisible = true
                                },
                                onDelete = { onDelete(runtime.rule.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ForwardRow(
    runtime: ForwardRuntime,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val rule = runtime.rule
    val colors = MaterialTheme.colorScheme
    val statusText = runtime.message ?: when {
        runtime.active -> "运行中"
        !rule.enabled -> "已停用"
        else -> "连接后自动启动"
    }
    val statusColor = when {
        runtime.active -> TerminalColors.Success
        runtime.message != null && rule.enabled && runtime.message != "已停用" &&
            runtime.message != "连接后自动启动" && runtime.message != "正在连接…" &&
            runtime.message != "连接已断开" -> colors.error
        else -> colors.onSurfaceVariant
    }
    Surface(
        color = colors.surfaceVariant.copy(alpha = 0.4f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        rule.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        color = colors.primary.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            rule.type.label,
                            color = colors.primary,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                    if (rule.source == "moba") {
                        Spacer(Modifier.width(4.dp))
                        Text("MobaXterm 导入", fontSize = 9.5.sp, color = colors.onSurfaceVariant)
                    }
                }
                Text(
                    rule.summary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    statusText,
                    fontSize = 10.5.sp,
                    color = statusColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onToggle) { Text(if (rule.enabled) "停用" else "启用") }
            TextButton(onClick = onEdit) { Text("编辑") }
            IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = "删除转发 ${rule.name}",
                    tint = colors.error,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}

@Composable
private fun ForwardEditor(
    initial: PortForward?,
    connected: Boolean,
    onCancel: () -> Unit,
    onSave: (PortForward) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var id by remember { mutableStateOf(initial?.id ?: "fwd-${UUID.randomUUID()}") }
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var type by remember { mutableStateOf(initial?.type ?: ForwardType.Local) }
    var bindHost by remember { mutableStateOf(initial?.bindHost ?: "127.0.0.1") }
    var bindPort by remember { mutableStateOf(initial?.bindPort?.toString().orEmpty()) }
    var targetHost by remember {
        mutableStateOf(initial?.targetHost?.takeIf { it.isNotBlank() } ?: "127.0.0.1")
    }
    var targetPort by remember {
        mutableStateOf(initial?.targetPort?.takeIf { it > 0 }?.toString().orEmpty())
    }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp)
            .padding(bottom = 18.dp)
    ) {
        Text(
            if (initial == null) "新建端口转发" else "编辑端口转发",
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ForwardType.entries.forEach { item ->
                val selected = item == type
                if (selected) {
                    Button(
                        onClick = { type = item; error = null },
                        contentPadding = ButtonDefaults.ContentPadding,
                        modifier = Modifier.height(36.dp)
                    ) { Text(item.label, fontSize = 12.sp) }
                } else {
                    OutlinedButton(
                        onClick = { type = item; error = null },
                        contentPadding = ButtonDefaults.ContentPadding,
                        modifier = Modifier.height(36.dp)
                    ) { Text(item.label, fontSize = 12.sp) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("名称（可选）") },
            shape = RoundedCornerShape(10.dp)
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = bindHost,
                onValueChange = { bindHost = it },
                modifier = Modifier.weight(1.5f),
                singleLine = true,
                label = { Text(bindHostLabel(type)) },
                shape = RoundedCornerShape(10.dp)
            )
            OutlinedTextField(
                value = bindPort,
                onValueChange = { bindPort = it.filter(Char::isDigit).take(5) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text(bindPortLabel(type)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(10.dp)
            )
        }
        if (type != ForwardType.Dynamic) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = targetHost,
                    onValueChange = { targetHost = it },
                    modifier = Modifier.weight(1.5f),
                    singleLine = true,
                    label = { Text(if (type == ForwardType.Local) "目标主机（远端侧）" else "本机目标地址") },
                    shape = RoundedCornerShape(10.dp)
                )
                OutlinedTextField(
                    value = targetPort,
                    onValueChange = { targetPort = it.filter(Char::isDigit).take(5) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("目标端口") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(10.dp)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            when (type) {
                ForwardType.Local ->
                    "本机访问 $bindHost:${bindPort.ifBlank { "端口" }} 时，经 SSH 服务器转发到远端可达的 $targetHost:$targetPort。仅本机可用，建议绑定 127.0.0.1。"
                ForwardType.Remote ->
                    "远端服务器监听 $bindHost:${bindPort.ifBlank { "端口" }}，收到的连接经 SSH 转发到手机本机的 $targetHost:$targetPort。需要服务器允许 tcpip-forward。"
                ForwardType.Dynamic ->
                    "在手机本机启动无需认证的 SOCKS5 代理 $bindHost:${bindPort.ifBlank { "端口" }}（仅 CONNECT），浏览器或 App 配置为该 SOCKS5 代理即可经 SSH 访问远端网络。"
            },
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
        error?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    val bp = bindPort.trim().toIntOrNull()
                    val tp = targetPort.trim().toIntOrNull()
                    val bh = bindHost.trim()
                    val th = targetHost.trim()
                    error = when {
                        bp == null || bp !in 1..65535 -> "端口必须是 1–65535 的数字。"
                        type == ForwardType.Dynamic && bh.isBlank() -> "请填写本机绑定地址。"
                        type == ForwardType.Remote && bh.isBlank() -> "请填写远端绑定地址。"
                        type == ForwardType.Local && bh.isBlank() -> "请填写本机绑定地址。"
                        type != ForwardType.Dynamic && th.isBlank() -> "请填写目标主机。"
                        type != ForwardType.Dynamic && (tp == null || tp !in 1..65535) -> "目标端口必须是 1–65535 的数字。"
                        else -> null
                    }
                    if (error == null) {
                        val cleanType = type
                        val finalTargetHost = if (cleanType == ForwardType.Dynamic) "" else th
                        val finalTargetPort = if (cleanType == ForwardType.Dynamic) 0 else tp!!
                        val defaultName = when (cleanType) {
                            ForwardType.Local -> "本地转发 :$bp"
                            ForwardType.Remote -> "远程转发 :$bp"
                            ForwardType.Dynamic -> "SOCKS5 :$bp"
                        }
                        onSave(
                            PortForward(
                                id = id,
                                name = name.trim().ifEmpty { defaultName },
                                type = cleanType,
                                bindHost = bh,
                                bindPort = bp!!,
                                targetHost = finalTargetHost,
                                targetPort = finalTargetPort,
                                enabled = initial?.enabled ?: true,
                                source = initial?.source ?: "manual"
                            )
                        )
                    }
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) { Text("保存并应用") }
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) { Text("取消") }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            if (connected) "保存后立即在当前连接生效；停用或删除会关闭对应转发。" else "保存后将在连接该会话时自动启动已启用的规则。",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant
        )
    }
}

private fun bindHostLabel(type: ForwardType): String = when (type) {
    ForwardType.Local, ForwardType.Dynamic -> "绑定地址（本机）"
    ForwardType.Remote -> "远端绑定地址"
}

private fun bindPortLabel(type: ForwardType): String = when (type) {
    ForwardType.Local -> "本机端口"
    ForwardType.Remote -> "远端监听端口"
    ForwardType.Dynamic -> "SOCKS 端口"
}
