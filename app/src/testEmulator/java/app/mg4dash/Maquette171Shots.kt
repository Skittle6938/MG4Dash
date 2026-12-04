package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.HeadLights
import app.mg4dash.showroom.PaintShop
import app.mg4dash.showroom.WindowGlass
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The car as the Vehicle page draws it (#171, the Car card's mock-up): the default look, three-quarter and profile,
 * on a transparent ground (no reflection, no floor light, no beam), windows and lights as on the page; and where its
 * wheels, ground, charging port, nose and tail are in each picture (reperes.json). In build/screenshots/maquette-171/.
 */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class Maquette171Shots {
    private val ctx get() = RuntimeEnvironment.getApplication()

    /** State: name, left front and rear windows (0 closed to 1 open), lights on. */
    private data class State(val name: String, val front: Float, val rear: Float, val lights: Boolean)

    private val states = listOf(
        State("1_fermees_eteints", 0f, 0f, false),
        State("2_fermees_allumes", 0f, 0f, true),
        State("3_avant_moitie_allumes", .5f, 0f, true),
        State("4_avant_arriere_ouvertes_eteints", 1f, 1f, false),
    )

    @Test fun car() {
        val out = File("build/screenshots/maquette-171").apply { mkdirs() }
        val look = CarLook(ctx)
        val reperes = JSONObject()
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) {
            val m = PaintShop.meta(ctx).getValue(view)
            val q = view == PaintShop.View.Q34
            val scale = PaintShop.scaleFor(ctx, view, 1000)
            val car = kotlinx.coroutines.runBlocking { PaintShop.render(ctx, look.config(view), scale) }
            val w = car.width; val h = car.height
            val box = RectF(0f, 0f, w.toFloat(), h.toFloat())
            val glass = WindowGlass(ctx)
            for (s in states) {
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                // As CarImage: the car in its layer, the open windows cut out, then the cabin and the glass
                val layer = c.saveLayer(0f, 0f, w.toFloat(), h.toFloat(), null)
                c.drawBitmap(car, null, box, null)
                glass.cut(c, box, m.w, q, s.front, s.rear)
                c.restoreToCount(layer)
                glass.draw(c, box, m.w, m.h, q, s.front, s.rear)
                // The lights on the car as on the page (HeadLights), without the beam on the floor
                val lights = HeadLights(ctx).apply { this.box.set(box); threeQuarter = q; lightsOn = s.lights; dark = true }
                lights.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                lights.layout(0, 0, w, h)
                lights.draw(c)
                File(out, "${view.key}_${s.name}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            // Where things are, in this picture's pixels
            val k = w.toFloat() / m.w
            val an = m.anchors
            fun pt(a: JSONArray) = JSONArray().put(Math.round(a.getDouble(0) * k * 10) / 10.0).put(Math.round(a.getDouble(1) * k * 10) / 10.0)
            fun wheel(key: String) = JSONObject().put("centre", pt(an.getJSONObject(key).getJSONArray("c")))
                .put("bas", pt(an.getJSONObject(key).getJSONArray("ground")))
            val groundY = maxOf(an.getJSONObject("front").getJSONArray("ground").getDouble(1), an.getJSONObject("rear").getJSONArray("ground").getDouble(1)) * k
            val port = an.getJSONArray("port")
            reperes.put(view.key, JSONObject()
                .put("image", JSONObject().put("w", w).put("h", h))
                .put("roue_avant", wheel("front")).put("roue_arriere", wheel("rear"))
                .put("sol_y", Math.round(groundY * 10) / 10.0)
                .put("trappe", JSONArray().apply { for (i in 0 until port.length()) put(pt(port.getJSONArray(i))) })
                .put("avant", pt(an.getJSONArray("nose"))).put("arriere", pt(an.getJSONArray("tail"))))
        }
        File(out, "reperes.json").writeText(reperes.toString(2))
    }
}
