package com.javis.tokenmonitor.remote.ui

import android.app.UiModeManager
import android.content.Context
import android.os.Build

/**
 * Light / dark choice, applied with the system's per-app night mode (Android 12+).
 * The system then reports the chosen mode as this app's configuration, so every
 * `isSystemInDarkTheme()` check, the status bar and the widgets follow it without
 * further wiring, and it persists across restarts. Older Android versions follow
 * the system only. The choice is mirrored in a small preference so the picker can
 * show it (UiModeManager has no getter for the per-app value).
 */
enum class AppTheme(val nightMode: Int) {
    System(UiModeManager.MODE_NIGHT_AUTO),
    Light(UiModeManager.MODE_NIGHT_NO),
    Dark(UiModeManager.MODE_NIGHT_YES);

    companion object {
        private const val PREFS = "display"
        private const val KEY = "theme"

        val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        fun current(context: Context): AppTheme {
            val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            return entries.firstOrNull { it.name == stored } ?: System
        }

        /** Returns false when the choice is already active, so nothing changes. */
        fun apply(context: Context, choice: AppTheme): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || current(context) == choice) return false
            val manager = context.getSystemService(UiModeManager::class.java) ?: return false
            manager.setApplicationNightMode(choice.nightMode)
            // Record the choice only once the system accepted it, so the two cannot disagree.
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, choice.name).apply()
            return true
        }
    }
}
