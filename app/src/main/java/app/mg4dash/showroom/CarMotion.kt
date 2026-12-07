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
 * The car card's car alive (#182, owner 07/12): the indicators blink on the drawn car (an orange halo on the headlight,
 * the mirror and the rear lamp of their side, 0.4 s on, 0.4 s off), and the wheels turn with the car's speed, backwards
 * in R. Drawn over [CarImage] in its picture's pixels, as [HeadLights]: only this light layer is redrawn, at each blink's
 * edge and, while the wheels turn, 30 times a second; nothing at all while the car stands with its indicators off.
 *
 * The cars are drawn from their left side, nose to the left: the left indicator lights all three places, the right one
 * the right headlight seen at the front in three-quarter view, or a faint glow beyond the nose and the tail in profile.
 */
class CarMotion(context: Context) : View(context) {
    enum class Signal { NONE, LEFT, RIGHT, HAZARD }

    /** The car picture's frame in this view's pixels (the same as [CarImage.box]). */
    val box = RectF()
    var threeQuarter = false
        set(v) { if (field != v) { field = v; discs = null; invalidate() } }

    private var signal = Signal.NONE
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

    // The wheels: each rim cut once from the car's picture as a round disc, then drawn turned over the still one

    /** A rim: its centre, its half axes [a] (along [tilt], in degrees) and [b], in the render's pixels; its round picture. */
    private class Disc(bmp: Bitmap, val cx: Float, val cy: Float, val a: Float, val b: Float, val tilt: Float) {
        val r = bmp.width / 2f
        /** The rim's picture as a fill, centred: drawn as a circle, so nothing of its square's corners shows. */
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
            // The round picture turned, then put back on the rim's ellipse (a circle seen at an angle)
            val r = d.r
            c.save()
            c.translate(box.left + d.cx * k, box.top + d.cy * k)
            c.rotate(d.tilt)
            c.scale(d.a * k / r, d.b * k / r)
            c.rotate(angle)
            c.drawCircle(0f, 0f, r, d.paint)
            c.restore()
        }
    }

    /** The rims' ellipses (centre, half axes, tilt) for this view and these wheels, in the render's pixels. */
    private fun rims(view: PaintShop.View, wheel: String?): List<FloatArray> {
        val an = PaintShop.meta(context).getValue(view).anchors
        val ratio = an.getJSONObject("rims").optDouble(wheel ?: PaintShop.Wheel.AERO17.id, .73).toFloat()
        if (view == PaintShop.View.Q34) {
            // Measured on the render's rim lip (aero17): tilted ellipses; other wheels scaled with their rim's size
            val k = ratio / .73f * RIM_EDGE
            return Q34_RIMS.map { floatArrayOf(it[0], it[1], it[2] * k, it[3] * k, it[4]) }
        }
        return listOf("front", "rear").map { key ->
            val w = an.getJSONObject(key)
            val r = w.getDouble("ry").toFloat() * ratio * SIDE_EDGE
            floatArrayOf(w.getJSONArray("c").getDouble(0).toFloat(), w.getJSONArray("c").getDouble(1).toFloat(), r, r, 0f)
        }
    }

    /** The two rims of [pic], each made round: the ellipse mapped back to a circle. */
    private fun cut(pic: Bitmap): List<Disc> = try {
        val view = if (threeQuarter) PaintShop.View.Q34 else PaintShop.View.SIDE
        val s = pic.width.toFloat() / PaintShop.meta(context).getValue(view).w
        rims(view, config?.invoke()?.wheel?.id).map { (cx, cy, a, b, tilt) ->
            val size = (2 * maxOf(a, b) * s).toInt().coerceAtLeast(2)
            val r = size / 2f
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val oc = Canvas(out)
            // Disc → picture: scale to the half axes, tilt, move to the centre; drawn with its inverse
            val toPic = Matrix().apply { setScale(a * s / r, b * s / r); postRotate(tilt); postTranslate(cx * s, cy * s) }
            val inv = Matrix().also { toPic.invert(it) }
            inv.postTranslate(r, r)
            oc.drawBitmap(pic, inv, Paint(Paint.FILTER_BITMAP_FLAG))
            Disc(out, cx, cy, a, b, tilt)
        }
    } catch (e: Exception) { app.mg4dash.system.Log.w("CarMotion", "wheels: ${e.message}"); emptyList() }

    // The indicators' halos: radial gradients, no blur (drawn by the GPU)

    private class Halo(val x: Float, val y: Float, val rx: Float, val ry: Float, val rot: Float, val strength: Float)

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gradient = RadialGradient(0f, 0f, 1f, intArrayOf(AMBER, AMBER and 0x88FFFFFF.toInt(), AMBER and 0x00FFFFFF),
        floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
    private val core = RadialGradient(0f, 0f, 1f, intArrayOf(0xFFFFF2C0.toInt(), AMBER, AMBER and 0x00FFFFFF),
        floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)

    private fun drawHalos(c: Canvas) {
        val view = if (threeQuarter) PaintShop.View.Q34 else PaintShop.View.SIDE
        val k = box.width() / PaintShop.meta(context).getValue(view).w
        haloPaint.shader = gradient; corePaint.shader = core
        for (h in halos(threeQuarter, signal)) {
            c.save()
            c.translate(box.left + h.x * k, box.top + h.y * k)
            c.rotate(h.rot)
            haloPaint.alpha = (h.strength * 255).toInt()
            c.save(); c.scale(h.rx * k * 2.2f, h.ry * k * 2.2f); c.drawCircle(0f, 0f, 1f, haloPaint); c.restore()
            corePaint.alpha = (h.strength * 255).toInt()
            c.scale(h.rx * k * .55f, h.ry * k * .55f); c.drawCircle(0f, 0f, 1f, corePaint)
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

        // Measured on the renders (s0 1840 × 680, q0 1600 × 720): x, y, radii, rotation, strength
        private val SIDE_LEFT = listOf(
            Halo(228f, 304f, 85f, 22f, -12f, 1f),     // the headlight's strip
            Halo(708f, 198f, 40f, 18f, 0f, 1f),       // the mirror
            Halo(1702f, 212f, 62f, 26f, -6f, 1f),     // the rear lamp
        )
        private val SIDE_RIGHT = listOf(
            Halo(78f, 345f, 34f, 30f, 0f, .45f),      // beyond the nose
            Halo(1768f, 212f, 30f, 32f, 0f, .45f),    // beyond the tail
        )
        private val Q34_LEFT = listOf(
            Halo(430f, 372f, 110f, 22f, -14f, 1f),
            Halo(858f, 243f, 40f, 18f, 0f, 1f),
            Halo(1414f, 226f, 28f, 36f, 0f, 1f),
        )
        private val Q34_RIGHT = listOf(
            Halo(210f, 318f, 30f, 16f, -35f, .9f),    // the right headlight, seen at the front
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
