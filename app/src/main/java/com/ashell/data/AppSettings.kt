package com.ashell.data

import android.content.Context

/** Small persistent app-level preferences shared by the home screen and terminal. */
object AppSettings {
    private const val FILE_NAME = "ashell_settings"
    private const val KEY_AUTO_HISTORY_SYNC = "auto_history_sync"

    fun autoHistorySync(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_HISTORY_SYNC, false)

    fun setAutoHistorySync(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_HISTORY_SYNC, enabled)
            .apply()
    }
}
