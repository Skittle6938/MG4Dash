package app.mg4dash

import app.mg4dash.car.TowingMode
import app.mg4dash.system.PresetField
import app.mg4dash.system.ProfileVehicle
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A profile applied while towing mode is on (#214): the lane keeping mode and the collision warning, which towing
 * mode writes itself, are held back; every other aid (sensitivities, sound, vibration, signs…) applies.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProfileTowingTest {
    @After fun forget() = TowingMode.setForTest(null)

    @Test fun aidsLeftAloneWhileTowing() {
        for (f in listOf(PresetField.LANE, PresetField.FCW)) {
            assertFalse("$f while towing", ProfileVehicle.applies(f, towing = true))
            assertTrue("$f without towing", ProfileVehicle.applies(f, towing = false))
        }
        for (f in PresetField.values().filter { it !in ProfileVehicle.TOWING_CUT }) assertTrue("$f always", ProfileVehicle.applies(f, towing = true))
    }

    @Test fun towingReadFromTheCar() {
        TowingMode.setForTest(0, rda = false)
        TowingMode.stateForTest = true; assertTrue(ProfileVehicle.towingNow())
        TowingMode.stateForTest = false; assertFalse(ProfileVehicle.towingNow())
        TowingMode.stateForTest = null; assertFalse("unread: off", ProfileVehicle.towingNow())
        TowingMode.setForTest(1); TowingMode.stateForTest = true
        assertFalse("not offered on this car: off", ProfileVehicle.towingNow())
    }

    @Test fun otherAidsStillApply() {
        for (f in listOf(PresetField.LANE_SENSITIVITY, PresetField.LANE_SOUND, PresetField.LANE_VIBRATION, PresetField.FCW_SENSITIVITY,
                PresetField.SIGNS, PresetField.DROWSINESS)) assertTrue("$f", ProfileVehicle.applies(f, towing = true))
    }

    @Test fun heldValuesSentWhenTowingEnds() {
        ProfileVehicle.towingPending = mapOf(PresetField.LANE to 3, PresetField.FCW to 2)
        ProfileVehicle.afterTowing()
        assertTrue("taken once", ProfileVehicle.towingPending.isEmpty())
        ProfileVehicle.afterTowing()   // nothing held: nothing more, no error
    }
}
