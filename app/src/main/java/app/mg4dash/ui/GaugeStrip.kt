package app.mg4dash.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import androidx.core.graphics.ColorUtils
import app.mg4dash.R
import app.mg4dash.energy.DriveEnergy
import app.mg4dash.energy.DrivePeak
import app.mg4dash.energy.PowerTrace
import app.mg4dash.ui.DriftGaugeMath.real
import app.mg4dash.ui.DriftGaugeThemes.ResolvedTheme
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/** What a gauge has at its bottom, of the driver's choice. [id] is saved: never changed. */
enum class Strip(val id: Int, val nameRes: Int) {
    OFF(0, R.string.st_off),
    /** The power of the last two minutes, recovered under the line. */
    POWER(1, R.string.wc_power),
    /** What each of the last km used. */
    CONSUMPTION(2, R.string.wc_consumption),
    /** The high-voltage battery's voltage over the last two minutes: how far it gives under the load. */
    BATTERY(3, R.string.sg_strip_hv);

    companion object { fun of(id: Int?): Strip? = entries.firstOrNull { it.id == id } }
}

/**
 * The small graph under a gauge, the same for all of them: one thin line in the gauge's colours, faint, gone towards the past. It is
 * there to be glanced at: in the middle, half as wide as the gauge, no grid, and little written: the battery's voltage, beside it, which
 * no gauge tells.
 * The drive's highest power, when it is pinned there, is the one thing that stands out: in the red zone's colour, with the seconds around
 * it lit behind the power's line, and no word. Only without that graph is it said, in figures.
 */
