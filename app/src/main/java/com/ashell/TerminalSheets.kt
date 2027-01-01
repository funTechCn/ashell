package com.ashell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ashell.data.HistoryEntry
import com.ashell.data.QuickCommand
import com.ashell.ui.TerminalColors
import com.ashell.ui.rememberTopVisible
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Compact single-row overflow menu button ("⋯") used by history and quick command rows. */
@Composable
private fun RowMenuButton(
    items: List<Pair<String, () -> Unit>>,
    destructiveIndex: Int? = null
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(38.dp)) {
            Text(
                "⋯",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEachIndexed { index, (label, action) ->
                DropdownMenuItem(
                    text = {
                        Text(
                            label,
                            color = if (index == destructiveIndex) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurface
                        )
                    },
                    onClick = {
                        open = false
                        action()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryCommandSheet(
    history: List<HistoryEntry>,
    connected: Boolean,
    onDismiss: () -> Unit,
    onExecute: (String) -> Unit,
    onFill: (String) -> Unit,
    onToQuick: (String) -> Boolean,
    onClear: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<HistoryEntry?>(null) }
    var editText by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val topVisible = rememberTopVisible(listState)

    val filtered = remember(history, query) {
        val needle = query.trim()
        if (needle.isEmpty()) history
        else history.filter { it.cmd.contains(needle, ignoreCase = true) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        if (editing != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp)
            ) {
                Text(
                    "编辑并执行命令（支持多行）",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("命令") },
                    minLines = 3,
                    maxLines = 10,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            val command = editText
                            editing = null
                            if (command.isNotBlank()) onExecute(command)
                        },
                        enabled = editText.isNotBlank() && connected,
                        modifier = Modifier.weight(1f)
                    ) { Text("执行") }
                    OutlinedButton(
                        onClick = { editing = null },
                        modifier = Modifier.weight(1f)
                    ) { Text("返回列表") }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 12.dp)
            ) {
                if (topVisible) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    ) {
                        Text(
                            "会话历史命令 (${history.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        if (history.isNotEmpty()) {
                            TextButton(onClick = { confirmClear = true }) {
                                Text("清空", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        TextButton(onClick = onDismiss) { Text("关闭") }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        singleLine = true,
                        label = { Text("搜索历史命令") },
                        shape = RoundedCornerShape(12.dp)
                    )
                    notice?.let {
                        Text(
                            it,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (history.isEmpty()) "还没有历史命令" else "没有匹配的命令",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.heightIn(max = 560.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(filtered, key = { it.cmd }) { entry ->
                            HistoryEntryRow(
                                entry = entry,
                                enabled = connected,
                                onRun = { onExecute(entry.cmd) },
                                onFill = { onFill(entry.cmd) },
                                onEdit = {
                                    editText = entry.cmd
                                    editing = entry
                                },
                                onToQuick = {
                                    notice = if (onToQuick(entry.cmd)) "已加入快速命令" else "该命令已在快速命令中"
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空这个会话的历史命令？") },
            text = { Text("只影响当前会话关联的命令历史，不影响远端服务器文件。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClear()
                    }
                ) { Text("清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun HistoryEntryRow(
    entry: HistoryEntry,
    enabled: Boolean,
    onRun: () -> Unit,
    onFill: () -> Unit,
    onEdit: () -> Unit,
    onToQuick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onFill,
        color = colors.surfaceVariant.copy(alpha = 0.4f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.cmd.replace('\n', '⏎'),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${formatHistoryTime(entry.ts)} · ${if (entry.source == "remote") "远端" else "本机"} · ${entry.count} 次",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            RowMenuButton(
                items = listOf(
                    "执行" to onRun,
                    "填入命令行草稿" to onFill,
                    "编辑后执行" to onEdit,
                    "存为快速命令" to onToQuick
                )
            )
        }
    }
}

private fun formatHistoryTime(timeMillis: Long): String {
    if (timeMillis <= 0L) return "未知时间"
    val now = System.currentTimeMillis()
    val pattern = if (kotlin.math.abs(now - timeMillis) > 365L * 24 * 3600 * 1000) {
        "yyyy-MM-dd HH:mm"
    } else {
        "MM-dd HH:mm"
    }
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timeMillis))
}

@Composable
fun CommandDraftBar(
    draft: String,
    connected: Boolean,
    onChange: (String) -> Unit,
    onExecute: () -> Unit,
    onClear: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val preview = remember(draft) { draft.replace('\n', '⏎') }
    Surface(
        color = TerminalColors.Surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (expanded) Modifier else Modifier.heightIn(min = 34.dp)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (expanded) "命令行草稿（可修改后执行）" else "草稿: $preview",
                    style = MaterialTheme.typography.labelMedium,
                    color = TerminalColors.Accent,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (expanded) Modifier else Modifier
                        )
                )
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起" else "展开")
                }
                TextButton(onClick = onClear) { Text("清空") }
                Button(onClick = onExecute, enabled = connected && draft.isNotBlank()) {
                    Text("执行")
                }
            }
            if (expanded) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = onChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 72.dp, max = 180.dp),
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = TerminalColors.Text
                    ),
                    placeholder = { Text("从 SFTP 发送的脚本或快速命令会填入这里", fontSize = 12.sp) },
                    shape = RoundedCornerShape(10.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickCommandSheet(
    quickCommands: List<QuickCommand>,
    connected: Boolean,
    onDismiss: () -> Unit,
    onUse: (String) -> Unit,
    onExecute: (String) -> Unit,
    onSave: (String, String, String?) -> Result<List<QuickCommand>>,
    onDelete: (String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editingName by remember { mutableStateOf("") }
    var editingCommand by remember { mutableStateOf("") }
    var editorVisible by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<QuickCommand?>(null) }
    val listState = rememberLazyListState()
    val topVisible = rememberTopVisible(listState)

    val filtered = remember(quickCommands, query) {
        val needle = query.trim()
        if (needle.isEmpty()) quickCommands
        else quickCommands.filter {
            it.name.contains(needle, ignoreCase = true) ||
                it.command.contains(needle, ignoreCase = true)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        if (editorVisible) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp)
            ) {
                Text(
                    if (editingId == null) "新建快速命令" else "编辑快速命令",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = editingName,
                    onValueChange = { editingName = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("名称") },
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = editingCommand,
                    onValueChange = { editingCommand = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("命令（支持多行）") },
                    minLines = 3,
                    maxLines = 10,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    shape = RoundedCornerShape(12.dp)
                )
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            val result = onSave(editingName, editingCommand, editingId)
                            result.onSuccess {
                                editorVisible = false
                                error = null
                            }.onFailure {
                                error = it.message ?: "保存失败"
                            }
                        },
                        enabled = editingCommand.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) { Text("保存") }
                    OutlinedButton(
                        onClick = { editorVisible = false; error = null },
                        modifier = Modifier.weight(1f)
                    ) { Text("取消") }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 12.dp)
            ) {
                if (topVisible) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    ) {
                        Text(
                            "快速命令 (${quickCommands.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            editingId = null
                            editingName = ""
                            editingCommand = ""
                            error = null
                            editorVisible = true
                        }) { Text("新建") }
                        TextButton(onClick = onDismiss) { Text("关闭") }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        singleLine = true,
                        label = { Text("搜索名称或命令") },
                        shape = RoundedCornerShape(12.dp)
                    )
                }
                Spacer(Modifier.height(6.dp))
                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (quickCommands.isEmpty()) "还没有快速命令。可在「历史命令」里点「存为快速」，或在这里新建。" else "没有匹配的快速命令",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.heightIn(max = 560.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(filtered, key = { it.id }) { item ->
                            QuickCommandRow(
                                item = item,
                                connected = connected,
                                onUse = { onUse(item.command) },
                                onExecute = { onExecute(item.command) },
                                onEdit = {
                                    editingId = item.id
                                    editingName = item.name
                                    editingCommand = item.command
                                    error = null
                                    editorVisible = true
                                },
                                onDelete = { confirmDelete = item }
                            )
                        }
                    }
                }
            }
        }
    }

    confirmDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除快速命令？") },
            text = { Text("“${item.name}” 会从快速命令中移除。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    onDelete(item.id)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun QuickCommandRow(
    item: QuickCommand,
    connected: Boolean,
    onUse: () -> Unit,
    onExecute: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onUse,
        color = colors.surfaceVariant.copy(alpha = 0.4f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.preview.replace('\n', '⏎'),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            RowMenuButton(
                items = listOf(
                    "执行" to onExecute,
                    "填入命令行草稿" to onUse,
                    "编辑" to onEdit,
                    "删除" to onDelete
                ),
                destructiveIndex = 3
            )
        }
    }
}
