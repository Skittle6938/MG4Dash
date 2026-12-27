package app.mg4dash.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import app.mg4dash.R
import java.util.Locale

/** Stacked horizontal bar: energy breakdown (driving, climate, accessories). */
class StackedBar @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    data class Part(val value: Float, val color: Int)

    var parts: List<Part> = emptyList()
        set(v) { field = v; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val r = resources.displayMetrics.density * 6f
    private val gap = resources.displayMetrics.density * 3f
    private val off = app.mg4dash.ui.Themes.color(context, R.color.gauge_off)

    private val clip = Path()
    private var cachedWidth = -1
    private var cachedParts: List<Part>? = null
    private var cachedStarts = FloatArray(0)
    private var cachedWidths = FloatArray(0)
    private var cachedShaders = arrayOfNulls<LinearGradient>(0)
    private var cachedCount = 0

    private fun ensureCache(wView: Int) {
        if (wView == cachedWidth && parts == cachedParts) return
        cachedWidth = wView
        cachedParts = parts.toList()
        var total = 0.0
        var count = 0
        for (i in parts.indices) {
            val v = parts[i].value
            if (v > 0f) { total += v; count++ }
        }
        cachedCount = count
        if (total <= 0.0 || count == 0) return
        if (cachedStarts.size < count) {
            cachedStarts = FloatArray(count)
            cachedWidths = FloatArray(count)
            cachedShaders = arrayOfNulls(count)
        }
        val avail = wView - gap * (count - 1)
        val totalF = total.toFloat()
        var x = 0f
        var idx = 0
        for (i in parts.indices) {
            val p = parts[i]
            if (p.value <= 0f) continue
            val w = avail * p.value / totalF
            cachedStarts[idx] = x
            cachedWidths[idx] = w
            cachedShaders[idx] = LinearGradient(x, 0f, x + w, 0f, intArrayOf((p.color and 0x00FFFFFF) or (150 shl 24), p.color), null, Shader.TileMode.CLAMP)
            x += w + gap
            idx++
        }
    }

    /**
     * Power bar style (issue #29): thin rounded rail centred in the view, one gradient
     * part per item, separated by a thin gap.
     */
    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val barH = minOf(14 * d, height.toFloat())
        val top = (height - barH) / 2f
        rect.set(0f, top, width.toFloat(), top + barH)
        paint.shader = null; paint.color = off
        canvas.drawRoundRect(rect, barH / 2, barH / 2, paint)
        ensureCache(width)
        if (cachedCount == 0) return
        canvas.save()
        clip.reset(); clip.addRoundRect(rect, barH / 2, barH / 2, Path.Direction.CW); canvas.clipPath(clip)
        for (i in 0 until cachedCount) {
            val x = cachedStarts[i]
            val w = cachedWidths[i]
            paint.shader = cachedShaders[i]
            canvas.drawRect(x, top, x + w, top + barH, paint)
        }
        canvas.restore(); paint.shader = null
    }
}

/** Breakdown ring, starting at the top; [center]: text in the middle. */
class RingChart @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var parts: List<Pair<Float, Int>> = emptyList()
    private var center = ""
    private val d = resources.displayMetrics.density
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 16f * d; strokeCap = Paint.Cap.BUTT }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = app.mg4dash.ui.Themes.color(context, R.color.text_value); textSize = 17f * d; textAlign = Paint.Align.CENTER
    }
    /** The centre's text size (sp); the Energy page's is bigger (04/12). */
    var textSp = 17f
        set(v) { field = v; text.textSize = v * d; invalidate() }
    private val box = RectF()

    fun show(values: List<Pair<Float, Int>>, label: String) {
        if (values == parts && label == center) return
        parts = values; center = label; invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val all = parts.sumOf { it.first.toDouble() }.toFloat()
        val r = minOf(width, height) / 2f - ring.strokeWidth / 2f
        box.set(width / 2f - r, height / 2f - r, width / 2f + r, height / 2f + r)
        if (all <= 0f) {
            ring.color = app.mg4dash.ui.Themes.color(context, R.color.gauge_off)
            canvas.drawArc(box, 0f, 360f, false, ring)
            return
        }
        var start = -90f
        parts.forEach { (v, c) ->
            val sweep = v / all * 360f
            ring.color = c
            canvas.drawArc(box, start, sweep, false, ring)
            start += sweep
        }
        canvas.drawText(center, width / 2f, height / 2f - (text.ascent() + text.descent()) / 2f, text)
    }
}

