package com.ashell.sftp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ashell.BuildConfig
import com.ashell.data.TextFileTools
import com.ashell.ui.AshellTheme
import com.ashell.ui.OrientationSetting
import com.ashell.ui.TerminalColors
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack

class TextEditorActivity : ComponentActivity() {
    private val viewModel: TextEditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OrientationSetting.apply(this)
        if (!BuildConfig.DEBUG) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty().ifEmpty { SftpPaths.name(path) }
        viewModel.start(sessionId, path, name)

        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            AshellTheme {
                TextEditorScreen(
                    state = state,
                    onBack = {
                        setResult(RESULT_OK)
                        finish()
                    },
                    onTextChange = viewModel::onTextChange,
                    onUndo = viewModel::undo,
                    onRedo = viewModel::redo,
                    onSave = viewModel::save,
                    onReload = viewModel::load,
                    onEncoding = viewModel::setEncoding,
                    onLineEnding = viewModel::setLineEnding,
                    onDismissMessage = viewModel::dismissMessage,
                    onAcceptHostKey = { viewModel.respondHostKey(true) },
                    onRejectHostKey = { viewModel.respondHostKey(false) },
                    onFinished = {
                        setResult(RESULT_OK)
                        finish()
                    }
                )
            }
        }
    }

    companion object {
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_PATH = "path"
        const val EXTRA_NAME = "name"
        const val RESULT_SAVED = "saved"

        fun intent(context: Context, sessionId: String, path: String, name: String): Intent =
            Intent(context, TextEditorActivity::class.java)
                .putExtra(EXTRA_SESSION_ID, sessionId)
                .putExtra(EXTRA_PATH, path)
                .putExtra(EXTRA_NAME, name)
    }
}

@Composable
private fun EditorButton(
    text: String,
    enabled: Boolean = true,
    bold: Boolean = false,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(
            contentColor = TerminalColors.Accent,
            disabledContentColor = TerminalColors.Muted.copy(alpha = 0.45f)
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)
    ) {
        Text(
            text,
            fontSize = 12.sp,
            fontWeight = if (bold) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Medium
        )
    }
}

