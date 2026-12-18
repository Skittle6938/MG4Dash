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
 * The Vehicle and Energy pages' texts (04/12: none as small as before): both pages, dark and light, in English,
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

    /** "Colours and style" (long press on the Vehicle page's car), its three tabs. */
    private fun style(name: String) {
        val a = Robolectric.buildActivity(app.mg4dash.pages.VehicleActivity::class.java).setup().get()
        for (tab in 0..2) {
            app.mg4dash.showroom.StyleWindow.show(a, app.mg4dash.showroom.CarLook(a), tab) {}
            repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            val root = d.window!!.decorView
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1920, 720)
            repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1920, 720)
            val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bmp))
            File(out, "${name}_$tab.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            File(out, "${name}_$tab.txt").writeText(sizes(root))
            d.dismiss()
        }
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
            // The consumption's other tabs: the current trip, the last 12 months
            for (period in 1..2) {
                app.mg4dash.system.Prefs(RuntimeEnvironment.getApplication()).consumptionPeriod = period
                shot(app.mg4dash.pages.EnergyActivity::class.java, "energy_${lang}_$t${bar}_tab$period.png")
            }
            app.mg4dash.system.Prefs(RuntimeEnvironment.getApplication()).consumptionPeriod = 0
            style("style_${lang}_$t$bar")
        }
    }

    @Test fun english() = run("en")
    @Test fun englishBottomBar() = run("en", vertical = false)
    @Test fun french() = run("fr")
    @Test fun frenchBottomBar() = run("fr", vertical = false)
    @Test fun german() = run("de")
    @Test fun germanBottomBar() = run("de", vertical = false)
    @Test fun dutch() = run("nl")
    @Test fun dutchBottomBar() = run("nl", vertical = false)
    @Test fun turkish() = run("tr")
    @Test fun turkishBottomBar() = run("tr", vertical = false)
    @Test fun czech() = run("cs")
    @Test fun czechBottomBar() = run("cs", vertical = false)
    @Test fun greek() = run("el")
    /** Every other main screen, beside English: the homes, the climate, the trips and each Settings tab. */
    @Test fun greekOtherScreens() = others("el")
    @Test fun englishOtherScreens() = others("en")
    private fun others(lang: String) {
        val sp = RuntimeEnvironment.getApplication().getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE)
        RuntimeEnvironment.setQualifiers("$lang-w1920dp-h720dp-land-mdpi")
        java.util.Locale.setDefault(java.util.Locale(lang))
        for (home in listOf(0, 1, 3)) {
            sp.edit().clear().putInt("theme_mode", 1).putInt("home_style", home).putBoolean("tutorial_shortcuts_seen", true).commit()
            shot(app.mg4dash.MainActivity::class.java, "home${home}_$lang.png")
        }
        sp.edit().clear().putInt("theme_mode", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
        shot(app.mg4dash.pages.ClimateActivity::class.java, "climate_$lang.png")
        val s = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get()
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        val root = s.window.decorView
        fun walk(v: View): List<View> = listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { walk(g.getChildAt(it)) } } ?: emptyList())
        val names = listOf(R.string.st_tab_screen, R.string.st_tab_home, R.string.st_tab_look, R.string.st_tab_car, R.string.st_tab_net, R.string.st_tab_system, R.string.st_tab_general)
        for (n in names) {
            val word = s.getString(n)
            val t = walk(root).filterIsInstance<android.widget.TextView>().firstOrNull { it.text.toString().equals(word, true) && it.isShown } ?: continue
            var b: View? = t; while (b != null && !b.hasOnClickListeners()) b = b.parent as? View
            b?.performClick() ?: continue
            repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); root.layout(0, 0, 1920, 720)
            val name = "settings_${s.resources.getResourceEntryName(n)}_$lang"
            val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888); root.draw(Canvas(bmp))
            File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            File(out, "$name.txt").writeText(sizes(root))
        }
        s.finish()
    }
    @Test fun greekBottomBar() = run("el", vertical = false)
    @Test fun spanish() = run("es")
    @Test fun spanishBottomBar() = run("es", vertical = false)
    @Test fun italian() = run("it")
    @Test fun italianBottomBar() = run("it", vertical = false)
}
