package app.mg4dash

import android.graphics.Paint
import app.mg4dash.car.VehicleState
import app.mg4dash.ui.PopupLeds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The calibrated set point drawn over the climate popup's (04/12): the same number as MG4Dash's, where SystemUI's is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PopupTempTest {
    @Test fun sameNumberAsMg4Dash() {
        assertEquals("21", PopupLeds.calibrated(22f, -1, 17.5f, 32.5f))
        assertEquals("24", PopupLeds.calibrated(22f, 2, 17.5f, 32.5f))
        val old = VehicleState.tempOffset
        try {
            VehicleState.tempOffset = -1
            assertEquals(VehicleState.tempLabel(22f).removeSuffix("°"), PopupLeds.calibrated(22f, -1, 17.5f, 32.5f))
        } finally { VehicleState.tempOffset = old }
        assertEquals("SystemUI's number cuts", "22", PopupLeds.systemUiNumber(22.5f))
    }

    @Test fun nothingWithoutCalibrationNorOnLoHi() {
        assertNull("calibration 0", PopupLeds.calibrated(22f, 0, 17.5f, 32.5f))
        assertNull("LO", PopupLeds.calibrated(17.5f, -1, 17.5f, 32.5f))
        assertNull("HI", PopupLeds.calibrated(32.5f, -1, 17.5f, 32.5f))
        assertNull("LO, 16-30 cars", PopupLeds.calibrated(15.5f, 1, 15.5f, 30.5f))
        assertEquals("16, 16-30 cars", "17", PopupLeds.calibrated(16f, 1, 15.5f, 30.5f))
        assertNull("unknown (- -)", PopupLeds.calibrated(0f, 1, 17.5f, 32.5f))
        assertNull(PopupLeds.calibrated(null, 1, 17.5f, 32.5f))
    }

    /**
     * 10/12 : at the first opening after a start the car's own number stayed until the set point changed. The
     * set point range is learned after the drawing was made, outside the car's state: the same state read again then
     * draws the calibrated number, and the shown pop-up reads it again at each refresh.
     */
    @Test fun rangeLearnedAfterTheFirstDrawing() {
        val lo = VehicleState.tempLo; val hi = VehicleState.tempHi; val off = VehicleState.tempOffset
        // The number alone: MG4Dash's joystick actions off
        val prefs = app.mg4dash.system.Prefs(org.robolectric.RuntimeEnvironment.getApplication()); prefs.wheelClimateLong = false
        try {
            VehicleState.tempLo = 17.5f; VehicleState.tempHi = 32.5f; VehicleState.tempOffset = 1
            val s = VehicleState(hvacOn = true, driverTemp = 17f)
            val v = PopupLeds.LampsView(org.robolectric.RuntimeEnvironment.getApplication(), 0f, 0f)
            v.update(s)
            assertNull("before the range: 17 taken for LO", v.temp)
            VehicleState.tempLo = 15.5f; VehicleState.tempHi = 30.5f   // the car's range read
            v.update(s)
            assertEquals("17" to "18", v.temp)
        } finally { VehicleState.tempLo = lo; VehicleState.tempHi = hi; VehicleState.tempOffset = off; prefs.wheelClimateLong = true }
        val src = java.io.File("src/main/java/app/mg4dash/ui/PopupLeds.kt").readText()
        assertTrue("the shown pop-up's refresh draws again", Regex("refreshHvacNow\\(\\); kotlinx.coroutines.delay\\(HVAC_EVERY_MS\\); main.post \\{ v.update\\(CarBridge.state.value\\) \\}").containsMatchIn(src))
    }

    @Test fun whereSystemUiDrawsIt() {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = PopupLeds.TEMP_SP }
        val (right, base) = PopupLeds.tempPlace("21", p)
        val w = p.measureText("21")
        // The number and the 60-px "°C" image centred on the column right of the cross
        assertEquals(PopupLeds.COLUMN_CENTRE_X - (w + PopupLeds.DEGREE_W) / 2f + w, right, .01f)
        assertTrue("right half of the panel: $right", right in 1050f..1200f)
        // Centred in height with the fan row below: the baseline a little above the panel's middle
        assertTrue("baseline $base", base in 180f..245f)
    }

    /** Climate off: SystemUI shows "- -", nothing drawn over it (04/12). */
    @Test fun nothingWithTheClimateOff() {
        val on = VehicleState(hvacOn = true, driverTemp = 26f)
        assertEquals("21" , PopupLeds.drawnOver(on, -5)?.second)
        assertNull(PopupLeds.drawnOver(on.copy(hvacOn = false), -5))
        assertNull(PopupLeds.drawnOver(on.copy(hvacOn = null), -5))
        assertNull("no calibration", PopupLeds.drawnOver(on, 0))
        // Switched off by MG4Dash (centre held), before the car reports it: gone at once
        assertNull(PopupLeds.drawnOver(on, -5, on = false))
    }

    /** The drawing goes as soon as the wheel leaves the climate, not before a fast drawing's pop-up could come (06/12). */
    @Test fun removedAsSoonAsThePopupGoes() {
        assertTrue("wheel back on the screen", PopupLeds.closeNow(0, 5_000))
        assertFalse("a failed read says nothing", PopupLeds.closeNow(null, 5_000))
        assertFalse("still on the climate", PopupLeds.closeNow(2, 5_000))
        assertFalse("just drawn by the fast path: the wheel follows a little later", PopupLeds.closeNow(0, 150))
    }

    /** The log says why the calibrated number is not drawn, matching [PopupLeds.drawnOver] (06/12). */
    @Test fun whyNotDrawn() {
        val on = VehicleState(hvacOn = true, driverTemp = 26f)
        assertNull(PopupLeds.notDrawnWhy(on, -5))
        assertEquals("no calibration", PopupLeds.notDrawnWhy(on, 0))
        assertEquals("climate on = null", PopupLeds.notDrawnWhy(on.copy(hvacOn = null), -5))
        assertEquals("climate just switched off", PopupLeds.notDrawnWhy(on, -5, on = false))
        assertTrue(PopupLeds.notDrawnWhy(on.copy(driverTemp = null), -5)!!.startsWith("set point unknown"))
        assertTrue(PopupLeds.notDrawnWhy(on.copy(driverTemp = VehicleState.tempHi), -5)!!.contains("LO / HI"))
        for (s in listOf(on, on.copy(hvacOn = false), on.copy(driverTemp = null), on.copy(driverTemp = 40f)))
            for (o in listOf(0, -5, 2)) assertEquals((PopupLeds.drawnOver(s, o) == null), PopupLeds.notDrawnWhy(s, o) != null)
    }
}
