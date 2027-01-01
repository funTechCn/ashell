package com.ashell.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Full-screen read-only text field containing the terminal buffer. All text is selected
 * initially; the user can drag the native selection handles to narrow the selection, then
 * copy only the selected part via the top bar button.
 */
@Composable
fun TerminalTextSelectionDialog(
    text: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var fieldValue by remember(text) {
        mutableStateOf(
            TextFieldValue(
                text = text,
                selection = TextRange(0, text.length)
            )
        )
    }
    val focusRequester = remember { FocusRequester() }
    val verticalScroll = rememberScrollState()

    LaunchedEffect(text) {
        runCatching { focusRequester.requestFocus() }
    }

    fun copySelected() {
        val start = minOf(fieldValue.selection.start, fieldValue.selection.end)
            .coerceIn(0, text.length)
        val end = maxOf(fieldValue.selection.start, fieldValue.selection.end)
            .coerceIn(0, text.length)
        if (end <= start) {
            Toast.makeText(context, "请先在文本框中拖动选区手柄选择内容", Toast.LENGTH_SHORT).show()
            return
        }
        val selected = text.substring(start, end)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Ashell terminal", selected))
        Toast.makeText(context, "已复制所选 ${end - start} 个字符", Toast.LENGTH_SHORT).show()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = TerminalColors.Background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "终端文本选择",
                            color = TerminalColors.Text,
                            style = MaterialTheme.typography.titleMedium
                        )
                        val selectedCount = kotlin.math.abs(fieldValue.selection.end - fieldValue.selection.start)
                        Text(
                            "已选 $selectedCount / 共 ${text.length} 字符",
                            color = TerminalColors.Muted,
                            fontSize = 11.sp
                        )
                    }
                    TextButton(onClick = {
                        fieldValue = fieldValue.copy(selection = TextRange(0, text.length))
                    }) { Text("全选", color = TerminalColors.Accent, fontSize = 12.sp) }
                    TextButton(onClick = { copySelected() }) {
                        Text("复制所选", color = TerminalColors.Accent, fontSize = 12.sp)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("关闭", color = TerminalColors.Text, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(TerminalColors.Surface, RoundedCornerShape(10.dp))
                        .verticalScroll(verticalScroll)
                        .padding(12.dp)
                ) {
                    if (text.isEmpty()) {
                        Text("终端暂无文本输出", color = TerminalColors.Muted, fontSize = 13.sp)
                    } else {
                        val selectionColors = TextSelectionColors(
                            handleColor = TerminalColors.Accent,
                            backgroundColor = TerminalColors.Accent.copy(alpha = 0.32f)
                        )
                        CompositionLocalProvider(LocalTextSelectionColors provides selectionColors) {
                            BasicTextField(
                                value = fieldValue,
                                onValueChange = { updated ->
                                    // Editable text is intentionally not accepted; keep our immutable
                                    // snapshot and only track the user's selection change.
                                    fieldValue = fieldValue.copy(selection = updated.selection)
                                },
                                readOnly = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester),
                                textStyle = TextStyle(
                                    color = TerminalColors.Text,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.5.sp,
                                    lineHeight = 19.sp
                                ),
                                cursorBrush = SolidColor(TerminalColors.Accent)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "已默认全选全部终端文本（含回滚输出）。拖动两端的选区手柄可缩小或移动选择范围，长按选区可呼出系统复制菜单；点击上方「复制所选」把选区写入剪贴板。",
                    color = TerminalColors.Muted,
                    fontSize = 11.sp
                )
            }
        }
    }
}
