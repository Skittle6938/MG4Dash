package app.mg4dash.showroom

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader

/**
 * The windows going down in the car's doors (validated mock-up, 28/11): nothing drawn when closed; the open part cut
 * out of the car with the cabin seen through it, what is left of the glass barely tinted, its top edge a faint line. Masks rendered from the 3D model in the car pictures' frame (`q_win_*` three-quarter, `s_win_*` profile),
 * cropped to each window; the visible side is the left one: f = front left, r = rear left.
 * the owner asked twice for it darker: the glass and its line stay barely visible.
 */
class WindowGlass(private val context: Context) {
    /**
     * Seen through the open windows (28/11): the cabin rendered from the 3D model (`*_winin_day` light theme,
     * `*_winin_night` dark), the page showing where it is see-through (the far side's tinted windows).
     */
    private val light = app.mg4dash.ui.Themes.isLight(context)
    private val decodeLock = Any()
    private val interiors = HashMap<Boolean, Bitmap?>()

    /** The cabin layer of the view, and where it goes in the picture. */
    private fun interior(threeQuarter: Boolean): Bitmap? {
        synchronized(decodeLock) {
            if (interiors.containsKey(threeQuarter)) return interiors[threeQuarter]
        }
        val name = "${if (threeQuarter) "q" else "s"}_winin_${if (light) "day" else "night"}"
        val decoded = try { context.assets.open("showroom/$name.png").use { BitmapFactory.decodeStream(it) } }
        catch (e: Exception) { android.util.Log.w("MG4L.Showroom", "window interior $name: ${e.message}"); null }
        synchronized(decodeLock) {
            return interiors.getOrPut(threeQuarter) { decoded }
        }
    }
    /** A window's mask: its crop, where the crop starts in the picture, and the height of the window's box. */
    private class Mask(val bitmap: Bitmap, val x: Int, val y: Int, val boxH: Int)

