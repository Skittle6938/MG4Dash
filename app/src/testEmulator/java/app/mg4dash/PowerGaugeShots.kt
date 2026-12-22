package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.system.Prefs
import app.mg4dash.ui.DriftGaugeThemes
import app.mg4dash.ui.SimpleDrivingPage
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** The Vehicle page's Driving pane: the usual one, then the power gauge in each drive mode, dark and light. */
@Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class PowerGaugeShots {
    private val dir = File("build/screenshots/power-gauge").apply { mkdirs() }

    private fun shot(name: String, light: Boolean, gauge: Boolean, mode: Int, hv: Boolean) {
        val prefs = Prefs(RuntimeEnvironment.getApplication())
        prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).putBoolean("simple_gauge", gauge).putBoolean("simple_gauge_hv", hv).commit()
        prefs.homeStyle = 1; prefs.themeMode = if (light) 2 else 1; prefs.themeStyle = 2; prefs.barSide = 1
        val previous = ClimatePageBench.flow.value
        val state = ClimatePageBench.warm.copy(batteryPercent = 76, rangeKm = 284, driveMode = mode, regenLevel = 1, onePedal = 0, enduranceMode = 0)
        ClimatePageBench.flow.value = state
        val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
        val root = c.get().window.decorView
        try {
            repeat(12) { ClimatePageBench.flow.value = state; ClimatePageBench.layout(root); Thread.sleep(60) }
            ClimatePageBench.all(root).filterIsInstance<SimpleDrivingPage>().singleOrNull()?.let { PowerGaugeTextTest.pose(it, mode, if (mode == DriftGaugeThemes.MODE_ECO) 13f else 88f) }
            shadowOf(Looper.getMainLooper()).idleFor(350, TimeUnit.MILLISECONDS)
            repeat(3) { ClimatePageBench.layout(root) }
            val bitmap = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            File(dir, "$name-${if (light) "light" else "dark"}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        } finally { c.pause().stop().destroy(); ClimatePageBench.flow.value = previous }
    }

    private fun both(name: String, gauge: Boolean, mode: Int, hv: Boolean) { for (light in listOf(false, true)) shot(name, light, gauge, mode, hv) }

    @Test fun usual() = both("0-usual", false, DriftGaugeThemes.MODE_NORMAL, false)
    @Test fun normal() = both("1-normal", true, DriftGaugeThemes.MODE_NORMAL, false)
    @Test fun normalHv() = both("1-normal-hv", true, DriftGaugeThemes.MODE_NORMAL, true)
    @Test fun eco() = both("2-eco", true, DriftGaugeThemes.MODE_ECO, false)
    @Test fun ecoHv() = both("2-eco-hv", true, DriftGaugeThemes.MODE_ECO, true)
    @Test fun sport() = both("3-sport", true, DriftGaugeThemes.MODE_SPORT, false)
    @Test fun sportHv() = both("3-sport-hv", true, DriftGaugeThemes.MODE_SPORT, true)
    @Test fun snow() = both("4-snow", true, DriftGaugeThemes.MODE_SNOW, false)
    @Test fun snowHv() = both("4-snow-hv", true, DriftGaugeThemes.MODE_SNOW, true)
    @Test fun custom() = both("5-custom", true, DriftGaugeThemes.MODE_CUSTOM, false)
    @Test fun customHv() = both("5-custom-hv", true, DriftGaugeThemes.MODE_CUSTOM, true)
}
