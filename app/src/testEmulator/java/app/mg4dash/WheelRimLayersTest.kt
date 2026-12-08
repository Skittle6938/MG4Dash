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
 * 08/12 (owner 11:51): on the xp18 rims, which show the brake through their spokes, the caliper and the disc stay still
 * while the spokes turn, and the rim's lip is drawn round them, still, so the spokes no longer seem to run into the tyre.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class WheelRimLayersTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    private class Shot(val car: Bitmap, val frames: List<Bitmap>, val rims: List<CarMotion.Companion.Rim>, val rings: List<Float>)

    /** The car with its wheels turned to each of [angles] (degrees, forward). */
    private fun shoot(view: PaintShop.View, wheel: PaintShop.Wheel, angles: List<Float>, spokes: Boolean = true): Shot {
        val cfg = PaintShop.Config(view, 0, CarPaint.byId("red"), false, wheel, true)
        val car = kotlinx.coroutines.runBlocking { PaintShop.render(ctx, cfg, 1f) }
        val m = CarMotion(ctx)
        m.threeQuarter = view == PaintShop.View.Q34
        m.picture = { car }; m.settled = { true }; m.config = { cfg }
        m.measure(View.MeasureSpec.makeMeasureSpec(car.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(car.height, View.MeasureSpec.EXACTLY))
        m.layout(0, 0, car.width, car.height)
        m.box.set(0f, 0f, car.width.toFloat(), car.height.toFloat())
        m.prepareWheels()
        m.drawSpokes = spokes
        m.setMotion(30f, false)
        val w = CarMotion.degreesPerSecond(30f, false)
        var t = 1_000_000L
        m.advance(t)
        repeat(60) { t += 33; m.advance(t) }
        val frames = angles.map { target ->
            // Forward the angle only goes down: the next time it reaches target (mod 360)
            var left = ((target - m.wheelAngle) % 360f + 360f) % 360f - 360f
            if (left == -360f) left = 0f
            t += Math.round(left / w * 1000.0); m.advance(t)
            Bitmap.createBitmap(car.width, car.height, Bitmap.Config.ARGB_8888).also { b ->
                val c = Canvas(b); c.drawBitmap(car, 0f, 0f, null); m.draw(c)
            }
        }
        m.stop()
        return Shot(car, frames, m.rims(view, wheel.id), m.ringRadii)
    }

    private fun orange(p: Int): Boolean {
        val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
        return r > 120 && r > g + 45 && r > b + 70
    }

    /** The pixels inside [rim]'s lip, render pixels. */
    private fun inside(rim: CarMotion.Companion.Rim, car: Bitmap): List<Pair<Int, Int>> {
        val inv = android.graphics.Matrix().also { CarMotion.rimMatrix(rim).invert(it) }
        val out = ArrayList<Pair<Int, Int>>()
        val p = FloatArray(2)
        val e = maxOf(rim.a, rim.b).toInt() + 2
        for (y in (rim.ey - e).toInt()..(rim.ey + e).toInt()) for (x in (rim.ex - e).toInt()..(rim.ex + e).toInt()) {
            if (x !in 0 until car.width || y !in 0 until car.height) continue
            p[0] = x + .5f; p[1] = y + .5f; inv.mapPoints(p)
            if (Math.hypot(p[0].toDouble(), p[1].toDouble()) < .9) out += x to y
        }
        return out
    }

    private val angles = listOf(-15f, -36f, -50f, -100f, -150f)

    private fun light(p: Int): Boolean {
        val hsv = FloatArray(3); android.graphics.Color.colorToHSV(p, hsv)
        return hsv[2] > .55f && hsv[1] < .25f
    }

    @Test fun theBrakeStaysStillWithNoTraceOfTheSpokes() {
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) {
            // Without the turning spokes: what is drawn is the still layers alone
            val s = shoot(view, PaintShop.Wheel.XP18, angles, spokes = false)
            for ((i, rim) in s.rims.withIndex()) {
                val px = inside(rim, s.car)
                // The same pixels at every angle: disc and caliper never turn
                for ((a, f) in angles.zip(s.frames).drop(1)) {
                    val diff = px.count { (x, y) -> f.getPixel(x, y) != s.frames[0].getPixel(x, y) }
                    assertTrue("${view.key} rim $i at $a°: $diff pixels changed", diff == 0)
                }
                val f = s.frames[0]
                // The caliper whole (as much as the spokes let see, give or take its smoothed edge), the spokes' grey gone
                val o0 = px.count { (x, y) -> orange(s.car.getPixel(x, y)) }
                val o1 = px.count { (x, y) -> orange(f.getPixel(x, y)) }
                val l0 = px.count { (x, y) -> light(s.car.getPixel(x, y)) }
                val l1 = px.count { (x, y) -> light(f.getPixel(x, y)) }
                println("LAYERS ${view.key} rim $i still layer: caliper $o0 -> $o1 px, light grey $l0 -> $l1 px")
                assertTrue("${view.key} rim $i: caliper $o0 -> $o1", o1 >= o0 * .97)
                assertTrue("${view.key} rim $i: spokes left $l1 of $l0", l1 < l0 * .08)
            }
        }
    }

    @Test fun theLipIsDrawnStill() {
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) {
            val s = shoot(view, PaintShop.Wheel.XP18, angles)
            for ((i, rim) in s.rims.withIndex()) {
                val m = CarMotion.rimMatrix(rim)
                val p = FloatArray(2)
                var light = 0; var same = 0; val n = 90
                for (k in 0 until n) {
                    val th = 2 * Math.PI * k / n
                    p[0] = (s.rings[i] * Math.cos(th)).toFloat(); p[1] = (s.rings[i] * Math.sin(th)).toFloat()
                    m.mapPoints(p)
                    val x = p[0].toInt(); val y = p[1].toInt()
                    // The lip is thin where the rim is seen edge-on: the point or one next to it
                    val near = (-1..1).flatMap { dy -> (-1..1).map { dx -> x + dx to y + dy } }
                    fun lip(p: Int): Boolean { val hsv = FloatArray(3); android.graphics.Color.colorToHSV(p, hsv); return hsv[2] > .45f && hsv[1] < .25f }
                    if (near.any { (xx, yy) -> lip(s.frames[0].getPixel(xx, yy)) }) light++
                    if (near.any { (xx, yy) -> lip(s.frames[0].getPixel(xx, yy)) && s.frames.all { Math.abs((it.getPixel(xx, yy) shr 8 and 255) - (s.frames[0].getPixel(xx, yy) shr 8 and 255)) < 8 } }) same++
                }
                // On the rim's own lip (found on the picture), not inside it: one lip only
                assertTrue("${view.key} rim $i: ring at ${s.rings[i]}", s.rings[i] in .93f..1.02f)
                println("LAYERS ${view.key} rim $i ring at ${s.rings[i]} lip: light $light/$n, unchanged $same/$n")
                assertTrue("${view.key} rim $i: lip light at $light/$n points", light >= n * .9)
                assertTrue("${view.key} rim $i: lip still at $same/$n points", same >= n * .9)
            }
        }
    }

    @Test fun theSpokesTurn() {
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) {
            val s = shoot(view, PaintShop.Wheel.XP18, listOf(-36f))
            for ((i, rim) in s.rims.withIndex()) {
                val px = inside(rim, s.car)
                val d = px.sumOf { (x, y) ->
                    val p = s.car.getPixel(x, y); val q = s.frames[0].getPixel(x, y)
                    (Math.abs((p shr 16 and 255) - (q shr 16 and 255)) + Math.abs((p shr 8 and 255) - (q shr 8 and 255)) + Math.abs((p and 255) - (q and 255))) / 3.0
                } / px.size
                println("LAYERS ${view.key} rim $i half a spoke: $d")
                assertTrue("${view.key} rim $i: the spokes moved by half a gap ($d)", d > 20)
            }
        }
    }

    @Test fun otherWheelsAreNotSplit() {
        for (wheel in PaintShop.Wheel.entries) assertTrue((wheel == PaintShop.Wheel.XP18) == (wheel.id in CarMotion.BRAKE_WHEELS))
    }
}
