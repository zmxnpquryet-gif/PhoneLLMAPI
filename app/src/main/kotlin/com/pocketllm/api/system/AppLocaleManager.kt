package com.pocketllm.api.system

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Represents one selectable in-app language option.
 *
 * @property tag BCP-47 language tag (empty string `""` means follow system default).
 * @property nativeLabel label displayed in its own script so users can always recognize it.
 */
data class AppLanguageOption(
    val tag: String,
    val nativeLabel: String,
)

/**
 * Manages per-app language selection across Android 8 (API 26) through Android 16+ (API 36+).
 *
 * - On Android 13+ (API 33+), delegates to the platform [LocaleManager] so the choice is also
 *   reflected in Android System Settings → Apps → PocketLLMAPI → Language.
 * - On Android 8–12 (API 26–32), persists the BCP-47 tag in SharedPreferences and wraps
 *   [Activity], [android.app.Service], and [android.app.Application] contexts with
 *   [Context.createConfigurationContext].
 */
object AppLocaleManager {

    private const val PREFS_NAME = "pocketllm_settings"
    private const val KEY_APP_LANGUAGE = "app_language_tag"

    /** Supported languages in display order (empty tag = follow system locale). */
    val supportedLanguages: List<AppLanguageOption> = listOf(
        AppLanguageOption(tag = "", nativeLabel = ""), // resolved via R.string.lang_system
        AppLanguageOption(tag = "en", nativeLabel = "English"),
        AppLanguageOption(tag = "ko", nativeLabel = "한국어"),
        AppLanguageOption(tag = "ja", nativeLabel = "日本語"),
        AppLanguageOption(tag = "zh-CN", nativeLabel = "简体中文"),
        AppLanguageOption(tag = "zh-TW", nativeLabel = "繁體中文"),
        AppLanguageOption(tag = "es", nativeLabel = "Español"),
    )

    /** Reads the currently selected language tag (`""` = follow system default). */
    fun getSavedLanguageTag(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val platformLocales = runCatching {
                context.getSystemService(LocaleManager::class.java)?.applicationLocales
            }.getOrNull()
            if (platformLocales != null) {
                if (platformLocales.isEmpty) return ""
                val matched = normalizeTag(platformLocales[0]?.toLanguageTag().orEmpty())
                return matched
            }
        }
        val stored = runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_APP_LANGUAGE, "")
                .orEmpty()
        }.getOrDefault("")
        return normalizeTag(stored)
    }

    /**
     * Persists [languageTag] (`""` for system default) and applies it immediately.
     * On API 33+, the platform recreates activities automatically when locales change;
     * on API 26–32, the hosting [Activity] is recreated explicitly.
     */
    fun applyLanguage(context: Context, languageTag: String) {
        val normalized = normalizeTag(languageTag)
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_APP_LANGUAGE, normalized)
                .apply()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localeList = if (normalized.isEmpty()) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(normalized)
            }
            runCatching {
                context.getSystemService(LocaleManager::class.java)?.applicationLocales = localeList
            }
        } else {
            val locale = if (normalized.isEmpty()) {
                Locale.getDefault()
            } else {
                Locale.forLanguageTag(normalized)
            }
            Locale.setDefault(locale)
            context.findHostingActivity()?.recreate()
        }
    }

    /**
     * Wraps [base] inside `attachBaseContext` so Activities and Services inherit the persisted
     * language on API 26–32 (on API 33+, Android applies [LocaleManager] automatically).
     */
    fun wrapContext(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return base
        }
        val tag = runCatching {
            base.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_APP_LANGUAGE, "")
                .orEmpty()
        }.getOrDefault("")
        val normalized = normalizeTag(tag)
        if (normalized.isEmpty()) return base
        return createLocalizedContext(base, normalized)
    }

    /**
     * Returns a [Context] whose resources resolve in the currently active app language.
     * Useful in [android.app.Application]-scoped ViewModels, Services, and system monitors.
     */
    fun localizedContext(context: Context): Context {
        val tag = getSavedLanguageTag(context)
        if (tag.isEmpty()) return context
        return createLocalizedContext(context, tag)
    }

    private fun createLocalizedContext(base: Context, tag: String): Context {
        val locale = Locale.forLanguageTag(tag)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }

    private fun normalizeTag(raw: String): String {
        val cleaned = raw.trim().replace('_', '-')
        if (cleaned.isEmpty()) return ""
        val lower = cleaned.lowercase(Locale.ROOT)
        return when {
            lower.startsWith("zh-tw") || lower.startsWith("zh-hant") || lower.startsWith("zh-hk") -> "zh-TW"
            lower.startsWith("zh") -> "zh-CN"
            lower.startsWith("ko") -> "ko"
            lower.startsWith("ja") -> "ja"
            lower.startsWith("es") -> "es"
            lower.startsWith("en") -> "en"
            else -> ""
        }
    }

    private tailrec fun Context.findHostingActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findHostingActivity()
        else -> null
    }
}