/** Consumption curve (kWh/100 km) with a gradient area and average line. */
/**
 * Smoothed curve (#44): each point = average of itself and up to 2 neighbours on each side (5 points; 3 was too jagged
 * once placed by km). The window stays centred, so it narrows towards the ends (5, 3, then 1): the last point is the
 * real latest value instead of the average of the last 3, which lagged behind the present.
 */
fun List<Float>.smoothed(): List<Float> = indices.map { i ->
    val r = minOf(2, i, lastIndex - i)
    subList(i - r, i + r + 1).average().toFloat()
}

private const val MAX_POINTS = 50

/** Curve slope at each point: zero at peaks and troughs, so as never to overshoot neighbouring points. */
fun curveSlopes(x: FloatArray, y: FloatArray): FloatArray {
    val n = x.size
    val d = FloatArray(n - 1) { i -> (y[i + 1] - y[i]) / (x[i + 1] - x[i]).coerceAtLeast(0.001f) }
    return FloatArray(n) { i ->
        when {
            i == 0 -> d[0]
            i == n - 1 -> d[n - 2]
            d[i - 1] * d[i] <= 0f -> 0f
            else -> {
                val h0 = x[i] - x[i - 1]; val h1 = x[i + 1] - x[i]
                val w1 = 2 * h1 + h0; val w2 = h1 + 2 * h0
                (w1 + w2) / (w1 / d[i - 1] + w2 / d[i])
            }
        }
    }
}

/**
 * At most [max] points, in order: each is the average of an equal slice of the list. A long period
 * (12 months) stays readable and draws quickly; below [max] points, nothing changes.
 */
fun List<Float>.atMost(max: Int): List<Float> =
    if (size <= max) this else List(max) { i -> subList(i * size / max, (i + 1) * size / max).average().toFloat() }

