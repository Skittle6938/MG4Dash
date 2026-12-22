package app.mg4dash.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import app.mg4dash.R
import app.mg4dash.energy.ChargeLimit
import kotlin.math.abs
import kotlin.math.ceil

/**
 * The charge limit slid with a finger along a drawn battery (22/12): the Simple home's bars ([LimitBar]) and the car of
 * the Energy pages ([app.mg4dash.showroom.EnergyCar]). Its line is a handle: it goes from one choice to the next, the
 * value in a bubble over the finger, and is [chosen] when the finger leaves. Any other touch is left to the card or page.
 *
 * [track]: the battery in [host]'s pixels, from 0 % on its left to 100 % on its right.
 */
class LimitDrag(private val host: View, private val track: () -> RectF) {
    private val d = host.resources.displayMetrics.density

    /** The limit chosen with the finger, once it left. */
    var chosen: (Int) -> Unit = {}
    /** The limit shown (%), null: none. */
    var limit: Int? = null
        private set
    /** The line is a handle; else only a line. */
    var movable = false
        private set
    /** The value under the finger, null while the handle is not held. */
    var held: Int? = null
        private set
    internal var bubble: Bubble? = null
        private set

    /** The gesture under way started on the handle. */
    private var mine = false
    /** From the handle to the finger, kept while it slides: the handle does not jump under it. */
    private var grab = 0f
    /** The finger's height in [host]. */
    private var finger = 0f
    /** Where the line is drawn (%): it glides from one choice to the next. */
    private var at = 0f
    private var glide: ValueAnimator? = null

    /** What the car has; what the finger holds stays until it leaves. */
    fun show(limit: Int?, movable: Boolean) {
        this.limit = limit; this.movable = movable && limit != null
        if (!this.movable) letGo()
        if (held == null) at = limit?.toFloat() ?: 0f
        describe()
    }
    private fun describe() { host.contentDescription = limit?.takeIf { movable }?.let { host.context.getString(R.string.sh_limit, it) } }

    /** The line's width, larger under the finger, and the space left on each of its sides (a handle only). */
    val width: Float get() = (if (!movable) LINE else if (held == null) HANDLE else HELD) * d
    val space: Float get() = if (movable) SPACE * d else 0f
    /** The line's middle in [host]. */
    val x: Float get() = xOf(at)
    internal val y: Float get() = track().centerY()
    /** The line at [percent], whole at both ends of the battery. */
    internal fun xOf(percent: Float): Float {
        val t = track(); val half = width / 2
        return (t.left + t.width() * percent / 100).coerceIn(t.left + half, maxOf(t.left + half, t.right - half))
    }

