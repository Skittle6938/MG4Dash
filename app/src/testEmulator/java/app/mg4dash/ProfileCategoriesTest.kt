package app.mg4dash

import android.content.Context
import android.os.Looper
import app.mg4dash.car.CarBridge
import app.mg4dash.system.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-land")
class ProfileCategoriesTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(c).raw
    private val records get() = c.getSharedPreferences(Profiles.FILE, Context.MODE_PRIVATE)
    private val dash = ProfileCategory.DASHBOARD
    private val drive = ProfileCategory.DRIVING
    private fun create(name: String) = Profiles.create(c, name, false).first!!.id
    private fun go(id: String) = Profiles.switchTo(c, id, "test")
    private fun theme(n: Int) { prefs.edit().putInt("theme_bg", n).commit() }
    private fun theme() = prefs.getInt("theme_bg", 0)
    private fun save(id: String, mode: Int) = Profiles.saveValues(c, id, drive, mapOf(PresetField.MODE to mode))
    private fun mode(id: String) = Profiles.values(c, id, drive)[PresetField.MODE]
    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(1400, TimeUnit.MILLISECONDS)

    @Before fun clean() {
        records.edit().clear().commit()
        prefs.edit().clear().commit()
        Profiles.list(c)
        // CarBridge is shared by every test class of the run: an application left running and the climate state another
        // class left behind (climate off) made the comfort settings depend on the order of the classes
        ProfileVehicle.cancel(); ProfileVehicle.sendHook = null; ProfileVehicle.resendAtReady = null
        CarBridge.testState { it.copy(hvacOn = true, autoOn = false) }
    }

    @Test fun disabledDashboardPreservesItsOwnerAndLiveWidgetEdits() {
        val b = create("B"); val d = create("C")
        theme(2)
        Profiles.enable(c, b, dash, false)
        go(b)
        assertEquals("p1", Profiles.dashboardOwner(c).id)
        theme(3)
        prefs.edit().putString("card_web_url", "local").commit()
        go(d); assertEquals(0, theme())
        go("p1"); assertEquals(3, theme()); assertEquals("local", prefs.getString("card_web_url", null))
        go(b); assertEquals(3, theme())
        Profiles.displayDashboard(c, d)
        assertEquals(b, Profiles.current(c).id)
        assertEquals(d, Profiles.dashboardOwner(c).id)
    }

    @Test fun aSwitchWithoutTheDashboardRebuildsNothing() {
        val b = create("B"); val d = create("C")
        Profiles.enable(c, b, dash, false)
        val before = Profiles.generation(c)
        go(b)
        assertEquals("B without its dashboard: the screens stay", before, Profiles.generation(c))
        assertEquals(b, Profiles.current(c).id)
        go(d)
        assertEquals("C with its dashboard: rebuilt as before", before + 1, Profiles.generation(c))
        go("p1")
        assertEquals(before + 2, Profiles.generation(c))
        go("p1")
        assertEquals("the same profile again: nothing", before + 2, Profiles.generation(c))
        Profiles.displayDashboard(c, d)
        assertEquals("another dashboard opened for editing: rebuilt", before + 3, Profiles.generation(c))
    }

    @Test fun copyIntoVisibleOwnerIsStagedAndSurvivesFurtherSwitches() {
        val b = create("B"); val d = create("C")
        go(b); theme(6); go("p1"); theme(2)
        Profiles.copyCategories(c, b, "p1", setOf(dash))
        assertEquals(2, theme())
        Profiles.enable(c, d, dash, false)
        go(d); assertEquals(2, theme())
        go("p1"); assertEquals(6, theme())
        theme(4)
        go(b); assertEquals(6, theme())
        go("p1"); assertEquals(4, theme())
    }

    @Test fun reapplyLoadsACopiedDashboardEvenOnTheSameProfile() {
        val b = create("B")
        go(b); theme(7); go("p1"); theme(3)
        Profiles.copyCategories(c, b, "p1", setOf(dash))
        assertEquals(3, theme())
        go("p1"); assertEquals(7, theme())
    }

    @Test fun legacyModeAndOnePedalBecomeFixedAndCanBeCleared() {
        records.edit().putString("drive_p1", "2,3,1").putBoolean("drive_on_p1", true).commit()
        assertTrue(Profiles.enabled(c, "p1", drive))
        assertEquals(mapOf(PresetField.MODE to 2, PresetField.REGEN to 6), Profiles.values(c, "p1", drive))
        go(create("B"))
        assertEquals(2, mode("p1"))
        Profiles.saveValues(c, "p1", drive, emptyMap())
        assertTrue(Profiles.values(c, "p1", drive).isEmpty())
    }

    @Test fun latestFixedChoiceWinsAndTheSameProfileCanBeReapplied() {
        val b = create("B")
        Profiles.enable(c, "p1", drive, true); Profiles.enable(c, b, drive, true)
        save("p1", 2); save(b, 4)
        CarBridge.setDriveMode(3)
        go(b); go("p1"); idle()
        assertEquals(2, CarBridge.state.value.driveMode)
        CarBridge.setDriveMode(4)
        assertEquals(2, mode("p1"))
        go("p1"); idle()
        assertEquals(2, CarBridge.state.value.driveMode)
        Profiles.enable(c, b, drive, false)
        go(b); idle(); assertEquals(2, CarBridge.state.value.driveMode)
    }

    @Test fun copyKeepsSwitchesAndDuplicateKeepsNeitherPhoneNorWheelTarget() {
        val b = create("B")
        save("p1", 2); Profiles.enable(c, "p1", drive, true)
        Profiles.setPhone(c, "p1", "AA:BB", true)
        Profiles.copyCategories(c, "p1", b, setOf(drive))
        assertFalse(Profiles.enabled(c, b, drive))
        val clone = Profiles.duplicate(c, "p1", "Clone").first!!
        assertNull(clone.phone); assertTrue(Profiles.enabled(c, clone.id, drive))
        save(clone.id, 4); assertEquals(2, mode(b))
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.DOUBLE, "profile/" + clone.id)
        Profiles.delete(c, clone.id)
        assertNull(WheelShortcuts.action(c, WheelSide.RIGHT, WheelPress.DOUBLE))
        assertNull(records.getString("preset_driving_" + clone.id, null))
    }

    @Test fun usbRestoreKeepsIdentityOwnerBindingsAndIndependentPresets() {
        val b = create("B")
        Profiles.setPhone(c, b, "AA:BB", false)
        theme(9); Profiles.enable(c, b, dash, false); save(b, 2)
        WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.LONG, "profile/$b")
        go(b)
        val archive = JSONObject(SettingsBackup.build(c, SettingsBackup.Options(), "test"))
        records.edit().clear().commit(); prefs.edit().clear().commit()
        assertTrue(SettingsBackup.restore(c, archive))
        assertEquals(b, Profiles.current(c).id)
        assertEquals("AA:BB", Profiles.current(c).phone)
        assertFalse(Profiles.current(c).phoneEnabled)
        assertEquals("p1", Profiles.dashboardOwner(c).id)
        assertEquals(9, theme()); assertEquals(2, mode(b))
        assertFalse(Profiles.enabled(c, b, dash))
        assertEquals("profile/$b", WheelShortcuts.action(c, WheelSide.LEFT, WheelPress.LONG))
    }

    @Test fun olderPhoneAssociationsStayActiveUntilPausedAndRenamingKeepsTheirState() {
        records.edit().putString("list", """[{"id":"p1","name":"A","phone":"AA:01"},{"id":"p2","name":"B","phone":""},{"id":"p3","name":"C"}]""").commit()
        assertEquals(listOf(true, false, false), Profiles.list(c).map { it.phoneEnabled })
        Profiles.setPhone(c, "p1", "AA:01", false)
        assertNull(Profiles.rename(c, "p1", "Hiver"))
        assertEquals("AA:01", Profiles.current(c).phone)
        assertNull(PhoneProfile.choose(Profiles.list(c), "p2", listOf("AA:01"), manual = false, decided = false))
        Profiles.setPhone(c, "p2", "AA:01", true)
        assertEquals("p2", PhoneProfile.choose(Profiles.list(c), "p3", listOf("aa:01"), manual = false, decided = false))
        Profiles.setPhone(c, "p2", null, true)
        assertFalse(Profiles.list(c)[1].phoneEnabled)
    }

    @Test fun optionalAidSettingsRespectTheirFirmwareRangesAndParentModes() {
        val lane = PresetField.LANE_SENSITIVITY
        val collision = PresetField.FCW_SENSITIVITY
        val fatigue = PresetField.DROWSINESS_SENSITIVITY
        val sound = PresetField.LANE_SOUND
        val vibration = PresetField.LANE_VIBRATION
        val aids = ProfileCategory.AIDS
        val s = app.mg4dash.car.VehicleState(lasMode = 3, fcwState = 2, udw = 1,
            assist = mapOf(lane.assist!! to 1, collision.assist!! to 2, fatigue.assist!! to 3, sound.assist!! to 0))
        for (f in listOf(lane, collision, fatigue)) {
            assertTrue(f.accepts(1)); assertTrue(f.accepts(3)); assertFalse(f.accepts(0)); assertFalse(f.accepts(4))
            assertTrue(f.permitted(c, s, 2))
            assertFalse(f.permitted(c, s.copy(lasMode = 1, fcwState = 1, udw = 0), 2))
            assertNull(f.read(s.copy(assist = emptyMap())))
            assertEquals(1, f.dependencies().size)
        }
        for (gen in Firmware.Gen.values()) {
            assertEquals(gen != Firmware.Gen.UNKNOWN, lane.assist.supported(gen))
            assertTrue(sound.assist.supported(gen))
            assertTrue(vibration.assist!!.supported(gen))
        }
        for (present in listOf(emptyList(), listOf(sound), listOf(vibration), listOf(sound, vibration))) {
            val state = s.copy(assist = present.associate { it.assist!! to 0 })
            assertEquals(sound in present, sound.availableIn(state))
            assertEquals(vibration in present, vibration.availableIn(state))
        }
        assertEquals(1, lane.read(s)); assertEquals(2, collision.read(s)); assertEquals(3, fatigue.read(s))
        assertEquals(0, sound.read(s)); assertNull(vibration.read(s))
        assertTrue(Profiles.values(c, "p1", aids).isEmpty())
        Profiles.saveValues(c, "p1", aids, mapOf(lane to 2, fatigue to 3, collision to 4))
        val b = create("B")
        Profiles.copyCategories(c, "p1", b, setOf(aids))
        assertEquals(mapOf(lane to 2, fatigue to 3), Profiles.values(c, b, aids))
        assertFalse(Profiles.enabled(c, b, aids))
    }

    @Test fun applyingAnAidPresetEnablesItsParentBeforeSettingOnlyTheSelectedSensitivity() {
        val lane = PresetField.LANE_SENSITIVITY
        val collision = PresetField.FCW_SENSITIVITY
        CarBridge.setLaneMode(1)
        CarBridge.setAssist(lane.assist!!, 1)
        CarBridge.setAssist(collision.assist!!, 3)
        Profiles.enable(c, "p1", ProfileCategory.AIDS, true)
        Profiles.saveValues(c, "p1", ProfileCategory.AIDS, mapOf(PresetField.LANE to 3, lane to 2))
        go("p1"); shadowOf(Looper.getMainLooper()).idleFor(4, TimeUnit.SECONDS)
        assertEquals(3, CarBridge.state.value.lasMode)
        assertEquals(2, lane.read(CarBridge.state.value))
        assertEquals(3, collision.read(CarBridge.state.value))
        CarBridge.setLaneMode(1)
        Profiles.saveValues(c, "p1", ProfileCategory.AIDS, mapOf(lane to 1))
        go("p1"); idle()
        assertEquals(2, lane.read(CarBridge.state.value))
        assertEquals(1, CarBridge.state.value.lasMode)
    }

    @Test fun comfortPreservesUnknownsAndRespectsClimateAndCustomModeDependencies() {
        val s = app.mg4dash.car.VehicleState(hvacOn = false, autoOn = true, driveMode = 3)
        assertNull(PresetField.FCW.read(s))
        assertEquals(0, PresetField.FCW.read(s.copy(fcwState = 1)))
        assertNull(PresetField.FCW.read(s.copy(fcwState = 2)))
        assertFalse(PresetField.FAN.permitted(c, s, 5))
        assertFalse(PresetField.FAN.permitted(c, s.copy(hvacOn = true), 5))
        assertTrue(PresetField.FAN.permitted(c, s.copy(hvacOn = true, autoOn = false), 5))
        assertFalse(PresetField.STEERING.permitted(c, s, 1))
        assertTrue(PresetField.STEERING.permitted(c, s.copy(driveMode = 7), 1))
    }

    @Test fun allFourCategoriesApplyAidsThenDrivingThenDashboardThenComfort() {
        val id = create("Hiver")
        theme(9)
        for (category in ProfileCategory.values()) Profiles.enable(c, id, category, true)
        Profiles.saveValues(c, id, ProfileCategory.AIDS, mapOf(PresetField.LANE to 3))
        save(id, 2)
        Profiles.saveValues(c, id, ProfileCategory.COMFORT, mapOf(PresetField.AUTO_VOLUME to 2))
        CarBridge.setLaneMode(1); CarBridge.setDriveMode(3); CarBridge.setAutoAirVolume(1)
        var dashboardChanges = 0
        Profiles.switchTo(c, id, "test") {
            dashboardChanges++
            assertEquals(id, Profiles.dashboardOwner(c).id)
            assertEquals(3, CarBridge.state.value.lasMode)
            assertEquals(2, CarBridge.state.value.driveMode)
            assertEquals(1, CarBridge.state.value.autoAirVolume)
        }
        assertEquals(id, Profiles.current(c).id)
        val main = shadowOf(Looper.getMainLooper())
        main.idle()
        assertEquals(3, CarBridge.state.value.lasMode)
        assertEquals(3, CarBridge.state.value.driveMode)
        assertEquals(9, theme())
        main.idleFor(800, TimeUnit.MILLISECONDS)
        assertEquals(2, CarBridge.state.value.driveMode)
        // Written one after the other (28/11): the layout follows as soon as aids and driving are sent
        assertEquals(id, Profiles.dashboardOwner(c).id)
        main.idleFor(4, TimeUnit.SECONDS)
        assertEquals(1, dashboardChanges)
        assertEquals(0, theme()); assertEquals(2, CarBridge.state.value.autoAirVolume)
        assertFalse(records.contains("switching"))
    }

    @Test fun anAsleepAidDoesNotBlockTheDashboardOrComfortAndCanStillWakeLater() {
        val id = create("Hiver")
        CarBridge.setLaneMode(0) // no valid reading yet
        CarBridge.setAutoAirVolume(1)
        Profiles.enable(c, id, ProfileCategory.AIDS, true)
        Profiles.saveValues(c, id, ProfileCategory.AIDS, mapOf(PresetField.LANE to 3))
        Profiles.enable(c, id, ProfileCategory.COMFORT, true)
        Profiles.saveValues(c, id, ProfileCategory.COMFORT, mapOf(PresetField.AUTO_VOLUME to 2))
        go(id)
        val main = shadowOf(Looper.getMainLooper())
        main.idleFor(2500, TimeUnit.MILLISECONDS)
        // The asleep aid waits; the layout and comfort do not (28/11)
        assertEquals(id, Profiles.dashboardOwner(c).id)
        main.idleFor(1, TimeUnit.SECONDS)
        assertEquals(id, Profiles.dashboardOwner(c).id)
        assertEquals(2, CarBridge.state.value.autoAirVolume)
        CarBridge.setLaneMode(2)
        main.idleFor(4, TimeUnit.SECONDS)
        assertEquals(3, CarBridge.state.value.lasMode)
    }

    @Test fun aNewSelectionCancelsThePreviousDashboardAndComfort() {
        val first = create("A")
        val second = create("B")
        CarBridge.setDriveMode(3); CarBridge.setAutoAirVolume(1)
        Profiles.enable(c, first, drive, true); save(first, 2)
        Profiles.enable(c, first, ProfileCategory.COMFORT, true)
        Profiles.saveValues(c, first, ProfileCategory.COMFORT, mapOf(PresetField.AUTO_VOLUME to 2))
        var previousShown = false
        Profiles.switchTo(c, first, "test") { previousShown = true }
        go(second)
        shadowOf(Looper.getMainLooper()).idleFor(8, TimeUnit.SECONDS)
        assertFalse(previousShown); assertEquals(second, Profiles.dashboardOwner(c).id)
        assertEquals(3, CarBridge.state.value.driveMode)
        assertEquals(1, CarBridge.state.value.autoAirVolume)
        assertFalse(records.contains("switching"))
    }

    @Test fun aRestartDuringThePriorityPhaseFinishesOnlyTheRequestedLayout() {
        val id = create("Hiver")
        CarBridge.setDriveMode(3)
        Profiles.enable(c, id, drive, true); save(id, 2)
        go(id)
        assertEquals("p1", Profiles.dashboardOwner(c).id)
        ProfileVehicle.cancel() // no queued work remains in a fresh process
        assertTrue(Profiles.resume(c))
        idle()
        assertEquals(id, Profiles.dashboardOwner(c).id)
        assertEquals(3, CarBridge.state.value.driveMode)
        assertFalse(Profiles.resume(c))
    }

    @Test fun cancelledActivationCannotIssueAQueuedCommand() {
        CarBridge.setDriveMode(3)
        Profiles.enable(c, "p1", drive, true); save("p1", 2)
        go("p1")
        ProfileVehicle.cancel(); idle()
        assertEquals(3, CarBridge.state.value.driveMode)
    }

    @Test fun interruptedSwitchWithDashboardDisabledKeepsTheVisibleLayout() {
        val b = create("B")
        theme(8); Profiles.enable(c, b, dash, false)
        records.edit().putString("switching", "p1>$b").commit()
        assertTrue(Profiles.resume(c)); assertEquals(b, Profiles.current(c).id)
        assertEquals("p1", Profiles.dashboardOwner(c).id); assertEquals(8, theme())
        assertFalse(Profiles.resume(c))
    }
}
