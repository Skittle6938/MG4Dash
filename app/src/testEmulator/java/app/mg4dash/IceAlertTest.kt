package app.mg4dash

import android.text.Spanned
import android.text.style.ForegroundColorSpan
import app.mg4dash.climate.IceAlert
import app.mg4dash.system.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The ice warning (07/12, owner, version A): its thresholds, the gap that keeps it from flickering, the 3 minutes' blink. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class IceAlertTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @After fun back() { Prefs(ctx).valetMode = false; IceAlert.shown(ctx, 20f) }

    @Test fun onAtThreeOffAtFive() {
        assertTrue("3 °C", IceAlert.next(false, 3f))
        assertTrue("below zero", IceAlert.next(false, -8f))
        assertFalse("3.5 °C from off: stays off", IceAlert.next(false, 3.5f))
        assertTrue("4.9 °C from on: stays on", IceAlert.next(true, 4.9f))
        assertFalse("5 °C: off", IceAlert.next(true, 5f))
        assertFalse("no reading", IceAlert.next(true, null))
        assertFalse("the car's invalid value", IceAlert.next(true, -60f))
    }

    @Test fun noFlickerAroundThree() {
        // The sensor wavering between 2.9 and 4 °C: once on, it stays on until 5 °C
        var on = false
        val seen = listOf(4f, 2.9f, 3.4f, 4f, 3.1f, 4.4f, 5.2f, 4f).map { on = IceAlert.next(on, it); on }
        assertEquals(listOf(false, true, true, true, true, true, false, false), seen)
    }

    @Test fun blinksThreeMinutesThenStill() {
        assertTrue(IceAlert.blinking(0)); assertTrue(IceAlert.blinking(179_999))
        assertFalse("after 3 minutes", IceAlert.blinking(IceAlert.BLINK_MS))
        assertEquals("still, full opacity", 1f, IceAlert.alpha(IceAlert.BLINK_MS + 5_000), 0f)
        // A soft pulse, never fully gone
        val a = (0L until 1_600L step 50).map { IceAlert.alpha(it) }
        assertTrue(a.min() >= 0.29f && a.max() <= 1f && a.max() - a.min() > 0.5f)
    }

    @Test fun snowflakeOnlyTheNumberKeepsItsColour() {
        val t = IceAlert.decorate(ctx, "Extérieur 1°", "1°", 1f)
        assertTrue(t is Spanned)
        val s = t as Spanned
        assertEquals("a snowflake right after the number", "Extérieur 1° ", s.toString())
        // owner, 18:27 and 19:06: the number keeps its own colour, the snowflake takes the same one
        assertEquals(0, s.getSpans(0, s.length, ForegroundColorSpan::class.java).size)
        assertEquals(1, s.getSpans(0, s.length, android.text.style.ReplacementSpan::class.java).size)
        // Warm again: the text as it is
        assertEquals("Extérieur 6°", IceAlert.decorate(ctx, "Extérieur 6°", "6°", 6f).toString())
    }

    @Test fun nothingInMaintenance() {
        Prefs(ctx).valetMode = true
        assertEquals("Extérieur 1°", IceAlert.decorate(ctx, "Extérieur 1°", "1°", 1f).toString())
    }
}
