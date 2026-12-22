package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.system.Prefs
import app.mg4dash.ui.DriftGaugeMath.DriftGaugeTelemetry
import app.mg4dash.ui.DriftGaugeMath.GaugeConsSource
import app.mg4dash.ui.DriftGaugeMath.PowerUnit
import app.mg4dash.ui.DriftGaugeThemes
import app.mg4dash.ui.DriftPowerGaugeView
import app.mg4dash.ui.SimpleDrivingPage
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The rules of the Vehicle page on the power gauge, texts drawn on the dial included: nothing under 20 sp, no text over
 * another or out of the gauge, and readable colours; in every language, drive mode, unit, theme, with and without the voltage.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class PowerGaugeTextTest {
    private class Written(val text: String, val sp: Float, val box: RectF, val color: Int)

    private class Recorder(bitmap: Bitmap, private val density: Float) : Canvas(bitmap) {
        val written = mutableListOf<Written>()
        override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
            val b = Rect(); paint.getTextBounds(text, 0, text.length, b)
            val w = paint.measureText(text)
            val left = when (paint.textAlign) { Paint.Align.CENTER -> x - w / 2; Paint.Align.RIGHT -> x - w; else -> x }
            written += Written(text, paint.textSize / density, RectF(left, y + b.top, left + w, y + b.bottom), paint.color)
            super.drawText(text, x, y, paint)
        }
    }

    private fun check() {
        val bad = linkedSetOf<String>()
        for (light in listOf(false, true)) {
            val prefs = Prefs(RuntimeEnvironment.getApplication())
            prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).putBoolean("simple_gauge", true).putBoolean("simple_gauge_shift", true).commit()
            prefs.homeStyle = 1; prefs.themeMode = if (light) 2 else 1; prefs.themeStyle = if (light) 1 else 2
            val c = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
            try {
                val root = c.get().window.decorView
                repeat(3) { ClimatePageBench.layout(root) }
                val page = ClimatePageBench.all(root).filterIsInstance<SimpleDrivingPage>().single()
                val density = page.resources.displayMetrics.scaledDensity
                for (t in ClimatePageBench.all(page).filterIsInstance<TextView>())
                    if (t.textSize / density < 19.9f) bad += "key ${t.text}: ${t.textSize / density} sp"
                val g = page.gauge
                for (mode in listOf(6, 2, 3, 4, 7)) for (hv in listOf(false, true)) for (unit in PowerUnit.entries)
                    for (kw in listOf(-48f, 0f, 13f, 148f)) for (src in GaugeConsSource.entries) {
                        g.showHvGauge = hv; g.powerUnit = unit
                        pose(page, mode, kw, src)
                        val at = "mode $mode hv $hv $unit $kw $src"
                        for (w in draw(g, density)) {
                            if (w.sp < 19.9f) bad += "$at: '${w.text}' ${w.sp} sp"
                            if (w.box.left < 0 || w.box.top < 0 || w.box.right > g.width || w.box.bottom > g.height) bad += "$at: '${w.text}' out ${w.box}"
                        }
                        val texts = draw(g, density).filter { android.graphics.Color.alpha(it.color) > 200 }
                        for (w in texts) if (ColorUtils.calculateContrast(w.color or (0xFF shl 24), DriftGaugeThemes.modeFor(mode).wellTop or (0xFF shl 24)) < 3.0)
                            bad += "$at: '${w.text}' contrast"
                        for (i in texts.indices) for (j in 0 until i) if (texts[i].text != texts[j].text && RectF.intersects(texts[i].box, texts[j].box))
                            bad += "$at: '${texts[i].text}' ${texts[i].box} over '${texts[j].text}' ${texts[j].box}"
                    }
            } finally { c.pause().stop().destroy() }
        }
        assertTrue("${bad.size}:\n" + bad.take(60).joinToString("\n"), bad.isEmpty())
    }

    private fun draw(g: DriftPowerGaugeView, density: Float): List<Written> {
        val bmp = Bitmap.createBitmap(g.width, g.height, Bitmap.Config.ARGB_8888)
        return Recorder(bmp, density).also { g.draw(it) }.written.also { bmp.recycle() }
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
        /** The dial still, at [kw]. */
        fun pose(page: SimpleDrivingPage, mode: Int, kw: Float, src: GaugeConsSource = GaugeConsSource.INSTANT) {
            page.gauge.setThemeForTest(DriftGaugeThemes.resolve(mode).copy(fxLevel = DriftGaugeThemes.FxLevel.OFF))
            page.gauge.setSnapshotForTest(
                DriftGaugeTelemetry(kw = kw, volts = 374.2f, amps = kw * 2.67f, consPer100 = if (kw < 0) -12.4f else 16.4f, tripAvgPer100 = 15.6f, consSource = src, speedKmh = 80f),
                holdDrawKw = 148f, peakDrawKw = 148f, minVolts = 338f, restVolts = 398f,
            )
        }
    }
}
