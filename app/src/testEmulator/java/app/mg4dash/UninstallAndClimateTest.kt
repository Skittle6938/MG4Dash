package app.mg4dash

import android.content.pm.ApplicationInfo
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.system.Uninstaller
import app.mg4dash.system.Uninstaller.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Uninstalling from the settings (#111), and Keep climate on's set point and fan (#26), 19/11. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UninstallAndClimateTest {

    private class Fake(val home: Boolean = true, val installed: Set<String>, val failing: Set<String> = emptySet()) : Uninstaller.Ops {
        val log = ArrayList<String>()
        override fun stockHomeBack(): Boolean { log += "home"; return home }
        override fun installed(pkg: String) = pkg in installed
        override fun remove(pkg: String): Boolean { log += "remove $pkg"; return pkg !in failing }
        override fun clearSettings() { log += "settings" }
    }
    private val all = setOf("app.mg4dash.overlay.nofog", "app.mg4dash.overlay.hvacpopup", "app.mg4dash.overlay.volume", "app.mg4dash.web", "app.mg4dash.rescue", "app.mg4dash")

    @Test fun dashRemovesItselfLastAfterSaicHome() {
        val f = Fake(installed = all)
        val r = Uninstaller.uninstallDash(f, "app.mg4dash")
        assertNull(r.failed)
        assertEquals(listOf("home", "remove app.mg4dash.overlay.nofog", "remove app.mg4dash.overlay.hvacpopup", "remove app.mg4dash.overlay.volume", "remove app.mg4dash.web", "settings", "remove app.mg4dash.rescue", "remove app.mg4dash"), f.log)
        assertEquals(listOf(Step.HOME, Step.OVERLAY, Step.OVERLAY, Step.OVERLAY, Step.WEB, Step.SETTINGS, Step.RESCUE, Step.DASH), r.done)
    }

    @Test fun nothingRemovedWithoutSaicHome() {
        val f = Fake(home = false, installed = all)
        val r = Uninstaller.uninstallDash(f, "app.mg4dash")
        assertEquals(Step.HOME, r.failed)
        assertEquals(listOf("home"), f.log)
    }

    @Test fun rescueFailingKeepsDash() {
        // The rescue could not go: MG4Dash stays (otherwise the rescue would react to it going)
        val f = Fake(installed = all, failing = setOf("app.mg4dash.rescue"))
        val r = Uninstaller.uninstallDash(f, "app.mg4dash")
        assertEquals(Step.RESCUE, r.failed)
        assertFalse(f.log.contains("remove app.mg4dash"))
    }

    @Test fun anAddOnFailingStopsBeforeDash() {
        val f = Fake(installed = all, failing = setOf("app.mg4dash.overlay.nofog"))
        assertEquals(Step.OVERLAY, Uninstaller.uninstallDash(f, "app.mg4dash").failed)
        assertFalse(f.log.any { it == "remove app.mg4dash" || it == "remove app.mg4dash.rescue" })
    }

    @Test fun climatePopupOverlayFailingStopsBeforeDash() {
        val f = Fake(installed = all, failing = setOf("app.mg4dash.overlay.hvacpopup"))
        assertEquals(Step.OVERLAY, Uninstaller.uninstallDash(f, "app.mg4dash").failed)
        assertFalse(f.log.any { it == "remove app.mg4dash" || it == "remove app.mg4dash.rescue" })
    }

    @Test fun bridgeRemovalFailingStopsBeforeRescueAndDash() {
        val withBridge = all + "com.saicmotor.radio"
        val f = Fake(installed = withBridge, failing = setOf("com.saicmotor.radio"))
        val r = Uninstaller.uninstallDash(f, "app.mg4dash") { listOf("com.saicmotor.radio") }
        assertEquals(Step.BRIDGE, r.failed)
        assertFalse("Rescue must not be removed if bridge failed", f.log.contains("remove app.mg4dash.rescue"))
        assertFalse("Dash must not be removed if bridge failed", f.log.contains("remove app.mg4dash"))
    }

    @Test fun settingsClearedIncludeTheTrialsAndThePopupDelay() {
        assertTrue("mg4dash_stock_radio_off" in Uninstaller.SETTINGS_KEYS)
        assertFalse("Radio Dash's own", "radiodash_stock_takeover" in Uninstaller.SETTINGS_KEYS)
        assertTrue("mg4dash_popup_delay_ms" in Uninstaller.SETTINGS_KEYS)
    }

    @Test fun radioDashGoesWithItsBridge() {
        val bridge = listOf("com.saicmotor.service.radio", "com.saicmotor.hmi.radio")
        val f = Fake(installed = all)
        assertTrue(Uninstaller.removeApp(f, "com.saicmotor.radio") { bridge })
        assertEquals(bridge.map { "remove $it" } + "remove com.saicmotor.radio", f.log)
        // The bridge refused: Radio Dash stays, the car keeps a radio
        val g = Fake(installed = all, failing = setOf("com.saicmotor.hmi.radio"))
        assertFalse(Uninstaller.removeApp(g, "com.saicmotor.radio") { bridge })
        assertFalse(g.log.any { it == "remove com.saicmotor.radio" })
        // Radio Dash removed its shortcut itself meanwhile: nothing refused, it goes too
        var looks = 0
        val k = Fake(installed = all, failing = setOf("com.saicmotor.hmi.radio"))
        assertTrue(Uninstaller.removeApp(k, "com.saicmotor.radio") { if (looks++ == 0) bridge else emptyList() })
        // Another app never touches the bridge
        val h = Fake(installed = all)
        Uninstaller.removeApp(h, "com.allgo.app.androidauto") { bridge }
        assertEquals(listOf("remove com.allgo.app.androidauto"), h.log)
    }

    @Test fun missingAddOnsSkipped() {
        val f = Fake(installed = setOf("app.mg4dash"))
        val r = Uninstaller.uninstallDash(f, "app.mg4dash")
        assertNull(r.failed)
        assertEquals(listOf("home", "settings", "remove app.mg4dash"), f.log)
    }

    @Test fun radioRemovalByFirmware() {
        // SWI69: an update of the system radio, removed; SWI68: a plain app beside hmi.radio, uninstalled
        assertEquals(Uninstaller.Removal.REVERT_UPDATE, Uninstaller.removalOf(ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))
        assertEquals(Uninstaller.Removal.UNINSTALL, Uninstaller.removalOf(0))
        assertEquals(Uninstaller.Removal.NOTHING, Uninstaller.removalOf(ApplicationInfo.FLAG_SYSTEM))
    }

    @Test fun dataKeptOnlyWhenTheCarsOwnVersionIsNotOlder() {
        // Android 9: an update's data stays unless removing it is a downgrade; a plain uninstall wipes it
        val revert = Uninstaller.Removal.REVERT_UPDATE
        assertTrue("MG4Radio on SWI69, both 2", Uninstaller.keepsData(revert, 2L, 2L))
        assertFalse("MG4Link 2211 over the car's 1", Uninstaller.keepsData(revert, 1L, 2211L))
        assertFalse("car's own version unknown", Uninstaller.keepsData(revert, null, 2L))
        assertFalse("MG4Radio on SWI68, a plain app", Uninstaller.keepsData(Uninstaller.Removal.UNINSTALL, null, 2L))
    }

    @Test fun removedRadioForgotten() {
        // Its version stayed in Settings after the uninstall (car, 19/11)
        val ctx = RuntimeEnvironment.getApplication()
        val p = app.mg4dash.system.Prefs(ctx)
        p.raw.edit().putString("radio_dash_version", "1.6.3").putString("radio_dash_pending", "1.6.3").commit()
        Uninstaller.forget(ctx, "com.allgo.app.androidauto")
        assertEquals("1.6.3", p.raw.getString("radio_dash_version", null))
        Uninstaller.forget(ctx, "com.saicmotor.radio")
        assertNull(p.raw.getString("radio_dash_version", null))
        assertNull(p.raw.getString("radio_dash_pending", null))
    }

    @Test fun uninstallTextSaysWhatBecomesOfTheData() {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE).edit().putBoolean("tutorial_shortcuts_seen", true).commit()
        val act = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val radio = app.mg4dash.ui.UninstallWindow.App("MG4Radio", "x", true, "1.6.3", R.string.un_radio_what, true)
        val link = app.mg4dash.ui.UninstallWindow.App("MG4Link", "y", true, "2.2.7", R.string.un_link_what, false)
        val dash = app.mg4dash.ui.UninstallWindow.App("MG4Dash", "z", true, "1.7.4", R.string.un_dash_what)
        assertTrue(app.mg4dash.ui.UninstallWindow.whatOf(act, radio).endsWith(ctx.getString(R.string.un_data_kept)))
        assertTrue(app.mg4dash.ui.UninstallWindow.whatOf(act, link).endsWith(ctx.getString(R.string.un_data_lost)))
        assertEquals(ctx.getString(R.string.un_dash_what), app.mg4dash.ui.UninstallWindow.whatOf(act, dash))
    }

    @Test fun keepClimateSetPointWithinTheCarsLimits() {
        // LO, the numbers, HI: each slot maps back to itself
        val slots = CarBridge.tempSlots
        for (i in 0 until slots) assertEquals(i, CarBridge.slotOf(CarBridge.tempForSlot(i, slots), slots))
        assertEquals(VehicleState.TEMP_MIN, CarBridge.tempForSlot(0, slots), 0f)
        assertEquals(VehicleState.TEMP_MAX, CarBridge.tempForSlot(slots - 1, slots), 0f)
    }

    @Test fun keepClimateChoiceFromTheMenu() {
        val p = app.mg4dash.system.Prefs(RuntimeEnvironment.getApplication())
        p.climateHoldTemp = 0f
        assertNull("the climate's own", app.mg4dash.climate.ClimateHold.chosenOf(p))
        p.climateHoldTemp = 21f; p.climateHoldFan = 30
        assertEquals(21f to VehicleState.FAN_MAX, app.mg4dash.climate.ClimateHold.chosenOf(p))
    }

    @Test fun keepClimateMenuShowsAndSavesIt() {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE).edit().putBoolean("tutorial_shortcuts_seen", true).commit()
        val act = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get()
        app.mg4dash.climate.ClimateHold.stop("test")
        app.mg4dash.climate.ClimateHoldPanel.show(act)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        fun all(v: android.view.View, out: MutableList<android.view.View> = ArrayList()): List<android.view.View> {
            out += v; if (v is android.view.ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), out); return out }
        val texts = all(act.window.decorView).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
        assertTrue(texts.joinToString(), texts.any { it == ctx.getString(R.string.dm_temp) } && texts.any { it == ctx.getString(R.string.dm_fan) })
        // Prefilled from the climate, saved for the start
        assertTrue(app.mg4dash.system.Prefs(ctx).climateHoldTemp > 0f)
        assertTrue(app.mg4dash.system.Prefs(ctx).climateHoldFan in VehicleState.FAN_MIN..VehicleState.FAN_MAX)
    }

    /** Before the uninstall, MG4Dash's entries leave policy_control: the SAIC bars back over the map app and calls (06/12 review). */
    @Test fun barsGivenBackBeforeTheUninstall() {
        val ctx = RuntimeEnvironment.getApplication()
        val cr = ctx.contentResolver
        app.mg4dash.ui.EmbeddedApp.immersive(ctx, "com.maps")
        val before = android.provider.Settings.Global.getString(cr, "policy_control") ?: ""
        assertTrue("claimed first: $before", before.contains("com.maps"))
        app.mg4dash.ui.EmbeddedApp.releaseAll(ctx)
        val after = android.provider.Settings.Global.getString(cr, "policy_control") ?: ""
        assertFalse("map app released: $after", after.contains("com.maps"))
        assertFalse("MG4Dash released: $after", after.contains(app.mg4dash.system.ImmersivePolicy.MG4DASH))
    }

    /** Once the uninstall started, a return to home claims nothing again; its claims key cleared once released. */
    @Test fun nothingClaimedAgainDuringTheUninstall() {
        val ctx = RuntimeEnvironment.getApplication()
        val cr = ctx.contentResolver
        val key = app.mg4dash.system.ImmersivePolicy.OWNER_KEYS.getValue(app.mg4dash.system.ImmersivePolicy.MG4DASH)
        try {
            app.mg4dash.ui.EmbeddedApp.immersive(ctx, "com.maps")
            assertFalse(android.provider.Settings.Global.getString(cr, key).isNullOrEmpty())
            assertTrue(app.mg4dash.ui.EmbeddedApp.releasedAll(ctx))
            app.mg4dash.ui.EmbeddedApp.refreshImmersive(ctx)
            app.mg4dash.ui.EmbeddedApp.immersive(ctx, "com.maps")
            val after = android.provider.Settings.Global.getString(cr, "policy_control") ?: ""
            assertFalse("nothing claimed again: $after", after.contains("com.maps"))
            Uninstaller.CarOps(ctx).clearSettings()
            assertTrue(android.provider.Settings.Global.getString(cr, key).isNullOrEmpty())
        } finally { app.mg4dash.ui.EmbeddedApp.resetReleaseForTest() }
    }

    @Test fun uninstallClearsMg4DashOwnKeysOnly() {
        for (k in listOf("mg4dash_immersive", "mg4dash_rescue_colors", "mg4dash_shortcuts_strip", "mg4dash_radio_off"))
            assertTrue(k, k in Uninstaller.SETTINGS_KEYS)
        // Read by the other apps once MG4Dash is gone, or shared with MG4Control
        for (k in listOf("mg4dash_theme", "mg4dash_updates_wifi_only", "immersive_managed"))
            assertFalse(k, k in Uninstaller.SETTINGS_KEYS)
    }
}