    /** A touch of [host]; false: not for the handle. */
    fun touch(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val now = limit
            mine = movable && now != null && abs(e.x - x) <= REACH_X * d && abs(e.y - y) <= REACH_Y * d
            if (!mine) return false
            // The swipe from page to page would take the slide
            host.parent?.requestDisallowInterceptTouchEvent(true)
            grab = e.x - x; finger = e.y
            hold(now!!)
            return true
        }
        if (!mine) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> held?.let { finger = e.y; hold(nearest(e.x - grab, it)) }
            // That finger is gone: another one still there does not go on with its slide
            MotionEvent.ACTION_POINTER_UP -> if (e.actionIndex == 0) release(send = true)
            MotionEvent.ACTION_UP -> { release(send = true); mine = false }
            MotionEvent.ACTION_CANCEL -> { letGo(); mine = false }
        }
        return true
    }

    /** The handle let go without changing the limit: the touch was taken away, or its battery is no longer shown. */
    fun letGo() = release(send = false)

    /**
     * The choice nearest to [x], [now] being the one held: it keeps a little more than its half of the way, not to change
     * as the finger leaves.
     */
    private fun nearest(x: Float, now: Int): Int {
        val t = track(); val percent = (x - t.left) / maxOf(t.width(), 1f) * 100
        return if (abs(now - percent) <= STAY) now else ChargeLimit.CHOICES.minByOrNull { abs(it - percent) }!!
    }

    private fun hold(percent: Int) {
        val before = held
        if (before != percent) {
            held = percent
            if (before == null) bubble = Bubble(host.context).also { it.come(host.rootView as? ViewGroup) }
            else {
                glide?.cancel()
                glide = ValueAnimator.ofFloat(at, percent.toFloat()).apply {
                    duration = GLIDE_MS
                    addUpdateListener { at = it.animatedValue as Float; place(); host.invalidate() }
                    start()
                }
            }
            bubble?.text = "$percent %"
            host.invalidate()
        }
        place()
    }

    /** The bubble's point over the line, clear of the finger. */
    private fun place() {
        val b = bubble ?: return
        val p = IntArray(2).also { host.getLocationInWindow(it) }
        b.translationX = p[0] + x - b.pivotX
        b.translationY = p[1] + minOf(y, finger) - LIFT * d - b.pivotY
    }

    private fun release(send: Boolean) {
        val picked = held ?: return
        val changed = send && picked != limit
        held = null; glide?.cancel()
        if (changed) { limit = picked; describe() }
        at = limit?.toFloat() ?: 0f
        bubble?.leave(); bubble = null
        host.invalidate()
        if (changed) chosen(picked)
    }

    /** "80 %" over the finger, its point (its pivot) down to the handle: over the whole window, the card would cut it. */
    @SuppressLint("ViewConstructor")
    internal class Bubble(context: Context) : View(context) {
        private val d = resources.displayMetrics.density
        private val words = Themes.color(context, R.color.text_value)
        /**
         * On a card, the soft grey behind the Simple home's play button, not the accent, which stood out too much; what it
         * covers is seen a little through it (the owner, 22/12).
         */
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            val grey = ColorUtils.blendARGB(Themes.color(context, R.color.panel) or (0xFF shl 24), words, MediaStyle.SOFT_PLAY / SOLID)
            color = ColorUtils.setAlphaComponent(grey, (255 * SOLID).toInt())
        }
        private val shade = Paint(fill).apply { setShadowLayer(10 * d, 0f, 3 * d, 0x55000000) }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = words; textAlign = Paint.Align.CENTER
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 44f, resources.displayMetrics)
        }
        private val body = 76 * d
        /** Left around it for its shadow. */
        private val room = 16 * d
        private val shape = Path()
        private var over: ViewGroup? = null
        var text = ""
            set(v) { if (field != v) { field = v; invalidate() } }

        init {
            // As wide for "50 %" as for "100 %": its size does not change on the way
            val w = ink.measureText("100 %") + 48 * d; val middle = room + w / 2; val low = room + body; val point = low + 14 * d
            shape.addRoundRect(room, room, room + w, low, 34 * d, 34 * d, Path.Direction.CW)
            // Its point, as round as the rest
            shape.moveTo(middle - 24 * d, low - d); shape.lineTo(middle + 24 * d, low - d)
            shape.cubicTo(middle + 11 * d, low - d, middle + 7 * d, point, middle, point)
            shape.cubicTo(middle - 7 * d, point, middle - 11 * d, low - d, middle - 24 * d, low - d)
            shape.close()
            layout(0, 0, ceil(w + 2 * room).toInt(), ceil(point + room).toInt())
            pivotX = middle; pivotY = point
        }

        override fun onDraw(c: Canvas) {
            // Its shadow around it only: through it, it would darken the grey
            c.save(); c.clipOutPath(shape); c.drawPath(shape, shade); c.restore()
            c.drawPath(shape, fill)
            c.drawText(text, pivotX, room + body / 2 - (ink.descent() + ink.ascent()) / 2, ink)
        }

        fun come(window: ViewGroup?) {
            over = window; window?.overlay?.add(this)
            alpha = 0f; scaleX = .7f; scaleY = .7f
            animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(SHOW_MS).start()
        }
        fun leave() = animate().alpha(0f).setDuration(SHOW_MS).withEndAction { over?.overlay?.remove(this) }.start()
    }

    internal companion object {
        /** The line's width (dp): alone, as a handle, under the finger; the handle's space on each side. */
        private const val LINE = 4f; private const val HANDLE = 8f; private const val HELD = 12f; private const val SPACE = 5f
        /** How far from the handle's middle a finger takes it (dp). */
        const val REACH_X = 60; const val REACH_Y = 48
        /** From the battery's middle, or the finger over it, to the bubble's point (dp). */
        private const val LIFT = 48
        /** How far the finger goes from the choice held before another one takes over (%, one every 10). */
        private const val STAY = 6.5f
        private const val GLIDE_MS = 90L; private const val SHOW_MS = 130L
        /** The bubble's opacity; its figure is whole. */
        internal const val SOLID = .85f
    }
}
