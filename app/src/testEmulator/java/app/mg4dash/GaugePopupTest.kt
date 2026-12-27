package app.mg4dash

import android.os.Looper
import android.view.View
import android.widget.TextView
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.Prefs
import app.mg4dash.ui.ColourTheme
import app.mg4dash.ui.Gauge
import app.mg4dash.ui.GaugePart
import app.mg4dash.ui.GaugePopup
import app.mg4dash.ui.GaugeSet
import app.mg4dash.ui.SimpleDrivingPage
import app.mg4dash.ui.Themes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

/** The gauges' window over the settings: every choice in one place, seen at once on the gauge beside it; everything fits in every language. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class GaugePopupTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())
    private val set get() = GaugeSet(prefs)

    @After fun off() { Themes.recreateForTest = null }

    /** The window open on its screen, built again when the screen is. */
    class Open(private val c: org.robolectric.android.controller.ActivityController<out android.app.Activity>) {
        var rebuilt = 0
        val a: android.app.Activity get() = c.get()
        val page: View get() = a.window.decorView
        internal val popup: GaugePopup? get() = GaugePopup.on(a)
        val box: View get() = popup!!.getChildAt(0)
        fun s(res: Int, vararg with: Any): String = a.getString(res, *with)
        fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
        fun lay() = repeat(2) { ClimatePageBench.layout(page); pass(20) }
        fun views() = ClimatePageBench.all(box).filter { it.isShown }
        fun texts() = views().filterIsInstance<TextView>()
        fun gauges() = ClimatePageBench.all(page).filterIsInstance<SimpleDrivingPage>().filter { it.isShown }
        /** What is touched when [label] is: the text itself, the card or the line it is in. */
        fun key(label: String): View {
            var v: View? = views().firstOrNull { it.contentDescription == label && it.hasOnClickListeners() } ?: texts().last { it.text.toString() == label }
            while (v != null && v.isEnabled && !v.hasOnClickListeners()) v = v.parent as? View
            return v!!
        }
        fun press(res: Int) = press(s(res))
        fun press(label: String) { key(label).performClick(); lay() }
        fun has(res: Int) = texts().any { it.text.toString() == s(res) }
        fun hold(res: Int) { assertTrue(views().first { it.contentDescription == s(res) && it.isLongClickable }.performLongClick()); lay() }
        /** A finger down on the page at [x], [y], and up again [ms] later. */
        fun touch(x: Float, y: Float, ms: Long) {
            val t = android.os.SystemClock.uptimeMillis()
            fun send(action: Int) = android.view.MotionEvent.obtain(t, android.os.SystemClock.uptimeMillis(), action, x, y, 0).let { page.dispatchTouchEvent(it); it.recycle() }
            send(android.view.MotionEvent.ACTION_DOWN); pass(ms); send(android.view.MotionEvent.ACTION_UP); lay()
        }
    }

    companion object {
        /** The window over the settings, or with [held] that gauge's small one over the Vehicle page; [before] sets what was chosen. */
        fun window(light: Boolean = false, classic: Boolean = false, held: Gauge? = null, style: Int = if (light) 1 else 2, before: (GaugeSet) -> Unit = { it.gauges = listOf(Gauge.DRIFT, Gauge.WAVES, Gauge.BATTERY); it.on = true }, test: (Open) -> Unit) {
            val prefs = Prefs(RuntimeEnvironment.getApplication())
            prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).putInt("home_style", 1).putInt("bar_side", 1).putInt("vehicle_layout", if (classic) 2 else 1)
                .putInt("theme_style", style).putInt("theme_mode", if (light) 2 else 1).commit()
            before(GaugeSet(prefs))
            val on = if (held == null) SettingsActivity::class.java else VehicleActivity::class.java
            val c = Robolectric.buildActivity(on, android.content.Intent(RuntimeEnvironment.getApplication(), on)).setup().visible()
            try {
                val w = Open(c)
                // Built again as Android does it, said to the page
                Themes.recreateForTest = { w.rebuilt++; it.window.decorView.post { org.robolectric.util.ReflectionHelpers.setField(android.app.Activity::class.java, it, "mChangingConfigurations", true); c.recreate() } }
                w.lay(); if (held == null) GaugePopup.open(w.a as SettingsActivity) else GaugePopup.colours(w.a, held); w.lay()
                test(w)
                w.popup?.close()
            } finally { Themes.recreateForTest = null; c.pause().stop().destroy() }
        }
    }

    /** A touch on a gauge has it or not; the one just added is seen at once, and the last one stays. */
    @Test fun whichOnes() = window { w ->
        assertEquals("one beside the choices", 1, w.gauges().size)
        w.press(R.string.sg_t_orb); assertEquals(listOf(Gauge.WAVES, Gauge.ORB, Gauge.DRIFT, Gauge.BATTERY), set.gauges)
        assertEquals("the one just ticked", Gauge.ORB, set.now)
        w.press(R.string.sg_t_orb); assertEquals("ticked off", listOf(Gauge.WAVES, Gauge.DRIFT, Gauge.BATTERY), set.gauges); assertEquals(Gauge.WAVES, set.now)
        for (g in listOf(R.string.sg_t_drift, R.string.sg_t_waves, R.string.vh_battery)) w.press(g)
        assertEquals("the last one stays", listOf(Gauge.BATTERY), set.gauges)
        assertEquals("no page built again for a gauge", 0, w.rebuilt)
        for (p in w.gauges()) assertEquals(Gauge.BATTERY.kind, p.kind)
    }

    /** On or off, with how to see them; in the settings all along. */
    @Test fun onAndOff() = window(before = {}) { w ->
        assertFalse("off until chosen", set.on); assertTrue("something to see all the same", w.gauges().single().demo); assertTrue("said how, before they are on", w.has(R.string.sg_where_tyres))
        w.press(R.string.sg_gauges); assertTrue(set.on); w.press(R.string.sg_gauges); assertFalse(set.on)
        w.press(R.string.sg_undo); assertTrue(set.on); w.press(R.string.sg_undo); assertFalse(set.on)
        w.press(R.string.chg_history); assertTrue("a gauge chosen while they are off", set.on && Gauge.HISTORY in set.gauges)
        assertEquals("nothing built again", 0, w.rebuilt); assertNull("no other screen", shadowOf(w.a).nextStartedActivity); assertEquals(1, w.gauges().size)
    }

    /** A theme changes the lit power in each drive mode and the accents of all the gauges, and nothing of the app around them. */
    @Test fun aThemeForAllTheGauges() = window { w ->
        prefs.themeAccent = 4; val built = w.rebuilt
        assertTrue("the first one as it was", w.key(w.s(R.string.br_original)).isSelected)
        for (t in ColourTheme.entries.drop(1) + ColourTheme.ORIGINAL) {
            val before = Themes.select(w.a)
            w.press(t.nameRes); w.lay()
            assertEquals(t, set.look.theme); assertNotNull("still open", w.popup)
            assertEquals("$t: the app's own colour", 4, prefs.themeAccent); assertEquals("$t: the page's buttons", before, Themes.select(w.a)); assertEquals("nothing to build again", built, w.rebuilt); assertTrue(w.key(w.s(t.nameRes)).isSelected)
            assertEquals("$t: seen at once", set.look.theme(set.now, app.mg4dash.car.CarBridge.state.value.driveMode), w.gauges().single().activeTheme())
            assertEquals(1, ColourTheme.entries.count { w.key(w.s(it.nameRes)).isSelected })
        }
    }

    /** All the gauges have a theme and nothing more: the app's own colour and Random are not there. */
    @Test fun themesOnlyForAll() = window { w ->
        assertEquals("the lit power follows the drive mode by itself", 5, listOf(2, 3, 4, 6, 7).map { set.look.theme(Gauge.DRIFT, it).cruise }.toSet().size)
        val was = prefs.themeAccent; w.press(R.string.sg_c_emerald); assertEquals(ColourTheme.EMERALD, set.look.theme); assertEquals(was, prefs.themeAccent)
        for (gone in listOf(R.string.st_tab_home, R.string.st_theme_accent, R.string.sr_random, R.string.dm_eco, R.string.dm_sport, R.string.sh_more)) assertFalse(w.has(gone))
    }

    /** A gauge held while they are off is seen beside its options, and nothing is turned on. */
    @Test fun heldWhileOff() = window(before = { it.gauges = listOf(Gauge.ARC, Gauge.DRIFT); it.now = Gauge.DRIFT }) { w ->
        w.hold(R.string.sg_t_arc); w.press(R.string.sg_peak_pin); w.press(R.string.sg_c_violet); assertEquals(Gauge.ARC.kind, w.gauges().single().kind)
        w.press(R.string.tu_done); assertEquals(Gauge.DRIFT, set.now); assertFalse(set.on)
    }

    /** A gauge held has a theme of its own: the others keep theirs, and it keeps its own whatever is chosen for all. */
    @Test fun aGaugeHeld() = window { w ->
        val before = set.look; fun mode() = app.mg4dash.car.CarBridge.state.value.driveMode
        w.hold(R.string.sg_t_waves)
        assertTrue(w.has(R.string.sg_t_waves) && w.has(R.string.tu_done)); assertFalse("nothing for all the gauges meanwhile", w.has(R.string.sg_t_orb) || w.has(R.string.sg_gauges))
        assertEquals("neither ticked nor unticked", listOf(Gauge.WAVES, Gauge.DRIFT, Gauge.BATTERY), set.gauges); assertEquals("seen on the page too", Gauge.WAVES, set.now)
        assertTrue(w.key(w.s(R.string.sg_same)).isSelected)
        for (t in ColourTheme.entries.drop(1)) {
            w.press(t.nameRes); assertEquals(t, set.look.themeOf(Gauge.WAVES)); assertEquals(ColourTheme.ORIGINAL, set.look.theme); assertTrue(w.key(w.s(t.nameRes)).isSelected); assertFalse(w.key(w.s(R.string.sg_same)).isSelected)
            assertEquals("seen at once", set.look.theme(Gauge.WAVES, mode()), w.gauges().first().activeTheme())
        }
        for (g in Gauge.entries - Gauge.WAVES) assertEquals("$g", before.theme(g, 3), set.look.theme(g, 3))
        w.press(R.string.tu_done); assertTrue("back to the gauges", w.has(R.string.sg_t_orb) && w.has(R.string.sg_hold))
        w.press(R.string.sg_c_emerald); assertEquals("its own stays", ColourTheme.VIOLET, set.look.themeOf(Gauge.WAVES)); assertEquals(ColourTheme.EMERALD, set.look.themeOf(Gauge.DRIFT))
        // The same as all the others again, undone, and Back to the gauges
        // The small graph under one of them: beside its colours, seen at once, and undone like them
        w.hold(R.string.sg_t_waves); w.press(R.string.sg_strip_hv); assertEquals(app.mg4dash.ui.Strip.BATTERY, set.look.stripOf(Gauge.WAVES)); assertEquals(app.mg4dash.ui.Strip.BATTERY, w.gauges().single().activeTheme().strip)
        assertEquals("its colours stay", ColourTheme.VIOLET, set.look.themeOf(Gauge.WAVES)); w.press(R.string.sg_undo); assertEquals(app.mg4dash.ui.Strip.OFF, set.look.stripOf(Gauge.WAVES))
        w.press(R.string.sg_peak_pin); assertTrue(set.look.peakOf(Gauge.WAVES) && w.gauges().single().activeTheme().peak && w.key(w.s(R.string.sg_peak_pin)).isSelected); assertFalse(set.look.peakOf(Gauge.ARC)); w.press(R.string.sg_peak_pin); assertFalse(set.look.peakOf(Gauge.WAVES)); w.press(R.string.tu_done)
        w.hold(R.string.sg_t_waves); w.press(R.string.sg_same); assertEquals(ColourTheme.EMERALD, set.look.themeOf(Gauge.WAVES)); assertTrue(set.look.own.isEmpty()); w.press(R.string.sg_undo); assertEquals(ColourTheme.VIOLET, set.look.themeOf(Gauge.WAVES))
        (w.a as androidx.activity.ComponentActivity).onBackPressedDispatcher.onBackPressed(); w.lay(); assertNotNull(w.popup); assertTrue(w.has(R.string.sg_t_orb))
        // One that is not ticked: seen while its theme is chosen
        w.hold(R.string.sg_t_arc); w.press(R.string.sg_c_amber); assertEquals("seen all the same", set.look.theme(Gauge.ARC, mode()), w.gauges().single().activeTheme()); assertFalse(Gauge.ARC in set.gauges)
    }

    /** Held on the page itself: its themes at once, and nothing else once done. A touch or a swipe is not that. */
    @Test fun heldOnThePage() = window(held = Gauge.ARC) { w ->
        w.popup!!.close(); w.lay(); val there = w.gauges().single(); set.now = Gauge.WAVES; there.refreshOptions()
        val at = SimpleHomeBench.at(there)
        w.touch(at.exactCenterX(), at.exactCenterY(), 80); assertNull("a touch does nothing", w.popup)
        w.touch(at.exactCenterX(), at.exactCenterY(), 900); assertNotNull(w.popup); assertTrue(w.has(R.string.sg_t_waves) && w.has(R.string.sg_same)); assertTrue(w.gauges().all { it.demo })
        w.press(R.string.sg_c_emerald); assertEquals(ColourTheme.EMERALD, set.look.themeOf(Gauge.WAVES)); assertEquals("seen on the page", set.look.theme(Gauge.WAVES, app.mg4dash.car.CarBridge.state.value.driveMode), there.activeTheme())
        w.press(R.string.tu_done); assertNull("back to the page", w.popup); assertFalse(w.a.isFinishing); assertTrue(w.gauges().none { it.demo })
    }

    /** The names on the pills are read, all along the shade under them. */
    @Test fun whatIsOnAPillIsRead() {
        val shades = ColourTheme.entries.map { t -> val look = app.mg4dash.ui.GaugeLook().with(t); listOf(look.colourOf(GaugePart.NORMAL, Gauge.ARC), look.colourOf(GaugePart.NEEDLE_COLOUR, Gauge.ARC)) } +
            Themes.accentDots(RuntimeEnvironment.getApplication()).toList().map { listOf(it) } + listOf(listOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), listOf(0xFFFF0000.toInt(), 0xFF00FFFF.toInt()))
        for (colours in shades) {
            val (shade, ink) = GaugePopup.inked(colours)
            for ((a, b) in shade.toList().zipWithNext()) for (k in 0..4) assertTrue("$colours", androidx.core.graphics.ColorUtils.calculateContrast(ink, androidx.core.graphics.ColorUtils.blendARGB(a, b, k / 4f)) >= 4.2)
        }
        val blue = 0xFF339DFF.toInt(); assertEquals("as chosen when it can be read", blue, GaugePopup.inked(listOf(blue)).first[0])
    }

    /** Random: another theme each time for the gauge held and for it alone, seen at once; Undo goes back one touch at a time. */
    @Test fun randomForOneGauge() = window(before = { it.gauges = listOf(Gauge.DRIFT, Gauge.BATTERY); it.on = true; it.look = it.look.with(ColourTheme.AMBER) }) { w ->
        assertFalse(w.key(w.s(R.string.sg_undo)).isEnabled); val accent = prefs.themeAccent
        w.hold(R.string.sg_t_drift); val states = mutableListOf(set.all); val seen = mutableSetOf<ColourTheme>()
        repeat(12) {
            w.press(R.string.sr_random); val now = set.all; val was = states.last()
            assertNotEquals("another one", was.look.themeOf(Gauge.DRIFT), now.look.themeOf(Gauge.DRIFT)); seen += now.look.themeOf(Gauge.DRIFT)
            assertEquals("the gauges and what is for all stay", states.first(), now.copy(look = now.look.with(Gauge.DRIFT, null))); for (g in Gauge.entries - Gauge.DRIFT) assertEquals("$g", ColourTheme.AMBER, now.look.themeOf(g))
            assertTrue("said which", w.key(w.s(now.look.themeOf(Gauge.DRIFT).nameRes)).isSelected); assertEquals("not the app's own colour", accent, prefs.themeAccent)
            assertEquals("seen at once", now.look.theme(Gauge.DRIFT, app.mg4dash.car.CarBridge.state.value.driveMode), w.gauges().single().activeTheme())
            states += now
        }
        assertTrue("$seen", seen.size > 2)
        w.press(R.string.tu_done); w.press(R.string.sg_t_orb); states += set.all
        for (state in states.dropLast(1).reversed()) { w.press(R.string.sg_undo); assertEquals(state, set.all) }
        assertFalse("nothing left to undo", w.key(w.s(R.string.sg_undo)).isEnabled)
    }

    /** The gauge beside the choices is on a card too, with the outline of the ones there. */
    @Test fun thePreviewIsOnACard() = window { w ->
        val page = w.gauges().single(); assertEquals(listOf(page.width, page.height), listOf(page.card.width, page.card.height))
        val b = android.graphics.Bitmap.createBitmap(page.width, page.height, android.graphics.Bitmap.Config.ARGB_8888); page.card.background.setBounds(0, 0, b.width, b.height); page.card.background.draw(android.graphics.Canvas(b))
        val fill = b.getPixel(b.width / 2, b.height / 2); assertEquals("its fill", Themes.color(w.a, R.color.panel) ushr 24, fill ushr 24)
        for ((x, y) in listOf(b.width / 2 to 0, b.width / 2 to b.height - 1, 0 to b.height / 2, b.width - 1 to b.height / 2)) assertNotEquals("its outline at $x, $y", fill, b.getPixel(x, y))
    }

    /** The gauge beside the choices: as large as on the page, moving by itself, and a swipe goes to the next one as in the car. */
    @Test fun thePreview() = window { w ->
        val page = w.gauges().single(); val seen = mutableSetOf<Int>()
        assertEquals("its real width", app.mg4dash.ui.simplePaneSize(w.a).first, page.width); assertTrue("${page.height}", page.height > 560)
        val canvas = android.graphics.Canvas(android.graphics.Bitmap.createBitmap(page.width, page.height, android.graphics.Bitmap.Config.ARGB_8888))
        repeat(75) { w.pass(200); page.draw(canvas); seen += page.gauge.currentShownKw.toInt() }
        assertTrue("power and regeneration: $seen", seen.any { it > 120 } && seen.any { it < -30 } && seen.size > 15)
        val at = IntArray(2).also { page.getLocationInWindow(it) }; val t = android.os.SystemClock.uptimeMillis(); val was = set.now
        for (i in 0..9) android.view.MotionEvent.obtain(t, t + i * 20, when (i) { 0 -> android.view.MotionEvent.ACTION_DOWN; 9 -> android.view.MotionEvent.ACTION_UP; else -> android.view.MotionEvent.ACTION_MOVE }, at[0] + 250f, at[1] + 450f - i * 30, 0).let { w.page.dispatchTouchEvent(it); it.recycle() }
        w.pass(100); w.lay(); assertNotEquals(was, set.now); assertFalse("a swipe is nothing to undo", w.key(w.s(R.string.sg_undo)).isEnabled)
        w.touch(960f, 360f, 50); assertNotNull("a touch between two choices", w.popup)
        (w.a as androidx.activity.ComponentActivity).onBackPressedDispatcher.onBackPressed(); w.pass(50)
        assertNull("Back closes it, not the settings", w.popup); assertFalse(w.a.isFinishing); assertFalse("no longer reads anything", page.pollingActive)
        GaugePopup.open(w.a as SettingsActivity); w.lay(); w.touch(20f, 360f, 50); assertNull("a touch beside it closes it", w.popup); assertFalse(w.a.isFinishing)
    }

    /** The small one goes with the page it was opened on. */
    @Test fun goneWithThePage() {
        prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).putInt("home_style", 1).commit(); set.on = true
        val left = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible(); GaugePopup.colours(left.get(), Gauge.ARC); assertNotNull(GaugePopup.on(left.get()))
        left.pause().stop(); assertNull("the page left", GaugePopup.on(left.get())); left.destroy()
    }

    /** Pressing Home stops the Settings preview loop; returning resumes it. */
    @Test fun previewStopsInBackground() {
        prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).putInt("home_style", 1).putInt("bar_side", 1).commit()
        val c = Robolectric.buildActivity(SettingsActivity::class.java).setup().visible()
        try {
            val a = c.get()
            GaugePopup.open(a)
            val popup = GaugePopup.on(a)!!
            val live = ClimatePageBench.all(popup).filterIsInstance<SimpleDrivingPage>().single()
            assertTrue("live preview polls while visible", live.pollingActive)

            c.pause().stop()
            assertFalse("live preview stops when Settings goes to background", live.pollingActive)

            c.start().resume()
            assertTrue("live preview resumes when Settings returns", live.pollingActive)
            popup.close()
            assertFalse("live preview stops when popup closes", live.pollingActive)
        } finally {
            c.pause().stop().destroy()
        }
    }

    /** GaugePictures caps its bitmap cache to MOST entries. */
    @Test fun pictureCacheIsCapped() {
        prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).putInt("home_style", 1).putInt("bar_side", 1).commit()
        val c = Robolectric.buildActivity(SettingsActivity::class.java).setup().visible()
        try {
            val a = c.get()
            val cache = app.mg4dash.ui.GaugePictures(a)
            val holder = android.widget.ImageView(a)
            for (g in Gauge.entries) {
                for (t in ColourTheme.entries) {
                    val look = app.mg4dash.ui.GaugeLook().with(t)
                    cache.put(holder, g, look, large = false)
                    shadowOf(Looper.getMainLooper()).idle()
                }
            }
            assertTrue("exercised more entries than cap", Gauge.entries.size * ColourTheme.entries.size > app.mg4dash.ui.GaugePictures.MOST)
            assertEquals(app.mg4dash.ui.GaugePictures.MOST, cache.cachedCount)
        } finally {
            c.pause().stop().destroy()
        }
    }

    /** The other layout of the Vehicle page has no Tyres tab: it is said. */
    @Test fun theOtherLayout() = window(classic = true) { w -> assertTrue(w.has(R.string.sg_where_desc)); assertFalse(w.has(R.string.sg_where_tyres)) }

    private fun fits() {
        val bad = linkedSetOf<String>()
        for (g in listOf(Gauge.LIVE, Gauge.CONSUMPTION)) window(held = g) { w -> read(w, "held $g", 700, bad) }
        for (light in listOf(false, true)) window(light, classic = light, before = { it.gauges = Gauge.entries; it.on = true }) { w ->
            for (at in listOf("gauges", "live", "consumption")) {
                when (at) {
                    "live" -> w.hold(R.string.sg_t_live)
                    "consumption" -> { w.press(R.string.tu_done); w.hold(R.string.wc_consumption) }
                }
                read(w, at, 1840, bad)
            }
        }
        assertTrue("${bad.size}:\n" + bad.joinToString("\n"), bad.isEmpty())
    }
    private fun read(w: Open, at: String, wide: Int, bad: MutableSet<String>) {
        val room = SimpleHomeBench.at(w.box)
        assertTrue("$room", room.top >= 0 && room.bottom <= 720 && room.width() == wide)
        for (t in w.texts().filter { it.text.isNotEmpty() }) {
            if (t.textSize < 19.9f) bad += "$at ${t.text}: ${t.textSize}"
            val l = t.layout ?: continue
            if (l.lineCount > t.maxLines || (0 until l.lineCount).any { l.getEllipsisCount(it) > 0 }) bad += "$at ${t.text}: cut, ${l.lineCount} lines"
            if (l.height > t.height - t.compoundPaddingTop - t.compoundPaddingBottom + 1) bad += "$at ${t.text}: ${l.height} high in ${t.height}"
            if ((0 until l.lineCount).any { l.getLineWidth(it) > t.width - t.compoundPaddingLeft - t.compoundPaddingRight + 1 }) bad += "$at ${t.text}: too wide for ${t.width}"
            for (i in 0 until l.lineCount - 1) { val e = l.getLineEnd(i); if (e in 1 until t.text.length && t.text[e - 1].isLetter() && t.text[e].isLetter()) bad += "$at ${t.text}: broken word" }
            if (!room.contains(SimpleHomeBench.at(t))) bad += "$at ${t.text}: out of the popup ${SimpleHomeBench.at(t)}"
        }
        for (v in w.views().filter { it.hasOnClickListeners() && it.isEnabled }) if (v.height < 48 || v.width < 48) bad += "$at ${v.contentDescription}: ${v.width} x ${v.height} to touch"
    }
    @Test fun en() = fits()
    @Config(qualifiers = "fr-w1920dp-h720dp-land-mdpi") @Test fun fr() = fits()
    @Config(qualifiers = "de-w1920dp-h720dp-land-mdpi") @Test fun de() = fits()
    @Config(qualifiers = "es-w1920dp-h720dp-land-mdpi") @Test fun es() = fits()
    @Config(qualifiers = "it-w1920dp-h720dp-land-mdpi") @Test fun it() = fits()
    @Config(qualifiers = "nl-w1920dp-h720dp-land-mdpi") @Test fun nl() = fits()
    @Config(qualifiers = "tr-w1920dp-h720dp-land-mdpi") @Test fun tr() = fits()
    @Config(qualifiers = "cs-w1920dp-h720dp-land-mdpi") @Test fun cs() = fits()
    @Config(qualifiers = "el-w1920dp-h720dp-land-mdpi") @Test fun el() = fits()
}
