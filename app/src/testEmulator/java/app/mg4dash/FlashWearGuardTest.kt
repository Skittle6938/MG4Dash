package app.mg4dash

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import app.mg4dash.cards.CardPrefs
import app.mg4dash.system.Prefs
import app.mg4dash.ui.HomeSlots
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Verifies that repeated identical writes skip SharedPreferences.edit() entirely (eMMC wear). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FlashWearGuardTest {
    private class CountingPrefs(private val base: SharedPreferences) : SharedPreferences by base {
        var edits = 0
        override fun edit(): SharedPreferences.Editor {
            edits++
            return base.edit()
        }
    }

    private fun wrap(base: Context, prefs: CountingPrefs): Context = object : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    @Test fun prefsSkipsUnchangedWrites() {
        val base = RuntimeEnvironment.getApplication()
        val raw = base.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE)
        raw.edit().clear().commit()
        val spy = CountingPrefs(raw)
        val prefs = Prefs(wrap(base, spy))
        prefs.verticalDock = true
        assertEquals(1, spy.edits)
        prefs.verticalDock = true
        prefs.verticalDock = true
        assertEquals("unchanged boolean must not call edit()", 1, spy.edits)
        prefs.verticalDock = false
        assertEquals(2, spy.edits)
    }

    @Test fun cardPrefsSkipsUnchangedWrites() {
        val base = RuntimeEnvironment.getApplication()
        val raw = base.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE)
        raw.edit().clear().commit()
        val spy = CountingPrefs(raw)
        val card = CardPrefs(wrap(base, spy), HomeSlots.Card.CAR)
        card.setBool("b", true)
        card.setInt("i", 7)
        card.setString("s", "abc")
        assertEquals(3, spy.edits)
        card.setBool("b", true)
        card.setInt("i", 7)
        card.setString("s", "abc")
        assertEquals("unchanged CardPrefs values must not call edit()", 3, spy.edits)
        card.setInt("i", 8)
        assertEquals(4, spy.edits)
    }
}
