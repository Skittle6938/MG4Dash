package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** The Climate page with the set point close to outside: neutral air and "Ventilation" (#34). In build/screenshots/. */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class NeutralAirShot {
    @Test fun climateNeutral() {
        for (theme in listOf(1, 2)) {
            org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE).edit().putInt("theme_mode", theme).commit()
            @Suppress("UNCHECKED_CAST")
            val f = app.mg4dash.car.CarBridge::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(app.mg4dash.car.CarBridge) as kotlinx.coroutines.flow.MutableStateFlow<app.mg4dash.car.VehicleState>
            f.value = f.value.copy(outsideTemp = 20f, driverTemp = 22f, hvacOn = true)
            val a = Robolectric.buildActivity(app.mg4dash.pages.ClimateActivity::class.java).setup().get()
            repeat(10) { Thread.sleep(100); shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            val root = a.window.decorView
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1920, 720)
            val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bmp))
            File("build/screenshots").mkdirs()
            File("build/screenshots/climate_neutral_${if (theme == 1) "dark" else "light"}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
