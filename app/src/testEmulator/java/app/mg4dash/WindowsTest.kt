package app.mg4dash

import app.mg4dash.car.WindowAutoCloseTrigger
import app.mg4dash.car.WindowAutoCloseTrigger.Outcome
import app.mg4dash.car.WindowEstimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Windows (28/11): the estimate of the windows without a sensor, and when to close them on leaving the car. */
class WindowsTest {
    private val course = 5_000L

    @Test fun startsClosedAndFollowsTheMove() {
        val e = WindowEstimate()
        assertEquals(0f, e.current(0, course)!!, 0f)
        e.start(+1, 1_000, course)
        assertEquals(.5f, e.current(3_500, course)!!, .001f)
        e.stop(3_500, course, fullCourse = false)
        assertEquals(.5f, e.position!!, .001f)
    }

    @Test fun aWholeCourseEndsAtTheStop() {
        val e = WindowEstimate(.3f)
        e.start(-1, 0, course)
        e.stop(course, course, fullCourse = true)
        assertEquals(0f, e.position!!, 0f)
        e.start(+1, 10_000, course); e.stop(10_000 + course, course, fullCourse = true)
        assertEquals(1f, e.position!!, 0f)
    }

    @Test fun neverBeyondTheStops() {
        val e = WindowEstimate(.8f)
        e.start(+1, 0, course)
        assertEquals(1f, e.current(20_000, course)!!, 0f)
    }

    @Test fun aShortMoveFromUnknownStaysUnknown() {
        val e = WindowEstimate(null)
        e.start(+1, 0, course); e.stop(1_000, course, fullCourse = false)
        assertNull(e.position)
        e.start(-1, 2_000, course); e.stop(2_000 + course, course, fullCourse = true)
        assertEquals(0f, e.position!!, 0f)
    }

    private fun trigger(speed: Float? = 20f, after: Long? = 300_000L, both: Boolean = false) =
        WindowAutoCloseTrigger(WindowAutoCloseTrigger.Arming(speed, after, both), delayMs = 5_000L)

    @Test fun armedBySpeedThenClosesAfterTheDelayInPark() {
        val t = trigger()
        t.onReady(0)
        assertEquals(Outcome.NONE, t.onTick(1_000, 10f, null))
        assertEquals(Outcome.ARMED, t.onTick(2_000, 25f, null))
        assertEquals(Outcome.PENDING, t.onReadyLost(60_000, inPark = true))
        assertEquals(Outcome.NONE, t.onTick(62_000, 0f, true))
        assertEquals(Outcome.CLOSE, t.onTick(65_000, 0f, true))
        assertFalse(t.armed)
    }

    @Test fun notArmedNoClose() {
        val t = trigger()
        t.onReady(0)
        t.onTick(1_000, 5f, null)
        assertEquals(Outcome.NONE, t.onReadyLost(2_000, inPark = true))
    }

    @Test fun notInParkNoClose() {
        val t = trigger(); t.onReady(0); t.onTick(1_000, 30f, null)
        assertEquals(Outcome.NONE, t.onReadyLost(2_000, inPark = false))
        assertEquals(Outcome.NONE, t.onReadyLost(2_000, inPark = null))
    }

    @Test fun readyBackOrLeverOutCancels() {
        val t = trigger(); t.onReady(0); t.onTick(1_000, 30f, null)
        t.onReadyLost(2_000, true)
        assertEquals(Outcome.CANCELLED, t.onReady(3_000))
        t.onTick(4_000, 30f, null); t.onReadyLost(5_000, true)
        assertEquals(Outcome.CANCELLED, t.onTick(6_000, 0f, false))
    }

    @Test fun armedByTimeOrBoth() {
        val t = trigger(speed = 20f, after = 60_000L)
        t.onReady(0)
        assertEquals(Outcome.NONE, t.onTick(30_000, 0f, null))
        assertEquals(Outcome.ARMED, t.onTick(60_000, 0f, null))
        val b = trigger(speed = 20f, after = 60_000L, both = true)
        b.onReady(0)
        assertEquals(Outcome.NONE, b.onTick(61_000, 0f, null))
        assertEquals(Outcome.ARMED, b.onTick(62_000, 30f, null))
    }

    @Test fun noConditionNeverArms() {
        val t = trigger(speed = null, after = null)
        t.onReady(0)
        assertEquals(Outcome.NONE, t.onTick(1_000_000, 100f, null))
    }

    /** WinClose 1.3: P at once, out of P only after R or D readings in a row; neutral and unknown change nothing. */
    @Test fun gearNoiseAfterParkingKeepsP() {
        val g = WindowAutoCloseTrigger.GearFilter()
        assertEquals(true, g.feed(1))
        assertEquals(true, g.feed(3)); assertEquals(true, g.feed(null)); assertEquals(true, g.feed(0))
        assertEquals(true, g.feed(2)); assertEquals(true, g.feed(4))
        assertEquals(false, g.feed(4))
        assertEquals(true, g.feed(1))
    }

    @Test fun aWindowSwitchDuringTheDelayIsSeen() {
        val t = trigger()
        assertTrue(t.windowMovedByHand(.0f, .1f))
        assertFalse(t.windowMovedByHand(.0f, .01f))
        assertFalse(t.windowMovedByHand(null, .5f))
    }

    /** SWI133: the driver's auto move may do nothing; a window already at its stop is not "stuck". */
    @Test fun autoMoveIgnoredIsDetected() {
        val w = app.mg4dash.car.CarWindows
        assertTrue(w.autoDidNotMove(.6f, .6f, open = false))
        assertFalse(w.autoDidNotMove(.6f, .4f, open = false))
        assertFalse(w.autoDidNotMove(0f, 0f, open = false))
        assertFalse(w.autoDidNotMove(null, .5f, open = true))
    }

    /** SWI68 R46 has no windows API; R71 has it (and its vehicle service), other firmwares always. */
    @Test fun windowsHiddenOnlyOnSwi68R46() {
        val w = app.mg4dash.car.CarWindows
        assertTrue(w.noWindowsApi(app.mg4dash.system.Firmware.Gen.SWI68, "SWI68-12345-1100R46", vehicleService = false))
        assertFalse(w.noWindowsApi(app.mg4dash.system.Firmware.Gen.SWI68, "SWI68-12345-1100R71", vehicleService = false))
        assertFalse(w.noWindowsApi(app.mg4dash.system.Firmware.Gen.SWI68, "SWI68-12345-1100R46", vehicleService = true))
        assertFalse(w.noWindowsApi(app.mg4dash.system.Firmware.Gen.SWI69, "SWI69-29958-1100R45", vehicleService = false))
    }

    @Test fun pauseAfterAClose() {
        val t = trigger(); t.onReady(0); t.onTick(1_000, 30f, null)
        t.onReadyLost(2_000, true); assertEquals(Outcome.CLOSE, t.onTick(7_000, 0f, true))
        t.onReady(8_000); t.onTick(9_000, 30f, null)
        assertEquals(Outcome.NONE, t.onReadyLost(20_000, true))
        t.onReady(30_000); t.onTick(31_000, 30f, null)
        assertEquals(Outcome.PENDING, t.onReadyLost(80_000, true))
        assertTrue(t.dueAt != null)
    }
}
