package app.mg4dash

import android.graphics.Color
import android.graphics.Rect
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
 * 08/12 (owner's photos of the real car): the front door's median colour in profile matches the photos' in hue and
 * saturation, and is at most 15 % darker. The green's varnish keeps some of its missing channel, hence the saturation's
 * margin; the orange and the blue are within a few points.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class PaintHueTest {
    private val door = Rect(800, 380, 1000, 460)
    private val photos = mapOf("orange" to Color.rgb(215, 88, 2), "blue" to Color.rgb(1, 135, 209), "green" to Color.rgb(132, 155, 130))

    @Test fun theDoorLooksLikeThePhotos() {
        for ((id, target) in photos) {
            val b = kotlinx.coroutines.runBlocking {
                PaintShop.render(RuntimeEnvironment.getApplication(), PaintShop.Config(PaintShop.View.SIDE, 0, CarPaint.byId(id), false, PaintShop.Wheel.AERO17, true), 1f)
            }
            val ch = Array(3) { ArrayList<Int>() }
            for (y in door.top until door.bottom) for (x in door.left until door.right) { val p = b.getPixel(x, y); ch[0] += p shr 16 and 255; ch[1] += p shr 8 and 255; ch[2] += p and 255 }
            val m = IntArray(3) { ch[it].sorted()[ch[it].size / 2] }
            val got = FloatArray(3).also { Color.RGBToHSV(m[0], m[1], m[2], it) }
            val want = FloatArray(3).also { Color.colorToHSV(target, it) }
            var dh = Math.abs(got[0] - want[0]); if (dh > 180) dh = 360 - dh
            val what = "$id door ${m.toList()} hsv ${got.toList()} photos hsv ${want.toList()}"
            assertTrue("hue: $what", dh <= 3f)
            assertTrue("saturation: $what", Math.abs(got[1] - want[1]) <= if (id == "green") .15f else .05f)
            assertTrue("value: $what", got[2] in want[2] * .85f..want[2] * 1.03f)
        }
    }
}
