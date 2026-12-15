package app.mg4dash

import android.content.Context
import android.os.Looper
import app.mg4dash.car.CarBridge
import app.mg4dash.system.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** #217: the beep over the speed limit in a profile's aids, written after the signs, only with the signs on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-land")
class ProfileOverspeedSoundTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private lateinit var before: app.mg4dash.car.VehicleState
    private val sent = mutableListOf<Pair<PresetField, Int>>()

    @Before fun clean() {
        before = CarBridge.state.value
        c.getSharedPreferences(Profiles.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        Prefs(c).raw.edit().clear().commit()
        Profiles.list(c)
        app.mg4dash.ui.Toasts.clear()
        ProfileVehicle.sendHook = { f, v -> sent += f to v; CarBridge.testState { s -> s.copy(tsr = if (f == PresetField.SIGNS) v else s.tsr, overSpeedSound = if (f == PresetField.OVERSPEED_SOUND) v else s.overSpeedSound) }; true }
    }

    @After fun unhook() {
        ProfileVehicle.cancel(); ProfileVehicle.sendHook = null; app.mg4dash.ui.Toasts.clear()
        CarBridge.testState { it.copy(tsr = before.tsr, overSpeedSound = before.overSpeedSound) }
    }

    private fun apply(values: Map<PresetField, Int>) {
        val id = Profiles.create(c, "Calme", false).first!!.id
        Profiles.enable(c, id, ProfileCategory.AIDS, true)
        Profiles.saveValues(c, id, ProfileCategory.AIDS, values)
        Profiles.switchTo(c, id, "test")
        idle(30_000)
    }

    @Test fun offeredOnlyWhereMg4ControlHasIt() {
        // As MG4Control's two alerts: SWI132 and SWI133 only
        val gens = Firmware.Gen.values().filter { app.mg4dash.car.DriveSettings.overSpeedSoundOffered(it) }
        assertEquals(listOf(Firmware.Gen.SWI132, Firmware.Gen.SWI133), gens)
        listOf(Firmware.Gen.SWI68, Firmware.Gen.SWI69, Firmware.Gen.SWI131, Firmware.Gen.SWI165).forEach {
            assertFalse("$it", app.mg4dash.car.DriveSettings.overSpeedSoundOffered(it))
        }
    }

    @Test fun alwaysWrittenAfterTheProfileTurnsTheSignsOn() {
        // The car turns the beep back on by itself after the signs: the beep, already off when read, is written anyway
        CarBridge.testState { it.copy(tsr = 0, overSpeedSound = 0) }
        apply(mapOf(PresetField.SIGNS to 1, PresetField.OVERSPEED_SOUND to 0))
        val signs = sent.indexOfFirst { it.first == PresetField.SIGNS }
        val beep = sent.indexOfFirst { it.first == PresetField.OVERSPEED_SOUND }
        assertTrue("signs sent", signs >= 0)
        assertTrue("beep written after the signs", beep > signs)
        assertEquals(0, sent[beep].second)
    }

    @Test fun signsAlreadyOnBeepRightIsLeftAlone() {
        CarBridge.testState { it.copy(tsr = 1, overSpeedSound = 0) }
        apply(mapOf(PresetField.SIGNS to 1, PresetField.OVERSPEED_SOUND to 0))
        assertTrue(sent.none { it.first == PresetField.OVERSPEED_SOUND })
    }

    @Test fun unreadableBeepNeverConfirmsItself() {
        // Firmware without the beep (or unreadable): the reading stays null, a choice shown cannot validate itself
        assertEquals(null, app.mg4dash.car.DriveSettings.read(CarBridge.state.value.copy(overSpeedSound = 1)).overSpeedSound)
    }

    @Test fun offeredRightAfterTheSigns() {
        val aids = PresetField.forCategory(ProfileCategory.AIDS)
        assertEquals(aids.indexOf(PresetField.SIGNS) + 1, aids.indexOf(PresetField.OVERSPEED_SOUND))
        assertEquals(listOf(PresetField.SIGNS), PresetField.OVERSPEED_SOUND.dependencies())
    }

    @Test fun writtenAfterTheSignsAreOn() {
        CarBridge.testState { it.copy(tsr = 0, overSpeedSound = 1) }
        apply(mapOf(PresetField.SIGNS to 1, PresetField.OVERSPEED_SOUND to 0))
        val signs = sent.indexOfFirst { it.first == PresetField.SIGNS }
        val beep = sent.indexOfFirst { it.first == PresetField.OVERSPEED_SOUND }
        assertTrue("signs then beep: $sent", signs in 0 until beep)
        assertEquals(0, CarBridge.state.value.overSpeedSound)
    }

    @Test fun skippedWithTheSignsOff() {
        CarBridge.testState { it.copy(tsr = 1, overSpeedSound = 1) }
        apply(mapOf(PresetField.SIGNS to 0, PresetField.OVERSPEED_SOUND to 0))
        assertFalse("no beep write with the signs off: $sent", sent.any { it.first == PresetField.OVERSPEED_SOUND })
        assertFalse(ProfileVehicle.appliesWith(c, PresetField.OVERSPEED_SOUND, mapOf(PresetField.SIGNS to 0), CarBridge.state.value))
    }
}
