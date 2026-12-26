package app.mg4dash.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import androidx.core.graphics.ColorUtils
import app.mg4dash.R
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/**
 * The gauges that live, drawn for [SimpleGaugeView] in its colours: the power, as [LiveRing] or [LiveOrb] shows it, filling the whole
 * gauge. What led to it can be under it ([GaugeStrip]), and the end of that curve goes with them.
 *
 * They move at half the screen's pace: enough for what they show, and light to draw.
 */
internal abstract class LiveGauge(protected val v: SimpleGaugeView) {
    /** The power, around the middle, [radius] free on each side; [kw] is on its way to the one read. */
    protected abstract fun top(c: Canvas, radius: Float, kw: Float?, colour: Int)
    /** [dt] seconds later. */
    protected abstract fun moved(dt: Float)

    protected val d = v.d
    protected val t get() = v.theme
    protected val soft = Paint(Paint.ANTI_ALIAS_FLAG)

    /** The power shown: it goes to the one read quickly but never at once; the first time it is there. */
    var kw: Float? = null; private set
    private var kwAt = 0L
    private fun glide(to: Float?, ms: Long) {
        val from = kw
        kw = if (to == null || from == null || !v.isAttachedToWindow) to else (to + (from - to) * exp(-(ms - kwAt).coerceAtLeast(0L) / 190f)).let { if (abs(it - to) <= 0.05f) to else it }
        kwAt = ms
        if (kw != to && since >= STALE_MS) v.postInvalidateOnAnimation()
    }

    /** The values shown last, and since when: it moves until the next ones, or a while without any. */
    private var shown: Any? = null
    private var shownAt = 0L
    private var since = 0L

    private val next = Runnable { v.invalidate() }

    protected val motion = WaveMotion()
    private var movedAt = 0L
    /** How much of what the car can give, or take back, 0 to 1; and how fast that changes. */
    protected fun load(kw: Float?) = v.snapshot.scale.let { s -> if (kw == null) 0f else (abs(kw) / if (kw < 0f) s.maxRegenKw else s.maxDrawKw).coerceIn(0f, 1f) }
    protected fun rough() = ((motion.top.hz - WaveMotion.CRUISE_HZ) / (WaveMotion.MAX_HZ - WaveMotion.CRUISE_HZ)).coerceIn(0f, 1f)

    fun reset() { kw = null; movedAt = 0L; shown = null }

    fun draw(c: Canvas, w: Float, h: Float) {
        val ms = SystemClock.uptimeMillis()
        if (shown !== v.snapshot.energy) { shown = v.snapshot.energy; shownAt = ms }
        since = ms - shownAt
        glide(v.snapshot.powerKw, ms); val kw = kw
        val colour = if (kw == null) t.textSub else t.powerAt(kw, v.snapshot.scale)
        move(kw ?: 0f, ms)

        c.save(); c.translate(w / 2, h / 2)
        top(c, min(w, h) * RADIUS, kw, colour)
        c.restore()
    }

    private fun move(kw: Float, ms: Long) {
        if (!v.isAttachedToWindow) return motion.snap(kw, v.snapshot.scale)   // a still picture
        val dt = if (movedAt == 0L) 0.016f else ((ms - movedAt) / 1000f).coerceIn(0f, 0.1f); movedAt = ms
        motion.step(kw, dt, v.snapshot.scale)
        moved(dt)
        // One waiting at a time: a new value also draws, and would start another row of them
        v.removeCallbacks(next); if (since < STALE_MS) v.postDelayed(next, FRAME_MS)
    }

    private val said = listOf(R.string.charge_btn, R.string.ch_ready, R.string.sg_regen_short, R.string.ch_power).associateWith { v.text(it).caps(v.context) }

    /** What it is doing, the power and its unit, [size] high, in [room]; the words in [word] and [unit]. */
    protected fun figures(c: Canvas, size: Float, room: Float, word: Int, unit: Int) {
        val kw = v.snapshot.powerKw
        val doing = if (v.snapshot.charging) R.string.charge_btn else if (kw == null || abs(kw) <= 0.5f) R.string.ch_ready else if (kw < 0f) R.string.sg_regen_short else R.string.ch_power
        v.write(c, said.getValue(doing), 0f, -size * 0.52f - 8 * d, 20f, word, room * 0.8f, face = v.medium)
        v.write(c, v.power(kw).first.removePrefix("−"), 0f, size * 0.34f, size / v.sp, t.textHero, room, face = v.medium)
        v.write(c, "kW", 0f, size * 0.34f + maxOf(42 * d, size * 0.21f + 18 * d), 22f, unit, room * 0.7f)
    }

    // ── Light ──

    private var glowOf = 0
    private lateinit var full: Shader
    /** A soft light around a point. */
    protected fun glow(c: Canvas, x: Float, y: Float, radius: Float, colour: Int, alpha: Int) {
        if (glowOf != colour) { glowOf = colour; full = RadialGradient(0f, 0f, 1f, colour, ColorUtils.setAlphaComponent(colour, 0), Shader.TileMode.CLAMP) }
        soft.shader = full; soft.alpha = alpha
        c.save(); c.translate(x, y); c.scale(radius, radius); c.drawCircle(0f, 0f, 1f, soft); c.restore()
    }

    companion object {
        const val OPAQUE = 0xFF shl 24
        /** Of the gauge's size: around it there is room for the light. */
        private const val RADIUS = 0.455f
        /** All of it moves at this pace, every other frame of the screen, and stops without news for this long. */
        private const val FRAME_MS = 26L
        private const val STALE_MS = 1_500L
    }
}
