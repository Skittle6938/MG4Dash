package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import app.mg4dash.SimpleHomeBench.all
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.ui.DriftGaugeMath.DriftGaugeTelemetry
import app.mg4dash.ui.DriftGaugeThemes
import app.mg4dash.ui.Gauge
import app.mg4dash.ui.GaugeLook
import app.mg4dash.ui.GaugePopup
import app.mg4dash.ui.GaugeSet
import app.mg4dash.ui.GaugeSnapshot
import app.mg4dash.ui.SimpleDrivingPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private val set get() = GaugeSet(prefs)

    private val controllers = mutableListOf<org.robolectric.android.controller.ActivityController<VehicleActivity>>()

    @Before fun fresh() {
        bench.reset()
        ShadowDialog.reset()
    }

    @org.junit.After fun closeActivities() {
        controllers.forEach { runCatching { it.pause().stop().destroy() } }
        controllers.clear()
    }

    /** The Vehicle page with [chosen] after the tyres, on the first of them. */
    private fun openDriving(style: Int = 2, light: Boolean = false, chosen: List<Gauge> = listOf(Gauge.ARC)): Pair<VehicleActivity, SimpleDrivingPage> {
        prefs.raw.edit().clear().putInt("home_style", 1).putInt("theme_style", style).putInt("theme_mode", if (light) 2 else 1).putBoolean("tutorial_shortcuts_seen", true).commit()
        PowerGaugeTextTest.choose(prefs, chosen.first(), chosen)
        val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
        controllers += c
        val a = c.get()
        bench.idle(1)
        repeat(2) { ClimatePageBench.layout(a.window.decorView) }
        val page = PowerGaugeTextTest.gauges(a.window.decorView)!!
        bench.idle(1)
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

    @Test fun everyDialRendersAcrossThemes() {
        for ((themeStyle, light) in listOf(2 to false, 2 to true, 1 to false, 1 to true)) {
            bench.reset()
            val (a, page) = openDriving(themeStyle, light)
            page.gauge.stillAt(
                DriftGaugeTelemetry(kw = 128f, amps = 375f, consPer100 = 21.4f),
                peakDrawKw = 142f,
            )
            for (g in Gauge.DIALS) {
                page.gauge.stillTheme(GaugeLook().theme(g, DriftGaugeThemes.MODE_CUSTOM))
                layoutActivity(a)
                draw(page.gauge)
            }
        }
    }

    /** The drive mode colours the lit power, the dial stays the one chosen; a touch changes nothing and opens nothing. */
    @Test fun theDriveModeColoursTheDialOnly() {
        val (a, page) = openDriving(chosen = listOf(Gauge.ARC))
        page.gauge.stillAt(DriftGaugeTelemetry(kw = 42f, amps = 107f, consPer100 = 16.4f))
        for (mode in listOf(6, 2, 3, 4, 7)) {
            bench.car.value = bench.car.value.copy(driveMode = mode); bench.idle()
            assertEquals(Gauge.ARC.layout, page.activeTheme().layout); assertEquals(GaugeLook().theme(Gauge.ARC, mode).cruise, page.activeTheme().cruise)
            layoutActivity(a); draw(page.gauge)
        }
        val before = prefs.raw.all
        for (v in listOf(page.gauge, page.simple)) {
            assertFalse(v.isClickable)
            for (x in listOf(0.1f, 0.5f, 0.95f)) for (y in listOf(0.05f, 0.5f, 0.8f)) tapAt(v, v.width * x, v.height * y)
        }
        assertEquals(before, prefs.raw.all)
        assertTrue("no window", ShadowDialog.getLatestDialog() == null)
    }

    private fun swipe(v: View, dx: Float, dy: Float) {
        val t = SystemClock.uptimeMillis(); val x = v.width / 2f; val y = v.height / 2f
        fun send(action: Int, k: Float) = MotionEvent.obtain(t, t + (k * 160).toLong(), action, x + dx * k, y + dy * k, 0).let { v.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN, 0f); for (i in 1..8) send(MotionEvent.ACTION_MOVE, i / 8f); send(MotionEvent.ACTION_UP, 1f)
        bench.idle(1)
    }

    /** What the tab with the tyres is called: its name read out, the same as written. */
    private fun tabName(root: View): Int = listOf(R.string.flow_opt_tyres, R.string.sg_gauges).single { n ->
        val said = root.context.getString(n)
        SimpleHomeBench.shown(root).any { v -> v.isClickable && v.contentDescription == said && all(v).any { it is TextView && it.text.toString() == said } }
    }

    private fun tyresSeen(root: View) = SimpleHomeBench.texts(root).contains(root.context.getString(R.string.vh_tire_fl))

    /** Up and down on the Tyres tab: the tyres, then the gauges chosen, round and round; the last one is there the next time. */
    @Test fun swipeUpAndDown() {
        val chosen = listOf(Gauge.ARC, Gauge.DRIFT, Gauge.BATTERY)
        var (a, page) = openDriving(chosen = chosen)
        fun check(g: Gauge?) {
            layoutActivity(a); assertEquals("$g", g == null, page.onTyres); assertEquals("$g", g == null, tyresSeen(a.window.decorView))
            if (g != null) { assertEquals(g, set.now); assertEquals(if (g.dial) g.layout else g.kind, if (page.simple.isShown) page.simple.kind else page.activeTheme().layout) }
            assertEquals("$g: the tab says it", if (g == null) R.string.flow_opt_tyres else R.string.sg_gauges, tabName(a.window.decorView))
            assertEquals("$g: one at a time", if (g == null) 0 else 1, listOf(page.gauge, page.simple).count { it.isShown })
        }
        check(Gauge.ARC)
        for (g in listOf(Gauge.DRIFT, Gauge.BATTERY, null, Gauge.ARC, Gauge.DRIFT)) { swipe(page, 0f, -250f); check(g) }
        for (g in listOf(Gauge.ARC, null, Gauge.BATTERY)) { swipe(page, 0f, 250f); check(g) }
        swipe(page, -250f, 10f); assertEquals("sideways is not for the gauges", Gauge.BATTERY, set.now)
        for (left in listOf(Gauge.BATTERY, null)) {
            if (left == null) { swipe(page, 0f, -250f); check(null) }
            controllers.removeLast().pause().stop().destroy()
            val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible(); controllers += c; bench.idle(1); a = c.get(); page = PowerGaugeTextTest.gauges(a.window.decorView)!!; check(left)
        }
    }

    /** One dot for the tyres and one per gauge, there when one comes up and gone soon after. */
    @Test fun theDotsFadeAway() {
        fun wait(ms: Long) = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        val (_, page) = openDriving(chosen = listOf(Gauge.ARC, Gauge.DRIFT, Gauge.BATTERY))
        assertEquals(4, page.dots.count); assertEquals(1, page.dots.at); assertTrue("there on opening: ${page.dots.alpha}", page.dots.alpha > 0.9f)
        wait(2_500); assertEquals(0f, page.dots.alpha, 0.01f)
        swipe(page, 0f, 250f); assertEquals("the tyres", 0, page.dots.at); assertTrue(page.dots.alpha > 0.9f)
        wait(2_500); assertEquals(0f, page.dots.alpha, 0.01f)
    }

    /** A tyre to look at is said in the middle while a gauge is over the tyres, and a touch on it shows them. */
    @Test fun aTyreWarningIsNotHidden() {
        val (a, page) = openDriving(); val simple = a.simpleView!!
        fun warn() = simple.tyre(3, "1.6", 20, app.mg4dash.showroom.TyreStatus.LOW_PRESSURE)
        fun said() = SimpleHomeBench.shown(a.window.decorView).filterIsInstance<TextView>().firstOrNull { it.text.startsWith(a.getString(R.string.vh_tire_rr) + " · ") }
        warn(); layoutActivity(a); val line = said(); assertTrue("said", line != null)
        line!!.performClick(); layoutActivity(a); assertTrue(page.onTyres && tyresSeen(a.window.decorView)); assertTrue("the tyres say it themselves", said() == null); assertEquals(R.string.flow_opt_tyres, tabName(a.window.decorView))
        swipe(page, 0f, -250f); assertTrue("over them again", said() != null)
    }

    private fun row(root: View, label: String): View {
        var v: View? = all(root).first { it is TextView && it.text.toString() == label }
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        return v!!
    }

    private fun gauges(root: View) = all(root).filterIsInstance<SimpleDrivingPage>()

    /** One line in Settings › Car: its switch turns the gauges on and opens their popup, or off; a touch on the line opens it too. */
    @Test fun oneLineInTheSettings() {
        prefs.raw.edit().clear().putInt("home_style", 1).putInt("bar_side", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
        val sc = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java,
            android.content.Intent().putExtra(app.mg4dash.settings.SettingsActivity.EXTRA_TAB, app.mg4dash.settings.SettingsActivity.TAB_CAR)).setup().visible()
        try {
            val a = sc.get(); bench.idle(); val name = a.getString(R.string.sg_gauges)
            val line = row(a.window.decorView, name); val switch = all(line).first { it.contentDescription == name && it !== line && it.hasOnClickListeners() }
            fun said() = all(line).filterIsInstance<TextView>().map { it.text.toString() }
            /** Whether the window is open over the settings, closed again. */
            fun opened() = GaugePopup.on(a).let { it?.close(); bench.idle(); assertEquals("no other screen", null, org.robolectric.Shadows.shadowOf(a).nextStartedActivity); it != null }
            assertTrue("${said()}", a.getString(R.string.st_off) in said()); assertFalse(opened())
            switch.performClick(); bench.idle(); assertTrue(set.on)
            // Changed in their window: the line follows once it is closed
            set.gauges = listOf(Gauge.DRIFT, Gauge.BATTERY); assertTrue(opened()); assertTrue("${said()}", a.getString(R.string.sg_t_drift) + ", " + a.getString(R.string.vh_battery) in said())
            switch.performClick(); bench.idle(); assertFalse(set.on); assertFalse("off opens nothing", opened()); assertTrue("${said()}", a.getString(R.string.st_off) in said())
            line.performClick(); bench.idle(); assertTrue(opened()); assertFalse("looking turns nothing on", set.on)
        } finally { sc.pause().stop().destroy() }
    }

    @Test fun asChosen() {
        for (bar in listOf(1, 2)) for (on in listOf(false, true)) {
            prefs.raw.edit().clear().putInt("home_style", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
            prefs.barSide = bar
            set.gauges = listOf(Gauge.DRIFT, Gauge.CONSUMPTION); set.on = on
            val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
            try {
                val a = c.get(); bench.idle(1); layoutActivity(a)
                assertEquals("bar $bar $on", if (on) 1 else 0, gauges(a.window.decorView).size); assertEquals(!on, tyresSeen(a.window.decorView))
                assertEquals(if (on) a.getString(R.string.sg_t_drift) + ", " + a.getString(R.string.wc_consumption) else a.getString(R.string.st_off), GaugePopup.summary(a))
            } finally { c.pause().stop().destroy() }
        }
    }

    /** Each side opens again on the tab it was left on, with gauges only. */
    @Test fun theLastTabOnlyWithGauges() {
        for (on in listOf(true, false)) {
            prefs.raw.edit().clear().putInt("home_style", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
            if (on) PowerGaugeTextTest.choose(prefs, Gauge.ARC)
            fun page(test: (VehicleActivity, View) -> Unit) {
                val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
                try { val a = c.get(); bench.idle(1); layoutActivity(a); test(a, a.window.decorView) } finally { c.pause().stop().destroy() }
            }
            fun tab(root: View, name: Int) = SimpleHomeBench.shown(root).first { it.isClickable && it.contentDescription == root.context.getString(name) }
            fun open(root: View, name: Int) = (tab(root, name) as android.view.ViewGroup).let { t -> (0 until t.childCount).map(t::getChildAt).filterIsInstance<TextView>().first().currentTextColor }
            var usual = 0
            page { a, root ->
                usual = open(root, R.string.wc_driving)
                assertEquals("first the usual ones", usual, open(root, if (on) R.string.sg_gauges else R.string.flow_opt_tyres))
                assertFalse(usual == open(root, R.string.tr_filter_trips))
                tab(root, R.string.simple_access).performClick(); tab(root, R.string.tr_filter_trips).performClick(); bench.idle(1)
            }
            page { _, root ->
                assertEquals("gauges $on", on, usual == open(root, R.string.tr_filter_trips))
                assertEquals("gauges $on", !on, usual == open(root, R.string.wc_driving))
                if (on) assertFalse("behind another tab it reads nothing", gauges(root).single().pollingActive)
            }
            // Turned off since: the first tab, nothing broken
            if (on) { set.on = false; page { _, root -> assertEquals(usual, open(root, R.string.wc_driving)) } }
        }
    }

    /** Charging: what goes into the battery, counted up; only plugged in: nothing. Never a peak of the drive. */
    @Test fun chargingPower() {
        val math = app.mg4dash.ui.DriftGaugeMath
        assertEquals(7.2f, math.shownKw(-7.2f, plugged = true, charging = true), 0f)
        assertEquals(0f, math.shownKw(-7.2f, plugged = true, charging = false), 0f)
        assertEquals(0f, math.shownKw(1.1f, plugged = true, charging = true), 0f)
        assertEquals(-30f, math.shownKw(-30f, plugged = false, charging = false), 0f)
        assertEquals(0f, math.shownKw(null, plugged = true, charging = true), 0f)
        val (_, page) = openDriving()
        page.gauge.stillAt(DriftGaugeTelemetry(kw = -87f, amps = -223f, plugged = true, charging = true))
        assertEquals(87f, page.gauge.currentShownKw, 0f)
    }

    /**
     * Nothing behind a gauge but its card: whatever the colours chosen, no hue and no light in its middle. Each is drawn on its card,
     * and most of its middle is still the card's own colour, to the last bit.
     */
    @Test fun theMiddleIsTheCard() {
        for (light in listOf(false, true)) {
            val (_, page) = openDriving(light = light); val c = page.context
            val back = app.mg4dash.ui.simplePaneColour(c)
            fun exact(w: Int) = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
            fun <T : View> T.at() = apply { measure(exact(588), exact(584)); layout(0, 0, 588, 584) }
            val dial = app.mg4dash.ui.DriftPowerGaugeView(c).at(); val simple = app.mg4dash.ui.SimpleGaugeView(c).at()
            val bmp = Bitmap.createBitmap(588, 584, Bitmap.Config.ARGB_8888); val bad = ArrayList<String>()
            // The Liquid orb is a ball: what is in it is the gauge itself
            for (g in Gauge.entries - Gauge.ORB) for (t in app.mg4dash.ui.ColourTheme.entries) for (kw in listOf(0f, 148.6f, -48.4f)) {
                val theme = app.mg4dash.ui.GaugeLook().with(t).theme(g, 4)
                val v: View = if (g.dial) dial.apply { stillTheme(theme); stillAt(DriftGaugeTelemetry(kw = kw, amps = kw * 2.6f, consPer100 = 16.4f)) }
                    else simple.apply { kind = g.kind; this.theme = theme; snapshot = GaugeSnapshot(powerKw = kw, consPer100 = 16.4f, tripAvgPer100 = 15.6f, socPercent = 62f) }
                bmp.eraseColor(back); v.draw(Canvas(bmp))
                val middle = (220 until 368 step 3).flatMap { x -> (180 until 400 step 3).map { y -> bmp.getPixel(x, y) } }
                val share = middle.count { it == back } * 100 / middle.size
                if (share < 50) bad += "light $light $g $t $kw kW: $share % of the card"
            }
            bmp.recycle(); assertTrue(bad.joinToString("\n"), bad.isEmpty())
        }
    }

    /** No frame of its own: along its four sides the gauge is its card. */
    @Test fun theEdgesAreTheCard() {
        for (light in listOf(false, true)) {
            val (_, page) = openDriving(light = light)
            val back = app.mg4dash.ui.simplePaneColour(page.context)
            for (v in listOf<View>(page.gauge, openDriving(light = light, chosen = listOf(Gauge.CONSUMPTION)).second.simple)) {
                val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); bmp.eraseColor(back); v.draw(Canvas(bmp))
                fun near(c: Int) = listOf(16, 8, 0).all { kotlin.math.abs((c shr it and 255) - (back shr it and 255)) <= 6 }
                for (i in 0..20) {
                    val x = (v.width - 1) * i / 20; val y = (v.height - 1) * i / 20
                    for ((px, py) in listOf(x to 0, x to v.height - 1, 0 to y, v.width - 1 to y)) assertTrue("light $light ${v.javaClass.simpleName} $px,$py ${Integer.toHexString(bmp.getPixel(px, py))}", near(bmp.getPixel(px, py)))
                }
                bmp.recycle()
            }
        }
    }

    /**
     * A gauge is on a card as the other panes are, in both styles, by day and by night: of the same size at the same height, with the
     * same background. Also after a swipe from the tyres, which were what was seen when the page was built.
     */
    @Test fun onACardLikeTheOthers() {
        for (soft in listOf(false, true)) for (light in listOf(false, true)) for (fromTyres in listOf(false, true)) {
            val at = "soft $soft light $light from the tyres $fromTyres"
            prefs.raw.edit().clear().putInt("home_style", 1).putInt("theme_style", if (soft) 2 else 1).putInt("theme_mode", if (light) 2 else 1).putBoolean("tutorial_shortcuts_seen", true).commit()
            PowerGaugeTextTest.choose(prefs, Gauge.LIVE); if (fromTyres) set.onTyres = true
            val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
            try {
                val a = c.get(); bench.idle(1); layoutActivity(a); bench.idle(1)
                val page = PowerGaugeTextTest.gauges(a.window.decorView)!!; if (fromTyres) { assertTrue(at, page.onTyres); swipe(page, 0f, -250f); layoutActivity(a) }
                assertTrue("$at: on it", page.card.isShown && listOf<View>(page.gauge, page.simple).single { it.isShown }.parent === page.card); val middle = a.simpleView!!.middle
                val card = SimpleHomeBench.at(page.card); val other = SimpleHomeBench.at(middle)
                assertEquals("$at: as high and as wide", listOf(other.top, other.bottom), listOf(card.top, card.bottom)); assertEquals(at, other.width().toFloat(), card.width().toFloat(), 1.5f)
                fun looks(v: View): List<Int> { val b = Bitmap.createBitmap(588, 584, Bitmap.Config.ARGB_8888); val was = v.background.bounds.let { android.graphics.Rect(it) }; v.background.setBounds(0, 0, 588, 584); v.background.draw(Canvas(b)); v.background.setBounds(was)
                    return (0 until 588 step 7).flatMap { x -> (0 until 584 step 7).map { y -> b.getPixel(x, y) } } + (0 until 40).map { b.getPixel(it, 0) }.also { b.recycle() } }
                assertEquals("$at: the same background", looks(middle), looks(page.card)); assertEquals(at, middle.elevation, page.card.elevation, 0f)
                assertTrue("$at: a card to be seen", looks(page.card).toSet().size > 1)
            } finally { c.pause().stop().destroy() }
        }
    }

    /** The gauge and nothing else over the tyres. */
    @Test fun theGaugeFillsItsPaneAndPollingStopsOnHide() {
        val (a, page) = openDriving()
        assertTrue("polling running while visible", page.pollingActive)
        assertTrue("nothing but the gauges", all(page).none { it is TextView && it.isShown })
        assertEquals("the whole pane", listOf(page.width, page.height), listOf(page.gauge.width, page.gauge.height))
        val pane = page.parent as View
        assertEquals("no margin around", listOf(pane.width, pane.height), listOf(page.width, page.height))
        assertTrue("${page.width} x ${page.height}", page.height > 560 && page.width > 560)
        assertTrue(a.window.decorView.isShown)

        page.shown(false)
        assertFalse("polling cancelled when hidden", page.pollingActive)
    }

    @Test fun pollingStopsOnAnotherTab() {
        prefs.raw.edit().clear().putInt("home_style", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
        PowerGaugeTextTest.choose(prefs, Gauge.ARC)
        val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
        try {
            val a = c.get()
            bench.idle(1)
            repeat(2) { ClimatePageBench.layout(a.window.decorView) }

            val page = PowerGaugeTextTest.gauges(a.window.decorView)!!
            bench.idle(1)
            assertTrue("polling running while on the Tyres tab", page.pollingActive)
            draw(page.gauge)

            val other = SimpleHomeBench.shown(a.window.decorView).first {
                it.isClickable && SimpleHomeBench.at(it).top >= 600 && it.contentDescription == a.getString(R.string.tr_filter_trips)
            }
            assertTrue(other.performClick())
            bench.idle(1)
            assertFalse("polling stops when switching to the Trips tab", page.pollingActive)
        } finally {
            c.pause().stop().destroy()
        }
    }

    @Test fun usualPaneUnlessChosen() {
        assertFalse("off by default", set.on)
        val (a, _) = openDriving()
        prefs.raw.edit().clear().putInt("home_style", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
        val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
        controllers += c
        bench.idle(1)
        val views = all(c.get().window.decorView)
        assertTrue("no gauge", views.none { it is SimpleDrivingPage })
        assertTrue("usual pane", views.any { it is TextView && it.text.toString() == a.getString(R.string.vh_drive_mode) })
    }

    /** Spurious BMS current readings outside -600..1200 A are rejected before scaling or peak tracking. */
    @Test fun spuriousBmsCurrentIsClamped() {
        val (_, page) = openDriving(chosen = listOf(Gauge.ARC))
        @Suppress("UNCHECKED_CAST")
        val mock = org.robolectric.util.ReflectionHelpers.getField<MutableMap<Int, Number>>(app.mg4dash.car.CarProps, "mock")
        val prevVol = mock[app.mg4dash.car.CarProps.BMS_PACK_VOL]
        val prevCrnt = mock[app.mg4dash.car.CarProps.BMS_PACK_CRNT]
        try {
            val beforeScale = prefs.raw.getFloat("power_scale_kw", -1f)
            bench.car.value = bench.car.value.copy(speedKmh = 60f, chargeStatus = 0)
            mock[app.mg4dash.car.CarProps.BMS_PACK_VOL] = 400f
            page.shown(false)
            mock[app.mg4dash.car.CarProps.BMS_PACK_CRNT] = 0f
            kotlinx.coroutines.runBlocking { page.pollTelemetryOnce() }
            page.gauge.resetSessionPeaks()

            // Out-of-range positive and negative spikes
            for (badAmps in listOf(2500f, -900f, Float.NaN, Float.POSITIVE_INFINITY)) {
                mock[app.mg4dash.car.CarProps.BMS_PACK_CRNT] = badAmps
                kotlinx.coroutines.runBlocking { page.pollTelemetryOnce() }
                assertEquals("spike $badAmps must not widen power_scale_kw", beforeScale, prefs.raw.getFloat("power_scale_kw", -1f), 0f)
                assertEquals("spike $badAmps must not set target power", 0f, page.gauge.currentTargetKw, 0.01f)
                assertEquals("spike $badAmps must not set peak draw", 0f, page.gauge.sessionPeakKw, 0.01f)
            }

            // Valid reading in range is accepted
            mock[app.mg4dash.car.CarProps.BMS_PACK_CRNT] = 300f
            kotlinx.coroutines.runBlocking { page.pollTelemetryOnce() }
            assertEquals(120f, page.gauge.currentTargetKw, 0.5f)
            assertEquals(120f, page.gauge.sessionPeakKw, 0.5f)
        } finally {
            if (prevVol != null) mock[app.mg4dash.car.CarProps.BMS_PACK_VOL] = prevVol else mock.remove(app.mg4dash.car.CarProps.BMS_PACK_VOL)
            if (prevCrnt != null) mock[app.mg4dash.car.CarProps.BMS_PACK_CRNT] = prevCrnt else mock.remove(app.mg4dash.car.CarProps.BMS_PACK_CRNT)
        }
    }

    /** When VehiclePage is hosted inline inside MainActivity, long-pressing opens GaugePopup and leaving closes it. */
    @Test fun inlineVehicleSupportsGaugePopup() {
        prefs.raw.edit().clear().putInt("home_style", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
        PowerGaugeTextTest.choose(prefs, Gauge.ARC)
        val c = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        try {
            val a = c.get()
            bench.idle(1)
            assertTrue("Vehicle opens inline", a.showPage(app.mg4dash.ui.Dock.Page.VEHICLE))
            bench.idle(1)
            repeat(2) { ClimatePageBench.layout(a.window.decorView) }
            val page = PowerGaugeTextTest.gauges(a.window.decorView)!!
            assertTrue("long press opens GaugePopup inline", page.gauge.performLongClick())
            bench.idle(1)
            assertTrue("GaugePopup is open over MainActivity", GaugePopup.on(a) != null)

            @Suppress("DEPRECATION")
            a.onBackPressed()
            bench.idle(1)
            assertTrue("Back closes GaugePopup without leaving Vehicle", GaugePopup.on(a) == null && a.currentPage == app.mg4dash.ui.Dock.Page.VEHICLE)

            assertTrue("long press reopens GaugePopup inline", page.gauge.performLongClick())
            bench.idle(1)
            assertTrue("GaugePopup reopened", GaugePopup.on(a) != null)
            assertTrue("Return to Home", a.showPage(app.mg4dash.ui.Dock.Page.HOME))
            bench.idle(1)
            assertTrue("Switching away from inline Vehicle closes GaugePopup", GaugePopup.on(a) == null)
        } finally {
            c.pause().stop().destroy()
        }
    }
}
