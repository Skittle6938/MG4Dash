package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import app.mg4dash.energy.ConsumptionCurve.Curves
import app.mg4dash.energy.DriveEnergy
import app.mg4dash.energy.EnergyMonitor.Totals
import app.mg4dash.energy.DrivePeak
import app.mg4dash.energy.PowerTrace
import app.mg4dash.ui.DriftGaugeMath.DriftGaugeTelemetry
import app.mg4dash.ui.DriftPowerGaugeView
import app.mg4dash.ui.Gauge
import app.mg4dash.ui.GaugeLook
import app.mg4dash.ui.GaugeStrip
import app.mg4dash.ui.SimpleGaugeView
import app.mg4dash.ui.Strip
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The gauges of the drive's energy: the right figures, drawn the right way round. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class EnergyGaugesTest {
    @After fun clear() = PowerTrace.clearForTest()

    /** Two minutes, a value a second; a hole where nothing was read; now only while driving. */
    @Test fun theLastTwoMinutes() {
        PowerTrace.clearForTest()
        assertTrue(PowerTrace.kw(1_000_000L).all { it == null }); assertNull(PowerTrace.per100(1_000_000L))
        // A second and a bit between readings, as the car gives them
        var at = 1_000_000L; repeat(200) { at += 1_012; PowerTrace.add(at, it.toFloat(), 80f) }
        val kw = PowerTrace.kw(at)
        assertEquals(PowerTrace.SECONDS, kw.size); assertEquals(199f, kw.last()!!, 0f); assertTrue("no hole: $kw", kw.none { it == null })
        assertEquals("the oldest first", kw.map { it!! }.sorted(), kw); assertEquals(199f - 119 / 1.012f, kw.first()!!, 1.5f)
        assertEquals("over five seconds", 197f / 80f * 100f, PowerTrace.per100(at)!!, 1.5f)
        PowerTrace.add(at + 1_000, 12f, 4f); assertNull("standing, none", PowerTrace.per100(at + 1_000))
        PowerTrace.add(at + 31_000, 5f, 50f); val later = PowerTrace.kw(at + 31_000)
        assertEquals(5f, later.last()!!, 0f); assertTrue("asleep meanwhile", later.subList(95, 117).all { it == null }); assertTrue(later.take(80).none { it == null })
        assertNull("too old to be now", PowerTrace.per100(at + 40_000))
        // The voltage in the same seconds, where the car gave one
        assertTrue(PowerTrace.volts(at + 31_000).all { it == null }); PowerTrace.add(at + 32_000, 5f, 50f, 391.5f)
        PowerTrace.volts(at + 32_000).let { assertEquals(391.5f, it.last()!!, 0f); assertEquals(PowerTrace.SECONDS, it.size); assertNull(it[118]) }
    }

    @Test fun theDrivesFigures() {
        val trip = Totals(outKwh = 4f, regenKwh = 1f, km = 20, dist = 20f)
        val e = DriveEnergy.of(trip, Curves(trip = listOf(15f, 16f), charge = List(40) { it.toFloat() } + listOf(15f, 16f)))
        assertEquals(DriveEnergy.KMS, e.lastKms.size); assertEquals("the trips before too", listOf(39f, 15f, 16f), e.lastKms.takeLast(3)); assertEquals(2, e.thisTrip)
        assertEquals(15f, e.tripPer100!!, 0.01f)
        assertEquals("charged on the way: this trip has more", listOf(3f, 4f, 5f), DriveEnergy.of(trip, Curves(trip = listOf(3f, 4f, 5f), charge = listOf(5f))).lastKms)
    }

    private fun drawn(g: Gauge, e: DriveEnergy): Pair<SimpleGaugeView, Bitmap> {
        val v = SimpleGaugeView(RuntimeEnvironment.getApplication()); val side = View.MeasureSpec.makeMeasureSpec(588, View.MeasureSpec.EXACTLY)
        v.measure(side, side); v.layout(0, 0, 588, 588); v.kind = g.kind; v.theme = GaugeLook().theme(g, 3); v.snapshot = PowerGaugeTextTest.sample(20f).copy(energy = e)
        return v to Bitmap.createBitmap(588, 588, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
    }
    private fun Bitmap.count(colour: Int, x: IntRange = 0 until width, y: IntRange = 0 until height) = x.sumOf { i -> y.count { getPixel(i, it) == colour } }
    private val base = DriveEnergy.demo(4_000L) { 20f }

    private fun near(p: Int, c: Int, by: Int) = listOf(16, 8, 0).all { kotlin.math.abs((p shr it and 255) - (c shr it and 255)) < by }

    /** [g] with [strip] under it: what is drawn there. */
    private fun under(g: Gauge, strip: Strip, e: DriveEnergy, kw: Float = 20f, peak: Boolean = false): Bitmap {
        val ctx = RuntimeEnvironment.getApplication(); val theme = GaugeLook().with(g, strip).withPeak(g, peak).theme(g, 3)
        val v: View = if (g.dial) DriftPowerGaugeView(ctx).apply { energy = e; stillTheme(theme); stillAt(DriftGaugeTelemetry(kw = kw)) }
            else SimpleGaugeView(ctx).apply { kind = g.kind; this.theme = theme; snapshot = PowerGaugeTextTest.sample(kw).copy(energy = e) }
        val side = View.MeasureSpec.makeMeasureSpec(588, View.MeasureSpec.EXACTLY); v.measure(side, side); v.layout(0, 0, 588, 588)
        val room = GaugeStrip.room(GaugeLook().with(g, Strip.POWER).theme(g, 3), 1f).toInt()
        val all = Bitmap.createBitmap(588, 588, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFF101418.toInt()); v.draw(Canvas(it)) }
        return Bitmap.createBitmap(all, 0, 588 - room, 588, room)
    }

    /** Every gauge has the graph chosen for it, told apart from the others and from one with nothing to tell. */
    @Test fun aSmallGraphUnderEach() {
        for (g in Gauge.entries) for (strip in g.strips - Strip.OFF) {
            val it = under(g, strip, base)
            assertFalse("$g $strip", it.sameAs(under(g, strip, DriveEnergy())))
            for (o in g.strips - Strip.OFF - strip) assertFalse("$g $strip $o", it.sameAs(under(g, o, base)))
        }
        // Without one nothing of the past is seen, except in the gauge that is about it
        for (g in Gauge.entries - Gauge.HISTORY) assertTrue("$g", under(g, Strip.OFF, base).sameAs(under(g, Strip.OFF, DriveEnergy())))
    }

    /** The highest power of the drive: frozen with the seconds around it, beaten by a higher one only, gone with the drive. */
    @Test fun thePeakOfTheDrive() {
        PowerTrace.clearForTest(); val from = 2_000_000L; fun at(s: Int) = from + s * 1000L
        fun drive(s: Int) = 20f + 100f * maxOf(0f, 1f - kotlin.math.abs(s - 30) / 5f)
        for (s in 0..29) PowerTrace.add(at(s), minOf(8f, drive(s)), 80f); assertNull("too little to be one", PowerTrace.peak())
        PowerTrace.clearForTest(); for (s in 0..30) PowerTrace.add(at(s), drive(s), 80f)
        PowerTrace.peak()!!.let { assertEquals(120f, it.kw, 0f); assertEquals(120f, it.around[DrivePeak.AROUND]!!, 0f); assertEquals(100f, it.around[DrivePeak.AROUND - 1]!!, 0.1f); assertTrue("not yet", it.around.drop(DrivePeak.AROUND + 1).all { v -> v == null }) }
        for (s in 31..45) PowerTrace.add(at(s), drive(s), 80f)
        val pinned = PowerTrace.peak()!!; assertEquals(pinned.around, pinned.around.reversed()); assertTrue(pinned.around.none { it == null })
        for (s in 46..400) PowerTrace.add(at(s), if (s % 40 == 0) 119f else -30f, 80f); assertEquals("frozen", pinned, PowerTrace.peak())
        PowerTrace.seen(at(400) + 300, 131f); assertEquals("read in between", 131f, PowerTrace.peak()!!.kw, 0f); assertEquals(131f, PowerTrace.peak()!!.around[DrivePeak.AROUND]!!, 0f)
        PowerTrace.seen(at(500), 180f); assertEquals("not while driving", 131f, PowerTrace.peak()!!.kw, 0f)
        PowerTrace.newDrive(); assertNull(PowerTrace.peak()); PowerTrace.add(at(501), 40f, 50f); assertEquals("each drive its own", 40f, PowerTrace.peak()!!.kw, 0f)
    }

    /** Pinned under every gauge that asks for it, whatever graph it has; under the others it is not seen. */
    @Test fun thePeakPinned() {
        val none = base.copy(peak = null)
        for (g in Gauge.entries) for (strip in g.strips) {
            assertFalse("$g $strip", under(g, strip, base, peak = true).sameAs(under(g, strip, none, peak = true)))
            assertTrue("$g $strip", under(g, strip, base).sameAs(under(g, strip, none)))
        }
    }

    /** The graph is in the middle and as wide whatever it shows, with a peak or not; the power's peak has no word, the others' figures are beside it. */
    @Test fun inTheMiddle() {
        for (g in Gauge.entries) for (strip in g.strips - Strip.OFF) for (peak in listOf(false, true)) {
            val at = "$g $strip peak $peak"; val it = under(g, strip, base, peak = peak); val none = under(g, strip, DriveEnergy(), peak = peak)
            // The gauge itself may move as the graph is lower or higher: only what is well under it
            val rows = it.height - 40 until it.height
            val drawn = (0 until it.width).filter { x -> rows.any { y -> it.getPixel(x, y) != none.getPixel(x, y) } }
            val left = it.width * 0.25f; val right = it.width * 0.75f; val slack = 9f
            val graph = drawn.filter { x -> x >= left - slack && x <= right + slack }
            assertTrue("$at: ${graph.first()} to ${graph.last()}", graph.last() > right - 14)
            val before = drawn.any { x -> x < left - slack }; val after = drawn.any { x -> x > right + slack }
            assertEquals("$at: figures before it", peak && strip != Strip.POWER, before); assertEquals("$at: the voltage after it", strip == Strip.BATTERY, after)
            if (peak && strip == Strip.POWER) assertEquals("$at: as much on both sides", graph.first().toFloat(), it.width - 1f - graph.last(), 6f)
            assertTrue("$at: nothing cut", drawn.first() > 0 && drawn.last() < it.width - 1)
        }
    }

    /** The peak stands out, in full in a colour of its own; the line that moves is still seen in front of it. */
    @Test fun thePeakStandsOut() {
        val e = base.copy(power = List(120) { 60f }, peak = DrivePeak(140f, List(17) { 140f }))
        for (theme in app.mg4dash.ui.ColourTheme.entries) for (mode in listOf(2, 3, 4, 6, 7)) {
            val look = GaugeLook().with(theme).with(Gauge.ORB, Strip.POWER).withPeak(Gauge.ORB, true).theme(Gauge.ORB, mode)
            val v = SimpleGaugeView(RuntimeEnvironment.getApplication()); val side = View.MeasureSpec.makeMeasureSpec(588, View.MeasureSpec.EXACTLY); v.measure(side, side); v.layout(0, 0, 588, 588)
            v.kind = Gauge.ORB.kind; v.theme = look; v.snapshot = PowerGaugeTextTest.sample(60f).copy(energy = e)
            val b = Bitmap.createBitmap(588, 588, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
            val room = GaugeStrip.room(look, 1f).toInt(); val column = (588 - room until 588).map { b.getPixel(400, it) }; val t = v.theme
            val red = column.count { near(it, t.redline, 6) }; val figures = column.count { near(it, t.textHero, 6) }
            assertTrue("$theme $mode: $red $figures", red > 0 || figures > 0)
            fun apart(x: Int, y: Int) = listOf(16, 8, 0).sumOf { kotlin.math.abs((x shr it and 255) - (y shr it and 255)) }
            assertTrue("$theme $mode: told apart", apart(if (figures > 0) t.textHero else t.redline, t.cruise) > 100)
            assertTrue("$theme $mode: the line in front", column.any { apart(it, t.cruise) < 200 && !near(it, t.redline, 24) })
        }
    }

    /** The power used over the line, what was recovered under it, in their own colours, and fainter than the gauge. */
    @Test fun usedAboveRecoveredUnder() {
        for (g in listOf(Gauge.ARC, Gauge.WAVES, Gauge.ORB)) {
            val t = GaugeLook().theme(g, 3)
            fun marks(kw: Float) = under(g, Strip.POWER, base.copy(power = List(120) { kw }), kw).let { b ->
                val none = under(g, Strip.POWER, DriveEnergy(), kw)
                (330 until 430).flatMap { x -> (0 until b.height).filter { y -> b.getPixel(x, y) != none.getPixel(x, y) }.map { y -> y to b.getPixel(x, y) } }
            }
            val used = marks(40f); val back = marks(-15f)
            assertTrue("$g", used.isNotEmpty() && back.isNotEmpty()); assertTrue("$g", used.map { it.first }.average() < back.map { it.first }.average())
            assertTrue("$g: never the full colour", used.none { near(it.second, t.cruise, 24) } && back.none { near(it.second, t.regen, 24) })
        }
    }

    /** The more a km took the higher its bar, in the red zone's colour over the average; the trips before have none of it. */
    @Test fun aBarForEachKm() {
        fun bars(kms: List<Float>, mine: Int = kms.size) = drawn(Gauge.HISTORY, base.copy(lastKms = kms, thisTrip = mine)).let { (v, b) -> b.count(v.theme.cruise, y = 170 until 540) to b.count(v.theme.redline, y = 170 until 540) }
        val low = bars(List(20) { 8f }); val high = bars(List(20) { 14f }); val over = bars(List(20) { 25f })
        assertTrue("$low $high", high.first > low.first * 1.5f && low.second == 0 && high.second == 0); assertTrue("$over", over.second > 5_000 && over.first > 10_000)
        assertEquals("fainter", 0 to 0, bars(List(20) { 25f }, mine = 0)); val one = bars(listOf(14f)); assertTrue("one km, one bar: $one", one.first in high.first / 30..high.first / 12)
        assertEquals(0 to 0, bars(emptyList()))
    }

    /** What is said of them, for who does not see them; and nothing known yet draws all the same. */
    @Test fun saidAndEmpty() {
        assertEquals("History: 24.4 kWh/100 km", drawn(Gauge.HISTORY, base).first.contentDescription)
        assertEquals("Liquid orb: 20.0 kW", drawn(Gauge.ORB, base).first.contentDescription)
        assertEquals("Electric ring: 20.0 kW", drawn(Gauge.LIVE, base).first.contentDescription)
        assertTrue("—" in drawn(Gauge.HISTORY, DriveEnergy()).first.contentDescription); for (g in listOf(Gauge.LIVE, Gauge.ORB)) drawn(g, DriveEnergy())
    }
}