class LineChart @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var values: List<Float> = emptyList()
        set(v) { field = v.atMost(MAX_POINTS); positions = null; layers = null; average = v.average().toFloat(); invalidate() }
    /** Position of each point across the width (0..1), if the curve follows time; otherwise regular points. */
    private var positions: List<Float>? = null
    /** Average of all values received, not of the points kept (rounded slices, not all equal). */
    private var average = 0f
    /** The average's value, as drawn by the dashed line. */
    val averageValue: Float get() = average
    /** Bubble with the average's value at the end of the dashed line; off when the value is shown elsewhere (#44). */
    var averageBubble = true
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Colour of the dashed average line; null: the theme's button colour (#44). */
    var averageColor: Int? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Colour of a dot on the curve's last point (the last km, #44); null: no dot. */
    var lastDotColor: Int? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Height of that dot (the last km's value); null: the curve's last point. */
    var lastDotValue: Float? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Text shown without a curve: 1 point per km, or per trip over 12 months (#44). */
    var emptyText: Int = app.mg4dash.R.string.chart_empty
        set(v) { if (field != v) { field = v; invalidate() } }

    /** Horizontal scale: text under the start and end of the curve ("3 weeks ago", "now"). */
    var startLabel: String? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    var endLabel: String? = null
        set(v) { if (field != v) { field = v; invalidate() } }

    /** Curve placed over time: (position 0..1, value); [mean]: average of all original values. */
    fun showTimeline(points: List<Pair<Float, Float>>, mean: Float) {
        values = points.map { it.second }
        positions = points.map { it.first }
        average = mean
        invalidate()
    }

    /**
     * Stacked layer of a curve: its colour and its value at each point; [plain]: no band of its own, only its top line
     * (the total), under the lines of the layers below where they meet (#44).
     */
    class Layer(val color: Int, val values: List<Float>, val plain: Boolean = false)
    private var layers: List<Layer>? = null

    /** Possible tops of the scale, in order: the first that fits, higher values are cut at the last one (#44). */
    var scaleTops: List<Float>? = null

    /** Overlaid and added curves: the last layer gives the total; [points]: positions 0..1, or regular. */
    fun showLayers(points: List<Float>?, stack: List<Layer>, mean: Float) {
        val n = stack.first().values.size
        values = List(n) { i -> stack.sumOf { it.values[i].toDouble() }.toFloat() }
        positions = points
        layers = stack.filter { l -> l.values.any { it > 0.01f } }
        average = mean
        invalidate()
    }

    private val d = resources.displayMetrics.density
    private val energyColor = app.mg4dash.ui.Themes.energy(context)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.5f * d; strokeJoin = Paint.Join.ROUND
        color = energyColor
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = Paint().apply { color = app.mg4dash.ui.Themes.color(context, R.color.panel_border); strokeWidth = 1f }
    private val avgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f * d
        color = app.mg4dash.ui.Themes.color(context, R.color.accent_action)   // theme's button colour
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(6 * d, 6 * d), 0f)
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = app.mg4dash.ui.Themes.color(context, R.color.text_title); textSize = 14f * d
    }
    /** The scale's text size (sp); the Energy page's is bigger (04/12). */
    var labelSp = 14f
        set(v) { field = v; label.textSize = v * d; empty.textSize = maxOf(17f, v) * d; invalidate() }
    private val empty = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = app.mg4dash.ui.Themes.color(context, R.color.text_sub); textSize = 17f * d; textAlign = Paint.Align.CENTER
    }
    private val avgPath = Path()
    private val mainPath = Path()
    private val areaPath = Path()
    private val bandPath = Path()
    private val upperPath = Path()
    private val scaleBuf = FloatArray(3)
    private var shaderTop = Float.NaN
    private var shaderBottom = Float.NaN
    private var singleFillShader: LinearGradient? = null
    private val layerFillShaders = HashMap<Int, LinearGradient>()

    private fun ensureShaderBounds(top: Float, bottom: Float) {
        if (top == shaderTop && bottom == shaderBottom) return
        shaderTop = top
        shaderBottom = bottom
        singleFillShader = null
        layerFillShaders.clear()
    }

    /** Top to bottom: colour veil between two cumulative curves, then each item's thin curve. */
    private fun drawLayers(canvas: Canvas, stack: List<Layer>, x: FloatArray, top: Float, bottom: Float, y: (Float) -> Float) {
        val tops = ArrayList<FloatArray>(stack.size)
        val sum = FloatArray(x.size)
        stack.forEach { l -> for (i in sum.indices) sum[i] += l.values[i]; tops.add(sum.copyOf()) }
        val floor = FloatArray(x.size) { y(0f).coerceAtMost(bottom) }
        val xRev = x.reversedArray()
        for (k in stack.indices.reversed()) {
            val upper = FloatArray(x.size) { y(tops[k][it]) }
            val lower = if (k == 0) floor else FloatArray(x.size) { y(tops[k - 1][it]) }
            fillCurvePath(bandPath, x, upper)
            bandPath.lineTo(x.last(), lower.last())
            addCurve(bandPath, xRev, lower.reversedArray())
            bandPath.close()
            if (!stack[k].plain) {
                val rgb = stack[k].color and 0xFFFFFF
                fill.shader = layerFillShaders.getOrPut(rgb) {
                    LinearGradient(0f, top, 0f, bottom, 0x50000000 or rgb, 0x10000000 or rgb, Shader.TileMode.CLAMP)
                }
                canvas.drawPath(bandPath, fill)
            }
            line.color = stack[k].color
            fillCurvePath(upperPath, x, upper)
            canvas.drawPath(upperPath, line)
        }
    }

    /** Rounded curve through each point, without overshooting its neighbours (monotone cubic interpolation). */
    private fun fillCurvePath(out: Path, x: FloatArray, y: FloatArray) {
        out.reset()
        out.moveTo(x[0], y[0])
        addCurve(out, x, y)
    }

    private fun addCurve(path: Path, x: FloatArray, y: FloatArray) {
        // Curve run right to left (bottom of a band): same slopes as the forward way
        val back = x.size > 1 && x[1] < x[0]
        val slopes = if (back) curveSlopes(x.reversedArray(), y.reversedArray()).reversedArray() else curveSlopes(x, y)
        for (i in 0 until x.size - 1) {
            val h = (x[i + 1] - x[i]) / 3f
            path.cubicTo(x[i] + h, y[i] + slopes[i] * h, x[i + 1] - h, y[i + 1] - slopes[i + 1] * h, x[i + 1], y[i + 1])
        }
    }

    override fun onDraw(canvas: Canvas) {
        // Curve across the full width, the scale is written on top (#44)
        val axisH = if (startLabel != null || endLabel != null) label.textSize + 6 * d else 0f
        val left = 0f; val top = 6 * d; val bottom = height - 6 * d - axisH; val right = width.toFloat()
        if (values.size < 2) {
            canvas.drawText(context.getString(emptyText), width / 2f, height / 2f, empty)
            return
        }
        ensureShaderBounds(top, bottom)
        // Stacked: the scale starts from zero, otherwise the bottom of the layers would be cut
        val peak = values.maxOrNull()!!
        val hi = scaleTops?.let { tops -> tops.firstOrNull { peak <= it } ?: tops.last() } ?: (peak + 2f)
        val lo = if (layers != null) 0f else (values.minOrNull()!! - 2f).coerceIn(0f, hi - 2f)
        fun y(v: Float) = bottom - (v.coerceAtMost(hi) - lo) / (hi - lo) * (bottom - top)
        scaleBuf[0] = lo; scaleBuf[1] = (lo + hi) / 2f; scaleBuf[2] = hi
        for (i in 0 until 3) canvas.drawLine(left, y(scaleBuf[i]), right, y(scaleBuf[i]), grid)
        val xs = positions
        val n = values.size
        val xPts = FloatArray(n) { i -> left + (xs?.get(i) ?: (i.toFloat() / (n - 1))) * (right - left) }
        val first = xPts[0]
        val last = xPts[n - 1]
        val stack = layers
        if (stack != null) {
            drawLayers(canvas, stack, xPts, top, bottom, ::y)
        } else {
            val yPts = FloatArray(n) { i -> y(values[i]) }
            fillCurvePath(mainPath, xPts, yPts)
            areaPath.set(mainPath); areaPath.lineTo(last, bottom); areaPath.lineTo(first, bottom); areaPath.close()
            line.color = energyColor
            val rgb = energyColor and 0xFFFFFF
            fill.shader = singleFillShader ?: LinearGradient(0f, top, 0f, bottom, 0x55000000 or rgb, rgb, Shader.TileMode.CLAMP).also { singleFillShader = it }
            canvas.drawPath(areaPath, fill)
            canvas.drawPath(mainPath, line)
        }
        // Horizontal scale: start on the left, end on the right
        if (axisH > 0f) {
            val ty = height - 4 * d
            startLabel?.let { label.textAlign = Paint.Align.LEFT; canvas.drawText(it, left, ty, label) }
            endLabel?.let { label.textAlign = Paint.Align.RIGHT; canvas.drawText(it, right, ty, label) }
            label.textAlign = Paint.Align.LEFT
        }
        // Scale values above their line, on the curve
        // A short chart (bigger texts, 04/12): its middle value left out, the three would overlap
        val crowded = bottom - top < label.textSize * 6
        for (i in 0 until 3) {
            if (crowded && i == 1) continue
            val v = scaleBuf[i]
            val ty = if (i == 2) y(v) + label.textSize + 2 * d else y(v) - 4 * d
            canvas.drawText(String.format(Locale.getDefault(), "%.0f", v), 2 * d, ty, label)
        }
        // Average: drawn as a path (drawLine ignores dashes in hardware rendering, #44),
        // with a label of its value at the right end
        val avg = average
        val ay = y(avg)
        averageColor?.let { avgPaint.color = it }
        avgPath.reset(); avgPath.moveTo(left, ay); avgPath.lineTo(right, ay)
        canvas.drawPath(avgPath, avgPaint)
        // Last km: a dot on the curve's right end, inside the view
        lastDotColor?.let { col ->
            dot.color = col
            canvas.drawCircle(last - 5 * d, y(lastDotValue ?: values.last()), 5 * d, dot)
        }
        if (!averageBubble) return
        val txt = String.format(Locale.getDefault(), "%.1f", avg)
        val tw = avgText.measureText(txt)
        val padH = 7 * d; val h = avgText.textSize + 6 * d
        val bx1 = right - 2 * d; val bx0 = bx1 - tw - 2 * padH
        // Above the line, or below if it touches the top of the chart
        val above = ay - h - 4 * d >= top
        val by0 = if (above) ay - h - 4 * d else ay + 4 * d
        bubble.set(bx0, by0, bx1, by0 + h)
        canvas.drawRoundRect(bubble, h / 2, h / 2, avgFill)
        canvas.drawText(txt, (bx0 + bx1) / 2, by0 + h / 2 - (avgText.descent() + avgText.ascent()) / 2, avgText)
    }

    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bubble = android.graphics.RectF()
    private val avgFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = app.mg4dash.ui.Themes.color(context, R.color.accent_action) }
    private val avgText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = app.mg4dash.ui.Themes.color(context, R.color.on_action); textSize = 22f * d; textAlign = Paint.Align.CENTER
        typeface = app.mg4dash.ui.Fonts.medium
    }
}

