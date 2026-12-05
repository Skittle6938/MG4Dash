package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarPaint
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** 05/12: the Vehicle page's floor over the whole page, under the driving tiles, the headlights' pool over it. */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class VehicleFloorShots {
    private val out = File("build/screenshots/car_floor").apply { mkdirs() }

    private fun save(root: View, name: String) {
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
        val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun settle(root: View, ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS); save(root, "x.png"); Thread.sleep(50) }
    }

    private val state = app.mg4dash.car.VehicleState(connected = true, outsideTemp = 8f, batteryPercent = 23, socPrecise = 22.7f, rangeKm = 57,
        driveMode = 1, regenLevel = 3, onePedal = 0, odometerKm = 43680, speedKmh = 0f, lasMode = 3, fcwState = 2, fcwBrakeMode = 2)

    @Test fun page() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = app.mg4dash.system.Prefs(ctx).raw
        for ((theme, th) in listOf(1 to "sombre", 2 to "clair")) {
            prefs.edit().clear().putInt("theme_mode", theme).putBoolean("tutorial_shortcuts_seen", true).commit()
            CarLook(ctx).paint = CarPaint.byId("red")
            for ((q, v) in listOf(true to "q34", false to "profil")) {
                CarLook(ctx).threeQuarter = q
                val a = Robolectric.buildActivity(app.mg4dash.pages.VehicleActivity::class.java).setup().get()
                val root = a.window.decorView
                settle(root, 5_000); a.render(state); settle(root, 1_500)
                save(root, "page_entiere_${th}_${v}.png")
                if (theme == 1 && q) {
                    val stage = a.javaClass.getDeclaredField("stage").apply { isAccessible = true }.get(a) as app.mg4dash.showroom.CarStage
                    val beam = a.javaClass.getDeclaredField("beamOverlay").apply { isAccessible = true }.get(a) as app.mg4dash.showroom.BeamOverlay
                    stage.lights.lightsOn = true; beam.refresh(); settle(root, 1_500)
                    save(root, "page_entiere_${th}_${v}_feux.png")
                }
            }
        }
        prefs.edit().clear().commit(); CarLook(ctx).stock()
    }
}
