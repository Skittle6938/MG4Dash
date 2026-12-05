package app.mg4dash.showroom

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The floor under the car ("real shadow", validated 05/12): one ground texture, worked out flat in metres and laid in
 * perspective with the render's own camera. Three layers, in this order, then the car:
 * - a light sheet that stands for the floor (light grey in the light theme, a very light blue-grey in the dark one);
 * - a very light hint of the paint on the floor, in front of the car and on its visible side;
 * - one shadow under the car, a soft rounded rectangle (and darker under the wheels in the dark theme).
 * Ground frame: metres, origin at the car's centre, x across (x > 0 the side seen in three-quarter), y along (front
 * negative), z up. The texture is made once per theme and paint and kept.
 */
object CarFloor {
    /** Half size of the textured square, metres. */
    const val HALF = 6f
    /** Texels on a side (12 m: about 3 cm each). */
    const val N = 384

    /** The render's camera, image pixels of the full-size render: [u·w, v·w, w] = P · [x, y, z, 1]. */
    private val Q34 = doubleArrayOf(
        98.937275, 296.747467, -11.858602, 824.825067,
        1.732925, -1.166245, -303.162482, 542.342776,
        -0.088988, 0.061161, -0.014799, 1.0)
    private val SIDE = doubleArrayOf(
        -15.130104, 399.373967, 0.025982, 920.067903,
        -5.507874, 0.001945, -399.372982, 637.492499,
        -0.016389, -0.000002, 0.000061, 1.0)

    /** The wheels on the ground (x, y), metres. */
    val WHEELS = listOf(.895f to -1.273f, -.895f to -1.273f, .895f to 1.462f, -.895f to 1.462f)

    private fun camera(view: PaintShop.View) = when (view) { PaintShop.View.Q34 -> Q34; PaintShop.View.SIDE -> SIDE; else -> null }

    /** A ground point (z = 0) in the full-size render's pixels, null for a view with no floor (top). */
    fun project(view: PaintShop.View, x: Float, y: Float): Pair<Float, Float>? {
        val p = camera(view) ?: return null
        val u = p[0] * x + p[1] * y + p[3]
        val v = p[4] * x + p[5] * y + p[7]
        val w = p[8] * x + p[9] * y + p[11]
        return (u / w).toFloat() to (v / w).toFloat()
    }

