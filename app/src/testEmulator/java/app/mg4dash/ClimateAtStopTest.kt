package app.mg4dash

import android.content.Context
import android.os.Looper
import app.mg4dash.car.CarBridge
import app.mg4dash.system.ClimateAtStop
import app.mg4dash.system.DataFiles
import app.mg4dash.system.PresetField
import app.mg4dash.system.Prefs
import app.mg4dash.system.ProfileCategory
import app.mg4dash.system.ProfileVehicle
import app.mg4dash.system.Profiles
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** #179: the climate as it was left, put back at READY; off by default; the start profile wins if it sets the climate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-land")
class ClimateAtStopTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val on = mapOf(PresetField.HVAC to 1, PresetField.AUTO to 0, PresetField.TEMPERATURE to 42, PresetField.FAN to 3)
    private val off = mapOf(PresetField.HVAC to 0, PresetField.AUTO to 1)
    private val sent = mutableListOf<Pair<PresetField, Int>>()

    @Before fun clean() {
        c.getSharedPreferences(Profiles.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        Prefs(c).raw.edit().clear().commit()
        DataFiles.live(c).edit().clear().commit()
        Profiles.list(c)
        ClimateAtStop.disarm()
    }

    @After fun unhook() { ProfileVehicle.readyNow = { app.mg4dash.car.ReadyState.ready() }; ProfileVehicle.resendAtReady = null; ProfileVehicle.sendHook = null; ProfileVehicle.cancel(); ClimateAtStop.disarm() }

    @Test fun offByDefaultNothingSavedNorPutBack() {
        assertEquals(ClimateAtStop.NOTHING, Prefs(c).climateAtStart)
        ClimateAtStop.remember(c, on)
        assertNull(ClimateAtStop.saved(c))
        assertTrue(ClimateAtStop.arm(c, Profiles.current(c).id, "test").isEmpty())
    }

    @Test fun savedOnceWhenReadyEnds() {
        Prefs(c).climateAtStart = ClimateAtStop.LAST
        ClimateAtStop.remember(c, on)
        assertEquals(on, ClimateAtStop.saved(c))
        // The same climate at the next stop: nothing written
        DataFiles.live(c).takeWrites()
        ClimateAtStop.remember(c, on)
        assertEquals(0, DataFiles.live(c).takeWrites())
        ClimateAtStop.remember(c, off)
        assertEquals(off, ClimateAtStop.saved(c))
    }

    @Test fun offAtTheStopPutsBackOnlyOff() {
        assertEquals(mapOf(PresetField.HVAC to 0), ClimateAtStop.targets(off))
        assertEquals(on, ClimateAtStop.targets(on))
        assertTrue(ClimateAtStop.targets(null).isEmpty())
    }

    @Test fun encodedBackAndForth() {
        assertEquals(on, ClimateAtStop.decode(ClimateAtStop.encode(on)))
        assertNull(ClimateAtStop.decode("AUTO=1"))
        assertNull(ClimateAtStop.decode(null))
    }

    @Test fun theStartProfileWinsWhenItSetsTheClimate() {
        Prefs(c).climateAtStart = ClimateAtStop.LAST
        ClimateAtStop.remember(c, off)
        val id = Profiles.create(c, "Hiver", false).first!!.id
        Profiles.enable(c, id, ProfileCategory.COMFORT, true)
        Profiles.saveValues(c, id, ProfileCategory.COMFORT, mapOf(PresetField.HVAC to 1))
        assertTrue(ClimateAtStop.arm(c, id, "test").isEmpty())
        // Comfort ticked without the climate: put back
        Profiles.saveValues(c, id, ProfileCategory.COMFORT, mapOf(PresetField.SEAT_LEFT to 2))
        assertEquals(mapOf(PresetField.HVAC to 0), ClimateAtStop.arm(c, id, "test"))
    }

    @Test fun armedForAMinuteThenDropped() {
        Prefs(c).climateAtStart = ClimateAtStop.LAST
        ClimateAtStop.remember(c, off)
        val id = Profiles.current(c).id
        ClimateAtStop.arm(c, id, "test", now = 1_000L)
        assertEquals(mapOf(PresetField.HVAC to 0), ClimateAtStop.pending(c, id, now = 30_000L))
        assertTrue(ClimateAtStop.pending(c, id, now = 1_000L + ClimateAtStop.WINDOW_MS).isEmpty())
    }

    @Test fun theProfileApplicationSendsTheClimateBack() {
        Prefs(c).climateAtStart = ClimateAtStop.LAST
        ClimateAtStop.remember(c, off)
        CarBridge.setHvac(true)
        shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
        ProfileVehicle.sendHook = { f, v -> sent += f to v; true }
        val id = Profiles.current(c).id
        ClimateAtStop.arm(c, id, "test")
        ProfileVehicle.apply(c, id, null)
        shadowOf(Looper.getMainLooper()).idleFor(5_000, TimeUnit.MILLISECONDS)
        assertTrue("sent $sent", PresetField.HVAC to 0 in sent)
    }

    @Test fun aDriversChangeStopsItForThisStart() {
        Prefs(c).climateAtStart = ClimateAtStop.LAST
        ClimateAtStop.remember(c, off)
        val id = Profiles.current(c).id
        ClimateAtStop.arm(c, id, "test", now = 1_000L)
        ClimateAtStop.userTouched("climate key")
        assertTrue(ClimateAtStop.pending(c, id, now = 2_000L).isEmpty())
        assertFalse(ClimateAtStop.drifted(CarBridge.state.value, now = 16_000L))
    }

    @Test fun alwaysOnOrAlwaysOffWhateverTheStop() {
        ClimateAtStop.remember(c, off)
        val id = Profiles.current(c).id
        Prefs(c).climateAtStart = ClimateAtStop.ON
        assertEquals(mapOf(PresetField.HVAC to 1), ClimateAtStop.arm(c, id, "test"))
        Prefs(c).climateAtStart = ClimateAtStop.OFF
        assertEquals(mapOf(PresetField.HVAC to 0), ClimateAtStop.arm(c, id, "test"))
        // Nothing saved at the stop outside "as it was left"
        assertNull(ClimateAtStop.saved(c))
        Prefs(c).climateAtStart = ClimateAtStop.NOTHING
        assertTrue(ClimateAtStop.arm(c, id, "test").isEmpty())
    }

    @Test fun theOldSwitchOnBecomesAsAtTheStop() {
        Prefs(c).raw.edit().putBoolean(ClimateAtStop.OLD_KEY, true).commit()
        assertEquals(ClimateAtStop.LAST, Prefs(c).climateAtStart)
        Prefs(c).climateAtStart = ClimateAtStop.OFF
        assertEquals(ClimateAtStop.OFF, Prefs(c).climateAtStart)
    }

    @Test fun sharedByEveryProfile() = assertFalse(Profiles.isPersonal(ClimateAtStop.KEY))

    /** 05/12: READY for 3 s then off while the profile was sent: no "not applied" message, sent again at the next READY. */
    @Test fun leavingReadyDuringTheApplicationIsNotARefusal() {
        Prefs(c).climateAtStart = ClimateAtStop.OFF
        CarBridge.setHvac(true)
        shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
        var ready = true
        ProfileVehicle.readyNow = { ready }
        ProfileVehicle.sendHook = { f, v -> sent += f to v; ready = false; false }
        val id = Profiles.current(c).id
        ClimateAtStop.arm(c, id, "test")
        val before = app.mg4dash.ui.Toasts.sent.size
        ProfileVehicle.apply(c, id, null)
        shadowOf(Looper.getMainLooper()).idleFor(10_000, TimeUnit.MILLISECONDS)
        assertEquals(before, app.mg4dash.ui.Toasts.sent.size)
        assertEquals(id, ProfileVehicle.resendAtReady)
        // READY again after a short stop: sent again
        sent.clear(); ready = true
        val w = app.mg4dash.system.ProfileAtReady.Watch()
        w.step(true, null, 0); w.step(false, false, 1_000)
        val d = w.step(true, null, 30_000)
        assertEquals(app.mg4dash.system.ProfileAtReady.Decision.SHORT_STOP, d)
        ClimateAtStop.arm(c, id, "test")
        app.mg4dash.system.ProfileAtReady.act(c, d, w)
        shadowOf(Looper.getMainLooper()).idleFor(10_000, TimeUnit.MILLISECONDS)
        assertTrue("sent $sent", PresetField.HVAC to 0 in sent)
    }
}
