package app.mg4dash

import android.view.View
import android.widget.ImageView
import android.widget.TextView
import app.mg4dash.SimpleHomeBench.all
import app.mg4dash.SimpleHomeBench.at
import app.mg4dash.SimpleHomeBench.shown
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.AppLanguage
import app.mg4dash.system.Radios
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.ShortcutTiles.Tile
import app.mg4dash.ui.ShortcutsPanel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** The shortcuts menu's tiles among the Simple home's three shortcuts (#243): kept, chosen, their state, their touch. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class SimpleTilesTest {
    private val bench = SimpleHomeBench
    private val prefs get() = bench.prefs
    private val opened = ArrayList<MainActivity>()
    private var carBefore = bench.car.value

    @Before fun fresh() { bench.reset(); carBefore = bench.car.value }
    @After fun clean() {
        ShortcutsPanel.close(now = true)
        ShadowDialog.getLatestDialog()?.dismiss(); ShadowDialog.reset()
        opened.forEach { it.finish() }
        Radios.testState = null; Radios.testLinks = null
        bench.car.value = carBefore
        app.mg4dash.ui.ShortcutTiles.forgetHolds()
    }

    private fun open(vararg ids: String, edit: android.content.SharedPreferences.Editor.() -> Unit = {}) =
        bench.open { ids.forEachIndexed { n, id -> putString("sc_${100 + n}", "menu|$id") }; edit() }.also { opened += it }
    private fun cells(a: MainActivity) = shown(a.window.decorView).filter { it.isLongClickable && at(it).top == 612 && at(it).height() == 96 && at(it).left >= 1321 }.sortedBy { at(it).left }
    private fun word(v: View) = all(v).filterIsInstance<TextView>().single().text.toString()
    private fun icon(v: View) = all(v).filterIsInstance<ImageView>().single()
    private fun waitFor(what: String, cond: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!cond() && System.currentTimeMillis() < until) { bench.idle(1); Thread.sleep(10) }
        assertTrue(what, cond())
    }
    private fun text(a: MainActivity, id: Int) = shown(a.window.decorView).filterIsInstance<TextView>().firstOrNull { it.text.toString() == a.getString(id) }

    @Test fun keptByItsId() {
        open()
        for (t in Tile.values()) { Shortcuts.set(prefs, 100, Shortcuts.Slot.Menu(t)); assertEquals(Shortcuts.Slot.Menu(t), Shortcuts.get(prefs, 100)) }
        prefs.raw.edit().putString("sc_100", "menu|unknown").commit()
        assertEquals("a newer version's tile", Shortcuts.Slot.Empty, Shortcuts.get(prefs, 100))
    }

    @Test fun theStateFollowsTheCar() {
        val a = open(Tile.DEFROST.id, Tile.MODE.id, Tile.SEAT_HEAT_L.id) { putInt("heated_seats", 1) }
        bench.car.value = bench.car.value.copy(defrostRear = true, driveMode = 4)
        waitFor("read") { cells(a)[0].contentDescription.toString().endsWith(a.getString(R.string.sc_on)) }
        assertEquals(a.getString(R.string.sc_defrost), word(cells(a)[0]))
        assertEquals("its state is the word of a tile with several", app.mg4dash.car.VehicleState.driveModeLabel(4), word(cells(a)[1]))
        val lit = icon(cells(a)[0]).colorFilter
        bench.car.value = bench.car.value.copy(defrostRear = false, driveMode = 2)
        waitFor("off") { cells(a)[0].contentDescription.toString().endsWith(a.getString(R.string.sc_off)) }
        assertFalse("off is not lit", lit == icon(cells(a)[0]).colorFilter)
        waitFor("mode") { word(cells(a)[1]) == app.mg4dash.car.VehicleState.driveModeLabel(2) }
    }

    @Test fun aTouchDoesWhatTheMenuDoes() {
        Radios.testState = mutableMapOf(Radios.Kind.WIFI to true); Radios.testLinks = Radios.Links(phone = false, projection = false)
        val a = open(Tile.WIFI.id)
        waitFor("read") { cells(a)[0].contentDescription.toString().endsWith(a.getString(R.string.sc_on)) }
        cells(a)[0].performClick()
        assertTrue("shown at once", cells(a)[0].contentDescription.toString().endsWith(a.getString(R.string.sc_off)))
        waitFor("switched") { Radios.testState!![Radios.Kind.WIFI] == false }
        assertNull("no box", ShortcutsPanel.panel)
    }

    @Test fun cuttingThePhoneIsAskedFirst() {
        Radios.testState = mutableMapOf(Radios.Kind.BLUETOOTH to true); Radios.testLinks = Radios.Links(phone = true, projection = false)
        val a = open(Tile.BLUETOOTH.id)
        waitFor("read") { cells(a)[0].contentDescription.toString().endsWith(a.getString(R.string.sc_on)) }
        cells(a)[0].performClick(); bench.idle(); bench.layout(a)
        assertNotNull("asked", text(a, R.string.sc_bt_off_q)); assertNull("without the menu", text(a, R.string.sc_fog))
        text(a, R.string.cancel)!!.performClick(); bench.idle(); bench.layout(a)
        assertNull("gone with its box", ShortcutsPanel.panel); assertEquals(true, Radios.testState!![Radios.Kind.BLUETOOTH])
        cells(a)[0].performClick(); bench.idle(); bench.layout(a)
        text(a, R.string.sc_turn_off)!!.performClick()
        waitFor("switched") { Radios.testState!![Radios.Kind.BLUETOOTH] == false }
        assertNull(ShortcutsPanel.panel)
        assertTrue("shown at once", cells(a)[0].contentDescription.toString().endsWith(a.getString(R.string.sc_off)))
    }

    @Test fun theDrivingAidsListOpensAlone() {
        val a = open(Tile.AIDS.id)
        bench.car.value = bench.car.value.copy(lasMode = 3, fcwState = 2)
        waitFor("read") { ShortcutTiles.read(a, Tile.AIDS).available && cells(a)[0].contentDescription.contains(",") }
        cells(a)[0].performClick(); bench.idle(); bench.layout(a)
        assertNotNull(text(a, R.string.sc_all_off)); assertNull("without the menu", text(a, R.string.sc_fog))
        text(a, R.string.sc_close)!!.performClick(); bench.idle()
        assertNull(ShortcutsPanel.panel)
    }

    @Test fun notAnsweredForIsGreyedAndDoesNothing() {
        Radios.testState = mutableMapOf()
        val a = open(Tile.WIFI.id); bench.idle(); Thread.sleep(100); bench.idle()
        assertEquals(a.getString(R.string.conn_wifi), word(cells(a)[0]))
        cells(a)[0].performClick(); bench.idle()
        assertTrue(Radios.testState!!.isEmpty()); assertNull(ShortcutsPanel.panel)
    }

    @Test fun anOldStateIsNeverActedOn() {
        Radios.testState = mutableMapOf(Radios.Kind.WIFI to true); Radios.testLinks = Radios.Links(phone = false, projection = false)
        val a = open(Tile.WIFI.id)
        waitFor("read") { cells(a)[0].contentDescription.toString().endsWith(a.getString(R.string.sc_on)) }
        bench.last.pause().stop()
        repeat(20) { bench.idle(1); Thread.sleep(20) }
        cells(a)[0].performClick(); bench.idle(); Thread.sleep(100); bench.idle()
        assertEquals("away: nothing until a new reading", true, Radios.testState!![Radios.Kind.WIFI])
    }

    @Test fun offeredOnTheSimpleHomeOnly() {
        val a = open()
        fun choices() = ShadowDialog.getLatestDialog().window!!.decorView.let { all(it) }.filterIsInstance<TextView>()
        Shortcuts.edit(a, 3) {}; bench.idle()
        assertTrue(choices().none { it.text.toString() == a.getString(R.string.sc_menu_tile) })
        ShadowDialog.getLatestDialog().dismiss(); ShadowDialog.reset()
        cells(a)[0].performLongClick(); bench.idle()
        val line = choices().single { it.text.toString() == a.getString(R.string.sc_menu_tile) }
        fun press(v: View) { var x: View? = v; while (x != null && !x.hasOnClickListeners()) x = x.parent as? View; x!!.performClick() }
        press(line)
        waitFor("the tiles") { ShadowDialog.getLatestDialog()?.isShowing == true && choices().any { it.text.toString() == a.getString(R.string.sc_screen) } }
        assertTrue("ADB has its own line", choices().none { it.text.toString() == a.getString(R.string.sc_adb) })
        press(choices().single { it.text.toString() == a.getString(R.string.sc_screen) }); bench.idle(); bench.layout(a)
        assertEquals(Shortcuts.Slot.Menu(Tile.SCREEN), Shortcuts.get(prefs, 100))
        assertEquals(a.getString(R.string.sc_screen), word(cells(a)[0]))
    }

    /** Every tile's name and states, in every language: on their line, not cut. */
    @Test fun nothingCutInAnyLanguage() {
        val bad = ArrayList<String>()
        for (l in AppLanguage.CODES) {
            RuntimeEnvironment.setQualifiers("$l-w1920dp-h720dp-land-mdpi")
            for (three in (Tile.values().toList() - Tile.ADB).chunked(3)) {
                bench.reset()
                val a = bench.open { three.forEachIndexed { n, t -> putString("sc_${100 + n}", "menu|${t.id}") } }
                fun check() {
                    bench.idle(2); bench.layout(a)
                    for (c in cells(a)) for (t in all(c).filterIsInstance<TextView>())
                        if ((0 until t.lineCount).any { t.layout.getEllipsisCount(it) > 0 } || (0 until t.lineCount).any { t.layout.getLineMax(it) > t.width + 1 } || t.layout.height > t.height || at(t).bottom > 708) bad += "$l: ${t.text} ${t.textSize}, ${t.width}x${t.height}, layout ${t.layout.height}, lines ${(0 until t.lineCount).map { "${t.layout.getLineMax(it)}/${t.layout.getEllipsisCount(it)}" }}, bottom ${at(t).bottom}"
                }
                check()
                a.finish()
            }
        }
        assertTrue(bad.distinct().joinToString("\n"), bad.isEmpty())
    }
}
