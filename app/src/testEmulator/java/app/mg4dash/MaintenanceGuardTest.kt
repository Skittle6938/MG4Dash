package app.mg4dash

import android.content.Context
import android.provider.Settings
import app.mg4dash.brightness.SmartBrightness
import app.mg4dash.climate.AcCycle
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.HvacPopupOverlay
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import app.mg4dash.system.StorageCleaner
import app.mg4dash.ui.EmbeddedApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Maintenance mode (06/12): MG4Dash acts on nothing and records nothing; everything comes back after it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MaintenanceGuardTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private fun maintenance(on: Boolean) { Prefs(ctx).valetMode = on }

    @Before fun clean() { ctx.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit().clear().commit() }
    @After fun reset() { Log.quiet = false; maintenance(false); SmartBrightness.resumeForTest() }

    @Test fun theGuardFollowsMaintenanceMode() {
        assertFalse(Maintenance.blocks(ctx, "test"))
        maintenance(true)
        assertTrue(Maintenance.blocks(ctx, "test"))
    }

    @Test fun storageCleanerOnlyOutOfMaintenance() {
        maintenance(true)
        StorageCleaner.runIfDue(ctx, "start")
        assertFalse(Prefs(ctx).raw.contains("storage_clean_at"))
        maintenance(false)
        StorageCleaner.runIfDue(ctx, "start")
        assertTrue(Prefs(ctx).raw.contains("storage_clean_at"))
    }

    @Test fun intermittentAcNotTouchedInMaintenance() {
        val p = Prefs(ctx)
        p.acCycleOn = true; p.acCycleResume = false
        maintenance(true)
        AcCycle.resume(ctx)
        assertTrue("left as it was", p.acCycleOn)
        maintenance(false)
        AcCycle.resume(ctx)
        assertFalse("acted on out of maintenance", p.acCycleOn)
    }

    @Test fun climatePopupOverlayOffInMaintenance() {
        assertTrue(HvacPopupOverlay.wanted(fits = true, maintenance = false))
        assertFalse(HvacPopupOverlay.wanted(fits = true, maintenance = true))
        assertFalse(HvacPopupOverlay.wanted(fits = false, maintenance = false))
    }

    @Test fun noBarsClaimedInMaintenance() {
        for (f in app.mg4dash.system.Firmware.Family.values()) {
            assertTrue(EmbeddedApp.claimsNow(false, "app.mg4dash", true, "com.maps", true, f).isNotEmpty())
            assertTrue(EmbeddedApp.claimsNow(true, "app.mg4dash", true, "com.maps", true, f).isEmpty())
        }
    }

    @Test fun carsAutomaticBrightnessBackInMaintenance() {
        val cr = ctx.contentResolver
        Settings.System.putInt(cr, "screen_brightness_mode", 0)
        SmartBrightness.releaseForMaintenance(ctx)
        assertEquals(1, Settings.System.getInt(cr, "screen_brightness_mode"))
        // Smart brightness off: the car's mode is the driver's, left as it is
        Prefs(ctx).raw.edit().putBoolean(SmartBrightness.KEY_ON, false).commit()
        Settings.System.putInt(cr, "screen_brightness_mode", 0)
        SmartBrightness.releaseForMaintenance(ctx)
        assertEquals(0, Settings.System.getInt(cr, "screen_brightness_mode"))
    }

    @Test fun smartBrightnessWritesNothingOnceInMaintenance() {
        val cr = ctx.contentResolver
        Settings.System.putInt(cr, "screen_brightness_mode", 1)
        Settings.System.putInt(cr, "screen_brightness", 100)
        SmartBrightness.releaseForMaintenance(ctx)
        // A ramp asked after the release (a late tick): neither the mode nor the level touched
        SmartBrightness.ramp(ctx, 100, 200, 300)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        Thread.sleep(600)
        assertEquals(1, Settings.System.getInt(cr, "screen_brightness_mode"))
        assertEquals(100, Settings.System.getInt(cr, "screen_brightness"))
        // Maintenance flag alone (no release yet) stops it too
        SmartBrightness.resumeForTest()
        maintenance(true)
        SmartBrightness.ramp(ctx, 100, 200, 300)
        assertEquals(1, Settings.System.getInt(cr, "screen_brightness_mode"))
    }

    @Test fun nothingButErrorsLoggedInMaintenance() {
        Log.quiet = true
        Log.i("Test", "quiet info line")
        Log.w("Test", "quiet warning line")
        Log.e("Test", "quiet error line")
        Log.quiet = false
        Log.i("Test", "loud info line")
        val lines = Log.snapshot().joinToString("\n")
        assertFalse(lines.contains("quiet info line"))
        assertFalse(lines.contains("quiet warning line"))
        assertTrue(lines.contains("quiet error line"))
        assertTrue(lines.contains("loud info line"))
    }

    @Test fun enteringMaintenanceUndoesWhatMg4DashChanged() {
        val names = HomeSwitcher.maintenanceSteps(ctx, false).map { it.first }
        for (n in listOf("profile vehicle", "wheel stars", "radio dash", "saic log", "climate popup overlay", "abrp", "bars", "brightness"))
            assertTrue("$n undone on entering maintenance", n in names)
    }

    @Test fun saicHomeBackEvenWhenAStepFails() {
        // A damaged profile makes a step throw: SAIC home is already back before the steps run
        HomeSwitcher.afterStockHome(ctx, true, listOf("profiles" to { throw IllegalStateException("damaged profile") }))
        assertTrue(HomeSwitcher.switchToStock(ctx, auto = true))
        assertTrue(Maintenance.on(ctx))
    }

    /** A start in maintenance mode: the way out, the rescue app and the undoing only; nothing that acts or records. */
    @Test fun maintenanceStartRunsTheStrictMinimum() {
        val steps = LauncherApp.MAINTENANCE_START
        assertEquals(listOf("home", "fog overlay off", "gesture", "rescue", "radio dash off", "popup overlay off",
            "bars released", "saic log on", "log quiet"), steps)
        // The brightness is given back once, on entering, never at each start in maintenance
        assertFalse(steps.any { "bright" in it })
        assertEquals("the log goes quiet last", "log quiet", steps.last())
    }
}
