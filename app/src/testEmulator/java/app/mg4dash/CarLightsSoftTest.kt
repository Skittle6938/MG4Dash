package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import app.mg4dash.showroom.CarMotion
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * owner 08/12 15:19: the lamps' light diffuse, "as if it really came out of the lamps". Drawn alone at the renders' size:
 * no hard edge anywhere (neighbouring pixels' alpha close), the light strongest on the lamp itself and gone a little
 * way off it, and its colour still the indicators' amber or the stop lights' red.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class CarLightsSoftTest {
    private fun lit(q: Boolean, brake: Boolean): Bitmap {
        val ctx = RuntimeEnvironment.getApplication()
        val w = if (q) 1600 else 1840; val h = if (q) 720 else 680
        val m = CarMotion(ctx)
        m.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        m.layout(0, 0, w, h); m.box.set(0f, 0f, w.toFloat(), h.toFloat()); m.threeQuarter = q
        if (brake) m.setBrake(true) else m.setSignal(CarMotion.Signal.LEFT)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { m.draw(Canvas(it)) }
    }

    private fun alpha(b: Bitmap, x: Int, y: Int) = b.getPixel(x, y) ushr 24

    @Test fun noHardEdge() {
        for (q in listOf(true, false)) for (brake in listOf(false, true)) {
            val b = lit(q, brake)
            var step = 0
            for (y in 1 until b.height) for (x in 1 until b.width) {
                val a = alpha(b, x, y)
                step = maxOf(step, Math.abs(a - alpha(b, x - 1, y)), Math.abs(a - alpha(b, x, y - 1)))
            }
            // The former stroke: from nothing to 85 % within a pixel or two (about 100 a pixel)
            assertTrue("q34=$q brake=$brake: an alpha step of $step between neighbours", step <= 40)
        }
    }

    @Test fun strongestOnTheLampGoneOffIt() {
        // The rear indicator's middle, in three-quarter and in profile (render pixels), and a point well off it
        for ((q, on, off) in listOf(Triple(true, 1427 to 239, 1470 to 239), Triple(false, 1720 to 256, 1780 to 300))) {
            val b = lit(q, false)
            val a = alpha(b, on.first, on.second); val o = alpha(b, off.first, off.second)
            assertTrue("q34=$q: on the lamp $a", a >= 180)
            assertTrue("q34=$q: off it $o", o <= 10)
            val hsv = FloatArray(3).also { Color.colorToHSV(b.getPixel(on.first, on.second) or (0xFF shl 24), it) }
            assertTrue("q34=$q: hue ${hsv[0]}", hsv[0] in 28f..42f)
        }
    }

    @Test fun theStopLightsStayRed() {
        val b = lit(false, true)
        val p = b.getPixel(1690, 259)
        val hsv = FloatArray(3).also { Color.colorToHSV(p or (0xFF shl 24), it) }
        assertTrue("alpha ${p ushr 24}", (p ushr 24) >= 180)
        assertTrue("hue ${hsv[0]}", hsv[0] <= 12f || hsv[0] >= 350f)
    }
}
