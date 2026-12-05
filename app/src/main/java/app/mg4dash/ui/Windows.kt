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
 * Windows in the settings' look ([Rows], 24/11): the title bar with the round close button, the content, and, for a
 * question, its answers at the bottom right. They close with the cross, a touch outside or the car's back / home key:
 * no "Close" button.
 */
object Windows {
    private fun dp(a: Activity, v: Int) = (v * a.resources.displayMetrics.density).toInt()

    /** A full-screen surface for a focused task such as karaoke; its window is prepared before it is shown. */
    fun fullscreen(a: Activity, content: View, prepare: (android.app.Dialog) -> Unit = {}, shown: (android.app.Dialog) -> Unit = {},
                   onDismiss: () -> Unit = {}): android.app.Dialog {
        val dialog = android.app.Dialog(a)
        dialog.setContentView(content)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener { onDismiss() }
        prepare(dialog)
        Dialogs.show(dialog)
        shown(dialog)
        return dialog
    }

    /** A window around [content]; [buttons] (optional) at the bottom right. */
    fun show(a: Activity, title: String, content: View?, icon: Int? = null, widthDp: Int = 900, sub: String? = null,
             buttons: List<View> = emptyList(), help: Rows.Help? = null, onDismiss: () -> Unit = {}): AlertDialog {
        lateinit var dialog: AlertDialog
        val body = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; background = Rows.windowBackground(a); setPadding(dp(a, 32), 0, dp(a, 32), dp(a, 28))
        }
        body.addView(Rows.titleBar(a, icon, title, sub, help) { dialog.dismiss() }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(a, 4) })
        // The content scrolls when taller than the screen allows (the title bar and the buttons stay in sight)
        val area = content?.let { Rows.scrolling(a, it, Rows.contentRoom(a, buttons.isNotEmpty())) }
        // Weighted: when the window gets less height than the guess (the car's bars, the dialog's own frame) the content
        // gives up the difference, never the buttons row nor the bottom margin (25/11: Install looked cut at the bottom)
        area?.let { body.addView(it, LinearLayout.LayoutParams(-1, -2, 1f)) }
        if (buttons.isNotEmpty()) {
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL }
            buttons.forEachIndexed { i, b -> row.addView(b, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = dp(a, 14) }) }
            body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(a, 24) })
        }
        dialog = AlertDialog.Builder(a).setView(body).create()
        dialog.setCanceledOnTouchOutside(true)
        dialog.setOnDismissListener { onDismiss() }
        Dialogs.show(dialog)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialog.window?.setLayout(minOf(dp(a, widthDp), a.resources.displayMetrics.widthPixels - dp(a, 80)), ViewGroup.LayoutParams.WRAP_CONTENT)
        return dialog
    }

    /**
     * A list to choose from, in rows ([icons] optional, [selected] marked in the theme's colour): a touch on a row
     * picks it and closes the window. A long list scrolls within the screen's height.
     */
    fun pick(a: Activity, title: String, labels: List<CharSequence>, icons: List<android.graphics.drawable.Drawable?>? = null,
                   selected: Int = -1, iconTint: List<Int?>? = null, sub: String? = null, disabled: Set<Int> = emptySet(), onPick: (Int) -> Unit): AlertDialog {
        lateinit var d: AlertDialog
        val group = Rows.group(a)
        labels.forEachIndexed { i, label ->
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; tag = Rows.TAG_ROW; minimumHeight = dp(a, Rows.CHOICE_ROW_DP)
                // A choice not offered now (#175): greyed, no touch
                if (i in disabled) isEnabled = false else { Rows.touchable(this); setOnClickListener { d.dismiss(); onPick(i) } }
            }
            icons?.getOrNull(i)?.let { ic ->
                row.addView(android.widget.ImageView(a).apply { setImageDrawable(ic); iconTint?.getOrNull(i)?.let { t -> setColorFilter(t) } },
                    LinearLayout.LayoutParams(dp(a, 44), dp(a, 44)).apply { rightMargin = dp(a, 18) })
            }
            row.addView(TextView(a).apply {
                text = label; setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.TITLE_SP)
                setTextColor(when { i in disabled -> Themes.color(a, R.color.text_disabled); i == selected -> Themes.select(a); else -> Themes.color(a, R.color.text_value) })
                if (i == selected) typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (i == selected) row.addView(TextView(a).apply { text = "✓"; setTextColor(Themes.select(a)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f) })
            Rows.add(group, row)
        }
        val scroll = android.widget.ScrollView(a).apply {
            // A long list: a scroll bar that stays (24/11), no faded edge over the rows (02/12, owner)
            isVerticalScrollBarEnabled = true; isScrollbarFadingEnabled = false; scrollBarStyle = View.SCROLLBARS_INSIDE_INSET
            isVerticalFadingEdgeEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
            addView(group)
        }
        d = show(a, title, scroll, widthDp = 820, sub = sub)
        // The chosen row in sight
        if (selected >= 0) scroll.post {
            val rows = (0 until group.childCount).map { group.getChildAt(it) }.filter { it.tag == Rows.TAG_ROW }
            rows.getOrNull(selected)?.let { r -> scroll.scrollTo(0, (r.top - scroll.height / 3).coerceAtLeast(0)) }
        }
        return d
    }

    /** Grey text for a window's message. */
    fun message(a: Activity, text: CharSequence) = TextView(a).apply {
        this.text = text; setTextColor(Themes.color(a, R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.SUB_SP); setLineSpacing(0f, 1.15f)
    }

    /**
     * The one confirmation: [title], [message], Cancel (plain) and [ok], in red when it erases or turns off something
     * ([danger]), in the theme's colour otherwise.
     */
    fun confirm(a: Activity, title: String, message: CharSequence?, ok: String, danger: Boolean = true, onOk: () -> Unit): AlertDialog {
        lateinit var d: AlertDialog
        val cancel = Rows.ghostButton(a, a.getString(R.string.cancel)) { d.dismiss() }
        val go = Rows.actionButton(a, ok, danger) { d.dismiss(); onOk() }
        d = show(a, title, message?.let { message(a, it) }, widthDp = 680, buttons = listOf(cancel, go))
        return d
    }
}
