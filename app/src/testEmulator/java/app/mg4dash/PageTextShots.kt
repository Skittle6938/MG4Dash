package app.mg4dash

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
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
 * The Vehicle and Energy pages' texts (04/12, owner: none as small as before): both pages, dark and light, in English,
 * French and the longest languages, with the side bar and the bottom one. In build/screenshots/page_texts/.
 */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class PageTextShots {
    private val out = File("build/screenshots/page_texts").apply { mkdirs() }

    private fun <T : Activity> shot(cls: Class<T>, name: String) {
        val a = Robolectric.buildActivity(cls).setup().get()
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        repeat(10) { Thread.sleep(150); shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS) }
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
        val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        a.finish()
    }

    private fun run(lang: String, vertical: Boolean = true) {
        val sp = RuntimeEnvironment.getApplication().getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE)
        RuntimeEnvironment.setQualifiers("$lang-w1920dp-h720dp-land-mdpi")
        java.util.Locale.setDefault(java.util.Locale(lang))
        for (theme in listOf(1, 2)) {
            sp.edit().putInt("theme_mode", theme).putBoolean("vertical_dock", vertical).putBoolean("tutorial_shortcuts_seen", true).commit()
            val t = if (theme == 1) "dark" else "light"
            val bar = if (vertical) "" else "_bottom"
            shot(app.mg4dash.pages.VehicleActivity::class.java, "vehicle_${lang}_$t$bar.png")
            shot(app.mg4dash.pages.EnergyActivity::class.java, "energy_${lang}_$t$bar.png")
        }
    }

    @Test fun english() = run("en")
    @Test fun french() = run("fr")
    @Test fun german() = run("de")
    @Test fun germanBottomBar() = run("de", vertical = false)
    @Test fun dutch() = run("nl")
    @Test fun turkish() = run("tr")
    @Test fun czech() = run("cs")
    @Test fun spanish() = run("es")
    @Test fun italian() = run("it")
}
