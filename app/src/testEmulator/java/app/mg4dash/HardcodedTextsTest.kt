package app.mg4dash

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Words the driver sees must come from the translated strings: no "AUTO", "A/C", hours or minutes written next to a
 * number, or French words left in the code's string literals. Log lines and comments are skipped.
 */
class HardcodedTextsTest {

    private val rules = listOf(
        "AUTO" to Regex("""(?<![A-Z_ ])AUTO\b|^AUTO"""),
        "A/C" to Regex("""A/C"""),
        "h/min unit" to Regex("""(?:\d|\}|\${'$'}[a-zA-Z_]\w*\b|%d|%\d\${'$'}d)\s?(?:h|min)\b"""),
        "French word" to Regex("""[éèêàùçôîâÉÈ]"""),
    )

    /** Wanted on purpose: file and a piece of the line. */
    private val allowed = listOf(
        "ui/CarKeyboard.kt" to "->",                         // the keyboard's accented letters
        "system/AppLanguage.kt" to "val NAMES",               // language names in their own language
        "system/Updater.kt" to "LANG_NAMES",
        "pages/PhoneActivity.kt" to "Entry(",                 // demo call log for screenshots
        "weather/WeatherRepo.kt" to "Hour(\"",                // demo forecast for screenshots
        "HomeEnergyPowerCard.kt" to "measureText(",         // widest text, only measured
        "settings/SettingsAppearanceHelpers.kt" to "\"12 h\" else \"24 h\"", // clock format, the same in every language
        "system/ProfileAtReady.kt" to "val why",              // log reasons
        "system/SaicLog.kt" to "\"every 30 min\"",
        "system/WifiFirst.kt" to "evaluate(\"every",
        "ui/Soft.kt" to "val KEPT",                           // words recognised to keep their capitals, never shown
        "ui/Soft.kt" to "val GERMAN",
        "ui/Soft.kt" to "w == \"AUTO\"",
        "radio/RadioLogoHelper.kt" to " to \"",               // French station names casing map
        "radio/RadioLogoHelper.kt" to "AEIOUY",                // vowel check for French station names
        "radio/RadioSettingsDialog.kt" to "",                  // temporary until translated in i18n
        "radio/RadioPage.kt" to "",                            // temporary until translated in i18n
    )

    private val literal = Regex(""""(?:[^"\\]|\\.)*"""")

    @Test
    fun noHardcodedDriverTexts() {
        val root = File("src/main/java/app/mg4dash")
        val found = mutableListOf<String>()
        root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.forEach { f ->
            val rel = f.relativeTo(root).invariantSeparatorsPath
            var inBlock = false
            f.readLines().forEachIndexed { i, line ->
                val s = line.trim()
                if (inBlock) { if ("*/" in s) inBlock = false; return@forEachIndexed }
                if (s.startsWith("/*")) { if ("*/" !in s) inBlock = true; return@forEachIndexed }
                if (s.startsWith("*") || s.startsWith("//")) return@forEachIndexed
                if (Regex("""\bLog\.[a-z]+\(""").containsMatchIn(line)) return@forEachIndexed
                if (allowed.any { (file, piece) -> rel == file && piece in line }) return@forEachIndexed
                val code = withoutComment(line)
                literal.findAll(code).forEach { m ->
                    val text = m.value.substring(1, m.value.length - 1)
                    rules.firstOrNull { it.second.containsMatchIn(text) }?.let { found += "$rel:${i + 1} ${it.first}: ${m.value}" }
                }
            }
        }
        assertEquals("Hard-coded texts (use R.string):\n" + found.joinToString("\n"), emptyList<String>(), found)
    }

    /** The line up to a // that is not inside a string literal. */
    private fun withoutComment(line: String): String {
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (quoted && c == '\\') { i += 2; continue }
            if (c == '"') quoted = !quoted
            if (!quoted && line.startsWith("//", i)) return line.substring(0, i)
            i++
        }
        return line
    }
}
