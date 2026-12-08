package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View
import app.mg4dash.showroom.CarMotion
import app.mg4dash.showroom.CarPaint
import app.mg4dash.showroom.PaintShop
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 08/12 (owner 10:04, a still part at the top of the front rim in 3/4): each rim turned, zoomed, with what never moves. */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class WheelRimShots {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val out = File("build/screenshots/wheel_rims").apply { mkdirs() }

    @Test fun rims() {
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) for (wheel in PaintShop.Wheel.entries) {
            val cfg = PaintShop.Config(view, 0, CarPaint.byId("red"), false, wheel, true)
            val car = kotlinx.coroutines.runBlocking { PaintShop.render(ctx, cfg, 1f) }
            val m = CarMotion(ctx)
            m.threeQuarter = view == PaintShop.View.Q34
            m.picture = { car }; m.settled = { true }; m.config = { cfg }
            m.measure(View.MeasureSpec.makeMeasureSpec(car.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(car.height, View.MeasureSpec.EXACTLY))
            m.layout(0, 0, car.width, car.height)
            m.box.set(0f, 0f, car.width.toFloat(), car.height.toFloat())
            m.setMotion(30f, false); m.prepareWheels()
            var t = SystemClock.uptimeMillis()
            val frames = (0 until 12).map {
                t += 33; m.advance(t)
                val b = Bitmap.createBitmap(car.width, car.height, Bitmap.Config.ARGB_8888)
                val c = Canvas(b); c.drawBitmap(car, 0f, 0f, null); m.draw(c); b
            }
            m.stop()
            val an = PaintShop.meta(ctx).getValue(view).anchors
            for (key in listOf("front", "rear")) {
                val o = an.getJSONObject(key); val cc = o.getJSONArray("c")
                val r = (o.optDouble("ry", 90.0) * 1.25).toInt()
                val x0 = (cc.getDouble(0) - r).toInt().coerceAtLeast(0); val y0 = (cc.getDouble(1) - r).toInt().coerceAtLeast(0)
                val w = minOf(2 * r, car.width - x0); val h = minOf(2 * r, car.height - y0)
                // Still, turned, and the still picture with in magenta the pixels no frame ever changed inside the rim's box
                val z = 4
                val sheet = Bitmap.createBitmap(w * z * 3, h * z, Bitmap.Config.ARGB_8888)
                val sc = Canvas(sheet)
                val p = android.graphics.Paint()
                fun put(b: Bitmap, i: Int, cut: Boolean = true) = sc.drawBitmap(Bitmap.createScaledBitmap(if (cut) Bitmap.createBitmap(b, x0, y0, w, h) else b, w * z, h * z, false), (i * w * z).toFloat(), 0f, p)
                put(car, 0); put(frames[6], 1)
                val still = Bitmap.createBitmap(car, x0, y0, w, h).copy(Bitmap.Config.ARGB_8888, true)
                val moved = BooleanArray(w * h)
                for (f in frames) for (yy in 0 until h) for (xx in 0 until w) if (f.getPixel(x0 + xx, y0 + yy) != car.getPixel(x0 + xx, y0 + yy)) moved[yy * w + xx] = true
                var keep = 0
                for (yy in 0 until h) for (xx in 0 until w) {
                    if (moved[yy * w + xx]) still.setPixel(xx, yy, 0xFF203040.toInt()) else {
                        // A neighbour moved: the edge of the turning disc
                        val nb = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1).any { (dx, dy) -> val a = xx + dx; val bb = yy + dy; a in 0 until w && bb in 0 until h && moved[bb * w + a] }
                        if (nb) { still.setPixel(xx, yy, 0xFFFF00FF.toInt()); keep++ }
                    }
                }
                put(still, 2, false)
                // Light rim pixels (lip, spokes) near the hub that no frame moved
                val cx = cc.getDouble(0); val cy = cc.getDouble(1); val ry = o.getDouble("ry")
                var light = 0
                val hsv = FloatArray(3)
                for (yy in 0 until h) for (xx in 0 until w) {
                    if (moved[yy * w + xx]) continue
                    if (Math.hypot(x0 + xx - cx, y0 + yy - cy) > ry * .85) continue
                    android.graphics.Color.colorToHSV(car.getPixel(x0 + xx, y0 + yy), hsv)
                    if (hsv[2] > .47f && hsv[1] < .24f) light++
                }
                println("RIM ${view.key} ${wheel.id} $key still light pixels: $light")
                File(out, "${view.key}_${wheel.id}_$key.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
                // The turning frames of this rim, for an animation
                frames.forEachIndexed { i, f -> File(out, "${view.key}_${wheel.id}_${key}_f$i.png").outputStream().use { Bitmap.createScaledBitmap(Bitmap.createBitmap(f, x0, y0, w, h), w * 2, h * 2, true).compress(Bitmap.CompressFormat.PNG, 100, it) } }
            }
        }
    }
}