    private val masks = HashMap<String, Mask?>()
    /**
     * The windows' pictures, last used last. Never recycled here: a picture dropped from the cache may still be drawn
     * this frame or held by the screen's display list (28/11: a window at its stop kept the oldest entry, a moving
     * one pushed it out and recycled it just before it was drawn, MG4Dash crashed in a loop). The GC frees them.
     */
    private val cache = object : LinkedHashMap<String, Bitmap>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > CACHE_SIZE
    }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val out = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    private val keep = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private val tint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) }
    private val dst = RectF()

    private fun mask(name: String): Mask? {
        synchronized(decodeLock) {
            if (masks.containsKey(name)) return masks[name]
        }
        val box = BOXES[name] ?: run {
            synchronized(decodeLock) { masks[name] = null }
            return null
        }
        val decoded = try {
            context.assets.open("showroom/$name.webp").use { BitmapFactory.decodeStream(it) }
                ?.let { Mask(it, box[0] - MARGIN, box[1] - MARGIN, box[3] - box[1]) }
        } catch (e: Exception) { android.util.Log.w("MG4L.Showroom", "window mask $name: ${e.message}"); null }
        synchronized(decodeLock) {
            return masks.getOrPut(name) { decoded }
        }
    }

    /** True when the interior and masks needed for this frame are already decoded in memory. */
    fun isReady(threeQuarter: Boolean, front: Float?, rear: Float?): Boolean {
        val showF = shown(front); val showR = shown(rear)
        if (!showF && !showR) return true
        val p = if (threeQuarter) "q" else "s"
        synchronized(decodeLock) {
            if (!interiors.containsKey(threeQuarter)) return false
            if (showF && !masks.containsKey("${p}_win_f")) return false
            if (showR && !masks.containsKey("${p}_win_r")) return false
            return true
        }
    }

    /** Decodes the interior and masks needed for [threeQuarter] off the main thread. */
    fun preload(threeQuarter: Boolean, front: Float?, rear: Float?) {
        val showF = shown(front); val showR = shown(rear)
        if (!showF && !showR) return
        val p = if (threeQuarter) "q" else "s"
        interior(threeQuarter)
        if (showF) mask("${p}_win_f")
        if (showR) mask("${p}_win_r")
    }

    /**
     * Draws the visible windows over the car: [box] where the picture is, [imageW] x [imageH] its size, [threeQuarter]
     * the view; [front] and [rear]: the left windows' opening (0 closed to 1 open), null = not shown.
     */
    fun draw(canvas: Canvas, box: RectF, imageW: Int, imageH: Int, threeQuarter: Boolean, front: Float?, rear: Float?) =
        each(box, imageW, threeQuarter, front, rear) { name, m, open, k -> render(name, m, open, 1.5f / k, imageH, threeQuarter) }
            ?.forEach { (b, d) -> canvas.drawBitmap(b, null, d, paint) }

    /** The open parts taken out of what is drawn under them (the car, in its own layer): the page shows through. */
    fun cut(canvas: Canvas, box: RectF, imageW: Int, threeQuarter: Boolean, front: Float?, rear: Float?) =
        each(box, imageW, threeQuarter, front, rear) { name, m, open, _ -> openMask(name, m, open) }
            ?.forEach { (b, d) -> canvas.drawBitmap(b, null, d, cutPaint) }

    private val cutPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }

    /** Each visible window's bitmap and where it goes on screen. */
    private fun each(box: RectF, imageW: Int, threeQuarter: Boolean, front: Float?, rear: Float?,
                     make: (String, Mask, Float, Float) -> Bitmap?): List<Pair<Bitmap, RectF>>? {
        val k = box.width() / imageW
        val p = if (threeQuarter) "q" else "s"
        val out = mutableListOf<Pair<Bitmap, RectF>>()
        listOf("${p}_win_f" to front, "${p}_win_r" to rear).forEach { (name, open) ->
            if (open == null || !shown(open)) return@forEach
            val m = mask(name) ?: return@forEach
            val b = make(name, m, open, k) ?: return@forEach
            out += b to RectF(box.left + m.x * k, box.top + m.y * k, box.left + (m.x + b.width) * k, box.top + (m.y + b.height) * k)
        }
        return out
    }

    /** The open part alone, opaque (for [cut]). */
    private fun openMask(name: String, m: Mask, open: Float): Bitmap {
        val pct = Math.round(open * 100)
        val key = "$name|$pct|cut"
        cache[key]?.let { return it }
        val src = m.bitmap
        val b = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawBitmap(src, 0f, 0f, null); drawBitmap(src, 0f, shift(pct / 100f, m.boxH), out) }
        cache[key] = b
        return b
    }

    private fun render(name: String, m: Mask, open: Float, edge: Float, imageH: Int, threeQuarter: Boolean): Bitmap? {
        val pct = Math.round(open * 100)
        val key = "$name|$pct|${Math.round(edge * 10)}"
        cache[key]?.let { return it }
        val src = m.bitmap
        val d = shift(pct / 100f, m.boxH)
        val result = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val rc = Canvas(result)
        fun layer(build: (Canvas) -> Unit) {
            val l = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            build(Canvas(l)); rc.drawBitmap(l, 0f, 0f, null); l.recycle()
        }
        // The open part (cut out of the car by [cut]): the cabin layer seen through it, the page where it is clear
        interior(threeQuarter)?.let { cabin ->
            val (ix, iy) = if (threeQuarter) Q_INTERIOR else S_INTERIOR
            layer { c ->
                c.drawBitmap(cabin, (ix - m.x).toFloat(), (iy - m.y).toFloat(), null)
                c.drawBitmap(src, 0f, 0f, keep)
                c.drawBitmap(src, 0f, d, out)
            }
        }
        if (!onlyDark(open)) {
            // What is left of the glass: barely tinted, lighter at the top of the picture
            layer { c ->
                c.drawBitmap(src, 0f, 0f, null); c.drawBitmap(src, 0f, d, keep)
                tint.shader = LinearGradient(0f, -m.y.toFloat(), 0f, (imageH - m.y).toFloat(), GLASS_TOP, GLASS_BOTTOM, Shader.TileMode.CLAMP)
                c.drawPaint(tint); tint.shader = null
            }
            // The glass' top edge: a faint line, no glow
            layer { c ->
                c.drawBitmap(src, 0f, d, null); c.drawBitmap(src, 0f, d + edge, out); c.drawBitmap(src, 0f, 0f, keep)
                tint.color = EDGE; c.drawPaint(tint)
            }
        }
        cache[key] = result
        return result
    }

    companion object {
        /** Drawn at all: from 2 % open. */
        internal fun shown(open: Float?) = open != null && open >= CLOSED
        /** Nearly all open: only the dark part, no glass left to show. */
        internal fun onlyDark(open: Float) = open >= OPEN
        /** How far the glass went down, in the picture's pixels: the window's box height and 6 more, times the opening. */
        internal fun shift(open: Float, boxH: Int) = open * (boxH + 6)

        @androidx.annotation.VisibleForTesting internal const val CACHE_SIZE = 16
        private const val CLOSED = .02f
        private const val OPEN = .97f
        private const val MARGIN = 2
        /** Window boxes in the picture's pixels (x0, y0, x1, y1), as rendered with the masks. */
        private val BOXES = mapOf(
            "s_win_f" to intArrayOf(719, 59, 1055, 226), "s_win_r" to intArrayOf(1088, 59, 1403, 205),
            "q_win_f" to intArrayOf(836, 113, 1037, 254), "q_win_r" to intArrayOf(1054, 111, 1248, 230),
        )
        /** Where the cabin layers go in the pictures (three-quarter 1600 x 720, profile 1840 x 680). */
        private val Q_INTERIOR = 786 to 103
        private val S_INTERIOR = 698 to 57
        /** rgba(150, 205, 255) from 7.5 % to 3 %. */
        private const val GLASS_TOP = 0x1396CDFF
        private const val GLASS_BOTTOM = 0x0896CDFF
        /** #C4DCF7 at 34 %. */
        private const val EDGE = 0x57C4DCF7
    }
}
