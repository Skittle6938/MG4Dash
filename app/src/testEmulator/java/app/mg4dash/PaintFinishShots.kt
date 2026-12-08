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

/**
 * 08/12 (owner, photos of the real car: Fizzy Orange and Brighton Blue are solid, Hunter Green metallic but matt): each
 * paint before and after, dark and light grounds, and the median colour of the door, the hood and the wing in a table.
 */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class PaintFinishShots {
    private val ctx get() = RuntimeEnvironment.getApplication()

    /** The paints as they were this morning, and the satin's matte share then. */
    private val before = mapOf(
        "orange" to CarPaint("orange_before", "", 0xF0641A, PaintShop.Finish.METAL),
        "blue" to CarPaint("blue_before", "", 0x008CC8, PaintShop.Finish.SOLID),
        "green" to CarPaint("green_before", "", 0x7C9277, PaintShop.Finish.SATIN),
    )
    private val oldSatin = .4f

    /** Zones in render pixels at scale 1. */
    private val zones = listOf(
        Triple(PaintShop.View.Q34, "capot", Rect(320, 290, 560, 360)),
        Triple(PaintShop.View.Q34, "aile", Rect(600, 360, 720, 410)),
        Triple(PaintShop.View.Q34, "porte", Rect(1000, 330, 1150, 400)),
        Triple(PaintShop.View.SIDE, "aile", Rect(250, 300, 360, 340)),
        Triple(PaintShop.View.SIDE, "porte", Rect(800, 380, 1000, 460)),
    )

    private fun median(b: Bitmap, r: Rect): IntArray {
        val ch = Array(3) { ArrayList<Int>() }
        for (y in r.top until r.bottom) for (x in r.left until r.right) { val p = b.getPixel(x, y); ch[0] += p shr 16 and 255; ch[1] += p shr 8 and 255; ch[2] += p and 255 }
        return IntArray(3) { ch[it].sorted()[ch[it].size / 2] }
    }

    private fun render(view: PaintShop.View, p: CarPaint, satin: Float): Bitmap {
        PaintShop.SATIN_MATTE = satin; PaintShop.forget()
        return kotlinx.coroutines.runBlocking { PaintShop.render(ctx, PaintShop.Config(view, 0, p, false, PaintShop.Wheel.AERO17, true), 1f) }
    }

    @Test fun finishes() {
        val out = File("build/screenshots/paint_finish").apply { mkdirs() }
        val now = PaintShop.SATIN_MATTE
        val table = StringBuilder("paint\tview\tzone\tstate\tr\tg\tb\n")
        try {
            for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) for ((id, old) in before) {
                val shots = listOf(render(view, old, oldSatin), render(view, CarPaint.byId(id), now))
                for ((v, zone, r) in zones) if (v == view) shots.forEachIndexed { i, b ->
                    val m = median(b, r)
                    table.append("$id\t${view.key}\t$zone\t${if (i == 0) "avant" else "apres"}\t${m[0]}\t${m[1]}\t${m[2]}\n")
                }
                val w = shots[0].width; val h = shots[0].height
                for ((ground, name) in listOf(0xFF06252C.toInt() to "sombre", 0xFFF3F7F8.toInt() to "clair")) {
                    val sheet = Bitmap.createBitmap(w, h * 2, Bitmap.Config.ARGB_8888)
                    val c = Canvas(sheet); c.drawColor(ground)
                    shots.forEachIndexed { i, b -> c.drawBitmap(b, 0f, (i * h).toFloat(), null) }
                    val small = Bitmap.createScaledBitmap(sheet, w / 2, h, true)
                    File(out, "${id}_${view.key}_$name.png").outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
        } finally { PaintShop.SATIN_MATTE = now; PaintShop.forget() }
        File(out, "medians.tsv").writeText(table.toString())
        print(table)
    }
}
