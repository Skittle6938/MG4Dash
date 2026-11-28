package app.mg4dash.showroom

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import app.mg4dash.R
import app.mg4dash.ui.Themes

/**
 * The doors and windows' commands, on the right of the Vehicle page's car (validated mock-up, 28/11): a round padlock
 * button (a touch locks or unlocks) and its word, then a vertical toggle (up chevron = close all, down = open all)
 * with four small tiles showing each window, and its word. Active states (unlocked, a window open) in the accent
 * colour chosen in the app.
 */
@SuppressLint("ViewConstructor")
class OpeningsColumn(context: Context, private val onLock: () -> Unit, private val onWindows: (open: Boolean) -> Unit) : View(context) {
    /** Doors locked; null = unknown (the button stays, its word is "—"). */
    var locked: Boolean? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Each window's opening, FL FR RL RR (0 closed, 1 open, null unknown). */
    var windows: List<Float?> = listOf(null, null, null, null)
        set(v) { if (field != v) { field = v; invalidate() } }

    /** False where the car offers no windows API (SWI68 R46): only the padlock stays. */
    var windowsShown = true
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }

    private val d = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    private fun dp(v: Float) = v * d
    private val light = Themes.isLight(context)
    private val accent = Themes.select(context)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 13f * sp }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(dp(14f), BlurMaskFilter.Blur.NORMAL) }
    private val path = Path()
    private val r = RectF()

    private val lockSize = dp(58f)
    private val toggleW = dp(58f)
    private val chevronH = dp(54f)
    private val tilesH = dp(44f)
    private val lockTop get() = dp(14f)    // room for the halo
    private val lockWordY get() = lockTop + lockSize + dp(6f) + text.textSize
    private val toggleTop get() = lockWordY + dp(16f) + dp(4f)
    private val toggleBottom get() = toggleTop + chevronH * 2 + tilesH
    private val windowsWordY get() = toggleBottom + dp(6f) + text.textSize

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }   // the halo's blur

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(dp(88f).toInt(), ((if (windowsShown) windowsWordY else lockWordY) + dp(10f)).toInt())
    }

    private fun color(id: Int) = Themes.color(context, id)
    private fun withAlpha(c: Int, a: Float) = Color.argb((Color.alpha(c) * a).toInt(), Color.red(c), Color.green(c), Color.blue(c))

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val unlocked = locked == false
        val bg = withAlpha(color(R.color.panel_raised), .9f)
        val border = color(R.color.panel_border)
        val icon = if (light) color(R.color.text_value) else 0xFFE8EEF8.toInt()

        // Padlock button
        val lcy = lockTop + lockSize / 2
        if (unlocked) { halo.color = withAlpha(accent, .32f); canvas.drawCircle(cx, lcy, lockSize / 2, halo) }
        fill.color = bg; canvas.drawCircle(cx, lcy, lockSize / 2, fill)
        line.strokeWidth = dp(1.5f); line.color = if (unlocked) accent else border
        canvas.drawCircle(cx, lcy, lockSize / 2 - line.strokeWidth / 2, line)
        drawPadlock(canvas, cx, lcy, if (unlocked) accent else icon, open = unlocked)
        text.color = if (unlocked) accent else color(R.color.text_sub)
        canvas.drawText(context.getString(when (locked) { true -> R.string.vh_locked; false -> R.string.vh_unlocked; null -> R.string.vh_doors }), cx, lockWordY, text)

        if (!windowsShown) return
        // Windows toggle
        r.set(cx - toggleW / 2, toggleTop, cx + toggleW / 2, toggleBottom)
        fill.color = bg; canvas.drawRoundRect(r, dp(29f), dp(29f), fill)
        line.strokeWidth = dp(1.5f); line.color = border
        r.inset(line.strokeWidth / 2, line.strokeWidth / 2); canvas.drawRoundRect(r, dp(29f), dp(29f), line)
        chevron(canvas, cx, toggleTop + chevronH / 2 + dp(4f), up = true, color = icon)
        chevron(canvas, cx, toggleBottom - chevronH / 2 - dp(4f), up = false, color = icon)
        // The four tiles: FL FR / RL RR, filled from the bottom by the closed part
        val tw = dp(10f); val th = dp(16f); val gx = dp(5f); val gy = dp(4f)
        val left = cx - tw - gx / 2; val top = toggleTop + chevronH + (tilesH - (th * 2 + gy)) / 2
        windows.forEachIndexed { i, p ->
            val x = left + (i % 2) * (tw + gx); val y = top + (i / 2) * (th + gy)
            r.set(x, y, x + tw, y + th)
            val closed = 1f - (p ?: 0f).coerceIn(0f, 1f)
            if (closed > 0f) {
                fill.color = 0xFFDCEBFF.toInt()
                canvas.save(); canvas.clipRect(x, y + th * (1f - closed), x + tw, y + th)
                canvas.drawRoundRect(r, dp(3f), dp(3f), fill); canvas.restore()
            }
            line.strokeWidth = dp(1.5f); line.color = 0xFF8C9AB5.toInt()
            canvas.drawRoundRect(r, dp(3f), dp(3f), line)
        }
        text.color = if (openCount(windows) > 0) accent else color(R.color.text_sub)
        canvas.drawText(windowsWord(context, windows), cx, windowsWordY, text)
    }

    /** A padlock: body 16 x 12 dp and shackle, on 26 dp, 1.8 dp stroke; [open]: the shackle lifted off on the right. */
    private fun drawPadlock(c: Canvas, cx: Float, cy: Float, color: Int, open: Boolean) {
        line.color = color; line.strokeWidth = dp(1.8f); line.strokeCap = Paint.Cap.ROUND
        r.set(cx - dp(8f), cy - dp(2f), cx + dp(8f), cy + dp(10f)); c.drawRoundRect(r, dp(2.5f), dp(2.5f), line)
        path.reset()
        val sx = cx - dp(5f); val ex = cx + dp(5f); val base = cy - dp(2f); val topY = cy - dp(10f)
        path.moveTo(sx, base); path.lineTo(sx, topY + dp(5f))
        path.arcTo(RectF(sx, topY, ex, topY + dp(10f)), 180f, 180f)
        path.lineTo(ex, if (open) topY + dp(5f) else base)
        c.drawPath(path, line)
        fill.color = color; c.drawCircle(cx, cy + dp(4f), dp(1.4f), fill)
    }

    private fun chevron(c: Canvas, cx: Float, cy: Float, up: Boolean, color: Int) {
        line.color = color; line.strokeWidth = dp(2f); line.strokeCap = Paint.Cap.ROUND; line.strokeJoin = Paint.Join.ROUND
        val s = dp(6f); val dy = if (up) -s / 2 else s / 2
        path.reset(); path.moveTo(cx - s, cy - dy); path.lineTo(cx, cy + dy); path.lineTo(cx + s, cy - dy)
        c.drawPath(path, line)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) return true
        if (e.action != MotionEvent.ACTION_UP) return super.onTouchEvent(e)
        val y = e.y
        when {
            y in 0f..(lockTop + lockSize + dp(8f)) -> { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); onLock() }
            !windowsShown -> { }
            y in toggleTop..(toggleTop + chevronH) -> { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); onWindows(false) }
            y in (toggleBottom - chevronH)..toggleBottom -> { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); onWindows(true) }
        }
        return true
    }

    companion object {
        const val OPEN_AT = .02f
        fun openCount(windows: List<Float?>) = windows.count { (it ?: 0f) >= OPEN_AT }
        /** "Windows" when all closed, else "1 open" / "n open". */
        fun windowsWord(c: Context, windows: List<Float?>): String = when (val n = openCount(windows)) {
            0 -> c.getString(R.string.vh_windows)
            1 -> c.getString(R.string.vh_windows_open_one)
            else -> c.getString(R.string.vh_windows_open_n, n)
        }
    }
}
