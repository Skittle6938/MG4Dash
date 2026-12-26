package app.mg4dash

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import app.mg4dash.SimpleHomeBench.all
import app.mg4dash.SimpleHomeBench.at
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.showroom.EnergyCar
import app.mg4dash.ui.LimitBar
import app.mg4dash.ui.LimitDrag
import app.mg4dash.ui.SimplePages.Page
import app.mg4dash.ui.Themes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The charge limit slid with a finger along the batteries of the Simple home and of the Energy pages, its value in a
 * bubble (22/12): the touches go through the whole window, as on the car.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class ChargeLimitDragTest : ChargeLimitBase() {
    @Before fun aSixtyFour() = battery(64)

    /** A finger on the handle of [host]'s battery, [off] px beside it and [low] px under its middle. */
    private inner class Finger(val a: Activity, val host: View, val drag: LimitDrag, val off: Float = 0f, val low: Float = 0f) {
        private val t0 = SystemClock.uptimeMillis()
        private var x = at(host).left + drag.x + off
        val y get() = at(host).top + drag.y + low
        private fun send(action: Int): Finger {
            val e = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), action, x, y, 0)
            a.dispatchTouchEvent(e); e.recycle(); bench.idle(1)
            return this
        }
        fun down() = send(MotionEvent.ACTION_DOWN)
        /** Slid little by little, the handle to [percent]. */
        fun to(percent: Float): Finger {
            val from = x; val end = at(host).left + drag.xOf(percent) + off
            for (i in 1..8) { x = from + (end - from) * i / 8; send(MotionEvent.ACTION_MOVE) }
            return this
        }
        fun up() = send(MotionEvent.ACTION_UP)
        fun cancel() = send(MotionEvent.ACTION_CANCEL)
    }

    /** The bubble says [percent], over the finger, its point over the handle, whole on the screen. */
    private fun checkBubble(f: Finger, percent: Int) {
        assertEquals(percent, f.drag.held)
        val b = f.drag.bubble!!
        assertEquals("$percent %", b.text)
        assertNotNull("over the window", b.parent); assertEquals(1f, b.alpha, 0f)
        assertEquals("over the handle", at(f.host).left + f.drag.x, b.translationX + b.pivotX, 1f)
        val point = b.translationY + b.pivotY
        assertTrue("clear of the finger: $point, ${f.y}", point <= f.y - 40 && point <= at(f.host).top + f.drag.y - 40)
        assertTrue("whole on the screen", b.translationX >= 0 && b.translationX + b.width <= 1920 && b.translationY >= 0)
    }

    /** The page the last touch opened. */
    private fun started(a: Activity): String? = shadowOf(a).nextStartedActivity?.component?.className
    private fun forgetStarted(a: Activity) { while (shadowOf(a).nextStartedActivity != null) { /* what the home opens by itself */ } }

    /** The Simple home on its Energy page once it shows the car's [percent], and its batteries. */
    private fun homeAt(percent: Int, plugged: Boolean = false, edit: android.content.SharedPreferences.Editor.() -> Unit = {}): Pair<MainActivity, List<LimitBar>> {
        car(percent)
        val a = energyHome(plugged, edit); val found = bars(a)
        assertEquals(if (plugged) 2 else 1, found.size)
        waitFor("the car's limit") { found.all { it.drag.limit == percent } }
        forgetStarted(a)
        return a to found
    }

    // ── The Simple home ──

    @Test fun alongBothBatteriesOfTheSimpleHome() {
        val (a, bars) = homeAt(80, plugged = true); val (pane, middle) = bars
        fun slide(bar: LimitBar, other: LimitBar, from: Int, to: Int) {
            // A finger rather beside the handle and under the bar, on the card
            val f = Finger(a, bar, bar.drag, off = 20f, low = 34f).down()
            checkBubble(f, from)
            f.to(to.toFloat()); checkBubble(f, to)
            assertEquals("nothing sent while it is held", from, ChargeLimit.read()); assertEquals(from, prefs.chargeLimit); assertEquals(from, other.drag.limit)
            val b = f.drag.bubble!!
            f.up()
            assertNull(bar.drag.held); assertNull(bar.drag.bubble); assertNull("the bubble gone", b.parent)
            assertEquals("kept", to, bar.drag.limit); assertEquals("the other battery follows", to, other.drag.limit); assertEquals(to, prefs.chargeLimit)
            assertEquals(a.getString(R.string.sh_limit, to), bar.contentDescription)
            waitFor("sent to the car") { ChargeLimit.read() == to }
            assertEquals("the page has not turned", Page.ENERGY, bench.home(a).pane.page)
            assertNull("nothing opened", started(a))
        }
        slide(pane, middle, 80, 60)
        slide(middle, pane, 60, 90)
        slide(middle, pane, 90, 50)
        slide(pane, middle, 50, 100)
    }

    @Test fun theValueDoesNotShiverBetweenTwo() {
        val (a, bars) = homeAt(80); val f = Finger(a, bars.single(), bars.single().drag).down()
        for ((finger, held) in listOf(74f to 80, 73f to 70, 76f to 70, 77f to 80, 86f to 80, 87f to 90, 100f to 100, 0f to 40))
            assertEquals("the finger at $finger %", held, f.to(finger).drag.held)
        checkBubble(f, 40)
        f.up(); waitFor("sent") { ChargeLimit.read() == 40 }
    }

    @Test fun anyOtherTouchIsTheCards() {
        val (a, bars) = homeAt(80); val bar = bars.single()
        val b = Finger(a, bar, bar.drag).down().also { checkBubble(it, 80) }.up()
        assertNull(b.drag.held); assertNull("the handle only touched: nothing opened", started(a))
        assertEquals(80, ChargeLimit.read())
        // The battery away from its handle, then the card above it: the Energy page, as before (inline inside MainActivity)
        for ((off, low) in listOf(-200f to 0f, 0f to -120f)) {
            val f = Finger(a, bar, bar.drag, off, low).down()
            assertNull("$off, $low", f.drag.held); f.up()
            assertEquals("$off, $low", app.mg4dash.ui.Dock.Page.ENERGY, a.currentPage)
            assertTrue("$off, $low", a.showPage(app.mg4dash.ui.Dock.Page.HOME))
        }
        // A swipe from there: the page before
        Finger(a, bar, bar.drag, off = -200f).down().to(100f).up()
        assertEquals(Page.DRIVING, bench.home(a).pane.page)
        assertEquals(80, ChargeLimit.read()); assertEquals(80, prefs.chargeLimit)
    }

    @Test fun takenAwayNothingIsSent() {
        val (a, bars) = homeAt(80, plugged = true); val (pane, middle) = bars
        var f = Finger(a, pane, pane.drag).down().to(60f)
        val b = f.drag.bubble!!
        f.cancel()
        assertNull(pane.drag.held); assertNull(b.parent); assertEquals("back", 80, pane.drag.limit)
        f = Finger(a, middle, middle.drag).down().to(60f); checkBubble(f, 60)
        bench.car.value = bench.car.value.copy(chargeStatus = 0)
        waitFor("the cable pulled: no charge in the middle any more") { middle.drag.held == null && middle.drag.bubble == null }
        f.to(50f).up()
        bench.idle(); Thread.sleep(100)
        assertEquals(80, ChargeLimit.read()); assertEquals(80, prefs.chargeLimit); assertEquals(80, pane.drag.limit)
    }

    /** The first finger gone, another one still down does not go on with its slide. */
    @Test fun anotherFingerDoesNotTakeItOver() {
        val (a, bars) = homeAt(80); val bar = bars.single(); val drag = bar.drag
        Finger(a, bar, drag).down().to(60f)
        fun two(action: Int, second: Float) {
            val ids = Array(2) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val places = listOf(drag.xOf(60f), second).map { MotionEvent.PointerCoords().apply { x = it; y = drag.y; pressure = 1f; size = 1f } }.toTypedArray()
            val t = SystemClock.uptimeMillis()
            MotionEvent.obtain(t, t, action, 2, ids, places, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0).let { drag.touch(it); it.recycle() }
            bench.idle(1)
        }
        two(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), drag.xOf(20f))
        assertEquals(60, drag.held)
        two(MotionEvent.ACTION_POINTER_UP, drag.xOf(20f))
        assertNull(drag.held); assertEquals("the first one's", 60, drag.limit)
        val t = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP))
            MotionEvent.obtain(t, t, action, drag.xOf(90f), drag.y, 0).let { drag.touch(it); it.recycle() }
        assertNull(drag.held); assertEquals(60, drag.limit)
        waitFor("sent") { ChargeLimit.read() == 60 }
    }

    /** At 100 % the handle is there too, whole, on the other side as well. */
    @Test fun fromAHundred() {
        for (right in listOf(false, true)) {
            val (a, bars) = homeAt(100) { putBoolean("force_rhd", right) }; val bar = bars.single()
            assertTrue(bar.drag.movable && bar.drag.x + bar.drag.width / 2 <= bar.width)
            val f = Finger(a, bar, bar.drag).down(); checkBubble(f, 100)
            assertTrue("larger under the finger, still whole", bar.drag.x + bar.drag.width / 2 <= bar.width)
            f.to(70f); checkBubble(f, 70); f.up()
            waitFor("sent, right $right") { ChargeLimit.read() == 70 }
            close()
        }
    }

    /** V2L: the middle's line is where the car stops giving, not changed there; the pane keeps the charge limit. */
    @Test fun notDuringV2l() {
        val (a, _) = homeAt(80)
        bench.charging(v2l = true)
        waitFor("V2L in the middle") { bars(a).size == 2 && bars(a)[1].drag.limit == 30 }
        val (pane, middle) = bars(a)
        assertFalse(middle.drag.movable); assertEquals(80, pane.drag.limit); assertTrue(pane.drag.movable)
        val f = Finger(a, middle, middle.drag).down().to(60f)
        assertNull(f.drag.held); assertNull(f.drag.bubble); f.up()
        assertEquals(30, middle.drag.limit); assertEquals(80, ChargeLimit.read())
    }

    @Test fun noHandleOnAFiftyOne() {
        battery(51)
        car(80)
        val a = energyHome(plugged = true); settle(a); forgetStarted(a)
        for (bar in bars(a).also { assertEquals(2, it.size) }) {
            assertNull(bar.drag.limit); assertNull(bar.contentDescription)
            val f = Finger(a, bar, bar.drag, off = bar.width * .8f).down()
            assertNull(f.drag.held); f.up()
            assertEquals("the card's touch", app.mg4dash.ui.Dock.Page.ENERGY, a.currentPage)
            assertTrue(a.showPage(app.mg4dash.ui.Dock.Page.HOME))
        }
        assertEquals(80, ChargeLimit.read())
    }

    /** A soft grey, the one behind the home's play button, its figure in the texts' colour: no accent (the owner, 22/12). */
    @Test fun theBubbleIsTheHomesGrey() {
        for (mode in 1..2) {
            val (a, bars) = homeAt(80) { putInt("theme_mode", mode) }; val bar = bars.single()
            bench.play(); settle(a)
            val b = Finger(a, bar, bar.drag).down().drag.bubble!!
            val drawn = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888).also { a.window.decorView.draw(Canvas(it)) }
            val play = at(field(bench.home(a), "mediaPlay") as View)
            val there = drawn.getPixel(play.left + 14, play.centerY())
            // Beside its figure, over the card alone: it is a little see-through
            val grey = drawn.getPixel((b.translationX + b.pivotX + 62).toInt(), (b.translationY + b.pivotY - 52).toInt())
            fun levels(p: Int) = listOf(Color.red(p), Color.green(p), Color.blue(p))
            val both = "theme $mode: play ${Integer.toHexString(there)}, bubble ${Integer.toHexString(grey)}"
            for ((x, y) in levels(there).zip(levels(grey))) assertEquals(both, x.toFloat(), y.toFloat(), 3f)
            assertTrue(both, levels(grey).let { it.maxOrNull()!! - it.minOrNull()!! } <= 12)
            assertTrue("$both, readable", ColorUtils.calculateContrast(Themes.color(a, R.color.text_value), grey) >= 4.5)
            assertTrue("$both, seen on the card", ColorUtils.calculateContrast(grey, drawn.getPixel(at(bar).left + 4, at(bar).top - 20)) >= 1.5)
            close()
        }
    }

    /** What it covers is seen a little through it (the owner, 22/12), not through its figure. */
    @Test fun theBubbleIsALittleSeeThrough() {
        val b = LimitDrag.Bubble(c).apply { text = "80 %" }
        val (black, white) = listOf(Color.BLACK, Color.WHITE).map { under ->
            Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { it.eraseColor(under); b.draw(Canvas(it)) }
        }
        val x = (b.pivotX + 62).toInt(); val y = (b.pivotY - 52).toInt()
        val seen = Color.red(white.getPixel(x, y)) - Color.red(black.getPixel(x, y))
        assertEquals("black and white under it, $seen levels apart", 255 * (1 - LimitDrag.SOLID), seen.toFloat(), 3f)
        assertTrue("$seen", seen in 20..60)
        // Its figure found over the black, where nothing else is as light
        val words = Themes.color(c, R.color.text_value)
        val figure = (0 until b.width * b.height).map { it % b.width to it / b.width }.filter { (i, j) -> black.getPixel(i, j) == words }
        assertTrue("its figure, ${figure.size} px", figure.size > 200)
        assertTrue("whole over the white too", figure.all { (i, j) -> white.getPixel(i, j) == words })
    }

    /** The bar cut around its handle; whole under a line that is not one. */
    @Test fun theHandleAsDrawn() {
        fun drawn(movable: Boolean): Bitmap {
            val bar = LimitBar(c).apply { show(62, 50, charging = false, movable = movable); layout(0, 0, 500, LimitBar.HEIGHT) }
            return Bitmap.createBitmap(500, LimitBar.HEIGHT, Bitmap.Config.ARGB_8888).also { bar.draw(Canvas(it)) }
        }
        val fill = Themes.color(c, R.color.accent_energy); val line = Themes.color(c, R.color.text_value); val off = Themes.color(c, R.color.gauge_off)
        val handle = drawn(true); val mark = drawn(false); val middle = LimitBar.HEIGHT / 2
        for ((name, b) in listOf("handle" to handle, "line" to mark)) {
            assertEquals(name, fill, b.getPixel(200, middle)); assertEquals(name, fill, b.getPixel(300, middle)); assertEquals(name, off, b.getPixel(400, middle))
            assertEquals("$name, taller than the bar", line, b.getPixel(250, 3)); assertEquals(name, line, b.getPixel(250, middle))
        }
        assertEquals("cut on its left", 0, handle.getPixel(243, middle)); assertEquals("and on its right", 0, handle.getPixel(256, middle))
        assertEquals(fill, mark.getPixel(243, middle)); assertEquals(fill, mark.getPixel(256, middle))
    }

    // ── The Energy pages: their button stays ──

    @Test fun alongTheEnergyPagesBattery() {
        for (side in listOf(true, false)) {
            car(80)
            val a = energy(side = side); val limit = limitOf(a)!!; val drawn = field(a, "energyCar") as EnergyCar
            waitFor("the car's limit, side bar $side") { limit.value == "80 %" && drawn.limit == 80 }
            settle(a)
            val f = Finger(a, drawn, drawn.drag, off = -12f, low = 16f).down(); checkBubble(f, 80)
            f.to(60f); checkBubble(f, 60)
            assertEquals("its button still", "80 %", limit.value); assertEquals(80, ChargeLimit.read())
            f.up()
            assertEquals(60, drawn.limit); assertEquals("its button at once", "60 %", limit.value)
            assertEquals(a.getString(R.string.sr_car_stops_at, 60), limit.note.text.toString())
            waitFor("sent, side bar $side") { ChargeLimit.read() == 60 }
            choose(limit.button, 90)
            assertEquals("the handle follows the window", 90, drawn.limit)
            waitFor("sent too") { ChargeLimit.read() == 90 }
            // The car away from its battery's handle: nothing
            assertNull(Finger(a, drawn, drawn.drag, off = -150f).down().to(100f).drag.held)
            assertEquals(90, drawn.limit)
            // To the end, and back from it
            Finger(a, drawn, drawn.drag).down().to(100f).up(); waitFor("100 %") { ChargeLimit.read() == 100 }
            assertEquals(a.getString(R.string.en_no_limit), limit.note.text.toString()); assertEquals(100, drawn.limit)
            Finger(a, drawn, drawn.drag).down().to(70f).up(); waitFor("70 %") { ChargeLimit.read() == 70 }
            close()
        }
    }

    @Test fun alongTheSimpleEnergyPagesBattery() {
        car(80)
        val a = energy(simple = true); val drawn = field(a, "energyCar") as EnergyCar
        val line = (field(a, "limitTitle") as TextView).parent as View
        fun said() = all(line).filterIsInstance<TextView>().map { it.text.toString() }.firstOrNull { it.endsWith(" %") }
        waitFor("the car's limit") { said() == "80 %" && drawn.limit == 80 }
        settle(a)
        val f = Finger(a, drawn, drawn.drag, low = 16f).down().to(50f); checkBubble(f, 50)
        assertEquals("80 %", said()); assertEquals(80, ChargeLimit.read())
        f.up()
        assertEquals("said at once", "50 %", said())
        waitFor("sent") { ChargeLimit.read() == 50 }
    }

    @Test fun noHandleOnAFiftyOnesEnergyPages() {
        battery(51); car(80)
        for (simple in listOf(false, true)) {
            val a = energy(simple); val drawn = field(a, "energyCar") as EnergyCar
            repeat(4) { settle(a); Thread.sleep(20) }
            assertEquals(0, drawn.limit); assertFalse(drawn.drag.movable)
            assertNull(Finger(a, drawn, drawn.drag, off = 200f).down().drag.held)
            close()
        }
    }
}
