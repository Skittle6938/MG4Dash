package app.mg4dash

import app.mg4dash.climate.WheelCentre
import app.mg4dash.climate.WheelCentre.Action
import app.mg4dash.system.Firmware
import app.mg4dash.system.HvacPopupOverlay
import app.mg4dash.ui.PopupLeds.Lamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The right joystick's centre with the wheel on the climate (30/11): pressed again in AUTO goes back to manual
 * (decided at the release), held switches the climate off; and the climate popup's overlay is only for A9 SystemUIs
 * that have the two resources it replaces.
 */
class WheelCentreTest {
    private fun act(function: Int? = 2, code: Int = 301, down: Boolean = false, long: Boolean = false, wasAuto: Boolean = true,
                    longSeen: Boolean = false, hvac: Boolean? = true) = WheelCentre.action(function, code, down, long, wasAuto, longSeen, hvac)

    @Test fun pressedAgainInAutoGoesManual() {
        assertEquals(Action.MANUAL, act())
        assertEquals("AUTO from this very press", Action.NONE, act(wasAuto = false))
        assertEquals("press down: decided at the release", Action.NONE, act(down = true))
        assertEquals("the release of a long press", Action.NONE, act(longSeen = true))
        assertEquals("climate off", Action.NONE, act(hvac = false))
    }

    @Test fun heldSwitchesTheClimateOff() {
        assertEquals(Action.CLIMATE_OFF, act(down = true, long = true, wasAuto = false))
        assertEquals("once per press", Action.NONE, act(down = true, long = true, longSeen = true))
        assertEquals("already off", Action.NONE, act(down = true, long = true, hvac = false))
        // From manual the car's AUTO (made by this press) is undone first, so the climate starts again in manual (02/12)
        assertTrue(WheelCentre.offFromManual(wasAuto = false))
        assertFalse("already in AUTO: switched off in AUTO", WheelCentre.offFromManual(wasAuto = true))
    }

    @Test fun onlyTheCentreOnTheClimate() {
        assertEquals("wheel on the central screen", Action.NONE, act(function = 0))
        assertEquals("driver's display", Action.NONE, act(function = 1))
        assertEquals("unreadable", Action.NONE, act(function = null))
        assertEquals("another button", Action.NONE, act(code = 297))
    }

    @Test fun autoSettledBeforeThePress() {
        assertTrue(WheelCentre.autoSettled(1_000L, 2_000L))
        assertFalse("AUTO from this press", WheelCentre.autoSettled(1_950L, 2_000L))
        assertFalse("not in AUTO", WheelCentre.autoSettled(0L, 2_000L))
    }

    @Test fun popupOverlayOnlyWhereItFits() {
        assertTrue(HvacPopupOverlay.fits(Firmware.Family.A9, hasBackground = true, hasLine = true))
        assertFalse("old firmwares", HvacPopupOverlay.fits(Firmware.Family.LEGACY, hasBackground = true, hasLine = true))
        assertFalse("no such background", HvacPopupOverlay.fits(Firmware.Family.A9, hasBackground = false, hasLine = true))
        assertFalse("no such line", HvacPopupOverlay.fits(Firmware.Family.A9, hasBackground = true, hasLine = false))
    }

    /** The four directions held (30/11): their functions, and what is put back of the car's own step. */
    @Test fun directionsHeld() {
        assertEquals(WheelCentre.Held.DEFROST_FRONT, WheelCentre.held(297))
        assertEquals(WheelCentre.Held.DEFROST_REAR, WheelCentre.held(298))
        assertEquals(WheelCentre.Held.RECIRC, WheelCentre.held(299))
        assertEquals(WheelCentre.Held.AC, WheelCentre.held(300))
        assertEquals(null, WheelCentre.held(301))
        val b = WheelCentre.Before(21.5f, 4, false)
        assertEquals(WheelCentre.Undo.TEMP, WheelCentre.undo(297, b))
        assertEquals(WheelCentre.Undo.TEMP, WheelCentre.undo(298, b))
        assertEquals(WheelCentre.Undo.FAN, WheelCentre.undo(299, b))
        assertEquals("AUTO before: AUTO back", WheelCentre.Undo.AUTO, WheelCentre.undo(300, b.copy(auto = true)))
        assertEquals("recirculated → automatic", 2, WheelCentre.recircHeld(0))
        assertEquals("outside → recirculated", 0, WheelCentre.recircHeld(1))
        assertEquals("automatic → recirculated", 0, WheelCentre.recircHeld(2))
        assertEquals("unknown → recirculated", 0, WheelCentre.recircHeld(null))
        assertEquals("nothing known", WheelCentre.Undo.NONE, WheelCentre.undo(297, WheelCentre.Before(null, null, null)))
    }

