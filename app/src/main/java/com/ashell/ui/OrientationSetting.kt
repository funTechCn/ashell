package com.ashell.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo

/**
 * User-controlled screen orientation. Default is follow-system (not forced); the switch in
 * the Home overflow menu persists the preference and applies to every Ashell screen.
 */
object OrientationSetting {
    private const val PREFS = "ashell_settings"
    private const val KEY_FORCE_LANDSCAPE = "force_landscape"

    fun isForced(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_FORCE_LANDSCAPE, false)

    fun setForced(context: Context, forced: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FORCE_LANDSCAPE, forced)
            .apply()
    }

    fun apply(activity: Activity) {
        val target = if (isForced(activity)) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (activity.requestedOrientation != target) {
            activity.requestedOrientation = target
        }
    }

    /** Applies the setting to the Activity hosting a Compose context, if any. */
    fun applyTo(context: Context) {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is Activity) {
                apply(current)
                return
            }
            current = current.baseContext
        }
    }
}
