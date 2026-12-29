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
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The painted car (redesign, 26/11): drawn at [box] (view pixels, the render's whole frame), on its floor ([CarFloor]:
 * a light sheet, a hint of the paint and one shadow, in the render's perspective), with its mirror image in profile. A new [config] keeps the last image until the new one
 * is painted, then fades to it.
 */
class CarImage(context: Context) : View(context) {
    /** Where the render's frame goes, in this view's pixels (the car may go beyond the view: it is cut). */
    val box = RectF()
    var reflection = false
    /** The floor under the car ([CarFloor]); off for the small pictures. */
    var floor = true

    private var config: PaintShop.Config? = null
    private var scale = .5f
    private var image: Bitmap? = null
    private var previous: Bitmap? = null
    private var fadeStart = 0L
    private var scope: CoroutineScope? = null
    private var job: Job? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val floorPaint = Paint()
    private val reflPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val maskPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    internal val light = app.mg4dash.ui.Themes.isLight(context)
    /** The car being shown (its view and paint), for a floor drawn elsewhere ([FloorOverlay]). */
    val shown: PaintShop.Config? get() = config
    /** Called when the car shown changes (another view, paint, place): a floor drawn elsewhere follows. */
    var onShown: (() -> Unit)? = null
    /** The car's outline faded inwards over a few pixels, so it does not look cut out (both themes, the owner 05/12, #178). */
    var softEdge = true
    var onPainted: (() -> Unit)? = null
    /** Drawn over the settled car (never during its fade): the canvas, the car's picture and its config. */
    var overlay: ((Canvas, Bitmap, PaintShop.Config) -> Unit)? = null
    /** The car's picture as painted (its wheels turned over it, [CarMotion]). */
    val picture: Bitmap? get() = image
    /** The car's picture is shown, settled (no fade running). */
    val settled: Boolean get() = image != null && previous == null && !fadeIn

    /**
     * How much of what goes with the car is shown (07/12: the floor, the lamps, the indicators and the tyre labels
     * never before the car): 0 while no picture is there (opening, another view being painted), the car's own fade-in
     * while it comes from nothing, 1 once shown (a new paint's cross-fade keeps them shown).
     */
    fun appear(now: Long = android.os.SystemClock.uptimeMillis()): Float = when {
        image == null -> 0f
        !fadeIn || previous != null -> 1f
        else -> ((now - fadeStart) / FADE_MS.toFloat()).coerceIn(0f, 1f)
    }

    /** Views drawn with the car (its lamps, the page's floor and pool of light): redrawn as it appears or goes. */
    val followers = mutableListOf<View>()
    /** Called with [appear] as it changes (the tyre labels' fade). */
    var onAppear: ((Float) -> Unit)? = null

    /** In a draw ([inDraw]) the labels' fade is set after it; elsewhere at once, so they never show a frame too long. */
    private fun follow(inDraw: Boolean = false) {
        followers.forEach { it.invalidate() }
        onAppear?.let { f -> val a = appear(); if (inDraw) post { f(appear()) } else f(a) }
    }

    fun show(cfg: PaintShop.Config, widthPx: Int) {
        val sc = PaintShop.scaleFor(context, cfg.view, widthPx)
        if (cfg == config && sc == scale && image != null) return
        // Another view (profile / three-quarter): the old picture goes at once, never drawn at the new size (26/11)
        if (config != null && cfg.view != config?.view) { image = null; previous = null; fadeIn = true; follow() }
        config = cfg; scale = sc
        onShown?.invoke()
        // The floor's texture worked out away from the screen's thread, once per theme and paint
        scope?.launch(Dispatchers.Default) { CarFloor.texture(light, cfg.paint.hex) }
        val ready = PaintShop.cached(cfg, sc)
        if (ready != null) {
            job?.cancel()
            scheduleFeather(ready)
            set(ready, fade = image != null)
            return
        }
        job?.cancel()
        job = scope?.launch {
            val b = try {
                PaintShop.render(context, cfg, sc).also { rendered ->
                    if (softEdge && synchronized(feathers) { feathers[rendered] } == null &&
                        !synchronized(failedFeathers) { failedFeathers.containsKey(rendered) }) {
                        var token: MutableList<java.lang.ref.WeakReference<CarImage>>? = null
                        synchronized(pendingFeathers) {
                            val waiters = pendingFeathers[rendered]
                            if (waiters != null) {
                                if (waiters.none { it.get() === this@CarImage }) waiters.add(java.lang.ref.WeakReference(this@CarImage))
                            } else {
                                token = mutableListOf(java.lang.ref.WeakReference(this@CarImage))
                                pendingFeathers[rendered] = token!!
                            }
                        }
                        val owned = token
                        if (owned != null) {
                            var cancelled = false
                            try {
                                kotlinx.coroutines.withContext(Dispatchers.Default) { feathered(rendered) }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                cancelled = true
                                throw e
                            } catch (t: Throwable) {
                                synchronized(failedFeathers) { failedFeathers[rendered] = true }
                                if (t is Error && t !is OutOfMemoryError) throw t
                            } finally {
                                finishFeather(rendered, owned, retryOnCancel = cancelled)
                            }
                        }
                    }
                }
            } catch (e: Exception) { android.util.Log.w("MG4L.Showroom", "paint: ${e.message}"); return@launch }
            if (config == cfg) set(b, fade = image != null)
        }
    }

    private fun scheduleFeather(b: Bitmap) {
        val s = scope ?: return
        if (!softEdge || synchronized(feathers) { feathers[b] } != null ||
            synchronized(failedFeathers) { failedFeathers.containsKey(b) }) return
        var token: MutableList<java.lang.ref.WeakReference<CarImage>>? = null
        synchronized(pendingFeathers) {
            val waiters = pendingFeathers[b]
            if (waiters != null) {
                if (waiters.none { it.get() === this }) waiters.add(java.lang.ref.WeakReference(this))
            } else {
                token = mutableListOf(java.lang.ref.WeakReference(this))
                pendingFeathers[b] = token!!
            }
        }
        val owned = token ?: return
        var cancelled = false
        val featherJob = s.launch(Dispatchers.Default) {
            try {
                feathered(b)
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelled = true
                throw e
            } catch (t: Throwable) {
                synchronized(failedFeathers) { failedFeathers[b] = true }
                if (t is Error && t !is OutOfMemoryError) throw t
            } finally {
                finishFeather(b, owned, retryOnCancel = cancelled)
            }
        }
        featherJob.invokeOnCompletion { cause ->
            finishFeather(b, owned, retryOnCancel = cause is kotlinx.coroutines.CancellationException)
        }
    }

    private var fadeIn = false
    private var preloadKey: Pair<PaintShop.Config, Float>? = null

    /**
     * Paints [cfg] ahead, away from the screen's thread, without showing it: the other view (three-quarter / profile)
     * stays in [PaintShop]'s cache while the page is open, so a switch shows the car at once (07/12).
     */
    fun preload(cfg: PaintShop.Config, widthPx: Int) {
        if (widthPx <= 0) return
        val sc = PaintShop.scaleFor(context, cfg.view, widthPx)
        if (preloadKey == cfg to sc || PaintShop.cached(cfg, sc) != null) return
        preloadKey = cfg to sc
        scope?.launch { try { PaintShop.render(context, cfg, sc) } catch (e: Exception) { preloadKey = null } }
    }

    private fun set(b: Bitmap, fade: Boolean) {
        previous = if (fade) image else null
        if (image != null) fadeIn = false
        image = b
        fadeStart = android.os.SystemClock.uptimeMillis()
        // The very first picture comes with a fade too, so everything with it appears together (07/12)
        if (!fade) fadeIn = true
        invalidate()
        follow()
        onPainted?.invoke()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val cfg = config
        if (cfg != null && image == null) { config = null; show(cfg, box.width().toInt().coerceAtLeast(1)) }
        else image?.let { scheduleFeather(it) }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        scope?.cancel(); scope = null; job = null; glassJob = null
        reflBitmap = null; reflKeySrc = null
        floorBitmap = null; floorW = -1; floorH = -1
    }

    private var glassJob: Job? = null

    private fun scheduleGlassPreload(threeQuarter: Boolean, front: Float?, rear: Float?) {
        val s = scope ?: return
        if (glassJob?.isActive == true) return
        lateinit var launched: Job
        launched = s.launch(Dispatchers.IO) {
            glass.preload(threeQuarter, front, rear)
        }
        glassJob = launched
        launched.invokeOnCompletion { cause ->
            if (cause == null) post {
                if (glassJob === launched) glassJob = null
                if (isAttachedToWindow) invalidate()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // The floor, then the car (05/12: one shadow in perspective, no more glow nor wheel spots)
        val appearing = fadeIn
        // The floor only with the car, appearing with it (07/12)
        config?.let { cfg ->
            val m = PaintShop.meta(context)[cfg.view]
            val a = appear()
            if (floor && a > 0f && m != null && !box.isEmpty) floorLayer(cfg.view, m.w, cfg.paint.hex)?.let {
                floorPaint.alpha = (a * 255).toInt(); canvas.drawBitmap(it, 0f, 0f, floorPaint)
            }
        }
        val img = image ?: return
        val t = ((android.os.SystemClock.uptimeMillis() - fadeStart) / FADE_MS.toFloat()).coerceIn(0f, 1f)
        if (t >= 1f) fadeIn = false
        if (appearing) follow(inDraw = true)
        previous?.let { if (t < 1f) drawCar(canvas, it, 1f - t) else previous = null }
        // The left windows going down in their doors, once the picture is settled
        val cfg = config
        val wantsWindows = cfg != null && previous == null && !fadeIn && (windowFront != null || windowRear != null)
        val q = cfg?.view == PaintShop.View.Q34
        val windows = wantsWindows && (scope == null || glass.isReady(q, windowFront, windowRear).also { ready ->
            if (!ready) scheduleGlassPreload(q, windowFront, windowRear)
        })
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

    /** The turning wheels ([CarMotion.mirror]): their place in the mirror image is left to them. */
    internal var reflectedWheels: CarMotion? = null
    /** Their places are left empty in the mirror image as last drawn. */
    internal var mirrorCut = false
        private set
    /** The mirror's line, in view pixels; null without a mirror image. */
    internal val mirrorLine: Float? get() = if (reflection) groundY ?: box.bottom else null

    private var reflBitmap: Bitmap? = null
    private var reflKeySrc: Bitmap? = null
    private var reflKeyW = 0f; private var reflKeyH = 0f; private var reflKeyGround = 0f; private var reflKeyCut = false
    private val reflBuildPending = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun drawCar(canvas: Canvas, b: Bitmap, alpha: Float) {
        if (reflection) {
            // Pre-rendered faded floor reflection (zero per-frame saveLayer FBO on MT2712).
            val ground = groundY ?: box.bottom
            val h = box.height()
            val w = box.width()
            val holes = reflectedWheels?.mirrorHoles(ground) ?: emptyList()
            val wantCut = holes.isNotEmpty()
            val cached = reflBitmap
            val keyMatches = cached != null && reflKeySrc === b && reflKeyW == w && reflKeyH == h && reflKeyGround == ground && reflKeyCut == wantCut
            if (keyMatches) {
                mirrorCut = wantCut
                reflPaint.alpha = (alpha * 255).toInt()
                canvas.drawBitmap(cached, box.left, ground, reflPaint)
            } else {
                val rw = w.toInt().coerceAtLeast(1)
                val rh = (h * MIRROR_REACH).toInt().coerceAtLeast(1)
                val s = scope
                if (s != null) {
                    if (reflBuildPending.compareAndSet(false, true)) {
                        val bLeft = box.left; val bTop = box.top
                        s.launch(Dispatchers.Default) {
                            try {
                                val built = renderReflectionBitmap(b, rw, rh, bLeft, bTop, w, h, ground, holes)
                                withContext(Dispatchers.Main) {
                                    reflBitmap = built
                                    reflKeySrc = b; reflKeyW = w; reflKeyH = h; reflKeyGround = ground; reflKeyCut = wantCut
                                    mirrorCut = wantCut
                                    invalidate()
                                }
                            } finally {
                                reflBuildPending.set(false)
                                if (isAttachedToWindow && scope != null && reflBitmap == null) post { invalidate() }
                            }
                        }
                    }
                    // Draw previous reflection softly while new one builds
                    if (cached != null) {
                        reflPaint.alpha = (alpha * 180).toInt()
                        canvas.drawBitmap(cached, box.left, ground, reflPaint)
                    }
                } else {
                    val built = renderReflectionBitmap(b, rw, rh, box.left, box.top, w, h, ground, holes)
                    reflBitmap = built
                    reflKeySrc = b; reflKeyW = w; reflKeyH = h; reflKeyGround = ground; reflKeyCut = wantCut
                    mirrorCut = wantCut
                    reflPaint.alpha = (alpha * 255).toInt()
                    canvas.drawBitmap(built, box.left, ground, reflPaint)
                }
            }
        } else {
            mirrorCut = false
        }
        paint.alpha = (alpha * 255).toInt()
        val drawn = if (softEdge) {
            synchronized(feathers) { feathers[b] } ?: run {
                if (synchronized(failedFeathers) { failedFeathers.containsKey(b) }) {
                    b
                } else if (scope != null) {
                    scheduleFeather(b)
                    b
                } else if (synchronized(pendingFeathers) { pendingFeathers.containsKey(b) }) {
                    b
                } else {
                    feathered(b)
                }
            }
        } else b
        canvas.drawBitmap(drawn, null, box, paint)
    }

    private fun renderReflectionBitmap(
        b: Bitmap, rw: Int, rh: Int, bLeft: Float, bTop: Float, w: Float, h: Float, ground: Float, holes: List<FloatArray>
    ): Bitmap {
        val out = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (255 * MIRROR_ALPHA).toInt()
        }
        val m = Matrix()
        m.setScale(w / b.width, -h / b.height)
        m.postTranslate(0f, ground - bTop)
        c.drawBitmap(b, m, p)
        if (holes.isNotEmpty()) {
            val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
            for (hCircle in holes) {
                c.drawCircle(hCircle[0] - bLeft, hCircle[1] - ground, hCircle[2], holePaint)
            }
        }
        val mask = Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            shader = LinearGradient(0f, 0f, 0f, rh.toFloat(), intArrayOf(0xFF000000.toInt(), 0x00000000), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, rw.toFloat(), rh.toFloat(), mask)
        return out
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

    private val mirrorMatrix = Matrix()
    private var mirrorGround = Float.NaN
    private var mirrorH = Float.NaN
    private var mirrorShader: LinearGradient? = null

    private val floorBox = RectF()
    private var floorW = -1; private var floorH = -1
    private var floorView: PaintShop.View? = null
    private var floorMetaW = -1; private var floorPaintHex = 0
    private var floorBitmap: Bitmap? = null
    private val floorPending = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The floor at this view's size, built off the main thread so onDraw never blocks on CarFloor.texture(). */
    private fun floorLayer(view: PaintShop.View, w: Int, paint: Int): Bitmap? {
        val hex = paint and 0xFFFFFF
        if (width != floorW || height != floorH || box != floorBox || view != floorView || w != floorMetaW || hex != floorPaintHex) {
            val s = scope
            if (s != null) {
                if (floorPending.compareAndSet(false, true)) {
                    val reqW = width; val reqH = height; val reqBox = RectF(box); val reqLight = light
                    s.launch(Dispatchers.Default) {
                        try {
                            val built = CarFloor.layer(view, reqBox, w, reqW, reqH, reqLight, hex)
                            withContext(Dispatchers.Main) {
                                floorW = reqW; floorH = reqH; floorBox.set(reqBox); floorView = view; floorMetaW = w; floorPaintHex = hex
                                floorBitmap = built
                                invalidate()
                            }
                        } finally {
                            floorPending.set(false)
                            if (isAttachedToWindow && scope != null && floorBitmap == null) post { invalidate() }
                        }
                    }
                }
            } else {
                floorW = width; floorH = height; floorBox.set(box); floorView = view; floorMetaW = w; floorPaintHex = hex
                floorBitmap = CarFloor.layer(view, box, w, width, height, light, hex)
            }
        }
        return floorBitmap
    }

    /**
     * The picture with its outline faded inwards: its alpha blurred, then steepened so the inside stays opaque and only
     * the last few pixels of the edge fade (about 4 px on the home card); the colours, the inside and the rims untouched.
     */
    private fun feathered(b: Bitmap): Bitmap {
        synchronized(feathers) { feathers[b] }?.let { return it }
        if (synchronized(failedFeathers) { failedFeathers.containsKey(b) }) return b
        var copy: Bitmap? = null
        var a: Bitmap? = null
        val out = try {
            val r = (b.width / FEATHER_DIV).coerceIn(1f, 6f)
            copy = b.copy(Bitmap.Config.ARGB_8888, true) ?: run {
                synchronized(failedFeathers) { failedFeathers[b] = true }
                return b
            }
            val off = IntArray(2)
            a = b.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter(r, BlurMaskFilter.Blur.NORMAL) }, off) ?: run {
                copy.recycle()
                synchronized(failedFeathers) { failedFeathers[b] = true }
                return b
            }
            val p = Paint().apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                // alpha' = 2 alpha − 130: about 0.5 on the old edge, opaque again a little inside
                colorFilter = ColorMatrixColorFilter(floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 2f, -130f))
            }
            Canvas(copy).drawBitmap(a, off[0].toFloat(), off[1].toFloat(), p)
            copy
        } catch (t: Throwable) {
            copy?.recycle()
            if (t is kotlinx.coroutines.CancellationException) throw t
            synchronized(failedFeathers) { failedFeathers[b] = true }
            if (t is Error) throw t
            return b
        } finally {
            a?.recycle()
        }
        synchronized(feathers) { feathers[b] = out }
        return out
    }


    internal companion object {
        private val feathers = java.util.WeakHashMap<Bitmap, Bitmap>()
        private val failedFeathers = java.util.WeakHashMap<Bitmap, Boolean>()
        private val pendingFeathers = java.util.WeakHashMap<Bitmap, MutableList<java.lang.ref.WeakReference<CarImage>>>()

        private fun finishFeather(b: Bitmap, token: MutableList<java.lang.ref.WeakReference<CarImage>>, retryOnCancel: Boolean) {
            val waiters = synchronized(pendingFeathers) {
                if (pendingFeathers[b] === token) pendingFeathers.remove(b) else null
            } ?: return
            val hasFeather = synchronized(feathers) { feathers[b] != null }
            for (ref in waiters) {
                val view = ref.get() ?: continue
                if (hasFeather) {
                    view.post { if (view.image === b) view.invalidate() }
                } else if (retryOnCancel) {
                    view.post { if (view.image === b && view.isAttachedToWindow) view.scheduleFeather(b) }
                }
            }
        }
        /** The mirror image on the floor: how strong at the wheels, and how far down it fades out (of the picture's height). */
        const val MIRROR_ALPHA = .27f
        const val MIRROR_REACH = .4f
        private const val FADE_MS = 280L
        /** The outline's fade: the picture's width over this, in its pixels (4 px for the home card's 600). */
        private const val FEATHER_DIV = 150f
    }
}
