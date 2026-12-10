package com.openpin.ble

import android.content.Context

/**
 * Small app-wide preferences that are not provider secrets: language, theme,
 * the first-run flag and the analysis consent. Plain SharedPreferences is
 * enough here; nothing in this file is sensitive.
 */
class AppPrefs(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** BCP-47 language tag. English is the product default. */
    val language: String get() = normaliseLanguage(prefs.getString(KEY_LANGUAGE, "en"))

    fun setLanguage(tag: String) {
        prefs.edit().putString(KEY_LANGUAGE, normaliseLanguage(tag)).apply()
    }

    /** `system`, `light` or `dark`. */
    val theme: String
        get() = prefs.getString(KEY_THEME, "system")
            ?.takeIf { it in THEMES } ?: "system"

    fun setTheme(value: String) {
        if (value !in THEMES) return
        prefs.edit().putString(KEY_THEME, value).apply()
    }

    var welcomeSeen: Boolean
        get() = prefs.getBoolean(KEY_WELCOME_SEEN, false)
        set(value) = prefs.edit().putBoolean(KEY_WELCOME_SEEN, value).apply()

    /** True once the one-time "use my provider" question was shown. */
    var analysisConsentAsked: Boolean
        get() = prefs.getBoolean(KEY_CONSENT_ASKED, false)
        set(value) = prefs.edit().putBoolean(KEY_CONSENT_ASKED, value).apply()

    /**
     * True when the user agreed that recordings may be sent to their provider
     * for structured analysis. Auto-analysis also requires its own toggle.
     */
    var analysisConsent: Boolean
        get() = prefs.getBoolean(KEY_CONSENT, false)
        set(value) = prefs.edit().putBoolean(KEY_CONSENT, value).apply()

    fun setLanguageAndWelcomeSeen(tag: String) {
        prefs.edit()
            .putString(KEY_LANGUAGE, normaliseLanguage(tag))
            .putBoolean(KEY_WELCOME_SEEN, true)
            .apply()
    }

    private fun normaliseLanguage(raw: String?): String =
        if (raw?.startsWith("ru") == true) "ru" else "en"

    private companion object {
        const val PREFS = "openpin_app"
        const val KEY_LANGUAGE = "language"
        const val KEY_THEME = "theme"
        const val KEY_WELCOME_SEEN = "welcome_seen"
        const val KEY_CONSENT_ASKED = "analysis_consent_asked"
        const val KEY_CONSENT = "analysis_consent"
        val THEMES = setOf("system", "light", "dark")
    }
}