    /** The pop-up's live lamps (style A): which are lit, and where the panel is from SystemUI's window frame. */
    @Test fun popupLamps() {
        val L = app.mg4dash.ui.PopupLeds
        val on = app.mg4dash.car.VehicleState(hvacOn = true, defrostFront = true, defrostRear = false, recirc = 0, acOn = true)
        assertEquals(setOf(Lamp.DEFROST_FRONT, Lamp.RECIRC, Lamp.AC), L.lit(on))
        assertEquals("outside air", setOf(Lamp.DEFROST_FRONT, Lamp.AC), L.lit(on.copy(recirc = 1)))
        assertEquals("climate off: only the rear defrost (its own)", setOf(Lamp.DEFROST_REAR), L.lit(on.copy(hvacOn = false, defrostRear = true)))
        assertEquals(331.5f to 115f, L.panelOrigin(0, 0, 1920, 720))
        assertEquals(402.5f to 155f, L.panelOrigin(142, 80, 1920, 720))
        val dump = listOf("  Window #6 Window{1 u0 app.mg4dash/app.mg4dash.MainActivity}:", "    mFrame=[0,0][1920,720] last=[0,0][1920,720]",
            "  Window #7 Window{2 u0 HvacLargeDialogImplEH32}:", "    mFrame=[142,80][1920,720] last=[142,80][1920,720]")
        assertTrue(intArrayOf(142, 80, 1920, 720).contentEquals(L.frameIn(dump)))
        assertEquals("not shown", null, L.frameIn(dump.take(2)))
        // Just added by SystemUI, not laid out yet (04/12: taken for the frame, it sent the drawing off the screen)
        val early = listOf("  Window #7 Window{2 u0 HvacLargeDialogImplEH32}:", "    mFrame=[0,0][0,0] last=[0,0][0,0]",
            "  Window #8 Window{3 u0 StatusBar}:", "    mFrame=[0,0][1920,80] last=[0,0][1920,80]")
        assertEquals("empty frame", null, L.frameIn(early))
        val noSurface = listOf("  Window #7 Window{2 u0 HvacLargeDialogImplEH32}:", "    mFrame=[0,0][1920,720] last=[0,0][1920,720]",
            "    mHasSurface=false isReadyForDisplay()=false")
        assertEquals("no surface yet", null, L.frameIn(noSurface))
        val ready = noSurface.dropLast(1) + "    mHasSurface=true isReadyForDisplay()=true"
        assertTrue(intArrayOf(0, 0, 1920, 720).contentEquals(L.frameIn(ready)))
        assertEquals(4, L.BARS.size)
    }

    /** A held direction (30/11): noted at its first report, the repeats ignored, fired once, afresh after the release. */
    @Test fun heldPressesInARow() {
        val p = WheelCentre.HeldPress()
        val first = WheelCentre.Before(22f, 4, false)
        val stepped = WheelCentre.Before(23f, 4, false)   // the car's own step, read back later
        assertEquals(null, p.report(297, true, false, first))
        assertEquals("a repeat keeps the first state", null, p.report(297, true, false, stepped))
        assertEquals("long: the state from the press", first, p.report(297, true, true, stepped))
        assertEquals("once per press", null, p.report(297, true, true, stepped))
        assertEquals("repeats after the long press", null, p.report(297, true, false, stepped))
        assertEquals(null, p.report(297, false, false, stepped))
        // The next held press in a row: its own state, fired again
        val second = WheelCentre.Before(22f, 4, false)
        assertEquals(null, p.report(297, true, false, second))
        assertEquals(second, p.report(297, true, true, WheelCentre.Before(23f, 4, false)))
        p.report(297, false, false, second)
        // Another direction straight after
        val fan = WheelCentre.Before(22f, 11, false)
        assertEquals(null, p.report(300, true, false, fan))
        assertEquals("fan at its top: the exact level put back", fan, p.report(300, true, true, WheelCentre.Before(22f, 11, false)))
        assertEquals(WheelCentre.Undo.FAN, WheelCentre.undo(300, fan))
        assertEquals("a long press of another key does not fire this one", null, p.report(299, true, true, fan))
    }

