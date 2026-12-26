package app.mg4dash.showroom

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Energy page's car (redesign, 26/11): a see-through render with the battery at its real place under the floor,
 * filling with the charge. Battery heating lights it orange; the cable plugged in lights the charge port at the rear
 * left and the current flows to the battery while it charges (or back out with V2L). Drawn in the render's own
 * pixels (1840 × 680), placed at [box].
 */
class EnergyCar(context: Context) : View(context) {
    val box = RectF()
    var body = 0
        set(v) { if (field != v) { field = v; scaleJob?.cancel(); scaleJob = null; ghost = null; sized = null; load() } }
    var soc = 0f
    /** Charge limit applied by the car (0: none shown): a handle on the battery, slid with a finger ([drag]). */
    var limit: Int
        get() = drag.limit ?: 0
        set(v) { if (limit != v) { drag.show(v.takeIf { it > 0 }, movable = true); invalidate() } }
    var plugged = false
    var charging = false
    var v2l = false
    var heat = false
    /** The limit's figure and what stands out of the battery: the page's text colour (white did not show in light). */
    private val ink = app.mg4dash.ui.Themes.color(context, app.mg4dash.R.color.text_value)

    private var ghost: Bitmap? = null
    private var sized: Bitmap? = null
    /** The near side's wheels, opaque, over the see-through car: the far wheels behind them no longer show (26/11). */
    private var wheels: Bitmap? = null
    private var wheelBox: RectF? = null
    var wheel: PaintShop.Wheel = PaintShop.Wheel.AERO17
    private var scope: CoroutineScope? = null
    private var scaleJob: kotlinx.coroutines.Job? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val img = Paint(Paint.FILTER_BITMAP_FLAG)
    private val heatBlur = BlurMaskFilter(18f, BlurMaskFilter.Blur.NORMAL)
    private val flowBlur = BlurMaskFilter(10f, BlurMaskFilter.Blur.NORMAL)
    private val dashIntervals = floatArrayOf(20f, 48f)
    private val heatPath = Path()
    private val boltPath = Path()
    private val cabPath = Path()
    private val innPath = Path()
    private var pathsBuilt = false
    private val dashEffects = arrayOfNulls<DashPathEffect>(68)
    private var battery = RectF(575f, 520f, 1365f, 574f)
    /** The battery in view pixels, along which the limit is slid. */
    private val cells = RectF()
    val drag = app.mg4dash.ui.LimitDrag(this) {
        val k = box.width() / 1840f
        cells.apply { set(box.left + battery.left * k, box.top + battery.top * k, box.left + battery.right * k, box.top + battery.bottom * k) }
    }
    private var port = floatArrayOf(1580f, 285f)

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)   // blurred glows
        val an = PaintShop.meta(context).getValue(PaintShop.View.SIDE).anchors
        an.optJSONArray("battery")?.let { b -> battery = RectF(b.getJSONArray(0).getDouble(0).toFloat(), b.getJSONArray(0).getDouble(1).toFloat(), b.getJSONArray(1).getDouble(0).toFloat(), b.getJSONArray(2).getDouble(1).toFloat()) }
        an.optJSONArray("port")?.let { q -> port = floatArrayOf(((q.getJSONArray(0).getDouble(0) + q.getJSONArray(1).getDouble(0)) / 2).toFloat(), ((q.getJSONArray(0).getDouble(1) + q.getJSONArray(1).getDouble(1)) / 2).toFloat()) }
    }

    /** Darken only the translucent shell on a light panel, leaving the battery and cable intact. */
    internal fun tintBody(color: Int) {
        img.colorFilter = android.graphics.LightingColorFilter(color, 0)
        invalidate()
    }

    /** The limit's figure, its size in the render's pixels, [k] being the scale it is drawn at. */
    internal fun labelSize(k: Float): Float = maxOf(29f, app.mg4dash.ui.MinText.PAGE_SP * resources.displayMetrics.scaledDensity / k)

    /** The battery's centre and top in view pixels. */
    fun batteryTop(): Pair<Float, Float> { val k = box.width() / 1840f; return (box.left + battery.centerX() * k) to (box.top + battery.top * k) }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); scope = CoroutineScope(SupervisorJob() + Dispatchers.Main); load() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); scope?.cancel(); scope = null; scaleJob = null }
    override fun onVisibilityAggregated(isVisible: Boolean) { super.onVisibilityAggregated(isVisible); if (!isVisible) drag.letGo() }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean = drag.touch(e)

    private fun load() {
        if (ghost != null) return
        val b = body
        val w = wheel
        val cached = getCache(b to w.id)
        if (cached != null) {
            ghost = cached.ghost
            sized = cached.sized
            wheels = cached.wheels
            wheelBox = PaintShop.meta(context).getValue(PaintShop.View.SIDE).wheels[w.id]
            invalidate()
            return
        }
        scope?.launch {
            val (g, wb) = withContext(Dispatchers.IO) {
                Patched.decode(context, "s${b}_ghost.webp") to
                    context.assets.open("showroom/s_wh_${w.id}.webp").use { BitmapFactory.decodeStream(it) }
            }
            if (b == body && w == wheel) {
                ghost = g
                sized = null
                wheels = wb
                wheelBox = PaintShop.meta(context).getValue(PaintShop.View.SIDE).wheels[w.id]
                if (g != null) putCache(b to w.id, CachedBitmaps(g, wb, null))
                invalidate()
            }
        }
    }

    private fun ensureSized(g: Bitmap, w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val cur = sized
        if (cur != null && cur.width == w && cur.height == h) return
        val key = body to wheel.id
        val cached = getCache(key)?.sized
        if (cached != null && cached.width == w && cached.height == h) {
            sized = cached
            return
        }
        if (scaleJob?.isActive == true) return
        val s = scope ?: return
        scaleJob = s.launch {
            val scaled = withContext(Dispatchers.Default) {
                try { Bitmap.createScaledBitmap(g, w, h, true) } catch (_: Throwable) { null }
            }
            if (scaled != null && ghost === g) {
                sized = scaled
                getCache(key)?.sized = scaled
                invalidate()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        ghost?.let { g ->
            val w = box.width().toInt(); val h = box.height().toInt()
            val s = sized
            if (s != null && s.width == w && s.height == h) {
                canvas.drawBitmap(s, box.left, box.top, img)
            } else {
                ensureSized(g, w, h)
                canvas.drawBitmap(g, null, box, img)
            }
        }
        val k = box.width() / 1840f
        if (k <= 0f) return
        canvas.save(); canvas.translate(box.left, box.top); canvas.scale(k, k)
        val x0 = battery.left; val x1 = battery.right; val y0 = battery.top; val y1 = battery.bottom; val w = x1 - x0; val h = y1 - y0
        val fill = (soc / 100f).coerceIn(0f, 1f)
        val stop = drag.held ?: limit; val lim = stop / 100f
        val col = if (v2l) HEAT else ENERGY
        val t = (android.os.SystemClock.uptimeMillis() % 1100L) / 1100f
        val pulse = .65f + .35f * kotlin.math.cos(t * 2 * Math.PI).toFloat()
        // The limit's handle: its middle, its half width, a dp. The battery leaves it some space
        val lx = (drag.x - box.left) / k; val half = drag.width / 2 / k; val dp = resources.displayMetrics.density / k
        canvas.save()
        if (stop > 0) (half + drag.space / k).let { canvas.clipOutRect(lx - it, y0 - 40, lx + it, y1 + 40) }
        if (heat) {
            glow.color = HEAT; glow.alpha = (140 * pulse).toInt(); glow.maskFilter = heatBlur
            canvas.drawRoundRect(x0 - 10, y0 - 10, x1 + 10, y1 + 10, 16f, 16f, glow)
        }
        p.style = Paint.Style.FILL; p.color = 0xDB05080D.toInt()
        canvas.drawRoundRect(x0 - 7, y0 - 7, x1 + 7, y1 + 7, 12f, 12f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = if (heat) 4f else 2.5f; p.color = if (heat) HEAT else 0x9996C3FF.toInt()
        canvas.drawRoundRect(x0 - 7, y0 - 7, x1 + 7, y1 + 7, 12f, 12f, p)
        p.style = Paint.Style.FILL
        val n = 20
        for (i in 0 until n) {
            val cx = x0 + i * w / n + 2.5f; val cw = w / n - 5f
            val f = ((fill - i.toFloat() / n) * n).coerceIn(0f, 1f)
            val over = lim > 0f && i.toFloat() / n >= lim - 1e-6f
            p.color = if (over) 0xFF141A24.toInt() else 0xFF1D2636.toInt()
            canvas.drawRoundRect(cx, y0, cx + cw, y1, 4f, 4f, p)
            if (f > 0f) { p.color = col; canvas.drawRoundRect(cx, y0, cx + cw * f, y1, 4f, 4f, p) }
        }
        flow(canvas, x0, y0, x1, y1, n, fill, lim, col)
        canvas.restore()
        if (stop > 0) {
            p.style = Paint.Style.FILL; p.color = ink
            canvas.drawRoundRect(lx - half, y0 - 9 * dp, lx + half, y1 + 4 * dp, half, half, p)
            // Never under the pages' smallest text, however small the car is drawn (it was 8 to 12 px high)
            p.textAlign = Paint.Align.CENTER
            p.textSize = labelSize(k)
            // Its figure alone: the page says what it is (the owner, 22/12). Under the battery's span, clear of the wheels
            val label = "$stop %"; val side = p.measureText(label) / 2
            canvas.drawText(label, lx.coerceIn(x0 + side, maxOf(x0 + side, x1 - side)), y1 + 22 + p.textSize * CAPS, p)
        }
        if (heat) {
            p.style = Paint.Style.STROKE; p.color = HEAT; p.strokeWidth = 4.5f; p.strokeCap = Paint.Cap.ROUND
            for (i in 0 until 7) {
                val hx = x0 + w * (i + .5f) / 7
                p.alpha = (255 * (.65f + .35f * kotlin.math.cos((t + i * .21f) * 2 * Math.PI).toFloat())).toInt()
                heatPath.reset()
                heatPath.moveTo(hx, y0 - 16)
                heatPath.rCubicTo(-13f, -13f, 13f, -22f, 0f, -36f)
                heatPath.rCubicTo(-13f, -14f, 13f, -22f, 0f, -36f)
                canvas.drawPath(heatPath, p)
            }
            p.alpha = 255
        }
        // Charge port at the rear left, the cable, and the way down to the battery
        val live = charging || v2l
        val pc = if (v2l) HEAT else if (charging) ENERGY else 0xFF8FB8FF.toInt()
        val px = port[0]; val py = port[1]
        p.style = Paint.Style.FILL; p.color = 0xCC05080D.toInt(); canvas.drawCircle(px, py, 17f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 3.5f; p.color = if (plugged) pc else 0x9996C3FF.toInt(); canvas.drawCircle(px, py, 17f, p)
        p.style = Paint.Style.FILL; p.color = if (plugged) pc else 0xBF96C3FF.toInt()
        val ym = (y0 + y1) / 2
        if (!pathsBuilt) {
            pathsBuilt = true
            boltPath.reset()
            boltPath.moveTo(px - 3, py - 10); boltPath.rLineTo(-6f, 11f); boltPath.rLineTo(6f, 0f); boltPath.rLineTo(-3f, 9f); boltPath.rLineTo(10f, -13f); boltPath.rLineTo(-6f, 0f); boltPath.rLineTo(4f, -7f); boltPath.close()
            cabPath.reset()
            cabPath.moveTo(px + 17, py); cabPath.rCubicTo(70f, 4f, 96f, 60f, 110f, 150f); cabPath.rCubicTo(14f, 90f, 40f, 150f, 130f, 196f)
            innPath.reset()
            innPath.moveTo(px, py + 17); innPath.lineTo(px, y0 - 60); innPath.quadTo(px, ym, px - 90, ym); innPath.lineTo(x1 + 9, ym)
        }
        canvas.drawPath(boltPath, p)
        if (plugged) {
            p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
            // A little thicker (27/11)
            p.color = 0xFF0A0E15.toInt(); p.strokeWidth = 22f; canvas.drawPath(cabPath, p)
            p.color = pc; p.alpha = if (live) 140 else 204; p.strokeWidth = 8f; canvas.drawPath(cabPath, p)
            p.alpha = 102; p.strokeWidth = 6f; canvas.drawPath(innPath, p); p.alpha = 255
            if (live) {
                val off = Math.round(t * 68f)
                val fwdIdx = ((off % 68) + 68) % 68
                val revIdx = ((-off % 68) + 68) % 68
                val fwd = dashEffects[fwdIdx] ?: DashPathEffect(dashIntervals, fwdIdx.toFloat()).also { dashEffects[fwdIdx] = it }
                val rev = dashEffects[revIdx] ?: DashPathEffect(dashIntervals, revIdx.toFloat()).also { dashEffects[revIdx] = it }
                p.pathEffect = if (v2l) rev else fwd
                p.strokeWidth = 11f; canvas.drawPath(cabPath, p)
                p.pathEffect = if (v2l) fwd else rev
                p.strokeWidth = 9f; canvas.drawPath(innPath, p)
                p.pathEffect = null
            }
        }
        canvas.restore()
        if ((heat || charging || v2l) && isAttachedToWindow && isShown) postInvalidateDelayed(33)
    }

    /**
     * Charging: cells come in one by one from the battery's right end, where the cable arrives, and slide to the first
     * empty cell (up to the limit). V2L: one by one the last full cell's energy slides out to the right (27/11).
     */
    private fun flow(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, n: Int, fill: Float, lim: Float, col: Int) {
        if (!charging && !v2l) return
        val cellW = (x1 - x0) / n
        val full = (fill * n + 1e-6f).toInt()
        val target = if (charging) full else full - 1
        if (target < 0 || target >= n || (charging && lim > 0f && target.toFloat() / n >= lim - 1e-6f)) return
        // One cell per run; a run is shorter when the way is short
        val cells = if (charging) n - 1 - target else n - 1 - target
        val runMs = (420L + 70L * cells).coerceAtMost(1500L)
        val ph = (android.os.SystemClock.uptimeMillis() % runMs) / runMs.toFloat()
        val e = ph * ph * (3 - 2 * ph)   // smooth start and stop
        val from = if (charging) x1 + cellW * .6f else x0 + target * cellW
        val to = if (charging) x0 + target * cellW else x1 + cellW * .6f
        val cx = from + (to - from) * e + 2.5f
        val a = when { ph < .15f -> ph / .15f; ph > .85f -> (1 - ph) / .15f; else -> 1f }
        p.style = Paint.Style.FILL; p.color = col
        glow.color = col; glow.alpha = (110 * a).toInt(); glow.maskFilter = flowBlur
        canvas.save(); canvas.clipRect(x0, y0 - 14, x1 + 7, y1 + 14)
        canvas.drawRoundRect(cx - 4, y0 - 4, cx + cellW - 1, y1 + 4, 6f, 6f, glow)
        p.alpha = (255 * a).toInt(); canvas.drawRoundRect(cx, y0, cx + cellW - 5f, y1, 4f, 4f, p); p.alpha = 255
        canvas.restore()
        // V2L: the cell leaving shows emptying
        if (v2l) { p.color = 0xFF1D2636.toInt(); p.alpha = (255 * e).toInt(); val tx = x0 + target * cellW + 2.5f; canvas.drawRoundRect(tx, y0, tx + cellW - 5f, y1, 4f, 4f, p); p.alpha = 255 }
    }

    private class CachedBitmaps(val ghost: Bitmap, val wheels: Bitmap?, @Volatile var sized: Bitmap?)

    private companion object {
        const val ENERGY = 0xFF00E676.toInt()
        const val HEAT = 0xFFFF9100.toInt()
        /** Height of the figures and capitals, of the text's size. */
        const val CAPS = .72f
        private const val MAX_CACHE = 2
        private val cache = object : LinkedHashMap<Pair<Int, String>, CachedBitmaps>(4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Int, String>, CachedBitmaps>?): Boolean = size > MAX_CACHE
        }
        private fun getCache(key: Pair<Int, String>): CachedBitmaps? = synchronized(cache) { cache[key] }
        private fun putCache(key: Pair<Int, String>, value: CachedBitmaps) = synchronized(cache) { cache[key] = value }
    }
}