internal class GaugeStrip(context: Context, private val d: Float, private val sp: Float) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val bold = Typeface.create("sans-serif", Typeface.BOLD)
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = 20f * sp; fontFeatureSettings = "tnum" }
    private val kwUnit = "kW"
    private val curve = Path()
    private val area = Path()

    /** A limit of the curve's height, on its way to where it should be: a peak that comes or goes moves it without a jump. */
    private class Limit {
        private var at = Float.NaN; private var ms = 0L
        fun to(to: Float, still: Boolean): Float {
            val now = SystemClock.uptimeMillis()
            at = if (still || at.isNaN()) to else to + (at - to) * exp(-(now - ms).coerceAtLeast(0L) / 260f)
            ms = now
            return at
        }
        fun reset() { at = Float.NaN }
    }
    private val high = Limit()
    private val low = Limit()

    private var shown: DriveEnergy? = null
    private var shownAt = 0L
    private var kind = Strip.OFF

    /** Where the past ends and the colour is whole, for each colour drawn. */
    private data class Fade(val colour: Int, val alpha: Int, val left: Float, val right: Float, val past: Float)
    private val fades = object : LinkedHashMap<Fade, Shader>(16, 0.75f, true) { override fun removeEldestEntry(eldest: Map.Entry<Fade, Shader>) = size > 12 }
    private fun fade(colour: Int, alpha: Int, left: Float, right: Float, past: Float = 0.45f) = fades.getOrPut(Fade(colour, alpha, left, right, past)) {
        LinearGradient(left, 0f, left + (right - left) * past, 0f, ColorUtils.setAlphaComponent(colour, 0), ColorUtils.setAlphaComponent(colour, alpha), Shader.TileMode.CLAMP)
    }

    /** A shade is drawn as faint as the paint's colour: the one before must not be left in it. */
    private fun solid() { line.color = OPAQUE; fill.color = OPAQUE }

    /** [energy] under a gauge [w] wide, between [top] and [bottom]; [kw] is the power it shows now. A [still] one is a picture. */
    fun draw(c: Canvas, w: Float, top: Float, bottom: Float, energy: DriveEnergy, kw: Float?, t: ResolvedTheme, still: Boolean) {
        val kw = kw.real()
        if (kind != t.strip) { kind = t.strip; high.reset(); low.reset() }
        val ms = SystemClock.uptimeMillis()
        if (shown !== energy) { shown = energy; shownAt = ms }
        // The readings go on to the left until the next ones
        val late = (energy.powerAgeMs + (if (still) 0L else (ms - shownAt).coerceAtMost(STALE_MS))) / 1000f
        solid()
        // Always as wide and in the middle: what is written is beside it
        val left = w * SIDE; val right = w - left
        val base = (top + bottom) / 2 + 7 * sp
        val peak = energy.peak?.takeIf { t.peak && it.kw.isFinite() }
        if (peak != null && kind != Strip.POWER) {
            words.typeface = bold; words.color = pinned(t); val said = "${peak.kw.roundToInt()} $kwUnit"
            // Alone there, it is in the middle
            if (kind == Strip.OFF) { words.textSize = PEAK_SP * sp; c.drawText(said, (w - words.measureText(said)) / 2, (top + bottom) / 2 + words.textSize * 0.36f, words); words.textSize = 20f * sp }
            else c.drawText(said, left - BESIDE * d - words.measureText(said), base, words)
            words.typeface = medium
        }
        words.color = t.textSub
        when (kind) {
            Strip.OFF -> {}
            Strip.POWER -> {
                val most = high.to(maxOf(KW_LEAST, energy.power.most { it }, kw ?: 0f, peak?.kw ?: 0f) * 1.06f, still)
                val least = low.to(maxOf(KW_LEAST / 3f, energy.power.most { -it }, -(kw ?: 0f)) * 1.06f, still)
                val zero = top + (bottom - top) * most / (most + least)
                line.shader = fade(t.tickMinor, 70, left, right); line.strokeWidth = d; c.drawLine(left, zero, right, zero, line)
                if (peak != null) peak(c, peak, left, right, zero, pinned(t), t) { zero - it / (most + least) * (bottom - top) }
                curve(c, energy.power, kw, left, right, late, zero, listOf(t.cruise, t.regen), clear = peak != null) { zero - it / (most + least) * (bottom - top) }
            }
            Strip.BATTERY -> {
                val some = energy.volts.mapNotNull { it.real() }; val now = some.lastOrNull() ?: return; val middle = (some.max() + some.min()) / 2; val half = maxOf(VOLTS_LEAST, some.max() - some.min()) / 2 * 1.06f
                val most = high.to(middle + half, still); val least = low.to(middle - half, still)
                // At the line's end: it is the value now
                c.drawText("${now.roundToInt()} V", right + BESIDE * d, base, words)
                curve(c, energy.volts, energy.volts.last().real(), left, right, late, bottom, listOf(t.hv)) { bottom - (it - least) / (most - least) * (bottom - top) }
            }
            Strip.CONSUMPTION -> bars(c, energy, left, top, right, bottom, t)
        }
        line.shader = null; fill.shader = null
    }

    /** A value a second, the last at [right], then [now]: in the first of [colours] above [zero], the second under it; [clear] of a peak behind it. */
    private fun curve(c: Canvas, values: List<Float?>, now: Float?, left: Float, right: Float, late: Float, zero: Float, colours: List<Int>, clear: Boolean = false, y: (Float) -> Float) {
        val end = right - 4 * d; val step = (end - left) / (PowerTrace.SECONDS - 1)
        fun x(i: Int) = end - (values.size - 1 - i + late) * step
        curve.rewind(); area.rewind()
        var i = 0
        while (i < values.size) {
            val first = values[i].real(); if (first == null) { i++; continue }
            val from = x(i); var px = from; var py = y(first)
            curve.moveTo(px, py); area.moveTo(from, zero); area.lineTo(px, py)
            fun on(nx: Float, ny: Float) { val mx = (px + nx) / 2; val my = (py + ny) / 2; curve.quadTo(px, py, mx, my); area.quadTo(px, py, mx, my); px = nx; py = ny }
            i++
            while (i < values.size) { on(x(i), y(values[i].real() ?: break)); i++ }
            if (i == values.size && now != null) on(end, y(now))
            curve.lineTo(px, py); area.lineTo(px, py); area.lineTo(px, zero); area.close()
        }
        colours.forEachIndexed { under, colour ->
            c.save()
            // What has slid past the left end is not seen
            if (colours.size == 1) c.clipRect(left, -FAR, FAR, FAR) else if (under == 0) c.clipRect(left, -FAR, FAR, zero) else c.clipRect(left, zero, FAR, FAR)
            fill.shader = if (clear) fade(colour, 34, left, right, 0.2f) else fade(colour, 26, left, right); c.drawPath(area, fill)
            line.shader = if (clear) fade(colour, 200, left, right, 0.2f) else fade(colour, 150, left, right); line.strokeWidth = 2 * d; c.drawPath(curve, line)
            c.restore()
        }
        if (now != null) { fill.shader = null; fill.color = ColorUtils.setAlphaComponent(colours[if (colours.size > 1 && now < 0f) 1 else 0], 220); c.drawCircle(end, y(now), 3 * d, fill) }
    }

    /** The colour of what is pinned: the red zone's, or the figures' where the line that moves is as good as red itself. */
    private fun pinned(t: ResolvedTheme): Int = t.redline.takeIf { listOf(16, 8, 0).sumOf { s -> abs((it shr s and 255) - (t.cruise shr s and 255)) } > APART } ?: t.textHero

    /** The seconds around the drive's highest power, over the whole width: still, behind the line that moves, at the same height for the same power. */
    private fun peak(c: Canvas, peak: DrivePeak, left: Float, right: Float, zero: Float, colour: Int, t: ResolvedTheme, y: (Float) -> Float) {
        val step = (right - left) / (peak.around.size - 1); var px = 0f; var py = 0f; var on = false
        curve.rewind(); area.rewind()
        fun close() { if (on) { area.lineTo(px, zero); area.close() } }
        peak.around.forEachIndexed { i, read ->
            val kw = read.real()
            if (kw == null) { close(); on = false; return@forEachIndexed }
            val x = left + i * step; val at = y(kw)
            // Through each value, level there: the peak is as high as it was
            if (on) { curve.cubicTo((px + x) / 2, py, (px + x) / 2, at, x, at); area.cubicTo((px + x) / 2, py, (px + x) / 2, at, x, at) }
            else { curve.moveTo(x, at); area.moveTo(x, zero); area.lineTo(x, at) }
            px = x; py = at; on = true
        }
        close()
        val high = y(peak.kw)
        listOf<Any>(colour, high, zero).let { of -> if (hillOf != of) {
            hillOf = of; hill = LinearGradient(0f, high, 0f, zero, ColorUtils.setAlphaComponent(colour, 130), ColorUtils.setAlphaComponent(colour, 12), Shader.TileMode.CLAMP)
        } }
        // The power only: nothing is lit under the line
        c.save(); c.clipRect(-FAR, -FAR, FAR, zero); fill.shader = hill; c.drawPath(area, fill); fill.shader = null; c.restore()
        line.shader = null
        for ((wide, alpha) in GLOW) { line.color = ColorUtils.setAlphaComponent(colour, alpha); line.strokeWidth = wide * d; c.drawPath(curve, line) }
        val x = left + DrivePeak.AROUND * step
        fill.color = ColorUtils.setAlphaComponent(colour, 90); c.drawCircle(x, high, 8 * d, fill)
        fill.color = colour or OPAQUE; c.drawCircle(x, high, 5 * d, fill)
        fill.color = t.needleCore or OPAQUE; c.drawCircle(x, high, 2.5f * d, fill)
        solid()
    }
    private var hillOf: List<Any>? = null
    private var hill: Shader? = null

    /** A thin bar for each km, and the trip's average across them. */
    private fun bars(c: Canvas, e: DriveEnergy, left: Float, top: Float, right: Float, bottom: Float, t: ResolvedTheme) {
        val full = maxOf(CONS_LEAST, (e.lastKms.maxOrNull() ?: 0f) * 1.05f); val slot = (right - left) / DriveEnergy.KMS; val wide = slot * 0.42f
        fun y(per100: Float) = bottom - (bottom - top) * (per100 / full).coerceIn(0f, 1f)
        val none = DriveEnergy.KMS - e.lastKms.size
        for (i in 0 until DriveEnergy.KMS) {
            val km = e.lastKms.getOrNull(i - none); val x = left + slot * i + (slot - wide) / 2
            fill.shader = if (km == null) fade(t.tickMinor, 60, left, right) else fade(t.cruise, 130, left, right)
            c.drawRoundRect(x, minOf(if (km == null) bottom else y(km), bottom - 3 * d), x + wide, bottom, 2 * d, 2 * d, fill)
        }
        e.tripPer100?.let { line.shader = fade(t.textSub, 110, left, right); line.strokeWidth = d; c.drawLine(left, y(it), right, y(it), line) }
    }

    private inline fun List<Float?>.most(of: (Float) -> Float): Float { var m = 0f; for (p in this) if (p != null && p.isFinite()) m = maxOf(m, of(p)); return m }

    companion object {
        /** Its height, and what is free above and under it: in all, what the gauge leaves. */
        private const val HEIGHT = 38f; private const val HEIGHT_TEXT = 22f
        /** More of it for a peak, to be seen as one. */
        private const val HIGHER = 24f
        private const val PEAK_SP = 24f
        /** Its light, then its line: how wide, how strong. */
        private val GLOW = listOf(9f to 40, 5.5f to 80, 2.5f to 255)
        /** How far its colour is at least from the line that moves, of 765. */
        private const val APART = 160
        private const val ABOVE = 8f; private const val UNDER = 14f
        /** What is free on each side of the graph, of the gauge's width; and between it and what is written there. */
        private const val SIDE = 0.25f
        private const val BESIDE = 8f
        /** The least the height stands for: small values stay small. */
        private const val KW_LEAST = 50f
        private const val VOLTS_LEAST = 24f
        private const val CONS_LEAST = 30f
        private const val STALE_MS = 1_500L
        private const val FAR = 10_000f
        private const val OPAQUE = 0xFF shl 24

        /** The height taken from a gauge in the look [t]: a graph's, or one line of text's. */
        fun room(t: ResolvedTheme, d: Float): Float = if (!t.under) 0f else
            (ABOVE + (if (t.strip == Strip.OFF) HEIGHT_TEXT else HEIGHT) + (if (t.peak && t.strip == Strip.POWER) HIGHER else 0f) + UNDER) * d
        fun under(d: Float) = UNDER * d
        fun above(d: Float) = ABOVE * d
    }
}
