package app.mg4dash.ui

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R

/**
 * The building blocks shared by every settings window and the Settings page (design "grouped rows", 24/11): a title
 * bar with the round close button, groups of rows with thin dividers where the whole row is the touch target, a
 * switch for yes / no, the chosen value in the theme's colour for a choice. Only the theme's colours.
 */
object Rows {
    const val ROW_DP = 88
    const val CHOICE_ROW_DP = 72
    const val WINDOW_TITLE_SP = 26f
    const val HEADER_SP = 22f
    const val TITLE_SP = 20f
    const val SUB_SP = 20f
    const val VALUE_SP = 20f
    const val BUTTON_SP = 20f
    const val CONTROL_DP = 56
    const val SWITCH_WIDTH_DP = 84
    /** The round "i": what it shows is no bigger than the text, its touch area is this wide and high. */
    const val HELP_TOUCH_DP = 76

    /** The Settings page's texts (26 px for a row) and its windows' are this much bigger than the sizes above. */
    const val PAGE_SCALE = 1.3f

    /**
     * What a window drawn in [c] multiplies the text sizes above by: [PAGE_SCALE], or 1 where they are already
     * enlarged (the Settings page's own context; Large display, a third bigger by its density).
     */
    fun scale(c: Context): Float =
        if (c.resources.configuration.fontScale > 1.15f || BigDisplay.factor(c) > 1.15f) 1f else PAGE_SCALE

    /** A window [widthDp] wide at the base sizes, at the size of its texts, within the screen ([marginDp] left). */
    fun windowWidth(c: Context, widthDp: Int, marginDp: Int = 80): Int =
        minOf((widthDp * scale(c) * c.resources.displayMetrics.density).toInt(), c.resources.displayMetrics.widthPixels - dp(c, marginDp))

    const val TAG_ROW = "mg4dash.row"
    private val medium: Typeface = app.mg4dash.ui.Fonts.medium

    private fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()
    private fun col(c: Context, res: Int) = Themes.color(c, res)

    /** A group's background: a rounded block a step above the window. */
    fun groupBackground(c: Context): GradientDrawable = GradientDrawable().apply {
        setColor(androidx.core.graphics.ColorUtils.blendARGB(col(c, R.color.button_idle), col(c, R.color.panel) or 0xFF000000.toInt(), if (Soft.on(c)) 0.7f else 0.3f))
        corners(c, dp(c, 22).toFloat())
    }

