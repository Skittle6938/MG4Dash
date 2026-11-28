package app.mg4dash

import app.mg4dash.car.VehicleState
import app.mg4dash.system.PresetField
import app.mg4dash.system.ProfileVehicle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which profile settings apply, judged on the profile's own values (28/11: Sport reported settings it cannot have). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProfileApplyRulesTest {
    private val car = VehicleState(driveMode = 2, hvacOn = false, autoOn = true, lasMode = 1, fcwState = 1, udw = 0)

    @Test fun steeringAndPedalOnlyInCustom() {
        val sport = mapOf(PresetField.MODE to 4, PresetField.STEERING to 2, PresetField.PEDAL to 2)
        assertFalse(ProfileVehicle.appliesWith(null, PresetField.STEERING, sport, car))
        assertFalse(ProfileVehicle.appliesWith(null, PresetField.PEDAL, sport, car))
        val custom = sport + (PresetField.MODE to 7)
        assertTrue(ProfileVehicle.appliesWith(null, PresetField.STEERING, custom, car))
    }

    @Test fun climateSettingsFollowTheProfilesClimate() {
        val off = mapOf(PresetField.TEMPERATURE to 42, PresetField.FAN to 3)
        assertFalse(ProfileVehicle.appliesWith(null, PresetField.FAN, off, car))
        val on = off + (PresetField.HVAC to 1) + (PresetField.AUTO to 0)
        assertTrue(ProfileVehicle.appliesWith(null, PresetField.FAN, on, car))
        assertFalse("fan only out of auto", ProfileVehicle.appliesWith(null, PresetField.FAN, off + (PresetField.HVAC to 1), car))
    }

    @Test fun aidSettingsFollowTheProfilesAid() {
        assertFalse(ProfileVehicle.appliesWith(null, PresetField.FCW_SENSITIVITY, mapOf(PresetField.FCW_SENSITIVITY to 2), car))
        assertTrue(ProfileVehicle.appliesWith(null, PresetField.FCW_SENSITIVITY, mapOf(PresetField.FCW to 1, PresetField.FCW_SENSITIVITY to 2), car))
        assertTrue(ProfileVehicle.appliesWith(null, PresetField.LANE_SENSITIVITY, mapOf(PresetField.LANE to 3), car))
    }

    /** One-pedal driving depends on the battery's charge: never checked, never reported (owner, 28/11). */
    @Test fun onePedalNeverChecked() {
        assertTrue(ProfileVehicle.unchecked(PresetField.REGEN, app.mg4dash.car.DriveSettings.REGEN_ONE_PEDAL))
        assertFalse(ProfileVehicle.unchecked(PresetField.REGEN, 2))
        assertTrue(app.mg4dash.car.CarBridge.quietlyRefused("onePedal"))
        assertFalse(app.mg4dash.car.CarBridge.quietlyRefused("driveMode"))
    }

    /** Seat heating steps down one level per press, from 3 back round to off. */
    @Test fun seatPresses() {
        assertEquals(0, ProfileVehicle.seatPresses(2, 2))
        assertEquals(1, ProfileVehicle.seatPresses(3, 2))
        assertEquals(3, ProfileVehicle.seatPresses(0, 1))
        assertEquals(1, ProfileVehicle.seatPresses(0, 3))
    }
}
