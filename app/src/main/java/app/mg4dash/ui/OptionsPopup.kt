package app.mg4dash.ui

import android.app.Activity
import android.app.AlertDialog
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R

/**
 * A widget's own options in a window, opened from the widget (a long press on a card, the gear next to the
 * OpenStreetMap map in its menu). Same look as the Settings page ([Rows]): a title bar with the card's icon, its name
 * and the round close button, then groups of rows where the whole row is the touch target. It closes with the cross,
 * a touch outside or the car's back / home key. Too tall for the screen, it becomes twice as wide and what follows
 * [column] goes on the right.
 */
class OptionsPopup(private val a: Activity, private val title: String, private val icon: Int? = null) {
    private val d = a.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private fun col(res: Int) = Themes.color(a, res)
    /** What goes in each column; rows next to each other share a group. */
    /** What goes in each column, in order (24/11: up to three, the cards offered). */
    private val cols = mutableListOf(mutableListOf<View>())
    private var target = cols[0]
    private val first get() = cols[0]
    private val all get() = cols.flatten()
    /** True once shown in two columns. */
    var twoColumns = false; private set
    private var closeNow: () -> Unit = {}
    private val repaints = mutableListOf<() -> Unit>()

    /** Repaints every switch from its value (after a change confirmed in another window). */
    fun refresh() = repaints.forEach { it() }

    /** What follows goes in the right column when the whole is too tall for the screen in one. */
    fun column(): OptionsPopup { target = mutableListOf<View>().also { cols += it }; return this }

    /** Yes / no: a switch; the whole row toggles it. */
    fun toggle(title: String, sub: String?, get: () -> Boolean, set: (Boolean) -> Unit): OptionsPopup {
        val sw = SwitchView(a).apply { on = get() }
        repaints += { sw.on = get() }
        target += Rows.rowWithHelp(a, title, sub, sw) { set(!get()); sw.on = get(); refresh() }
        return this
    }

