package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import app.mg4dash.showroom.CarMotion
import app.mg4dash.showroom.CarPaint
import app.mg4dash.showroom.PaintShop
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 08/12 (owner 13:29, the logo of the xp18 off-centre in three-quarter view): on every wheel, in both views, the logo at
 * the hub turns on itself. Its round outline (the octagon, the ring around the badge) is symmetric through its centre:
 * that centre is found in each frame of a whole turn, and must not move.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class WheelLogoTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    private class Gray(b: Bitmap) {
        val w = b.width; val h = b.height
        val v = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }.let { px -> FloatArray(px.size) { i -> val p = px[i]; .3f * (p shr 16 and 255) + .59f * (p shr 8 and 255) + .11f * (p and 255) } }
        fun at(x: Float, y: Float): Float {
            val x0 = (x - .5f).toInt().coerceIn(0, w - 2); val y0 = (y - .5f).toInt().coerceIn(0, h - 2)
            val fx = (x - .5f - x0).coerceIn(0f, 1f); val fy = (y - .5f - y0).coerceIn(0f, 1f)
            val a = v[y0 * w + x0]; val b = v[y0 * w + x0 + 1]; val c = v[(y0 + 1) * w + x0]; val d = v[(y0 + 1) * w + x0 + 1]
            return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy
        }
    }

    /** The point about which the outline (ellipse [a], [b] along [tilt], radii .5 to 1.1) is most symmetric, near ([x], [y]). */
    private fun centre(g: Gray, x: Float, y: Float, a: Float, b: Float, tilt: Float): Pair<Float, Float> {
        val t = Math.toRadians(tilt.toDouble())
        val off = ArrayList<FloatArray>()
        for (ri in 0..6) { val rr = .5f + ri * .1f; for (k in 0 until 36) { val ph = Math.PI * k / 36
            val u = rr * a * Math.cos(ph); val v = rr * b * Math.sin(ph)
            off += floatArrayOf((u * Math.cos(t) - v * Math.sin(t)).toFloat(), (u * Math.sin(t) + v * Math.cos(t)).toFloat()) } }
        var best = Float.MAX_VALUE; var bx = x; var by = y
        var dy = -2.5f
        while (dy <= 2.5f) { var dx = -2.5f
            while (dx <= 2.5f) {
                val px = x + dx; val py = y + dy
                var s = 0f; for (o in off) s += Math.abs(g.at(px + o[0], py + o[1]) - g.at(px - o[0], py - o[1]))
                if (s < best) { best = s; bx = px; by = py }
                dx += .1f }
            dy += .1f }
        return bx to by
    }

    private fun check(view: PaintShop.View, wheel: PaintShop.Wheel): Double {
        val cfg = PaintShop.Config(view, 0, CarPaint.byId("red"), false, wheel, true)
        val car = kotlinx.coroutines.runBlocking { PaintShop.render(ctx, cfg, 1f) }
        val m = CarMotion(ctx)
        m.threeQuarter = view == PaintShop.View.Q34
        m.picture = { car }; m.settled = { true }; m.config = { cfg }
        m.measure(View.MeasureSpec.makeMeasureSpec(car.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(car.height, View.MeasureSpec.EXACTLY))
        m.layout(0, 0, car.width, car.height)
        m.box.set(0f, 0f, car.width.toFloat(), car.height.toFloat())
        m.prepareWheels()
        m.setMotion(30f, false)
        var t = 1_000_000L
        val rims = m.rims(view, wheel.id)
        val frames = (0 until 12).map {
            t += 93; m.advance(t)   // about 30° a frame at 30 km/h: a whole turn
            Bitmap.createBitmap(car.width, car.height, Bitmap.Config.ARGB_8888).also { b -> val c = Canvas(b); c.drawBitmap(car, 0f, 0f, null); m.draw(c) }
        }
        m.stop()
        var worst = 0.0
        for ((i, rim) in rims.withIndex()) {
            var moved = 0.0
            val lg = rim.logo
            val x = lg?.get(0) ?: rim.hx; val y = lg?.get(1) ?: rim.hy
            // The xp18's badge is the large octagon; the others, a small ring round it
            val f = if (wheel == PaintShop.Wheel.XP18) OCTAGON else RING
            val g0 = Gray(car)
            val c0 = centre(g0, x, y, rim.a * f, rim.b * f, rim.tilt)
            for (fr in frames) {
                val c = centre(Gray(fr), c0.first, c0.second, rim.a * f, rim.b * f, rim.tilt)
                moved = maxOf(moved, Math.hypot((c.first - c0.first).toDouble(), (c.second - c0.second).toDouble()))
            }
            worst = maxOf(worst, moved)
            println("LOGO ${view.key} ${wheel.id} rim $i: centre ${"%.1f, %.1f".format(c0.first, c0.second)} moved at most ${"%.2f".format(moved)} px")
        }
        return worst
    }

    @Test fun theLogoTurnsOnItself() {
        val bad = ArrayList<String>()
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) for (w in PaintShop.Wheel.entries) {
            val d = check(view, w)
            if (d > LIMIT) bad += "${view.key} ${w.id}: ${"%.2f".format(d)} px"
        }
        assertTrue("logo centre moved: $bad", bad.isEmpty())
    }

    private companion object {
        /** The ring around the badge: this much of the lip's half axes. */
        const val RING = .065f
        const val OCTAGON = .085f
        /**
         * The measure itself wavers by about half a pixel (the badge's letters turn inside its outline; the profile views,
         * never changed, read up to 0.5): a whole pixel. Before the fix the logo went round by 1.5 to 2.1 px in
         * three-quarter view.
         */
        const val LIMIT = 1.0
    }
}
