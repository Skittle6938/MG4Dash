package app.mg4dash

import app.mg4dash.ui.DriftGaugeMath
import app.mg4dash.ui.DriftGaugeMath.PowerScale
import app.mg4dash.ui.DriftGaugePhysics
import app.mg4dash.ui.DriftGaugeThemes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class DriftGaugeMathTest {

    @Test fun powerScaleCalibrationAndWidening() {
        val s51 = PowerScale.forModel(51, xpower = false)
        assertEquals(54f, s51.continuousKw, 0.01f)
        assertEquals(125f, s51.peakKw, 0.01f)
        assertEquals(140f, s51.maxDrawKw, 0.01f)

        val s64 = PowerScale.forModel(64, xpower = false)
        assertEquals(68f, s64.continuousKw, 0.01f)
        assertEquals(150f, s64.peakKw, 0.01f)
        assertEquals(170f, s64.maxDrawKw, 0.01f)

        val s77 = PowerScale.forModel(77, xpower = false)
        assertEquals(200f, s77.maxDrawKw, 0.01f)

        val xp = PowerScale.forModel(64, xpower = true)
        assertEquals(320f, xp.peakKw, 0.01f)
        assertEquals(350f, xp.maxDrawKw, 0.01f)

        val remembered = PowerScale.forModel(64, xpower = false, rememberedMaxKw = 250f)
        assertEquals(250f, remembered.maxDrawKw, 0.01f)

        // Auto-widen draw (+50 kW steps) and regen (+25 kW steps)
        val widenedDraw = s64.widenFor(182f)
        assertEquals(200f, widenedDraw.maxDrawKw, 0.01f)
        val widenedRegen = s64.widenFor(-62f)
        assertEquals(75f, widenedRegen.maxRegenKw, 0.01f)
    }

    @Test fun dampingAndTheHighestPower() {
        val p = DriftGaugePhysics()
        p.update(kw = 120f, consPer100 = 18f)
        assertEquals(120f, p.sessionPeakKw, 0.01f)
        repeat(40) { p.step(0.016f) }
        assertTrue("converges near 120 kW (got ${p.shownKw})", p.shownKw > 118f)

        p.update(kw = 10f, consPer100 = 14f)
        assertTrue(p.step(0.1f)); assertTrue("on its way", p.shownKw in 10.1f..119f)
        assertEquals("the highest of the drive stays", 120f, p.sessionPeakKw, 0.01f)
        p.resetSessionPeaks(); assertEquals(10f, p.sessionPeakKw, 0.01f)
        repeat(40) { p.step(0.05f) }
        assertFalse("nothing more to draw once there", p.step(0.05f)); assertEquals(10f, p.shownKw, 0f); assertEquals(14f, p.shownCons ?: 0f, 0f)

        // Charging or plugged in is not a power of the drive; what is no longer known goes away
        p.update(kw = -50f, consPer100 = null, plugged = true, charging = true); assertEquals(50f, p.targetKw, 0f); assertEquals(10f, p.sessionPeakKw, 0.01f); assertEquals(null, p.shownCons)
    }

    /** The previews' drive goes through everything a gauge can show, without a jump, and starts again where it ended. */
    @Test fun theMadeUpDrive() {
        val kws = (0L..14_000L step 100L).map(DriftGaugeMath::demoKw); val scale = PowerScale.forModel(64, xpower = false)
        val red = scale.peakKw * DriftGaugeThemes.RED
        for (zone in listOf(-50f..-30f, 5f..scale.continuousKw, scale.continuousKw..red, red..scale.maxDrawKw)) assertTrue("$zone", kws.any { it in zone })
        for ((a, b) in kws.zipWithNext()) assertTrue("$a to $b", kotlin.math.abs(a - b) < 15f)
        assertEquals(DriftGaugeMath.demoKw(0L), DriftGaugeMath.demoKw(14_000L), 0.01f)
        assertEquals(DriftGaugeMath.demoKw(3_210L), DriftGaugeMath.demoKw(3_210L + 14_000L * 5), 0.01f)
    }

    @Test fun formatting() {
        assertEquals("125", DriftGaugeMath.formatPower(125.4f, Locale.US))
        assertEquals("12.4", DriftGaugeMath.formatPower(12.4f, Locale.US))
        assertEquals("—", DriftGaugeMath.formatConsNumber(-4f, miles = true, Locale.US))
        assertEquals("−4.0", DriftGaugeMath.formatConsNumber(-4f, miles = false, Locale.US))
    }
}