    /** A vertical group of rows (dividers are added by [add]). */
    fun group(c: Context): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; background = groupBackground(c); setPadding(dp(c, 24), 0, dp(c, 24), 0)
    }

    /** Adds [row] to [parent], with a thin divider when the previous child is a row too. */
    fun add(parent: LinearLayout, row: View, lp: LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2)) {
        val last = if (parent.childCount > 0) parent.getChildAt(parent.childCount - 1) else null
        if (last?.tag == TAG_ROW && row.tag == TAG_ROW) parent.addView(divider(parent.context).apply { tag = TAG_DIVIDER }, LinearLayout.LayoutParams(-1, maxOf(1, dp(parent.context, 1) / 2 + 0)))
        parent.addView(row, lp)
    }

    private const val TAG_DIVIDER = "mg4dash.divider"

    /** Rows of [parent] were hidden or shown: a divider only between two rows in sight. */
    fun tidyDividers(parent: LinearLayout) {
        val children = (0 until parent.childCount).map { parent.getChildAt(it) }
        children.forEachIndexed { i, v ->
            if (v.tag != TAG_DIVIDER) return@forEachIndexed
            val before = children.subList(0, i).lastOrNull { it.tag != TAG_DIVIDER && it.visibility != View.GONE }
            v.visibility = if (before?.tag == TAG_ROW && children.getOrNull(i + 1)?.visibility != View.GONE) View.VISIBLE else View.GONE
        }
    }

    fun divider(c: Context) = View(c).apply { setBackgroundColor(col(c, R.color.panel_border)) }

    /** Pressed feedback on a whole row (no colour when idle). */
    fun touchable(v: View) {
        val c = v.context
        val mask = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = dp(c, 12).toFloat() }
        v.background = RippleDrawable(android.content.res.ColorStateList.valueOf(col(c, R.color.button_pressed)), null, mask)
        v.isClickable = true; v.isFocusable = true
    }

    /**
     * A row: [title] (and [sub] in grey) on the left, [control] on the right; touching anywhere on it runs [onClick].
     * At least [ROW_DP] high.
     */
    fun row(c: Context, title: CharSequence, sub: CharSequence?, control: View?, onClick: (() -> Unit)?): LinearLayout =
        row(c, title, sub, control, TITLE_SP, onClick)

    fun row(c: Context, title: CharSequence, sub: CharSequence?, control: View?, titleSp: Float, onClick: (() -> Unit)?): LinearLayout {
        val texts = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(rowTitle(c, title, titleSp))
        if (!sub.isNullOrEmpty()) texts.addView(explanationText(c, sub, (titleSp * 0.75f).coerceAtLeast(SUB_SP)),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 3) })
        return settingRow(c, texts, control, onClick)
    }

    /** A caption that becomes a separate help button when it needs more than one line. */
    fun rowWithHelp(a: Activity, title: CharSequence, detail: CharSequence?, control: View?, onClick: (() -> Unit)?): LinearLayout =
        rowWithHelp(a, title, detail, control, a, onClick)

    fun rowWithHelp(a: Activity, title: CharSequence, detail: CharSequence?, control: View?, viewContext: Context, onClick: (() -> Unit)?): LinearLayout {
        if (detail.isNullOrEmpty()) return row(viewContext, title, null, control, onClick)
        val help = Help(a, title, detail, viewContext)
        val texts = LinearLayout(viewContext).apply {
            orientation = LinearLayout.VERTICAL
            addView(help.heading(rowTitle(viewContext, title, TITLE_SP)), LinearLayout.LayoutParams(-1, -2))
            addView(help.caption(3), LinearLayout.LayoutParams(-1, -2))
        }
        return settingRow(viewContext, texts, control, onClick)
    }

    private fun rowTitle(c: Context, label: CharSequence, size: Float) = TextView(c).apply {
        text = label; setTextColor(col(c, R.color.text_value))
        windowTextSize(size.coerceAtLeast(TITLE_SP))
    }

    private fun explanationText(c: Context, detail: CharSequence, size: Float) = TextView(c).apply {
        text = detail; setTextColor(col(c, R.color.text_sub)); windowTextSize(size)
    }

    /** A caption shares its disclosure with the heading that names it. */
    class Help(private val a: Activity, private val title: CharSequence, private val detail: CharSequence, private val context: Context = a) {
        private val info = TextView(context).apply {
            text = "i"; contentDescription = a.getString(R.string.st_info_about, title)
            gravity = Gravity.CENTER; typeface = medium
            visibility = View.INVISIBLE; isFocusable = true
            setOnClickListener {
                Windows.show(a, title.toString(), Windows.message(a, detail))
            }
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { v.post { HelpTouch.give(v) } }
                override fun onViewDetachedFromWindow(v: View) = Unit
            })
        }

        /** Keeps the info badge visible next to the heading even without an inline caption. */
        fun showAlways(): Help = apply { info.visibility = View.VISIBLE }

        /** The badge follows the width of the label and shares its baseline and font size. */
        fun heading(label: TextView): View {
            val diameter = label.textSize.toInt() + dp(a, 4)
            val badgeWidth = maxOf(dp(a, 40), diameter + dp(a, 4))
            val gap = dp(a, 2)
            val color = label.currentTextColor
            (info.parent as? ViewGroup)?.removeView(info)
            info.setTextSize(TypedValue.COMPLEX_UNIT_PX, label.textSize)
            info.setTextColor(color)
            info.includeFontPadding = label.includeFontPadding
            info.background = LayerDrawable(arrayOf(roundBackground(a, color))).apply {
                setLayerSize(0, diameter, diameter)
                setLayerGravity(0, Gravity.CENTER)
            }
            info.setPadding(0, 0, 0, 0)
            return object : LinearLayout(a) {
                override fun onMeasure(w: Int, h: Int) {
                    if (MeasureSpec.getMode(w) != MeasureSpec.UNSPECIFIED) {
                        val room = (MeasureSpec.getSize(w) - badgeWidth - gap).coerceAtLeast(0)
                        if (label.maxWidth != room) label.maxWidth = room
                    }
                    super.onMeasure(w, h)
                }
            }.apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.START or Gravity.TOP
                setPadding(0, label.paddingTop, 0, label.paddingBottom)
                label.setPaddingRelative(label.paddingStart, 0, label.paddingEnd, 0)
                addView(label, LinearLayout.LayoutParams(-2, -2))
                addView(info, LinearLayout.LayoutParams(badgeWidth, -2).apply { marginStart = gap })
            }
        }

        /** Collapse the whole caption, including its spacing, when it wraps. */
        fun caption(topDp: Int = 0, bottomDp: Int = 0): View = object : FrameLayout(context) {
            private val description = explanationText(context, detail, SUB_SP)

            init {
                setPadding(0, dp(a, topDp), 0, dp(a, bottomDp))
                addView(description, LayoutParams(-1, -2))
            }

            override fun onMeasure(w: Int, h: Int) {
                if (MeasureSpec.getMode(w) != MeasureSpec.UNSPECIFIED) {
                    val width = (MeasureSpec.getSize(w) - paddingStart - paddingEnd).coerceAtLeast(0)
                    val inner = (width - description.compoundPaddingLeft - description.compoundPaddingRight - 1f).coerceAtLeast(0f)
                    val fastSingle = detail !is android.text.Spanned && '\n' !in detail &&
                        description.paint.measureText(detail, 0, detail.length) < inner
                    if (fastSingle) {
                        if (info.visibility != INVISIBLE) info.visibility = INVISIBLE
                        if (description.visibility != VISIBLE) description.visibility = VISIBLE
                    } else {
                        description.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                        val showInfo = description.lineCount > 1
                        val infoVis = if (showInfo) VISIBLE else INVISIBLE
                        val descVis = if (showInfo) GONE else VISIBLE
                        if (info.visibility != infoVis) info.visibility = infoVis
                        if (description.visibility != descVis) description.visibility = descVis
                        if (showInfo) {
                            setMeasuredDimension(MeasureSpec.getSize(w), 0)
                            return
                        }
                    }
                }
                super.onMeasure(w, h)
            }
        }
    }

    /**
     * The touch area of an "i": [HELP_TOUCH_DP] each way around it, taken from the row it is in (which then does not
     * toggle). Nothing is made bigger on screen; an "i" not shown takes no touch.
     */
    private class HelpTouch(private val host: ViewGroup, private val info: View) : android.view.TouchDelegate(android.graphics.Rect(), info) {
        private val area = android.graphics.Rect()
        private var taking = false

        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) taking = info.isShown && within(e)
            if (!taking) return false
            // Off the area: outside the "i" too, so that lifting the finger there cancels
            if (within(e)) e.setLocation(info.width / 2f, info.height / 2f) else e.setLocation(-info.width * 4f, -info.height * 4f)
            return info.dispatchTouchEvent(e)
        }

        private fun within(e: android.view.MotionEvent): Boolean {
            area.set(0, 0, info.width, info.height)
            host.offsetDescendantRectToMyCoords(info, area)
            val half = dp(info.context, HELP_TOUCH_DP) / 2
            return kotlin.math.abs(e.x - area.exactCenterX()) <= half && kotlin.math.abs(e.y - area.exactCenterY()) <= half
        }

        companion object {
            /** The row of [info], else the first view around it high enough for the whole area. */
            fun give(info: View) {
                val around = generateSequence(info.parent as? ViewGroup) { it.parent as? ViewGroup }.take(5).toList()
                val host = around.firstOrNull { it.tag == TAG_ROW } ?: around.firstOrNull { it.height >= dp(info.context, HELP_TOUCH_DP) } ?: return
                if (host.touchDelegate == null) host.touchDelegate = HelpTouch(host, info)
            }
        }
    }

    private fun settingRow(c: Context, texts: View, control: View?, onClick: (() -> Unit)?): LinearLayout {
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; tag = TAG_ROW
            minimumHeight = dp(c, ROW_DP); setPadding(0, dp(c, 12), 0, dp(c, 12))
        }
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        control?.let { row.addView(it, (it.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(-2, -2)).apply { leftMargin = dp(c, 24) }) }
        if (onClick != null) { touchable(row); row.setOnClickListener { onClick() } }
        return row
    }

    /** The chosen value of a choice, in the theme's colour, with ▾. */
    fun value(c: Context, label: String) = TextView(c).apply {
        text = "$label  ▾"; setTextColor(Themes.select(c)); windowTextSize(VALUE_SP); typeface = medium
        gravity = Gravity.CENTER_VERTICAL or Gravity.END; maxWidth = (dp(c, 420) * scale(c)).toInt()
    }

    /** "›" at the end of a row that opens something. */
    fun chevron(c: Context) = TextView(c).apply { text = "›"; setTextColor(col(c, R.color.text_title)); windowTextSize(32f) }

    /** A grey section title above a group. */
    fun header(c: Context, title: String) = TextView(c).apply {
        text = title.caps(c, c.resources.configuration.locales[0]); setTextColor(col(c, R.color.text_title)); windowTextSize(HEADER_SP); typeface = medium; titleSpacing = 0.10f
        setPadding(dp(c, 4), dp(c, 14), 0, dp(c, 8))
    }

    /** An outlined button in the theme's colour (or red for what erases) doing one thing. */
    fun actionButton(c: Context, label: String, danger: Boolean = false, onClick: () -> Unit) = TextView(c).apply {
        text = label; gravity = Gravity.CENTER; windowTextSize(BUTTON_SP); typeface = medium
        val tint = if (danger) col(c, R.color.accent_danger).let { if (Themes.isLight(c)) 0xFFC62828.toInt() else it } else Themes.select(c)
        setTextColor(tint)
        background = outlined(c, tint)
        setPadding(dp(c, 24), dp(c, 6), dp(c, 24), dp(c, 6)); minWidth = dp(c, 160); minHeight = dp(c, CONTROL_DP)
        setOnClickListener { onClick() }
    }

    /** A plain text button (Cancel). */
    fun ghostButton(c: Context, label: String, onClick: () -> Unit) = TextView(c).apply {
        text = label; gravity = Gravity.CENTER; windowTextSize(BUTTON_SP); typeface = medium; setTextColor(col(c, R.color.text_value))
        setPadding(dp(c, 24), dp(c, 6), dp(c, 24), dp(c, 6)); minWidth = dp(c, 140); minHeight = dp(c, CONTROL_DP); touchable(this); setOnClickListener { onClick() }
    }

    private fun outlined(c: Context, tint: Int): StateListDrawable {
        fun shape(fill: Int) = GradientDrawable().apply {
            setColor(fill); corners(c, c.resources.getDimension(R.dimen.radius_button)); edge(c, dp(c, 2), tint)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), shape((tint and 0x00FFFFFF) or 0x40000000))
            addState(intArrayOf(), shape((tint and 0x00FFFFFF) or 0x24000000))
        }
    }

    /** The round close button (56 dp), top right of every window and of the Settings page. */
    fun closeButton(c: Context, idle: Int = col(c, R.color.button_idle), onClick: () -> Unit) = ImageView(c).apply {
        setImageDrawable(CloseIcon(col(c, R.color.text_value), dp(c, 2).toFloat() + dp(c, 1) / 3f))
        background = roundBackground(c, idle = idle)
        val p = dp(c, 16); setPadding(p, p, p, p)
        contentDescription = c.getString(R.string.st_close)
        isClickable = true; setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(c, CONTROL_DP), dp(c, CONTROL_DP))
    }

    private fun roundBackground(c: Context, borderColor: Int? = null, idle: Int = col(c, R.color.button_idle)): RippleDrawable {
        val circle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (borderColor == null) idle else androidx.core.graphics.ColorUtils.blendARGB(idle, borderColor, .12f))
            if (borderColor != null) edge(c, dp(c, 2), borderColor)
        }
        return RippleDrawable(android.content.res.ColorStateList.valueOf(col(c, R.color.button_pressed)), circle, null)
    }

    /** The tag of a window's subtitle (changed once what it says is known). */
    const val TAG_SUB = "window_sub"

    /** A window's title bar: optional icon in the theme's colour, the name, the close button. */
    fun titleBar(c: Context, icon: Int?, title: String, sub: String? = null, help: Help? = null, onClose: () -> Unit): LinearLayout {
        val bar = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(c, 84) }
        icon?.let {
            bar.addView(ImageView(c).apply { setImageResource(it); setColorFilter(Themes.select(c)) }, LinearLayout.LayoutParams(dp(c, 30), dp(c, 30)).apply { rightMargin = dp(c, 16) })
        }
        val texts = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val label = TextView(c).apply { text = title; setTextColor(col(c, R.color.text_value)); windowTextSize(WINDOW_TITLE_SP); typeface = medium }
        texts.addView(help?.heading(label) ?: label)
        // Two lines are taller than the bar: room over them, the title is not against the window's edge
        if (sub != null) bar.setPadding(0, dp(c, 12), 0, dp(c, 6))
        sub?.let { texts.addView(TextView(c).apply { text = it; tag = TAG_SUB; setTextColor(col(c, R.color.text_sub)); windowTextSize(SUB_SP) }) }
        bar.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(closeButton(c, onClick = onClose))
        return bar
    }

    /**
     * [content] in a scrolling area no taller than [maxPx] (24/11: the driving window did not fit the screen and did
     * not scroll); left as it is when it scrolls by itself already. Its scroll bar says there is more: no faded edge,
     * it covered the last rows and buttons (02/12).
     */
    fun scrolling(c: Context, content: View, maxPx: Int): Bounded {
        (content.parent as? ViewGroup)?.removeView(content)
        // A content that scrolls by itself still gets the bound (25/11: long release notes pushed Install off screen)
        if (content is android.widget.ScrollView) return Bounded(c, maxPx).apply { addView(content, android.widget.FrameLayout.LayoutParams(-1, -2)) }
        val scroll = android.widget.ScrollView(c).apply {
            isVerticalScrollBarEnabled = true; isScrollbarFadingEnabled = false; scrollBarStyle = View.SCROLLBARS_OUTSIDE_INSET
            isVerticalFadingEdgeEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
            addView(content, android.widget.FrameLayout.LayoutParams(-1, -2))
            // Room under the last row (24/11: windows looked cut at the bottom): its rounded edge in sight once at the end
            setPadding(0, 0, 0, dp(c, 20)); clipToPadding = false
        }
        return Bounded(c, maxPx).apply { addView(scroll, android.widget.FrameLayout.LayoutParams(-1, -2)) }
    }

    /** A box no taller than [maxPx], nor than its parent allows; [maxPx] can be lowered once the real room is known. */
    class Bounded(c: Context, var maxPx: Int) : android.widget.FrameLayout(c) {
        override fun onMeasure(w: Int, h: Int) {
            val parent = if (View.MeasureSpec.getMode(h) == View.MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else View.MeasureSpec.getSize(h)
            super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(minOf(maxPx, parent).coerceAtLeast(0), View.MeasureSpec.AT_MOST))
        }
    }

    /** The height left to a window's content on this screen: title bar, margins and [buttons] row taken off. */
    fun contentRoom(c: Context, buttons: Boolean = false): Int {
        // The height the activity really has (24/11: on the car the window was taller than this and was cut)
        val screen = (c as? android.app.Activity)?.window?.decorView?.height?.takeIf { it > 0 } ?: c.resources.displayMetrics.heightPixels
        return screen - dp(c, 84 + 28 + 64) - (if (buttons) dp(c, 80) else 0)
    }

    /** A window's background: the panel colour made opaque, large corners, thin outline. */
    fun windowBackground(c: Context) = GradientDrawable().apply {
        setColor(col(c, R.color.panel) or 0xFF000000.toInt()); corners(c, dp(c, 28).toFloat(), Soft.PANEL)
        edge(c, maxOf(1, dp(c, 1)), col(c, R.color.panel_border))
    }

    /** A cross, drawn (no icon file): same stroke as the app's line icons. */
    private class CloseIcon(private val color: Int, private val width: Float) : android.graphics.drawable.Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        override fun draw(canvas: Canvas) {
            val b = bounds; val i = b.width() * 0.18f
            p.color = color; p.strokeWidth = width
            canvas.drawLine(b.left + i, b.top + i, b.right - i, b.bottom - i, p)
            canvas.drawLine(b.right - i, b.top + i, b.left + i, b.bottom - i, p)
        }
        override fun setAlpha(alpha: Int) { p.alpha = alpha }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { p.colorFilter = cf }
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }
}

