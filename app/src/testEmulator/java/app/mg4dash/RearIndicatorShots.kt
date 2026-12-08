package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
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

/** 08/12 (owner 14:27, 15:19): the near indicators lit, then the stop lights, in three-quarter and in profile, over the car at full size and at about the home card's size. */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class RearIndicatorShots {
    @Test fun rear() {
        val ctx = RuntimeEnvironment.getApplication()
        val out = File("build/screenshots/rear_indicator").apply { mkdirs() }
        val tag = System.getProperty("shotTag") ?: "apres"
        for ((view, q) in listOf(PaintShop.View.Q34 to true, PaintShop.View.SIDE to false)) for (scale in listOf(1f, .4f)) for (light in listOf("clign", "frein", "nu")) {
            val car = kotlinx.coroutines.runBlocking { PaintShop.render(ctx, PaintShop.Config(view, 0, CarPaint.byId("blue"), false, PaintShop.Wheel.AERO17, true), scale) }
            val m = CarMotion(ctx)
            m.measure(View.MeasureSpec.makeMeasureSpec(car.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(car.height, View.MeasureSpec.EXACTLY))
            m.layout(0, 0, car.width, car.height)
            m.box.set(0f, 0f, car.width.toFloat(), car.height.toFloat())
            m.threeQuarter = q
            if (light == "frein") m.setBrake(true) else if (light == "clign") m.setSignal(CarMotion.Signal.LEFT)
            for ((ground, name) in listOf(0xFF06252C.toInt() to "sombre", 0xFFF3F7F8.toInt() to "clair")) {
                val b = Bitmap.createBitmap(car.width, car.height, Bitmap.Config.ARGB_8888)
                val c = Canvas(b); c.drawColor(ground); c.drawBitmap(car, 0f, 0f, null); m.draw(c)
                val size = if (scale == 1f) "" else "_carte"
                File(out, "${view.key}_${light}_${name}${size}_$tag.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }
}
