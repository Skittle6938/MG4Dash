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
 * with a Stop button between them that ends every move at once, and its word. Active states (unlocked, a window open) in the accent
 * colour chosen in the app.
 */
@SuppressLint("ViewConstructor")
class OpeningsColumn(context: Context, private val onLock: () -> Unit, private val onWindows: (open: Boolean) -> Unit,
                     private val onStop: () -> Unit = {}, private val compact: Compact? = null,
                     onMemory: ((store: Boolean) -> Unit)? = null) : View(context) {
    /**
     * The home card's column (#171, version 9 of the mock-up): the buttons [buttonPx] wide in a column [widthPx] wide,
     * no word (the drawings tell), the windows' bar down to the bottom of the column with, top to bottom, up, the
     * stored position C, stop, down. C: [onMemory] (a short touch, false: go there; a long press, true: store).
     */
    class Compact(val buttonPx: Float, val widthPx: Int, val onMemory: (store: Boolean) -> Unit = {})

    /** C, the windows' stored position (home card, and the Vehicle page with [onMemory]); null: no C. */
    private val memory: ((Boolean) -> Unit)? = compact?.onMemory ?: onMemory
    /** The Vehicle page's toggle: C between up and stop. */
    private val cH get() = if (memory != null) tilesH else 0f

    /** A position of the windows is stored: C drawn plain, else greyed. */
    var memorySet = false
        set(v) { if (field != v) { field = v; invalidate() } }

    /** Doors locked; null = unknown (the button stays, its word is "—"). */
    var locked: Boolean? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Each window's opening, FL FR RL RR (0 closed, 1 open, null unknown). */
    var windows: List<Float?> = listOf(null, null, null, null)
        set(v) { if (field != v) { field = v; invalidate() } }

    /** A window moving now: the Stop button in the accent colour. */
    var moving = false
        set(v) { if (field != v) { field = v; invalidate() } }

    /** False where the car offers no windows API (SWI68 R46): only the padlock stays. */
    var windowsShown = true
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }

    private val d = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    /** The home card's column: everything at the scale of its buttons. */
    private val k = compact?.let { it.buttonPx / (BUTTON_DP * d) } ?: 1f
    private fun dp(v: Float) = v * d * k
    /** The buttons and their drawings, 25 % bigger than the validated mock-up (28/11). */
    private fun sz(v: Float) = v * d * SCALE * k
    private val light = Themes.isLight(context)
    private val accent = Themes.select(context)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 20f * sp * k }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var haloShader: android.graphics.RadialGradient? = null
    private var haloColor = 0
    private val path = Path()
    private val r = RectF()
    private val arcRect = RectF()

    private val lockSize = dp(BUTTON_DP)
    private val toggleW = dp(BUTTON_DP)
    private val chevronH = sz(54f)
    private val tilesH = sz(44f)
    private val lockTop get() = dp(14f)    // room for the halo
    private val lockWordY get() = lockTop + lockSize + dp(8f) + text.textSize
    private val toggleTop get() = if (compact != null) lockTop + lockSize + dp(16f) else lockWordY + dp(16f) + dp(4f)
    private val toggleBottom get() = toggleTop + chevronH * 2 + tilesH + cH
    private val windowsWordY get() = toggleBottom + dp(8f) + text.textSize

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // The home card gives its column's exact height (the bar reaches the bottom)
        if (compact != null && MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            setMeasuredDimension(compact.widthPx, MeasureSpec.getSize(heightMeasureSpec)); return
        }
        setMeasuredDimension(compact?.widthPx ?: WIDTH_DP.let { dp(it) }.toInt(),
            ((if (windowsShown) windowsWordY else if (compact != null) lockTop + lockSize else lockWordY) + dp(10f)).toInt())
    }

    private fun color(id: Int) = Themes.color(context, id)
    private fun withAlpha(c: Int, a: Float) = Color.argb((Color.alpha(c) * a).toInt(), Color.red(c), Color.green(c), Color.blue(c))

    override fun onDraw(canvas: Canvas) {
        if (compact != null) { drawCompact(canvas); return }
        val cx = width / 2f
        val unlocked = locked == false
        val bg = withAlpha(color(R.color.panel_raised), .9f)
        val border = color(R.color.outline)
        val icon = if (light) color(R.color.text_value) else 0xFFE8EEF8.toInt()

        // Padlock button
        lockButton(canvas, cx, unlocked, bg, border, icon)
        text.color = if (unlocked) accent else color(R.color.text_sub)
        if (compact == null) canvas.drawText(context.getString(when (locked) { true -> R.string.vh_locked; false -> R.string.vh_unlocked; null -> R.string.vh_doors }), cx, lockWordY, text)

        if (!windowsShown) return
        // Windows toggle
        r.set(cx - toggleW / 2, toggleTop, cx + toggleW / 2, toggleBottom)
        fill.color = bg; canvas.drawRoundRect(r, toggleW / 2, toggleW / 2, fill)
        line.strokeWidth = dp(1.5f); line.color = border
        r.inset(line.strokeWidth / 2, line.strokeWidth / 2); canvas.drawRoundRect(r, toggleW / 2, toggleW / 2, line)
        chevron(canvas, cx, toggleTop + chevronH / 2 + dp(4f), up = true, color = icon)
        chevron(canvas, cx, toggleBottom - chevronH / 2 - dp(4f), up = false, color = icon)
        // C, under up (04/12, as on the home card)
        if (memory != null) drawC(canvas, cx, toggleTop + chevronH + cH / 2, icon, border)
        // Stop, between the chevrons (28/11): a filled square, in the accent colour while a window moves
        val sq = sz(14f); val sy = toggleTop + chevronH + cH + tilesH / 2
        fill.color = if (moving) accent else icon
        r.set(cx - sq / 2, sy - sq / 2, cx + sq / 2, sy + sq / 2)
        canvas.drawRoundRect(r, sz(2.5f), sz(2.5f), fill)
        text.color = if (openCount(windows) > 0) accent else color(R.color.text_sub)
        canvas.drawText(windowsWord(context, windows), cx, windowsWordY, text)
    }

    /** A padlock: body 16 x 12 dp and shackle, on 26 dp, 1.8 dp stroke; [open]: the shackle lifted off on the right. */
    private fun drawPadlock(c: Canvas, cx: Float, cy: Float, color: Int, open: Boolean) {
        line.color = color; line.strokeWidth = sz(1.8f); line.strokeCap = Paint.Cap.ROUND
        r.set(cx - sz(8f), cy - sz(2f), cx + sz(8f), cy + sz(10f)); c.drawRoundRect(r, sz(2.5f), sz(2.5f), line)
        path.reset()
        // Open: the shackle lifted and swung out to the left, only its left leg left in the body (28/11)
        val lift = if (open) sz(4f) else 0f
        val swing = if (open) -sz(3f) else 0f
        val sx = cx - sz(5f) + swing; val ex = cx + sz(5f) + swing; val base = cy - sz(2f); val topY = cy - sz(10f) - lift
        if (open) { path.moveTo(cx - sz(5f), base); path.lineTo(sx, topY + sz(5f)) }
        else { path.moveTo(sx, base); path.lineTo(sx, topY + sz(5f)) }
        arcRect.set(sx, topY, ex, topY + sz(10f))
        path.arcTo(arcRect, 180f, 180f)
        path.lineTo(ex, if (open) topY + sz(6f) else base)
        c.drawPath(path, line)
        fill.color = color; c.drawCircle(cx, cy + sz(4f), sz(1.4f), fill)
    }

    private fun chevron(c: Canvas, cx: Float, cy: Float, up: Boolean, color: Int) {
        line.color = color; line.strokeWidth = sz(2f); line.strokeCap = Paint.Cap.ROUND; line.strokeJoin = Paint.Join.ROUND
        val s = sz(6f); val dy = if (up) -s / 2 else s / 2
        path.reset(); path.moveTo(cx - s, cy - dy); path.lineTo(cx, cy + dy); path.lineTo(cx + s, cy - dy)
        c.drawPath(path, line)
    }

    // ── The home card's column ──

    /** The bar's top and bottom, and its four slots: up, C, stop, down. */
    private val barTop get() = lockTop + lockSize + dp(12.8f)
    private val barBottom get() = height - dp(1f)
    private fun slot(i: Int) = barTop + (barBottom - barTop) * (i + .5f) / 4f
    private val cText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = app.mg4dash.ui.Fonts.mediumBold }

    /** The padlock's round button: a hardware-accelerated radial halo when unlocked, the fill, its ring and the padlock. */
    private fun lockButton(canvas: Canvas, cx: Float, unlocked: Boolean, bg: Int, border: Int, icon: Int) {
        val lcy = lockTop + lockSize / 2
        if (unlocked) {
            val outer = lockSize / 2f + dp(14f)
            if (haloShader == null || haloColor != accent) {
                haloColor = accent
                haloShader = android.graphics.RadialGradient(0f, 0f, 1f,
                    intArrayOf(withAlpha(accent, .40f), withAlpha(accent, .14f), withAlpha(accent, 0f)),
                    floatArrayOf(0f, 0.55f, 1f), android.graphics.Shader.TileMode.CLAMP)
                halo.shader = haloShader
            }
            canvas.save()
            canvas.translate(cx, lcy)
            canvas.scale(outer, outer)
            canvas.drawCircle(0f, 0f, 1f, halo)
            canvas.restore()
        }
        fill.color = bg; canvas.drawCircle(cx, lcy, lockSize / 2, fill)
        line.strokeWidth = dp(1.5f); line.color = if (unlocked) accent else border
        canvas.drawCircle(cx, lcy, lockSize / 2 - line.strokeWidth / 2, line)
        drawPadlock(canvas, cx, lcy, if (unlocked) accent else icon, open = padlockOpen(locked))
    }

    private fun drawCompact(canvas: Canvas) {
        val cx = width / 2f
        val unlocked = locked == false
        // Opaque: the plug's film may pass behind the column (home card, 04/12)
        val bg = color(R.color.panel_raised) or 0xFF000000.toInt()
        val border = color(R.color.outline)
        val icon = if (light) color(R.color.text_value) else 0xFFE8EEF8.toInt()
        lockButton(canvas, cx, unlocked, bg, border, icon)
        if (!windowsShown) return
        r.set(cx - toggleW / 2, barTop, cx + toggleW / 2, barBottom)
        fill.color = bg; canvas.drawRoundRect(r, toggleW / 2, toggleW / 2, fill)
        line.strokeWidth = dp(1.5f); line.color = border
        r.inset(line.strokeWidth / 2, line.strokeWidth / 2); canvas.drawRoundRect(r, toggleW / 2, toggleW / 2, line)
        chevron(canvas, cx, slot(0), up = true, color = icon)
        drawC(canvas, cx, slot(1), icon, border)
        val sq = sz(14f); val sy = slot(2)
        fill.color = if (moving) accent else icon
        r.set(cx - sq / 2, sy - sq / 2, cx + sq / 2, sy + sq / 2)
        canvas.drawRoundRect(r, sz(2.5f), sz(2.5f), fill)
        chevron(canvas, cx, slot(3), up = false, color = icon)
    }

    /** C, the stored position: a ring and its letter, greyed while nothing is stored. */
    private fun drawC(canvas: Canvas, cx: Float, cy: Float, icon: Int, border: Int) {
        val cr = dp(27.7f)
        line.color = if (memorySet) (if (light) border else 0xFF5A6478.toInt()) else withAlpha(border, .6f); line.strokeWidth = dp(2.1f)
        canvas.drawCircle(cx, cy, cr - line.strokeWidth / 2, line)
        cText.color = if (memorySet) icon else withAlpha(icon, .4f); cText.textSize = dp(25.6f)
        canvas.drawText("C", cx, cy - (cText.descent() + cText.ascent()) / 2, cText)
    }

    private var longDone = false
    private val longPress = Runnable {
        longDone = true
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        memory?.invoke(true)
    }

    /** The home card's slot touched: -1 the padlock, 0 to 3 the bar's (up, C, stop, down), null nothing. */
    private fun compactZone(y: Float): Int? = when {
        y <= lockTop + lockSize + dp(6f) -> -1
        !windowsShown || y < barTop || y > barBottom -> null
        else -> ((y - barTop) / ((barBottom - barTop) / 4f)).toInt().coerceIn(0, 3)
    }

    private fun compactTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                longDone = false
                if (compactZone(e.y) == 1) postDelayed(longPress, android.view.ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_CANCEL -> removeCallbacks(longPress)
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (longDone) return true
                val z = compactZone(e.y) ?: return true
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                when (z) { -1 -> onLock(); 0 -> onWindows(false); 1 -> memory?.invoke(false); 2 -> onStop(); 3 -> onWindows(true) }
            }
        }
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (compact != null) return compactTouch(e)
        // The Vehicle page's C: a long press stores, a short touch goes back
        val inC = memory != null && windowsShown && e.y in (toggleTop + chevronH)..(toggleTop + chevronH + cH)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { longDone = false; if (inC) postDelayed(longPress, android.view.ViewConfiguration.getLongPressTimeout().toLong()); return true }
        if (e.actionMasked == MotionEvent.ACTION_CANCEL) { removeCallbacks(longPress); return true }
        if (e.actionMasked == MotionEvent.ACTION_UP) { removeCallbacks(longPress); if (longDone) return true
            if (inC) { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); memory?.invoke(false); return true } }
        if (e.action != MotionEvent.ACTION_UP) return super.onTouchEvent(e)
        val y = e.y
        when {
            y in 0f..(lockTop + lockSize + dp(8f)) -> { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); onLock() }
            !windowsShown -> { }
            y in toggleTop..(toggleTop + chevronH) -> { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); onWindows(false) }
            y in (toggleTop + chevronH + cH)..(toggleBottom - chevronH) -> { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); onStop() }
            y in (toggleBottom - chevronH)..toggleBottom -> { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); onWindows(true) }
        }
        return true
    }

    companion object {
        const val SCALE = 1.25f
        /** The padlock button's diameter and the windows toggle's width, the same (28/11), in dp. */
        const val BUTTON_DP = 58f * SCALE
        /** The padlock drawn open when the doors are unlocked, closed when locked or unknown. */
        fun padlockOpen(locked: Boolean?) = locked == false
        /** The column's width: the toggle's and a margin each side. */
        const val WIDTH_DP = 110f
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
