package app.mg4dash

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import app.mg4dash.SimpleHomeBench.all
import app.mg4dash.SimpleHomeBench.at
import app.mg4dash.SimpleHomeBench.shown
import app.mg4dash.car.CarProps
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.showroom.EnergyCar
import app.mg4dash.system.AppLanguage
import app.mg4dash.system.BatteryStore
import app.mg4dash.system.Firmware.Gen
import app.mg4dash.ui.MinText
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.ShortcutTiles.Tile
import app.mg4dash.ui.ShortcutsPanel
import app.mg4dash.ui.Themes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The charge limit (#250): offered on every car but the 51 kWh, its values, its shortcut tile and its place on the Energy
 * page and the Simple home. Slid along their batteries: [ChargeLimitDragTest].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class ChargeLimitTest : ChargeLimitBase() {
    /** Where the Simple home's middle card starts (px). */
    private val MIDDLE = 721

    // ── Where, and what is sent ──

    @Test fun hiddenOnTheFiftyOneAloneWhateverTheFirmware() {
        for (g in Gen.entries) {
            firmware(g)
            battery(51); assertFalse("$g, 51 kWh", ChargeLimit.offered(c))
            for (b in listOf(64, 77, null)) { battery(b); assertTrue("$g, $b", ChargeLimit.offered(c)) }
        }
        // Right after an installation: the firmware's usual battery, used meanwhile, is not one made sure of
        firmware(Gen.SWI69); battery(null)
        assertEquals(51, BatteryStore.used(c)); assertTrue(ChargeLimit.offered(c))
        BatteryStore.markNmc(c); assertTrue("an NMC of unknown size", ChargeLimit.offered(c))
    }

    @Test fun theBatteryChosenByHandOrToldByTheVoltage() {
        prefs.raw.edit().putInt("battery_model", 51).commit(); assertFalse("an older choice", ChargeLimit.offered(c))
        prefs.raw.edit().putInt("battery_model", 64).commit(); assertTrue(ChargeLimit.offered(c))
        BatteryStore.choose(c, 51); assertFalse("chosen on the Energy page", ChargeLimit.offered(c))
        BatteryStore.choose(c, 77); assertTrue(ChargeLimit.offered(c))
        prefs.raw.edit().clear().commit(); battery(null)
        BatteryStore.detected(c, 51); assertFalse("told by the voltage", ChargeLimit.offered(c))
    }

    @Test fun fromFortyToAHundred() {
        assertEquals("as the stock apps", listOf(40, 50, 60, 70, 80, 90, 100), ChargeLimit.CHOICES)
        ChargeLimit.CHOICES.forEachIndexed { i, percent ->
            ChargeLimit.set(c, percent)
            assertEquals("known at once", percent, prefs.chargeLimit); assertEquals(percent, ChargeLimit.known.value)
            waitFor("$percent % sent, by the stock apps' code") { CarProps.getInt(CarProps.CHRG_TRGT_SOC) == i + 1 }
            assertEquals(percent, ChargeLimit.read())
        }
        ChargeLimit.set(c, 20); waitFor("never under 40 %") { ChargeLimit.read() == 40 }
        ChargeLimit.set(c, 130); waitFor("nor over 100 %") { ChargeLimit.read() == 100 }
    }

    @Test fun theLastOneChosenIsTheCars() {
        repeat(50) { ChargeLimit.CHOICES.forEach { ChargeLimit.set(c, it) }; ChargeLimit.set(c, 70) }
        assertEquals(70, prefs.chargeLimit)
        waitFor("sent") { ChargeLimit.read() == 70 }
        Thread.sleep(300); assertEquals("none of the others after it", 70, ChargeLimit.read())
    }

    @Test fun theCarsLimitPrevails() {
        // #50: set in the stock app or iSMART
        assertEquals(80, ChargeLimit.shown(c, 80)); assertEquals("kept for the Simple home", 80, prefs.chargeLimit)
        assertEquals("unread: the last one known", 80, ChargeLimit.shown(c, null))
        assertEquals(40, ChargeLimit.shown(c, 40)); assertEquals(40, ChargeLimit.known.value)
    }

    @Test fun theOneJustChosenStaysUntilTheCarGivesItBack() {
        ChargeLimit.set(c, 70)
        assertEquals("the old one read again too early", 70, ChargeLimit.shown(c, 100)); assertEquals(70, prefs.chargeLimit)
        assertEquals("given back", 70, ChargeLimit.shown(c, 70))
        assertEquals("then the car's", 90, ChargeLimit.shown(c, 90))
        ChargeLimit.set(c, 60)
        assertEquals("never given back: the car's", 90, ChargeLimit.shown(c, 90, System.currentTimeMillis() + ChargeLimit.HOLD_MS + 1))
        assertEquals(90, prefs.chargeLimit)
    }

    @Test fun updatesIncrementWhenPrefsOutOfSyncWithKnown() {
        ChargeLimit.shown(c, 80)
        assertEquals(80, ChargeLimit.known.value)
        assertEquals(80, prefs.chargeLimit)
        val before = ChargeLimit.updates.value
        // Simulate prefs cleared/changed while StateFlow `known` still holds 80
        prefs.chargeLimit = 100
        ChargeLimit.shown(c, 80)
        assertEquals(80, ChargeLimit.known.value)
        assertEquals(80, prefs.chargeLimit)
        assertEquals(before + 1L, ChargeLimit.updates.value)
        // Re-reading the exact same synced value does not emit an extra update
        ChargeLimit.shown(c, 80)
        assertEquals(before + 1L, ChargeLimit.updates.value)
    }

    @Test fun saidInTheCompatibilityReport() {
        battery(51); assertEquals("offered false, car 100 %", ChargeLimit.report(c))
        battery(64); car(80); assertEquals("offered true, car 80 %", ChargeLimit.report(c))
    }

    // ── The shortcut tile ──

    @Test fun theTile() {
        battery(51); assertFalse("51 kWh: not among the tiles to choose", ShortcutTiles.read(c, Tile.CHARGE_LIMIT).available)
        battery(64); car(80)
        val s = ShortcutTiles.read(c, Tile.CHARGE_LIMIT)
        assertEquals(ShortcutTiles.Shown("80 %", false, level = 80), s)
        assertFalse("a level, never lit", ShortcutTiles.lit(Tile.CHARGE_LIMIT, s))
        assertEquals(c.getString(R.string.chg_limit_chip, 80), ShortcutTiles.word(c, Tile.CHARGE_LIMIT, s))
        assertEquals(c.getString(R.string.sc_charge_limit), ShortcutTiles.word(c, Tile.CHARGE_LIMIT, null))
        assertFalse("to be added by hand", Tile.CHARGE_LIMIT in ShortcutTiles.DEFAULT)
        assertNull("its values are the menu's", ShortcutTiles.act(c, Tile.CHARGE_LIMIT, s)); assertEquals(80, ChargeLimit.read())
    }

    /** The values of the tile's box: the only texts "n %" that can be touched. */
    private fun values(root: View) = all(root).filterIsInstance<TextView>().filter { it.hasOnClickListeners() && Regex("\\d+ %").matches(it.text) }

    @Test fun itsValuesInTheMenu() {
        battery(64); car(80)
        prefs.shortcutTiles = listOf(Tile.CHARGE_LIMIT.id)
        val decor = FrameLayout(c)
        val panel = ShortcutsPanel.Panel(c, null, decor)
        panel.touchForTest(Tile.CHARGE_LIMIT, ShortcutTiles.limit(null))
        assertTrue("nothing while the car does not answer", values(decor).isEmpty())
        panel.touchForTest(Tile.CHARGE_LIMIT, ShortcutTiles.limit(80))
        assertEquals(ChargeLimit.CHOICES.map { "$it %" }, values(decor).map { it.text.toString() })
        assertEquals("nothing sent yet", 80, ChargeLimit.read())
        values(decor).single { it.text.toString() == "60 %" }.performClick()
        assertTrue("closed", values(decor).isEmpty())
        assertEquals("shown at once", 60, ShortcutTiles.shown(Tile.CHARGE_LIMIT, ShortcutTiles.limit(80)).level)
        assertEquals(60, prefs.chargeLimit)
        waitFor("sent") { ChargeLimit.read() == 60 }
    }

    private fun cell(a: MainActivity) = shown(a.window.decorView).filter { it.isLongClickable && at(it).top == 612 && at(it).height() == 96 && at(it).left >= 1321 }.minByOrNull { at(it).left }!!
    private fun word(a: MainActivity) = all(cell(a)).filterIsInstance<TextView>().single()
    private fun text(a: Activity, id: Int) = shown(a.window.decorView).filterIsInstance<TextView>().firstOrNull { it.text.toString() == a.getString(id) }

    @Test fun aloneOverTheSimpleHome() {
        battery(77); car(80)
        val a = home(Tile.CHARGE_LIMIT)
        waitFor("read") { word(a).text.toString() == a.getString(R.string.chg_limit_chip, 80) }
        cell(a).performClick(); bench.idle(); bench.layout(a)
        assertNotNull(text(a, R.string.sc_charge_limit)); assertNull("without the menu", text(a, R.string.sc_fog))
        text(a, R.string.sc_close)!!.performClick(); bench.idle()
        assertNull("gone with its box", ShortcutsPanel.panel); assertEquals(80, ChargeLimit.read())
        cell(a).performClick(); bench.idle(); bench.layout(a)
        values(a.window.decorView).single { it.text.toString() == "60 %" }.performClick()
        assertNull(ShortcutsPanel.panel)
        assertEquals("shown at once", a.getString(R.string.chg_limit_chip, 60), word(a).text.toString())
        waitFor("sent") { ChargeLimit.read() == 60 }
    }

    // ── The Simple home and the Energy page ──

    /** Where the Simple home says [percent], from the left. */
    private fun said(a: MainActivity, percent: Int) = shown(a.window.decorView).filterIsInstance<TextView>()
        .filter { it.text.startsWith(a.getString(R.string.sh_limit, percent)) }.map { at(it).left }.sorted()

    /** On the left pane's Energy page, and in the middle while a cable is in. */
    @Test fun onTheSimpleHome() {
        car(80)
        for (plugged in listOf(false, true)) {
            battery(51)
            val without = energyHome(plugged); settle(without)
            assertEquals("51 kWh: as before", emptyList<Int>(), said(without, 80) + said(without, 100))
            assertTrue(bars(without).isNotEmpty() && bars(without).all { it.drag.limit == null && !it.drag.movable })
            close()
            battery(64)
            val a = energyHome(plugged); val places = if (plugged) 2 else 1
            waitFor("the car's limit, plugged $plugged") { said(a, 80).size == places }
            said(a, 80).let { assertTrue("$it", it[0] < MIDDLE && (!plugged || it[1] >= MIDDLE)) }
            assertEquals(List(places) { 80 }, bars(a).map { it.drag.limit }); assertTrue(bars(a).all { it.drag.movable })
            close()
        }
    }

    @Test fun setElsewhereWhileTheSimpleHomeIsShown() {
        battery(64); car(80)
        val a = energyHome(plugged = false)
        waitFor("80 %") { said(a, 80).size == 1 }
        CarProps.setInt(CarProps.CHRG_TRGT_SOC, CarProps.targetSocCode(60), "the stock app")
        waitFor("read again by itself") { said(a, 60).size == 1 }
        assertEquals(60, bars(a).single().drag.limit)
        battery(51); bench.car.value = bench.car.value.copy(rangeKm = 101)
        waitFor("a 51 kWh made sure of since") { bars(a).single().drag.limit == null }
        assertTrue(said(a, 60).isEmpty())
    }

    /** What [v] writes when drawn. */
    private fun written(v: View): List<String> {
        val texts = ArrayList<String>()
        v.draw(object : Canvas(Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)) {
            override fun drawText(text: String, x: Float, y: Float, paint: Paint) { texts += text; super.drawText(text, x, y, paint) }
        })
        return texts
    }

    @Test fun onTheEnergyPage() {
        car(80)
        battery(51); assertNull("51 kWh: as before", limitOf(energy())); close()
        battery(64)
        val a = energy()
        val limit = limitOf(a)!!
        assertEquals("one button, not every value side by side (22/12)", 1, (limit.button.parent as ViewGroup).childCount)
        waitFor("the car's limit") { limit.value == "80 %" }
        assertEquals(a.getString(R.string.sr_car_stops_at, 80), limit.note.text.toString())
        val drawn = field(a, "energyCar") as EnergyCar
        assertEquals("marked on the battery", 80, drawn.limit)
        settle(a); assertEquals("its figure alone: the word is on the page (22/12)", listOf("80 %"), written(drawn))
        // Never under the pages' smallest text, however small the car is drawn
        val floor = MinText.PAGE_SP * a.resources.displayMetrics.scaledDensity
        for (k in listOf(.2f, .28f, .41f, .6f, 1f)) assertTrue("$k", drawn.labelSize(k) * k >= floor - .01f)
        choose(limit.button, 40)
        assertEquals("said at once", "40 %", limit.value); assertEquals(40, drawn.limit); assertEquals(40, prefs.chargeLimit)
        assertEquals(a.getString(R.string.sr_car_stops_at, 40), limit.note.text.toString())
        waitFor("sent") { ChargeLimit.read() == 40 }
        car(100)
        waitFor("set in the car") { limit.value == "100 %" }
        assertEquals(a.getString(R.string.en_no_limit), limit.note.text.toString()); assertEquals("its handle stays, to be slid", 100, drawn.limit)
    }

    /** What the car had when read, given back only once [gate] opens. */
    private class Late(private val value: Int, private val gate: CountDownLatch) : Number() {
        val asked = CountDownLatch(1)
        override fun toInt(): Int { asked.countDown(); gate.await(20, TimeUnit.SECONDS); return value }
        override fun toLong() = toInt().toLong()
        override fun toShort() = toInt().toShort()
        override fun toByte() = toInt().toByte()
        override fun toFloat() = toInt().toFloat()
        override fun toDouble() = toInt().toDouble()
    }

    /** The page reads by itself, and again at each choice: a reading begun before the choice, and that ends after a later one. */
    @Test fun aReadingComeLateNeverBringsTheOldLimitBack() {
        @Suppress("UNCHECKED_CAST")
        val cars = CarProps::class.java.getDeclaredField("mock").apply { isAccessible = true }.get(CarProps) as MutableMap<Int, Number>
        car(80); battery(64)
        val limit = limitOf(energy())!!
        waitFor("the car's limit") { limit.value == "80 %" }
        val gate = CountDownLatch(1)
        try {
            val late = Late(CarProps.targetSocCode(80), gate)
            cars[CarProps.CHRG_TRGT_SOC] = late
            waitFor("being read") { late.asked.count == 0L }
            car(80)   // the next readings end at once
            val before = System.currentTimeMillis()
            choose(limit.button, 40)
            waitFor("sent") { ChargeLimit.read() == 40 }
            repeat(6) { bench.idle(1); Thread.sleep(5) }   // the page's 2 s: time for a later reading
            assertEquals("40 %", limit.value)
            assumeTrue("so slow that the one chosen is no longer held", System.currentTimeMillis() - before < ChargeLimit.HOLD_MS / 2)
            gate.countDown()
            repeat(10) {
                bench.idle(1); Thread.sleep(5)
                assertEquals("80 % come late", "40 %", limit.value); assertEquals(40, prefs.chargeLimit)
            }
        } finally { gate.countDown() }
    }

    @Test fun onTheSimpleEnergyPage() {
        car(70)
        battery(51); assertNull("51 kWh: as before", field(energy(simple = true), "limitTitle")); close()
        battery(77)
        val a = energy(simple = true)
        val line = (field(a, "limitTitle") as TextView).parent as View
        fun says(percent: Int) = all(line).filterIsInstance<TextView>().any { it.text.toString() == "$percent %" }
        waitFor("the car's limit") { says(70) }
        settle(a); assertEquals("its figure alone on the battery", listOf("70 %"), written(field(a, "energyCar") as View))
        choose(line, 40)
        assertTrue("said at once", says(40))
        waitFor("sent") { ChargeLimit.read() == 40 }
    }

    @Test fun thePageBuiltAgainOnceTheBatteryIsKnown() {
        val asked = ArrayList<Activity>(); Themes.recreateForTest = { asked += it }
        var a = energy()
        assertNotNull("offered until then", limitOf(a))
        battery(64); repeat(5) { settle(a); Thread.sleep(20) }
        assertTrue("nothing to change", asked.isEmpty())
        battery(51); waitFor("built again without it") { asked.isNotEmpty() }
        assertSame(a, asked.first())
        close(); asked.clear()
        a = energy()
        assertNull(limitOf(a)); assertTrue(asked.isEmpty())
        battery(77); waitFor("built again with it") { asked.isNotEmpty() }
        assertSame(a, asked.first())
    }

    /** Whole, on at most [lines] lines. */
    private fun whole(t: TextView, lines: Int = 1): Boolean {
        val l = t.layout ?: return false
        val shown = t.transformationMethod?.getTransformation(t.text, t) ?: t.text
        val room = t.width - t.compoundPaddingLeft - t.compoundPaddingRight + 1
        return t.isShown && l.lineCount <= lines && (0 until l.lineCount).all { l.getEllipsisCount(it) == 0 && l.getLineMax(it) <= room } &&
            (lines > 1 || t.paint.measureText(shown, 0, shown.length) <= room) &&
            l.height <= t.height - t.compoundPaddingTop - t.compoundPaddingBottom + 1
    }

    @Test fun nothingCutInAnyLanguage() {
        val bad = ArrayList<String>()
        fun check(where: String, texts: List<TextView>, lines: Int = 1) = texts.filterNot { whole(it, lines) }.forEach {
            bad += "$where: \"${it.text}\" ${it.textSize} px, ${it.paint.measureText(it.text.toString())} in ${it.width} x ${it.height}, ${it.layout?.lineCount} line(s)"
        }
        battery(64)
        for (l in AppLanguage.CODES) {
            RuntimeEnvironment.setQualifiers("$l-w1920dp-h720dp-land-mdpi")
            for (side in listOf(true, false)) {
                // Classic: its spaced capitals are the widest
                val a = energy(side = side, style = 1); val limit = limitOf(a)!!
                for (percent in listOf(100, 80)) {
                    car(percent); waitFor("$l $percent") { limit.value == "$percent %" }; settle(a)
                    check("$l, energy, side bar $side, $percent %", listOf(limit.button, limit.title, limit.note))
                    // The charge current's, narrower beside it
                    val current = field(a, "currentRow") as ViewGroup
                    check("$l, current, side bar $side", (0 until current.childCount).map { current.getChildAt(it) as TextView } + field(a, "currentTitle") as TextView)
                }
                close()
            }
            // The home's tile at its longest, and its box
            car(100)
            val a = home(Tile.CHARGE_LIMIT)
            waitFor("$l tile") { word(a).text.toString() == a.getString(R.string.chg_limit_chip, 100) }
            bench.layout(a); check("$l, tile", listOf(word(a)), lines = 2)
            cell(a).performClick(); bench.idle(); bench.layout(a)
            check("$l, box", values(a.window.decorView) + listOfNotNull(text(a, R.string.sc_charge_limit), text(a, R.string.sc_close)))
            assertEquals("$l, box", ChargeLimit.CHOICES.size, values(a.window.decorView).size)
            close()
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
