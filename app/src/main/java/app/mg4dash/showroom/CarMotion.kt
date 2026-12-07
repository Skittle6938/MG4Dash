package app.mg4dash.showroom

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View

/**
 * The car card's car alive (#182, owner 07/12, an option off by default): the indicators blink on the drawn car (a soft
 * orange light on the black strip under the headlight, the mirror and the rear lamp of their side, 0.4 s on, 0.4 s
 * off), and the wheels turn with the car's speed, backwards in R. Drawn over [CarImage] in its picture's pixels, as
 * [HeadLights]: only this light layer is redrawn, at each blink's edge and, while the wheels turn, 30 times a second;
 * nothing at all while the car stands with its indicators off.
 *
 * The cars are drawn from their left side, nose to the left: the left indicator lights all three places, the right one
 * the far front indicator seen at the bumper's corner in three-quarter view, or a faint glow beyond the nose and the
 * tail in profile.
 */
class CarMotion(context: Context) : View(context) {
    enum class Signal { NONE, LEFT, RIGHT, HAZARD }

    /** The car picture's frame in this view's pixels (the same as [CarImage.box]). */
    val box = RectF()
    var threeQuarter = false
        set(v) { if (field != v) { field = v; discs = null; invalidate() } }

    private var signal = Signal.NONE
    /** The indicator shown now (tests). */
    internal val shownSignal: Signal get() = signal
    private var signalSince = 0L
    private var degPerSec = 0f
    private var angle = 0f
    private var lastFrame = 0L

    /** The car's picture as painted (for the wheels' discs), its config, and whether it is settled (no fade). */
    var picture: (() -> Bitmap?)? = null
    var settled: (() -> Boolean)? = null
    var config: (() -> PaintShop.Config?)? = null

    fun setSignal(s: Signal) {
        if (s == signal) return
        signal = s
        signalSince = SystemClock.uptimeMillis()
        schedule()
        invalidate()
    }

    /** The speed (km/h, null unknown) and R engaged: the wheels' turning speed. */
    fun setMotion(speedKmh: Float?, reverse: Boolean) {
        val d = degreesPerSecond(speedKmh, reverse)
        if (d == degPerSec) return
        degPerSec = d
        if (d != 0f && lastFrame == 0L) lastFrame = SystemClock.uptimeMillis()
        schedule()
    }

    /** The card hidden: everything stops at once. */
    fun stop() {
        signal = Signal.NONE; degPerSec = 0f; lastFrame = 0L
        removeCallbacks(frame)
        invalidate()
    }

    /** Another picture of the car (view, paint, size): the wheels' discs are cut again from it. */
    fun pictureChanged() { discs = null; invalidate() }

    // ── Timing ──

    private val frame = Runnable { invalidate(); schedule() }

    private fun schedule() {
        removeCallbacks(frame)
        val now = SystemClock.uptimeMillis()
        val next = when {
            degPerSec != 0f -> FRAME_MS
            signal != Signal.NONE -> BLINK_MS - (now - signalSince) % BLINK_MS
            else -> { lastFrame = 0L; return }
        }
        postDelayed(frame, next)
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(frame) }

    // ── Drawing ──

    override fun onDraw(c: Canvas) {
        if (box.width() <= 0f) return
        val now = SystemClock.uptimeMillis()
        if (degPerSec != 0f) {
            val dt = if (lastFrame == 0L) 0L else now - lastFrame
            angle = (angle + degPerSec * dt / 1000f) % 360f
            lastFrame = now
        } else lastFrame = 0L
        drawWheels(c)
        if (signal != Signal.NONE && blinkOn(now - signalSince)) drawHalos(c)
    }

    // The wheels: each rim cut once from the car's picture as a round disc, then drawn turned over the still one.
    // A rim is a circle seen at an angle: its lip an ellipse, its hub not at the ellipse's centre (the rim is dished and
    // seen in perspective). The disc is put on it by a projective map that keeps the lip on the ellipse and the disc's
    // centre on the hub, so the turning rim neither wobbles nor drifts (owner 19:06, "not round" in three-quarter view).

