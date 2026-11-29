package com.javis.tokenmonitor.remote.ui

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi

/**
 * The in-app language choice, stored by the system's per-app language setting
 * (Android 13+). That also lists the app under Settings → System → Languages →
 * App languages and applies to the widgets, which run in this app's processes.
 * Older Android versions follow the system language only.
 */
enum class AppLanguage(val tag: String) {
    System(""),
    English("en"),
    SimplifiedChinese("zh-CN"),
    TraditionalChinese("zh-TW"),
    Japanese("ja");

    companion object {
        val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

        fun current(context: Context): AppLanguage {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return System
            val locales = manager(context)?.applicationLocales ?: return System
            if (locales.isEmpty) return System
            return fromTag(locales[0].toLanguageTag())
        }

        /** Returns false when nothing changed (already active, or unsupported). */
        fun apply(context: Context, choice: AppLanguage): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
            val manager = manager(context) ?: return false
            val active = manager.applicationLocales
            // "Follow system" compares the raw list, so an unknown override still gets cleared.
            if (choice == System && active.isEmpty) return false
            if (choice != System && !active.isEmpty && fromTag(active[0].toLanguageTag()) == choice) return false
            manager.applicationLocales =
                if (choice == System) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(choice.tag)
            return true
        }

        internal fun fromTag(tag: String): AppLanguage {
            val parts = tag.lowercase().split('-', '_')
            return when (parts.firstOrNull()) {
                "ja" -> Japanese
                "zh" -> if (parts.any { it == "hant" || it == "tw" || it == "hk" || it == "mo" }) TraditionalChinese else SimplifiedChinese
                "en" -> English
                else -> System
            }
        }

        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        private fun manager(context: Context): LocaleManager? =
            context.getSystemService(LocaleManager::class.java)
    }
}
