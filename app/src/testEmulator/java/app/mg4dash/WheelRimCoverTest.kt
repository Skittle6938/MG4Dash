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
 * 08/12 (owner 10:04, a still part at the top of the front rim in 3/4): the turning disc covers the whole rim. The
 * aero17 rim has five spokes: turned by exactly one spoke's gap (72°), a rim fully covered looks as it does still; a
 * piece left out of the disc stays still while the disc's own copy of it moves, and shows as a difference.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class WheelRimCoverTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    /** Mean difference (0-255) around each rim, between the still car and the car with its wheels turned by 72°. */
    private fun offByOneSpoke(view: PaintShop.View, wheel: PaintShop.Wheel = PaintShop.Wheel.AERO17): Map<String, Double> {
        val cfg = PaintShop.Config(view, 0, CarPaint.byId("red"), false, wheel, true)
        val car = kotlinx.coroutines.runBlocking { PaintShop.render(ctx, cfg, 1f) }
        val m = CarMotion(ctx)
        m.threeQuarter = view == PaintShop.View.Q34
        m.picture = { car }; m.settled = { true }; m.config = { cfg }
        m.measure(View.MeasureSpec.makeMeasureSpec(car.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(car.height, View.MeasureSpec.EXACTLY))
        m.layout(0, 0, car.width, car.height)
        m.box.set(0f, 0f, car.width.toFloat(), car.height.toFloat())
        m.prepareWheels()
        // What stands still: the picture, and a layered rim's own layers unturned (its rebuilt brake, its lip)
        val still = Bitmap.createBitmap(car.width, car.height, Bitmap.Config.ARGB_8888)
        Canvas(still).let { it.drawBitmap(car, 0f, 0f, null); m.draw(it) }
        // Steady speed first, then one step that lands on -72° (forward: anticlockwise)
        m.setMotion(30f, false)
        var t = 1_000_000L
        m.advance(t)
        repeat(60) { t += 33; m.advance(t) }
        val w = CarMotion.degreesPerSecond(30f, false)
        var left = ((-72f - m.wheelAngle) % 360f + 360f) % 360f
        if (w < 0) left -= 360f
        t += Math.round(left / w * 1000.0); m.advance(t)
        val b = Bitmap.createBitmap(car.width, car.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.drawBitmap(car, 0f, 0f, null); m.draw(c)
        m.stop()
        val an = PaintShop.meta(ctx).getValue(view).anchors
        return listOf("front", "rear").associateWith { key ->
            val o = an.getJSONObject(key); val cc = o.getJSONArray("c")
            val cx = cc.getDouble(0); val cy = cc.getDouble(1); val ry = o.getDouble("ry")
            var sum = 0.0; var n = 0
            for (y in (cy - ry).toInt()..(cy + ry).toInt()) for (x in (cx - ry).toInt()..(cx + ry).toInt()) {
                if (Math.hypot(x - cx, y - cy) > ry * .8) continue
                val p = still.getPixel(x, y); val q = b.getPixel(x, y)
                sum += (Math.abs((p shr 16 and 255) - (q shr 16 and 255)) + Math.abs((p shr 8 and 255) - (q shr 8 and 255)) + Math.abs((p and 255) - (q and 255))) / 3.0
                n++
            }
            sum / n
        }.also { println("RIMCOVER ${view.key} ${wheel.id} angle ${m.wheelAngle}: $it") }
    }

    @Test fun threeQuarterRimsTurnWhole() {
        val d = offByOneSpoke(PaintShop.View.Q34)
        for ((k, v) in d) assertTrue("3/4 $k rim: ${"%.2f".format(v)} off after one spoke's turn", v < LIMIT)
    }

    @Test fun profileRimsTurnWhole() {
        val d = offByOneSpoke(PaintShop.View.SIDE)
        for ((k, v) in d) assertTrue("profile $k rim: ${"%.2f".format(v)} off after one spoke's turn", v < LIMIT)
    }

    /** 08/12 (owner 11:51): the xp18's spokes turn alone, between its still brake and its still lip, and still cover it. */
    @Test fun layeredRimsTurnWhole() {
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) {
            val d = offByOneSpoke(view, PaintShop.Wheel.XP18)
            for ((k, v) in d) assertTrue("${view.key} xp18 $k rim: ${"%.2f".format(v)} off after one spoke's turn", v < LAYERED_LIMIT)
        }
    }

    private companion object { const val LIMIT = 8.0
        /** A layered rim: the spokes' soft edge over the rebuilt brake adds a little. */
        const val LAYERED_LIMIT = 10.0 }
}
