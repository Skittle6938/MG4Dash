package app.mg4dash

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.chrono.ChronoEngine
import app.mg4dash.chrono.ChronoScreen
import app.mg4dash.system.BatteryStore
import app.mg4dash.system.Firmware
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.ui.CallBanner
import app.mg4dash.ui.ChargeCard
import app.mg4dash.ui.Fullscreen
import app.mg4dash.ui.HomeChooser
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Tutorial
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

/** What the review of the whole 1.9.2 found: a new install's defaults, first taps over the map card, the climate's order. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class BeforeOfficialTest {
    private val bench = SimpleHomeBench
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(c)
    private val calling = CallBanner.calling
    private val projecting = CallBanner.projecting
    private val endCall = CallBanner.endCall
    private val toProjection = CallBanner.toProjection
    private val reader = Fullscreen.windowsReader

    private fun started(o: Any, on: Boolean) = o.javaClass.getDeclaredField("started").apply { isAccessible = true }.set(o, on)
    private fun firmware(gen: Firmware.Gen?) = Firmware::class.java.getDeclaredField("cached").apply { isAccessible = true }.set(Firmware, gen)

    @Before fun fresh() { bench.reset(); Tutorial.reopen = false; prefs.raw.edit().clear().commit() }
    @After fun back() {
        CallBanner.calling = calling; CallBanner.projecting = projecting; CallBanner.endCall = endCall; CallBanner.toProjection = toProjection
        Fullscreen.windowsReader = reader; Log.diskErrorsOnly = false; CarBridge.cycleSink = null
        firmware(null); TrueSocStore.forTests(); ChronoEngine.dismiss(); bench.reset()
    }

    // ── A new install ──

    @Test fun aNewInstallIsSeenBeforeAnythingWritesItsSettings() {
        started(BatteryStore, false)
        LauncherApp.firstSettings(c, car = true)
        assertTrue("the battery's mark is written after", prefs.raw.contains(BatteryStore.TAKEN_OVER))
        assertTrue(HomeChooser.pending(c)); assertTrue(prefs.raw.getBoolean("tutorial_pending", false))
        assertTrue(prefs.verticalDock); assertTrue(prefs.wideBar); assertFalse(prefs.raw.getBoolean("settings_advanced", true))
    }

    @Test fun anUpdateGetsNoDefaults() {
        prefs.raw.edit().putInt("theme_bg", 1).commit()
        started(BatteryStore, false)
        LauncherApp.firstSettings(c, car = true)
        assertFalse(HomeChooser.pending(c)); assertFalse(prefs.raw.contains("vertical_dock"))
    }

    // ── Taps over the map card ──

    private fun tap(a: MainActivity, v: View) { val r = bench.at(v); tap(a, r.exactCenterX(), r.exactCenterY()) }
    private fun tap(a: MainActivity, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        for ((action, at) in listOf(MotionEvent.ACTION_DOWN to t, MotionEvent.ACTION_UP to t + 80))
            MotionEvent.obtain(t, at, action, x, y, 0).also { a.dispatchTouchEvent(it); it.recycle() }
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun open(saved: android.os.Bundle? = null): MainActivity {
        val k = Robolectric.buildActivity(MainActivity::class.java)
        if (saved == null) k.setup() else k.setup(saved)
        bench.idle(); bench.layout(k.get()); return k.get()
    }
    @Suppress("UNCHECKED_CAST")
    private fun map(a: MainActivity) = bench.at((MainActivity::class.java.getDeclaredField("panels").apply { isAccessible = true }.get(a) as Map<Any, View>)
        .entries.first { it.key.toString() == "MAP" }.value)
    private fun content(a: MainActivity, tag: String): View? = a.findViewById<ViewGroup>(android.R.id.content).findViewWithTag(tag)

    @Test fun theHomeChoiceTakesEachFirstTap() {
        for ((style, name) in listOf(Prefs.STYLE_SIMPLE to R.string.st_style_simple, Prefs.STYLE_STANDARD to R.string.st_style_standard, Prefs.STYLE_BIG to R.string.st_style_big)) {
            Tutorial.reopen = false; prefs.raw.edit().clear().commit()
            LauncherApp.firstInstallDefaults(prefs.raw); prefs.raw.edit().putInt("theme_mode", 1).commit()
            var a = open()
            val q = content(a, "mg4dash_home_chooser")!!
            assertTrue(a.panelOver())
            val tile = bench.shown(q).first { it.contentDescription == a.getString(name) }
            // Another tile first, so this one's tap is seen
            tap(a, bench.shown(q).first { it.contentDescription == a.getString(if (style == Prefs.STYLE_BIG) R.string.st_style_simple else R.string.st_style_big) })
            tap(a, tile)
            assertTrue("$name lit at the first tap", tile.isSelected)
            tap(a, bench.shown(q).filterIsInstance<TextView>().first { it.text.toString() == a.getString(R.string.hc_continue) })
            assertEquals(style, prefs.homeStyle); assertFalse(HomeChooser.pending(a))
            if (Tutorial.reopen) a = open(android.os.Bundle())
            bench.idle(); bench.layout(a)
            assertNull(content(a, "mg4dash_home_chooser")); assertNotNull(content(a, "mg4dash_tutorial"))
        }
    }

    private fun standard(): MainActivity {
        prefs.raw.edit().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", 1).commit()
        return open()
    }

    @Test fun hangingUpTakesOneTapOverTheMap() {
        val a = standard(); val m = map(a)
        var ended = 0; CallBanner.endCall = { ended++; true }
        val banner = CallBanner.build(a).apply { setTag(R.id.home_panel, true) }
        (a.window.decorView as FrameLayout).addView(banner, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = m.left + 10; topMargin = m.top + 10 })
        bench.layout(a)
        val key = bench.all(banner).first { it.tag == CallBanner.HANG_UP_TAG }
        assertTrue("over the map card", m.contains(bench.at(key).centerX(), bench.at(key).centerY()))
        tap(a, key)
        assertEquals(1, ended)
        // Hidden, it holds nothing back
        banner.visibility = View.GONE
        tap(a, key); assertEquals(1, ended)
    }

    @Test fun theBannerIsMarkedAndOpensTheProjectionWhenConnected() {
        val src = listOf(java.io.File("src/main/java/app/mg4dash/ui/CallBanner.kt"), java.io.File("app/src/main/java/app/mg4dash/ui/CallBanner.kt")).first { it.exists() }.readText()
        assertTrue(src.contains("tag = BANNER_TAG; setTag(R.id.home_panel, true)"))
        val a = standard(); var opened = 0
        CallBanner.toProjection = { opened++ }
        CallBanner.projecting = { true }
        CallBanner.build(a).performClick()
        assertEquals(1, opened)
        CallBanner.projecting = { false }
        CallBanner.build(a).performClick()
        assertEquals(1, opened)
    }

    @Test fun theChronosScreenTakesItsFirstTap() {
        val a = standard()
        ChronoScreen.javaClass.getDeclaredMethod("show", android.app.Activity::class.java).apply { isAccessible = true }.invoke(ChronoScreen, a)
        try {
            bench.layout(a)
            val v = ChronoScreen.javaClass.getDeclaredField("view").apply { isAccessible = true }.get(ChronoScreen) as View
            var ups = 0
            v.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_UP) ups++; true }
            val m = map(a)
            tap(a, m.exactCenterX(), m.exactCenterY())
            assertEquals(1, ups)
        } finally { ChronoScreen.javaClass.getDeclaredMethod("hide").apply { isAccessible = true }.invoke(ChronoScreen) }
    }

    // ── The charge card, the climate, the bar ──

    @Test fun theChargeCardShowsTheScaleChosen() {
        TrueSocStore.forTests(true, app.mg4dash.energy.TrueSoc.IDENTITY.map { it * 0.9f }.toFloatArray())
        bench.charging()
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val card = ChargeCard(a)
        card.show(bench.live.value!!, bench.car.value)
        val expected = Math.round(TrueSocStore.shown(54f))
        assertTrue("the table changes this %", expected != 54)
        assertTrue(bench.all(card).filterIsInstance<TextView>().map { it.text.toString() }.contains("$expected %"))
    }

    @Test fun noWindowDumpForAnErrorsOnlyLog() {
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().visible().get()
        val dumps = java.util.concurrent.atomic.AtomicInteger()
        Fullscreen.windowsReader = { dumps.incrementAndGet(); emptyList() }
        fun look() { Fullscreen.logBars(a, "test"); repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) } }
        Log.diskErrorsOnly = true; look(); assertEquals(0, dumps.get())
        Log.diskErrorsOnly = false; look(); assertEquals(1, dumps.get())
    }

    @Test fun theClimateStartsThenGoesToAuto() {
        val sent = mutableListOf<Pair<String, Int>>()
        CarBridge.cycleSink = { label, target -> sent += label to target }
        CarBridge.startInAuto()
        assertEquals(listOf("power" to 1, "auto" to 1), sent)
    }

    @Test fun ecoOnlyWhereTheCarTakesIt() {
        for ((gen, there) in listOf(Firmware.Gen.SWI69 to true, Firmware.Gen.SWI68 to false, Firmware.Gen.SWI133 to false, Firmware.Gen.SWI165 to false)) {
            firmware(gen)
            assertEquals("$gen", there, CarBridge.ecoShown)
            val a = bench.open { putInt("heated_seats", 1) }
            assertEquals("$gen home", there, a.getString(R.string.cl_eco) in bench.texts(a.window.decorView))
        }
    }

    @Test fun theStandardHomesBottomBarSurvivesTheSimpleOne() {
        prefs.raw.edit().putInt("home_style", 1).putBoolean("vertical_dock", false).putInt("theme_mode", 1).commit()
        val a = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get()
        bench.idle()
        var row: View = bench.all(a.window.decorView).first { (it as? TextView)?.text?.toString() == a.getString(R.string.st_bar) }
        while (row.tag != Rows.TAG_ROW) row = row.parent as View
        row.performClick(); bench.idle()
        val right = bench.all(org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView).first { (it as? TextView)?.text?.toString() == a.getString(R.string.st_bar_right) }
        var hit: View = right; while (!hit.hasOnClickListeners()) hit = hit.parent as View
        hit.performClick(); bench.idle()
        assertEquals(2, prefs.barSide)
        assertFalse("the bottom bar kept for Standard", prefs.verticalDock)
    }
}