    private fun smooth(a: Float, b: Float, v: Float): Float { val t = ((v - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    /** The signed distance to the shadow's rounded rectangle on the ground. */
    internal fun shadowDistance(x: Float, y: Float): Float {
        val r = .45f
        val qx = Math.abs(x) - .80f + r; val qy = Math.abs(y) - 2.0f + r
        return hypot(max(qx, 0f), max(qy, 0f)) + min(max(qx, qy), 0f) - r
    }

    /** The texture's colour at a ground point, ARGB (premultiplied layers, source over). */
    internal fun texel(x: Float, y: Float, light: Boolean, paint: Int): Int {
        var r = 0f; var g = 0f; var b = 0f; var a = 0f
        fun over(rgb: Int, op: Float) {
            if (op <= 0f) return
            val o = op.coerceAtMost(1f)
            r = ((rgb shr 16) and 0xFF) * o + r * (1 - o)
            g = ((rgb shr 8) and 0xFF) * o + g * (1 - o)
            b = (rgb and 0xFF) * o + b * (1 - o)
            a = o + a * (1 - o)
        }
        // a. The floor's sheet
        val k = 1 - smooth(1.5f, 5.2f, hypot(x, .8f * y))
        if (light) over(0x606878, .17f * k) else over(0xAAB6CD, .15f * k)
        // b. The paint's hint, in front and on the visible side
        val dx = (x - .9f) / 1.7f; val dy = (y + 1f) / 2.6f
        val t = exp(-(dx * dx + dy * dy))
        over(paint and 0xFFFFFF, (if (light) .16f else .20f) * t * tintGain)
        // c. The shadow
        val d = shadowDistance(x, y)
        val soft = if (light) .42f else .50f
        val ao = if (d <= 0f) .85f else (1 - d / soft).coerceIn(0f, 1f).pow(2.2f) * .85f
        if (light) over(0x282E3A, .50f * ao)
        else {
            val c = WHEELS.sumOf { (xr, yr) -> exp(-(((x - xr) / .20f).let { it * it } + ((y - yr) / .34f).let { it * it })).toDouble() }.toFloat()
            over(0x000000, .85f * min(1f, ao + .55f * c))
        }
        // Nothing left at the texture's own edge (it is never seen as a line, even over the whole page)
        val rim = 1 - smooth(HALF - .6f, HALF, max(Math.abs(x), Math.abs(y)))
        a *= rim; r *= rim; g *= rim; b *= rim
        if (a <= 0f) return 0
        // Back to straight colours for the bitmap
        return (Math.round(a * 255) shl 24) or (Math.round(r / a).coerceIn(0, 255) shl 16) or
            (Math.round(g / a).coerceIn(0, 255) shl 8) or Math.round(b / a).coerceIn(0, 255)
    }

    private val textures = HashMap<Pair<Boolean, Int>, Bitmap>()
    @androidx.annotation.VisibleForTesting @Synchronized internal fun forget() = textures.clear()

    /** The ground texture, [N]×[N], from (−[HALF], −[HALF]) at its top left to (+[HALF], +[HALF]); made once. */
    @Synchronized fun texture(light: Boolean, paint: Int): Bitmap = textures.getOrPut(light to (paint and 0xFFFFFF)) {
        val px = IntArray(N * N)
        for (j in 0 until N) {
            val y = -HALF + 2 * HALF * (j + .5f) / N
            for (i in 0 until N) px[j * N + i] = texel(-HALF + 2 * HALF * (i + .5f) / N, y, light, paint)
        }
        // Straight alpha in, the bitmap premultiplies
        Bitmap.createBitmap(px, N, N, Bitmap.Config.ARGB_8888)
    }

    /** The fade at the view's edges: this share of its smaller side (the floor never shows a cut, 05/12). */
    @androidx.annotation.VisibleForTesting internal var edge = .10f
    /** Renders only: the paint's hint opacity multiplied (a lighter hint for bright paints, not decided yet). */
    @androidx.annotation.VisibleForTesting internal var tintGain = 1f

    /**
     * The floor for a render laid at [box] (its whole frame, [w] its full-size width) in a view of [vw]×[vh], with its
     * four edges faded out so it never stops on a hard line against the page's columns or the card's border. Made
     * once per size and place (the caller keeps it), drawn before the car. Null for a view with no floor.
     */
    fun layer(view: PaintShop.View, box: RectF, w: Int, vw: Int, vh: Int, light: Boolean, paint: Int, fade: Boolean = true): Bitmap? {
        if (vw <= 0 || vh <= 0) return null
        val corners = listOf(-HALF to -HALF, HALF to -HALF, HALF to HALF, -HALF to HALF)
        val k = box.width() / w
        val dst = FloatArray(8)
        corners.forEachIndexed { i, (x, y) ->
            val (u, v) = project(view, x, y) ?: return null
            dst[2 * i] = box.left + u * k; dst[2 * i + 1] = box.top + v * k
        }
        val n = N.toFloat()
        val m = Matrix()
        if (!m.setPolyToPoly(floatArrayOf(0f, 0f, n, 0f, n, n, 0f, n), 0, dst, 0, 4)) return null
        val out = Bitmap.createBitmap(vw, vh, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(texture(light, paint), m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        if (!fade) return out
        // The edges faded: across, then down (each multiplies what is there)
        val f = edge * minOf(vw, vh)
        val wf = (f / vw).coerceAtMost(.5f); val hf = (f / vh).coerceAtMost(.5f)
        val mask = Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) }
        val stops = intArrayOf(0, -0x1000000, -0x1000000, 0)
        mask.shader = android.graphics.LinearGradient(0f, 0f, vw.toFloat(), 0f, stops, floatArrayOf(0f, wf, 1 - wf, 1f), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, vw.toFloat(), vh.toFloat(), mask)
        mask.shader = android.graphics.LinearGradient(0f, 0f, 0f, vh.toFloat(), stops, floatArrayOf(0f, hf, 1 - hf, 1f), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, vw.toFloat(), vh.toFloat(), mask)
        return out
    }
}
