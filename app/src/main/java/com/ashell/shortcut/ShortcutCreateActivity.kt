package com.ashell.shortcut

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ashell.data.ShellShortcut
import com.ashell.data.ShellShortcutStore
import com.ashell.data.ShortcutKind
import com.ashell.ui.AshellTheme
import com.ashell.ui.OrientationSetting
import com.ashell.ui.TerminalColors

/**
 * Exported legacy shortcut provider (`android.intent.action.CREATE_SHORTCUT`).
 *
 * Launchers, Tasker/Locale and shortcut-picker UIs in other apps only enumerate activities
 * with a CREATE_SHORTCUT intent-filter; Android's dynamic shortcuts (ShortcutManager) are
 * not visible to them.  This activity is the Ashell equivalent of MIUI-ify's
 * AllVolumeShortcutActivity / WirelessAdbShortcutActivity: it returns the classic trio
 * EXTRA_SHORTCUT_INTENT / EXTRA_SHORTCUT_NAME / EXTRA_SHORTCUT_ICON_RESOURCE pointing at
 * ShortcutRunActivity, so the selected SSH command can be run from the calling app.
 *
 * With one saved shortcut it returns immediately (like MIUI-ify).  With several it shows a
 * compact chooser first.
 */
class ShortcutCreateActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OrientationSetting.apply(this)
        val shortcuts = ShellShortcutStore(applicationContext).load()
        if (shortcuts.isEmpty()) {
            Toast.makeText(this, "请先在 Ashell 中新建快捷指令", Toast.LENGTH_LONG).show()
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        if (shortcuts.size == 1) {
            returnShortcut(shortcuts.first())
            return
        }
        enableEdgeToEdge()
        setContent {
            AshellTheme(darkTheme = true) {
                ShortcutCreateChooser(
                    shortcuts = shortcuts,
                    onPick = { returnShortcut(it) },
                    onCancel = {
                        setResult(Activity.RESULT_CANCELED)
                        finish()
                    }
                )
            }
        }
    }

    private fun returnShortcut(shortcut: ShellShortcut) {
        setResult(Activity.RESULT_OK, ShortcutPublisher.legacyShortcutResult(this, shortcut))
        finish()
    }
}

@Composable
private fun ShortcutCreateChooser(
    shortcuts: List<ShellShortcut>,
    onPick: (ShellShortcut) -> Unit,
    onCancel: () -> Unit
) {
    Surface(color = TerminalColors.Background, modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Ashell 快捷指令",
                        color = TerminalColors.Text,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "选择要提供给其他 App 的快捷方式",
                        color = TerminalColors.Muted,
                        fontSize = 12.sp
                    )
                }
                TextButton(onClick = onCancel) { Text("取消") }
            }
            Spacer(Modifier.height(10.dp))
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(shortcuts, key = { it.id }) { shortcut ->
                    Surface(
                        color = TerminalColors.Surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(shortcut) }
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Text(
                                shortcut.name,
                                color = TerminalColors.Text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (shortcut.kind == ShortcutKind.AdbRemote) "ADB 圆盘遥控"
                                else shortcut.command.trim().lineSequence().firstOrNull().orEmpty(),
                                color = TerminalColors.Muted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Text(
                "选择后，外部 App 会获得一个可直接运行的快捷方式。SSH 命令将使用已保存的账号直接执行；ADB 遥控会打开下半屏圆盘遥控界面。",
                color = TerminalColors.Muted,
                fontSize = 11.sp
            )
        }
    }
}
