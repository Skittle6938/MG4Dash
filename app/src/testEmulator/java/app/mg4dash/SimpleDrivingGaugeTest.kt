package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.SimpleHomeBench.all
import app.mg4dash.SimpleHomeBench.home
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.ui.DriftGaugeMath.DriftGaugeTelemetry
import app.mg4dash.ui.DriftGaugeMath.GaugeConsSource
import app.mg4dash.ui.DriftGaugeThemes
import app.mg4dash.ui.DriftGaugeThemes.ModeLayout
import app.mg4dash.ui.SimpleDrivingPage
import app.mg4dash.ui.SimplePages.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class SimpleDrivingGaugeTest {
    private val bench = SimpleHomeBench
    private val prefs get() = bench.prefs

    private val controllers = mutableListOf<org.robolectric.android.controller.ActivityController<VehicleActivity>>()

    @Before fun fresh() {
        bench.reset()
        ShadowDialog.reset()
    }

    @org.junit.After fun closeActivities() {
        controllers.forEach { runCatching { it.pause().stop().destroy() } }
        controllers.clear()
    }

    private fun openDriving(
        style: Int = 2,
        light: Boolean = false,
        edit: android.content.SharedPreferences.Editor.() -> Unit = {},
    ): Pair<VehicleActivity, SimpleDrivingPage> {
        prefs.raw.edit().clear()
            .putInt("home_style", 1)
            .putBoolean("simple_gauge", true)
            .putInt("theme_style", style)
            .putInt("theme_mode", if (light) 2 else 1)
            .putBoolean("simple_gauge_sweep", false)
            .putBoolean("tutorial_shortcuts_seen", true)
            .apply { edit() }
            .commit()
        val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
        controllers += c
        val a = c.get()
        bench.idle(1)
        repeat(2) { ClimatePageBench.layout(a.window.decorView) }
        val page = all(a.window.decorView).filterIsInstance<SimpleDrivingPage>().single()
        return a to page
    }

    private fun layoutActivity(a: android.app.Activity) {
        repeat(2) { ClimatePageBench.layout(a.window.decorView) }
    }

    private fun tapAt(view: View, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, x, y, 0)
        view.dispatchTouchEvent(down)
        view.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        bench.idle(1)
    }

    private fun draw(view: View) {
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        bmp.recycle()
    }

    @Test fun allFiveModeLayoutsRenderWithHvOffAndOnAcrossThemes() {
        for ((themeStyle, light) in listOf(2 to false, 2 to true, 1 to false, 1 to true)) {
            bench.reset()
            val (a, page) = openDriving(themeStyle, light)
            page.gauge.setSnapshotForTest(
                DriftGaugeTelemetry(kw = 128f, volts = 341.2f, amps = 375f, consPer100 = 21.4f, tripAvgPer100 = 16.2f),
                holdDrawKw = 142f,
                peakDrawKw = 142f,
                minVolts = 322f,
                restVolts = 358f,
            )
            for (layout in ModeLayout.entries) {
                val resolved = DriftGaugeThemes.resolve(
                    driveMode = DriftGaugeThemes.MODE_CUSTOM,
                    customLayout = layout.id + 1,
                )
                for (hv in listOf(false, true)) {
                    page.gauge.setThemeForTest(resolved, fxTimeMs = 1_650L)
                    page.gauge.showHvGauge = hv
                    layoutActivity(a)
                    draw(page.gauge)
                }
            }
        }
    }

    @Test fun driveModeSwitchesLayoutAndConsumptionZoneCyclesAndPersists() {
        val (a, page) = openDriving()
        page.gauge.setSnapshotForTest(
            DriftGaugeTelemetry(kw = 42f, volts = 392f, amps = 107f, consPer100 = 16.4f, consSource = GaugeConsSource.INSTANT),
        )
        // DriveSettings.DRIVE_MODES = [6 Snow, 2 Eco, 3 Normal, 4 Sport, 7 Custom]
        val expected = listOf(
            0 to ModeLayout.SNOW_DIAL,
            1 to ModeLayout.ECO_BALANCE,
            2 to ModeLayout.NORMAL_ARC,
            3 to ModeLayout.SPORT_IMPACT,
            4 to ModeLayout.CUSTOM_DRIFT,
        )
        for ((chipIdx, expectedLayout) in expected) {
            page.modeChips[chipIdx].performClick()
            bench.idle()
            assertEquals(expectedLayout, page.activeTheme().layout)
            layoutActivity(a)
            draw(page.gauge)
        }

        val cr = page.gauge.hitConsRect
        assertFalse("consumption hit target populated", cr.isEmpty)
        tapAt(page.gauge, cr.centerX(), cr.centerY())
        assertEquals(GaugeConsSource.TRIP.id, prefs.simpleGaugeCons)
    }

    @Test fun optionsPopupIsCleanInLockedModesAndUnlocksCustomizerInCustomMode() {
        // 1. Non-Custom (Normal): clean single-column popup with NO customizer clutter
        val (a, page) = openDriving()
        bench.car.value = bench.car.value.copy(driveMode = DriftGaugeThemes.MODE_NORMAL)
        bench.idle()
        layoutActivity(a)
        draw(page.gauge)

        val gr = page.gauge.hitGearRect
        assertFalse(gr.isEmpty)
        tapAt(page.gauge, gr.centerX(), gr.centerY())

        val dNormal = ShadowDialog.getLatestDialog()
        assertNotNull("options dialog shown in Normal mode", dNormal)
        assertTrue(dNormal.isShowing)
        val dvNormal = dNormal.window!!.decorView
        val labelsNormal = all(dvNormal).filterIsInstance<TextView>().map { it.text.toString() }.toSet()
        assertTrue("core HV option present", a.getString(R.string.sg_hv) in labelsNormal)
        assertFalse("sg_layout hidden in Normal", a.getString(R.string.sg_layout) in labelsNormal)
        assertFalse("sg_accent hidden in Normal", a.getString(R.string.sg_accent) in labelsNormal)
        assertFalse("sg_regen_color hidden in Normal", a.getString(R.string.sg_regen_color) in labelsNormal)
        assertFalse("sg_needle hidden in Normal", a.getString(R.string.sg_needle) in labelsNormal)
        assertFalse("sg_finish hidden in Normal", a.getString(R.string.sg_finish) in labelsNormal)

        // Toggle Live HV voltage gauge row
        var row: View? = all(dvNormal).first { it is TextView && it.text.toString() == a.getString(R.string.sg_hv) }
        while (row != null && !row.hasOnClickListeners()) row = row.parent as? View
        assertNotNull(row)
        row!!.performClick()
        bench.idle()
        assertTrue(prefs.simpleGaugeHv)
        dNormal.dismiss()
        bench.idle()
        assertTrue(page.gauge.showHvGauge)

        // 2. Custom mode (7): unlocks all 5 visual customizer rows inside popup
        ShadowDialog.reset()
        bench.car.value = bench.car.value.copy(driveMode = DriftGaugeThemes.MODE_CUSTOM)
        bench.idle()
        layoutActivity(a)
        draw(page.gauge)
        tapAt(page.gauge, page.gauge.hitGearRect.centerX(), page.gauge.hitGearRect.centerY())

        val dCustom = ShadowDialog.getLatestDialog()
        assertNotNull("options dialog shown in Custom mode", dCustom)
        assertTrue(dCustom.isShowing)
        val dvCustom = dCustom.window!!.decorView
        val labelsCustom = all(dvCustom).filterIsInstance<TextView>().map { it.text.toString() }.toSet()
        for (res in listOf(
            R.string.sg_layout,
            R.string.sg_accent,
            R.string.sg_regen_color,
            R.string.sg_needle,
            R.string.sg_finish,
        )) {
            assertTrue("Custom popup must show ${a.getString(res)}", a.getString(res) in labelsCustom)
        }

        dvCustom.measure(
            View.MeasureSpec.makeMeasureSpec(if (dCustom.window!!.attributes.width > 0) dCustom.window!!.attributes.width else 1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.AT_MOST),
        )
        dvCustom.layout(0, 0, dvCustom.measuredWidth, dvCustom.measuredHeight)
        assertTrue("dialog fits 720 px height (got ${dvCustom.measuredHeight})", dvCustom.measuredHeight <= 720)

        for (s in all(dvCustom).filterIsInstance<ScrollView>()) {
            val child = s.getChildAt(0) ?: continue
            if (child.height > s.height) {
                s.scrollTo(0, child.height)
                assertTrue(s.scrollY + s.height >= child.height - 2)
            }
        }
        dCustom.dismiss()
    }

    @Test fun driveModeAndRegenChipsWorkAndPollingStopsOnHide() {
        val (a, page) = openDriving()
        assertTrue("polling running while visible", page.pollingActive)
        assertEquals(5, page.modeChips.size)
        assertTrue(page.regenChips.size >= 4)

        page.modeChips[3].performClick()
        bench.idle()
        assertEquals(4, bench.car.value.driveMode)

        page.regenChips[2].performClick()
        bench.idle()
        assertEquals(2, bench.car.value.regenLevel)

        page.shown(false)
        assertFalse("polling cancelled when hidden", page.pollingActive)
    }

    @Test fun simpleVehicleDrivingTabMirrorsDriftGauge() {
        prefs.raw.edit().clear().putInt("home_style", 1).putBoolean("simple_gauge", true).putBoolean("simple_gauge_sweep", false).putBoolean("tutorial_shortcuts_seen", true).commit()
        val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
        try {
            val a = c.get()
            bench.idle(1)
            repeat(2) { ClimatePageBench.layout(a.window.decorView) }

            val page = all(a.window.decorView).filterIsInstance<SimpleDrivingPage>().single()
            assertTrue("polling running while on Vehicle Driving tab", page.pollingActive)
            draw(page.gauge)

            val gr = page.gauge.hitGearRect
            assertFalse("gear hit target populated", gr.isEmpty)
            ShadowDialog.reset()
            tapAt(page.gauge, gr.centerX(), gr.centerY())

            val d = ShadowDialog.getLatestDialog()
            assertNotNull("opens SimpleGaugeOptions popup", d)
            assertTrue(d.isShowing)

            val dv = d.window!!.decorView
            var row: View? = all(dv).first { it is TextView && it.text.toString() == a.getString(R.string.sg_hv) }
            while (row != null && !row.hasOnClickListeners()) row = row.parent as? View
            assertNotNull(row)
            row!!.performClick()
            bench.idle()
            assertTrue(prefs.simpleGaugeHv)
            d.dismiss()
            bench.idle()
            assertTrue("HV option synced to mirrored Vehicle gauge", page.gauge.showHvGauge)

            val aidsTab = SimpleHomeBench.shown(a.window.decorView).first {
                it.isClickable && SimpleHomeBench.at(it).top >= 600 && it.contentDescription == a.getString(R.string.simple_aids)
            }
            assertTrue(aidsTab.performClick())
            bench.idle(1)
            assertFalse("polling stops when switching to Assistance tab", page.pollingActive)
        } finally {
            c.pause().stop().destroy()
        }
    }

    @Test fun usualPaneUnlessChosenAndNothingMovesByDefault() {
        assertFalse("off by default", prefs.simpleGauge)
        val (a, page) = openDriving()
        for (chip in page.modeChips) {
            chip.performClick(); bench.idle()
            assertEquals(app.mg4dash.ui.DriftGaugeThemes.FxLevel.OFF, page.activeTheme().fxLevel)
        }
        prefs.raw.edit().clear().putInt("home_style", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
        val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
        controllers += c
        bench.idle(1)
        val views = all(c.get().window.decorView)
        assertTrue("no gauge", views.none { it is SimpleDrivingPage })
        assertTrue("usual pane", views.any { it is TextView && it.text.toString() == a.getString(R.string.vh_drive_mode) })
    }
}
