package app.mg4dash.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import app.mg4dash.R
import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargePoint
import app.mg4dash.energy.ChargeSession
import java.util.Locale

/**
 * A charge's power curve (01/12/2026, designs A1 and A3 chosen by owner): the power by the battery's % (fast charges,
 * owner Q2) or by the time, filled under the line in the kind's colour; the time the screen slept dashed (Q7); the last
 * charge at the same place dashed in grey (Q3); the limit, the 10 → 80 % range and where it is heading. Live, the
 * newest point pulses. [mini]: the home card's small curve, the last minutes only, no axes.
 */
class ChargeChart(context: Context, private val mini: Boolean = false) : View(context) {
    var session: ChargeSession? = null
        set(v) { field = v; invalidate() }
    var compare: ChargeSession? = null
        set(v) { field = v; invalidate() }
    var bySoc = true
        set(v) { field = v; invalidate() }
    /** In progress: the newest point pulses, and the curve goes on dashed to [endAt] / the [limit]. */
    var live = false
        set(v) { field = v; invalidate() }
    var limit: Int? = null
        set(v) { field = v; invalidate() }
    /** Expected end (ms since the session's start), from the car's remaining time. */
    var endAt: Long? = null
        set(v) { field = v; invalidate() }
    /** Words drawn by the chart: the limit's and the 10 → 80 % range's. */
    var limitLabel: (Int) -> String = { "$it %" }
    var rangeLabel: String = "10 → 80 %"
    var emptyText: String = ""
    /** Small curve of the whole session (the history's cards), not only its last minutes. */
    var whole = false
        set(v) { field = v; invalidate() }

    private val d = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = Paint().apply { strokeWidth = 1f }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dash = DashPathEffect(floatArrayOf(6 * resources.displayMetrics.density, 5 * resources.displayMetrics.density), 0f)
    private val path = Path()
    private val area = Path()

