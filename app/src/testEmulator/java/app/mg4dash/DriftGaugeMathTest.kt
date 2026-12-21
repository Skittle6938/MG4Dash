package app.mg4dash

import app.mg4dash.ui.DriftGaugeMath
import app.mg4dash.ui.DriftGaugeMath.GaugeConsSource
import app.mg4dash.ui.DriftGaugeMath.GaugeStyle
import app.mg4dash.ui.DriftGaugeMath.PowerScale
import app.mg4dash.ui.DriftGaugeMath.PowerUnit
import app.mg4dash.ui.DriftGaugeMath.PowerZone
import app.mg4dash.ui.DriftGaugeMath.VoltageRange
import app.mg4dash.ui.DriftGaugeMath.VoltageZone
import app.mg4dash.ui.DriftGaugePhysics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test fun powerZonesAndSignedFraction() {
        val s = PowerScale.forModel(64, xpower = false)
        assertEquals(PowerZone.REGEN, s.zoneFor(-15f))
        assertEquals(PowerZone.IDLE, s.zoneFor(0.2f))
        assertEquals(PowerZone.CRUISE, s.zoneFor(30f))
        assertEquals(PowerZone.BOOST, s.zoneFor(90f))
        assertEquals(PowerZone.REDLINE, s.zoneFor(125f))

        assertEquals(-1f, s.signedFraction(-60f), 0.001f)
        assertEquals(-0.5f, s.signedFraction(-25f), 0.001f)
        assertEquals(0f, s.signedFraction(0f), 0.001f)
        assertEquals(0.5f, s.signedFraction(85f), 0.001f)
        assertEquals(1f, s.signedFraction(250f), 0.001f)
    }

    @Test fun voltageRangeChemistryAndSag() {
        val lfp51 = VoltageRange.forModel(51)
        assertEquals(300f, lfp51.minV, 0.01f)
        assertEquals(380f, lfp51.maxV, 0.01f)

        val nmc64 = VoltageRange.forModel(64)
        assertEquals(310f, nmc64.minV, 0.01f)
        assertEquals(450f, nmc64.maxV, 0.01f)

        val nmc77 = VoltageRange.forModel(77)
        assertEquals(330f, nmc77.minV, 0.01f)
        assertEquals(470f, nmc77.maxV, 0.01f)

        // Widening in 10 V steps
        assertEquals(300f, nmc64.widenFor(304f).minV, 0.01f)
        assertEquals(460f, nmc64.widenFor(453f).maxV, 0.01f)

        assertEquals(VoltageZone.LOW_WARN, nmc64.zoneFor(340f, sagVolts = 5f))
        assertEquals(VoltageZone.SAG, nmc64.zoneFor(375f, sagVolts = 20f))
        assertEquals(VoltageZone.HIGH, nmc64.zoneFor(440f, sagVolts = 0f))
        assertEquals(VoltageZone.NOMINAL, nmc64.zoneFor(395f, sagVolts = 4f))
    }

    @Test fun dampingPeakHoldDecayAndSessionReset() {
        val p = DriftGaugePhysics()
        p.update(kw = 120f, volts = 400f, amps = 5f, consPer100 = 18f, nowMs = 1_000L)
        assertEquals(120f, p.holdPeakKw, 0.01f)
        assertEquals(120f, p.sessionPeakKw, 0.01f)
        assertEquals(400f, p.restRefVolts ?: 0f, 0.01f)

        // Step toward target
        var moving = true
        repeat(40) { moving = p.step(nowMs = 1_000L + it * 16L, dtSec = 0.016f) }
        assertTrue("converges near 120 kW (got ${p.shownKw})", p.shownKw > 118f)

        // Drop throttle and apply voltage sag under prior pull
        p.update(kw = 10f, volts = 378f, amps = 300f, consPer100 = 14f, nowMs = 3_000L)
        assertEquals(22f, p.sagVolts, 0.1f)
        assertEquals(378f, p.sessionMinVolts ?: 0f, 0.01f)
        // Peak still holding within 6s window
        p.step(nowMs = 3_500L, dtSec = 0.1f)
        assertEquals(120f, p.holdPeakKw, 0.01f)
        assertNotNull(p.nextHoldWakeMs(3_500L))

        // After 6s hold expires, peak decays smoothly at 14 kW/s (dt clamped at 0.1 s per frame)
        repeat(5) { p.step(nowMs = 8_000L, dtSec = 0.1f) }
        assertEquals(113f, p.holdPeakKw, 0.1f)

        // Reset session peaks clears peak-hold & resets minV to current voltage
        p.resetSessionPeaks()
        assertEquals(0f, p.holdPeakKw, 0.01f)
        assertEquals(10f, p.sessionPeakKw, 0.01f)
        assertEquals(378f, p.sessionMinVolts ?: 0f, 0.01f)
        // Settle the damped needle, voltage, and consumption completely, then verify idle returns false
        repeat(40) { p.step(nowMs = 12_000L + it * 16L, dtSec = 0.05f) }
        assertFalse(p.step(nowMs = 14_000L, dtSec = 0.05f))
    }

    @Test fun openingSweepAndShiftLights() {
        val p = DriftGaugePhysics()
        assertNull(p.sweepFraction(1_000L))
        p.startSweep(1_000L)
        assertEquals(0f, p.sweepFraction(1_000L) ?: -1f, 0.01f)
        assertEquals(1f, p.sweepFraction(1_000L + DriftGaugeMath.SWEEP_MS / 2) ?: -1f, 0.01f)
        assertNull(p.sweepFraction(1_000L + DriftGaugeMath.SWEEP_MS + 10))

        // Shift lights across 65%..96% of 150 kW peak
        assertEquals(0, DriftGaugeMath.shiftLightCount(80f, 150f, 5))
        assertTrue(DriftGaugeMath.shiftLightCount(100f, 150f, 5) >= 1)
        assertEquals(5, DriftGaugeMath.shiftLightCount(148f, 150f, 5))
        assertFalse(DriftGaugeMath.isRedlineFlash(130f, 150f))
        assertTrue(DriftGaugeMath.isRedlineFlash(145f, 150f))
    }

    @Test fun enumsAndFormatting() {
        assertEquals(GaugeStyle.LED_TACH, GaugeStyle.next(GaugeStyle.DEFI_DIAL))
        assertEquals(GaugeStyle.DEFI_DIAL, GaugeStyle.next(GaugeStyle.EV_ARC))
        assertEquals(GaugeConsSource.TRIP, GaugeConsSource.next(GaugeConsSource.INSTANT))
        assertEquals(GaugeConsSource.INSTANT, GaugeConsSource.next(GaugeConsSource.CHARGE))

        assertEquals(170, DriftGaugeMath.hp(125f))
        assertEquals("125", DriftGaugeMath.formatPower(125.4f, PowerUnit.KW, Locale.US))
        assertEquals("170", DriftGaugeMath.formatPower(125f, PowerUnit.HP, Locale.US))
        assertEquals("12.4", DriftGaugeMath.formatPower(12.4f, PowerUnit.BOTH, Locale.US))
        assertEquals("352.4", DriftGaugeMath.formatVolts(352.4f, 1, Locale.US))
        assertEquals("−117 A", DriftGaugeMath.formatAmps(-117.2f, Locale.US))
        assertEquals("—", DriftGaugeMath.formatConsNumber(-4f, miles = true, Locale.US))
        assertEquals("−4.0", DriftGaugeMath.formatConsNumber(-4f, miles = false, Locale.US))
    }
}
