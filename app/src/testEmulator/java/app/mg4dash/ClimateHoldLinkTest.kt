package app.mg4dash

import android.provider.Settings
import app.mg4dash.climate.ClimateHold
import app.mg4dash.climate.ClimateHold.Phase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Keep climate on tells MG4Link the driver is away (MG4Link #98): the contract's name and when it is 1. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ClimateHoldLinkTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun value(): Int {
        // The publisher runs on a background dispatcher: wait for it a moment
        repeat(50) {
            val v = Settings.Global.getInt(app.contentResolver, ClimateHold.GLOBAL_CLIMATE_HOLD, -1)
            if (v != -1 && v == expected) return v
            Thread.sleep(20); ShadowLooper.idleMainLooper()
        }
        return Settings.Global.getInt(app.contentResolver, ClimateHold.GLOBAL_CLIMATE_HOLD, -1)
    }
    private var expected = 0

    @After fun back() { ClimateHold.statusForTest(ClimateHold.Status()) }

    @Test fun nameSharedWithMg4Link() {
        // MG4Link reads this very name: renaming it silently breaks the other app
        assertEquals("mg4dash_climate_hold", ClimateHold.GLOBAL_CLIMATE_HOLD)
    }

    @Test fun awayOnlyOnceLockedAndWhileTheModeRuns() {
        assertFalse("not started", ClimateHold.driverAway(Phase.IDLE))
        assertFalse("countdown before locking: the driver is still there", ClimateHold.driverAway(Phase.ARMED))
        assertTrue("locked, waiting for a cycle", ClimateHold.driverAway(Phase.WAITING))
        assertTrue("locked, climate on", ClimateHold.driverAway(Phase.ON))
        assertFalse("ended", ClimateHold.driverAway(Phase.DONE))
        assertFalse("ended on the battery", ClimateHold.driverAway(Phase.BATTERY))
    }

    @Test fun followsTheModeFromZeroAtStart() {
        Settings.Global.putInt(app.contentResolver, ClimateHold.GLOBAL_CLIMATE_HOLD, 1)   // left by a crash
        ClimateHold.statusForTest(ClimateHold.Status())
        ClimateHold.publish(app)
        expected = 0; assertEquals("0 at MG4Dash's start", 0, value())
        ClimateHold.statusForTest(ClimateHold.Status(Phase.ARMED))
        ClimateHold.statusForTest(ClimateHold.Status(Phase.ON))
        expected = 1; assertEquals("doors locked by the mode", 1, value())
        // Doors unlocked or the car moving: stop() goes back to IDLE
        ClimateHold.statusForTest(ClimateHold.Status())
        expected = 0; assertEquals("driver back", 0, value())
        ClimateHold.statusForTest(ClimateHold.Status(Phase.WAITING))
        expected = 1; assertEquals(1, value())
        ClimateHold.statusForTest(ClimateHold.Status(Phase.DONE))
        expected = 0; assertEquals("mode ended", 0, value())
    }
}
