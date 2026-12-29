package app.mg4dash.showroom

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The car card's car alive (#182, the owner 07/12, an option on by default): the indicators blink on the drawn car (a short
 * orange stroke with a little glow where the owner marked them: the black slot under the headlight, the mirror's seam and the
 * rear indicator beside the lamp's red bar; 0.4 s on, 0.4 s off), and the wheels turn with the car's speed, backwards in R. Drawn over [CarImage] in its picture's pixels, as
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
        set(v) { if (field != v) { field = v; invalidate() } }

    private var signal = Signal.NONE
    /** The indicator shown now (tests). */
    internal val shownSignal: Signal get() = signal
    private var signalSince = 0L
    /** The stop lights: lit, steady, while the brake pedal is pressed (22:13). */
    private var brake = false
    internal val shownBrake: Boolean get() = brake
    /** The wheels' turning speed now, and the one it goes to (a new speed read changes the turning speed, never the angle). */
    private var degPerSec = 0f
    private var target = 0f
    // At constant full blur the wheel image is independent of its angle.
    private val steadyBlur get() = abs(degPerSec) == MAX_DEG_S && degPerSec == target
    private var angle = 0f
    private var lastFrame = 0L
    /** The wheels' angle (tests): a running total, never set back. */
    internal val wheelAngle: Float get() = angle
    /** The wheels set turning (tests). */
    internal val turning: Boolean get() = target != 0f

    /** The car's picture as painted (for the wheels' discs), its config, and whether it is settled (no fade). */
    var picture: (() -> Bitmap?)? = null
    var settled: (() -> Boolean)? = null
    var config: (() -> PaintShop.Config?)? = null
    /** How much of the car is shown ([CarImage.appear]): nothing drawn before it, appearing with it (07/12). */
    var appear: (() -> Float)? = null
    /** The car under this layer: its mirror image on the floor turns its wheels too (21/12, profile). */
    var mirror: CarImage? = null
        set(v) { field = v; v?.reflectedWheels = this }

    fun setSignal(s: Signal) {
        if (s == signal) return
        signal = s
        signalSince = SystemClock.uptimeMillis()
        schedule()
        invalidate()
    }

    /** The brake pedal pressed or not: the stop lights lit steady, off at once. */
    fun setBrake(on: Boolean) {
        if (on == brake) return
        brake = on
        invalidate()
    }

    /** The speed (km/h, null unknown) and R engaged: the wheels' turning speed. */
    fun setMotion(speedKmh: Float?, reverse: Boolean) {
        val d = degreesPerSecond(speedKmh, reverse)
        if (d == target) return
        if (steadyBlur || lastFrame == 0L) lastFrame = SystemClock.uptimeMillis()
        target = d
        schedule()
    }

    /** The card hidden: everything stops at once. */
    fun stop() {
        signal = Signal.NONE; brake = false; degPerSec = 0f; target = 0f; lastFrame = 0L
        removeCallbacks(frame)
        invalidate()
    }

    /** Another picture of the car (view, paint, size): the wheels' discs are cut again from it. */
    fun pictureChanged() { wheels = null; invalidate() }

    // ── Timing ──

    private val frame = Runnable { invalidate(); schedule() }

    private fun schedule() {
        removeCallbacks(frame)
        val now = SystemClock.uptimeMillis()
        val next = when {
            !steadyBlur && (degPerSec != 0f || target != 0f) -> FRAME_MS
            signal != Signal.NONE -> BLINK_MS - (now - signalSince) % BLINK_MS
            else -> { lastFrame = 0L; return }
        }
        postDelayed(frame, next)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(frame)
        mirrorScratch = null
        mirrorScratchCanvas = null
    }

    // ── Drawing ──

    override fun onDraw(c: Canvas) {
        if (box.width() <= 0f) return
        val now = SystemClock.uptimeMillis()
        advance(now)
        val a = appear?.invoke() ?: 1f
        if (a <= 0f) return
        frameAlpha = a
        c.save()
        drawWheels(c)
        // The stop lights under the indicators: an indicator on the same side stays orange over the red
        if (brake) drawStrokes(c, brakeStrokes(threeQuarter), BRAKE, soft = true)
        if (signal != Signal.NONE && blinkOn(now - signalSince)) drawHalos(c)
        c.restore()
        frameAlpha = 1f
    }

    /**
     * The wheels moved on to [now] (ms): the turning speed goes linearly towards the speed read (at most [ACCEL] °/s²),
     * the angle adds speed × the real time since the last frame. A running total, linear, never set back: no jump at a
     * turn, a spoke or a new speed read (19:23). Standing, the wheels stay where they are.
     */
    internal fun advance(now: Long) {
        if (degPerSec == 0f && target == 0f) { lastFrame = 0L; return }
        val dt = if (lastFrame == 0L) 0f else (now - lastFrame).coerceAtLeast(0L) / 1000f
        lastFrame = now
        val dv = ACCEL * dt
        val before = degPerSec
        degPerSec = if (target > degPerSec) minOf(target, degPerSec + dv) else maxOf(target, degPerSec - dv)
        // The mean speed over the frame (exact while the speed is steady)
        angle = (angle + (before + degPerSec) / 2f * dt) % 360f
        if (degPerSec == 0f && target == 0f) lastFrame = 0L
    }

    // The wheels: each rim cut once from the car's picture as a round disc, then drawn turned over the still one.
    // A rim is a circle seen at an angle: its lip an ellipse, its hub not at the ellipse's centre (the rim is dished and
    // seen in perspective). The disc is put on it by a projective map that keeps the lip on the ellipse and the disc's
    // centre on the hub, so the turning rim neither wobbles nor drifts (19:06, "not round" in three-quarter view).

    /**
     * The moving face in the plane of the wheel. [toRender] projects it onto the car and [still] holds the brake
     * for an open rim. The XPower's silver outer tips belong to the moving face.
     */
    private class Disc(val bmp: Bitmap, val toRender: Matrix, val still: Bitmap? = null, val logo: Disc? = null,
        val shade: Bitmap? = null, val fixedLight: Boolean = still != null) {
        val r = bmp.width / 2f
        val blurred = if (fixedLight && still == null) RimLayers.litMotionBlur(bmp) else RimLayers.motionBlur(bmp, still)
        /** The pictures are round (nothing beyond the circle): drawn centred, smoothed, turned or not. */
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val layered get() = still != null
    }
    /** What the discs depend on: the picture, the view and the wheels. */
    private data class CutKey(val pic: Bitmap, val view: PaintShop.View, val wheel: String?)
    private class WheelCut(val key: CutKey) {
        var discs: List<Disc>? = null
        var pending: java.util.concurrent.Future<List<Disc>>? = null
        var attempts = 0
        var retryAt = 0L
    }
    private var wheels: WheelCut? = null
    internal var readRims: (PaintShop.View, String?) -> List<Rim> = ::rims

    /** Keep one background cut per picture. Failed cuts may retry, never at the frame rate. */
    private fun discsFor(pic: Bitmap): List<Disc>? {
        val view = if (threeQuarter) PaintShop.View.Q34 else PaintShop.View.SIDE
        val key = CutKey(pic, view, config?.invoke()?.wheel?.id)
        val work = wheels?.takeIf { it.key == key } ?: WheelCut(key).also { wheels = it }
        work.discs?.let { return it }
        if (work.pending != null || work.attempts >= MAX_CUT_ATTEMPTS || SystemClock.uptimeMillis() < work.retryAt) return null
        val attempt = ++work.attempts
        work.pending = CUTTER.submit<List<Disc>> {
            val result = cut(key)
            post { finishCut(work, attempt, result) }
            result
        }
        return null
    }

    private fun finishCut(work: WheelCut, attempt: Int, result: List<Disc>) {
        if (wheels !== work || work.attempts != attempt || work.pending == null) return
        work.pending = null
        if (result.isNotEmpty()) {
            work.discs = result
            invalidate()
        } else if (attempt < MAX_CUT_ATTEMPTS) {
            work.retryAt = SystemClock.uptimeMillis() + CUT_RETRY_MS
            // At steady blur there may be no animation frame to trigger another draw.
            postInvalidateDelayed(CUT_RETRY_MS)
        }
    }

    /** The spokes drawn (tests: without them, what stays still must be the same at every angle). */
    internal var drawSpokes = true

    /** The wheels' discs cut now, waiting for the background cut (tests). */
    internal fun prepareWheels(): Boolean {
        val pic = picture?.invoke() ?: return false
        discsFor(pic)
        val work = wheels ?: return false
        work.pending?.let { finishCut(work, work.attempts, it.get()) }
        return work.discs != null
    }

    /** The wheels drawn turned over the picture's own, null while the picture shows them as they are. */
    private fun turned(): List<Disc>? {
        if (settled?.invoke() != true) return null
        val pic = picture?.invoke() ?: return null
        if (angle == 0f && degPerSec == 0f && drawSpokes) return null
        return discsFor(pic)?.takeIf { it.isNotEmpty() }
    }

    private fun drawWheels(c: Canvas) {
        val list = turned()
        drawMirrored(c, list)
        if (list == null) return
        c.save()
        c.translate(box.left, box.top)
        scale().let { c.scale(it, it) }
        for (d in list) drawWheel(c, d)
        c.restore()
    }

    private fun drawWheel(c: Canvas, d: Disc) {
        val blurAlpha = (blurFraction(degPerSec) * 255f).roundToInt()
        drawDisc(c, d, blurAlpha)
        if (drawSpokes) d.logo?.let { drawDisc(c, it, blurAlpha) }
    }

    // The wheels in the floor's mirror (21/12): the car's picture leaves two round holes in its mirror image, drawn once,
    // and the same discs go in them, upside down, at each frame. Standing at the picture's own angle: neither.

    /** Whether turning wheels currently need mirror cutouts in [CarImage]'s pre-rendered reflection. */
    internal fun isActiveForMirror(): Boolean = turned() != null

    /**
     * Thread-safe snapshot of mirror wheel hole circles ([cx, cy, r] in view pixels) captured on the UI thread
     * so [CarImage] can render its reflection bitmap off the main thread without touching [tmpPts]/[tmpRect].
     */
    internal fun mirrorHoles(ground: Float): List<FloatArray> {
        val list = turned() ?: return emptyList()
        val k = scale()
        return list.map { d ->
            val p = floatArrayOf(0f, 0f, 1f, 0f)
            d.toRender.mapPoints(p)
            val r = (p[2] - p[0]) * k
            val x = box.left + p[0] * k
            val y = 2 * ground - (box.top + p[1] * k)
            floatArrayOf(x, y, r)
        }
    }

    /** The two holes in the car's mirror image, [ground] being the mirror line. Called by the car while it draws it. */
    internal fun cutMirrored(c: Canvas, ground: Float): Boolean {
        val list = turned() ?: return false
        for (d in list) mirrored(d, ground).let { c.drawCircle(it.centerX(), it.centerY(), it.width() / 2f, holePaint) }
        return true
    }
    private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    private val tmpPts = FloatArray(4)
    private val tmpRect = RectF()
    private var frameAlpha = 1f

    /** Where [d] shows in the mirror, in this view's pixels. */
    private fun mirrored(d: Disc, ground: Float): RectF {
        val k = scale()
        tmpPts[0] = 0f; tmpPts[1] = 0f; tmpPts[2] = 1f; tmpPts[3] = 0f
        d.toRender.mapPoints(tmpPts)
        val r = (tmpPts[2] - tmpPts[0]) * k
        val x = box.left + tmpPts[0] * k; val y = 2 * ground - (box.top + tmpPts[1] * k)
        tmpRect.set(x - r, y - r, x + r, y + r)
        return tmpRect
    }

    private val mirrorMask = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    private var mirrorScratch: Bitmap? = null
    private var mirrorScratchCanvas: Canvas? = null
    private var mirrorScratchMask: LinearGradient? = null
    private var mirrorScratchH = -1

    private fun drawMirrored(c: Canvas, list: List<Disc>?) {
        val car = mirror ?: return
        val ground = car.mirrorLine
        // The holes appear and go with the turning wheels: the car draws itself again only then
        if (car.mirrorCut != (list != null && ground != null)) post { car.invalidate() }
        if (list == null || ground == null) return
        val reach = box.height() * CarImage.MIRROR_REACH
        if (reach <= 0f) return
        val k = scale()
        for (d in list) {
            val at = mirrored(d, ground)
            val l = Math.floor((at.left - 1f).toDouble()).toFloat()
            val t = Math.floor(maxOf(at.top - 1f, ground).toDouble()).toFloat()
            val r = Math.ceil((at.right + 1f).toDouble()).toFloat()
            val b = Math.ceil(minOf(at.bottom + 1f, ground + reach).toDouble()).toFloat()
            val bw = Math.ceil((r - l).toDouble()).toInt()
            val bh = Math.ceil((b - t).toDouble()).toInt()
            if (bw <= 0 || bh <= 0) continue
            // Single reused tiny scratch bitmap (zero per-frame GPU FBO saveLayer on MT2712, pixel-exact DST_IN fade).
            var scratch = mirrorScratch
            if (scratch == null || scratch.width < bw || scratch.height < bh) {
                scratch = Bitmap.createBitmap(maxOf(bw, scratch?.width ?: 0), maxOf(bh, scratch?.height ?: 0), Bitmap.Config.ARGB_8888)
                mirrorScratch = scratch
                mirrorScratchCanvas = Canvas(scratch)
            } else {
                scratch.eraseColor(0)
            }
            val sc = mirrorScratchCanvas ?: continue
            val tx = l; val ty = t
            sc.save()
            sc.clipRect(0f, 0f, r - l, b - t)
            sc.translate(-tx, -ty)
            sc.scale(1f, -1f, 0f, ground)
            sc.translate(box.left, box.top)
            sc.scale(k, k)
            drawWheel(sc, d)
            sc.restore()
            val gradTop = ground - ty
            val gradBot = gradTop + reach
            if (mirrorScratchMask == null || mirrorScratchH != bh) {
                mirrorScratchH = bh
            }
            mirrorMask.shader = LinearGradient(
                0f, gradTop, 0f, gradBot,
                (CarImage.MIRROR_ALPHA * 255).toInt() shl 24, 0, Shader.TileMode.CLAMP,
            )
            sc.drawRect(0f, 0f, r - l, b - t, mirrorMask)
            val src = android.graphics.Rect(0, 0, bw, bh)
            tmpRect.set(l, t, l + bw, t + bh)
            c.drawBitmap(scratch, src, tmpRect, d.paint)
        }
    }

    private fun drawDisc(c: Canvas, d: Disc, blurAlpha: Int) {
        c.save()
        c.concat(d.toRender)
        c.scale(1f / d.r, 1f / d.r)
        val showFace = drawSpokes || !d.layered
        if (blurAlpha < 255 || !showFace) {
            when {
                !d.fixedLight -> drawFace(c, d, angle, 255)
                drawSpokes -> drawAlloy(c, d)
                d.still != null -> {
                    d.paint.alpha = (255f * frameAlpha).roundToInt()
                    c.drawBitmap(d.still, -d.r, -d.r, d.paint)
                    d.paint.alpha = 255
                }
            }
        }
        if (blurAlpha > 0 && showFace) {
            d.paint.alpha = (blurAlpha * frameAlpha).roundToInt()
            c.drawBitmap(d.blurred, -d.r, -d.r, d.paint)
            d.paint.alpha = 255
        }
        d.shade?.let {
            d.paint.alpha = (255f * frameAlpha).roundToInt()
            c.drawBitmap(it, -d.r, -d.r, d.paint)
            d.paint.alpha = 255
        }
        c.restore()
    }

    /** The five identical alloy spokes pass through the same lighting every 72°. Draw the base orientation
     * opaque (255) and blend the second on top at alpha=weight for exact linear interpolation with zero dark-brake
     * bleed-through and zero saveLayerAlpha FBOs. */
    private fun drawAlloy(c: Canvas, d: Disc) {
        val gap = 360f / 5
        val phase = (angle % gap + gap) % gap
        val weight = (255f * phase / gap).roundToInt()
        d.still?.let {
            d.paint.alpha = (255f * frameAlpha).roundToInt()
            c.drawBitmap(it, -d.r, -d.r, d.paint)
        }
        if (weight < 255) drawSpokesOnly(c, d, phase, 255)
        if (weight > 0) drawSpokesOnly(c, d, phase - gap, weight)
        d.paint.alpha = 255
    }

    private fun drawSpokesOnly(c: Canvas, d: Disc, rotation: Float, alpha: Int) {
        d.paint.alpha = (alpha * frameAlpha).roundToInt()
        c.save()
        c.rotate(rotation)
        c.drawBitmap(d.bmp, -d.r, -d.r, d.paint)
        c.restore()
    }

    private fun drawFace(c: Canvas, d: Disc, rotation: Float, alpha: Int = 255) {
        val scaled = (alpha * frameAlpha).roundToInt()
        d.paint.alpha = scaled
        d.still?.let { c.drawBitmap(it, -d.r, -d.r, d.paint) }
        c.save()
        c.rotate(rotation)
        c.drawBitmap(d.bmp, -d.r, -d.r, d.paint)
        c.restore()
        d.paint.alpha = 255
    }

    /** The rims for this view and these wheels: the lip's ellipse (centre, half axes, tilt) and the hub, render pixels. */
    internal fun rims(view: PaintShop.View, wheel: String?): List<Rim> {
        val an = PaintShop.meta(context).getValue(view).anchors
        val ratio = an.getJSONObject("rims").optDouble(wheel ?: PaintShop.Wheel.AERO17.id, .73).toFloat()
        fun hub(key: String) = an.getJSONObject(key).getJSONArray("c").let { it.getDouble(0).toFloat() to it.getDouble(1).toFloat() }
        if (view == PaintShop.View.Q34) {
            // Measured on the render's rim lip (aero17): tilted ellipses; other wheels scaled with their rim's size
            val k = ratio / .73f * RIM_EDGE
            val shift = Q34_HUB[wheel ?: PaintShop.Wheel.AERO17.id]
            val logo = Q34_LOGO[wheel]
            return Q34_RIMS.zip(listOf("front", "rear")).mapIndexed { i, (e, key) ->
                val (hx, hy) = hub(key)
                // The ellipse's centre moves towards the hub as the rim gets smaller; the turning centre is the spokes' own
                val sx = shift?.get(2 * i) ?: 0f; val sy = shift?.get(2 * i + 1) ?: 0f
                // The parked spokes' tips reach a little past the front ellipse: covered too, or they stay as thin still arcs
                val reach = if (i == 0 && wheel == PaintShop.Wheel.LUX18.id) k * LUX_FRONT_REACH else k
                Rim(hx + (e[0] - hx) * k, hy + (e[1] - hy) * k, e[2] * reach, e[3] * reach, e[4], hx + sx, hy + sy,
                    logo?.let { floatArrayOf(hx + it[2 * i], hy + it[2 * i + 1], LOGO_SIZE) })
            }
        }
        return listOf("front", "rear").map { key ->
            val r = an.getJSONObject(key).getDouble("ry").toFloat() * ratio * SIDE_EDGE
            val (hx, hy) = hub(key)
            Rim(hx, hy, r, r, 0f, hx, hy)
        }
    }

    /** Cut the two rim faces from the rendered car and separate the brake on open alloys. */
    private fun cut(key: CutKey): List<Disc> = try {
        val renderW = PaintShop.meta(context).getValue(key.view).w
        val rims = readRims(key.view, key.wheel)
        val pic = key.pic
        val layered = key.wheel in BRAKE_WHEELS
        val luxury = key.wheel == PaintShop.Wheel.LUX18.id
        val s = pic.width.toFloat() / renderW
        rims.map { rim ->
            val faceSize = (2 * maxOf(rim.a, rim.b) * s).toInt().coerceAtLeast(2)
            // Whole pixels on both sides keep the brake and badge on the same sampling grid.
            val padding = if (layered) ceil(faceSize / 2f * XPOWER_TIP_MARGIN).toInt() else 0
            val cropSize = faceSize + 2 * padding
            val extent = cropSize.toFloat() / faceSize
            val toRender = rimMatrix(rim).apply { preScale(extent, extent) }
            // In a small card, keep enough samples through unprojection and rotation to resolve the thin silver faces.
            val size = if (luxury) minOf(cropSize * 2, (2 * maxOf(rim.a, rim.b)).toInt()) else cropSize
            val out = cutDisc(pic, s, rim, toRender, size, cropSize)
            val r = size / 2f
            val logo = rim.logo?.let { (x, y, fraction) ->
                val badge = Rim(x, y, rim.a * fraction, rim.b * fraction, rim.tilt, x, y)
                val transform = rimMatrix(badge)
                Disc(RimLayers.round(cutDisc(pic, s, badge, transform)), transform)
            }
            // The recessed badge turns about its own centre. Leave its ellipse out of the spokes.
            val skip = logo?.let { badge ->
                val pts = FloatArray(2 * size * size)
                for (y in 0 until size) for (x in 0 until size) { val i = 2 * (y * size + x); pts[i] = (x + .5f - r) / r; pts[i + 1] = (y + .5f - r) / r }
                toRender.mapPoints(pts)
                Matrix().also { badge.toRender.invert(it) }.mapPoints(pts)
                BooleanArray(size * size) { i -> pts[2 * i] * pts[2 * i] + pts[2 * i + 1] * pts[2 * i + 1] <= 1f }
            }
            if (layered) RimLayers.split(out, faceSize / 2f, key.view, skip).let { Disc(RimLayers.round(it.spokes), toRender, RimLayers.round(it.still), logo) }
            else {
                val shade = if (luxury) RimLayers.extractLuxuryShade(out) else null
                Disc(RimLayers.round(out), toRender, shade = shade, fixedLight = luxury)
            }
        }
    } catch (e: Exception) { app.mg4dash.system.Log.w("CarMotion", "wheels: ${e.message}"); emptyList() }

    /** Sample only the wheel's neighbourhood. The inverse perspective is only valid near that wheel. */
    private fun cutDisc(pic: Bitmap, s: Float, rim: Rim, toRender: Matrix,
        n: Int = (2 * maxOf(rim.a, rim.b) * s).toInt().coerceAtLeast(2), cropSize: Int = n): Bitmap {
        val r = n / 2f
        val reach = cropSize / 2f + 2f
        val x = rim.ex * s
        val y = rim.ey * s
        val left = floor(x - reach).toInt().coerceAtLeast(0)
        val top = floor(y - reach).toInt().coerceAtLeast(0)
        val right = ceil(x + reach).toInt().coerceAtMost(pic.width)
        val bottom = ceil(y + reach).toInt().coerceAtMost(pic.height)
        val crop = Bitmap.createBitmap(pic, left, top, right - left, bottom - top)
        val discToCrop = Matrix().apply {
            setTranslate(-r, -r)
            postScale(1f / r, 1f / r)
            postConcat(toRender)
            postScale(s, s)
            postTranslate(-left.toFloat(), -top.toFloat())
        }
        val inverse = Matrix()
        check(discToCrop.invert(inverse))
        val out = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(crop, inverse, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    // The indicators: on the visible (left) side a short stroke with a little glow, on the far side a faint halo

    /** A stroke from ([x1], [y1]) to ([x2], [y2]), [w] wide, render pixels. */
    private class Stroke(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val w: Float)

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = STROKE
    }

    private class Halo(val x: Float, val y: Float, val rx: Float, val ry: Float, val rot: Float, val strength: Float)

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gradient = RadialGradient(0f, 0f, 1f, intArrayOf(AMBER, AMBER and 0x88FFFFFF.toInt(), AMBER and 0x00FFFFFF),
        floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
    private val core = RadialGradient(0f, 0f, 1f, intArrayOf(0xFFFFC870.toInt(), AMBER, AMBER and 0x00FFFFFF),
        floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)

    private fun scale(): Float {
        val view = if (threeQuarter) PaintShop.View.Q34 else PaintShop.View.SIDE
        return box.width() / PaintShop.meta(context).getValue(view).w
    }

    /**
     * [list] in [color]: a short glow (two wider, faint passes) then the stroke itself, no blur (drawn by the GPU). [soft]
     * (all the lamps): many passes fading out from a lighter heart, so the light seems to come out of the lamp.
     */
    private fun drawStrokes(c: Canvas, list: List<Stroke>, color: Int, soft: Boolean = false) {
        val k = scale()
        val passes = if (!soft) GLOW_PASSES + (1f to STROKE_ALPHA) else if (color == BRAKE) SOFT_PASSES else INDICATOR_PASSES
        for (st in list) {
            strokePaint.color = color
            for ((wide, a) in passes) {
                strokePaint.strokeWidth = st.w * k * wide; strokePaint.alpha = (a * 255).toInt()
                c.drawLine(box.left + st.x1 * k, box.top + st.y1 * k, box.left + st.x2 * k, box.top + st.y2 * k, strokePaint)
            }
            if (soft) {
                strokePaint.color = if (color == BRAKE) BRAKE_HEART else SOFT_HEART; strokePaint.strokeWidth = st.w * k * SOFT_HEART_W; strokePaint.alpha = ((if (color == BRAKE) SOFT_HEART_A else INDICATOR_HEART_A) * 255).toInt()
                c.drawLine(box.left + st.x1 * k, box.top + st.y1 * k, box.left + st.x2 * k, box.top + st.y2 * k, strokePaint)
            }
        }
    }

    private fun drawHalos(c: Canvas) {
        val k = scale()
        drawStrokes(c, strokes(threeQuarter, signal), STROKE, soft = true)
        haloPaint.shader = gradient; corePaint.shader = core
        for (h in halos(threeQuarter, signal)) {
            c.save()
            c.translate(box.left + h.x * k, box.top + h.y * k)
            c.rotate(h.rot)
            // A soft glow, not a big halo (19:06): a narrow light, a faint spread around it
            haloPaint.alpha = (h.strength * GLOW * 255).toInt()
            c.save(); c.scale(h.rx * k * 1.8f, h.ry * k * 1.3f); c.drawCircle(0f, 0f, 1f, haloPaint); c.restore()
            corePaint.alpha = (h.strength * CORE * 255).toInt()
            c.scale(h.rx * k, h.ry * k); c.drawCircle(0f, 0f, 1f, corePaint)
            c.restore()
        }
    }

    companion object {
        private const val MAX_CUT_ATTEMPTS = 3
        private const val CUT_RETRY_MS = 500L
        /** Half a blink: on, then off. */
        const val BLINK_MS = 400L
        const val FRAME_MS = 33L
        /** The wheels' turn per km/h, in degrees a second, up to [MAX_DEG_S] (from 50 km/h). */
        const val DEG_PER_KMH = 10.8f
        /** At most 1.5 turns a second: 18° a frame, well under a spoke's gap, so the wheels never seem to turn back. */
        const val MAX_DEG_S = 540f
        private const val BLUR_FROM = 30f * DEG_PER_KMH

        /** Fade the spoke detail as the eased rotation approaches the display's speed cap, in either direction. */
        internal fun blurFraction(degreesPerSecond: Float): Float =
            ((abs(degreesPerSecond) - BLUR_FROM) / (MAX_DEG_S - BLUR_FROM)).coerceIn(0f, 1f)
        /** Under this the car stands: the wheels stop at once. */
        const val STILL_KMH = .5f
        const val AMBER = 0xFFFFA21F.toInt()
        /** The far side's faint halos: the spread and the light itself, both well under full (19:06: not too intense). */
        private const val GLOW = .45f
        private const val CORE = .75f
        /**
         * The near side's strokes, "the middle ground" (19:21): a clear orange at 85 %, a short glow around it. the owner
         * 22:14, "a little more halo, but not too much": the glow 1.5 times wider and about 45 % (35 % before).
         */
        const val STROKE = 0xFFFF9F1C.toInt()
        const val STROKE_ALPHA = .85f
        internal val GLOW_PASSES = listOf(5.1f to .22f, 3.3f to .27f)
        /**
         * the owner 08/12 15:19, "more diffuse, less sharp, as if it really came out of the lamps": the indicators' light in
         * fourteen passes, from 6 times the stroke's width and faint to its own width and denser (about 88 % in the
         * middle), so its edge fades out with no step, and a thin lighter heart. The stop lights alike, with their own heart.
         */
        internal val SOFT_PASSES = List(14) { i -> 6f * Math.pow(.87, i.toDouble()).toFloat() to .03f + .017f * i }
        /**
         * the owner 08/12 18:46, "more of a halo than a sharp bar, a little more than today, and a little more discreet": the
         * indicators' passes start wider (7.5 times the stroke) and stay a little fainter, their heart dimmer. The stop
         * lights keep [SOFT_PASSES].
         */
        internal val INDICATOR_PASSES = List(14) { i -> 7.5f * Math.pow(.85, i.toDouble()).toFloat() to .026f + .0145f * i }
        const val INDICATOR_HEART_A = .3f
        const val SOFT_HEART = 0xFFFFC870.toInt()
        const val SOFT_HEART_W = .55f
        const val SOFT_HEART_A = .45f
        const val BRAKE_HEART = 0xFFFF7A60.toInt()
        /** The stop lights (22:13): a clear red, not pinkish, drawn as the indicators (same stroke, same glow). */
        const val BRAKE = 0xFFFF1A0E.toInt()
        /** The brake pedal's pressure (0x2140159d, seen 4425 to 4500 pressed, 0 released): pressed above, released under. */
        const val BRAKE_ON = 300
        const val BRAKE_OFF = 100

        /** The stop lights from the pedal's pressure, with [was] their state before: between the two thresholds, unchanged. */
        fun brakeOf(pressure: Int?, was: Boolean): Boolean = when {
            pressure == null -> false
            pressure > BRAKE_ON -> true
            pressure < BRAKE_OFF -> false
            else -> was
        }
        /** How fast the wheels' turning speed follows a new speed read, °/s² (0 → 30 km/h in about half a second). */
        const val ACCEL = 720f
        /** The disc on the rim's lip: the whole rim turns, never the tyre nor the arch around it. */
        private const val RIM_EDGE = .99f
        private const val LUX_FRONT_REACH = 1.02f
        /** In profile, car.json's circle just inside the lip (checked on the renders: no wobble). */
        private const val SIDE_EDGE = .97f
        /** The three-quarter XPower artwork has spoke tips up to 5% outside the fitted ellipse. Include their soft edges. */
        private const val XPOWER_TIP_MARGIN = .07f
        /** The open rims whose spokes turn in front of a fixed brake. */
        internal val BRAKE_WHEELS = setOf(PaintShop.Wheel.XP18.id)
        /** One thread for all cars' wheels: cut once per picture, never on the main thread. */
        private val CUTTER = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "wheels").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
        /**
         * The three-quarter view's rim lips (aero17), fitted on the render (07/12): centre x, y, half axes along the tilt
         * and across it, tilt in degrees. Its car.json circles (rx, ry, no tilt) left the lip wobbling when turned.
         * The front one fitted again on 08/12 (10:04, a still piece at the top of the rim): placed so that the rim
         * turned by one spoke's gap (72°) matches the still render, its size the lip's inner edge.
         */
        /**
         * Three-quarter view, the turning centre on each wheel's own render (08/12, the owner 13:29: the logo must turn on
         * itself): car.json's hub moved by this (front x, y, rear x, y; render pixels) onto the badge's centre, measured on
         * the render as the point its ring is symmetric about. The 18-inch rims, more dished, have it further off.
         * The xp18's spokes turn about their own centre (fitted by one gap, 72°), its logo apart ([Q34_LOGO]).
         */
        private val Q34_HUB = mapOf(
            PaintShop.Wheel.XP18.id to floatArrayOf(-.9f, -1.1f, -1f, -1f),
            PaintShop.Wheel.LUX18.id to floatArrayOf(-2.95f, -.9f, -3.5f, -.6f),
            PaintShop.Wheel.AERO17.id to floatArrayOf(.35f, .1f, .3f, 0f),
            PaintShop.Wheel.STEEL16.id to floatArrayOf(.25f, .1f, .4f, .1f),
        )
        /**
         * The xp18's logo sits deep in its hub, behind the spokes' plane: in three-quarter view its centre (measured on the
         * render, from car.json's hub) is 3 px off the spokes' turning centre, so it turns as a patch of its own.
         */
        private val Q34_LOGO = mapOf(PaintShop.Wheel.XP18.id to floatArrayOf(-3.9f, -1.4f, -4.6f, -1.2f))
        /** The logo's patch: this much of the lip's half axes (the logo's octagon with a little of the hub around it). */
        private const val LOGO_SIZE = .1f

        private val Q34_RIMS = listOf(
            floatArrayOf(632.55f, 529.59f, 70.47f, 84.07f, 17.91f),
            floatArrayOf(1336.6f, 438.82f, 49.94f, 70.61f, 11.08f),
        )

        /** A rim: its lip's ellipse (centre [ex], [ey], half axes [a] along [tilt] degrees and [b]) and its hub. */
        internal class Rim(val ex: Float, val ey: Float, val a: Float, val b: Float, val tilt: Float, val hx: Float, val hy: Float,
            /** A logo turning on its own: its centre and its size in the lip's (render pixels, fraction of the lip). */
            val logo: FloatArray? = null)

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

        /**
         * 0x21409326 as read: 1 left, 2 right. Its 3 (hazard lights) is kept for a firmware that gives it: on the MG4's
         * (07/12) the hazard lights are in no property at all.
         */
        fun signalOf(turn: Int?): Signal = when {
            turn == 3 -> Signal.HAZARD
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

        // Where the owner marked them on a card's capture (19:21), carried onto the renders by the wheels' centres (s0 1840 × 680,
        // q0 1600 × 720): the black vertical slot under the headlight, the light seam under the mirror's shell; the rear one
        // (08/12 14:27) along the lamp's red bar, on its slats in profile and down the tail's edge in three-quarter
        // the owner 08/12 18:46, on the renders: in profile the rear one lights the lamp's first four slats under its corner, each
        // along its slat, the lower ones dark; in three-quarter a shorter bar just on the body's edge; the front one along
        // the thin light seam between the two black parts, from under the bend nearly to the tip. One list per lamp.
        private val SIDE_LEFT_LAMPS = listOf(
            listOf(Stroke(144f, 409f, 186f, 499f, 5.5f)),
            listOf(Stroke(668.8f, 203.7f, 745.3f, 203.7f, 6.5f)),
            listOf(
                Stroke(1736f, 227f, 1747f, 223.5f, 4f),
                Stroke(1729f, 237.5f, 1742f, 233.5f, 4f),
                Stroke(1721f, 248f, 1736f, 244f, 4f),
                Stroke(1716f, 258f, 1731f, 254.5f, 4f),
            ),
        )
        private val Q34_LEFT_LAMPS = listOf(
            listOf(Stroke(401f, 462f, 446.5f, 540f, 5.5f)),
            listOf(Stroke(825.3f, 249f, 909.6f, 249f, 6f)),
            listOf(Stroke(1429f, 239f, 1431.5f, 208f, 6f)),
        )
        // The stop lights: the red of the near rear lamp, measured on the renders (07/12): in profile its diagonal bar and its
        // upper bar to the tip, in three-quarter its vertical bar and its top. The third stop light does not show on them.
        private val SIDE_BRAKE = listOf(
            Stroke(1668f, 295f, 1711f, 223f, 10f),
            Stroke(1702f, 212f, 1775f, 201f, 7f),
        )
        private val Q34_BRAKE = listOf(
            Stroke(1416f, 274f, 1428f, 211f, 8f),
            Stroke(1405f, 215f, 1427f, 209f, 6f),
        )
        private fun brakeStrokes(q: Boolean) = if (q) Q34_BRAKE else SIDE_BRAKE

        // The far side, unchanged since 19:06: x, y, radii, rotation, strength
        private val SIDE_RIGHT = listOf(
            Halo(58f, 430f, 6f, 30f, 0f, .4f),        // beyond the nose
            Halo(1768f, 212f, 20f, 24f, 0f, .4f),     // beyond the tail
        )
        private val Q34_RIGHT = listOf(
            Halo(163f, 468f, 5f, 26f, -8f, .7f),      // the far one, at the bumper's corner beside the plate
        )

        private fun lamps(q: Boolean, s: Signal): List<List<Stroke>> =
            if (s == Signal.LEFT || s == Signal.HAZARD) (if (q) Q34_LEFT_LAMPS else SIDE_LEFT_LAMPS) else emptyList()

        private fun strokes(q: Boolean, s: Signal): List<Stroke> = lamps(q, s).flatten()

        private fun halos(q: Boolean, s: Signal): List<Halo> =
            if (s == Signal.RIGHT || s == Signal.HAZARD) (if (q) Q34_RIGHT else SIDE_RIGHT) else emptyList()

        /** How many lights [s] shows in the view (tests). */
        internal fun haloCount(q: Boolean, s: Signal) = lamps(q, s).size + halos(q, s).size
    }
}
