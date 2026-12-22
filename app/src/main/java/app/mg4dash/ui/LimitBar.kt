package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import app.mg4dash.R

/** The battery in a 28 dp bar: green, orange below 30 %, red below 15 %, with a line at the charge limit ([LimitDrag]). */
class LimitBar(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val off = Themes.color(context, R.color.gauge_off)
    private val mark = Themes.color(context, R.color.text_value)
    private val area = RectF()
    private var soc = 0; private var charging = false; private var colour: Int? = null
    val drag = LimitDrag(this) { area.apply { set(0f, (this@LimitBar.height - BAR * d) / 2, this@LimitBar.width.toFloat(), (this@LimitBar.height + BAR * d) / 2) } }

    /** [tint]: the fill's colour, else the level's. [movable]: [limit] is the car's, slid with a finger. */
    fun show(soc: Int?, limit: Int?, charging: Boolean, tint: Int? = null, movable: Boolean = false) {
        if (this.soc == (soc ?: 0) && drag.limit == limit && this.charging == charging && colour == tint && drag.movable == (movable && limit != null)) return
        this.soc = soc ?: 0; this.charging = charging; colour = tint
        drag.show(limit, movable)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val h = BAR * d; val top = (height - h) / 2; val w = width.toFloat(); val r = h / 2
        val x = drag.x; val half = drag.width / 2
        c.save()
        if (drag.movable) c.clipOutRect(x - half - drag.space, 0f, x + half + drag.space, height.toFloat())
        paint.color = off
        c.drawRoundRect(0f, top, w, top + h, r, r, paint)
        if (soc > 0) {
            paint.color = colour ?: Themes.color(context, when { charging || soc >= 30 -> R.color.accent_energy; soc >= 15 -> R.color.accent_heat; else -> R.color.accent_danger })
            c.drawRoundRect(0f, top, maxOf(w * soc / 100, h), top + h, r, r, paint)
        }
        c.restore()
        if (drag.limit == null) return
        paint.color = mark
        c.drawRoundRect(x - half, 0f, x + half, height.toFloat(), half, half, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean = drag.touch(e)

    /** The touches on [card] around the bar, which nothing else takes, reach the handle too: a finger is taller than the bar. */
    @SuppressLint("ClickableViewAccessibility")
    fun reachedFrom(card: View) = card.setOnTouchListener { v, e ->
        val a = IntArray(2).also { v.getLocationInWindow(it) }; val b = IntArray(2).also { getLocationInWindow(it) }
        val here = MotionEvent.obtain(e).apply { offsetLocation((a[0] - b[0]).toFloat(), (a[1] - b[1]).toFloat()) }
        drag.touch(here).also { here.recycle() }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) { super.onVisibilityAggregated(isVisible); if (!isVisible) drag.letGo() }

    companion object {
        /** The bar, and with its line, which is taller. */
        private const val BAR = 28; const val HEIGHT = 40
    }
}