    companion object {
        /** The kind's colour: fast cyan, slow green (the darker one in light mode, as everywhere), V2L orange (the mock-ups). */
        fun color(c: Context, k: ChargeKind): Int = when (k) {
            ChargeKind.DC -> Themes.color(c, R.color.accent_cold); ChargeKind.AC -> Themes.energy(c); ChargeKind.V2L -> Themes.color(c, R.color.accent_heat)
        }

        /** The small curve's window: the last 12 min of a fast charge, 2 h of a slow one, the last hour of V2L. */
        fun windowMs(k: ChargeKind): Long = when (k) { ChargeKind.DC -> 12 * 60_000L; ChargeKind.AC -> 2 * 3_600_000L; ChargeKind.V2L -> 3_600_000L }

        /** A round top of the power scale above [max]. */
        fun niceMax(max: Float): Float {
            val m = max.coerceAtLeast(1f) * 1.08f
            val steps = listOf(1f, 2f, 2.5f, 3f, 4f, 5f, 8f, 10f, 12f, 15f, 20f, 25f, 40f, 50f, 60f, 75f, 100f, 125f, 150f, 175f, 200f, 250f, 300f, 400f)
            return steps.firstOrNull { it >= m } ?: (Math.ceil(m / 100.0) * 100).toFloat()
        }

        /** Grid step for a scale up to [max] (4 to 6 lines). */
        fun step(max: Float): Float = listOf(0.5f, 1f, 2f, 2.5f, 5f, 10f, 20f, 25f, 50f, 100f).firstOrNull { max / it <= 6f } ?: 100f
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); invalidate() }

    override fun onDraw(canvas: Canvas) {
        val s = session
        val col = s?.let { color(context, it.kind) } ?: Themes.color(context, R.color.text_title)
        val sub = Themes.color(context, R.color.text_title)
        val gridCol = Themes.color(context, R.color.panel_border)
        label.textSize = 15 * sp; label.color = sub
        val pts = s?.points.orEmpty()
        val padL = if (mini) 0f else 48 * d
        val padB = if (mini) 0f else 30 * d
        val padT = if (mini) 6 * d else 26 * d
        val padR = if (mini) 10 * d else 30 * d
        val w = width - padL - padR; val h = height - padT - padB
        if (w <= 0 || h <= 0) return
        if (s == null || pts.size < 2) {
            if (!mini && emptyText.isNotEmpty()) { label.textAlign = Paint.Align.CENTER; canvas.drawText(emptyText, width / 2f, height / 2f, label) }
            return
        }
        val soc = bySoc && !mini && s.kind != ChargeKind.V2L
        // What is drawn: the whole session, or the last minutes on the card
        val shown = if (mini && !whole) { val t0 = pts.last().t - windowMs(s.kind); pts.filter { it.t >= t0 }.let { if (it.size >= 2) it else pts.takeLast(2) } } else pts
        val t0 = shown.first().t
        // The expected end: only a sensible one (the car's remaining time, within a day)
        val end = endAt?.takeIf { !mini && live && it > shown.last().t && it - shown.last().t < 24 * 3_600_000L }
        val tEnd = maxOf(shown.last().t, end ?: 0L, t0 + 60_000L)
        val kmax = niceMax(maxOf(shown.maxOf { it.kw }, compare?.takeIf { soc }?.points?.maxOfOrNull { it.kw } ?: 0f))
        fun xSoc(v: Float) = padL + w * (v / 100f).coerceIn(0f, 1f)
        val socs = if (soc) spreadSoc(shown) else null
        val xs = FloatArray(shown.size) { i -> socs?.let { xSoc(it[i]) } ?: (padL + w * ((shown[i].t - t0).toFloat() / (tEnd - t0)).coerceIn(0f, 1f)) }
        fun y(kw: Float) = padT + h - h * (kw / kmax).coerceIn(0f, 1f)
        val bottom = padT + h

        if (!mini) {
            // Grid and power scale
            grid.color = gridCol
            label.textAlign = Paint.Align.RIGHT
            val st = step(kmax)
            var v = 0f
            while (v <= kmax + 0.01f) {
                val yy = y(v)
                canvas.drawLine(padL, yy, padL + w, yy, grid)
                canvas.drawText(if (st < 1f) String.format(Locale.getDefault(), "%.1f", v) else Math.round(v).toString(), padL - 8 * d, yy + 5 * d, label)
                v += st
            }
            label.textAlign = Paint.Align.CENTER
            if (soc) {
                for (p in 0..100 step 10) canvas.drawText("$p %", xSoc(p.toFloat()), bottom + 22 * d, label)
                // The 10 → 80 % range, faintly
                if (s.kind == ChargeKind.DC) {
                    fill.shader = null; fill.color = (sub and 0x00FFFFFF) or (0x10 shl 24)
                    canvas.drawRect(xSoc(10f), padT, xSoc(80f), bottom, fill)
                    label.textAlign = Paint.Align.LEFT; label.textSize = 13 * sp
                    canvas.drawText(rangeLabel, xSoc(10f) + 6 * d, padT + 14 * d, label)
                    label.textSize = 15 * sp
                }
                // The limit
                limit?.takeIf { it in 40..99 }?.let { l ->
                    val lc = Themes.color(context, R.color.accent_heat)
                    line.color = lc; line.strokeWidth = 1.5f * d; line.pathEffect = dash
                    canvas.drawLine(xSoc(l.toFloat()), padT, xSoc(l.toFloat()), bottom, line)
                    line.pathEffect = null
                    label.color = lc; label.textAlign = Paint.Align.LEFT; label.textSize = 13 * sp
                    canvas.drawText(limitLabel(l), xSoc(l.toFloat()) + 6 * d, padT + 14 * d, label)
                    label.color = sub; label.textSize = 15 * sp
                }
            } else {
                // Times of day under the curve: 4 to 6 marks on round minutes
                val span = tEnd - t0
                val stepMin = listOf(5, 10, 15, 30, 60, 120, 180, 240, 360, 720).firstOrNull { span / 60_000f / it <= 6f } ?: 1440
                val fmt = android.text.format.DateFormat.getTimeFormat(context)
                var at = (s.start + t0) / (stepMin * 60_000L) * (stepMin * 60_000L) + stepMin * 60_000L
                var n = 0
                while (at - s.start <= tEnd && n++ < 12) {
                    val xx = padL + w * ((at - s.start - t0).toFloat() / span)
                    if (xx in padL + 20 * d..padL + w - 20 * d) canvas.drawText(fmt.format(java.util.Date(at)), xx, bottom + 22 * d, label)
                    at += stepMin * 60_000L
                }
            }
            label.textAlign = Paint.Align.LEFT
        }

        // The last charge at the same place, dashed grey
        compare?.takeIf { soc }?.points?.takeIf { it.size >= 2 }?.let { c ->
            path.reset()
            val cs = spreadSoc(c)
            c.forEachIndexed { i, p -> if (i == 0) path.moveTo(xSoc(cs[i]), y(p.kw)) else path.lineTo(xSoc(cs[i]), y(p.kw)) }
            line.color = (sub and 0x00FFFFFF) or (0xB0 shl 24); line.strokeWidth = 2 * d; line.pathEffect = dash
            canvas.drawPath(path, line)
            line.pathEffect = null
        }

        // The area under the whole curve, in one piece (the slept times included: no seam where they meet); the paint
        // opaque again, its colour's alpha would fade the gradient (the 10 → 80 % range left it faint)
        fill.color = 0xFFFFFFFF.toInt()
        fill.shader = LinearGradient(0f, padT, 0f, bottom, (col and 0x00FFFFFF) or (0x8C shl 24), (col and 0x00FFFFFF) or (0x05 shl 24), Shader.TileMode.CLAMP)
        area.reset()
        area.moveTo(xs[0], bottom)
        shown.forEachIndexed { i, p -> area.lineTo(xs[i], y(p.kw)) }
        area.lineTo(xs[shown.size - 1], bottom); area.close()
        canvas.drawPath(area, fill)
        fill.shader = null
        // The line: solid where measured, dashed straight across the times the screen slept
        var k = 0
        while (k < shown.size - 1) {
            var e = k + 1
            while (e < shown.size && !shown[e].gap) e++
            if (e - 1 > k) {
                path.reset()
                for (i in k until e) { val yy = y(shown[i].kw); if (i == k) path.moveTo(xs[i], yy) else path.lineTo(xs[i], yy) }
                line.color = col; line.strokeWidth = (if (mini) 2.5f else 3f) * d; line.pathEffect = null
                canvas.drawPath(path, line)
            }
            if (e < shown.size) {
                line.color = col; line.strokeWidth = 2 * d; line.pathEffect = dash
                canvas.drawLine(xs[e - 1], y(shown[e - 1].kw), xs[e], y(shown[e].kw), line)
                line.pathEffect = null
            }
            k = e
        }

        val last = shown.last()
        val lastX = xs[shown.size - 1]
        if (live) {
            // Where it is heading, dashed: the same place's last charge beyond the %, or flat to the expected end
            line.color = (col and 0x00FFFFFF) or (0x90 shl 24); line.strokeWidth = 2 * d; line.pathEffect = dash
            if (!mini) {
                if (soc) {
                    val ahead = compare?.points?.filter { it.soc > last.soc }
                    val target = (limit ?: 100).toFloat()
                    if (!ahead.isNullOrEmpty()) {
                        path.reset(); path.moveTo(lastX, y(last.kw))
                        // The comparison's shape, scaled to today's power
                        val ratio = compare?.points?.lastOrNull { it.soc <= last.soc }?.kw?.takeIf { it > 1f }?.let { last.kw / it } ?: 1f
                        ahead.filter { it.soc <= target }.forEach { path.lineTo(xSoc(it.soc), y(it.kw * ratio)) }
                        canvas.drawPath(path, line)
                    } else if (target > last.soc + 1f) {
                        // A fast charge slows down towards its limit, a slow one keeps its power
                        canvas.drawLine(lastX, y(last.kw), xSoc(target), y(last.kw * if (s.kind == ChargeKind.DC) 0.45f else 1f), line)
                    }
                } else if (end != null) canvas.drawLine(lastX, y(last.kw), padL + w, y(last.kw), line)
            }
            line.pathEffect = null
            // The newest point pulses
            val phase = (android.os.SystemClock.uptimeMillis() % 1800L) / 1800f
            val r = (if (mini) 5f else 7f) * d
            dot.style = Paint.Style.FILL
            dot.color = (col and 0x00FFFFFF) or ((0xD8 * (1f - phase).coerceIn(0f, 1f)).toInt() shl 24)
            canvas.drawCircle(lastX, y(last.kw), r * (1f + 1.6f * phase), dot)
            dot.color = Themes.color(context, R.color.text_value)
            canvas.drawCircle(lastX, y(last.kw), r, dot)
            dot.style = Paint.Style.STROKE; dot.strokeWidth = r * 0.6f; dot.color = col
            canvas.drawCircle(lastX, y(last.kw), r, dot)
            if (isShown) postInvalidateDelayed(60)
        }
    }
}

