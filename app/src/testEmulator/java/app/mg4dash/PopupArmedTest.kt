package app.mg4dash

import android.os.Looper
import app.mg4dash.system.WheelPress
import app.mg4dash.system.WheelShortcuts
import app.mg4dash.system.WheelSide
import app.mg4dash.ui.PopupLeds
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** MG4Dash draws over the climate pop-up only when a "*" (left or right alike) opens it from MG4Dash (04/12). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PopupArmedTest {
    private val c get() = RuntimeEnvironment.getApplication()

    @After fun clear() {
        WheelSide.values().forEach { WheelShortcuts.clear(c, it) }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun none() = assertFalse(PopupLeds.armed(c))

    @Test fun leftOnly() {
        WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP)
        assertTrue(PopupLeds.armed(c))
    }

    @Test fun rightOnly() {
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP)
        assertTrue(PopupLeds.armed(c))
    }

    @Test fun otherShortcutsDoNot() {
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, "page/ENERGY")
        WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.LONG, WheelShortcuts.OPEN)
        assertFalse(PopupLeds.armed(c))
    }

    @Test fun changedLive() {
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP)
        WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP)
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, null)
        assertTrue(PopupLeds.armed(c))
        WheelShortcuts.clear(c, WheelSide.LEFT)
        assertFalse(PopupLeds.armed(c))
    }

    // ---- The fast path at the star's press (04/12) ----
    private val on = app.mg4dash.car.VehicleState(hvacOn = true, driverTemp = 22f)
    private fun fast(down: Boolean = true, long: Boolean = false, sideArmed: Boolean = true, drawn: Boolean = false,
                     pending: Boolean = false, frameKnown: Boolean = true, s: app.mg4dash.car.VehicleState = on) =
        PopupLeds.fastOnPress(down, long, sideArmed, drawn, pending, frameKnown, s)

    @Test fun fastOpen() = org.junit.Assert.assertEquals(PopupLeds.Fast.OPEN, fast())
    @Test fun fastClose() = org.junit.Assert.assertEquals(PopupLeds.Fast.CLOSE, fast(drawn = true))
    @Test fun secondPressCancels() = org.junit.Assert.assertEquals(PopupLeds.Fast.CANCEL, fast(pending = true))
    @Test fun noFrameKnownOldPathOnly() = org.junit.Assert.assertEquals(PopupLeds.Fast.NONE, fast(frameKnown = false))
    @Test fun climateOffNothing() = org.junit.Assert.assertEquals(PopupLeds.Fast.NONE, fast(s = on.copy(hvacOn = false)))
    @Test fun loHiNothing() {
        org.junit.Assert.assertEquals(PopupLeds.Fast.NONE, fast(s = on.copy(driverTemp = app.mg4dash.car.VehicleState.tempLo)))
        org.junit.Assert.assertEquals(PopupLeds.Fast.NONE, fast(s = on.copy(driverTemp = app.mg4dash.car.VehicleState.tempHi)))
    }
    /** The whole panel shows "- -", LO and HI itself: opened at once too (18/12). */
    @Test fun wholePanelAlwaysOpens() {
        for (s in listOf(on.copy(hvacOn = false), on.copy(driverTemp = null), on.copy(driverTemp = app.mg4dash.car.VehicleState.tempLo)))
            org.junit.Assert.assertEquals(PopupLeds.Fast.OPEN, PopupLeds.fastOnPress(true, false, true, false, false, true, s, panel = true))
        org.junit.Assert.assertEquals(PopupLeds.Fast.NONE, PopupLeds.fastOnPress(true, false, true, false, false, false, on, panel = true))
        org.junit.Assert.assertEquals(PopupLeds.Fast.CLOSE, PopupLeds.fastOnPress(true, false, true, true, false, true, on, panel = true))
    }

    /** The wheel on the climate with no pop-up (the car's climate page in front, a touch outside): no empty panel (18/12 review). */
    @Test fun noPanelWithoutAPopup() {
        val eq = { a: Any, b: Any -> org.junit.Assert.assertEquals(a, b) }
        eq(PopupLeds.Fast.NONE, PopupLeds.fastOnPress(true, false, true, false, false, true, on, panel = true, noPopup = true))
        eq(PopupLeds.Fast.CLOSE, PopupLeds.fastOnPress(true, false, true, true, false, true, on, panel = true, noPopup = true))
        eq(true, PopupLeds.noPopupAfter(false, 2, false, -1)); eq(true, PopupLeds.noPopupAfter(false, 2, false, PopupLeds.FAST_GRACE_MS))
        eq(false, PopupLeds.noPopupAfter(false, 2, false, 300))   // it may still be coming
        eq(false, PopupLeds.noPopupAfter(true, 2, true, -1)); eq(false, PopupLeds.noPopupAfter(true, 0, false, 100))
        eq(true, PopupLeds.noPopupAfter(true, null, false, 5_000)); eq(false, PopupLeds.noPopupAfter(false, null, false, 5_000))
    }

    @Test fun otherStarOrNotSetNothing() = org.junit.Assert.assertEquals(PopupLeds.Fast.NONE, fast(sideArmed = false))
    @Test fun releaseAndLongNothing() {
        org.junit.Assert.assertEquals(PopupLeds.Fast.NONE, fast(down = false))
        org.junit.Assert.assertEquals(PopupLeds.Fast.NONE, fast(long = true))
    }

    /** The opening's delay: 200 ms by default, else the Global setting (adjusted by adb while trying), bounded. */
    @Test fun delayFromTheGlobalSetting() {
        val cr = c.contentResolver
        android.provider.Settings.Global.putString(cr, PopupLeds.DELAY_KEY, null)
        org.junit.Assert.assertEquals("the whole panel: at once", 0L, PopupLeds.delayMs(c))
        app.mg4dash.system.Prefs(c).wheelClimateLong = false
        org.junit.Assert.assertEquals("the number alone: after the pop-up", 200L, PopupLeds.delayMs(c))
        app.mg4dash.system.Prefs(c).wheelClimateLong = true
        android.provider.Settings.Global.putInt(cr, PopupLeds.DELAY_KEY, 60)
        org.junit.Assert.assertEquals(60L, PopupLeds.delayMs(c))
        android.provider.Settings.Global.putInt(cr, PopupLeds.DELAY_KEY, 99_999)
        org.junit.Assert.assertEquals(1_000L, PopupLeds.delayMs(c))
        android.provider.Settings.Global.putString(cr, PopupLeds.DELAY_KEY, null)
    }
}
