package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarPaint
import app.mg4dash.showroom.CarStage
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

/** 07/12: the Vehicle page's car alive (left indicator, stop lights) in both views and themes, and its appearance. */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class VehicleAnimShots {
    private val out = File("build/screenshots/vehicle_anim").apply { mkdirs() }
    private val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)

    private fun frame(root: View): Bitmap {
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
        bmp.eraseColor(0); root.draw(Canvas(bmp)); return bmp
    }

    private fun save(b: Bitmap, name: String) = File(out, name).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun settle(root: View, ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS); frame(root); Thread.sleep(20) }
    }

    /** Pixels of the indicator's orange, strong enough to be the lit stroke. */
    private fun orange(b: Bitmap): Int {
        var n = 0
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        for (c in px) { val r = c shr 16 and 255; val g = c shr 8 and 255; val bl = c and 255; if (r > 220 && g in 120..190 && bl < 90) n++ }
        return n
    }

    private val state = app.mg4dash.car.VehicleState(connected = true, outsideTemp = 8f, batteryPercent = 23, socPrecise = 22.7f, rangeKm = 57,
        driveMode = 1, regenLevel = 3, onePedal = 0, odometerKm = 43680, speedKmh = 0f, lasMode = 3, fcwState = 2, fcwBrakeMode = 2)

    @Test fun page() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = app.mg4dash.system.Prefs(ctx).raw
        val reader = VehicleActivity.motionReader
        val mem = StringBuilder()
        try {
            for ((theme, th) in listOf(1 to "sombre", 2 to "clair")) {
                prefs.edit().clear().putInt("theme_mode", theme).putBoolean("tutorial_shortcuts_seen", true).commit()
                CarLook(ctx).paint = CarPaint.byId("red")
                for ((q, v) in listOf(true to "q34", false to "profil")) {
                    CarLook(ctx).threeQuarter = q
                    VehicleActivity.motionReader = { Triple(null, 0f, 0) }
                    val a = Robolectric.buildActivity(VehicleActivity::class.java).setup().get()
                    val root = a.window.decorView
                    settle(root, 4_000); a.render(state); settle(root, 1_000)
                    save(frame(root), "${th}_${v}_repos.png")
                    // Left indicator and the brake pedal pressed
                    VehicleActivity.motionReader = { Triple(1, 0f, 4500) }
                    var best: Bitmap? = null; var bestN = -1
                    val end = System.currentTimeMillis() + 1_600
                    while (System.currentTimeMillis() < end) {
                        shadowOf(Looper.getMainLooper()).idleFor(40, TimeUnit.MILLISECONDS)
                        val f = frame(root); val n = orange(f)
                        if (n > bestN) { bestN = n; best = f.copy(Bitmap.Config.ARGB_8888, false) }
                        Thread.sleep(10)
                    }
                    save(best!!, "${th}_${v}_clignotant_frein.png")
                    if (theme == 1) {
                        val stage = a.javaClass.getDeclaredField("stage").apply { isAccessible = true }.get(a) as CarStage
                        val pic = stage.car.picture
                        mem.append("$v: ${pic?.width}x${pic?.height} = ${pic?.byteCount} bytes\n")
                    }
                }
            }
            // The appearance at a switch, frame by frame (dark, three-quarter to profile)
            prefs.edit().clear().putInt("theme_mode", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
            CarLook(ctx).paint = CarPaint.byId("red"); CarLook(ctx).threeQuarter = true
            VehicleActivity.motionReader = { Triple(1, 0f, 4500) }
            val a = Robolectric.buildActivity(VehicleActivity::class.java).setup().get()
            val root = a.window.decorView
            settle(root, 4_000); a.render(state); settle(root, 1_000)
            val stage = a.javaClass.getDeclaredField("stage").apply { isAccessible = true }.get(a) as CarStage
            CarLook(ctx).threeQuarter = false; stage.refresh()
            val seq = StringBuilder()
            for (i in 0 until 12) {
                val f = frame(root)
                seq.append("$i appear=${stage.car.appear()} labels=${stage.front.view.alpha} lamps=${stage.lights.shown()}\n")
                save(f, "bascule_%02d.png".format(i))
                shadowOf(Looper.getMainLooper()).idleFor(33, TimeUnit.MILLISECONDS); Thread.sleep(33)
            }
            File(out, "bascule.txt").writeText(seq.toString())
            File(out, "memoire.txt").writeText(mem.toString())
        } finally {
            VehicleActivity.motionReader = reader
            prefs.edit().clear().commit(); CarLook(ctx).stock()
        }
    }
}
