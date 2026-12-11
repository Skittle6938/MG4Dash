package app.mg4dash

import android.provider.Settings
import app.mg4dash.system.FmCountry
import app.mg4dash.system.FmCountry.Step
import app.mg4dash.system.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The FM reception country written for Radio Dash's logos (#210). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FmCountryTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private fun key() = Settings.Global.getString(ctx.contentResolver, FmCountry.KEY)
    private val writes = mutableListOf<String?>()

    @Before fun setUp() {
        Prefs(ctx).raw.edit().clear().commit()
        Settings.Global.putString(ctx.contentResolver, FmCountry.KEY, null)
        FmCountry.radioInstalled = { true }
    }
    @After fun tearDown() { FmCountry.radioInstalled = { app.mg4dash.system.RadioDashUpdater.installed(it) } }

    /** An answer, and the key's value written by it (null: nothing written). */
    private fun answer(code: String?, lat: Double = 48.7, lon: Double = 2.0): String? {
        val before = key()
        FmCountry.answer(ctx, lat, lon, code)
        return key().takeIf { it != before }
    }

    @Test fun firstValueAtOnceThenTwoAnswersInARow() {
        assertEquals("FR", answer("fr"))
        assertNull("same value: nothing written again", answer("FR"))
        assertNull("one answer is not enough", answer("ch"))
        assertEquals("CH", answer("CH"))
    }

    @Test fun noFlappingAtABorder() {
        answer("FR")
        repeat(4) { assertNull(answer("BE")); assertNull(answer("FR")) }
        assertEquals("FR", key())
    }

    @Test fun unknownCountryKeepsTheValue() {
        answer("FR")
        assertNull(answer(null)); assertNull(answer("")); assertNull(answer("EUR"))
        assertEquals("FR", key())
    }

    @Test fun manualFirst() {
        answer("FR")
        FmCountry.setManual(ctx, "it")
        assertEquals("IT", key())
        assertNull("answers no longer move it", answer("FR")); assertNull(answer("FR"))
        assertEquals("IT", key())
        // Back to automatic: the value stays until the next answer, which then counts at once (the last found was France)
        FmCountry.setManual(ctx, "")
        assertEquals("IT", key())
        assertEquals("FR", answer("FR"))
    }

    @Test fun nothingInMaintenanceWithoutAPositionOrWithoutRadioDash() {
        Prefs(ctx).valetMode = true
        assertNull(answer("FR"))
        Prefs(ctx).valetMode = false
        assertNull("no position", answer("FR", 0.0, 0.0))
        assertNull(answer("FR", 120.0, 2.0))
        FmCountry.radioInstalled = { false }
        assertNull(answer("FR"))
        assertNull(key())
    }

    @Test fun ownRequestOnlyWhenEmptyOrFarAway() {
        assertTrue("no value yet", FmCountry.needsLookup(true, false, 48.7, 2.0, 48.7, 2.0))
        assertFalse("chosen by hand", FmCountry.needsLookup(true, true, null, null, 48.7, 2.0))
        assertFalse("no position", FmCountry.needsLookup(true, false, null, null, 0.0, 0.0))
        assertFalse("30 km away", FmCountry.needsLookup(false, false, 48.7, 2.0, 48.97, 2.0))
        assertTrue("60 km away", FmCountry.needsLookup(false, false, 48.7, 2.0, 49.24, 2.0))
    }

    @Test fun pureSteps() {
        assertEquals(Step("DE", null), FmCountry.step(null, null, "de", null))
        assertEquals(Step(null, "AT"), FmCountry.step("DE", null, "AT", null))
        assertEquals(Step(null, null), FmCountry.step("DE", "AT", "DE", null))
        assertEquals(Step("ES", null), FmCountry.step("FR", "BE", "FR", "ES"))
    }

    @Test fun everyCountryOffered() {
        val all = FmCountry.countries()
        assertTrue(all.size > 200)
        assertTrue(all.any { it.first == "FR" } && all.any { it.first == "TR" } && all.any { it.first == "AU" })
    }
}
