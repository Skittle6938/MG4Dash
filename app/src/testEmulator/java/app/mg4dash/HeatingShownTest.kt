package app.mg4dash

import app.mg4dash.car.CarBridge
import app.mg4dash.system.Firmware
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #195: on SWI165 the heated seats and wheel show with no setting, and the battery model is left as it is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HeatingShownTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test fun theRule() {
        assertTrue("SWI165, 51 kWh, nothing read", CarBridge.heatingShown(0, 51, Firmware.Gen.SWI165, exposed = false))
        assertFalse("hidden by hand", CarBridge.heatingShown(2, 64, Firmware.Gen.SWI165, exposed = true))
        assertFalse("SWI69 Standard", CarBridge.heatingShown(0, 51, Firmware.Gen.SWI69, exposed = true))
        assertTrue("SWI69 Long Range read", CarBridge.heatingShown(0, 64, Firmware.Gen.SWI69, exposed = true))
        assertTrue("shown by hand", CarBridge.heatingShown(1, 51, Firmware.Gen.SWI69, exposed = false))
    }

    @Test fun theBatteryModelStays() {
        val p = Prefs(ctx)
        val cached = Firmware::class.java.getDeclaredField("cached").apply { isAccessible = true }
        try {
            p.raw.edit().remove("battery_model").remove("heat_seen").commit()
            cached.set(Firmware, Firmware.Gen.SWI165)
            assertEquals("a SWI165 Standard keeps its 51 kWh", 51, p.batteryModel)
            assertTrue(CarBridge.heatingShown(ctx))
        } finally { cached.set(Firmware, null); p.raw.edit().remove("battery_model").commit() }
    }
}
