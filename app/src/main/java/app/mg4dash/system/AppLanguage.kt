package app.mg4dash.system

import app.mg4dash.ui.PopupLeds
import app.mg4dash.ui.GlobalCallBanner
import app.mg4dash.ui.VolumeBar
import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * MG4Dash's language: the car's, or one of the available languages, chosen in Settings › General ›
 * Language and formats. A chosen language no longer follows the car's.
 */
object AppLanguage {
    /** The languages MG4Dash is written in, with their own names. */
    val CODES = listOf("en", "fr", "de", "es", "it", "nl", "tr", "cs", "el", "pt")
    val NAMES = listOf("English", "Français", "Deutsch", "Español", "Italiano", "Nederlands", "Türkçe", "Čeština", "Ελληνικά", "Português (Portugal)")

    private fun localeFor(code: String): Locale = Locale.forLanguageTag(if (code == "pt") "pt-PT" else code)

    /** The language chosen ("" = the car's). */
    fun chosen(c: Context): String = try { Prefs(c).appLanguage.takeIf { it in CODES } ?: "" } catch (_: Throwable) { "" }

    /** The car's language (the system's). */
    fun car(): Locale = android.content.res.Resources.getSystem().configuration.locales[0]

    /** The language MG4Dash shows now: its own name. */
    fun shownName(c: Context): String {
        val code = chosen(c).ifEmpty { car().language }
        return NAMES.getOrNull(CODES.indexOf(code)) ?: car().getDisplayLanguage(car()).replaceFirstChar { it.uppercase() }
    }

    /**
     * [base] in the chosen language, and always at MG4Dash's own text size (#170: the car's font size setting made the
     * pages' and the cards' texts overlap; MG4Dash has its own sizes, and Grand affichage for bigger ones); [base]
     * itself when nothing differs. For attachBaseContext.
     */
    fun wrap(base: Context): Context {
        val code = chosen(base)
        val conf = Configuration(base.resources.configuration)
        val locale = code.takeIf(String::isNotEmpty)?.let(::localeFor)
        val language = locale != null && conf.locales[0] != locale &&
            (code == "pt" || conf.locales[0].language != code)
        val font = conf.fontScale != 1f
        if (!language && !font) return base
        if (language) conf.setLocale(locale)
        conf.fontScale = 1f
        return try { base.createConfigurationContext(conf) } catch (_: Throwable) { base }
    }

    /** The application's own resources (services, toasts, cards drawn with its context) in the chosen language. */
    @Suppress("DEPRECATION")
    fun applyToApp(app: Context) {
        apply(app)
        // The climate pop-up's window, made ahead, keeps its words: made again in the new language
        PopupLeds.themeChanged(); VolumeBar.themeChanged(); GlobalCallBanner.themeChanged()
    }

    private fun apply(app: Context) {
        try {
            val locale = chosen(app).ifEmpty { null }?.let(::localeFor) ?: car()
            Locale.setDefault(locale)
            val res = app.resources
            // MG4Dash's own text size, whatever the car's font size setting (#170)
            val conf = Configuration(res.configuration).apply { setLocale(locale); fontScale = 1f }
            res.updateConfiguration(conf, res.displayMetrics)
        } catch (_: Throwable) {}
    }
}
