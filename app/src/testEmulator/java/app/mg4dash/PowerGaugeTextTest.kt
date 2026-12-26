package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.core.graphics.ColorUtils
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.system.Prefs
import app.mg4dash.ui.DriftGaugeMath.DriftGaugeTelemetry
import app.mg4dash.ui.Gauge
import app.mg4dash.ui.GaugeLook
import app.mg4dash.ui.ColourTheme
import app.mg4dash.ui.GaugeSet
import app.mg4dash.ui.GaugeSnapshot
import app.mg4dash.ui.Soft
import app.mg4dash.ui.caps
import app.mg4dash.ui.SimpleDrivingPage
import app.mg4dash.ui.Strip
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The rules of the Vehicle page on its gauges, drawn texts included: nothing under 20 sp, no text over another or out of the
 * gauge, and readable colours, by day and by night; every gauge in every language and theme.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class PowerGaugeTextTest {
    private class Written(val text: String, val sp: Float, val box: RectF, val color: Int)

    private class Recorder(bitmap: Bitmap, private val density: Float) : Canvas(bitmap) {
        val written = mutableListOf<Written>()
        override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
            if (text.isEmpty()) return
            val b = Rect(); paint.getTextBounds(text, 0, text.length, b)
            val w = paint.measureText(text)
            val left = when (paint.textAlign) { Paint.Align.CENTER -> x - w / 2; Paint.Align.RIGHT -> x - w; else -> x }
            // Where it lands and how big, the gauge's own scaling included
            val box = RectF(left, y + b.top, left + w, y + b.bottom); @Suppress("DEPRECATION") matrix.mapRect(box)
            @Suppress("DEPRECATION") written += Written(text, matrix.mapRadius(paint.textSize) / density, box, paint.color)
            super.drawText(text, x, y, paint)
        }
    }

    private fun check() {
        val bad = linkedSetOf<String>()
        for (light in listOf(false, true)) {
            val prefs = Prefs(RuntimeEnvironment.getApplication())
            prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).commit()
            choose(prefs, Gauge.ARC, listOf(Gauge.ARC, Gauge.CONSUMPTION))
            prefs.homeStyle = 1; prefs.themeMode = if (light) 2 else 1; prefs.themeStyle = if (light) 1 else 2
            val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
            try {
                val root = c.get().window.decorView
                repeat(3) { ClimatePageBench.layout(root) }
                val page = gauges(root)!!
                // Their tab's name, whole in every language
                val tab = ClimatePageBench.all(root).filterIsInstance<android.widget.TextView>().single { it.isShown && it.text.toString() == root.context.getString(R.string.sg_gauges) }
                if (tab.layout.getEllipsisCount(0) > 0 || tab.textSize < 19.9f) bad += "tab ${tab.text}: cut, or ${tab.textSize}"
                val density = page.resources.displayMetrics.scaledDensity
                dials(page, density, bad)
                charging(page, density, bad)
                GaugeSet(prefs).now = Gauge.CONSUMPTION; page.refreshOptions(); simple(gauges(root)!!, density, bad)
            } finally { c.pause().stop().destroy() }
        }
        assertTrue("${bad.size}:\n" + bad.take(60).joinToString("\n"), bad.isEmpty())
    }

    private fun exact(w: Int) = android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY)
    private fun <T : android.view.View> T.at(w: Int, h: Int) = apply { measure(exact(w), exact(h)); layout(0, 0, w, h) }

    private fun rules(texts: List<Written>, g: android.view.View, at: String, bad: MutableSet<String>) {
        for (w in texts) {
            if (w.sp < 19.9f) bad += "$at: '${w.text}' ${w.sp} sp"
            if (w.text.endsWith("…")) bad += "$at: '${w.text}' cut"
            if (Soft.on(g.context) && w.text.count { it.isLetter() } > 2 && w.text == w.text.uppercase()) bad += "$at: '${w.text}' in capitals, in Soft"
            if (w.box.left < 0 || w.box.top < 0 || w.box.right > g.width || w.box.bottom > g.height) bad += "$at: '${w.text}' out ${w.box}"
        }
        for (i in texts.indices) for (j in 0 until i) if (texts[i].text != texts[j].text && RectF.intersects(texts[i].box, texts[j].box)) bad += "$at: '${texts[i].text}' ${texts[i].box} over '${texts[j].text}' ${texts[j].box}"
    }

    private fun solid(texts: List<Written>) = texts.filter { android.graphics.Color.alpha(it.color) > 200 }

    /** Every dial. Each text against the colour really under it: a face may be light. */
    private fun dials(page: SimpleDrivingPage, density: Float, bad: MutableSet<String>) {
        val g = page.gauge
        for (dial in Gauge.DIALS) for (strip in STRIPS) for (kw in listOf(-48.4f, 0f, 13f, 148.6f)) {
            pose(page, dial, kw, look = GaugeLook().with(dial, strip.first).withPeak(dial, strip.second)); g.energy = sample(kw).energy
            val at = "$dial $strip $kw"
            val texts = solid(draw(g, density, at, bad))
            assertTrue("$at: ${texts.map { it.text }}", texts.size >= 3)
            rules(texts, g, at, bad)
        }
    }

    /** Charging, said in words on every dial. */
    private fun charging(page: SimpleDrivingPage, density: Float, bad: MutableSet<String>) {
        val g = page.gauge; val word = g.context.getString(R.string.charge_btn).caps(g.context)
        for (dial in Gauge.DIALS) for (kw in listOf(-7.2f, -138.4f)) {
            g.stillTheme(GaugeLook().theme(dial, 3))
            g.stillAt(DriftGaugeTelemetry(kw = kw, amps = kw * 2.57f, consPer100 = 16.4f, plugged = true, charging = true))
            val at = "charging $dial $kw"
            val texts = solid(draw(g, density, at, bad))
            if (texts.none { word in it.text }) bad += "$at: not said in ${texts.map { it.text }}"
            rules(texts, g, at, bad)
        }
    }

    /** The same rules for the simple gauges, in their longest values. */
    private fun simple(page: SimpleDrivingPage, density: Float, bad: MutableSet<String>) {
        val g = page.simple
        assertTrue("shown on the other side", g.isShown && g.width > 300)
        for (gauge in Gauge.entries.filter { !it.dial }) for (strip in STRIPS) for (kw in listOf(null, -48.4f, 148.6f)) {
            g.kind = gauge.kind; g.theme = GaugeLook().with(gauge, strip.first).withPeak(gauge, strip.second).theme(gauge, 3); g.snapshot = sample(kw)
            val texts = draw(g, density, "$gauge $kw", bad)
            assertTrue("$gauge $strip $kw", texts.size >= 3)
            rules(texts, g, "$gauge $strip $kw", bad)
        }
    }

    /** All the colours on all the gauges: what is written is read. The language changes nothing here. */
    @Test fun everyColour() {
        val bad = linkedSetOf<String>()
        val ctx = RuntimeEnvironment.getApplication()
        val dial = app.mg4dash.ui.DriftPowerGaugeView(ctx).at(588, 584); val simple = app.mg4dash.ui.SimpleGaugeView(ctx).at(588, 584)
        for (g in Gauge.entries) for (c in ColourTheme.entries) for ((mode, kw) in listOf(4 to 148.6f, 7 to -48.4f)) {
            val theme = GaugeLook().with(c).theme(g, mode); val at = "$g $c mode $mode"
            if (g.dial) {
                dial.stillTheme(theme)
                dial.stillAt(DriftGaugeTelemetry(kw = kw, amps = kw * 2.67f, consPer100 = 16.4f))
                draw(dial, 1f, at, bad)
            } else { simple.kind = g.kind; simple.theme = theme; simple.snapshot = sample(kw); draw(simple, 1f, at, bad) }
        }
        assertTrue("${bad.size}:\n" + bad.take(60).joinToString("\n"), bad.isEmpty())
    }

    /** What is written on [g], drawn on its page; with [bad], each text is also held against the colour really under it. */
    private fun draw(g: android.view.View, density: Float, at: String = "", bad: MutableSet<String>? = null): List<Written> {
        val bmp = Bitmap.createBitmap(g.width, g.height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(app.mg4dash.ui.simplePaneColour(g.context))
        val texts = Recorder(bmp, density).also { g.draw(it) }.written
        if (bad != null) for (w in texts) if (android.graphics.Color.alpha(w.color) > 200) {
            // The middle one: a mark or the hand may cross the figure
            val under = (0..12).flatMap { i -> listOf(w.box.top - 2, w.box.bottom + 2).map { y -> bmp.getPixel((w.box.left + w.box.width() * i / 12f).toInt().coerceIn(0, g.width - 1), y.toInt().coerceIn(0, g.height - 1)) } }
                .map { it or (0xFF shl 24) }.sortedBy { ColorUtils.calculateLuminance(it) }.let { it[it.size / 2] }
            if (ColorUtils.calculateContrast(w.color or (0xFF shl 24), under) < 2.9) bad += "$at: '${w.text}' ${Integer.toHexString(w.color)} contrast on ${Integer.toHexString(under)}"
        }
        bmp.recycle()
        return texts
    }

    @Test fun en() = check()
    @Config(qualifiers = "fr-w1920dp-h720dp-land-mdpi") @Test fun fr() = check()
    @Config(qualifiers = "de-w1920dp-h720dp-land-mdpi") @Test fun de() = check()
    @Config(qualifiers = "es-w1920dp-h720dp-land-mdpi") @Test fun es() = check()
    @Config(qualifiers = "it-w1920dp-h720dp-land-mdpi") @Test fun it() = check()
    @Config(qualifiers = "nl-w1920dp-h720dp-land-mdpi") @Test fun nl() = check()
    @Config(qualifiers = "tr-w1920dp-h720dp-land-mdpi") @Test fun tr() = check()
    @Config(qualifiers = "cs-w1920dp-h720dp-land-mdpi") @Test fun cs() = check()
    @Config(qualifiers = "el-w1920dp-h720dp-land-mdpi") @Test fun el() = check()

    companion object {
        /** The whole room, then what the small graphs leave: the one with something written stands for them all. */
        private val STRIPS = listOf(Strip.OFF to false, Strip.OFF to true, Strip.BATTERY to false, Strip.BATTERY to true)

        /** [gauge] on the Tyres tab, first of [all]; null: none there. */
        fun choose(prefs: Prefs, gauge: Gauge?, all: List<Gauge> = listOfNotNull(gauge)) = GaugeSet(prefs).run {
            gauges = all; on = gauge != null; if (gauge != null) now = gauge
        }

        /** The gauges of the Tyres tab. */
        fun gauges(root: android.view.View): SimpleDrivingPage? {
            repeat(3) { ClimatePageBench.layout(root) }
            return ClimatePageBench.all(root).filterIsInstance<SimpleDrivingPage>().singleOrNull()
        }

        fun sample(kw: Float?) = GaugeSnapshot(powerKw = kw, energy = app.mg4dash.energy.DriveEnergy.demo(9_800L, app.mg4dash.ui.DriftGaugeMath::demoKw).let { e -> if (kw == null) e.copy(nowPer100 = null) else e.copy(nowPer100 = if (kw < 0f) -12.4f else 28.6f) }, battery12V = 13.4f, socPercent = 76f, rangeKm = 284, tripAvgPer100 = 15.6f,
            consPer100 = kw?.let { if (it < 0) -12.4f else 16.4f })

        /** [gauge] of [page] still, at [kw]. */
        fun pose(page: SimpleDrivingPage, gauge: Gauge, kw: Float, mode: Int = 3, look: GaugeLook = GaugeLook()) {
            page.gauge.stillTheme(look.theme(gauge, mode))
            page.simple.snapshot = sample(kw)
            page.gauge.stillAt(
                DriftGaugeTelemetry(kw = kw, amps = kw * 2.67f, consPer100 = if (kw < 0) -12.4f else 16.4f),
                peakDrawKw = 148f,
            )
        }
    }
}
