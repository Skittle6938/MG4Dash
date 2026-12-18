package app.mg4dash.shortcuts

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.Themes

/**
 * A Home Assistant command marked "ask first" (28/11: a garage door opened by mistake): a big window over
 * whatever is on screen, the command's name and two large buttons. Nothing is sent unless Confirm is pressed.
 */
class HaConfirmActivity : Activity() {
    /** MG4Dash's language and its own text size, whatever the car's font size (#170). */
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(app.mg4dash.system.AppLanguage.wrap(newBase))
    companion object {
        const val EXTRA_ENTITY = "entity"
        const val EXTRA_LABEL = "label"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val entity = intent.getStringExtra(EXTRA_ENTITY) ?: return finish()
        val label = intent.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { entity }
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val c = Themes.themed(this)
        fun color(id: Int) = Themes.color(c, id)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(48), dp(40), dp(48), dp(36))
            background = GradientDrawable().apply { setColor(color(R.color.panel_raised)); corners(c, dp(28).toFloat(), Soft.PANEL); edge(c, dp(2), color(R.color.panel_border)) }
        }
        box.addView(TextView(this).apply {
            text = getString(R.string.ha_confirm_title); setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            gravity = Gravity.CENTER
        })
        box.addView(TextView(this).apply {
            text = label; setTextColor(color(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); gravity = Gravity.CENTER; maxLines = 3
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun button(text: Int, filled: Boolean, onClick: () -> Unit) = TextView(this).apply {
            setText(text); gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(if (filled) Soft.onLit(c, color(R.color.on_action)) else color(R.color.text_value))
            background = GradientDrawable().apply {
                setColor(if (filled) Soft.lit(c, Themes.select(c)) else color(R.color.button_idle)); corners(c, dp(22).toFloat(), Soft.BUTTON)
            }
            setOnClickListener { onClick() }
        }
        row.addView(button(R.string.cancel, false) { finish() }, LinearLayout.LayoutParams(dp(320), dp(120)))
        row.addView(button(R.string.ha_confirm_send, true) {
            Shortcuts.sendHa(this, Shortcuts.Slot.Ha(entity, label)); finish()
        }, LinearLayout.LayoutParams(dp(320), dp(120)).apply { leftMargin = dp(32) })
        box.addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(36) })

        val root = FrameLayout(this).apply {
            setBackgroundColor(0xB3000000.toInt())
            setOnClickListener { finish() }
            addView(box, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        box.isClickable = true
        setContentView(root)
        // Dash's full screen over this window too: without it the SAIC side bar came back with it (04/12)
        app.mg4dash.ui.Fullscreen.apply(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) app.mg4dash.ui.Fullscreen.apply(this)
    }
}
