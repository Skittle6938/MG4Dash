package app.mg4dash.system

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * MG4Dash's language (29/11, owner): the car's, or one of the eight it is written in, chosen in Settings › General ›
 * Language and formats. A chosen language no longer follows the car's.
 */
object AppLanguage {
    /** The languages MG4Dash is written in, with their own names. */
    val CODES = listOf("en", "fr", "de", "es", "it", "nl", "tr", "cs")
    val NAMES = listOf("English", "Français", "Deutsch", "Español", "Italiano", "Nederlands", "Türkçe", "Čeština")

    /** The language chosen ("" = the car's). */
    fun chosen(c: Context): String = try { Prefs(c).appLanguage.takeIf { it in CODES } ?: "" } catch (_: Throwable) { "" }

    /** The car's language (the system's). */
    fun car(): Locale = android.content.res.Resources.getSystem().configuration.locales[0]

    /** The language MG4Dash shows now: its own name. */
    fun shownName(c: Context): String {
        val code = chosen(c).ifEmpty { car().language }
        return NAMES.getOrNull(CODES.indexOf(code)) ?: car().getDisplayLanguage(car()).replaceFirstChar { it.uppercase() }
    }

    /** [base] in the chosen language; [base] itself when MG4Dash follows the car. For attachBaseContext. */
    fun wrap(base: Context): Context {
        val code = chosen(base).ifEmpty { return base }
        val conf = Configuration(base.resources.configuration)
        if (conf.locales[0].language == code) return base
        conf.setLocale(Locale(code))
        return try { base.createConfigurationContext(conf) } catch (_: Throwable) { base }
    }

    /** The application's own resources (services, toasts, cards drawn with its context) in the chosen language. */
    @Suppress("DEPRECATION")
    fun applyToApp(app: Context) {
        try {
            val locale = chosen(app).ifEmpty { null }?.let { Locale(it) } ?: car()
            Locale.setDefault(locale)
            val res = app.resources
            val conf = Configuration(res.configuration).apply { setLocale(locale) }
            res.updateConfiguration(conf, res.displayMetrics)
        } catch (_: Throwable) {}
    }
}