@Composable
private fun TextEditorScreen(
    state: EditorUiState,
    onBack: () -> Unit,
    onTextChange: (String) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSave: () -> Unit,
    onReload: () -> Unit,
    onEncoding: (String) -> Unit,
    onLineEnding: (LineEnding) -> Unit,
    onDismissMessage: () -> Unit,
    onAcceptHostKey: () -> Unit,
    onRejectHostKey: () -> Unit,
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    var fieldValue by remember { mutableStateOf(TextFieldValue(state.text)) }
    var confirmClose by remember { mutableStateOf(false) }
    var confirmReload by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var encodingOpen by remember { mutableStateOf(false) }
    var endingOpen by remember { mutableStateOf(false) }

    LaunchedEffect(state.text) {
        if (fieldValue.text != state.text) {
            fieldValue = TextFieldValue(state.text, selection = androidx.compose.ui.text.TextRange(state.text.length))
        }
    }

    BackHandler {
        if (state.modified) confirmClose = true else onFinished()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(TerminalColors.Background)
            .imePadding()
    ) {
        // Top bar: close / name / undo / redo / save / more
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(TerminalColors.Surface)
                .statusBarsPadding()
                .padding(start = 2.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { if (state.modified) confirmClose = true else onFinished() }, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.ArrowBack, contentDescription = "关闭", tint = TerminalColors.Text, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.name.ifEmpty { "文本编辑器" },
                    color = TerminalColors.Text,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (state.modified) "已修改 · 未保存" else "已打开",
                    color = if (state.modified) TerminalColors.Warning else TerminalColors.Muted,
                    fontSize = 10.sp,
                    maxLines = 1
                )
            }
            EditorButton("撤销", enabled = state.undoDepth > 0, onClick = onUndo)
            EditorButton("重做", enabled = state.redoDepth > 0, onClick = onRedo)
            EditorButton("保存", enabled = !state.saving && !state.loading, bold = true, onClick = onSave)
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                    Text("⋯", fontSize = 18.sp, color = TerminalColors.Text, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("重新从远端加载") },
                        onClick = {
                            menuOpen = false
                            if (state.modified) confirmReload = true else onReload()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("全选") },
                        onClick = {
                            menuOpen = false
                            fieldValue = fieldValue.copy(selection = androidx.compose.ui.text.TextRange(0, fieldValue.text.length))
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("复制") },
                        onClick = {
                            menuOpen = false
                            val value = fieldValue
                            val selected = if (value.selection.collapsed) value.text else value.text.substring(
                                value.selection.min.coerceIn(0, value.text.length),
                                value.selection.max.coerceIn(0, value.text.length)
                            )
                            clipboard?.setPrimaryClip(ClipData.newPlainText("文本", selected))
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("粘贴") },
                        onClick = {
                            menuOpen = false
                            val pasted = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                                ?.getItemAt(0)?.coerceToText(context)?.toString()
                            if (pasted != null) {
                                val text = TextFileTools.normalizeLineEndings(pasted)
                                val value = fieldValue
                                val start = value.selection.min.coerceIn(0, value.text.length)
                                val end = value.selection.max.coerceIn(0, value.text.length)
                                val newText = value.text.substring(0, start) + text + value.text.substring(end)
                                onTextChange(newText)
                                fieldValue = TextFieldValue(newText, selection = androidx.compose.ui.text.TextRange(start + text.length))
                            }
                        }
                    )
                }
            }
        }
        if (state.saving) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = TerminalColors.Accent)
        }

        // Editor area
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(TerminalColors.Background)
        ) {
            if (state.loading) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = TerminalColors.Accent, modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.height(10.dp))
                    Text("正在打开文件…", color = TerminalColors.Muted, fontSize = 12.sp)
                }
            } else {
                BasicTextField(
                    value = fieldValue,
                    onValueChange = { newValue ->
                        if (newValue.text != fieldValue.text) {
                            onTextChange(newValue.text)
                        }
                        fieldValue = newValue
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    textStyle = TextStyle(
                        color = TerminalColors.Text,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    ),
                    cursorBrush = SolidColor(TerminalColors.Accent)
                )
            }
        }

        // Status line
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(TerminalColors.Surface)
                .padding(horizontal = 10.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${state.lineCount} 行 · ${state.text.length} 字符 · ${state.encoding} · ${if (state.lineEnding == LineEnding.CRLF) "CRLF" else "LF"}",
                color = TerminalColors.Muted,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            state.notice?.let {
                Text(it, color = TerminalColors.Accent, fontSize = 10.5.sp, maxLines = 1)
            }
        }

        // Bottom toolbar: encoding / line ending / select / copy / paste / reload
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(TerminalColors.Surface)
                .navigationBarsPadding()
                .padding(horizontal = 4.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                TextButton(onClick = { encodingOpen = true }) {
                    Text(state.encoding, fontSize = 11.5.sp, color = TerminalColors.Accent)
                }
                DropdownMenu(expanded = encodingOpen, onDismissRequest = { encodingOpen = false }) {
                    TextEditorViewModel.ENCODINGS.forEach { encoding ->
                        DropdownMenuItem(
                            text = { Text(encoding) },
                            onClick = {
                                encodingOpen = false
                                onEncoding(encoding)
                            }
                        )
                    }
                }
            }
            Box {
                TextButton(onClick = { endingOpen = true }) {
                    Text(if (state.lineEnding == LineEnding.CRLF) "CRLF" else "LF", fontSize = 11.5.sp, color = TerminalColors.Accent)
                }
                DropdownMenu(expanded = endingOpen, onDismissRequest = { endingOpen = false }) {
                    LineEnding.values().forEach { ending ->
                        DropdownMenuItem(
                            text = { Text(ending.label) },
                            onClick = {
                                endingOpen = false
                                onLineEnding(ending)
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            EditorButton("全选", onClick = {
                fieldValue = fieldValue.copy(selection = androidx.compose.ui.text.TextRange(0, fieldValue.text.length))
            })
            EditorButton("复制", onClick = {
                val value = fieldValue
                val selected = if (value.selection.collapsed) value.text else value.text.substring(
                    value.selection.min.coerceIn(0, value.text.length),
                    value.selection.max.coerceIn(0, value.text.length)
                )
                clipboard?.setPrimaryClip(ClipData.newPlainText("文本", selected))
            })
            EditorButton("粘贴", onClick = {
                val pasted = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)?.coerceToText(context)?.toString()
                if (pasted != null) {
                    val text = TextFileTools.normalizeLineEndings(pasted)
                    val value = fieldValue
                    val start = value.selection.min.coerceIn(0, value.text.length)
                    val end = value.selection.max.coerceIn(0, value.text.length)
                    val newText = value.text.substring(0, start) + text + value.text.substring(end)
                    onTextChange(newText)
                    fieldValue = TextFieldValue(newText, selection = androidx.compose.ui.text.TextRange(start + text.length))
                }
            })
        }
    }

    if (confirmClose) {
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text("有未保存的修改") },
            text = { Text("关闭将丢弃当前修改，确定关闭吗？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClose = false
                    onFinished()
                }) { Text("不保存并关闭", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClose = false }) { Text("继续编辑") }
            }
        )
    }
    if (confirmReload) {
        AlertDialog(
            onDismissRequest = { confirmReload = false },
            title = { Text("重新加载？") },
            text = { Text("会丢弃当前未保存的修改，重新从远端读取文件。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReload = false
                    onReload()
                }) { Text("重新加载") }
            },
            dismissButton = {
                TextButton(onClick = { confirmReload = false }) { Text("取消") }
            }
        )
    }
    if (state.error != null) {
        AlertDialog(
            onDismissRequest = onDismissMessage,
            title = { Text("操作失败") },
            text = { Text(state.error) },
            confirmButton = { TextButton(onClick = onDismissMessage) { Text("关闭") } }
        )
    }
    state.hostKeyPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = onRejectHostKey,
            title = { Text("确认服务器身份") },
            text = { Text(prompt, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp) },
            confirmButton = { TextButton(onClick = onAcceptHostKey) { Text("信任并继续") } },
            dismissButton = { TextButton(onClick = onRejectHostKey) { Text("取消") } }
        )
    }
}
