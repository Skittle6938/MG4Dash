package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The Climate page with its picture (#242; build/screenshots/climate_page). */
@Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ClimatePageShots {
    @Test fun shots() {
        val out = File("build/screenshots/climate_page").apply { mkdirs() }; val warm = ClimatePageBench.warm
        val cold = warm.copy(wheelHeat = 2, seatHeatL = 0, autoOn = false, recirc = 2, defrostRear = true, defrostLinked = false, fanDirection = 1)
        fun shot(name: String, car: app.mg4dash.car.VehicleState, mode: Int = 1, style: Int = 2, heated: Boolean = true, rhd: Boolean = false) {
            val c = ClimatePageBench.open(car, mode, style, heated, rhd, picture = true)
            val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(-0x1000000) }; c.get().window.decorView.draw(Canvas(bmp))
            File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }; c.pause().stop().destroy()
        }
        shot("dark_on", warm); shot("dark_off", cold); shot("light_on", warm, mode = 2); shot("light_off", cold, mode = 2)
        shot("rhd", warm.copy(recirc = 0), rhd = true); shot("unheated", cold, heated = false); shot("classic", warm, style = 1)
    }
}
