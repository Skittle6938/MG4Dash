package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.Prefs
import app.mg4dash.ui.ColourTheme
import app.mg4dash.ui.DriftGaugeMath.DriftGaugeTelemetry
import app.mg4dash.ui.DriftGaugeThemes
import app.mg4dash.ui.DriftPowerGaugeView
import app.mg4dash.ui.Gauge
import app.mg4dash.ui.GaugeLook
import app.mg4dash.ui.GaugeSet
import app.mg4dash.ui.SimpleGaugeView
import app.mg4dash.ui.Strip
import app.mg4dash.ui.simplePaneColour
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

/** The Vehicle page without its gauges, then with each of them, by night and by day; their colours and small graphs; the window that chooses them. */
@Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class PowerGaugeShots {
    private val dir = File("build/screenshots/power-gauge").apply { mkdirs() }

    /** A minute and a half in town, a pull, and back. */
    private val stops = listOf(0 to 4f, 8 to 38f, 14 to 24f, 30 to 27f, 36 to 9f, 41 to -28f, 47 to -6f, 52 to 0f, 58 to 0f, 63 to 88f, 68 to 146f, 73 to 62f, 80 to 31f, 96 to 34f, 101 to 12f, 106 to -46f, 111 to -18f, 114 to 8f, 119 to 64f)
    private fun drive(s: Int): Float {
        val i = stops.indexOfLast { it.first <= s }.coerceAtMost(stops.size - 2); val (a, x) = stops[i]; val (b, y) = stops[i + 1]
        val k = (s - a).toFloat() / (b - a); return x + (y - x) * k * k * (3 - 2 * k) + 1.6f * kotlin.math.sin(s * 1.9f)
    }

    private fun prefs(light: Boolean) = Prefs(RuntimeEnvironment.getApplication()).apply {
        raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).commit()
        homeStyle = 1; themeMode = if (light) 2 else 1; themeStyle = 2; barSide = 1
    }

    private fun shot(name: String, light: Boolean, gauge: Gauge?, mode: Int = DriftGaugeThemes.MODE_NORMAL, tyres: Boolean = false) {
        val prefs = prefs(light); PowerGaugeTextTest.choose(prefs, gauge); if (tyres) GaugeSet(prefs).onTyres = true
        val previous = ClimatePageBench.flow.value
        val state = ClimatePageBench.warm.copy(batteryPercent = 76, rangeKm = 284, driveMode = mode, regenLevel = 1, onePedal = 0, enduranceMode = 0)
        ClimatePageBench.flow.value = state
        val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
        val root = c.get().window.decorView
        try {
            repeat(12) { ClimatePageBench.flow.value = state; ClimatePageBench.layout(root); Thread.sleep(60) }
            if (gauge != null && !tyres) PowerGaugeTextTest.gauges(root)!!.let { PowerGaugeTextTest.pose(it, gauge, if (mode == DriftGaugeThemes.MODE_ECO) 13f else 88f, mode) }
            shadowOf(Looper.getMainLooper()).idleFor(350, TimeUnit.MILLISECONDS)
            repeat(3) { ClimatePageBench.layout(root) }
            save("$name-${if (light) "light" else "dark"}", root)
        } finally { c.pause().stop().destroy(); ClimatePageBench.flow.value = previous }
    }

    private fun save(name: String, v: View) = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888).let { v.draw(Canvas(it)); save(name, it) }
    private fun save(name: String, b: Bitmap) { File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; b.recycle() }

    @Test fun usual() { for (light in listOf(false, true)) shot("0-usual", light, null) }
    @Test fun tyres() { for (light in listOf(false, true)) shot("0-on-the-tyres", light, Gauge.ARC, tyres = true) }
    @Test fun gauges() { for (light in listOf(false, true)) for ((i, g) in Gauge.entries.withIndex()) shot("1-gauge-$i-${g.id}", light, g) }
    @Test fun modes() { for ((i, m) in listOf(6, 2, 3, 4, 7).withIndex()) shot("2-mode-$i", false, if (i % 2 == 0) Gauge.DRIFT else Gauge.WAVES, mode = m) }

    /** Their line in Settings › Car: all that is seen of them until they are turned on. */
    @Test fun settings() {
        for (light in listOf(false, true)) {
            prefs(light).raw.edit().putInt("settings_tab", 2).apply { for (v in 2..6) putBoolean("settings_tabs_v$v", true) }.commit()
            val c = Robolectric.buildActivity(SettingsActivity::class.java).setup().visible()
            try {
                val root = c.get().window.decorView
                repeat(3) { ClimatePageBench.layout(root); shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
                save("6-settings-${if (light) "light" else "dark"}", root)
            } finally { c.pause().stop().destroy() }
        }
    }

    /** [cells] of a gauge each, [columns] in a row, on the cards' own colour. */
    private fun sheet(name: String, light: Boolean, columns: Int, cells: List<Pair<Gauge, GaugeLook>>) {
        val c = Robolectric.buildActivity(SettingsActivity::class.java.also { prefs(light) }).setup()
        try {
            val a = c.get(); val exact = View.MeasureSpec.makeMeasureSpec(SIDE, View.MeasureSpec.EXACTLY)
            fun <T : View> T.at() = apply { measure(exact, exact); layout(0, 0, SIDE, SIDE) }
            val dial = DriftPowerGaugeView(a).at(); val simple = SimpleGaugeView(a).at()
            val b = Bitmap.createBitmap((SIDE + 8) * columns, (SIDE + 8) * ((cells.size + columns - 1) / columns), Bitmap.Config.ARGB_8888)
            val on = Canvas(b); on.drawColor(app.mg4dash.ui.Themes.color(a, R.color.panel_border))
            cells.forEachIndexed { i, (g, look) ->
                val theme = look.theme(g, DriftGaugeThemes.MODE_NORMAL); val s = PowerGaugeTextTest.sample(64f)
                val energy = s.energy.copy(power = List(120, ::drive), volts = List(120) { 392f - drive(it) * 0.16f }, powerAgeMs = 0, peak = app.mg4dash.energy.DrivePeak(148f, List(17) { drive(60 + it) }))
                on.save(); on.translate((SIDE + 8f) * (i % columns) + 4, (SIDE + 8f) * (i / columns) + 4); on.clipRect(0, 0, SIDE, SIDE); on.drawColor(simplePaneColour(a))
                if (g.dial) dial.apply { this.energy = energy; stillTheme(theme); stillAt(DriftGaugeTelemetry(kw = 64f, amps = 171f, consPer100 = 16.4f), peakDrawKw = 148f) }.draw(on)
                else simple.apply { kind = g.kind; this.theme = theme; snapshot = s.copy(energy = energy) }.draw(on)
                on.restore()
            }
            save("$name-${if (light) "light" else "dark"}", b)
        } finally { c.pause().stop().destroy() }
    }

    /** Every gauge in each theme, then with each small graph, with the drive's peak or not. */
    @Test fun colours() { for (light in listOf(false, true)) sheet("3-colours", light, Gauge.entries.size, ColourTheme.entries.flatMap { t -> Gauge.entries.map { it to GaugeLook().with(t) } }) }
    @Test fun graphs() { for (light in listOf(false, true)) sheet("4-graphs", light, Gauge.entries.size, Strip.entries.flatMap { s -> listOf(false, true).flatMap { p -> Gauge.entries.map { it to GaugeLook().with(it, if (s in it.strips) s else it.strip).withPeak(it, p) } } }) }

    /** The window over the settings: the gauges, then one of them; the other layout of the page; held on the page itself. */
    @Test fun popup() {
        for (light in listOf(false, true)) {
            val by = if (light) "light" else "dark"
            fun GaugePopupTest.Open.shot(name: String) { pass(1_500); lay(); save("5-popup-$name-$by", page) }
            GaugePopupTest.window(light, style = 2) { w -> w.shot("0-gauges"); w.hold(R.string.sg_t_waves); w.press(R.string.sg_c_emerald); w.shot("1-one") }
            GaugePopupTest.window(light, classic = true, style = 2) { it.shot("2-other-layout") }
            GaugePopupTest.window(light, held = Gauge.WAVES, style = 2) { it.shot("3-held") }
        }
    }

    private companion object { const val SIDE = 588 }
}
