package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.mg4dash.showroom.CarImage
import app.mg4dash.showroom.CarLook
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

/**
 * The Vehicle page with its windows and doors (28/11): build/screenshots/vehicle_windows*.png, for the "UI previews" workflow.
 */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class WindowsPreviewShots {
    private fun all(v: View): List<View> = listOf(v) + if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private fun settle(root: View, ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
            val cars = all(root).filterIsInstance<CarImage>()
            val painted = cars.all { c -> CarImage::class.java.getDeclaredField("image").apply { isAccessible = true }.get(c) != null }
            if (cars.isNotEmpty() && painted && System.currentTimeMillis() > end - ms + 3000) break
            Thread.sleep(50)
        }
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
    }

    private var side = false
    private fun shot(cls: Class<out android.app.Activity>, theme: Int, name: String) {
        val ctx = RuntimeEnvironment.getApplication()
        app.mg4dash.system.Prefs(ctx).raw.edit().clear().putBoolean("vertical_dock", true).putInt("theme_mode", theme).commit()
        CarLook(ctx).apply { stock(); threeQuarter = !side; rhd = false }
        val root = Robolectric.buildActivity(cls).setup().get().window.decorView
        fun draw(): Bitmap {
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1920, 720)
            return Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        }
        draw(); settle(root, 6_000); draw()
        File(File("build/screenshots").apply { mkdirs() }, name).outputStream().use { draw().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun vehicleWindows() {
        val v = app.mg4dash.pages.VehicleActivity
        v.MOCK_LIGHTS = true; v.MOCK_GEAR = 1
        // Mixed: driver's window half open, rear right a little; doors unlocked
        v.MOCK_WINDOWS = listOf(.5f, 0f, 0f, .15f); v.MOCK_LOCKED = false
        shot(app.mg4dash.pages.VehicleActivity::class.java, 1, "vehicle_windows.png")
        side = true; v.MOCK_WINDOWS = listOf(1f, 0f, .4f, 0f)
        shot(app.mg4dash.pages.VehicleActivity::class.java, 1, "vehicle_windows_side.png")
        // Light theme: the page through the open windows in profile, the cabin in three-quarter view
        shot(app.mg4dash.pages.VehicleActivity::class.java, 2, "vehicle_windows_side_light.png")
        side = false
        shot(app.mg4dash.pages.VehicleActivity::class.java, 2, "vehicle_windows_light.png")
        v.MOCK_WINDOWS = listOf(0f, 0f, 0f, 0f); v.MOCK_LOCKED = true; v.MOCK_LIGHTS = false
    }
}
