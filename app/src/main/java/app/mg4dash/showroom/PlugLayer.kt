package app.mg4dash.showroom

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader

/**
 * The plug over the car (#171, validated mock-up 04/12), drawn in the car render's pixels inside [CarImage.box]. Layers:
 * the flap's painted face (the car's own picture, moved), its edge tinted by the paint, the film, the socket's glow,
 * then the current's dashes. One film sheet decoded at a time, freed after the film; dock, edge dock and glow kept.
 */
internal class PlugLayer(private val context: Context) {
    private val data = PlugData.get(context)
    private val bmp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val face = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val src = Rect()
    private val dst = RectF()
    private val m = Matrix()
    private val values = FloatArray(9)
    private val faceMatrix = ColorMatrix()

    private var outline: Path? = null
    private var outlineView: PaintShop.View? = null
    private var cable: Path? = null
    private var cableView: PaintShop.View? = null
    private var tintFor: Pair<CarPaint, Float>? = null

    private fun decode(name: String): Bitmap? = try {
        context.assets.open("showroom/$name").use { BitmapFactory.decodeStream(it) }
    } catch (e: Exception) { app.mg4dash.system.Log.w("Plug", "$name: ${e.message}"); null }

    data class Artwork(
        val dock: Bitmap?, val rimDock: Bitmap?, val glow: Bitmap?,
        val film: Bitmap?, val rimFilm: Bitmap?,
    ) {
        val hasFilm get() = film != null && rimFilm != null
    }

    /** Read off the main thread. Both surfaces share the small docked images, and keep film sheets only while needed. */
    fun load(view: PaintShop.View, mode: PlugMode, film: Boolean): Artwork {
        fun still(name: String) = synchronized(stills) { stills[name] ?: decode(name)?.also { stills[name] = it } }
        val key = "${view.key}_${mode.file}"
        return Artwork(still("plug_dock_$key.webp"), still("plug_rimdock_${view.key}.webp"),
            still("plug_glow_$key.webp"), if (film) decode("plug_$key.webp") else null,
            if (film) decode("plug_rim_${view.key}.webp") else null)
    }

