package app.mg4dash

import android.content.Context
import android.os.Looper
import app.mg4dash.car.CarBridge
import app.mg4dash.car.DriveSettings
import app.mg4dash.system.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * #209: a profile with the lane departure warning sound off, at a start where the car tells its lane settings late.
 * The setting must reach the car once it has said them, not be dropped quietly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-land")
class ProfileLaneSoundTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private val sound = DriveSettings.Assist.LANE_SOUND

    /** The shared car state as found, put back after each test (other classes read it). */
    private lateinit var before: app.mg4dash.car.VehicleState

    @Before fun clean() {
        before = CarBridge.state.value
        c.getSharedPreferences(Profiles.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        Prefs(c).raw.edit().clear().commit()
        Profiles.list(c)
        app.mg4dash.ui.Toasts.clear()
    }

    @After fun unhook() {
        ProfileVehicle.cancel(); ProfileVehicle.sendHook = null; ProfileVehicle.resendAtReady = null; app.mg4dash.ui.Toasts.clear()
        CarBridge.testState { it.copy(lasMode = before.lasMode, assist = before.assist) }
    }

    private fun start(lasMode: Int?, soundKnown: Boolean, tellAfterMs: Long) {
        CarBridge.testState { it.copy(lasMode = lasMode, assist = if (soundKnown) it.assist + (sound to 1) else it.assist - sound) }
        val id = Profiles.create(c, "Calme", false).first!!.id
        Profiles.enable(c, id, ProfileCategory.AIDS, true)
        Profiles.saveValues(c, id, ProfileCategory.AIDS, mapOf(PresetField.LANE_SOUND to 0))
        Profiles.switchTo(c, id, "test")
        idle(tellAfterMs)
        // The car tells its lane settings now: warning on, sound on
        CarBridge.testState { it.copy(lasMode = 2, assist = it.assist + (sound to 1)) }
        idle(30_000)
    }

    @Test fun laneModeToldLate() {
        start(lasMode = null, soundKnown = false, tellAfterMs = 2_000)
        assertEquals(0, CarBridge.state.value.assist[sound])
    }

    @Test fun soundToldAfterTheWait() {
        start(lasMode = 2, soundKnown = false, tellAfterMs = 15_000)
        assertEquals(0, CarBridge.state.value.assist[sound])
    }

    /** Never told: nothing sent blind, no message, sent again at the next READY. */
    @Test fun neverToldWaitsForTheNextReady() {
        ProfileVehicle.resendAtReady = null
        CarBridge.testState { it.copy(lasMode = null, assist = it.assist - sound) }
        val id = Profiles.create(c, "Calme", false).first!!.id
        Profiles.enable(c, id, ProfileCategory.AIDS, true)
        Profiles.saveValues(c, id, ProfileCategory.AIDS, mapOf(PresetField.LANE_SOUND to 0))
        val sent = mutableListOf<Int>()
        ProfileVehicle.sendHook = { f, v -> if (f == PresetField.LANE_SOUND) sent += v; true }
        Profiles.switchTo(c, id, "test")
        idle(200_000)
        ProfileVehicle.sendHook = null
        assertEquals(emptyList<Int>(), sent)
        assertEquals(null, CarBridge.state.value.assist[sound])
        assertEquals(id, ProfileVehicle.resendAtReady)
        // No refusal reported (the switch's own "Profile: …" message aside)
        val laneSound = c.getString(R.string.pf_lane_sound)
        assertEquals(emptyList<String>(), synchronized(app.mg4dash.ui.Toasts.sent) { app.mg4dash.ui.Toasts.sent.map { it.text.toString() } }.filter { laneSound in it })
        ProfileVehicle.resendAtReady = null
    }

    @Test fun everythingKnownAtOnce() {
        start(lasMode = 2, soundKnown = true, tellAfterMs = 0)
        assertEquals(0, CarBridge.state.value.assist[sound])
    }
}
