package app.mg4dash.showroom

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The painted car (redesign, 26/11): drawn at [box] (view pixels, the render's whole frame), with its mirror image on
 * the floor in profile, and the floor's soft light under it. A new [config] keeps the last image until the new one
 * is painted, then fades to it.
 */
class CarImage(context: Context) : View(context) {
    /** Where the render's frame goes, in this view's pixels (the car may go beyond the view: it is cut). */
    val box = RectF()
    var reflection = false
    /** The floor's light: centre y and height, in view pixels (none if 0). */
    var floorY = 0f
    var floorH = 0f

    private var config: PaintShop.Config? = null
    private var scale = .5f
    private var image: Bitmap? = null
    private var previous: Bitmap? = null
    private var fadeStart = 0L
    private var scope: CoroutineScope? = null
    private var job: Job? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val reflPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val maskPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val floorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val light = app.mg4dash.ui.Themes.isLight(context)
    /** The car's outline faded inwards over a few pixels, so it does not look cut out (both themes, owner 05/12, #178). */
    var softEdge = true
    /** A soft light on the floor under the car, in this view's pixels (the home card's), drawn before the car. */
    var floorRect: RectF? = null
    /** The floor lights' colour (RGB): blue by default, the paint's own wherever the car is shown (04/12, 05/12). */
    var floorColor = 0x406EBE
    var onPainted: (() -> Unit)? = null
    /** Drawn over the settled car (never during its fade): the canvas, the car's picture and its config. */
    var overlay: ((Canvas, Bitmap, PaintShop.Config) -> Unit)? = null
    /** The car's picture is shown, settled (no fade running). */
    val settled: Boolean get() = image != null && previous == null && !fadeIn

    fun show(cfg: PaintShop.Config, widthPx: Int) {
        val sc = PaintShop.scaleFor(context, cfg.view, widthPx)
        if (cfg == config && sc == scale && image != null) return
        // Another view (profile / three-quarter): the old picture goes at once, never drawn at the new size (26/11)
        if (config != null && cfg.view != config?.view) { image = null; previous = null; fadeIn = true }
        config = cfg; scale = sc
        val ready = PaintShop.cached(cfg, sc)
        if (ready != null) { set(ready, fade = image != null); return }
        job?.cancel()
        job = scope?.launch {
            val b = try { PaintShop.render(context, cfg, sc) } catch (e: Exception) { android.util.Log.w("MG4L.Showroom", "paint: ${e.message}"); return@launch }
            if (config == cfg) set(b, fade = image != null)
        }
    }

    private var fadeIn = false

    private fun set(b: Bitmap, fade: Boolean) {
        previous = if (fade) image else null
        if (image != null) fadeIn = false
        image = b
        fadeStart = android.os.SystemClock.uptimeMillis()
        invalidate()
        onPainted?.invoke()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val cfg = config
        if (cfg != null && image == null) { config = null; show(cfg, box.width().toInt().coerceAtLeast(1)) }
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); scope?.cancel(); scope = null; job = null }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Light theme: no glow on the floor, only the wheels' contact shadow (owner, 05/12, #178)
        if (floorH > 0f && !light) {
            val cx = width / 2f; val rx = width * .46f
            floorPaint.shader = RadialGradient(0f, 0f, 1f, intArrayOf(0x4D000000 or floorColor, floorColor), null, Shader.TileMode.CLAMP)
            canvas.save(); canvas.translate(cx, floorY); canvas.scale(rx, floorH / 2)
            canvas.drawCircle(0f, 0f, 1f, floorPaint); canvas.restore()
        }
        if (!light) floorRect?.let { f ->
            floorPaint.shader = RadialGradient(0f, 0f, 1f, intArrayOf(0x57000000 or floorColor, floorColor), null, Shader.TileMode.CLAMP)
            canvas.save(); canvas.translate(f.centerX(), f.centerY()); canvas.scale(f.width() / 2, f.height() / 2)
            canvas.drawCircle(0f, 0f, 1f, floorPaint); canvas.restore()
        }
        val img = image ?: return
        val t = ((android.os.SystemClock.uptimeMillis() - fadeStart) / FADE_MS.toFloat()).coerceIn(0f, 1f)
        if (t >= 1f) fadeIn = false
        // Light theme: a soft grey contact shadow under each visible wheel, nothing else on the floor (owner, 05/12, #178:
        // the large oval and the paint's glow did not look natural)
        if (light) config?.let { wheelShadows(canvas, it.view) }
        previous?.let { if (t < 1f) drawCar(canvas, it, 1f - t) else previous = null }
        // The left windows going down in their doors, once the picture is settled
        val cfg = config
        val windows = cfg != null && previous == null && !fadeIn && (windowFront != null || windowRear != null)
        val q = cfg?.view == PaintShop.View.Q34
        val m = cfg?.let { PaintShop.meta(context).getValue(it.view) }
        if (windows && m != null) {
            // The car in its own layer, the open windows cut out of it: the cabin then the page seen through them
            val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
            drawCar(canvas, img, 1f)
            glass.cut(canvas, box, m.w, q, windowFront, windowRear)
            canvas.restoreToCount(layer)
        } else drawCar(canvas, img, if (previous != null || fadeIn) t else 1f)
        if (windows && m != null) glass.draw(canvas, box, m.w, m.h, q, windowFront, windowRear)
        // Drawn over the car once its picture is settled, as the windows (the home card's plug, #171)
        if (cfg != null && previous == null && !fadeIn) overlay?.invoke(canvas, img, cfg)
        if (previous != null || fadeIn) postInvalidateOnAnimation()
    }

    private fun drawCar(canvas: Canvas, b: Bitmap, alpha: Float) {
        if (reflection) {
            // Mirror below the ground line, fading out, like a showroom floor
            val ground = groundY ?: box.bottom
            val h = box.height()
            val layer = canvas.saveLayer(box.left, ground, box.right, ground + h * .4f, null)
            reflPaint.alpha = (alpha * 255 * .27f).toInt()
            val m = Matrix().apply { setScale(box.width() / b.width, -box.height() / b.height); postTranslate(box.left, 2 * ground - box.top) }
            canvas.drawBitmap(b, m, reflPaint)
            maskPaint.shader = LinearGradient(0f, ground, 0f, ground + h * .4f, intArrayOf(0xFF000000.toInt(), 0x00000000), floatArrayOf(.0f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRect(box.left, ground, box.right, ground + h * .4f, maskPaint)
            canvas.restoreToCount(layer)
        }
        paint.alpha = (alpha * 255).toInt()
        canvas.drawBitmap(if (softEdge) feathered(b) else b, null, box, paint)
    }

    private val glass by lazy { WindowGlass(context) }
    /** The left windows' opening (0 closed to 1 open), null when unknown: drawn on the car (Vehicle page). */
    var windowFront: Float? = null
    var windowRear: Float? = null

    /** Sets the left windows' opening; redraws only on a visible change. */
    fun showWindows(front: Float?, rear: Float?) {
        fun same(a: Float?, b: Float?) = (a == null && b == null) || (a != null && b != null && Math.abs(a - b) < .01f)
        if (same(front, windowFront) && same(rear, windowRear)) return
        windowFront = front; windowRear = rear; invalidate()
    }

    /** The ground line under the wheels, in view pixels. */
    var groundY: Float? = null

    private val feathers = java.util.WeakHashMap<Bitmap, Bitmap>()

    /**
     * The picture with its outline faded inwards: its alpha blurred, then steepened so the inside stays opaque and only
     * the last few pixels of the edge fade (about 4 px on the home card); the colours, the inside and the rims untouched.
     */
    private fun feathered(b: Bitmap): Bitmap = feathers[b] ?: try {
        val r = (b.width / FEATHER_DIV).coerceIn(1f, 6f)
        val out = b.copy(Bitmap.Config.ARGB_8888, true)
        val off = IntArray(2)
        val a = b.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter(r, BlurMaskFilter.Blur.NORMAL) }, off)
        val p = Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            // alpha' = 2 alpha − 130: about 0.5 on the old edge, opaque again a little inside
            colorFilter = ColorMatrixColorFilter(floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 2f, -130f))
        }
        Canvas(out).drawBitmap(a, off[0].toFloat(), off[1].toFloat(), p)
        a.recycle()
        out
    } catch (e: Exception) { b }.also { feathers[b] = it }

    /** The contact shadows: a dense soft spot under each visible wheel, where the render puts it (its anchors). */
    private fun wheelShadows(canvas: Canvas, view: PaintShop.View) {
        val m = PaintShop.meta(context)[view] ?: return
        val k = box.width() / m.w
        for (wheel in listOf("front", "rear")) {
            val a = m.anchors.optJSONObject(wheel) ?: continue
            val x = box.left + a.getJSONArray("c").getDouble(0).toFloat() * k
            val y = box.top + a.getJSONArray("ground").getDouble(1).toFloat() * k
            shadowPaint.shader = RadialGradient(0f, 0f, 1f, intArrayOf(0xA0000000.toInt(), 0), null, Shader.TileMode.CLAMP)
            canvas.save(); canvas.translate(x, y); canvas.scale(box.width() * .09f, box.height() * .028f)
            canvas.drawCircle(0f, 0f, 1f, shadowPaint); canvas.restore()
        }
    }

    private companion object {
        const val FADE_MS = 280L
        /** The outline's fade: the picture's width over this, in its pixels (4 px for the home card's 600). */
        const val FEATHER_DIV = 150f
    }
}
