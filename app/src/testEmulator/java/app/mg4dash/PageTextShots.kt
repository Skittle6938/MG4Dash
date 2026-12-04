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
        File(out, name.replace(".png", ".txt")).writeText(sizes(root))
        a.finish()
    }

    /**
     * Every visible text: its size (sp; px on the car, density 1), its width, its lines, and "CUT" when the text does
     * not hold (ellipsis, or lines beyond the view's height).
     */
    private fun sizes(root: View): String {
        val rows = ArrayList<Triple<Float, String, String>>()
        fun walk(v: View) {
            if (!v.isShown) return
            if (v is android.widget.TextView && v.text.isNotBlank() && v.width > 0) {
                val sp = v.textSize / v.resources.displayMetrics.scaledDensity
                val l = v.layout
                val cut = l != null && ((0 until l.lineCount).any { l.getEllipsisCount(it) > 0 } ||
                    l.height > v.height - v.compoundPaddingTop - v.compoundPaddingBottom + 1 ||
                    // Text left out past the last line shown (maxLines without "…")
                    l.getLineEnd(l.lineCount - 1) < v.text.length ||
                    // A word broken over two lines
                    (1 until l.lineCount).any { i -> val e = l.getLineEnd(i - 1); e in 1 until v.text.length && !v.text[e - 1].isWhitespace() && !v.text[e].isWhitespace() && v.text[e - 1] != '-' })
                val xy = IntArray(2).also { v.getLocationInWindow(it) }
                rows += Triple(sp, v.text.toString().replace('\n', ' '), String.format(java.util.Locale.US, "%.1f sp  w=%d  lines=%d  at %d,%d%s", sp, v.width, l?.lineCount ?: 0, xy[0], xy[1], if (cut) "  CUT" else ""))
            }
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return rows.sortedBy { it.first }.joinToString("\n") { "${it.third}  |  ${it.second}" } + "\n"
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
