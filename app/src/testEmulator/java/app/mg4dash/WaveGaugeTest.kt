package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import app.mg4dash.ui.ColourTheme
import app.mg4dash.ui.DriftGaugeMath.DriftGaugeTelemetry
import app.mg4dash.ui.DriftGaugeMath.PowerScale
import app.mg4dash.ui.DriftPowerGaugeView
import app.mg4dash.ui.Gauge
import app.mg4dash.ui.GaugeLook
import app.mg4dash.ui.WaveDial
import app.mg4dash.ui.WaveMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** The Waves gauge: how its two waves move, and what is seen of them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class WaveGaugeTest {
    private val scale = PowerScale.forModel(64, false)

    /** [seconds] of a drive whose power at each moment is [kw]; [each] is called on every frame. */
    private fun WaveMotion.drive(seconds: Float, fps: Int = 60, each: (Float) -> Unit = {}, kw: (Float) -> Float) = apply {
        for (i in 0 until (seconds * fps).toInt()) { val t = i / fps.toFloat(); step(kw(t), 1f / fps, scale); each(t) }
    }
    private fun ramp(from: Float, to: Float, over: Float) = { t: Float -> from + (to - from) * (t / over).coerceIn(0f, 1f) }
    private fun at(kw: Float) = WaveMotion().apply { snap(kw, scale) }

    /** A constant load is calm at any level, the jitter of a real drive included, and does not ask for every frame. */
    @Test fun aSteadyDriveIsCalm() {
        for (kw in listOf(14f, 62f, 150f, -35f)) {
            val m = at(kw); val noise = java.util.Random(7); var now = kw
            m.drive(20f, each = { t -> if (t > 1f) { assertEquals("$kw at $t", WaveMotion.CRUISE_HZ, m.top.hz, 0.03f); assertFalse("$kw", m.quick) } }) { t -> if ((t * 60).toInt() % 10 == 0) now = kw + (noise.nextFloat() - 0.5f) * 5f; now }
        }
        // Slowly up to speed is no surge either
        val m = at(10f); m.drive(20f, each = { assertTrue(m.power.hz < WaveMotion.CRUISE_HZ * 1.2f) }, kw = ramp(10f, 70f, 20f))
    }

    /** Full throttle: up at once, no faster than for 100 kW, then down again little by little though the power stays. */
    @Test fun aChangeSurgesThenSettles() {
        val m = at(10f); var top = 0f; var topAt = 0f
        m.drive(1f, each = { t -> if (m.power.hz > top) { top = m.power.hz; topAt = t } }, kw = ramp(10f, 150f, 0.5f))
        assertTrue("$top", top > WaveMotion.MAX_HZ * 0.85f); assertTrue("quickly: $topAt", topAt < 0.9f); assertTrue(m.quick)
        var last = m.power.hz
        m.drive(6f, each = { assertTrue("only down", m.power.hz <= last + 1e-4f); last = m.power.hz }) { 150f }
        assertEquals("calm again at full power", WaveMotion.CRUISE_HZ, m.power.hz, 0.06f)

        fun most(change: Float) = at(10f).let { w -> var hz = 0f; w.drive(2f, each = { hz = maxOf(hz, w.power.hz) }, kw = ramp(10f, 10f + change, 0.05f)); hz }
        val speeds = listOf(0f, 20f, 40f, 70f, 100f).map(::most); for ((a, b) in speeds.zipWithNext()) assertTrue("$speeds", b > a)
        // More than that lasts longer, and is no faster than the most
        for (more in listOf(150f, 340f)) assertTrue("${most(more)}", most(more) in speeds.last()..WaveMotion.MAX_HZ)
    }

    /** Lifting off into braking: the green one surges, comes on top and lights up while the blue one goes back to rest. */
    @Test fun fromPowerToRegeneration() {
        val m = at(80f); assertFalse(m.regenOnTop); assertEquals(1f, m.power.lit, 0f); assertEquals(0f, m.regen.lit, 0f)
        var most = 0f; m.drive(1.2f, each = { most = maxOf(most, m.regen.hz) }, kw = ramp(80f, -45f, 0.4f))
        assertTrue("$most", most > WaveMotion.MAX_HZ * 0.75f); assertTrue(m.regenOnTop); assertTrue(m.regen.lit > 0.9f && m.power.lit < 0.1f); assertTrue(m.regen.height > m.power.height)
        m.drive(8f) { -45f }
        assertEquals(WaveMotion.CRUISE_HZ, m.regen.hz, 0.05f); assertEquals("a slow ripple", WaveMotion.IDLE_HZ, m.power.hz, 0.03f); assertEquals(WaveMotion.IDLE_HEIGHT, m.power.height, 0.01f)
        m.drive(8f) { 0f }; assertTrue("both at rest, the last one still over", m.regenOnTop && m.regen.lit < 0.01f && m.power.lit < 0.01f)
        for (w in listOf(m.power, m.regen)) assertEquals(WaveMotion.IDLE_HZ, w.hz, 0.05f)
    }

    @Test fun higherWithTheLoad() {
        for (side in listOf(1f, -1f)) {
            val heights = (0..20).map { WaveMotion.heightAt(side * it / 20f * (if (side > 0) scale.maxDrawKw else scale.maxRegenKw), scale) }
            for ((a, b) in heights.zipWithNext()) assertTrue("$heights", b > a && b - a < 0.08f)
            assertEquals(1f, heights.last(), 1e-3f); assertEquals("no higher", 1f, WaveMotion.heightAt(side * 900f, scale), 1e-3f)
        }
        // Little by little, never in one go
        val m = at(5f); var was = m.power.height; m.drive(2f, each = { assertTrue(abs(m.power.height - was) < 0.06f); was = m.power.height }) { 160f }; assertEquals(WaveMotion.heightAt(160f, scale), was, 0.01f)
    }

    /** Seen the same whatever the pace the frames come at. */
    @Test fun theSameAtAnyPace() {
        val runs = listOf(60, 30, 15).map { fps -> at(10f).drive(1.5f, fps = fps, kw = ramp(10f, 120f, 0.8f)) }
        for (m in runs.drop(1)) { assertEquals(runs[0].power.hz, m.power.hz, 0.25f); assertEquals(runs[0].power.height, m.power.height, 0.03f) }
        val long = at(50f); long.step(50f, 30f, scale); assertTrue("after a pause, no jump", long.power.phase < 0.1f)
    }

    private fun view() = DriftPowerGaugeView(RuntimeEnvironment.getApplication()).apply { val side = View.MeasureSpec.makeMeasureSpec(584, View.MeasureSpec.EXACTLY); measure(side, side); layout(0, 0, 584, 584) }
    private fun DriftPowerGaugeView.at(kw: Float, look: GaugeLook = GaugeLook(), mode: Int = 3, move: (WaveMotion) -> Unit = {}): Bitmap {
        stillTheme(look.theme(Gauge.WAVES, mode)); stillAt(DriftGaugeTelemetry(kw = kw)); move(motion)
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFF000000.toInt()); draw(Canvas(it)) }
    }
    private fun blue(p: Int) = (p and 255) - (p shr 16 and 255) > 90 && (p and 255) > (p shr 8 and 255) + 30
    private fun green(p: Int) = (p shr 8 and 255) - (p shr 16 and 255) > 90 && (p shr 8 and 255) > (p and 255) + 30
    /** How much of the circle at [out] of the radius is of the colour [on], over the angles [from] to [to], clockwise from the top. */
    private fun Bitmap.around(out: Float, from: Int, to: Int, on: (Int) -> Boolean): Int {
        val r = width * WaveDial.RADIUS * out
        return (from until to).count { a -> val x = Math.toRadians(a - 90.0); (-2..2).any { k -> on(getPixel((width / 2 + (r + k) * Math.cos(x)).toInt().coerceIn(0, width - 1), (height / 2 + (r + k) * Math.sin(x)).toInt().coerceIn(0, height - 1))) } }
    }

    /** The waves are the loop: inside the gauge at their highest, with no bar and no marks on the edge, nor between them and the figures. */
    @Test fun nothingAroundTheWaves() {
        assertTrue(WaveDial.BASE + WaveDial.WAVE_HEIGHT < 1f)
        val v = view(); val calm = WaveDial.WAVE_HEIGHT * WaveMotion.IDLE_HEIGHT
        for (kw in listOf(0f, 20f, 160f, -15f, -48f)) {
            val b = v.at(kw); val most = maxOf(WaveDial.WAVE_HEIGHT * WaveMotion.heightAt(kw, scale), calm) + 0.04f
            for (out in listOf(WaveDial.BASE + most, 1.02f, WaveDial.BASE - most)) assertEquals("$kw at $out", 0, b.around(out, 0, 360) { p -> blue(p) || green(p) })
            // All around, whatever the power
            val on: (Int) -> Boolean = if (kw < 0f) ::green else if (kw > scale.peakKw) { p -> (p shr 16 and 255) - (p shr 8 and 255) > 90 } else ::blue; val band = (-20..20).map { WaveDial.BASE + it * WaveDial.WAVE_HEIGHT / 20f }
            if (kw != 0f) assertTrue("$kw", (0 until 360).count { a -> band.any { b.around(it, a, a + 1, on) > 0 } } > 350)
        }
    }

    /** Two waves, both always there, crossing on the same circle; the blue one turns clockwise and the green one the other way. */
    @Test fun twoWavesThroughEachOther() {
        assertTrue(WaveDial.angle(0.25f) > 0f && WaveDial.regenAngle(0.25f) < 0f); assertTrue("never one on the other", WaveDial.CRESTS != WaveDial.REGEN_CRESTS)
        val v = view()
        /** Where the wave of the colour [on], of [crests], is highest, in crests from the top. */
        fun crest(b: Bitmap, crests: Int, on: (Int) -> Boolean): Float {
            val step = 360f / crests; val outer = (0 until 360).filter { a -> b.around(WaveDial.BASE + WaveDial.WAVE_HEIGHT * 0.8f, a, a + 1, on) > 0 }
            val x = outer.map { Math.toRadians((it / step * 360.0)) }; return ((Math.toDegrees(Math.atan2(x.sumOf(Math::sin), x.sumOf(Math::cos))) + 360) % 360 / 360).toFloat()
        }
        for ((kw, on, way) in listOf(Triple(95f, ::blue, 1), Triple(-49f, ::green, -1))) {
            fun turned(t: Float) = crest(v.at(kw) { m -> repeat((t * 50).toInt()) { m.step(kw, 0.02f, scale) } }, if (way > 0) WaveDial.CRESTS else WaveDial.REGEN_CRESTS, on)
            val from = turned(0f); val to = turned(0.4f); val by = ((to - from) * way + 1f) % 1f
            assertEquals("$kw: $from to $to", 0.4f * WaveMotion.CRUISE_HZ, by, 0.06f)
        }
        for (kw in listOf(60f, 0f, -30f)) {
            val b = v.at(kw); val band = (-10..10).map { WaveDial.BASE + it * WaveDial.WAVE_HEIGHT / 10f }
            fun tinted(p: Int, g: Boolean) = (p shr 8 and 255).let { green -> val blue = p and 255; val red = p shr 16 and 255; if (g) green > blue + 12 && green > red + 25 else blue > green + 12 && blue > red + 25 }
            for (g in listOf(true, false)) assertTrue("$kw ${if (g) "green" else "blue"}", band.sumOf { b.around(it, 0, 360) { p -> tinted(p, g) } } > 150)
        }
    }

    /** The colours of the other gauges, in every theme and drive mode; only where the power's would be the regeneration's, another of the theme. */
    @Test fun theOthersColours() {
        fun apart(a: Int, b: Int) = listOf(16, 8, 0).sumOf { abs((a shr it and 255) - (b shr it and 255)) }
        var same = 0
        for (c in ColourTheme.entries) for (m in listOf(2, 3, 4, 6, 7, null)) {
            val look = GaugeLook().with(c); val t = look.theme(Gauge.WAVES, m); val orb = look.theme(Gauge.ORB, m)
            assertEquals("$c $m", orb.regen, t.regen); assertEquals("$c $m", orb.redline, t.redline); assertTrue("$c $m", apart(t.cruise, t.regen) > 90)
            if (apart(orb.cruise, orb.regen) > 90) { assertEquals("$c $m", orb.cruise, t.cruise); same++ }
        }
        assertEquals("all but Eco in Original", 29, same)
    }

    /** Red near the peak as the others, the power's wave only, and no longer once the power is gone. */
    @Test fun redNearThePeak() {
        fun red(p: Int) = (p shr 16 and 255) - (p shr 8 and 255) > 90 && (p shr 16 and 255) > (p and 255) + 60
        val v = view(); val band = (-20..20).map { WaveDial.BASE + it * WaveDial.WAVE_HEIGHT / 20f }
        fun seen(kw: Float, on: (Int) -> Boolean) = v.at(kw).let { b -> (0 until 360).count { a -> band.any { b.around(it, a, a + 1, on) > 0 } } }
        assertTrue(seen(scale.peakKw, ::red) > 340); assertEquals(0, seen(scale.peakKw, ::blue))
        for (kw in listOf(0f, 60f, -48f)) assertEquals("$kw", 0, seen(kw, ::red))
    }
}
