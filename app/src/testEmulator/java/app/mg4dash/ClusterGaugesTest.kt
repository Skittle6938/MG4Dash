package app.mg4dash

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.mg4dash.cluster.ClusterConsUnit
import app.mg4dash.cluster.ClusterGaugeKind
import app.mg4dash.cluster.ClusterGaugeView
import app.mg4dash.cluster.ClusterHardware
import app.mg4dash.cluster.ClusterOverlayController
import app.mg4dash.cluster.ClusterPolicy
import app.mg4dash.cluster.ClusterPolicy.DisplayInfo
import app.mg4dash.cluster.ClusterPolicy.JoystickStepper
import app.mg4dash.cluster.ClusterTab
import app.mg4dash.settings.ClusterWindow
import app.mg4dash.system.Firmware
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.ui.DriftGaugeThemes
import app.mg4dash.ui.ShortcutTiles
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.util.Locale
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class ClusterGaugesTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)

    @Before fun clean() {
        prefs.raw.edit().clear().commit()
    }

    @After fun tearDown() {
        ClusterOverlayController.setNavTakeover(ctx, false)
        shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
    }

    @Test fun picksPhysicalClusterDisplayAndIgnoresVirtualOnes() {
        assertEquals(1, ClusterPolicy.pickClusterDisplay(listOf(
            DisplayInfo(0, 1),
            DisplayInfo(1, 1),
            DisplayInfo(2, 5),
        )))
        assertEquals(2, ClusterPolicy.pickClusterDisplay(listOf(
            DisplayInfo(0, 1),
            DisplayInfo(2, 2),
        )))
        assertNull(ClusterPolicy.pickClusterDisplay(listOf(
            DisplayInfo(0, 1),
            DisplayInfo(1, 5),
            DisplayInfo(3, 5),
        )))
        assertNull(ClusterPolicy.pickClusterDisplay(listOf(
            DisplayInfo(0, 1),
            DisplayInfo(1, 1, valid = false),
        )))
    }

    @Test fun computesExactMg4ClusterSquarePlacement() {
        val p = ClusterPolicy.placement(800, 480)
        assertEquals(ClusterPolicy.Placement(482, 126, 260), p)
        assertEquals(ClusterPolicy.Placement(20, 36, 260), ClusterPolicy.placement(300, 300))
        assertEquals(ClusterPolicy.Placement(10, 10, 260), ClusterPolicy.placement(280, 280))
    }

    @Test fun visibilityPolicyRespectsTabsReverseScreenMaintenanceAndCharging() {
        assertNull(ClusterPolicy.resolveVisibleGauge(
            navTakeover = false, navGauge = ClusterGaugeKind.DRIFT_POWER, mediaGauge = null,
            alwaysShow = false, chargeAuto = true, charging = false,
            tab = ClusterTab.NAVIGATION, gearRaw = 4, screenOn = true, maintenance = false,
        ))
        assertEquals(ClusterGaugeKind.DRIFT_POWER, ClusterPolicy.resolveVisibleGauge(
            navTakeover = true, navGauge = ClusterGaugeKind.DRIFT_POWER, mediaGauge = null,
            alwaysShow = false, chargeAuto = true, charging = false,
            tab = ClusterTab.NAVIGATION, gearRaw = 4, screenOn = true, maintenance = false,
        ))
        assertNull(ClusterPolicy.resolveVisibleGauge(
            navTakeover = true, navGauge = ClusterGaugeKind.DRIFT_POWER, mediaGauge = null,
            alwaysShow = false, chargeAuto = true, charging = false,
            tab = ClusterTab.TRIP_COMPUTER, gearRaw = 4, screenOn = true, maintenance = false,
        ))
        assertNull(ClusterPolicy.resolveVisibleGauge(
            navTakeover = true, navGauge = ClusterGaugeKind.DRIFT_POWER, mediaGauge = null,
            alwaysShow = true, chargeAuto = true, charging = false,
            tab = ClusterTab.NAVIGATION, gearRaw = ClusterPolicy.GEAR_REVERSE, screenOn = true, maintenance = false,
        ))
        assertNull(ClusterPolicy.resolveVisibleGauge(
            navTakeover = true, navGauge = ClusterGaugeKind.DRIFT_POWER, mediaGauge = null,
            alwaysShow = true, chargeAuto = true, charging = false,
            tab = ClusterTab.NAVIGATION, gearRaw = 4, screenOn = false, maintenance = false,
        ))
        assertNull(ClusterPolicy.resolveVisibleGauge(
            navTakeover = true, navGauge = ClusterGaugeKind.DRIFT_POWER, mediaGauge = null,
            alwaysShow = true, chargeAuto = true, charging = false,
            tab = ClusterTab.NAVIGATION, gearRaw = 4, screenOn = true, maintenance = true,
        ))
        assertEquals(ClusterGaugeKind.CHARGING, ClusterPolicy.resolveVisibleGauge(
            navTakeover = true, navGauge = ClusterGaugeKind.DRIFT_POWER, mediaGauge = null,
            alwaysShow = false, chargeAuto = true, charging = true,
            tab = ClusterTab.NAVIGATION, gearRaw = 1, screenOn = true, maintenance = false,
        ))
        assertEquals(ClusterGaugeKind.TYRES, ClusterPolicy.resolveVisibleGauge(
            navTakeover = true, navGauge = ClusterGaugeKind.DRIFT_POWER, mediaGauge = ClusterGaugeKind.TYRES,
            alwaysShow = false, chargeAuto = true, charging = false,
            tab = ClusterTab.MEDIA, gearRaw = 4, screenOn = true, maintenance = false,
        ))
        assertEquals(ClusterGaugeKind.BATTERY_CABIN, ClusterPolicy.resolveVisibleGauge(
            navTakeover = true, navGauge = ClusterGaugeKind.BATTERY_CABIN, mediaGauge = null,
            alwaysShow = true, chargeAuto = true, charging = false,
            tab = null, gearRaw = 4, screenOn = true, maintenance = false,
        ))
    }

    @Test fun readySignalsOrderMatchesSaicHandshake() {
        assertEquals(
            listOf(ClusterPolicy.PROP_MEDIA_READY, ClusterPolicy.PROP_NAVI_READY),
            ClusterPolicy.readySignalsFor(ClusterTab.NAVIGATION),
        )
        assertEquals(
            listOf(ClusterPolicy.PROP_NAVI_READY, ClusterPolicy.PROP_MEDIA_READY),
            ClusterPolicy.readySignalsFor(ClusterTab.MEDIA),
        )
        assertNull(ClusterPolicy.readySignalsFor(ClusterTab.TRIP_COMPUTER))
        assertNull(ClusterPolicy.readySignalsFor(null))
    }

    @Test fun joystickStepperCyclesOnlyOnShortReleasesInClusterFocus() {
        val stepper = JoystickStepper()
        assertNull(stepper.onKey(JoystickStepper.KEY_DOWN, down = true, longPress = false, nowMs = 1000L))
        assertEquals(1, stepper.onKey(JoystickStepper.KEY_DOWN, down = false, longPress = false, nowMs = 1060L))
        assertNull(stepper.onKey(JoystickStepper.KEY_DOWN, down = false, longPress = false, nowMs = 1100L))
        assertNull(stepper.onKey(JoystickStepper.KEY_UP, down = true, longPress = false, nowMs = 1300L))
        assertEquals(-1, stepper.onKey(JoystickStepper.KEY_UP, down = false, longPress = false, nowMs = 1350L))
        assertNull(stepper.onKey(JoystickStepper.KEY_DOWN, down = true, longPress = true, nowMs = 1600L))
        assertNull(stepper.onKey(JoystickStepper.KEY_DOWN, down = false, longPress = false, nowMs = 1800L))

        assertTrue(JoystickStepper.canStep(ClusterPolicy.SWC_MODE_CLUSTER, true, true, false))
        assertFalse(JoystickStepper.canStep(0, true, true, false))
        assertFalse(JoystickStepper.canStep(2, true, true, false))
        assertFalse(JoystickStepper.canStep(ClusterPolicy.SWC_MODE_CLUSTER, false, true, false))
        assertFalse(JoystickStepper.canStep(ClusterPolicy.SWC_MODE_CLUSTER, true, false, false))
        assertFalse(JoystickStepper.canStep(ClusterPolicy.SWC_MODE_CLUSTER, true, true, true))
    }

    @Test fun logarithmicGaugeMathAndAutoScaling() {
        assertEquals(0f, ClusterPolicy.powerArcFraction(0f, 170f), 0.001f)
        assertTrue(ClusterPolicy.powerArcFraction(40f, 170f) in 0.35f..0.65f)
        assertTrue(ClusterPolicy.powerArcFraction(-20f, 170f) in -0.75f..-0.45f)
        assertEquals(1f, ClusterPolicy.powerArcFraction(500f, 170f), 0.001f)
        assertEquals(-1f, ClusterPolicy.powerArcFraction(-120f, 170f), 0.001f)

        assertNull(ClusterPolicy.instantWhPerUnit(10f, 3f, miles = false))
        assertNull(ClusterPolicy.instantWhPerUnit(-10f, 50f, miles = false))
        assertEquals(200f, ClusterPolicy.instantWhPerUnit(10f, 50f, miles = false)!!, 0.1f)
        assertEquals(321.87f, ClusterPolicy.instantWhPerUnit(10f, 50f, miles = true)!!, 0.2f)

        assertEquals(150, ClusterPolicy.effectiveMaxKw(0, 150, 90f))
        assertEquals(170, ClusterPolicy.effectiveMaxKw(0, 150, 162f))
        assertEquals(320, ClusterPolicy.effectiveMaxKw(0, 150, 260f))
        assertEquals(200, ClusterPolicy.effectiveMaxKw(200, 150, 310f))

        assertEquals("18.4", ClusterPolicy.formatConsumption(184f, ClusterConsUnit.KWH_PER_100, Locale.US))
        assertEquals("184", ClusterPolicy.formatConsumption(184f, ClusterConsUnit.WH_PER_DIST, Locale.US))
    }

    @Test fun drivingGaugeCycleWrapsCleanly() {
        assertEquals(ClusterGaugeKind.DRIFT_LITE, ClusterGaugeKind.next(ClusterGaugeKind.DRIFT_POWER, +1))
        assertEquals(ClusterGaugeKind.POWER, ClusterGaugeKind.next(ClusterGaugeKind.DRIFT_LITE, +1))
        assertEquals(ClusterGaugeKind.CONSUMPTION, ClusterGaugeKind.next(ClusterGaugeKind.POWER, +1))
        assertEquals(ClusterGaugeKind.BATTERY_CABIN, ClusterGaugeKind.next(ClusterGaugeKind.CONSUMPTION, +1))
        assertEquals(ClusterGaugeKind.TYRES, ClusterGaugeKind.next(ClusterGaugeKind.BATTERY_CABIN, +1))
        assertEquals(ClusterGaugeKind.DRIFT_POWER, ClusterGaugeKind.next(ClusterGaugeKind.TYRES, +1))
        assertEquals(ClusterGaugeKind.TYRES, ClusterGaugeKind.next(ClusterGaugeKind.DRIFT_POWER, -1))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun everyGaugeAndDriveModeRendersToClusterCanvasWithoutError() {
        val baseSnap = ClusterHardware.demoSnapshot(ctx, 170)
        val view = ClusterGaugeView(ctx)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(260, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(260, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 260, 260)

        for (kind in ClusterGaugeKind.values()) {
            val bmp = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            view.bind(kind, baseSnap, animateMs = 0L)
            view.draw(canvas)
            assertEquals("gauge $kind painted cluster background", ClusterGaugeView.CLUSTER_BG, bmp.getPixel(2, 2))
            bmp.recycle()
        }

        // Verify all 5 Drive Mode layouts on DRIFT_POWER (high-fidelity DriftPowerGaugeView clusterMode)
        val dumpDir = System.getenv("CLUSTER_DUMP_DIR")?.takeIf { it.isNotBlank() }?.let { java.io.File(it).apply { mkdirs() } }
        val modeCases = listOf(
            Triple("normal", DriftGaugeThemes.MODE_NORMAL, 42.6f),
            Triple("eco", DriftGaugeThemes.MODE_ECO, 14.2f),
            Triple("sport", DriftGaugeThemes.MODE_SPORT, 148.5f),
            Triple("snow", DriftGaugeThemes.MODE_SNOW, 26.8f),
            Triple("custom", DriftGaugeThemes.MODE_CUSTOM, 134.0f),
        )
        for ((tag, mode, kw) in modeCases) {
            val snap = baseSnap.copy(
                driveMode = mode,
                powerKw = kw,
                packVolts = 352.4f,
                packAmps = kw * 1000f / 352.4f,
                driftTheme = DriftGaugeThemes.modeFor(mode).toResolved(),
            )
            // Hi-Fi Drift Power
            val bmp = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            view.bind(ClusterGaugeKind.DRIFT_POWER, snap, animateMs = 0L)
            view.draw(canvas)
            assertEquals("driveMode $mode (Hi-Fi) painted cluster background", ClusterGaugeView.CLUSTER_BG, bmp.getPixel(2, 2))
            if (dumpDir != null) {
                java.io.File(dumpDir, "cluster_hifi_$tag.png").outputStream().use {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
            bmp.recycle()

            // Lite Drift Power
            val liteBmp = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888)
            view.bind(ClusterGaugeKind.DRIFT_LITE, snap, animateMs = 0L)
            view.draw(Canvas(liteBmp))
            assertEquals("driveMode $mode (Lite) painted cluster background", ClusterGaugeView.CLUSTER_BG, liteBmp.getPixel(2, 2))
            liteBmp.recycle()
        }
        // Also verify Custom + HV Pack + FX off renders cleanly
        val hvSnap = baseSnap.copy(
            driveMode = DriftGaugeThemes.MODE_CUSTOM,
            powerKw = -32.4f,
            packVolts = 368.8f,
            packAmps = -88f,
            showHvPack = true,
            clusterFx = false,
            driftTheme = DriftGaugeThemes.modeFor(DriftGaugeThemes.MODE_CUSTOM).toResolved(),
        )
        val hvBmp = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888)
        view.bind(ClusterGaugeKind.DRIFT_POWER, hvSnap, animateMs = 0L)
        view.draw(Canvas(hvBmp))
        assertEquals(ClusterGaugeView.CLUSTER_BG, hvBmp.getPixel(2, 2))
        if (dumpDir != null) {
            java.io.File(dumpDir, "cluster_hifi_custom_hv_regen.png").outputStream().use {
                hvBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        hvBmp.recycle()
    }

    @Test fun shortcutTileAndWindowToggleNavigationTakeover() {
        assertFalse(prefs.clusterNavTakeover)
        val before = ShortcutTiles.read(ctx, ShortcutTiles.Tile.CLUSTER)
        assertTrue(before.available)
        assertFalse(before.inverted)

        ShortcutTiles.act(ctx, ShortcutTiles.Tile.CLUSTER, before)
        shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
        assertTrue(prefs.clusterNavTakeover)

        val after = ShortcutTiles.read(ctx, ShortcutTiles.Tile.CLUSTER)
        assertTrue(after.inverted)

        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        a.setTheme(R.style.Theme_MG4Launcher)
        ClusterWindow.show(a)
        shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull(dialog)
        assertTrue(dialog.isShowing)
        dialog.dismiss()

        // Default nav gauge is DRIFT_POWER (Hi-Fi), cycling +1 moves to DRIFT_LITE (Lite)
        val next = ClusterOverlayController.cycleGauge(ctx, +1)
        assertEquals(ClusterGaugeKind.DRIFT_LITE, next)
        assertEquals(ClusterGaugeKind.DRIFT_LITE.id, prefs.clusterNavGauge)

        for (k in listOf(
            "cluster_nav_takeover", "cluster_nav_gauge", "cluster_media_gauge",
            "cluster_wheel_cycle", "cluster_charge_auto", "cluster_power_max",
            "cluster_power_learned", "cluster_use_hp", "cluster_cons_unit",
            "cluster_refresh_ms", "cluster_always_show",
        )) {
            assertTrue("key $k must be classified", Profiles.classified(k))
        }
        assertTrue(ClusterPolicy.isHardwareSupported(Firmware.Gen.SWI133, false, false))
        assertTrue(ClusterPolicy.isHardwareSupported(Firmware.Gen.SWI173, true, false))
        assertFalse(ClusterPolicy.isHardwareSupported(Firmware.Gen.SWI69, false, false))
    }
}
