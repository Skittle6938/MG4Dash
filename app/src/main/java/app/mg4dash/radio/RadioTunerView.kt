package app.mg4dash.radio

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.text.TextPaint
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Scroller
import app.mg4dash.R
import app.mg4dash.ui.Fonts
import app.mg4dash.ui.Soft
import app.mg4dash.ui.Themes
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * FM / AM sliding frequency dial ported from MG4Radio's Tuner.java:
 * fixed center needle, sliding ruler with fling inertia, favorite dots, floating frequency bubble.
 */
internal class RadioTunerView(context: Context) : View(context) {
    companion object {
        private const val HOLD_MS = 1_500L
        private const val STEP_MS = 350L
        private val FM_MHZ = Array(22) { (87 + it).toString() }
    }

    var onTune: ((Int) -> Unit)? = null
    var interactive: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (!value) cancel()
        }

    private val d = resources.displayMetrics.density
    private val colIcon = Themes.color(context, R.color.text_value)
    private val colLine = Themes.color(context, R.color.panel_border)
    private val colSub = Themes.color(context, R.color.text_sub)
    private val colAccent = Soft.lit(context, Themes.color(context, R.color.accent_action))
    private val colOnAction = if (Soft.on(context)) Soft.onLit(context, Themes.color(context, R.color.on_action)) else RadioLogoHelper.glyphOn(colAccent)

    private var am = false
    private var minF = 87_500
    private var maxF = 108_000
    private var stepF = 100
    private var at = -1f
    private var aim = -1
    private var heldUntil = 0L
    private var favorites: List<Int> = emptyList()

    private val mark = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Fonts.medium
        textSize = 20f * d
        color = colSub
        textAlign = Paint.Align.CENTER
        fontFeatureSettings = "tnum"
    }
    private val scroller = Scroller(context)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var speed: VelocityTracker? = null
    private var downX = 0f
    private var downAt = 0f
    private var dragging = false
    private var flung = false

    private val bubble = Bubble()
    private var host: ViewGroup? = null
    private val meLoc = IntArray(2)
    private val hostLoc = IntArray(2)
    private var bubbleAim = -1
    private var bubbleAm = false

    fun setAm(on: Boolean) {
        if (on == am) return
        am = on
        minF = if (am) 522 else 87_500
        maxF = if (am) 1710 else 108_000
        stepF = if (am) 9 else 100
        at = -1f; aim = -1; heldUntil = 0L
        scroller.forceFinished(true)
        flung = false; dragging = false
        removeCallbacks(settle)
        hideBubble()
        invalidate()
    }

    fun setFavorites(f: List<Int>) {
        if (f == favorites) return
        favorites = f
        invalidate()
    }

    fun setValue(khz: Int) {
        if (khz <= 0 || am != (khz < 30_000) || isBusy()) return
        val clamped = khz.coerceIn(minF, maxF)
        if (clamped == at.roundToInt() && scroller.isFinished) return
        if (interactive && SystemClock.uptimeMillis() < heldUntil) return
        if (at >= 0f && isShown && abs(clamped - at) * px() < 3f * width) {
            if (!scroller.isFinished && scroller.finalX == xOf(clamped.toFloat())) return
            scroller.startScroll(xOf(at), 0, xOf(clamped.toFloat()) - xOf(at), 0, 300)
        } else {
            scroller.forceFinished(true)
            at = clamped.toFloat()
        }
        invalidate()
    }

    fun isBusy(): Boolean = dragging || flung || aim >= 0

    fun step(dir: Int) {
        if (at < 0f) return
        val from = if (aim >= 0) aim else snap(at)
        dragging = false; flung = false
        aim = (from + dir * stepF).coerceIn(minF, maxF)
        scroller.forceFinished(true)
        scroller.startScroll(xOf(at), 0, xOf(aim.toFloat()) - xOf(at), 0, 120)
        showBubble()
        removeCallbacks(settle)
        postDelayed(settle, STEP_MS)
        invalidate()
    }

    fun hold() { removeCallbacks(settle) }

    fun release() {
        if (aim < 0) return
        removeCallbacks(settle)
        postDelayed(settle, STEP_MS)
    }

    fun cancel() {
        removeCallbacks(settle)
        scroller.forceFinished(true)
        endSpeed()
        aim = -1; heldUntil = 0L; dragging = false; flung = false
        hideBubble()
        invalidate()
    }

    private val settle = Runnable {
        val khz = aim
        aim = -1; flung = false; dragging = false
        hideBubble()
        if (khz < 0) return@Runnable
        scroller.forceFinished(true)
        at = khz.toFloat()
        heldUntil = SystemClock.uptimeMillis() + HOLD_MS
        invalidate()
        onTune?.invoke(khz)
    }

    private fun px(): Float = (if (am) 1.0f else 0.09f) * d
    private fun xOf(khz: Float): Int = ((khz - minF) * px()).roundToInt()
    private fun snap(khz: Float): Int = (minF + ((khz - minF) / stepF).roundToInt() * stepF).coerceIn(minF, maxF)

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        at = (minF + scroller.currX / px()).coerceIn(minF.toFloat(), maxF.toFloat())
        if (flung) {
            aim = snap(at)
            showBubble()
            if (scroller.isFinished) {
                aim = snap(minF + scroller.finalX / px())
                post(settle)
            }
        } else if (scroller.isFinished) {
            at = snap(at).toFloat()
        }
        postInvalidateOnAnimation()
    }

    override fun onDraw(c: Canvas) {
        val w = width
        if (at < 0f || w <= 0) return
        val k = px(); val mid = w / 2f; val y0 = height / 2f - 40f * d
        val labelY = y0 + 20f * d - (label.ascent() + label.descent()) / 2f
        val small = if (am) 20 else 100
        val medium = if (am) 100 else 500
        val big = if (am) 100 else 1000
        val first = (floor((at - mid / k) / small) * small).toInt()
        val last = (ceil((at + mid / k) / small) * small).toInt()
        val lo = maxOf(first, if (am) 520 else 87_500)
        val hi = minOf(last, if (am) 1710 else 108_000)
        var f = lo
        while (f <= hi) {
            val x = mid + (f - at) * k
            val top = f % big == 0
            mark.color = edge(if (top) colIcon else colLine, x, w)
            val tickH = when { top -> 22f * d; f % medium == 0 -> 16f * d; else -> 10f * d }
            c.drawRect(x - d, y0 + 38f * d, x + d, y0 + 38f * d + tickH, mark)
            if (top) {
                val mhz = f / 1000
                val s = if (am) f.toString() else if (mhz in 87..108) FM_MHZ[mhz - 87] else mhz.toString()
                val half = label.measureText(s) / 2f
                val clear = (abs(x - mid) - half) / (8f * d)
                label.color = faded(edge(colSub, if (x < mid) x - half else x + half, w), clear)
                c.drawText(s, x, labelY, label)
            }
            f += small
        }
        for (fav in favorites) {
            if (fav < minF || fav > maxF) continue
            val x = mid + (fav - at) * k
            if (x < 0f || x > w) continue
            mark.color = edge(colAccent, x, w)
            c.drawCircle(x, y0 + 68f * d, 4f * d, mark)
        }
        mark.color = colAccent
        c.drawRoundRect(mid - 2f * d, y0 + 10f * d, mid + 2f * d, y0 + 70f * d, 2f * d, 2f * d, mark)
    }

    private fun edge(color: Int, x: Float, w: Int): Int = faded(color, min(x, w - x) / (0.16f * w))

    private fun faded(color: Int, share: Float): Int {
        if (share >= 1f) return color
        val a = ((color ushr 24) * share.coerceAtLeast(0f)).roundToInt()
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!interactive || at < 0f) return false
        if (speed == null) speed = VelocityTracker.obtain()
        speed!!.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                removeCallbacks(settle)
                scroller.forceFinished(true)
                flung = false
                downX = e.x; downAt = at
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(e.x - downX) < slop) return true
                if (!dragging) { dragging = true; downX = e.x }
                at = (downAt - (e.x - downX) / px()).coerceIn(minF.toFloat(), maxF.toFloat())
                aim = snap(at)
                showBubble()
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                speed?.computeCurrentVelocity(1000)
                val v = if (dragging) speed?.xVelocity ?: 0f else 0f
                endSpeed()
                flung = true
                if (dragging && abs(v) > 300f * d) {
                    scroller.fling(xOf(at), 0, (-v).roundToInt(), 0, 0, xOf(maxF.toFloat()), 0, 0)
                    scroller.finalX = xOf(snap(minF + scroller.finalX / px()).toFloat())
                } else {
                    val to = if (dragging) at else at + (e.x - width / 2f) / px()
                    scroller.startScroll(xOf(at), 0, xOf(snap(to).toFloat()) - xOf(at), 0, if (dragging) 120 else 300)
                }
                dragging = false
                aim = snap(minF + scroller.finalX / px())
                showBubble()
                postInvalidateOnAnimation()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                endSpeed(); dragging = false; aim = -1; hideBubble(); invalidate()
                return true
            }
        }
        return true
    }

    private fun endSpeed() {
        speed?.recycle(); speed = null
    }

    private fun showBubble() {
        if (aim < 0 || !isShown) return
        if (host != null && aim == bubbleAim && am == bubbleAm) return
        if (host == null) {
            val root = rootView?.findViewById<View>(android.R.id.content) as? ViewGroup ?: return
            host = root
            root.overlay.add(bubble)
        }
        val h = host ?: return
        bubbleAim = aim; bubbleAm = am
        getLocationInWindow(meLoc); h.getLocationInWindow(hostLoc)
        bubble.text = "${RadioLogoHelper.frequency(aim, am)} ${RadioLogoHelper.unit(am)}"
        val w = bubble.ink.measureText(bubble.text) + 44f * d
        val cx = meLoc[0] - hostLoc[0] + width / 2f
        val bottom = meLoc[1] - hostLoc[1] - 4f * d
        bubble.setBounds((cx - w / 2f).roundToInt(), (bottom - 68f * d).roundToInt(), (cx + w / 2f).roundToInt(), bottom.roundToInt())
        bubble.invalidateSelf()
    }

    private fun hideBubble() {
        host?.overlay?.remove(bubble)
        host = null; bubbleAim = -1
    }

    override fun onDetachedFromWindow() {
        cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) cancel()
    }

    private inner class Bubble : Drawable() {
        var text = ""
        val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Fonts.medium; textSize = 32f * d; color = colOnAction
            textAlign = Paint.Align.CENTER; fontFeatureSettings = "tnum"
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colAccent }
        private val box = RectF()
        private val tip = Path()

        override fun draw(c: Canvas) {
            val b = bounds
            val t = 10f * d; val x = b.exactCenterX()
            box.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom - t)
            val br = 22f * d
            c.drawRoundRect(box, br, br, fill)
            tip.reset()
            tip.moveTo(x - t, b.bottom - t - 1f)
            tip.lineTo(x, b.bottom.toFloat())
            tip.lineTo(x + t, b.bottom - t - 1f)
            tip.close()
            c.drawPath(tip, fill)
            c.drawText(text, x, box.centerY() - (ink.ascent() + ink.descent()) / 2f, ink)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
