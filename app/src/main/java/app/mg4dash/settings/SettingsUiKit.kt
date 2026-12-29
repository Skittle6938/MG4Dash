package app.mg4dash.settings

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.titleSpacing
import app.mg4dash.ui.windowTextSize

internal class SettingsPanel(heading: TextView) : LinearLayout(heading.context) {
    val label = heading
    init { addView(heading) }
}

internal fun SettingsActivity.panel(parent: LinearLayout, title: String): SettingsPanel {
    val heading = Rows.header(pageContext, title).apply { setPadding(0, 0, 0, 0) }
    val p = SettingsPanel(heading).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_panel)
        elevation = 6f * resources.displayMetrics.density // marked as a panel for the outline style (#40)
        setPadding(dp(20), dp(16), dp(20), dp(16))
    }
    parent.addView(p, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    return p
}

internal fun SettingsActivity.text(parent: LinearLayout, value: String, colorRes: Int): TextView =
    TextView(pageContext).apply {
        text = value
        setTextColor(color(colorRes))
        windowTextSize(Rows.SUB_SP)
        setPadding(0, dp(6), 0, dp(2))
    }.also { parent.addView(it) }

internal fun SettingsActivity.explain(panel: SettingsPanel, title: Int, detail: CharSequence, captionParent: LinearLayout = panel) {
    val help = Rows.Help(this, getString(title), detail, pageContext)
    panel.removeView(panel.label)
    panel.addView(help.heading(panel.label), 0)
    captionParent.addView(help.caption(topDp = 6, bottomDp = 2), LinearLayout.LayoutParams(-1, -2))
}

internal fun SettingsActivity.button(label: String, viewContext: Context = pageContext, onClick: () -> Unit): Button =
    Button(viewContext).apply {
        // White text on every button, the close one too: no accent colour in the settings (#98)
        text = label
        isAllCaps = false
        setTextColor(color(R.color.text_value))
        windowTextSize(Rows.BUTTON_SP)
        setBackgroundResource(R.drawable.bg_button)
        minHeight = dp(Rows.CONTROL_DP)
        setPadding(dp(20), dp(6), dp(20), dp(6))
        stateListAnimator = null
        elevation = 0f // no relief or shadow (Material style), like the other buttons
        setOnClickListener { onClick() }
    }

/**
 * Yes / no option on one line: label (the ": %1$s" of the string is removed) and optional
 * description on the left, a single button on the right showing YES or NO, highlighted when the option is on.
 * Returns what is needed to repaint the button, for a choice confirmed later in a window.
 */
internal fun SettingsActivity.toggle(parent: LinearLayout, labelRes: Int, descRes: Int?, get: () -> Boolean, set: (Boolean) -> Unit): () -> Unit {
    val sw = app.mg4dash.ui.SwitchView(this).apply { on = get() }
    val line = Rows.rowWithHelp(this, getString(labelRes, "").trimEnd(' ', ':', '\u00A0', '\u202F'), descRes?.let { getString(it) }, sw, pageContext) {
        set(!get())
        sw.on = get()
    }
    Rows.add(parent, line)
    return { sw.on = get() }
}

/** "Label — drop-down menu" line (same menu as the card's sources). */
internal fun SettingsActivity.dropdown(parent: LinearLayout, label: String, labels: List<String>, current: () -> Int, onPick: (Int) -> Unit): TextView {
    val drop = Rows.value(pageContext, labels[current().coerceIn(0, labels.lastIndex)])
    val line = Rows.row(pageContext, label, null, drop) {
        app.mg4dash.ui.SourceMenu.choose(this, drop, labels, current()) { onPick(it); drop.text = labels[it] + "  ▾" }
    }
    Rows.add(parent, line)
    return drop
}

/** A tab in the banner: a button, tinted and outlined in the theme's colour when chosen. */
internal fun SettingsActivity.tabButton(label: String): TextView = TextView(pageContext).apply {
    fun shape(fill: Int, line: Int) = android.graphics.drawable.GradientDrawable().apply {
        setColor(fill)
        corners(this@tabButton, dp(14).toFloat())
        edge(this@tabButton, dp(2), line)
    }
    val select = app.mg4dash.ui.Themes.select(this@tabButton)
    background = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_selected), shape(Soft.lit(this@tabButton, (select and 0x00ffffff) or 0x26000000), select))
        addState(intArrayOf(android.R.attr.state_pressed), shape(color(R.color.button_pressed), color(R.color.panel_border)))
        addState(intArrayOf(), shape(Soft.idleOnPage(this@tabButton), color(R.color.panel_border)))
    }
    text = label
    gravity = Gravity.CENTER
    maxLines = 1
    setTextSize(TypedValue.COMPLEX_UNIT_SP, SettingsActivity.TAB_SP)
    minWidth = dp(164)
    setPadding(dp(20), 0, dp(20), 0)
    setTextColor(
        android.content.res.ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(Soft.onLit(this@tabButton, color(R.color.text_value)), color(R.color.text_value)),
        ),
    )
    isClickable = true
}

