package app.mg4dash

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.ui.CarKeyboard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class CarKeyboardTest {
    private val typed = StringBuilder()
    private var clears = 0
    private var dones = 0
    private lateinit var keyboard: CarKeyboard

    @Before fun setUp() { keyboard = make() }

    private fun make(numeric: Boolean = false, language: String = "fr", latin: Boolean = false) = CarKeyboard(
        RuntimeEnvironment.getApplication(), language, numeric, startOnLatin = latin,
        onText = { typed.append(it) },
        onBackspace = { typed.setLength(maxOf(typed.length - 1, 0)) },
        onClear = { clears++ },
        onDone = { dones++ },
    )

    private fun keys(v: View = keyboard): List<TextView> = when (v) {
        is TextView -> listOf(v)
        is ViewGroup -> (0 until v.childCount).flatMap { keys(v.getChildAt(it)) }
        else -> emptyList()
    }
    private fun key(label: String) = keys().first { it.text.toString() == label }

    @Test fun layoutsFollowTheLanguage() {
        assertTrue(CarKeyboard.lettersFor("fr")[0].startsWith("azerty"))
        assertTrue(CarKeyboard.lettersFor("de")[0].startsWith("qwertz"))
        assertTrue(CarKeyboard.lettersFor("en")[0].startsWith("qwerty"))
        assertTrue(CarKeyboard.lettersFor("tr")[0].startsWith("qwerty"))
        // Czech (#121): QWERTZ, and its letters under a long press
        assertTrue(CarKeyboard.lettersFor("cs")[0].startsWith("qwertz"))
        for ((c, cz) in listOf('c' to 'č', 'e' to 'ě', 'r' to 'ř', 's' to 'š', 'z' to 'ž', 'u' to 'ů', 'y' to 'ý', 'd' to 'ď', 't' to 'ť', 'n' to 'ň'))
            assertTrue("$c → $cz", cz in CarKeyboard.accents(c))
    }

    @Test fun lettersAreLowerCaseAndShiftAppliesOnce() {
        key("a").performClick()
        key("⇧").performClick()
        assertEquals("A", keys()[0].text.toString())
        key("B").performClick()
        assertEquals("a", keys()[0].text.toString())
        key("c").performClick()
        assertEquals("aBc", typed.toString())
    }

    @Test fun longPressedShiftStaysOn() {
        key("⇧").performLongClick()
        key("A").performClick()
        key("B").performClick()
        assertEquals("A", keys()[0].text.toString())
        key("⇪").performClick()
        key("c").performClick()
        assertEquals("ABc", typed.toString())
    }

    @Test fun longPressOffersAccentsThenComesBack() {
        key("e").performLongClick()
        key("é").performClick()
        assertEquals("é", typed.toString())
        assertEquals("a", keys()[0].text.toString())
    }

    @Test fun accentRowCanBeClosedWithoutTyping() {
        key("e").performLongClick()
        key("✕").performClick()
        assertEquals("", typed.toString())
        assertEquals("a", keys()[0].text.toString())
    }

    @Test fun symbolsLayerAndBack() {
        key("123").performClick()
        key("7").performClick()
        key("@").performClick()
        key("ABC").performClick()
        key("a").performClick()
        assertEquals("7@a", typed.toString())
    }

    @Test fun spaceAndDone() {
        keys().first { it.text.isEmpty() }.performClick()
        key("OK").performClick()
        assertEquals(" ", typed.toString())
        assertEquals(1, dones)
    }

    @Test fun numericFieldsOnlyOfferNumbers() {
        keyboard = make(numeric = true)
        assertEquals(setOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", ".", "OK"), keys().map { it.text.toString() }.toSet())
    }

    // ---- Greek (#237) ----
    private fun greek(latin: Boolean = false) { keyboard = make(language = "el", latin = latin) }
    private fun press(vararg labels: String) = labels.forEach { key(it).performClick() }
    private fun labels() = keys().map { it.text.toString() }

    @Test fun greekRowsHaveEveryLetterOnce() {
        val rows = CarKeyboard.lettersFor("el")
        assertEquals("αβγδεζηθικλμνξοπρςστυφχψω".toList(), rows.joinToString("").filter { it.isLetter() }.toList().sorted())
        assertEquals(listOf(10, 10, 7), rows.map { it.length })
        greek(); press("⇧"); assertEquals(2, labels().count { it == "Σ" })
    }

    @Test fun tonosGoesOnTheNextVowelOnly() {
        greek(); press("΄", "ά", "α"); assertEquals("άα", typed.toString()); typed.clear()
        press("⇧", "΄", "Ό", "ο"); assertEquals("Όο", typed.toString()); typed.clear()
        press("΄", "⇧", "Ώ", "ω"); assertEquals("Ώω", typed.toString()); typed.clear()
        press("΄", "τ", "α"); assertEquals("τα", typed.toString()); typed.clear()
        press("΄", "΄", "α"); assertEquals("α", typed.toString()); typed.clear()
        press("΄", ",", "ε"); assertEquals(",ε", typed.toString()); typed.clear()
        press("΄"); for (v in "άέήίόύώ") assertTrue("$v shown", v.toString() in labels())
        keys().first { it.text.isEmpty() }.performClick(); press("η"); assertEquals(" η", typed.toString())
    }

    @Test fun greekLongPresses() {
        greek(); key("ι").performLongClick(); assertEquals(listOf("ί", "ϊ", "ΐ"), labels().take(3)); press("ΐ")
        key("υ").performLongClick(); assertEquals(listOf("ύ", "ϋ", "ΰ"), labels().take(3)); press("ϋ")
        key("α").performLongClick(); press("ά"); assertEquals("ΐϋά", typed.toString()); typed.clear()
        press("⇧"); key("Ι").performLongClick(); assertEquals(listOf("Ί", "Ϊ", "✕"), labels().take(3)); press("Ϊ"); assertEquals("Ϊ", typed.toString())
    }

    @Test fun greekAndLatinSwitch() {
        greek(); press("⇧", "΄", "ABC", "q"); assertEquals("q", typed.toString())
        key("e").performLongClick(); press("é", "123", "ABC", "a", "ΑΒΓ", "α", "123")
        assertTrue("back to the Greek letters", "ΑΒΓ" in labels()); press("ΑΒΓ", "β"); assertEquals("qéaαβ", typed.toString())
    }

    @Test fun otherLanguagesHaveNoSwitch() {
        for (l in app.mg4dash.system.AppLanguage.CODES - "el") { keyboard = make(language = l)
            assertTrue(l, "ΑΒΓ" !in labels() && "ABC" !in labels() && "΄" !in labels()) }
    }

    @Test fun addressesAndPasswordsStartInLatin() {
        val ctx = RuntimeEnvironment.getApplication()
        org.robolectric.RuntimeEnvironment.setQualifiers("el")
        fun first(type: Int): String { keyboard = CarKeyboard.forField(android.widget.EditText(ctx).apply { inputType = type }) {}; return labels()[0] }
        val text = android.text.InputType.TYPE_CLASS_TEXT
        assertEquals(";", first(text)); assertEquals(";", first(text or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        for (v in listOf(android.text.InputType.TYPE_TEXT_VARIATION_URI, android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD, android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
            assertEquals("q", first(text or v))
        greek(latin = true); assertEquals("q", labels()[0])
    }

    @Test fun searchIgnoresAccentsAndTheFinalSigma() {
        val k = { s: String -> app.mg4dash.system.SearchText.key(s) }
        assertEquals(k("Γιώργος"), k("γιωργοσ")); assertEquals(k("Γιώργος"), k("ΓΙΩΡΓΟΣ")); assertEquals("elodie", k("Élodie"))
    }
}