/** A text size of [Rows], at the scale of the window it is in. */
fun TextView.windowTextSize(sp: Float) = setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * Rows.scale(context))

/**
 * Yes / no as a switch: a track in the theme's colour when on, a round thumb. Its row toggles it (it does not take
 * touches itself, so a touch anywhere on the row works the same).
 */
class SwitchView(c: Context) : View(c) {
    var on = false; set(v) { field = v; contentDescription = context.getString(if (v) R.string.yes else R.string.no); invalidate() }
    private val d = c.resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    init { layoutParams = LinearLayout.LayoutParams((Rows.SWITCH_WIDTH_DP * d).toInt(), (Rows.CONTROL_DP * d).toInt()); isClickable = false; isFocusable = false; on = false }
    override fun onDraw(canvas: Canvas) {
        val soft = Soft.on(context)
        val sel = Soft.lit(context, Themes.select(context))
        val h = minOf(height.toFloat(), 48 * d)
        val centerY = height / 2f
        val w = width.toFloat(); val stroke = 2 * d
        r.set(stroke / 2, centerY - h / 2 + stroke / 2, w - stroke / 2, centerY + h / 2 - stroke / 2)
        p.style = Paint.Style.FILL; p.color = if (on) sel else Themes.color(context, if (soft) R.color.button_pressed else R.color.button_idle)
        canvas.drawRoundRect(r, h / 2, h / 2, p)
        if (!soft) {
            p.style = Paint.Style.STROKE; p.strokeWidth = stroke; p.color = if (on) sel else Themes.color(context, R.color.panel_border)
            canvas.drawRoundRect(r, h / 2, h / 2, p)
        }
        val radius = h / 2 - 7 * d
        val cx = if (on) w - h / 2 else h / 2
        p.style = Paint.Style.FILL
        p.color = if (on) Soft.onLit(context, Themes.color(context, R.color.panel) or 0xFF000000.toInt()) else Themes.color(context, if (soft) R.color.icon else R.color.text_title)
        canvas.drawCircle(cx, centerY, radius, p)
    }
}