/**
 * A row that opens a window: its icon, its name, what is set now on one line (cut when too long), then [control].
 * Written again by [SettingsActivity.refreshSummaries] once a window closed.
 */
internal fun SettingsActivity.door(parent: LinearLayout, icon: Int?, title: String, summary: () -> String, control: View? = null, open: () -> Unit) {
    val line = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        tag = Rows.TAG_ROW
        minimumHeight = dp(Rows.ROW_DP)
        Rows.touchable(this)
        setOnClickListener { open() }
    }
    if (icon != null) line.addView(
        android.widget.ImageView(this).apply { setImageResource(icon); setColorFilter(app.mg4dash.ui.Themes.select(this@door)) },
        LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(20) },
    )
    val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
    texts.addView(TextView(pageContext).apply { text = title; setTextColor(color(R.color.text_value)); windowTextSize(Rows.TITLE_SP) })
    val sub = TextView(pageContext).apply {
        setTextColor(color(R.color.text_sub))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, SettingsActivity.NOTE_SP)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    texts.addView(sub)
    fun paint() { sub.text = summary() }
    addSummary(::paint)
    paint()
    line.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
    control?.let { line.addView(it, LinearLayout.LayoutParams(-2, dp(Rows.ROW_DP))) }
    line.addView(Rows.chevron(pageContext), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(if (control == null) 20 else 4) })
    Rows.add(parent, line)
}

/** The same with a switch of its own, before the chevron: the rest of the row opens the window. */
internal fun SettingsActivity.switchDoor(parent: LinearLayout, icon: Int?, title: String, summary: () -> String, get: () -> Boolean, set: (Boolean) -> Unit, open: () -> Unit) {
    val sw = app.mg4dash.ui.SwitchView(this).apply { on = get() }
    // A touch area wider than the switch and as high as the row: a near miss does not open the window
    val area = android.widget.FrameLayout(this).apply {
        setPadding(dp(16), 0, dp(16), 0)
        Rows.touchable(this)
        contentDescription = title
        addView(sw, android.widget.FrameLayout.LayoutParams(sw.layoutParams.width, sw.layoutParams.height, Gravity.CENTER))
        setOnClickListener { set(!get()); sw.on = get() }
    }
    addSummary { sw.on = get() }
    door(parent, icon, title, summary, area, open)
}

internal fun SettingsActivity.choiceButtons(labels: List<String>, current: () -> Int, onPick: (Int) -> Unit): Array<Button> {
    lateinit var buttons: List<Button>
    fun paint() = buttons.forEachIndexed { i, btn -> btn.isSelected = i == current() }
    // Same style as the tabs (chips): text in the selection colour when chosen
    buttons = labels.mapIndexed { i, l ->
        button(l) { onPick(i); paint() }.apply {
            setBackgroundResource(R.drawable.bg_chip)
            setTextColor(androidx.core.content.ContextCompat.getColorStateList(this@choiceButtons, R.color.chip_text))
            typeface = app.mg4dash.ui.Fonts.medium
            titleSpacing = 0.04f
        }
    }
    paint()
    return buttons.toTypedArray()
}

internal fun SettingsActivity.row(parent: LinearLayout, vararg views: View) {
    val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    views.forEachIndexed { i, v ->
        r.addView(v, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = dp(10) })
    }
    parent.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
}

/** A grey line across a tab, above its columns ([first]) or under them. */
internal fun SettingsActivity.note(tab: SettingsActivity.Tab, value: String, first: Boolean = false) =
    tab.body.addView(
        TextView(pageContext).apply {
            text = value
            setTextColor(color(R.color.text_sub))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, SettingsActivity.NOTE_SP)
            setPadding(dp(20), 0, dp(20), dp(12))
        },
        if (first) 0 else tab.body.childCount,
    )

internal fun SettingsActivity.firstText(v: View): TextView? =
    if (v is android.view.ViewGroup) (0 until v.childCount).firstNotNullOfOrNull { firstText(v.getChildAt(it)) } else v as? TextView

/** Settings › Home › Cards offered: a box per card, all ticked at first; three columns. */
internal fun SettingsActivity.cardsOfferedUi() {
    val collator = java.text.Collator.getInstance(resources.configuration.locales[0]).apply { strength = java.text.Collator.PRIMARY }
    val cards = app.mg4dash.ui.HomeSlots.Card.entries.sortedWith { x, y -> collator.compare(getString(x.label), getString(y.label)) }
    val popup = app.mg4dash.ui.OptionsPopup(this, getString(R.string.st_cards_offered).trimEnd('…', '.', ' '), R.drawable.ic_apps)
        .note(getString(R.string.st_cards_offered_note))
    val per = (cards.size + 2) / 3
    cards.forEachIndexed { i, card ->
        if (i > 0 && i % per == 0) popup.column()
        popup.check(getString(card.label), { card.id !in prefs.cardsOff }) { on ->
            prefs.cardsOff = if (on) prefs.cardsOff - card.id else prefs.cardsOff + card.id
        }
    }
    popup.show()
}