    /** The paint's base colour over the edge's white, in linear light, back to sRGB (each factor at most 1). */
    private fun tint(p: CarPaint, white: Float) {
        if (tintFor?.first === p && tintFor?.second == white) return
        tintFor = p to white
        val f = FloatArray(3) { PaintShop.toByte(minOf(p.linear[it] / white, 1f)) / 255f }
        rim.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(f[0], f[1], f[2], 1f) })
    }

    private fun path(points: List<FloatArray>, close: Boolean) = Path().apply {
        points.forEachIndexed { i, p -> if (i == 0) moveTo(p[0], p[1]) else lineTo(p[0], p[1]) }
        if (close) close()
    }

    /**
     * Draws the plug of [mode] in [phase] over the car picture [car] drawn at [box] ([view], painted [paint]); [cardScale]:
     * the dashes' size factor (1.5 on the home card).
     */
    fun draw(canvas: Canvas, box: RectF, car: Bitmap, view: PaintShop.View, paint: CarPaint, mode: PlugMode,
        art: Artwork, phase: PlugTimeline.Phase, flowSinceMs: Long?, cardScale: Float = 1.5f) {
        val v = data.views[view] ?: return
        if (phase is PlugTimeline.Phase.Rest) return
        val k = box.width() / v.w
        if (outlineView != view) { outline = path(v.outline, true); outlineView = view }
        tint(paint, v.white)
        canvas.save()
        canvas.translate(box.left, box.top); canvas.scale(k, k)
        when (phase) {
            is PlugTimeline.Phase.Film -> {
                val n = phase.frame
                v.face.getOrNull(n)?.let { drawFace(canvas, car, v, it) }
                art.rimFilm?.let { cell(canvas, it, n, v.rimBox, rim) }
                art.film?.let { cell(canvas, it, n, v.box, bmp) }
            }
            is PlugTimeline.Phase.Docked -> {
                val t = phase.sinceMs / 1000f
                // In three-quarter view the face stays open (its last matrix); in profile it is only seen at frames 1 to 4
                if (view == PaintShop.View.Q34) v.face.lastOrNull()?.let { drawFace(canvas, car, v, it) }
                art.rimDock?.let { canvas.drawBitmap(it, null, v.rimBox, rim) }
                art.dock?.let { canvas.drawBitmap(it, null, v.box, bmp) }
                if (flowSinceMs != null) {
                    val flow = flowSinceMs / 1000f
                    art.glow?.let { bmp.alpha = (glow(flow) * 255).toInt(); canvas.drawBitmap(it, null, v.box, bmp); bmp.alpha = 255 }
                    val color = data.colors.getValue(mode)
                    // The plug-in ring, brief
                    if (t < RING_S) {
                        val p = t / RING_S
                        ring.color = color; ring.alpha = ((1f - p) * 255).toInt(); ring.strokeWidth = v.dash[0] * cardScale
                        canvas.drawCircle(v.socket[0], v.socket[1], v.ping / 2f * (1f - (1f - p) * (1f - p)), ring)
                    }
                    drawCurrent(canvas, v, view, color, mode, flow, cardScale)
                }
            }
            else -> {}
        }
        canvas.restore()
    }

    /** The flap's painted face: the car's own picture inside the closed flap's outline, moved by the frame's matrix. */
    private fun drawFace(canvas: Canvas, car: Bitmap, v: PlugData.ViewData, f: FloatArray) {
        values[0] = f[0]; values[1] = f[2]; values[2] = f[4]
        values[3] = f[1]; values[4] = f[3]; values[5] = f[5]
        values[6] = 0f; values[7] = 0f; values[8] = 1f
        m.setValues(values)
        faceMatrix.setScale(f[6], f[6], f[6], 1f)
        face.colorFilter = ColorMatrixColorFilter(faceMatrix)
        canvas.save()
        canvas.concat(m)
        outline?.let { canvas.clipPath(it) }
        dst.set(0f, 0f, v.w.toFloat(), v.h.toFloat())
        canvas.drawBitmap(car, null, dst, face)
        canvas.restore()
    }

    private fun cell(canvas: Canvas, sheet: Bitmap, n: Int, into: RectF, p: Paint) {
        val cw = sheet.width / data.cols; val ch = sheet.height / data.rows
        val c = n % data.cols; val r = n / data.cols
        if (r >= data.rows) return
        src.set(c * cw, r * ch, (c + 1) * cw, (r + 1) * ch)
        canvas.drawBitmap(sheet, src, into, p)
    }

    /** The current's dashes along the cable: towards the car while charging, out of it in V2L, fading out at the far end. */
    private val dashIntervals = FloatArray(2)
    private val dashCache = arrayOfNulls<DashPathEffect>(DASH_BUCKETS)
    private var dashCacheOn = -1f
    private var dashCacheOff = -1f
    private var cachedFadeColor = 0
    private var cachedFadeView: PaintShop.View? = null
    private var cachedFadeShader: LinearGradient? = null

    private fun drawCurrent(canvas: Canvas, v: PlugData.ViewData, view: PaintShop.View, color: Int, mode: PlugMode, t: Float, s: Float) {
        val a = ((t - DASH_DELAY_S) / DASH_IN_S).coerceIn(0f, 1f)
        if (a <= 0f) return
        if (cableView != view) { cable = path(v.cable, false); cableView = view; cachedFadeShader = null }
        val on = v.dash[1] * s; val off = v.dash[2] * s
        if (on != dashCacheOn || off != dashCacheOff) {
            dashCacheOn = on; dashCacheOff = off
            dashIntervals[0] = on; dashIntervals[1] = off
            dashCache.fill(null)
        }
        val step = on + off
        val moved = ((t - DASH_DELAY_S) / DASH_PERIOD_S % 1f) * step
        val phase = if (mode == PlugMode.CHARGE) moved else step - moved
        val bucket = if (step > 0f) (((phase / step) * DASH_BUCKETS).toInt() % DASH_BUCKETS + DASH_BUCKETS) % DASH_BUCKETS else 0
        val quantizedPhase = (bucket.toFloat() / DASH_BUCKETS) * step
        dash.pathEffect = dashCache[bucket] ?: DashPathEffect(dashIntervals, quantizedPhase).also { dashCache[bucket] = it }
        dash.strokeWidth = v.dash[0] * s
        val c = (color and 0x00FFFFFF) or ((a * 255).toInt() shl 24)
        if (cachedFadeShader == null || cachedFadeView != view || cachedFadeColor != c) {
            cachedFadeView = view
            cachedFadeColor = c
            cachedFadeShader = LinearGradient(v.fade[0], 0f, v.fade[1], 0f, c, c and 0x00FFFFFF, Shader.TileMode.CLAMP)
            dash.shader = cachedFadeShader
        }
        cable?.let { canvas.drawPath(it, dash) }
    }

    companion object {
        private val stills = HashMap<String, Bitmap>()
        private const val DASH_BUCKETS = 48
        const val RING_S = .75f
        const val DASH_DELAY_S = .15f
        const val DASH_IN_S = .6f
        const val DASH_PERIOD_S = .8f
        const val GLOW_IN_S = .18f
        /** The glow: up to 1 in 0.18 s, then down to 0.8 where it stays. */
        fun glow(t: Float): Float = when {
            t < GLOW_IN_S -> t / GLOW_IN_S
            t < GLOW_IN_S + .25f -> 1f - .2f * (t - GLOW_IN_S) / .25f
            else -> .8f
        }
        /** Still moving (ring, glow, dashes appearing): drawn at every frame; after that the dashes only (30 frames/s). */
        fun settling(t: Float) = t < maxOf(RING_S, DASH_DELAY_S + DASH_IN_S, GLOW_IN_S + .25f)
    }
}
