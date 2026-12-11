package app.mg4dash

import android.content.Context
import android.os.Looper
import app.mg4dash.car.CarBridge
import app.mg4dash.car.LaneModes
import app.mg4dash.system.*
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** Lane keeping modes offered per car, as the stock settings app (SWI69 R45 EhMgPilotFragment). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-land")
class LaneModesTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()

    @After fun forget() { LaneModes.setForTest(null, null); ProfileVehicle.cancel(); ProfileVehicle.sendHook = null }

    @Test fun perCar() {
        assertArrayEquals("MG4 EU", intArrayOf(1, 2, 3), LaneModes.forCar(69, 3))
        assertArrayEquals("MG4 EU/UK MY24", intArrayOf(1, 2, 3), LaneModes.forCar(132, 4))
        assertArrayEquals("EH32 SA, LDW 3", intArrayOf(1, 2, 3), LaneModes.forCar(131, 3))
        assertArrayEquals("EH32 SA, LDW 4", intArrayOf(1, 2, 5), LaneModes.forCar(131, 4))
        assertArrayEquals("EH32 TT", intArrayOf(1, 2, 5), LaneModes.forCar(173, 3))
        assertArrayEquals("EH32 TT", intArrayOf(1, 2, 5), LaneModes.forCar(86, 5))
        assertArrayEquals("AS32", intArrayOf(1, 2, 5), LaneModes.forCar(113, 3))
        assertArrayEquals("EP22", intArrayOf(1, 2, 3, 4), LaneModes.forCar(83, 3))
        assertArrayEquals("unreadable", LaneModes.ALL, LaneModes.forCar(null, 3))
        assertArrayEquals("unreadable", LaneModes.ALL, LaneModes.forCar(69, null))
        assertArrayEquals("LDW out of range", LaneModes.ALL, LaneModes.forCar(69, 0))
        assertArrayEquals("LDW out of range", LaneModes.ALL, LaneModes.forCar(173, 255))
    }

    @Test fun equivalents() {
        val mg4 = intArrayOf(1, 2, 3); val elk = intArrayOf(1, 2, 5)
        assertEquals(3, LaneModes.equivalent(5, mg4)); assertEquals(3, LaneModes.equivalent(3, mg4)); assertEquals(1, LaneModes.equivalent(1, mg4))
        assertEquals(5, LaneModes.equivalent(3, elk)); assertEquals(2, LaneModes.equivalent(2, elk))
        assertEquals(5, LaneModes.equivalent(5, LaneModes.ALL))
    }

    /** A profile saved with emergency (5) on an MG4 (69): assist (3) sent, the profile keeps 5. */
    @Test fun profileWithEmergencyOnAnMg4() {
        LaneModes.setForTest(69, 3)
        c.getSharedPreferences(Profiles.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        Prefs(c).raw.edit().clear().commit()
        Profiles.list(c)
        val before = CarBridge.state.value
        CarBridge.testState { it.copy(lasMode = 2) }
        try {
            val id = Profiles.create(c, "Urgence", false).first!!.id
            Profiles.enable(c, id, ProfileCategory.AIDS, true)
            Profiles.saveValues(c, id, ProfileCategory.AIDS, mapOf(PresetField.LANE to 5))
            val sent = mutableListOf<Int>()
            ProfileVehicle.sendHook = { f, v -> if (f == PresetField.LANE) sent += v; true }
            Profiles.switchTo(c, id, "test")
            shadowOf(Looper.getMainLooper()).idleFor(30_000, TimeUnit.MILLISECONDS)
            assertEquals(listOf(3), sent)
            assertEquals(5, Profiles.values(c, id, ProfileCategory.AIDS)[PresetField.LANE])
            assertEquals(listOf(1, 2, 3), PresetField.LANE.options())
        } finally { CarBridge.testState { it.copy(lasMode = before.lasMode) } }
    }
}