/** A box to tick: rounded square, filled with the theme's colour and a tick when on. */
class CheckView(c: Context) : View(c) {
    var on = false; set(v) { field = v; invalidate() }
    private val d = c.resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val tick = android.graphics.Path()
    init { layoutParams = LinearLayout.LayoutParams((40 * d).toInt(), (40 * d).toInt()); isClickable = false; isFocusable = false }
    override fun onDraw(canvas: Canvas) {
        val soft = Soft.on(context); val sel = Soft.lit(context, Themes.select(context)); val s = width.toFloat(); val stroke = 2 * d
        r.set(stroke / 2, stroke / 2, s - stroke / 2, s - stroke / 2)
        p.style = Paint.Style.FILL; p.color = if (on) sel else Themes.color(context, if (soft) R.color.button_pressed else R.color.button_idle)
        canvas.drawRoundRect(r, 12 * d, 12 * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = stroke; p.color = if (on) sel else Themes.color(context, R.color.panel_border)
        if (!soft) canvas.drawRoundRect(r, 12 * d, 12 * d, p)
        if (on) {
            tick.reset(); tick.moveTo(s * 0.25f, s * 0.52f); tick.lineTo(s * 0.43f, s * 0.70f); tick.lineTo(s * 0.76f, s * 0.32f)
            p.strokeWidth = 3.2f * d; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
            p.color = Soft.onLit(context, Themes.color(context, R.color.panel) or 0xFF000000.toInt())
            canvas.drawPath(tick, p)
        }
    }
}