/**
 * Each point's % for the curve by %: the car gives the % in steps (tenths, or whole % on some cars), so several points
 * share one; those are spread towards the next step by the energy that came in, otherwise the line would climb and
 * fall at every step. The newest step goes on by the energy, never as far as the next step.
 */
internal fun spreadSoc(p: List<ChargePoint>): FloatArray {
    val out = FloatArray(p.size) { p[it].soc }
    if (p.size < 2) return out
    // The car's step: the smallest rise between two readings
    var unit = 1f
    for (i in 1 until p.size) { val r = p[i].soc - p[i - 1].soc; if (r > 0.01f && r < unit) unit = r }
    // kWh per % over the session (a 64 kWh battery's when too short to tell)
    val rise = p.last().soc - p.first().soc
    val perPct = if (rise >= 2f) ((p.last().kwh - p.first().kwh) / rise).takeIf { it > 0.05f } ?: .62f else .62f
    var i = 0
    while (i < p.size) {
        var j = i + 1
        while (j < p.size && p[j].soc == p[i].soc && !p[j].gap) j++
        if (j - i > 1) {
            val e0 = p[i].kwh
            val next = p.getOrNull(j)?.takeIf { !it.gap && it.soc > p[i].soc && it.kwh > e0 }
            for (k in i + 1 until j) out[k] = p[i].soc + if (next != null) (next.soc - p[i].soc) * ((p[k].kwh - e0) / (next.kwh - e0)).coerceIn(0f, 1f)
                else ((p[k].kwh - e0) / perPct).coerceIn(0f, unit * .9f)
        }
        i = j
    }
    return out
}