    /** A switch with a button before it on the same row ([button], e.g. the option's details); the rest of the row toggles. */
    fun toggle(title: String, sub: String?, button: String, onButton: () -> Unit, get: () -> Boolean, set: (Boolean) -> Unit): OptionsPopup {
        val sw = SwitchView(a).apply { on = get() }
        repaints += { sw.on = get() }
        val both = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(Rows.actionButton(a, button) { onButton() }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(16) })
            addView(sw)
        }
        target += Rows.rowWithHelp(a, title, sub, both) { set(!get()); sw.on = get(); refresh() }
        return this
    }

    /** A box to tick, on a shorter line (lists of things to keep or leave out). */
    fun check(title: String, get: () -> Boolean, set: (Boolean) -> Unit): OptionsPopup {
        val box = CheckView(a).apply { on = get() }
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; tag = Rows.TAG_ROW; minimumHeight = dp(Rows.CHOICE_ROW_DP)
            Rows.touchable(this); setOnClickListener { set(!get()); box.on = get() }
        }
        row.addView(box)
        row.addView(TextView(a).apply { text = title; setTextColor(col(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.TITLE_SP) },
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(18) })
        target += row
        return this
    }

    /** A button doing something at once ([button] on it), optionally leaving the options open. */
    fun action(title: String, sub: String?, button: String, dismiss: Boolean = true, run: () -> Unit): OptionsPopup {
        val b = Rows.actionButton(a, button) {
            if (dismiss) closeNow()
            run()
        }
        target += Rows.rowWithHelp(a, title, sub, b, null)
        return this
    }

    /** A line whose text is refreshed with the window ([text] null hides it), with a button at its end. */
    fun liveAction(text: () -> String?, button: String, run: () -> Unit): OptionsPopup {
        val b = Rows.actionButton(a, button) { run() }
        val row = Rows.row(a, text() ?: "", null, b, null)
        val title = (0 until row.childCount).map { row.getChildAt(it) }.firstNotNullOfOrNull { v ->
            (v as? TextView) ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).map { g.getChildAt(it) }.firstOrNull { it is TextView } as? TextView }
        }
        fun paint() { val t = text(); row.visibility = if (t == null) View.GONE else View.VISIBLE; if (t != null) title?.text = t }
        repaints += { paint() }
        paint()
        target += row
        return this
    }

    /**
     * A value set with a slider (0 to [max]): its title and the value in the theme's colour on one line, the slider
     * under them; [label] writes the value, [set] is called when the finger lets go.
     */
    fun slider(title: String, max: Int, get: () -> Int, label: (Int) -> String, enabled: () -> Boolean = { true }, set: (Int) -> Unit): OptionsPopup {
        val value = TextView(a).apply { setTextColor(Themes.select(a)); setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.VALUE_SP) }
        val bar = android.widget.SeekBar(a).apply {
            this.max = max; progress = get()
            progressTintList = android.content.res.ColorStateList.valueOf(Themes.select(a)); thumbTintList = progressTintList
        }
        val row = Rows.row(a, title, null, value, null).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.NO_GRAVITY }
        // Title and value on the first line, the slider under them
        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        (0 until row.childCount).map { row.getChildAt(it) }.also { row.removeAllViews() }.forEach { head.addView(it, it.layoutParams) }
        row.addView(head, LinearLayout.LayoutParams(-1, -2))
        row.addView(bar, LinearLayout.LayoutParams(-1, dp(Rows.CONTROL_DP)))
        fun paint() { value.text = label(bar.progress); val on = enabled(); bar.isEnabled = on; row.alpha = if (on) 1f else 0.45f }
        repaints += { paint() }
        bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: android.widget.SeekBar, p: Int, fromUser: Boolean) { value.text = label(p) }
            override fun onStartTrackingTouch(s: android.widget.SeekBar) = Unit
            override fun onStopTrackingTouch(s: android.widget.SeekBar) = set(s.progress)
        })
        paint()
        target += row
        return this
    }

    private var widthDp = 0

    /** A card's own content laid out by itself (the alerter's two columns), [widthDp] wide. */
    fun content(v: View, widthDp: Int): OptionsPopup { target += v; this.widthDp = widthDp; return this }

    /** A number set exactly with − and + (and typed by touching it): a [Stepper] at the end of its row. */
    fun stepper(title: String, sub: String?, s: Stepper): OptionsPopup {
        target += Rows.rowWithHelp(a, title, sub, s.view, null)
        repaints += { s.paint() }
        return this
    }

    private var titleHelp: Rows.Help? = null

    /** An explanation of the window, or of a labelled section within it. */
    fun note(text: String): OptionsPopup {
        val help = Rows.Help(a, title, text)
        titleHelp = help
        target += help.caption(bottomDp = 14)
        return this
    }

    fun note(heading: String, detail: String): OptionsPopup {
        val help = Rows.Help(a, heading, detail)
        target += LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(help.heading(Rows.header(a, heading)), LinearLayout.LayoutParams(-1, -2))
            addView(help.caption(bottomDp = 14), LinearLayout.LayoutParams(-1, -2))
        }
        return this
    }

    fun section(title: String): OptionsPopup {
        target += Rows.header(a, title)
        return this
    }

    /** A short note whose value can be refreshed after background work. */
    fun note(text: () -> String): OptionsPopup {
        val view = TextView(a).apply {
            this.text = text(); setTextColor(col(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.SUB_SP); setPadding(dp(4), 0, dp(4), dp(14))
        }
        repaints += { view.text = text() }
        target += view
        return this
    }

    /** A choice in the same menu as the settings': the value in the theme's colour, the whole row opens the menu. */
    fun choice(title: String, sub: String?, labels: List<String>, current: () -> Int, onPick: (Int) -> Unit): OptionsPopup =
        choice(title, { sub }, { labels }, current, detailIsHelp = true, onPick = onPick)

    /** A choice whose labels and subtitle follow a value changed elsewhere (a city found by a search). */
    fun choice(title: String, sub: () -> String?, labels: () -> List<String>, current: () -> Int, onPick: (Int) -> Unit): OptionsPopup =
        choice(title, sub, labels, current, detailIsHelp = false, onPick = onPick)

    private fun choice(title: String, sub: () -> String?, labels: () -> List<String>, current: () -> Int,
                       detailIsHelp: Boolean, onPick: (Int) -> Unit): OptionsPopup {
        val v = Rows.value(a, labels()[current().coerceIn(0, labels().lastIndex)])
        val pick = {
            SourceMenu.choose(a, v, labels(), current(), title = title) { onPick(it); refresh() }
        }
        val row = if (detailIsHelp) Rows.rowWithHelp(a, title, sub(), v, pick) else Rows.row(a, title, sub(), v, pick)
        val subView = if (detailIsHelp) null else (row.getChildAt(0) as LinearLayout).getChildAt(1) as? TextView
        repaints += { v.text = labels()[current().coerceIn(0, labels().lastIndex)] + "  ▾"; subView?.text = sub() }
        target += row
        return this
    }

    /** The views of one column: rows next to each other in a rounded group, other views between groups. */
    private fun build(items: List<View>): LinearLayout {
        val column = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        var group: LinearLayout? = null
        for (v in items) {
            (v.parent as? ViewGroup)?.removeView(v)
            if (v.tag == Rows.TAG_ROW) {
                val g = group ?: Rows.group(a).also { group = it; column.addView(it, LinearLayout.LayoutParams(-1, -2).apply { if (column.childCount > 0) topMargin = dp(12) }) }
                Rows.add(g, v)
            } else {
                group = null
                column.addView(v, LinearLayout.LayoutParams(-1, -2).apply { if (column.childCount > 0) topMargin = dp(12) })
            }
        }
        return column
    }

    /** Shows it; [onClose] once it goes (to apply what changed). */
    fun show(onClose: () -> Unit = {}) {
        lateinit var dialog: AlertDialog
        val body = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; background = Rows.windowBackground(a); setPadding(dp(32), 0, dp(32), dp(28))
        }
        body.addView(Rows.titleBar(a, icon, title, help = titleHelp) { dialog.dismiss() }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        // One column when it fits in the screen's height (title bar and the dialog's margins: 170 dp)
        val probe = build(all)
        probe.measure(View.MeasureSpec.makeMeasureSpec(dp(836), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val screen = a.resources.displayMetrics
        twoColumns = cols.count { it.isNotEmpty() } > 1 && probe.measuredHeight + dp(170) > screen.heightPixels
        probe.removeAllViews()
        val width = if (widthDp > 0) minOf(dp(widthDp), screen.widthPixels - dp(80))
            else if (twoColumns) minOf(dp(if (cols.count { it.isNotEmpty() } > 2) 1760 else 1640), screen.widthPixels - dp(120)) else dp(900)
        // Everything under the title bar scrolls when taller than the screen (24/11), the cross always in sight
        val content = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        if (twoColumns) {
            // A note before every row explains the whole window: across both columns
            val lead = first.takeWhile { it.tag != Rows.TAG_ROW }
            if (lead.isNotEmpty()) content.addView(build(lead), LinearLayout.LayoutParams(-1, -2))
            content.addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                val used = cols.filter { it.isNotEmpty() }
                used.forEachIndexed { i, c ->
                    addView(build(if (i == 0) c.drop(lead.size) else c), LinearLayout.LayoutParams(0, -2, 1f).apply {
                        if (i > 0) leftMargin = dp(14); if (i < used.lastIndex) rightMargin = dp(14)
                    })
                }
            }, LinearLayout.LayoutParams(-1, -2))
        } else content.addView(build(all), LinearLayout.LayoutParams(-1, -2))
        // A card's own content that scrolls by itself (the alerter) is not wrapped twice
        val single = all.singleOrNull()
        body.addView(if (single is android.widget.ScrollView) content else Rows.scrolling(a, content, Rows.contentRoom(a)), LinearLayout.LayoutParams(-1, -2))
        dialog = AlertDialog.Builder(a).setView(body).create()
        dialog.setCanceledOnTouchOutside(true)
        closeNow = { dialog.dismiss() }
        dialog.setOnDismissListener { onClose() }
        Dialogs.show(dialog)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
}
