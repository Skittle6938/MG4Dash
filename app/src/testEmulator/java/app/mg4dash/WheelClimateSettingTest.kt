package app.mg4dash

import app.mg4dash.climate.WheelCentre
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class WheelClimateSettingTest {
    /** The joystick's long presses on the climate can be turned off in the wheel shortcuts (06/12 review); on by default. */
    @Test fun climatePressesFollowTheSetting() {
        val c = org.robolectric.RuntimeEnvironment.getApplication()
        val p = app.mg4dash.system.Prefs(c)
        assertTrue(p.wheelClimateLong)
        assertTrue(WheelCentre.active(c, WheelCentre.CLIMATE))
        assertFalse("wheel not on the climate", WheelCentre.active(c, 0))
        p.wheelClimateLong = false
        assertFalse(WheelCentre.active(c, WheelCentre.CLIMATE))
        p.wheelClimateLong = true
    }

    /** Setting off: the car's own popup (overlay off) and no lamps; on: MG4Dash's where it fits, never in maintenance. */
    @Test fun popupAndLampsFollowTheSetting() {
        val c = org.robolectric.RuntimeEnvironment.getApplication()
        val p = app.mg4dash.system.Prefs(c)
        try {
            assertTrue(app.mg4dash.system.HvacPopupOverlay.wanted(fits = true, maintenance = false, setting = true))
            assertFalse(app.mg4dash.system.HvacPopupOverlay.wanted(fits = true, maintenance = false, setting = false))
            assertFalse(app.mg4dash.system.HvacPopupOverlay.wanted(fits = true, maintenance = true, setting = true))
            // No "*" opens the popup from MG4Dash: it draws nothing, the car's own images must stay
            assertFalse(app.mg4dash.system.HvacPopupOverlay.wanted(fits = true, maintenance = false, setting = true, armed = false))
            assertTrue(app.mg4dash.ui.PopupLeds.panelWanted(c))
            p.wheelClimateLong = false
            assertFalse(app.mg4dash.ui.PopupLeds.panelWanted(c))
        } finally { p.wheelClimateLong = true }
    }
}
