package com.ashell.shortcut

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.ashell.R
import com.ashell.data.SessionProtocol
import com.ashell.data.ShellShortcut
import com.ashell.data.ShellShortcutStore
import com.ashell.data.ShortcutKind
import com.ashell.data.VaultStore

/**
 * Publishes user shortcuts as Android dynamic shortcuts (launcher long-press / pinning)
 * and builds the external Intent used by other apps to invoke them.
 */
object ShortcutPublisher {
    const val ACTION_RUN_SHORTCUT = "com.ashell.action.RUN_SHORTCUT"
    const val EXTRA_SHORTCUT_ID = "shortcut_id"
    const val EXTRA_AUTO_CLOSE = "auto_close"
    const val EXTRA_SUCCESS = "success"
    const val EXTRA_EXIT_CODE = "exit_code"
    const val EXTRA_OUTPUT = "output"
    const val EXTRA_ERROR = "error"

    /**
     * Always returns the exported [ShortcutRunActivity] so launcher shortcuts and
     * external callers (e.g. MIUI-ify) can launch both command and ADB remote shortcuts.
     * ShortcutRunActivity forwards ADB remotes to the dedicated remote panel.
     */
    fun runIntent(context: Context, shortcutId: String): Intent =
        Intent(context, ShortcutRunActivity::class.java)
            .setAction(ACTION_RUN_SHORTCUT)
            .putExtra(EXTRA_SHORTCUT_ID, shortcutId)
            .setData(Uri.parse("ashell://shortcut/$shortcutId"))

    fun buildInfo(context: Context, shortcut: ShellShortcut): ShortcutInfoCompat {
        val label = shortcut.name.ifBlank { "快捷指令" }
        return ShortcutInfoCompat.Builder(context.applicationContext, shortcut.id)
            .setShortLabel(label.take(20))
            .setLongLabel(label)
            .setIcon(IconCompat.createWithResource(context.applicationContext, R.drawable.ic_shortcut_launcher))
            .setIntent(runIntent(context.applicationContext, shortcut.id))
            .build()
    }

    /**
     * Builds the classic ("legacy") shortcut result expected by external shortcut pickers
     * that launch a CREATE_SHORTCUT activity for result.  This is the same contract used by
     * MIUI-ify's AllVolumeShortcutActivity / WirelessAdbShortcutActivity: the caller receives
     * EXTRA_SHORTCUT_INTENT, EXTRA_SHORTCUT_NAME and EXTRA_SHORTCUT_ICON_RESOURCE.
     */
    fun legacyShortcutResult(context: Context, shortcut: ShellShortcut): Intent {
        val intent = runIntent(context, shortcut.id)
        val result = Intent()
        result.putExtra(Intent.EXTRA_SHORTCUT_INTENT, intent)
        result.putExtra(Intent.EXTRA_SHORTCUT_NAME, shortcut.name.ifBlank { "快捷指令" })
        result.putExtra(
            Intent.EXTRA_SHORTCUT_ICON_RESOURCE,
            Intent.ShortcutIconResource.fromContext(context, R.drawable.ic_shortcut_launcher)
        )
        return result
    }

    /** Re-publishes the complete dynamic-shortcut list; silently ignores launcher limits. */
    fun publish(context: Context, shortcuts: List<ShellShortcut>? = null) {
        val ctx = context.applicationContext
        runCatching {
            val items = shortcuts ?: ShellShortcutStore(ctx).load()
            val max = runCatching { ShortcutManagerCompat.getMaxShortcutCountPerActivity(ctx) }
                .getOrDefault(5).coerceAtLeast(1)
            val infos = items.take(max).map { buildInfo(ctx, it) }
            ShortcutManagerCompat.setDynamicShortcuts(ctx, infos)
        }
    }

    fun reportUsed(context: Context, shortcutId: String) {
        runCatching { ShortcutManagerCompat.reportShortcutUsed(context.applicationContext, shortcutId) }
    }

    /** Asks the default launcher to pin the shortcut to the home screen (API 26+). */
    fun requestPin(activity: Activity, shortcut: ShellShortcut): Boolean {
        return runCatching {
            val callback = PendingIntent.getBroadcast(
                activity,
                shortcut.id.hashCode(),
                Intent(),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            ShortcutManagerCompat.requestPinShortcut(
                activity,
                buildInfo(activity, shortcut),
                callback.intentSender
            )
        }.getOrDefault(false)
    }
}