/**
 * Instantaneous power, zero offset to the left: on the left regeneration (green, up to [maxRegenKw]),
 * on the right power drawn from the battery (button colour, up to [maxDrawKw]).
 */
/**
 * Two-way power bar: the 0 in the centre (offset according to the ranges), consumption goes
 * right as a gradient (cyan → blue → orange), regeneration left in green. The end at
 * 0 is straight, the outer end rounded with a dot. A marker keeps the peak of the last 10
 * seconds then falls gently; the value animates.
 */
class PowerBar @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    /** Tick size (sp); larger in the "power" energy card (#29). */
    var labelSp = 12f
    /** The scale's figures under the bar (−50, 0, +140); off on the car card (#178), the bar then centred in its height. */
    var showScale = true
    var kw: Float = 0f
        set(v) {
            if (v == field) return   // same value at each home refresh: nothing to redraw
            field = v
            if (v > maxDrawKw) { maxDrawKw = Math.ceil(v / 50.0).toFloat() * 50f; onScale?.invoke(maxDrawKw) }
            if (-v > maxRegenKw) { maxRegenKw = Math.ceil(-v / 25.0).toFloat() * 25f }
            val now = System.currentTimeMillis()
            if (v >= peak || now - peakAt > PEAK_HOLD_MS && v > 0f) { if (v >= peak) { peak = v; peakAt = now } }
            if (v <= -peakRegen || now - peakRegenAt > PEAK_HOLD_MS && v < 0f) { if (-v >= peakRegen) { peakRegen = -v; peakRegenAt = now } }
            postInvalidateOnAnimation()
        }
    var maxRegenKw = 50f
    var maxDrawKw = 140f
    /** Model's continuous and maximum power (MG4 manual): orange above continuous, red towards max (#16). */
    var continuousKw = 54f
    var peakKw = 125f
    /** Called when the scale widens (measured power above the expected maximum). */
    var onScale: ((Float) -> Unit)? = null

    companion object {
        private const val PEAK_HOLD_MS = 10_000L; private const val DECAY_KW_PER_S = 8f
        const val XPOWER_PEAK_KW = 320f
        /** Above 350 hp measured, only an XPower (435 hp) is possible: the car does not give its version. */
        const val XPOWER_DETECT_KW = 257f
        /** Model's maximum power (reference for the animation's 80 %). */
        fun peakFor(batteryModel: Int, xpower: Boolean) = when { xpower -> XPOWER_PEAK_KW; batteryModel == 51 -> 125f; else -> 150f }
        fun continuousFor(batteryModel: Int, xpower: Boolean) = if (!xpower && batteryModel == 51) 54f else 68f
        /** Colour of a draw of [kw]: blue up to continuous power, orange beyond, red from 80 % of the maximum. */
        fun drawColor(c: Context, kw: Float, continuousKw: Float, peakKw: Float): Int = app.mg4dash.ui.Themes.color(c,
            when { kw >= peakKw * 0.8f -> R.color.accent_danger; kw > continuousKw -> R.color.accent_heat; else -> R.color.accent_action })
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()
    private val d = resources.displayMetrics.density
    private val off = app.mg4dash.ui.Themes.color(context, R.color.gauge_off)
    private val regen = app.mg4dash.ui.Themes.color(context, R.color.accent_energy)
    private val cold = app.mg4dash.ui.Themes.color(context, R.color.accent_cold)
    private val actionCol = app.mg4dash.ui.Themes.color(context, R.color.accent_action)
    private val heatCol = app.mg4dash.ui.Themes.color(context, R.color.accent_heat)
    private val dangerCol = app.mg4dash.ui.Themes.color(context, R.color.accent_danger)
    private val tick = app.mg4dash.ui.Themes.color(context, R.color.text_sub)
    private val shaderMatrix = android.graphics.Matrix()
    private val shaderAction = LinearGradient(0f, 0f, 1f, 0f, intArrayOf(cold, actionCol), null, Shader.TileMode.CLAMP)
    private val shaderHeat = LinearGradient(0f, 0f, 1f, 0f, intArrayOf(cold, heatCol), null, Shader.TileMode.CLAMP)
    private val shaderDanger = LinearGradient(0f, 0f, 1f, 0f, intArrayOf(cold, dangerCol), null, Shader.TileMode.CLAMP)
    private var regenShader: LinearGradient? = null
    private var regenZero = Float.NaN
    private var regenX0 = Float.NaN
    private val radiiRight = FloatArray(8)
    private val radiiLeft = FloatArray(8)
    private var lastRadius = Float.NaN

    private var shown = 0f          // displayed value (animated towards kw)
    private var first = true
    private var lastFrame = 0L
    private var peak = 0f; private var peakAt = 0L
    private var peakRegen = 0f; private var peakRegenAt = 0L

    private fun drawColorFor(kw: Float): Int = when {
        kw >= peakKw * 0.8f -> dangerCol
        kw > continuousKw -> heatCol
        else -> actionCol
    }

    private fun drawShaderFor(kw: Float): LinearGradient = when {
        kw >= peakKw * 0.8f -> shaderDanger
        kw > continuousKw -> shaderHeat
        else -> shaderAction
    }

    /** Full bar on one side: straight end at 0, rounded outer end. */
    private fun fill(left: Float, top: Float, right: Float, bottom: Float, roundRight: Boolean) {
        val r = (bottom - top) / 2f
        if (r != lastRadius) {
            lastRadius = r
            radiiRight[2] = r; radiiRight[3] = r; radiiRight[4] = r; radiiRight[5] = r
            radiiLeft[0] = r; radiiLeft[1] = r; radiiLeft[6] = r; radiiLeft[7] = r
        }
        val radii = if (roundRight) radiiRight else radiiLeft
        path.reset(); rect.set(left, top, right, bottom); path.addRoundRect(rect, radii, Path.Direction.CW)
    }

    /**
     * Model's reference powers (MG4 manual, net battery power): 51 kWh 54 kW continuous /
     * 125 kW max, others 68 / 150 (#16), XPower 320 kW (435 hp); scale with a margin for losses.
     */
    fun configureFor(batteryModel: Int, xpower: Boolean) {
        continuousKw = continuousFor(batteryModel, xpower)
        peakKw = peakFor(batteryModel, xpower)
        maxDrawKw = when { xpower -> 350f; batteryModel == 77 -> 200f; batteryModel == 64 -> 170f; else -> 140f }
    }

    /** X position of a power on the bar (view coordinates), same calculation as onDraw: for PowerFx. */
    fun xAt(v: Float): Float {
        val h = height.toFloat()
        val barH = (if (h >= 26 * d) h * 0.42f else h * 0.6f).coerceAtMost(14 * d)
        val x0 = barH; val x1 = width - barH
        val zero = x0 + (x1 - x0) * maxRegenKw / (maxRegenKw + maxDrawKw)
        return if (v >= 0f) zero + (x1 - zero) * (v / maxDrawKw).coerceIn(0f, 1f) else zero - (zero - x0) * (-v / maxRegenKw).coerceIn(0f, 1f)
    }

    /** Height of the bar's middle (view coordinates). */
    fun barCenterY(): Float {
        val h = height.toFloat()
        val labels = showScale && h >= 26 * d
        val barH = (if (labels) h * 0.42f else h * 0.6f).coerceAtMost(14 * d)
        return (if (labels) 4 * d else (h - barH) / 2f) + barH / 2f
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val now = System.currentTimeMillis()
        val dt = if (lastFrame == 0L) 0f else ((now - lastFrame) / 1000f).coerceAtMost(0.1f)
        lastFrame = now
        // Gentle animation of the value, and slow fall of the peaks after 10 s
        if (first) { shown = kw; first = false }   // first display: directly the value
        shown += (kw - shown) * (1f - Math.exp(-dt * 10.0).toFloat())
        if (now - peakAt > PEAK_HOLD_MS) peak = maxOf(kw.coerceAtLeast(0f), peak - DECAY_KW_PER_S * dt)
        if (now - peakRegenAt > PEAK_HOLD_MS) peakRegen = maxOf((-kw).coerceAtLeast(0f), peakRegen - DECAY_KW_PER_S * dt)

        val labels = showScale && h >= 26 * d
        val barH = (if (labels) h * 0.42f else h * 0.6f).coerceAtMost(14 * d)
        val top = if (labels) 4 * d else (h - barH) / 2f
        val bottom = top + barH
        val pad = barH                       // room for the dot at the ends
        val x0 = pad; val x1 = w - pad
        val zero = x0 + (x1 - x0) * maxRegenKw / (maxRegenKw + maxDrawKw)
        fun xFor(v: Float) = if (v >= 0f) zero + (x1 - zero) * (v / maxDrawKw).coerceIn(0f, 1f)
            else zero - (zero - x0) * (-v / maxRegenKw).coerceIn(0f, 1f)

        paint.shader = null
        paint.color = off
        rect.set(x0, top, x1, bottom); canvas.drawRoundRect(rect, barH / 2f, barH / 2f, paint)

        val end = xFor(shown)
        if (shown > 0.05f) {
            // Blue up to continuous power, orange beyond, red from 80 % of the maximum
            val drawRight = maxOf(end, zero + barH)
            val sh = drawShaderFor(shown)
            shaderMatrix.setScale((drawRight - zero).coerceAtLeast(1f), 1f)
            shaderMatrix.postTranslate(zero, 0f)
            sh.setLocalMatrix(shaderMatrix)
            paint.shader = sh
            fill(zero, top, drawRight, bottom, roundRight = true); canvas.drawPath(path, paint)
        } else if (shown < -0.05f) {
            if (regenShader == null || regenZero != zero || regenX0 != x0) {
                regenZero = zero; regenX0 = x0
                regenShader = LinearGradient(zero, 0f, x0, 0f, intArrayOf(0x66000000 or (regen and 0xFFFFFF), regen), null, Shader.TileMode.CLAMP)
            }
            paint.shader = regenShader
            fill(minOf(end, zero - barH), top, zero, bottom, roundRight = false); canvas.drawPath(path, paint)
        }
        paint.shader = null

        // Dot at the end, with a halo
        if (kotlin.math.abs(shown) > 0.05f) {
            val col = if (shown > 0f) drawColorFor(shown) else regen
            val cy = (top + bottom) / 2f
            paint.color = col; paint.alpha = 70; canvas.drawCircle(end, cy, barH * 0.95f, paint)
            paint.alpha = 255; paint.color = 0xFFFFFFFF.toInt(); canvas.drawCircle(end, cy, barH * 0.42f, paint)
        }

        // Peaks of the last 10 seconds: small line above the bar
        paint.color = tick
        if (peak > 1f && peak > shown + 1f) { val px = xFor(peak); canvas.drawRect(px - d, top - 3 * d, px + d, bottom + 3 * d, paint) }
        if (peakRegen > 1f && -peakRegen < shown - 1f) {
            val px = xFor(-peakRegen); paint.color = regen; canvas.drawRect(px - d, top - 3 * d, px + d, bottom + 3 * d, paint)
        }

        // Discreet markers: continuous power and 80 % of the maximum
        paint.color = tick; paint.alpha = 110
        if (continuousKw < maxDrawKw) { val px = xFor(continuousKw); canvas.drawRect(px - d * 0.6f, top, px + d * 0.6f, bottom, paint) }
        val highMark = peakKw * 0.8f
        if (highMark < maxDrawKw) { val px = xFor(highMark); canvas.drawRect(px - d * 0.6f, top, px + d * 0.6f, bottom, paint) }
        paint.alpha = 255

        // 0 marker and ticks
        paint.color = tick
        canvas.drawRect(zero - d, top - 4 * d, zero + d, bottom + 4 * d, paint)
        if (labels) {
            text.color = tick; text.textSize = labelSp * resources.displayMetrics.scaledDensity
            val ty = h - 1 * d
            text.textAlign = Paint.Align.LEFT; canvas.drawText("−${maxRegenKw.toInt()}", x0, ty, text)
            text.textAlign = Paint.Align.CENTER; canvas.drawText("0", zero, ty, text)
            text.textAlign = Paint.Align.RIGHT; canvas.drawText("+${maxDrawKw.toInt()}", x1, ty, text)
        }

        // While the value moves or a peak falls, redraw
        // Redraw only if it moves by at least half a pixel: when stopped, small power
        // variations (0.1 to 0.3 kW) restarted the animation endlessly, at 30 frames per second
        // (peaks held for 10 s: no animation during the hold, a single redraw when the fall starts)
        // Each peak falls towards its side's value (0 when power is on the other side)
        val peakUp = kotlin.math.abs(xFor(peak) - xFor(kw.coerceAtLeast(0f))) > 0.5f
        val regenUp = kotlin.math.abs(xFor(-peakRegen) - xFor(kw.coerceAtMost(0f))) > 0.5f
        val decaying = (peakUp && now - peakAt > PEAK_HOLD_MS) || (regenUp && now - peakRegenAt > PEAK_HOLD_MS)
        if (kotlin.math.abs(xFor(kw) - xFor(shown)) > 0.5f || decaying) postInvalidateOnAnimation()
        else {
            shown = kw; lastFrame = 0L
            val holdPeak = if (peakUp) PEAK_HOLD_MS - (now - peakAt) else Long.MAX_VALUE
            val holdRegen = if (regenUp) PEAK_HOLD_MS - (now - peakRegenAt) else Long.MAX_VALUE
            val holdLeft = minOf(holdPeak, holdRegen)
            if (holdLeft != Long.MAX_VALUE) postInvalidateDelayed(holdLeft.coerceAtLeast(16L))
        }
    }
}
