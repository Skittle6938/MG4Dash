package app.mg4dash

import android.app.Activity
import android.content.SharedPreferences
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import app.mg4dash.SimpleHomeBench.at
import app.mg4dash.SimpleHomeBench.idle
import app.mg4dash.SimpleHomeBench.shown
import app.mg4dash.SimpleHomeBench.texts
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.CabinTemp
import app.mg4dash.climate.CabinTemp.Source
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.system.AppLanguage
import app.mg4dash.system.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The temperature inside on the screens (idea from #251): beside the climate only, whole in every place and language.
 * Without a source nothing of it is there; with one, the weather, the ice alert and all the rest say what they said before.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class CabinTempShownTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())
    private val screens = mutableListOf<ActivityController<out Activity>>()
    private lateinit var before: VehicleState
    /** The car as the screens show it: in winter, heating. */
    private lateinit var car: VehicleState

    @Before fun begin() {
        // The first screen opened starts the simulated car: started here, its state is the one put back
        CarBridge.start(RuntimeEnvironment.getApplication()); before = CarBridge.state.value; car = before
        CabinTemp.reset()
    }
    @After fun end() {
        close()
        prefs.raw.edit().clear().commit(); SimpleHomeBench.car.value = before
        CabinTemp.reset()
    }

    private fun close() { screens.forEach { it.pause().stop().destroy() }; screens.clear() }
    private fun <T : Activity> screen(type: Class<T>): T = Robolectric.buildActivity(type).setup().also { screens += it }.get()
    private fun settle(a: Activity) = repeat(2) { SimpleHomeBench.car.value = car; idle(1); ClimatePageBench.layout(a.window.decorView) }
    private fun winter(outside: Float) { car = SimpleHomeBench.car.value.copy(connected = true, hvacOn = true, autoOn = false, acOn = true, driverTemp = 21f, outsideTemp = outside) }

    /** The home (its layout and what its places hold), Standard or Grand affichage. */
    private fun home(layout: String = "full", slots: String = "tl=climate;tc=hourly;tr=media;bl=energy;bc=daily;br=trip", outside: Float = 2f, edit: SharedPreferences.Editor.() -> Unit = {}): MainActivity {
        val big = layout.startsWith("big_")
        prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", 1).putInt("heated_seats", 2)
            .putInt("home_style", if (big) Prefs.STYLE_BIG else 0).putString(if (big) "home_layout_big" else "home_layout", layout).putString("slots_$layout", slots)
            .apply(edit).commit()
        winter(outside)
        return screen(MainActivity::class.java).also { idle(); settle(it) }
    }

    private fun climatePage(simple: Boolean): ClimateActivity {
        prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", 1).putInt("heated_seats", 1)
            .putInt("climate_layout", if (simple) 1 else 2).commit()
        winter(2f)
        return screen(ClimateActivity::class.java).also { idle(); settle(it) }
    }

    /** A source chosen in the settings while [a] is on the screen: its [value] comes from another thread. */
    private fun choose(a: Activity, value: String = "21°") {
        prefs.cabinTempSource = Source.ISMART.id; CabinTemp.changed()
        val said = listOf(R.string.cl_in, R.string.cl_inside).map { a.getString(it, value) }
        for (i in 1..150) {
            settle(a)
            if (texts(a.window.decorView).any { t -> said.any { it in t } }) { settle(a); return }
            Thread.sleep(20)
        }
        throw AssertionError("$said never came: ${texts(a.window.decorView)}")
    }

    /** What [v] says, times left out: they go on by themselves. */
    private fun says(v: View) = texts(v).filterNot { Regex("""\d{1,2}[:h] ?\d{2}""") in it }
    private fun says(a: Activity) = says(a.window.decorView)
    private fun more(now: List<String>, before: List<String>) = now - before.toSet()

    private fun assertWhole(tag: String, t: TextView) {
        assertTrue("$tag: « ${t.text} » shown", t.isShown && t.height > 0)
        assertEquals("$tag: « ${t.text} » not cut", 0, t.layout.getEllipsisCount(0))
        assertTrue("$tag: « ${t.text} » has its room", t.layout.getLineWidth(0) <= t.width + 1 && t.layout.height <= t.height + 1)
        assertTrue("$tag: « ${t.text} » in its place", at(t.parent as View).contains(at(t)))
    }

    /** The lines of a column all have their room. */
    private fun assertHolds(tag: String, column: ViewGroup) =
        (0 until column.childCount).map { column.getChildAt(it) }.filter { it.visibility != View.GONE }
            .forEach { assertTrue("$tag: a line from ${it.top} to ${it.bottom} in ${column.height}", it.top >= -2 && it.bottom <= column.height + 2) }

    @Test fun nothingWithoutASource() {
        val a = home()
        assertEquals(View.GONE, a.findViewById<View>(R.id.climInside).visibility)
        assertTrue("${says(a)}", says(a).any { it.startsWith("Extérieur 2°") })
        assertFalse(says(a).any { it.startsWith("Int") && "°" in it })
        assertEquals("nothing read", CabinTemp.State(), CabinTemp.state.value)
    }

    /** The Standard home: one more line in the climate card, and nothing else changes, the weather first of all. */
    @Test fun oneMoreLineAndNothingElse() {
        val a = home(); val without = says(a)
        choose(a)
        assertEquals(listOf("Intérieur 21°"), more(says(a), without)); assertEquals(emptyList<String>(), more(without, says(a)))
        // The source taken away: as before
        prefs.cabinTempSource = 0; CabinTemp.changed(); idle(); settle(a)
        assertEquals(without, says(a))
    }

    /** A source that gives nothing: a dash, never the outside temperature or the forecast in its place. */
    @Test fun aDashWithoutAValue() {
        CabinTemp.mock = false
        val a = home()
        choose(a, "—")
        assertEquals("Intérieur —", a.findViewById<TextView>(R.id.climInside).text.toString())
    }

    private class Case(val tag: String, val layout: String, val slots: String, val edit: SharedPreferences.Editor.() -> Unit = {})

    /** In every place that takes the climate card, on a line of its own or on the outside's, whole. */
    @Test fun wholeInEveryPlace() {
        val full = "tl=climate;tc=hourly;tr=media;bl=energy;bc=daily;br=trip"; val map = "tl=hourly,daily;tc=energy;r=map;bl=climate;bc=media"
        for (case in listOf(
            Case("full", "full", full),
            Case("full, bottom bar", "full", full) { putBoolean("vertical_dock", false) },
            Case("full, heated seats", "full", full) { putInt("heated_seats", 1) },
            Case("full, connection icons", "full", full) { putString("conn_slot_full", "tl"); putStringSet("conn_icons_hidden", emptySet()) },
            Case("map", "map", map),
            Case("map, bottom bar", "map", map) { putBoolean("vertical_dock", false) },
            Case("full height", "map", "tl=hourly,daily;tc=energy;r=climate;bl=driving;bc=media"),
            Case("quarter", "big_quad", "tl=climate;bl=energy;tr=media;br=hourly"),
            Case("band", "big_two_bands", "t=climate;b=media"),
            Case("half", "big_two", "l=climate;r=media"),
        )) {
            val a = home(case.layout, case.slots, edit = case.edit)
            choose(a)
            val inside = a.findViewById<TextView>(R.id.climInside); val outside = a.findViewById<TextView>(R.id.climOutside)
            assertWhole(case.tag, outside)
            if (inside.visibility == View.VISIBLE) { assertWhole(case.tag, inside); assertTrue("${case.tag}: ${outside.text}", outside.text.startsWith("Extérieur 2°")) }
            else assertTrue("${case.tag}: ${outside.text}", outside.text.startsWith("Int. 21° · Ext. 2° · "))
            assertHolds(case.tag, a.findViewById(R.id.climateCard)); assertHolds(case.tag, inside.parent as ViewGroup)
            close()
        }
    }

    /** The narrowest line there is (heated seats, below −10 °C) and the Simple climate page's, in the nine languages. */
    @Test fun wholeInEveryLanguage() {
        for (lang in AppLanguage.CODES) {
            RuntimeEnvironment.setQualifiers("$lang-w1920dp-h720dp-land-mdpi")
            val a = home(outside = -14f) { putInt("heated_seats", 1) }
            choose(a)
            assertEquals(lang, View.GONE, a.findViewById<View>(R.id.climInside).visibility)
            assertWhole(lang, a.findViewById(R.id.climOutside))
            close()
            val page = climatePage(simple = true)
            choose(page)
            val inside = shown(page.window.decorView).filterIsInstance<TextView>().first { it.text.toString() == page.getString(R.string.cl_in, "21°") }
            val row = inside.parent as ViewGroup
            (0 until row.childCount).map { row.getChildAt(it) }.filterIsInstance<TextView>().forEach { assertWhole("$lang, Simple page", it) }
            close()
        }
    }

    @Test fun theClimatePages() {
        for (simple in listOf(false, true)) {
            val a = climatePage(simple)
            assertEquals(simple, a.simple)
            val without = says(a); val line = if (simple) "Int. 21°" else "Intérieur 21°"
            assertFalse(without.any { it.startsWith("Int") && "°" in it })
            choose(a)
            assertEquals(listOf(line), more(says(a), without)); assertEquals(emptyList<String>(), more(without, says(a)))
            assertWhole("simple $simple", shown(a.window.decorView).filterIsInstance<TextView>().single { it.text.toString() == line })
            close()
        }
    }

    /** The Simple home: under the climate's state; the weather beside the clock and in the middle unchanged. */
    @Test fun theSimpleHome() {
        for (heated in listOf(2, 1)) {
            SimpleHomeBench.reset(); winter(2f)
            val a = SimpleHomeBench.open { putInt("heated_seats", heated) }; screens += SimpleHomeBench.last
            settle(a)
            val h = SimpleHomeBench.home(a); val tag = "heated $heated"
            val weather = says(h.header.view) + says(h.slot.view); val pane = says(h.pane.view)
            choose(a)
            assertEquals(tag, listOf("Intérieur 21°"), more(says(h.pane.view), pane)); assertEquals(tag, emptyList<String>(), more(pane, says(h.pane.view)))
            assertEquals(tag, weather, says(h.header.view) + says(h.slot.view))
            assertTrue("$tag: the outside beside the clock, as before: $weather", weather.any { it.startsWith("2°") })
            val line = shown(h.pane.view).filterIsInstance<TextView>().single { it.text.toString() == "Intérieur 21°" }
            assertWhole(tag, line)
            assertHolds(tag, line.parent as ViewGroup)
            var page: View = line
            while (page.parent !is FrameLayout) page = page.parent as View
            assertHolds(tag, page as ViewGroup)
            close()
        }
    }

    /** The owner's rule (22/12): the weather, its cards and the ice alert know nothing of the temperature inside, nor the other way round. */
    @Test fun neverMixedWithTheWeather() {
        val src = listOf(File("app/src/main/java"), File("../app/src/main/java")).first { it.exists() }
        val users = src.walk().filter { it.extension == "kt" && "CabinTemp" in it.readText() }.map { it.nameWithoutExtension }.toSet()
        assertEquals(setOf("CabinTemp", "Ismart", "BleThermometer", "CabinTempWindow", "SettingsActivity", "Compat", "Prefs", "MainActivity", "ClimateActivity", "SimplePane"), users)
        for (f in listOf("CabinTemp", "Ismart", "BleThermometer")) assertFalse(f, Regex("WeatherRepo|IceAlert|outsideTemp") in File(src, "app/mg4dash/climate/$f.kt").readText())
    }
}
