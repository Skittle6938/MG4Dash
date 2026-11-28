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
        Profiles.update(c, "p1", "Main", "AA:BB")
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
        theme(9); Profiles.enable(c, b, dash, false); save(b, 2)
        WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.LONG, "profile/$b")
        go(b)
        val archive = JSONObject(SettingsBackup.build(c, SettingsBackup.Options(), "test"))
        records.edit().clear().commit(); prefs.edit().clear().commit()
        assertTrue(SettingsBackup.restore(c, archive))
        assertEquals(b, Profiles.current(c).id)
        assertEquals("p1", Profiles.dashboardOwner(c).id)
        assertEquals(9, theme()); assertEquals(2, mode(b))
        assertFalse(Profiles.enabled(c, b, dash))
        assertEquals("profile/$b", WheelShortcuts.action(c, WheelSide.LEFT, WheelPress.LONG))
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
