package app.mg4dash

import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import app.mg4dash.SimpleHomeBench.all
import app.mg4dash.SimpleHomeBench.at
import app.mg4dash.SimpleHomeBench.home
import app.mg4dash.SimpleHomeBench.shown
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.ui.ConnectionRow
import app.mg4dash.ui.Dock
import app.mg4dash.ui.ProjectionTileCard
import app.mg4dash.ui.SimplePages
import app.mg4dash.ui.SimplePages.Page
import app.mg4dash.ui.SimpleSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Simple home (18/12) with the real font sizes: its places, its pages, what its middle shows, its shortcuts. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class SimpleHomeTest {
    private val bench = SimpleHomeBench
    private val prefs get() = bench.prefs
    @Before fun fresh() = bench.reset()

    private fun swipe(a: MainActivity, x: Int, y: Int, dx: Int) {
        var t = android.os.SystemClock.uptimeMillis(); val t0 = t
        fun send(action: Int, px: Int) { val e = MotionEvent.obtain(t0, t, action, px.toFloat(), y.toFloat(), 0); a.dispatchTouchEvent(e); e.recycle(); t += 20 }
        send(MotionEvent.ACTION_DOWN, x); for (i in 1..8) send(MotionEvent.ACTION_MOVE, x + dx * i / 8); send(MotionEvent.ACTION_UP, x + dx)
        bench.idle(); bench.layout(a)
    }
    private fun tabs(a: MainActivity) = shown(home(a).pane.view).filter { v -> v.isClickable && at(v).top > 570 && Page.entries.any { v.contentDescription == a.getString(it.title) } }

    @Test fun threeEqualColumnsMirroredInRightHandDrive() {
        for (right in listOf(false, true)) {
            bench.reset()
            val a = bench.open { putBoolean("force_rhd", right) }; val h = home(a)
            fun check(v: View, l: Int, r: Int, t: Int, b: Int, what: String) =
                assertEquals("$what, right $right", if (right) android.graphics.Rect(1920 - r, t, 1920 - l, b) else android.graphics.Rect(l, t, r, b), at(v))
            check(h.pane.view, 121, 708, 12, 708, "pane")
            check((h.pane.view as android.view.ViewGroup).getChildAt(0), 121, 708, 12, 599, "page")
            tabs(a).sortedBy { at(it).left }.let { if (right) it.reversed() else it }.also { assertEquals(3, it.size) }.forEachIndexed { i, v -> val l = 121 + i * 200; check(v, l, l + 187, 612, 708, "tab $i") }
            check(h.header.view, 721, 1308, 612, 708, "time and connections")
            check(h.slot.view, 721, 1308, 12, 599, "middle")
            check(h.slot.tile, 721, 1308, 12, 599, "Android Auto")
            val media = all(a.window.decorView).first { it.isLongClickable && it.height == 587 && it.width == 587 && it !== h.slot.carCard }
            check(media, 1321, 1908, 12, 599, "media")
            shortcuts(a).sortedBy { at(it).left }.let { if (right) it.reversed() else it }.forEachIndexed { i, v -> val l = 1321 + i * 200; check(v, l, l + 187, 612, 708, "shortcut $i") }
            val bar = all(a.window.decorView).first { it.id == R.id.dock && it.width > 0 }
            check(bar, 12, 108, 12, 708, "bar")
        }
    }

    @Test fun theMiddleShowsOneThingInOrder() {
        val a = bench.open(); val s = home(a).slot
        assertEquals(SimpleSlot.Show.WEATHER, s.now)
        bench.nav.value = bench.turn; bench.idle()
        assertEquals(SimpleSlot.Show.GUIDANCE, s.now)
        // The map only while a guidance runs (#238), although MG4Link still has a picture
        bench.look(home(a), ProjectionTileCard.Look.PICTURE)
        bench.nav.value = null; bench.idle()
        assertEquals("guidance over", SimpleSlot.Show.WEATHER, s.now)
        bench.nav.value = bench.turn; bench.idle()
        assertEquals("the picture over the guidance", SimpleSlot.Show.AA, s.now)
        bench.charging(); bench.idle(); bench.layout(a)
        assertEquals("the cable over all", SimpleSlot.Show.CHARGE, s.now)
        assertTrue(bench.texts(s.view).toString(), "Stop the charge" in bench.texts(s.view))
        bench.car.value = bench.car.value.copy(chargeStatus = 0); bench.nav.value = null; bench.idle()
        assertEquals(SimpleSlot.Show.WEATHER, s.now)
    }

    /** MG4Link asks the phone for a picture at the tile's size: whatever is shown, it must not change. */
    @Test fun theAndroidAutoPictureKeepsItsSize() {
        for (n in 0..3) {
            bench.reset()
            val a = bench.open { for (i in 0 until n) putString("sc_${100 + i}", "adb") }; val t = home(a).slot.tile
            val surface = all(t).filterIsInstance<android.view.SurfaceView>().single()
            fun size(what: String) { bench.idle(); bench.layout(a); assertEquals("$n shortcuts, $what", 587 to 587, surface.width to surface.height) }
            size("weather"); bench.nav.value = bench.turn; size("guidance"); bench.charging(); size("charge")
        }
    }

    @Test fun swipeAndTabsChangeThePage() {
        val a = bench.open(); val p = home(a).pane
        assertEquals(Page.CLIMATE, p.page); assertEquals(3, tabs(a).size)
        val set = bench.car.value.driverTemp
        val plus = at(shown(p.view).filterIsInstance<ImageButton>().first { at(it).left > 500 && at(it).top < 60 })
        swipe(a, plus.centerX(), plus.centerY(), -250)
        assertEquals("a swipe to the left: the next one", Page.DRIVING, p.page)
        assertEquals("started on + , it changed nothing", set, bench.car.value.driverTemp)
        swipe(a, 550, 560, -250); assertEquals(Page.ENERGY, p.page)
        swipe(a, 550, 400, -250); assertEquals("the last one stays", Page.ENERGY, p.page)
        swipe(a, 300, 400, 250); assertEquals(Page.DRIVING, p.page)
        tabs(a).last().performClick(); assertEquals(Page.ENERGY, p.page)
        assertEquals("the page's tab alone lit", listOf(false, false, true), tabs(a).map { it.isSelected })
    }

    @Test fun thePagesChosenAndTheOneAtTheStart() {
        var a = bench.open { putInt("simple_start", 2) }
        assertEquals("at the car's start", Page.ENERGY, home(a).pane.page)
        tabs(a).first().performClick()
        a = bench.open { putInt("simple_start", 2) }
        assertEquals("the home built again keeps the page in sight", Page.CLIMATE, home(a).pane.page)
        bench.reset()
        a = bench.open { putInt("simple_start", 2); putInt("simple_pages", 3) }
        assertEquals("not among the pages any more: the first", Page.CLIMATE, home(a).pane.page); assertEquals(2, tabs(a).size)
        for (p in Page.entries) {
            bench.reset()
            a = bench.open { putInt("simple_pages", p.bit) }
            assertEquals(p, home(a).pane.page); assertEquals("no tabs for one page", 0, tabs(a).size)
        }
        // The last page stays ticked
        SimplePages.toggle(prefs, Page.ENERGY); assertEquals(listOf(Page.ENERGY), SimplePages.chosen(prefs))
        SimplePages.toggle(prefs, Page.CLIMATE); assertEquals(listOf(Page.CLIMATE, Page.ENERGY), SimplePages.chosen(prefs))
        // Changed in the settings: followed on the way back
        home(a).pane.refresh(); bench.layout(a); assertEquals(2, tabs(a).size)
    }

    private fun shortcuts(a: MainActivity) = (shown(a.window.decorView) - all(home(a).pane.view).toSet()).filter { at(it).top == 612 && at(it).height() == 96 && at(it).width() in 186..188 && it.background != null }

    @Test fun threeShortcutsAnEmptyOneIsAPlus() {
        for (n in 0..3) {
            bench.reset()
            val a = bench.open { for (i in 0 until n) putString("sc_${100 + i}", "call|012345678$i|Contact $i") }
            val cells = shortcuts(a)
            assertEquals("always three", 3, cells.size); assertTrue(cells.all { it.isLongClickable && it.isClickable })
            val empty = cells.filter { it.contentDescription == a.getString(R.string.sc_edit) }
            assertEquals("$n chosen", 3 - n, empty.size)
            for (v in empty) {
                org.robolectric.shadows.ShadowDialog.reset(); v.performClick(); bench.idle()
                assertTrue("a touch chooses it", org.robolectric.shadows.ShadowDialog.getLatestDialog()?.isShowing == true)
            }
        }
    }

    /** The lit tab keeps its colour through the home's card styling, and the others their card, also once touched. */
    @Test fun theLitTabStaysLit() {
        for (style in listOf(1, 2)) {
            bench.reset(); val a = bench.open { putInt("theme_style", style) }; bench.idle()
            fun check() = tabs(a).forEach { v ->
                assertEquals("style $style", v.isSelected, v.background != null)
                assertEquals("its card, styled", 0f, (v.parent as View).elevation); org.junit.Assert.assertNotNull((v.parent as View).background)
            }
            check(); tabs(a).first { !it.isSelected }.performClick(); bench.idle(); bench.layout(a); check()
            home(a).onResume(); bench.idle(); bench.layout(a); bench.idle()
            for (c in shortcuts(a)) assertEquals("shortcuts styled again", 0f, c.elevation)
        }
    }

    /** The bar and its lit item: the corners of the blocks, tabs and shortcuts; the other homes keep theirs. */
    @Test fun theBarHasTheBlocksCorners() {
        fun radii(a: MainActivity): List<Float> {
            val bar = all(a.window.decorView).first { it.id == R.id.dock && it.width > 0 } as android.view.ViewGroup
            val lit = (0 until bar.childCount).map { bar.getChildAt(it) }.first { it.isSelected }
            return listOf(bar, lit).map { v -> (v.background.let { if (it is android.graphics.drawable.DrawableContainer) it.current else it } as android.graphics.drawable.GradientDrawable).cornerRadius }
        }
        for ((style, want) in listOf(1 to 14f, 2 to 36f)) {
            bench.reset(); assertEquals("style $style", listOf(want, want), radii(bench.open { putInt("theme_style", style) }))
        }
    }

    /** The bottom row in the 8 languages: no tab nor shortcut name cut. */
    @Test fun theBottomRowFitsInEveryLanguage() {
        for (lang in listOf("en", "fr", "de", "es", "it", "nl", "tr", "cs", "el")) {
            RuntimeEnvironment.setQualifiers("$lang-w1920dp-h720dp-land-mdpi"); bench.reset()
            val a = bench.open { putString("sc_100", "call|0123|Élodie Gjpq") }
            for (m in listOf(2, 3, 4, 6, 7)) {
                bench.car.value = bench.car.value.copy(driveMode = m); bench.idle(); bench.layout(a)
                for (v in tabs(a) + shortcuts(a)) for (t in all(v).filterIsInstance<android.widget.TextView>()) {
                    val room = at(t)
                    assertTrue("$lang $m ${t.text}: height", t.layout.height <= t.height && room.bottom <= 708 && room.top >= 612)
                    assertEquals("$lang $m ${t.text}: cut", 0, (0 until t.lineCount).sumOf { t.layout.getEllipsisCount(it) })
                    assertTrue("$lang $m ${t.text}: width", t.layout.getLineWidth(0) <= t.width + 1 && room.left >= at(v).left && room.right <= at(v).right)
                }
            }
        }
    }

    @Test fun aContactIsKeptWithItsName() {
        bench.open()
        Shortcuts.set(prefs, 100, Shortcuts.Slot.Call("+33 1|02", "Al | ex"))
        assertEquals(Shortcuts.Slot.Call("+33 102", "Al | ex"), Shortcuts.get(prefs, 100))
        prefs.raw.edit().putString("sc_100", "call||x").commit()
        assertEquals(Shortcuts.Slot.Empty, Shortcuts.get(prefs, 100))
    }

    /** The phone, the Wi-Fi and the car's network at first; only what is connected. The old badge is gone. */
    @Test fun connectionIcons() {
        val a = bench.open(); val row = home(a).header.connections
        fun seen() = (0 until row.childCount).map { row.getChildAt(it) }.count { it.visibility == View.VISIBLE && it.width > 0 }
        assertEquals(3, seen())
        prefs.hiddenSimpleIcons = emptySet()
        ConnectionRow::class.java.getDeclaredMethod("applyChoice").apply { isAccessible = true }.invoke(row); bench.layout(a)
        assertEquals("the hotspot off and the empty USB port stay out", 5, seen())
        assertTrue("they hold in the row", (0 until row.childCount).map { row.getChildAt(it) }.filter { it.visibility == View.VISIBLE }.all { it.right <= row.width && it.left >= 0 })
        assertEquals("the other homes' choice untouched", setOf("phone_net"), prefs.hiddenConnectionIcons)
    }

    /** In every language: nothing cut on any page nor in the middle, nothing under 28 sp but the words on the buttons. */
    @Test fun nothingCutInAnyLanguage() {
        val bad = mutableListOf<String>()
        for (l in app.mg4dash.system.AppLanguage.CODES) {
            RuntimeEnvironment.setQualifiers("$l-w1920dp-h720dp-land-mdpi"); bench.reset()
            val a = bench.open { putInt("heated_seats", 1) }; val h = home(a)
            fun check(what: String) {
                bench.idle(); bench.layout(a)
                for (v in listOf(h.pane.view, h.header.view, h.slot.view).flatMap { all(it) } - all(h.slot.tile).toSet())
                    if (v is TextView && v.isShown && v.text.isNotBlank() && (v.height == 0 || v.width == 0 || v.bottom > (v.parent as View).height || v.top < 0)) bad += "$l $what out of its place: ${v.text}"
                for (v in (shown(h.pane.view) + shown(h.header.view) + shown(h.slot.view) - all(h.slot.tile).toSet()).filterIsInstance<TextView>()) {
                    val t = v.layout ?: continue
                    if ((0 until t.lineCount).any { t.getEllipsisCount(it) > 0 } || t.height > v.height - v.paddingTop - v.paddingBottom + 2) bad += "$l $what cut: ${v.text}"
                    var on: View? = v; while (on != null && !on.isClickable) on = on.parent as? View
                    if (v.textSize < 28f && (on == null || on.height > 130)) bad += "$l $what ${v.textSize}: ${v.text}"
                }
            }
            check("climate")
            bench.car.value = bench.car.value.copy(hvacOn = true, autoOn = true, acOn = true, fanSpeed = 4); check("climate AUTO")
            bench.car.value = bench.car.value.copy(hvacOn = true, autoOn = false, acOn = false, recirc = 0); check("climate A/C off + recirc")
            bench.car.value = bench.car.value.copy(hvacOn = true, autoOn = false, acOn = true, recirc = 1)
            tabs(a)[1].performClick(); bench.nav.value = bench.turn; check("driving, guidance")
            tabs(a)[2].performClick(); bench.charging(); check("energy, charge"); bench.charging(v2l = true); check("V2L")
        }
        assertEquals("", bad.joinToString("\n"))
    }

    @Test fun theBarStaysOnTheSideAndWide() {
        val a = bench.open { putBoolean("vertical_dock", false); putBoolean("wide_bar", false) }
        assertTrue(Dock.vertical(a)); assertEquals(96, Dock.barDp(a))
        prefs.homeStyle = 0
        assertFalse(Dock.vertical(a)); assertEquals(72, Dock.barDp(a))
    }

    /** Settings: the pane's row only with Simple, its window ticks the pages and chooses the one at the start. */
    @Test fun theSettingsWindow() {
        fun settings(style: Int): app.mg4dash.settings.SettingsActivity {
            prefs.raw.edit().clear().putInt("home_style", style).commit()
            return org.robolectric.Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get().also { bench.idle() }
        }
        fun row(root: View, text: String): View? { var v: View? = all(root).firstOrNull { it is TextView && it.text.toString() == text }; while (v != null && !v.hasOnClickListeners()) v = v.parent as? View; return v }
        assertEquals(null, row(settings(0).window.decorView, "Left pane"))
        val a = settings(1)
        row(a.window.decorView, "Left pane")!!.performClick(); bench.idle()
        fun window() = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
        row(window(), "Climate")!!.performClick(); assertEquals(listOf(Page.DRIVING, Page.ENERGY), SimplePages.chosen(prefs))
        assertEquals("the first one left", Page.DRIVING, SimplePages.start(prefs))
        row(window(), "Page at start")!!.performClick(); bench.idle()
        row(window(), "Energy")!!.performClick(); bench.idle()
        assertEquals(Page.ENERGY, SimplePages.start(prefs))
    }

    /** MG4Radio copies the bar: told that it is on the side, wide, and Simple home. */
    @Test fun theBarIsToldToRadio() {
        fun told(style: Int): String { prefs.raw.edit().clear().putInt("home_style", style).putInt("theme_style", 1).commit(); return app.mg4dash.ui.Themes.published(RuntimeEnvironment.getApplication()) }
        val standard = told(0).split(",", ";"); val simple = told(1).split(",", ";")
        assertEquals(standard.size, simple.size)
        val changed = standard.indices.filter { standard[it] != simple[it] }
        assertTrue("$standard / $simple", changed == listOf(3, 5, 13) && changed.all { standard[it] == "0" && simple[it] == "1" })
    }

    /** Simple Home climate card: 1 row of 4 cycling buttons without heating, 2 rows (seats + wheel + ECO) with heating; temp and fan stay visible in every mode. */
    @Test fun climateCardLayoutAndCycling() {
        fun climatePage(a: MainActivity): android.view.ViewGroup =
            ((home(a).pane.view.getChildAt(0) as android.view.ViewGroup).getChildAt(0) as android.view.ViewGroup).let { panel ->
                (panel.getChildAt(0) as android.view.ViewGroup).getChildAt(0) as android.view.ViewGroup
            }
        fun buttonRows(page: android.view.ViewGroup): List<android.view.ViewGroup> =
            (0 until page.childCount).map { page.getChildAt(it) }
                .filterIsInstance<android.view.ViewGroup>()
                .filter { g -> g.childCount in 1..4 && (0 until g.childCount).all { g.getChildAt(it).isClickable } && at(g).top > 300 }

        // 1) No heated seats/wheel → 1 row of 4 buttons (Power, Mode, Airflow, Intake); no More
        bench.reset()
        var a = bench.open { putInt("heated_seats", 2) }
        var page = climatePage(a)
        var rows = buttonRows(page)
        assertEquals("only Row 1 without heating", 1, rows.size)
        assertEquals("4 buttons on Row 1", 4, rows[0].childCount)
        assertFalse("More removed", a.getString(R.string.sh_more) in bench.texts(page))

        // 2) With heated seats & wheel → 2 rows: 4 buttons on Row 1 + [Seat L, Wheel, Seat R, ECO] on Row 2
        bench.reset()
        a = bench.open { putInt("heated_seats", 1) }
        page = climatePage(a)
        rows = buttonRows(page)
        assertEquals("2 rows with heating", 2, rows.size)
        assertEquals("4 buttons on Row 1", 4, rows[0].childCount)
        assertEquals("4 buttons on Row 2", 4, rows[1].childCount)
        val power = rows[0].getChildAt(0)
        val mode = rows[0].getChildAt(1) as TextView
        val flow = rows[0].getChildAt(2)
        val recirc = rows[0].getChildAt(3) as android.widget.FrameLayout
        val recircBadge = recirc.getChildAt(1) as TextView
        val seatL = rows[1].getChildAt(0)
        val wheel = rows[1].getChildAt(1)
        val seatR = rows[1].getChildAt(2)
        val eco = rows[1].getChildAt(3) as TextView
        assertEquals(a.getString(R.string.cd_power), power.contentDescription)
        assertEquals(a.getString(R.string.pf_seat_left), seatL.contentDescription)
        assertEquals(a.getString(R.string.cl_wheel_heat), wheel.contentDescription)
        assertEquals(a.getString(R.string.pf_seat_right), seatR.contentDescription)
        assertEquals(a.getString(R.string.cl_eco), eco.text.toString())
        assertTrue("ECO is text-only (no compound icon)", eco.compoundDrawables.all { it == null })

        // Temp & Fan rows stay visible across AUTO, A/C, A/C off, and OFF; AUTO replaces the fan gauge with "AUTO"
        val tempRow = page.getChildAt(0)
        val fanRow = page.getChildAt(2) as android.view.ViewGroup
        val fanGauge = all(fanRow).filterIsInstance<app.mg4dash.ui.SegmentedGauge>().single()
        val fanLabel = all(fanRow).filterIsInstance<TextView>().single()
        for ((hvac, auto, ac) in listOf(Triple(true, true, true), Triple(true, false, true), Triple(true, false, false), Triple(false, false, false))) {
            bench.car.value = bench.car.value.copy(hvacOn = hvac, autoOn = auto, acOn = ac, fanSpeed = 4)
            bench.idle(); bench.layout(a)
            assertEquals("temp visible for $hvac/$auto/$ac", View.VISIBLE, tempRow.visibility)
            assertEquals("fan visible for $hvac/$auto/$ac", View.VISIBLE, fanRow.visibility)
            if (hvac && auto) {
                assertEquals("gauge hidden in AUTO", View.GONE, fanGauge.visibility)
                assertEquals("AUTO label in AUTO", a.getString(R.string.chip_auto), fanLabel.text.toString())
            } else {
                assertEquals("gauge visible outside AUTO", View.VISIBLE, fanGauge.visibility)
                assertEquals("gauge value for $hvac/$auto", if (hvac) 4 else 0, fanGauge.value)
                assertEquals("fan text for $hvac/$auto", if (hvac) "4" else "0", fanLabel.text.toString())
            }
        }

        // Mode cycling: OFF → AUTO → A/C → A/C off (unselected "A/C") → AUTO
        bench.car.value = bench.car.value.copy(hvacOn = false, autoOn = false, acOn = false)
        bench.idle()
        assertEquals(a.getString(R.string.chip_ac), mode.text.toString()); assertFalse(mode.isSelected)
        mode.performClick(); bench.idle()
        assertEquals(true, bench.car.value.hvacOn); assertEquals(true, bench.car.value.autoOn)
        assertEquals(a.getString(R.string.chip_auto), mode.text.toString()); assertTrue(mode.isSelected)
        mode.performClick(); bench.idle()
        assertEquals(false, bench.car.value.autoOn); assertEquals(true, bench.car.value.acOn)
        assertEquals(a.getString(R.string.chip_ac), mode.text.toString()); assertTrue(mode.isSelected)
        mode.performClick(); bench.idle()
        assertEquals(false, bench.car.value.autoOn); assertEquals(false, bench.car.value.acOn)
        assertEquals(a.getString(R.string.chip_ac), mode.text.toString()); assertFalse(mode.isSelected)
        mode.performClick(); bench.idle()
        assertEquals(true, bench.car.value.autoOn)
        assertEquals(a.getString(R.string.chip_auto), mode.text.toString()); assertTrue(mode.isSelected)

        // Airflow cycling: 0 → 1 → 2 → 3 → 4 → 0, plus 5 (all) and 6 (face + screen) display & cycle back to 0
        bench.car.value = bench.car.value.copy(hvacOn = true, fanDirection = 0)
        bench.idle()
        assertTrue(flow.isSelected)
        assertEquals(a.getString(R.string.cl_face), flow.contentDescription)
        for (expected in listOf(1, 2, 3, 4, 0)) {
            flow.performClick(); bench.idle()
            assertEquals(expected, bench.car.value.fanDirection)
        }
        bench.car.value = bench.car.value.copy(fanDirection = 5); bench.idle()
        assertEquals("${a.getString(R.string.cl_face)} + ${a.getString(R.string.cl_feet)} + ${a.getString(R.string.cl_windshield)}", flow.contentDescription)
        assertEquals(R.drawable.ic_flow_all, flow.tag)
        bench.car.value = bench.car.value.copy(fanDirection = 6); bench.idle()
        assertEquals("${a.getString(R.string.cl_face)} + ${a.getString(R.string.cl_windshield)}", flow.contentDescription)
        assertEquals(R.drawable.ic_flow_face_screen, flow.tag)
        flow.performClick(); bench.idle()
        assertEquals(0, bench.car.value.fanDirection)

        // Recirculation cycling (icon-only + "A" badge for Auto): Outside (1) → Recirculated (0) → Auto (2) → Outside (1)
        bench.car.value = bench.car.value.copy(recirc = 1); bench.idle()
        assertEquals(a.getString(R.string.rc_outer), recirc.contentDescription); assertFalse(recirc.isSelected); assertEquals(View.GONE, recircBadge.visibility)
        recirc.performClick(); bench.idle()
        assertEquals(0, bench.car.value.recirc); assertEquals(a.getString(R.string.rc_inner), recirc.contentDescription); assertTrue(recirc.isSelected); assertEquals(View.GONE, recircBadge.visibility)
        recirc.performClick(); bench.idle()
        assertEquals(2, bench.car.value.recirc); assertEquals(a.getString(R.string.rc_auto), recirc.contentDescription); assertTrue("Auto intake stays highlighted", recirc.isSelected); assertEquals(View.VISIBLE, recircBadge.visibility)
        recirc.performClick(); bench.idle()
        assertEquals(1, bench.car.value.recirc); assertEquals(a.getString(R.string.rc_outer), recirc.contentDescription); assertFalse(recirc.isSelected); assertEquals(View.GONE, recircBadge.visibility)

        // ECO toggle
        bench.car.value = bench.car.value.copy(ecoOn = false); bench.idle()
        assertFalse(eco.isSelected)
        eco.performClick(); bench.idle()
        assertEquals(true, bench.car.value.ecoOn); assertTrue(eco.isSelected)
        eco.performClick(); bench.idle()
        assertEquals(false, bench.car.value.ecoOn); assertFalse(eco.isSelected)
    }

    /** Simple Home climate card long-press popup toggles the heated seats & steering wheel row live on equipped cars, and omits the toggle when unequipped. */
    @Test fun heatingRowCanBeHiddenOnEquippedCar() {
        fun climatePage(a: MainActivity): android.view.ViewGroup =
            ((home(a).pane.view.getChildAt(0) as android.view.ViewGroup).getChildAt(0) as android.view.ViewGroup).let { panel ->
                (panel.getChildAt(0) as android.view.ViewGroup).getChildAt(0) as android.view.ViewGroup
            }
        fun buttonRows(page: android.view.ViewGroup): List<android.view.ViewGroup> =
            (0 until page.childCount).map { page.getChildAt(it) }
                .filterIsInstance<android.view.ViewGroup>()
                .filter { g -> g.childCount in 1..4 && (0 until g.childCount).all { g.getChildAt(it).isClickable } && at(g).top > 300 }
        fun tempBox(page: android.view.ViewGroup): View = (page.getChildAt(0) as android.view.ViewGroup).getChildAt(1)
        fun heatRow(root: View, a: android.content.Context): View? {
            var v: View? = all(root).firstOrNull { it is TextView && it.text.toString() == a.getString(R.string.st_heated) }
            while (v != null && v.tag != app.mg4dash.ui.Rows.TAG_ROW) v = v.parent as? View
            return v
        }

        // 1) Equipped car: 2 rows by default; long-press on temperature opens climate OptionsPopup with the toggle
        bench.reset()
        org.robolectric.shadows.ShadowDialog.reset()
        val a = bench.open { putInt("heated_seats", 1) }
        assertTrue("enabled by default", prefs.simpleHeating)
        var rows = buttonRows(climatePage(a))
        assertEquals("2 rows when enabled", 2, rows.size)
        assertEquals("100 dp row height with 2 rows", 100, rows[0].getChildAt(0).height)

        assertTrue(tempBox(climatePage(a)).performLongClick())
        bench.idle()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertTrue("popup shown", dialog.isShowing)
        val row = heatRow(dialog.window!!.decorView, a)!!

        // Toggle off: live refresh into 1-row 116 dp layout behind the popup
        row.performClick(); bench.idle(); bench.layout(a)
        assertFalse("toggled off", prefs.simpleHeating)
        rows = buttonRows(climatePage(a))
        assertEquals("1 row when hidden", 1, rows.size)
        assertEquals("4 buttons on Row 1", 4, rows[0].childCount)
        assertEquals("116 dp row height with 1 row", 116, rows[0].getChildAt(0).height)

        // Toggle back on: live refresh back to 2 rows
        row.performClick(); bench.idle(); bench.layout(a)
        assertTrue("toggled back on", prefs.simpleHeating)
        rows = buttonRows(climatePage(a))
        assertEquals("2 rows restored", 2, rows.size)
        dialog.dismiss()

        // 2) Car without heated seats/wheel: toggle is NOT shown in the long-press popup
        bench.reset()
        org.robolectric.shadows.ShadowDialog.reset()
        val aNoHeat = bench.open { putInt("heated_seats", 2) }
        assertTrue(tempBox(climatePage(aNoHeat)).performLongClick())
        bench.idle()
        val dialogNoHeat = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertEquals("absent when car has no heating", null, heatRow(dialogNoHeat.window!!.decorView, aNoHeat))
        dialogNoHeat.dismiss()

        // 3) Standard TempCalibration.show() (used outside Simple Home): toggle is NOT shown even when equipped
        org.robolectric.shadows.ShadowDialog.reset()
        prefs.raw.edit().putInt("heated_seats", 1).commit()
        app.mg4dash.ui.TempCalibration.show(a) {}; bench.idle()
        val stdDialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertEquals("absent in standard climate popup", null, heatRow(stdDialog.window!!.decorView, a))
        stdDialog.dismiss()
    }

    private fun swipeVertical(a: MainActivity, x: Int, y: Int, dy: Int) {
        var t = android.os.SystemClock.uptimeMillis(); val t0 = t
        fun send(action: Int, py: Int) { val e = MotionEvent.obtain(t0, t, action, x.toFloat(), py.toFloat(), 0); a.dispatchTouchEvent(e); e.recycle(); t += 20 }
        send(MotionEvent.ACTION_DOWN, y); for (i in 1..8) send(MotionEvent.ACTION_MOVE, y + dy * i / 8); send(MotionEvent.ACTION_UP, y + dy)
        bench.idle(); bench.layout(a)
    }

    @Test fun middleCarouselSwipesHorizontallyAndVerticallyAndPersists() {
        var a = bench.open(); var s = home(a).slot
        assertEquals(SimpleSlot.Show.WEATHER, s.now)
        assertEquals("weather", prefs.simpleCenterFace)
        assertEquals("carBox honours wallpaper translucency", null, (s.carCard.parent as View).getTag(R.id.card_opaque))
        assertEquals("carBox uses FadeOutline.FRONT", app.mg4dash.ui.FadeOutline.FRONT, (s.carCard.parent as View).tag)

        // Horizontal swipe left -> CAR (persisted)
        swipe(a, 1080, 300, -250)
        assertEquals(SimpleSlot.Show.CAR, s.now)
        assertEquals("car", prefs.simpleCenterFace)
        assertTrue("carCard active while shown", SimpleSlot::class.java.getDeclaredField("carCardActive").apply { isAccessible = true }.getBoolean(s))

        // Rebuild home without clearing prefs -> remembers CAR
        a = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().also { bench.last = it }.get()
        bench.idle(); bench.layout(a); s = home(a).slot
        assertEquals(SimpleSlot.Show.CAR, s.now)

        // Vertical swipe up -> WEATHER, vertical swipe down -> CAR, horizontal right -> WEATHER
        swipeVertical(a, 1000, 420, -250)
        assertEquals(SimpleSlot.Show.WEATHER, s.now)
        assertEquals("weather", prefs.simpleCenterFace)
        assertFalse("carCard stopped when hidden", SimpleSlot::class.java.getDeclaredField("carCardActive").apply { isAccessible = true }.getBoolean(s))

        swipeVertical(a, 1000, 200, 250)
        assertEquals(SimpleSlot.Show.CAR, s.now)
        swipe(a, 900, 300, 250)
        assertEquals(SimpleSlot.Show.WEATHER, s.now)
        assertEquals("weather", prefs.simpleCenterFace)
    }

    @Test fun middleCarouselIncludesAndroidAutoWhenAvailableAndReturnsToManualChoice() {
        val a = bench.open(); val s = home(a).slot
        assertEquals(SimpleSlot.Show.WEATHER, s.now)

        // With AA picture live and no guidance: WEATHER -> CAR -> AA -> WEATHER
        bench.look(home(a), ProjectionTileCard.Look.PICTURE); bench.idle()
        assertEquals("AA does not steal focus without nav", SimpleSlot.Show.WEATHER, s.now)
        swipe(a, 1080, 300, -250); assertEquals(SimpleSlot.Show.CAR, s.now)
        swipe(a, 1080, 300, -250); assertEquals(SimpleSlot.Show.AA, s.now)
        swipe(a, 1080, 300, -250); assertEquals(SimpleSlot.Show.WEATHER, s.now)

        // Return to AA, then drop AA picture -> falls back to manual choice (WEATHER)
        swipe(a, 900, 300, 250); assertEquals(SimpleSlot.Show.AA, s.now)
        bench.look(home(a), ProjectionTileCard.Look.FACE); bench.idle()
        assertEquals(SimpleSlot.Show.WEATHER, s.now)
    }

    @Test fun middleCarouselAutoFocusesNavigationAllowsSwipeAwayAndRestoresManualChoice() {
        val a = bench.open(); val s = home(a).slot
        // Manual choice: CAR
        swipe(a, 1080, 300, -250)
        assertEquals(SimpleSlot.Show.CAR, s.now)
        assertEquals("car", prefs.simpleCenterFace)

        // Navigation starts -> auto-switches to GUIDANCE (or AA when picture is live)
        bench.nav.value = bench.turn; bench.idle()
        assertEquals(SimpleSlot.Show.GUIDANCE, s.now)
        bench.look(home(a), ProjectionTileCard.Look.PICTURE); bench.idle()
        assertEquals(SimpleSlot.Show.AA, s.now)

        // User swipes away during navigation -> stays on chosen face across nav updates
        swipe(a, 1080, 300, -250)
        assertEquals(SimpleSlot.Show.WEATHER, s.now)
        assertEquals("manual choice preserved during nav", "car", prefs.simpleCenterFace)
        bench.nav.value = bench.turn.copy(road = "Rue de la République"); bench.idle()
        assertEquals("nav update does not steal focus back", SimpleSlot.Show.WEATHER, s.now)

        // Navigation ends -> returns automatically to manual choice (CAR)
        bench.nav.value = null; bench.idle()
        assertEquals(SimpleSlot.Show.CAR, s.now)

        // While charging, CHARGE overrides carousel and swipes are inactive
        bench.charging(); bench.idle()
        assertEquals(SimpleSlot.Show.CHARGE, s.now)
        assertFalse("swipe inactive while plugged in", s.view.active())
    }

    @Test fun middleCarouselCarTapOpensVehicleInlineAndLongPressOpensOptions() {
        val a = bench.open(); val s = home(a).slot
        swipe(a, 1080, 300, -250)
        assertEquals(SimpleSlot.Show.CAR, s.now)

        org.robolectric.shadows.ShadowDialog.reset()
        assertTrue(s.carCard.performLongClick()); bench.idle()
        assertTrue("long-press opens Car options popup", org.robolectric.shadows.ShadowDialog.getLatestDialog()?.isShowing == true)
        org.robolectric.shadows.ShadowDialog.getLatestDialog()?.dismiss()

        s.carCard.performClick(); bench.idle()
        assertEquals("tap switches inline to Vehicle page", Dock.Page.VEHICLE, a.currentPage)
    }

    @Test fun middleCarouselHandlesNavWhilePluggedInLookFlipsAndProfileRefresh() {
        val a = bench.open(); val s = home(a).slot
        swipe(a, 1080, 300, -250)
        assertEquals(SimpleSlot.Show.CAR, s.now)

        // Nav starts while plugged in -> unplugging shows guidance
        bench.charging(); bench.idle()
        assertEquals(SimpleSlot.Show.CHARGE, s.now)
        bench.nav.value = bench.turn; bench.idle()
        assertEquals(SimpleSlot.Show.CHARGE, s.now)
        bench.car.value = bench.car.value.copy(chargeStatus = 0); bench.idle()
        assertEquals(SimpleSlot.Show.GUIDANCE, s.now)

        // Swiping away during nav -> flipping tile.look stays on CAR
        swipe(a, 1080, 300, 250)
        assertEquals(SimpleSlot.Show.CAR, s.now)
        bench.look(home(a), ProjectionTileCard.Look.PICTURE); bench.idle()
        assertEquals(SimpleSlot.Show.CAR, s.now)
        bench.look(home(a), ProjectionTileCard.Look.FACE); bench.idle()
        assertEquals(SimpleSlot.Show.CAR, s.now)

        // Nav ends while plugged in -> unplugging returns to manualPage (CAR)
        bench.charging(); bench.idle()
        bench.nav.value = null; bench.idle()
        bench.car.value = bench.car.value.copy(chargeStatus = 0); bench.idle()
        assertEquals(SimpleSlot.Show.CAR, s.now)

        // Manually swiping to AA (no nav), then nav starts and ends -> returns to manualPage (CAR)
        bench.look(home(a), ProjectionTileCard.Look.PICTURE); bench.idle()
        swipe(a, 1080, 300, -250); assertEquals(SimpleSlot.Show.AA, s.now)
        bench.nav.value = bench.turn; bench.idle(); assertEquals(SimpleSlot.Show.AA, s.now)
        bench.nav.value = null; bench.idle(); assertEquals(SimpleSlot.Show.CAR, s.now)

        // Profile switch / Settings return picked up by refresh()
        prefs.simpleCenterFace = "weather"
        s.refresh()
        assertEquals(SimpleSlot.Show.WEATHER, s.now)
    }
}
