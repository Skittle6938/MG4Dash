package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import app.mg4dash.showroom.CarPaint
import app.mg4dash.showroom.PaintShop
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 08/12 (owner 12:04, the real orange and blue less metallic): each paint before and after, dark and light grounds. */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class PaintFinishShots {
    private val ctx get() = RuntimeEnvironment.getApplication()

    /** Mean and spread of the luminance (0-255) and the mean colour over [r]. */
    private fun stats(b: Bitmap, r: Rect): String {
        val v = ArrayList<Double>(); var sr = 0.0; var sg = 0.0; var sb = 0.0
        for (y in r.top until r.bottom) for (x in r.left until r.right) {
            val p = b.getPixel(x, y); val cr = p shr 16 and 255; val cg = p shr 8 and 255; val cb = p and 255
            v += .2126 * cr + .7152 * cg + .0722 * cb; sr += cr; sg += cg; sb += cb
        }
        val m = v.average(); val sd = Math.sqrt(v.sumOf { (it - m) * (it - m) } / v.size)
        return "mean %.0f,%.0f,%.0f luminance %.1f spread %.1f".format(sr / v.size, sg / v.size, sb / v.size, m, sd)
    }

    @Test fun finishes() {
        val out = File("build/screenshots/paint_finish").apply { mkdirs() }
        val pairs = listOf("orange" to PaintShop.Finish.METAL, "blue" to PaintShop.Finish.SOLID)
        // The hood (3/4) and the front door (profile), render pixels at scale 1
        val zone = mapOf(PaintShop.View.Q34 to Rect(560, 250, 760, 330), PaintShop.View.SIDE to Rect(800, 380, 1000, 460))
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) for ((id, before) in pairs) {
            val now = CarPaint.byId(id)
            val shots = listOf(CarPaint(id + "_before", now.name, now.hex, before), now).map { p ->
                kotlinx.coroutines.runBlocking { PaintShop.render(ctx, PaintShop.Config(view, 0, p, false, PaintShop.Wheel.AERO17, true), 1f) }
            }
            val z = zone.getValue(view)
            println("PAINT ${view.key} $id before ${before.file}: ${stats(shots[0], z)}; after ${now.finish.file}: ${stats(shots[1], z)}")
            val w = shots[0].width; val h = shots[0].height
            for ((ground, name) in listOf(0xFF06252C.toInt() to "sombre", 0xFFF3F7F8.toInt() to "clair")) {
                val sheet = Bitmap.createBitmap(w, h * 2, Bitmap.Config.ARGB_8888)
                val c = Canvas(sheet); c.drawColor(ground)
                shots.forEachIndexed { i, b -> c.drawBitmap(b, 0f, (i * h).toFloat(), null) }
                val small = Bitmap.createScaledBitmap(sheet, w / 2, h, true)
                File(out, "${id}_${view.key}_$name.png").outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }
}
