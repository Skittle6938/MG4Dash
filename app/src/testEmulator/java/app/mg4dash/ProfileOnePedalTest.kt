package app.mg4dash

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import app.mg4dash.car.CarBridge
import app.mg4dash.car.DriveSettings
import app.mg4dash.system.PresetField
import app.mg4dash.system.ProfileCategory
import app.mg4dash.system.ProfileVehicle
import app.mg4dash.system.Profiles
import app.mg4dash.system.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * A profile asking for one-pedal (29/11, owner): strong regeneration first, then one-pedal after the dependency gap, so
 * that a one-pedal the car refuses (battery too full) leaves it on strong. Never checked, never reported.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-land")
class ProfileOnePedalTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    /** Every REGEN write with its time; [refuse] keeps those values from the car. */
    private val sent = mutableListOf<Pair<Int, Long>>()
    private var refuse = emptySet<Int>()

    @Before fun clean() {
        c.getSharedPreferences(Profiles.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        Prefs(c).raw.edit().clear().commit()
        Profiles.list(c)
        app.mg4dash.ui.Toasts.clear()
        ProfileVehicle.sendHook = { f, v -> if (f == PresetField.REGEN) sent += v to SystemClock.uptimeMillis(); !(f == PresetField.REGEN && v in refuse) }
    }

    @After fun unhook() { app.mg4dash.car.OnePedalConfig.setForTest(null); ProfileVehicle.sendHook = null; ProfileVehicle.cancel(); app.mg4dash.ui.Toasts.clear() }

    private fun startFrom(regen: Int, onePedal: Boolean = false, target: Int = DriveSettings.REGEN_ONE_PEDAL) {
        val id = Profiles.create(c, "Hiver", false).first!!.id
        Profiles.enable(c, id, ProfileCategory.DRIVING, true)
        Profiles.saveValues(c, id, ProfileCategory.DRIVING, mapOf(PresetField.REGEN to target))
        val hook = ProfileVehicle.sendHook; ProfileVehicle.sendHook = null
        CarBridge.setRegenLevel(regen); if (onePedal) CarBridge.setOnePedal(); idle(100)
        ProfileVehicle.sendHook = hook
        Profiles.switchTo(c, id, "test")
        idle(10_000)
    }

    private fun values() = sent.map { it.first }

    /** Toasts naming regeneration as refused by the car. */
    private fun refusals() = app.mg4dash.ui.Toasts.sent.map { it.text.toString() }
        .filter { it.contains(c.getString(R.string.dv_regen)) }

    private fun strongThenOnePedal(from: Int) {
        startFrom(from)
        assertEquals("from $from", listOf(DriveSettings.REGEN_STRONG, DriveSettings.REGEN_ONE_PEDAL), values())
        val gap = sent[1].second - sent[0].second
        // The dependency gap (900 ms); the looper's clock may add a millisecond between the two sends
        assertTrue("the dependency gap: $gap ms", gap in 900L..950L)
        assertEquals(1, CarBridge.state.value.onePedal)
    }

    @Test fun fromLow() = strongThenOnePedal(0)
    @Test fun fromMedium() = strongThenOnePedal(1)
    @Test fun fromAdaptive() = strongThenOnePedal(3)

    /** A car without one-pedal driving (#213): the profile's one-pedal becomes strong regeneration, one-pedal never sent. */
    @Test fun notFittedStrongInstead() {
        app.mg4dash.car.OnePedalConfig.setForTest(1)
        startFrom(0)
        assertEquals(listOf(DriveSettings.REGEN_STRONG), values())
        assertEquals(DriveSettings.REGEN_STRONG, CarBridge.state.value.regenLevel)
    }

    @Test fun alreadyStrongOnlyOnePedal() {
        startFrom(DriveSettings.REGEN_STRONG)
        assertEquals(listOf(DriveSettings.REGEN_ONE_PEDAL), values())
    }

    @Test fun alreadyOnePedalNothing() {
        startFrom(DriveSettings.REGEN_STRONG, onePedal = true)
        assertEquals(emptyList<Int>(), values())
    }

    @Test fun refusedOnePedalStaysStrongUnreported() {
        refuse = setOf(DriveSettings.REGEN_ONE_PEDAL)
        startFrom(0)
        assertEquals("one-pedal never sent again", listOf(DriveSettings.REGEN_STRONG, DriveSettings.REGEN_ONE_PEDAL), values())
        assertEquals(DriveSettings.REGEN_STRONG, CarBridge.state.value.regenLevel)
        assertEquals(0, CarBridge.state.value.onePedal ?: 0)
        assertEquals("no refusal toast", emptyList<String>(), refusals())
    }

    @Test fun neitherTakenStrongOnceMore() {
        refuse = setOf(DriveSettings.REGEN_STRONG, DriveSettings.REGEN_ONE_PEDAL)
        startFrom(0)
        assertEquals(listOf(DriveSettings.REGEN_STRONG, DriveSettings.REGEN_ONE_PEDAL, DriveSettings.REGEN_STRONG), values())
        assertEquals("no refusal toast", emptyList<String>(), refusals())
    }

    @Test fun otherTargetUnchanged() {
        startFrom(0, target = 3)
        assertEquals(listOf(3), values())
        assertEquals(3, CarBridge.state.value.regenLevel)
    }
}
