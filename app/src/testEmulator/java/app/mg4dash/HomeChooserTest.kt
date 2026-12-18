package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.system.Prefs
import app.mg4dash.ui.HomeChooser
import app.mg4dash.ui.Tutorial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The choice of the home screen: on a new install only, kept, then the tour; its texts whole in the 8 languages. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class HomeChooserTest {
    private val bench = SimpleHomeBench
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())
    private val langs = listOf("en", "fr", "de", "es", "it", "nl", "tr", "cs", "el")

    @Before fun fresh() { bench.reset(); Tutorial.reopen = false; prefs.raw.edit().clear().commit() }

    private fun install() { LauncherApp.firstInstallDefaults(prefs.raw); prefs.raw.edit().putInt("theme_mode", 1).commit() }
    private fun open(saved: android.os.Bundle? = null): ActivityController<MainActivity> {
        val c = Robolectric.buildActivity(MainActivity::class.java)
        if (saved == null) c.setup() else c.setup(saved)
        bench.idle(); bench.layout(c.get()); return c
    }
    private fun chooser(a: MainActivity): View? = a.findViewById<ViewGroup>(android.R.id.content).findViewWithTag("mg4dash_home_chooser")
    private fun tour(a: MainActivity): View? = a.findViewById<ViewGroup>(android.R.id.content).findViewWithTag("mg4dash_tutorial")
    private fun text(v: View, id: Int) = bench.shown(v).filterIsInstance<TextView>().first { it.text.toString() == it.context.getString(id) }
    private fun tile(v: View, id: Int) = bench.shown(v).first { it.contentDescription == it.context.getString(id) }

    @Test fun shownOnANewInstallBeforeTheTour() {
        install()
        val a = open().get()
        assertNotNull(chooser(a)); assertNull(tour(a))
        assertTrue("Simple by default", tile(chooser(a)!!, R.string.st_style_simple).isSelected)
        assertEquals("nothing kept before Continue", 0, prefs.homeStyle)
        // Home rebuilt under it (day / night): still asked
        val b = open(android.os.Bundle()).get()
        assertNotNull(chooser(b)); assertNull(tour(b))
    }

    @Test fun neverAfterAnUpdate() {
        // An install from before the defaults were written, then one whose tour was never finished
        prefs.raw.edit().putInt("theme_bg", 1).putInt("theme_mode", 1).commit()
        assertFalse(LauncherApp.firstInstallDefaults(prefs.raw))
        assertNull(chooser(open().get()))
        prefs.raw.edit().putBoolean("defaults_v1", true).putBoolean("tutorial_pending", true).commit()
        assertFalse(LauncherApp.firstInstallDefaults(prefs.raw))
        val a = open().get()
        assertNull(chooser(a)); assertNotNull(tour(a))
    }

    private fun choose(tileName: Int?): MainActivity {
        install()
        val a = open().get(); val c = chooser(a)!!
        if (tileName != null) tile(c, tileName).performClick()
        text(c, R.string.hc_continue).performClick()
        return a
    }

    @Test fun standardOpensTheTourAtOnce() {
        val a = choose(R.string.st_style_standard); bench.idle()
        assertEquals(Prefs.STYLE_STANDARD, prefs.homeStyle); assertFalse(prefs.softStyle); assertFalse(HomeChooser.pending(a))
        assertNull(chooser(a)); assertNotNull(tour(a))
    }

    @Test fun simpleIsSoftAndItsTourLeavesTheWidgetsOut() = rebuilt(null, Prefs.STYLE_SIMPLE, soft = true, steps = Tutorial.stepCount - 4)
    @Test fun largeDisplayStaysClassic() = rebuilt(R.string.st_style_big, Prefs.STYLE_BIG, soft = false, steps = Tutorial.stepCount)

    private fun rebuilt(tile: Int?, style: Int, soft: Boolean, steps: Int) {
        choose(tile)
        assertEquals(style, prefs.homeStyle); assertEquals(soft, prefs.softStyle); assertFalse(HomeChooser.pending(RuntimeEnvironment.getApplication()))
        assertTrue("the tour waits for the new home", Tutorial.reopen)
        val b = open(android.os.Bundle()).get()
        assertNull(chooser(b)); assertNotNull(tour(b)); assertFalse(Tutorial.reopen)
        assertTrue(bench.texts(tour(b)!!).toString(), "1 / $steps" in bench.texts(tour(b)!!))
    }

    /** Every text whole, in each language and with each tile chosen. */
    @Test fun textsFit() = each { v, lang, name ->
        bench.shown(v).filterIsInstance<TextView>().filter { it.text.isNotBlank() }.forEach { t ->
            assertEquals("$lang $name: ${t.text}", 0, t.layout.getEllipsisCount(0))
            assertTrue("$lang $name: ${t.text} ${t.layout.getLineWidth(0)} in ${t.width}", t.layout.getLineWidth(0) <= t.width - t.paddingLeft - t.paddingRight + 1)
            assertEquals("$lang $name: ${t.text}", t.text.length, t.layout.getLineEnd(0))
        }
    }

    @Category(Screenshot::class)
    @Test fun shots() = each { v, lang, name ->
        val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888); v.rootView.draw(Canvas(bmp))
        File(File("build/screenshots/chooser").apply { mkdirs() }, "${lang}_$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun each(look: (View, String, String) -> Unit) {
        for (lang in langs) {
            RuntimeEnvironment.setQualifiers("$lang-w1920dp-h720dp-land-mdpi")
            prefs.raw.edit().clear().commit(); install()
            val a = open().get(); val v = chooser(a)!!
            for ((name, id) in listOf("simple" to R.string.st_style_simple, "standard" to R.string.st_style_standard, "big" to R.string.st_style_big)) {
                tile(v, id).performClick(); bench.idle(1); bench.layout(a)
                look(v, lang, name)
            }
            tile(v, R.string.st_style_simple).performClick()
        }
    }
}
