package app.mg4dash.ui

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.ColorUtils
import app.mg4dash.R
import app.mg4dash.energy.DriveEnergy
import app.mg4dash.system.Units
import kotlin.math.roundToInt

/**
 * The gauges of the drive's energy, drawn for [SimpleGaugeView] in its colours: the last km as bars under what is used now;
 * the power now ([LiveRing], [LiveOrb]).
 */
internal class EnergyGauges(private val v: SimpleGaugeView) {
    private val d = v.d
    private val r = RectF()
    private val path = Path()
    private val dashes = DashPathEffect(floatArrayOf(10 * d, 8 * d), 0f)
    private val t get() = v.theme
    private val e get() = v.snapshot.energy
    private val ring = LiveRing(v)
    private val orb = LiveOrb(v)

    /** Another gauge: its needle starts where it should be. */
    fun reset() { ring.reset(); orb.reset() }

    /** The power as the ring or the orb shows it now, on its way to the one read. */
    val kw: Float? get() = when (v.kind) { GaugeKind.LIVE -> ring.kw; GaugeKind.ORB -> orb.kw; else -> null }

    fun draw(c: Canvas, w: Float, h: Float) = when (v.kind) {
        GaugeKind.HISTORY -> history(c, w, h)
        GaugeKind.LIVE -> ring.draw(c, w, h)
        else -> orb.draw(c, w, h)
    }

    /** What it says, in words. */
    fun said(): String = when (v.kind) {
        GaugeKind.LIVE, GaugeKind.ORB -> v.power(v.snapshot.powerKw).let { "${it.first} ${it.second}" }
        else -> "${v.cons(e.nowPer100 ?: e.tripPer100)} ${Units.consUnit(v.context)}"
    }

    /** What is used now, or the trip's average while the car stands: which one is said under it. */
    private fun now(c: Canvas, x: Float, base: Float, room: Float) {
        val now = e.nowPer100
        v.write(c, v.cons(now ?: e.tripPer100), x, base, 110f, if (now != null && now < 0f) t.regen else t.textHero, room, face = v.medium)
        v.write(c, v.text(if (now != null) R.string.sg_cons_instant else R.string.sg_trip) + " · " + Units.consUnit(v.context), x, base + 40 * d, 22f, t.textSub, room)
    }

    // ── The last km ──

    /** A bar for each km, what is over the trip's average in the red zone's colour; the trips before are fainter. */
    private fun history(c: Canvas, w: Float, h: Float) {
        val base = 100 * d
        now(c, w / 2, base, w * 0.9f)
        val n = DriveEnergy.KMS
        val kms = e.lastKms.takeLast(n); val average = e.tripPer100
        val left = 20 * d; val right = w - left; val top = base + 60 * d; val bottom = h - 44 * d
        val full = maxOf(CONS_LEAST, (kms.maxOrNull() ?: 0f) * 1.05f, (average ?: 0f) * 1.4f)
        fun y(per100: Float) = bottom - (bottom - top) * (per100 / full).coerceIn(0f, 1f)
        val slot = (right - left) / n; val wide = slot * 0.7f; val round = minOf(5 * d, wide / 3)
        val faint = ColorUtils.blendARGB(t.cruise, v.page or (0xFF shl 24), 0.55f)
        for (i in 0 until n) {
            val x = left + slot * i + (slot - wide) / 2; val k = i - (n - kms.size)
            fun bar(from: Float, to: Float, colour: Int) { r.set(x, to, x + wide, from); v.fill.color = colour; c.drawRoundRect(r, round, round, v.fill) }
            val km = kms.getOrNull(k)
            if (km == null) { bar(bottom, bottom - 4 * d, t.trackOff); continue }
            val end = minOf(y(km), bottom - 4 * d); val mine = kms.size - k <= e.thisTrip
            val line = average?.let { y(it) }
            if (mine && line != null && line - end > 6 * d) { bar(bottom, line + d, t.cruise); bar(line - d, end, t.redline) }
            else bar(bottom, end, if (mine) t.cruise else faint)
        }
        val km = Units.dist(v.context, n.toFloat()).roundToInt()
        v.write(c, "$km ${Units.distUnit(v.context)}", left, h - 14 * d, 20f, t.textSub, w * 0.4f, Paint.Align.LEFT)
        if (average == null) return
        v.line.strokeWidth = 3 * d; v.line.color = t.textHero; v.line.pathEffect = dashes
        path.rewind(); path.moveTo(left, y(average)); path.lineTo(right, y(average)); c.drawPath(path, v.line); v.line.pathEffect = null
        v.write(c, "${v.text(R.string.sg_trip)} ${v.cons(average)}", right, h - 14 * d, 20f, t.textHero, w * 0.5f, Paint.Align.RIGHT)
    }

    companion object {
        /** The least the bars' height stands for (kWh/100 km): small values stay small. */
        private const val CONS_LEAST = 30f
    }
}
