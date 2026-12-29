package app.mg4dash

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.*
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
@Config(sdk = [28])
class WheelShortcutsTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val seen = mutableListOf<WheelPress>()
    private fun keys(double: Boolean) = StarGestures(Handler(Looper.getMainLooper()), { double }, seen::add)
    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun tap(k: StarGestures) { k.event(true, false); k.event(false, false) }

    @Before fun clearBindings() {
        WheelSide.values().forEach { WheelShortcuts.clear(c, it) }
    }

    @Test fun stockAndMG4ControlAliasesAcrossFamilies() {
        for (gen in Firmware.Gen.values()) {
            assertEquals(WheelSide.LEFT, WheelShortcuts.side(17, gen))
            listOf(18, 286).forEach { assertEquals(WheelSide.RIGHT, WheelShortcuts.side(it, gen)) }
            assertEquals(if (Firmware.familyOf(gen) == Firmware.Family.A9) WheelSide.LEFT else null, WheelShortcuts.side(5, gen))
            listOf(88, 288, 301).forEach { assertNull(WheelShortcuts.side(it, gen)) }
        }
        for (name in listOf("android.intent.extra.hardkey.keycode", "keycode", "keyCode"))
            assertEquals(286, StarKey.code(Intent().putExtra(name, 286)))
    }

    @Test fun shortIsImmediateUnlessThereIsADoubleBinding() {
        tap(keys(false)); assertEquals(listOf(WheelPress.SHORT), seen); seen.clear()
        val k = keys(true); tap(k); advance(299); assertTrue(seen.isEmpty())
        advance(1); assertEquals(listOf(WheelPress.SHORT), seen)
    }

    @Test fun eachStarGestureKeepsItsOwnHomeAssistantEntityAndFriendlyName() {
        for (side in WheelSide.values()) for (press in WheelPress.values()) {
            val action = Shortcuts.Slot.Ha("script.${side.name.lowercase()}_${press.name.lowercase()}", "Maison | ${press.name}")
            WheelShortcuts.set(c, side, press, action.encode())
        }
        for (side in WheelSide.values()) for (press in WheelPress.values()) {
            val value = WheelShortcuts.action(c, side, press)
            val action = Shortcuts.Slot.Ha.decode(value)!!
            assertEquals("script.${side.name.lowercase()}_${press.name.lowercase()}", action.entityId)
            assertEquals("Home Assistant · Maison | ${press.name}", WheelShortcuts.label(c, value))
            Shortcuts.set(Prefs(c), 0, action)
            assertEquals(action, Shortcuts.get(Prefs(c), 0))
        }
        assertNull(Shortcuts.Slot.Ha.decode("ha|"))
        assertNull(Shortcuts.Slot.Ha.decode("page/HOME"))
    }

    @Test fun twoTapsAreOneDoubleAndHeldRepeatsNeverProduceShort() {
        val k = keys(true)
        tap(k); advance(180); tap(k); advance(600)
        assertEquals(listOf(WheelPress.DOUBLE), seen); seen.clear()
        k.event(true, false); advance(500)
        k.event(true, true); k.event(true, true); k.event(false, true); k.event(false, false); advance(500)
        assertEquals(listOf(WheelPress.LONG), seen)
    }

    @Test fun nativeLongOnReleaseAndIndependentStars() {
        val left = keys(true); val right = keys(false)
        left.event(false, true); tap(left); right.event(true, false); right.event(false, true)
        assertEquals(listOf(WheelPress.LONG), seen)
        advance(300); assertEquals(listOf(WheelPress.LONG, WheelPress.SHORT), seen)
    }

    @Test fun learnedAndroidStarConsumesOnlyThatDeviceAndReturnsToStockWhenCleared() {
        val filter = org.robolectric.Robolectric.buildService(WheelKeyFilter::class.java).create().get()
        val target = Profiles.create(c, "Driver", false).first!!
        val side = WheelSide.RIGHT
        // Learnt by an earlier version
        c.getSharedPreferences("mg4_wheel_hardware", Context.MODE_PRIVATE).edit().putString("input_${Firmware.gen}_${side.name}", "wheel/240/31").commit()
        fun key(token: String, down: Boolean) = filter.physicalKey(token, down, 0, false)
        assertFalse(key("wheel/240/31", true))
        WheelShortcuts.set(c, side, WheelPress.SHORT, "profile/" + target.id)
        assertFalse(key("keyboard/240/31", true))
        assertTrue(key("wheel/240/31", true)); assertTrue(key("wheel/240/31", false))
        assertEquals(target.id, Profiles.current(c).id)
        WheelShortcuts.clear(c, side)
        assertFalse(key("wheel/240/31", true))
        WheelShortcuts.set(c, side, WheelPress.SHORT, "profile/" + target.id)
        assertTrue("kept: it cannot be learnt again", key("wheel/240/31", true)); assertTrue(key("wheel/240/31", false))
    }

    /** "None" picked on the short press: -1 asked once, then nothing at the starts; never set or maintenance: nothing. */
    @Test fun noneWrittenOnceWhenPicked() {
        val asked = mutableListOf<Pair<WheelSide, Int>>()
        WheelNative.writtenOnce = { s, v -> asked += s to v }
        try {
            WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.SHORT, null)
            assertEquals(listOf(WheelSide.LEFT to -1), asked)
            // The next start: the short press reads null, nothing written
            assertEquals(null, WheelNative.desired(WheelShortcuts.action(c, WheelSide.LEFT, WheelPress.SHORT), valet = false))
            // Long and double presses: nothing asked
            WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.LONG, null)
            WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.DOUBLE, null)
            assertEquals(1, asked.size)
            // Not an action: nothing run, nothing caught
            assertFalse(WheelShortcuts.assigned(c, WheelSide.LEFT))
            assertFalse(WheelShortcuts.runs(null, false))
            // Maintenance: silent
            app.mg4dash.system.Prefs(c).valetMode = true
            WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, null)
            assertEquals(1, asked.size)
        } finally { WheelNative.writtenOnce = null; app.mg4dash.system.Prefs(c).valetMode = false }
    }

    /** The short press the star's only one: at the press itself, once, whatever comes until its release (#255). */
    @Test fun atThePressWhenAsked() {
        val k = StarGestures(Handler(Looper.getMainLooper()), { false }, { seen += it }, atPress = { true })
        k.event(true, false); assertEquals(listOf(WheelPress.SHORT), seen)
        k.event(true, false); advance(600); k.event(true, true); k.event(false, false); advance(600)
        assertEquals(listOf(WheelPress.SHORT), seen)
        k.event(true, false); k.event(false, false)
        assertEquals(listOf(WheelPress.SHORT, WheelPress.SHORT), seen)
    }

    /** "No function" in each firmware's own value: -1 on the A9 family, 1 on the older ones (their service refuses -1), nothing written elsewhere. */
    @Test fun noFunctionByFirmware() {
        for (gen in Firmware.Gen.values()) {
            val none = when (gen) {
                Firmware.Gen.SWI69, Firmware.Gen.SWI131, Firmware.Gen.SWI132, Firmware.Gen.SWI173, Firmware.Gen.SWI86 -> -1
                Firmware.Gen.SWI68, Firmware.Gen.SWI133, Firmware.Gen.SWI165, Firmware.Gen.DBI68 -> 1
                else -> null
            }
            assertEquals("$gen", none, WheelNative.carValue(WheelNative.NONE, gen))
            assertEquals("$gen, climate", 0, WheelNative.carValue(WheelNative.CLIMATE_POPUP, gen))
        }
    }

    /** The car's "*" function follows the short press only (30/11): the car's pop-up 0, MG4Dash's own or another action -1, nothing: left alone. */
    @Test fun carFunctionFollowsTheShortPress() {
        assertEquals(0, WheelNative.desired(WheelShortcuts.HVAC_POPUP, valet = false))
        assertEquals("MG4Dash opens it itself (#255)", -1, WheelNative.desired(WheelShortcuts.HVAC_POPUP, valet = false, own = true))
        assertEquals(-1, WheelNative.desired("page/CLIMATE", valet = false))
        assertEquals(-1, WheelNative.desired("profile/p2", valet = false))
        assertTrue("-1 kept in one byte", WheelNative.same(255, -1))
        assertTrue(WheelNative.same(0, 0))
        assertFalse(WheelNative.same(7, -1))
        assertFalse("unreadable", WheelNative.same(null, -1))
        assertEquals("nothing on the short press", null, WheelNative.desired(null, valet = false))
        assertEquals("valet mode", null, WheelNative.desired(WheelShortcuts.HVAC_POPUP, valet = true))
        assertTrue("every firmware: the same setting", WheelShortcuts.popupOffered(WheelPress.SHORT))
        assertFalse("long press", WheelShortcuts.popupOffered(WheelPress.LONG))
        assertFalse("double press", WheelShortcuts.popupOffered(WheelPress.DOUBLE))
        assertFalse("nothing known yet: no line to set it by hand", WheelNative.manual(WheelSide.LEFT))
    }

    /** The pop-up runs nothing in MG4Dash; while it is shown, pages are ignored, profiles and commands still run. */
    @Test fun whatRunsWhileThePopupIsShown() {
        assertFalse(WheelShortcuts.runs(WheelShortcuts.HVAC_POPUP, popupShown = false))
        assertTrue(WheelShortcuts.runs("page/ENERGY", popupShown = false))
        assertFalse(WheelShortcuts.runs("page/ENERGY", popupShown = true))
        assertTrue(WheelShortcuts.runs("profile/p2", popupShown = true))
        assertTrue(WheelShortcuts.runs(WheelShortcuts.CLOSE, popupShown = true))
        assertTrue(WheelShortcuts.runs("ha|switch.x|Light", popupShown = true))
        assertFalse(WheelShortcuts.runs(null, popupShown = false))
        // Heating (#162): commands, they run with the pop-up shown
        for (t in listOf(WheelShortcuts.SEAT_HEAT_L, WheelShortcuts.SEAT_HEAT_R, WheelShortcuts.WHEEL_HEAT))
            assertTrue(t, WheelShortcuts.runs(t, popupShown = true))
    }

    /** The three heating actions (#162) are named as the home's buttons; an unknown target stays "None". */
    /** #207: the Android Auto star runs the bar's button through its relay, with its name, never over the climate pop-up. */
    @Test fun androidAutoStarIsAToggle() {
        val packages = WheelShortcuts.projectionPackages(c)
        assertTrue(Apps.ANDROID_AUTO.packageName in packages)
        // In front: back home; anything else in front (MG4Dash, the radio, nothing known): open it
        assertTrue(WheelShortcuts.projectionInFront(Apps.ANDROID_AUTO.packageName, packages))
        assertTrue(WheelShortcuts.projectionInFront(Apps.CARPLAY.packageName, packages))
        assertFalse(WheelShortcuts.projectionInFront(c.packageName, packages))
        assertFalse(WheelShortcuts.projectionInFront(null, packages))
        // The app chosen for the bar's button counts too
        Prefs(c).dockAaTarget = "com.example.aa/.Main"
        assertTrue(WheelShortcuts.projectionInFront("com.example.aa", WheelShortcuts.projectionPackages(c)))
        Prefs(c).dockAaTarget = null
    }

    @Test fun openAndroidAutoFromAStar() {
        assertEquals(c.getString(R.string.wh_projection), WheelShortcuts.label(c, WheelShortcuts.PROJECTION))
        assertTrue(WheelShortcuts.runs(WheelShortcuts.PROJECTION, popupShown = false))
        assertFalse(WheelShortcuts.runs(WheelShortcuts.PROJECTION, popupShown = true))
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.LONG, WheelShortcuts.PROJECTION)
        assertEquals(WheelShortcuts.PROJECTION, WheelShortcuts.action(c, WheelSide.RIGHT, WheelPress.LONG))
        WheelShortcuts.report(c, WheelSide.RIGHT, down = true, long = false)
        WheelShortcuts.report(c, WheelSide.RIGHT, down = true, long = true)
        WheelShortcuts.report(c, WheelSide.RIGHT, down = false, long = false)
        advance(1000)
        val started = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(app.mg4dash.ui.OpenProjectionActivity::class.java.name, started?.component?.className)
        assertFalse("the button's own choice, not the edge swipe's direct opening",
            started!!.getBooleanExtra(app.mg4dash.ui.OpenProjectionActivity.EXTRA_DIRECT, false))
    }

    @Test fun heatingActionsHaveTheirNames() {
        val c = RuntimeEnvironment.getApplication()
        assertEquals(c.getString(R.string.pf_seat_left), WheelShortcuts.label(c, WheelShortcuts.SEAT_HEAT_L))
        assertEquals(c.getString(R.string.pf_seat_right), WheelShortcuts.label(c, WheelShortcuts.SEAT_HEAT_R))
        assertEquals(c.getString(R.string.sc_wheel_heat), WheelShortcuts.label(c, WheelShortcuts.WHEEL_HEAT))
        assertEquals(c.getString(R.string.wh_none), WheelShortcuts.label(c, "heat/other"))
    }

    @Test fun clearingPendingPressNeverExecutesVehicleActions() {
        val b = Profiles.create(c, "Other", false).first!!
        WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.SHORT, "profile/" + b.id)
        WheelShortcuts.report(c, WheelSide.LEFT, true, false); WheelShortcuts.report(c, WheelSide.LEFT, false, false)
        assertEquals(b.id, Profiles.current(c).id)
        val k = keys(true); tap(k); k.reset(); advance(800); assertTrue(seen.isEmpty())
    }

    /** Maintenance mode (06/12: "leave it silent"): no star written at all; leaving it, the driver's choice again. */
    @Test fun noStarWrittenInMaintenance() {
        for (target in listOf(WheelShortcuts.HVAC_POPUP, "page/CLIMATE", "profile/p2", null))
            for (own in listOf(false, true)) assertEquals("maintenance: $target", null, WheelNative.desired(target, valet = true, own = own))
        assertEquals(0, WheelNative.desired(WheelShortcuts.HVAC_POPUP, valet = false))
        assertEquals(-1, WheelNative.desired("page/CLIMATE", valet = false))
    }

    /** The keys the accessibility service learnt survive the stars' sync and a restart; only the old originals go (06/12). */
    @Test fun learntKeysSurviveTheSync() {
        val sp = c.getSharedPreferences("mg4_wheel_hardware", Context.MODE_PRIVATE)
        sp.edit().clear().putString("input_SWI69_RIGHT", "300").putInt("original_SWI69_RIGHT", 2).commit()
        WheelNative.forgetOriginals(sp)
        assertEquals("300", sp.getString("input_SWI69_RIGHT", null))
        assertFalse(sp.contains("original_SWI69_RIGHT"))
        // Later passes (each sync, each start) never touch the file again
        sp.edit().putString("input_SWI69_LEFT", "299").commit()
        WheelNative.forgetOriginals(sp)
        assertEquals("299", sp.getString("input_SWI69_LEFT", null))
        assertEquals("300", sp.getString("input_SWI69_RIGHT", null))
    }

    @Test fun appShortcutEncodesLabelsRunsAndTogglesBackHome() {
        val cn = android.content.ComponentName("com.example.cam360", "com.example.cam360.MainActivity")
        val target = WheelShortcuts.appTarget(cn)
        assertEquals("app/com.example.cam360/com.example.cam360.MainActivity", target)
        assertEquals(cn, WheelShortcuts.appComponent(target))
        assertNull(WheelShortcuts.appComponent("page/HOME"))
        assertNull(WheelShortcuts.appComponent("app/"))
        assertNull(WheelShortcuts.appComponent("app/invalid"))
        assertNull(WheelShortcuts.appComponent(null))
        assertTrue(WheelShortcuts.label(c, target).isNotBlank())
        assertTrue(WheelShortcuts.runs(target, popupShown = false))
        assertFalse(WheelShortcuts.runs(target, popupShown = true))

        val prev = WheelShortcuts.topApp
        try {
            WheelShortcuts.topApp = { null }
            WheelShortcuts.run(c, target)
            val open = shadowOf(c as android.app.Application).nextStartedActivity
            assertNotNull(open)
            assertEquals(Intent.ACTION_MAIN, open.action)
            assertTrue(open.hasCategory(Intent.CATEGORY_LAUNCHER))
            assertEquals(cn, open.component)
            assertTrue(open.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)

            WheelShortcuts.topApp = { cn.packageName }
            WheelShortcuts.run(c, target)
            val back = shadowOf(c as android.app.Application).nextStartedActivity
            assertNotNull(back)
            assertEquals(Intent.ACTION_MAIN, back.action)
            assertTrue(back.hasCategory(Intent.CATEGORY_HOME))
        } finally {
            WheelShortcuts.topApp = prev
        }
    }

    @Test fun profileNextCyclesWrapsAndSurvivesForgetAndSingleProfile() {
        assertEquals(c.getString(R.string.wh_profile_next), WheelShortcuts.label(c, WheelShortcuts.PROFILE_NEXT))
        assertTrue(WheelShortcuts.runs(WheelShortcuts.PROFILE_NEXT, popupShown = true))

        // Single profile: no crash, keeps current active
        val only = Profiles.current(c)
        WheelShortcuts.run(c, WheelShortcuts.PROFILE_NEXT)
        assertEquals(only.id, Profiles.current(c).id)

        // Three profiles: cycles A -> B -> C -> A
        val b = Profiles.create(c, "Driver B", false).first!!
        val p3 = Profiles.create(c, "Driver C", false).first!!
        assertEquals(only.id, Profiles.current(c).id)
        WheelShortcuts.run(c, WheelShortcuts.PROFILE_NEXT)
        assertEquals(b.id, Profiles.current(c).id)
        WheelShortcuts.run(c, WheelShortcuts.PROFILE_NEXT)
        assertEquals(p3.id, Profiles.current(c).id)
        WheelShortcuts.run(c, WheelShortcuts.PROFILE_NEXT)
        assertEquals(only.id, Profiles.current(c).id)

        // forgetProfile must NOT clear a star bound to PROFILE_NEXT
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, WheelShortcuts.PROFILE_NEXT)
        WheelShortcuts.forgetProfile(c, b.id)
        assertEquals(WheelShortcuts.PROFILE_NEXT, WheelShortcuts.action(c, WheelSide.RIGHT, WheelPress.SHORT))
    }
}
