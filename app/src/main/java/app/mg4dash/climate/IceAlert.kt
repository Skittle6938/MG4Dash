package app.mg4dash.climate

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.widget.TextView
import app.mg4dash.R
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.cos

/**
 * Risk of ice (07/12, owner, version A): only on the Weather widget and the Vehicle page's outside temperature tile,
 * the number in ice blue and a small snowflake after it, from the car's own sensor. On at 3 °C or below, off again at 5 °C (no flicker around 3 °C).
 * No sound, no window, nothing in maintenance mode. In the first 3 minutes after MG4Dash's start the snowflake blinks
 * softly, then stays still.
 */
object IceAlert {
    const val ON_AT = 3f
    const val OFF_AT = 5f
    const val BLINK_MS = 180_000L
    private const val PERIOD_MS = 1_600L
    private const val TICK_MS = 50L

    /** The next state from the outside temperature [outside]: on at ≤ [ON_AT], off at ≥ [OFF_AT], unchanged in between. */
    fun next(on: Boolean, outside: Float?): Boolean = when {
        outside == null || outside <= -60f || outside >= 70f -> false
        outside <= ON_AT -> true
        outside >= OFF_AT -> false
        else -> on
    }

    /** Whether the snowflake still blinks, [sinceStart] ms after MG4Dash's start. */
    fun blinking(sinceStart: Long) = sinceStart in 0 until BLINK_MS

    /** The snowflake's opacity [sinceStart] ms after MG4Dash's start: a soft pulse while [blinking], then 1. */
    fun alpha(sinceStart: Long): Float {
        if (!blinking(sinceStart)) return 1f
        val phase = (sinceStart % PERIOD_MS).toDouble() / PERIOD_MS
        return (0.3 + 0.7 * (0.5 + 0.5 * cos(2 * Math.PI * phase))).toFloat()
    }

    @Volatile var on = false
        private set

    /** MG4Dash's start (this process): the blinking's 3 minutes count from here. */
    private val startedAt = SystemClock.elapsedRealtime()
    private fun sinceStart() = SystemClock.elapsedRealtime() - startedAt

    /** The state followed with the car's outside temperature; never in maintenance mode. */
    fun shown(context: Context, outside: Float?): Boolean {
        on = next(on, outside)
        return on && !app.mg4dash.system.Maintenance.on(context)
    }

    /**
     * [text] with the warning on [number] (the temperature as written in it, "1°" or "1 °C") when it is on: the number in
     * ice blue and a snowflake after it. [text] as it is otherwise.
     */
    fun decorate(context: Context, text: CharSequence, number: String, outside: Float?): CharSequence {
        if (!shown(context, outside)) return text
        val i = text.toString().indexOf(number)
        if (i < 0) return text
        val end = i + number.length
        val color = app.mg4dash.ui.Themes.ice(context)
        return SpannableStringBuilder(text).apply {
            setSpan(ForegroundColorSpan(color), i, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            insert(end, " ")
            setSpan(Snow(context, color), end, end + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** Sets [tv]'s text to [decorate]'s, and keeps it redrawn while the snowflake blinks. */
    fun put(tv: TextView, text: CharSequence, number: String, outside: Float?) {
        val t = decorate(tv.context, text, number, outside)
        if (!android.text.TextUtils.equals(tv.text, t)) tv.text = t
        follow(tv)
    }

    /** [tv] kept redrawn while its snowflake blinks (its text made with [decorate]). */
    fun follow(tv: TextView) {
        val t = tv.text
        if (t is Spanned && t.getSpans(0, t.length, Snow::class.java).isNotEmpty()) watch(tv)
    }

    private val watched: MutableSet<TextView> = Collections.newSetFromMap(WeakHashMap())
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var ticking = false

    private val tick = object : Runnable {
        override fun run() {
            watched.toList().forEach { it.invalidate() }
            if (blinking(sinceStart())) main.postDelayed(this, TICK_MS) else { ticking = false; watched.clear() }
        }
    }

    private fun watch(tv: TextView) {
        if (!blinking(sinceStart())) return
        watched += tv
        if (!ticking) { ticking = true; main.postDelayed(tick, TICK_MS) }
    }

    /** The snowflake, as tall as the text's capitals (half of it for the large numbers), with the blinking's opacity. */
    private class Snow(context: Context, private val color: Int) : ReplacementSpan() {
        private val d = context.getDrawable(R.drawable.ic_snow)!!.mutate()
        private val large = 40f * context.resources.displayMetrics.scaledDensity
        private fun scale(p: Paint) = if (p.textSize > large) 0.5f else 0.85f

        override fun getSize(p: Paint, t: CharSequence?, s: Int, e: Int, fm: Paint.FontMetricsInt?): Int =
            (p.textSize * scale(p) * 1.25f).toInt()

        override fun draw(c: Canvas, t: CharSequence?, s: Int, e: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
            val size = p.textSize * scale(p)
            val m = p.fontMetrics
            val cy = y + (m.ascent + m.descent) / 2f
            val l = x + p.textSize * scale(p) * 0.15f
            d.setBounds(l.toInt(), (cy - size / 2).toInt(), (l + size).toInt(), (cy + size / 2).toInt())
            d.setTint(color)
            d.alpha = (alpha(sinceStart()) * 255).toInt()
            d.draw(c)
        }
    }
}