    @Test fun heldUndoAtTheLimits() {
        assertEquals("temperature at HI: the exact value put back", WheelCentre.Undo.TEMP, WheelCentre.undo(297, WheelCentre.Before(33f, 4, false)))
        assertEquals("temperature at LO", WheelCentre.Undo.TEMP, WheelCentre.undo(298, WheelCentre.Before(17f, 4, false)))
        assertEquals("fan at 1", WheelCentre.Undo.FAN, WheelCentre.undo(299, WheelCentre.Before(22f, 1, false)))
        assertEquals("AUTO before: AUTO back, whatever the fan", WheelCentre.Undo.AUTO, WheelCentre.undo(299, WheelCentre.Before(22f, 15, true)))
    }

    @Test fun untriedFirmwaresOnlyPutBackAStepSeen() {
        val b = WheelCentre.Before(22f, 4, false)
        assertTrue("A9: the car's step put back at once", WheelCentre.tried(Firmware.Family.A9))
        assertFalse("older firmwares: only what is seen", WheelCentre.tried(Firmware.Family.LEGACY))
        assertFalse(WheelCentre.tried(Firmware.Family.UNKNOWN))
        assertEquals("nothing moved yet: nothing put back", WheelCentre.Undo.NONE, WheelCentre.undoSeen(297, b, b))
        assertEquals("one temperature step seen", WheelCentre.Undo.TEMP, WheelCentre.undoSeen(297, b, b.copy(temp = 22.5f)))
        assertEquals("a jump bigger than a step is not the car's step", WheelCentre.Undo.NONE, WheelCentre.undoSeen(298, b, b.copy(temp = 18f)))
        assertEquals("from a half degree: would come back rounded, nothing", WheelCentre.Undo.NONE, WheelCentre.undoSeen(297, b.copy(temp = 21.5f), b))
        assertEquals("temperature unknown: nothing", WheelCentre.Undo.NONE, WheelCentre.undoSeen(297, b.copy(temp = null), b.copy(temp = 23f)))
        assertEquals("one fan level seen", WheelCentre.Undo.FAN, WheelCentre.undoSeen(299, b, b.copy(fan = 3)))
        assertEquals("fan jump of two levels: nothing", WheelCentre.Undo.NONE, WheelCentre.undoSeen(300, b, b.copy(fan = 6)))
        assertEquals("AUTO left by the car's step", WheelCentre.Undo.AUTO, WheelCentre.undoSeen(299, b.copy(auto = true), b.copy(auto = false, fan = 5)))
        assertEquals("the centre has no step to put back", WheelCentre.Undo.NONE, WheelCentre.undoSeen(301, b, b.copy(temp = 22.5f)))
    }

    @Test fun lampsShownWithThePopupOnly() {
        assertTrue(app.mg4dash.ui.PopupLeds.shownFor(2))
        assertFalse(app.mg4dash.ui.PopupLeds.shownFor(0))
        assertFalse(app.mg4dash.ui.PopupLeds.shownFor(1))
        assertFalse(app.mg4dash.ui.PopupLeds.shownFor(null))
        val off = app.mg4dash.car.VehicleState(hvacOn = true, defrostFront = false, defrostRear = false, recirc = 2, acOn = false)
        assertEquals("automatic recirculation: unlit", emptySet<Lamp>(), app.mg4dash.ui.PopupLeds.lit(off))
        assertEquals(setOf(Lamp.DEFROST_REAR), app.mg4dash.ui.PopupLeds.lit(off.copy(defrostRear = true)))
    }
}
