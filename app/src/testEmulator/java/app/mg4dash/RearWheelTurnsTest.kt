package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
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

/** #202: in three-quarter view the rear wheel turned too, as much as the front one, for every rim and body. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class RearWheelTurnsTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    private fun moved(cfg: PaintShop.Config): Map<String, Int> {
        val car = kotlinx.coroutines.runBlocking { PaintShop.render(ctx, cfg, 1f) }
        val m = CarMotion(ctx)
        m.threeQuarter = cfg.view == PaintShop.View.Q34
        m.picture = { car }; m.settled = { true }; m.config = { cfg }
        m.measure(View.MeasureSpec.makeMeasureSpec(car.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(car.height, View.MeasureSpec.EXACTLY))
        m.layout(0, 0, car.width, car.height)
        m.box.set(0f, 0f, car.width.toFloat(), car.height.toFloat())
        m.setMotion(30f, false); m.prepareWheels()
        var t = SystemClock.uptimeMillis()
        val frames = (0 until 6).map {
            t += 33; m.advance(t)
            val b = Bitmap.createBitmap(car.width, car.height, Bitmap.Config.ARGB_8888)
            val c = Canvas(b); c.drawBitmap(car, 0f, 0f, null); m.draw(c); b
        }
        m.stop()
        val an = PaintShop.meta(ctx).getValue(cfg.view).anchors
        val s = car.width.toFloat() / PaintShop.meta(ctx).getValue(cfg.view).w
        return listOf("front", "rear").associateWith { key ->
            val o = an.getJSONObject(key); val cc = o.getJSONArray("c"); val r = o.optDouble("ry", 60.0) * s
            val cx = cc.getDouble(0) * s; val cy = cc.getDouble(1) * s
            var n = 0
            for (y in (cy - r).toInt()..(cy + r).toInt()) for (x in (cx - r).toInt()..(cx + r).toInt()) {
                if (x !in 0 until car.width || y !in 0 until car.height) continue
                if (frames.zipWithNext().any { (a, b) -> a.getPixel(x, y) != b.getPixel(x, y) }) n++
            }
            n
        }
    }

    @Test fun rearTurnsLikeTheFront() {
        val bad = mutableListOf<String>()
        for (wheel in PaintShop.Wheel.entries) for (body in 0..1) for (spoiler in listOf(false, true)) {
            val cfg = PaintShop.Config(PaintShop.View.Q34, body, CarPaint.byId("red"), spoiler, wheel, true)
            val n = moved(cfg)
            println("Q34 ${wheel.id} body=$body roof=$spoiler moved $n")
            if (n.getValue("rear") < n.getValue("front") / 4) bad += "${wheel.id} body=$body roof=$spoiler $n"
        }
        assertTrue("rear wheel still: $bad", bad.isEmpty())
    }
}