    /** A rim's round picture and [toRender]: the unit disc onto the rim in the render's pixels. */
    private class Disc(bmp: Bitmap, val toRender: Matrix) {
        val r = bmp.width / 2f
        /** The picture as a fill, centred: drawn as a circle, so nothing of its square's corners shows. */
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                .apply { setLocalMatrix(Matrix().apply { setTranslate(-r, -r) }) }
        }
    }
    private var discs: List<Disc>? = null
    private var discsOf: Bitmap? = null

    private fun drawWheels(c: Canvas) {
        // Never moved: the still picture is right as it is
        if (angle == 0f) return
        if (settled?.invoke() != true) return
        val pic = picture?.invoke() ?: return
        if (discs == null || discsOf !== pic) { discs = cut(pic); discsOf = pic }
        val view = if (threeQuarter) PaintShop.View.Q34 else PaintShop.View.SIDE
        val k = box.width() / PaintShop.meta(context).getValue(view).w
        for (d in discs.orEmpty()) {
            c.save()
            c.translate(box.left, box.top)
            c.scale(k, k)
            c.concat(d.toRender)
            c.rotate(angle)
            c.scale(1f / d.r, 1f / d.r)
            c.drawCircle(0f, 0f, d.r, d.paint)
            c.restore()
        }
    }

    /** The rims for this view and these wheels: the lip's ellipse (centre, half axes, tilt) and the hub, render pixels. */
    private fun rims(view: PaintShop.View, wheel: String?): List<Rim> {
        val an = PaintShop.meta(context).getValue(view).anchors
        val ratio = an.getJSONObject("rims").optDouble(wheel ?: PaintShop.Wheel.AERO17.id, .73).toFloat()
        fun hub(key: String) = an.getJSONObject(key).getJSONArray("c").let { it.getDouble(0).toFloat() to it.getDouble(1).toFloat() }
        if (view == PaintShop.View.Q34) {
            // Measured on the render's rim lip (aero17): tilted ellipses; other wheels scaled with their rim's size
            val k = ratio / .73f * RIM_EDGE
            return Q34_RIMS.zip(listOf("front", "rear")) { e, key ->
                val (hx, hy) = hub(key)
                // The ellipse's centre moves towards the hub as the rim gets smaller
                Rim(hx + (e[0] - hx) * k, hy + (e[1] - hy) * k, e[2] * k, e[3] * k, e[4], hx, hy)
            }
        }
        return listOf("front", "rear").map { key ->
            val r = an.getJSONObject(key).getDouble("ry").toFloat() * ratio * SIDE_EDGE
            val (hx, hy) = hub(key)
            Rim(hx, hy, r, r, 0f, hx, hy)
        }
    }

    /** The two rims of [pic], each made round through its [rimMatrix]. */
    private fun cut(pic: Bitmap): List<Disc> = try {
        val view = if (threeQuarter) PaintShop.View.Q34 else PaintShop.View.SIDE
        val s = pic.width.toFloat() / PaintShop.meta(context).getValue(view).w
        rims(view, config?.invoke()?.wheel?.id).map { rim ->
            val toRender = rimMatrix(rim)
            val size = (2 * maxOf(rim.a, rim.b) * s).toInt().coerceAtLeast(2)
            val r = size / 2f
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            // Disc pixel → unit disc → render → picture; the picture drawn into the disc with its inverse
            val discToPic = Matrix().apply { setTranslate(-r, -r); postScale(1f / r, 1f / r); postConcat(toRender); postScale(s, s) }
            val inv = Matrix().also { discToPic.invert(it) }
            Canvas(out).drawBitmap(pic, inv, Paint(Paint.FILTER_BITMAP_FLAG))
            Disc(out, toRender)
        }
    } catch (e: Exception) { app.mg4dash.system.Log.w("CarMotion", "wheels: ${e.message}"); emptyList() }

    // The indicators' halos: radial gradients, no blur (drawn by the GPU)

    private class Halo(val x: Float, val y: Float, val rx: Float, val ry: Float, val rot: Float, val strength: Float)

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gradient = RadialGradient(0f, 0f, 1f, intArrayOf(AMBER, AMBER and 0x88FFFFFF.toInt(), AMBER and 0x00FFFFFF),
        floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
    private val core = RadialGradient(0f, 0f, 1f, intArrayOf(0xFFFFC870.toInt(), AMBER, AMBER and 0x00FFFFFF),
        floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)

    private fun drawHalos(c: Canvas) {
        val view = if (threeQuarter) PaintShop.View.Q34 else PaintShop.View.SIDE
        val k = box.width() / PaintShop.meta(context).getValue(view).w
        haloPaint.shader = gradient; corePaint.shader = core
        for (h in halos(threeQuarter, signal)) {
            c.save()
            c.translate(box.left + h.x * k, box.top + h.y * k)
            c.rotate(h.rot)
            // A soft glow, not a big halo (owner 19:06): a narrow light, a faint spread around it
            haloPaint.alpha = (h.strength * GLOW * 255).toInt()
            c.save(); c.scale(h.rx * k * 1.8f, h.ry * k * 1.3f); c.drawCircle(0f, 0f, 1f, haloPaint); c.restore()
            corePaint.alpha = (h.strength * CORE * 255).toInt()
            c.scale(h.rx * k, h.ry * k); c.drawCircle(0f, 0f, 1f, corePaint)
            c.restore()
        }
    }

    companion object {
        /** Half a blink: on, then off. */
        const val BLINK_MS = 400L
        const val FRAME_MS = 33L
        /** The wheels' turn per km/h, in degrees a second, up to [MAX_DEG_S] (from 50 km/h). */
        const val DEG_PER_KMH = 10.8f
        /** At most 1.5 turns a second: 18° a frame, well under a spoke's gap, so the wheels never seem to turn back. */
        const val MAX_DEG_S = 540f
        /** Under this the car stands: the wheels stop at once. */
        const val STILL_KMH = .5f
        const val AMBER = 0xFFFFA21F.toInt()
        /** The indicators' intensity: the spread and the light itself, both well under full (owner 19:06: not too intense). */
        private const val GLOW = .45f
        private const val CORE = .75f
        /** The disc on the rim's lip: the whole rim turns, never the tyre nor the arch around it. */
        private const val RIM_EDGE = .99f
        /** In profile, car.json's circle just inside the lip (checked on the renders: no wobble). */
        private const val SIDE_EDGE = .97f
        /**
         * The three-quarter view's rim lips (aero17), fitted on the render (07/12): centre x, y, half axes along the tilt
         * and across it, tilt in degrees. Its car.json circles (rx, ry, no tilt) left the lip wobbling when turned.
         */
        private val Q34_RIMS = listOf(
            floatArrayOf(635.9f, 534.68f, 68.11f, 82.38f, 26f),
            floatArrayOf(1336.6f, 438.82f, 49.94f, 70.61f, 11.08f),
        )

        /** A rim: its lip's ellipse (centre [ex], [ey], half axes [a] along [tilt] degrees and [b]) and its hub. */
        internal class Rim(val ex: Float, val ey: Float, val a: Float, val b: Float, val tilt: Float, val hx: Float, val hy: Float)

        /**
         * The unit disc onto [rim], in the render's pixels: the unit circle onto the lip's ellipse, the disc's centre onto
         * the hub. Affine from the circle to the ellipse (A = R(tilt) S(a, b)), after a projective map of the unit disc
         * onto itself that moves its centre to A⁻¹(hub) (the Klein model's translation: it keeps the circle).
         */
        internal fun rimMatrix(rim: Rim): Matrix {
            val t0 = Math.toRadians(rim.tilt.toDouble())
            val dx0 = rim.hx - rim.ex; val dy0 = rim.hy - rim.ey
            // The hub in the unit disc's coordinates
            val ux = ((dx0 * Math.cos(t0) + dy0 * Math.sin(t0)) / rim.a).toFloat()
            val uy = ((-dx0 * Math.sin(t0) + dy0 * Math.cos(t0)) / rim.b).toFloat()
            val t = Math.hypot(ux.toDouble(), uy.toDouble()).toFloat().coerceAtMost(.5f)
            val beta = Math.toDegrees(Math.atan2(uy.toDouble(), ux.toDouble())).toFloat()
            val boost = Matrix().apply { setValues(floatArrayOf(1f, 0f, t, 0f, Math.sqrt(1.0 - t * t).toFloat(), 0f, t, 0f, 1f)) }
            return Matrix().apply {
                setRotate(-beta)
                postConcat(boost)
                postRotate(beta)
                postScale(rim.a, rim.b)
                postRotate(rim.tilt)
                postTranslate(rim.ex, rim.ey)
            }
        }

        /** The turn indicator and hazard properties as read: 0x21409326 (1 left, 2 right, 3 hazard) and 0x11400e03 (1 hazard). */
        fun signalOf(turn: Int?, hazard: Int?): Signal = when {
            turn == 3 || hazard == 1 -> Signal.HAZARD
            turn == 1 -> Signal.LEFT
            turn == 2 -> Signal.RIGHT
            else -> Signal.NONE
        }

        /** The halo lit [sinceMs] after the indicator started: on first, 0.4 s on, 0.4 s off. */
        fun blinkOn(sinceMs: Long) = sinceMs >= 0 && (sinceMs / BLINK_MS) % 2 == 0L

        /**
         * The wheels' turn in degrees a second (the canvas's: positive clockwise). The car drawn nose to the left goes
         * forward with its wheels turning anticlockwise (negative), clockwise in R; 0 standing or unknown.
         */
        fun degreesPerSecond(speedKmh: Float?, reverse: Boolean): Float {
            val v = speedKmh?.takeIf { !it.isNaN() }?.let { Math.abs(it) } ?: return 0f
            if (v < STILL_KMH) return 0f
            val d = minOf(v * DEG_PER_KMH, MAX_DEG_S)
            return if (reverse) d else -d
        }

        // Measured on the renders (s0 1840 × 680, q0 1600 × 720): x, y, radii, rotation, strength. The front indicators
        // are in the black vertical strip under each headlight (owner 19:06), never on the headlight itself
        private val SIDE_LEFT = listOf(
            Halo(150f, 452f, 8f, 70f, -36f, 1f),      // the black strip under the headlight
            Halo(708f, 200f, 26f, 10f, 0f, .8f),      // the mirror
            Halo(1700f, 212f, 46f, 18f, -6f, .8f),    // the rear lamp
        )
        private val SIDE_RIGHT = listOf(
            Halo(58f, 430f, 6f, 30f, 0f, .4f),        // beyond the nose
            Halo(1768f, 212f, 20f, 24f, 0f, .4f),     // beyond the tail
        )
        private val Q34_LEFT = listOf(
            Halo(413f, 506f, 7f, 56f, -40f, 1f),      // the black strip under the near headlight
            Halo(858f, 245f, 26f, 10f, 0f, .8f),
            Halo(1414f, 226f, 20f, 28f, 0f, .8f),
        )
        private val Q34_RIGHT = listOf(
            Halo(163f, 468f, 5f, 26f, -8f, .7f),      // the far one, at the bumper's corner beside the plate
        )

        private fun halos(q: Boolean, s: Signal): List<Halo> = when (s) {
            Signal.LEFT -> if (q) Q34_LEFT else SIDE_LEFT
            Signal.RIGHT -> if (q) Q34_RIGHT else SIDE_RIGHT
            Signal.HAZARD -> if (q) Q34_LEFT + Q34_RIGHT else SIDE_LEFT + SIDE_RIGHT
            Signal.NONE -> emptyList()
        }

        /** How many halos [s] lights in the view (tests). */
        internal fun haloCount(q: Boolean, s: Signal) = halos(q, s).size
    }
}
