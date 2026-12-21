package app.mg4dash.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import app.mg4dash.R
import app.mg4dash.system.Prefs

/**
 * The choice of the home screen on a new install, before the gesture tour: Simple, Standard or Large display. Asked
 * once ([PENDING], written with the first install's defaults only): an update never shows it. It is always dark and in
 * the Soft style, whatever the day and the style in use.
 */
object HomeChooser {
    /** Set by [app.mg4dash.LauncherApp.firstInstallDefaults], removed by the choice. */
    const val PENDING = "home_choice_pending"
    private const val TAG = "mg4dash_home_chooser"

    /** The tile lit now: kept when home is rebuilt under the question (day / night). */
    @Volatile private var picked = Prefs.STYLE_SIMPLE

    fun pending(context: Context) = Prefs(context).raw.getBoolean(PENDING, false)

    fun show(activity: Activity) {
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        root.findViewWithTag<View>(TAG)?.let { root.removeView(it) }
        root.addView(Screen(activity).apply { tag = TAG; setTag(R.id.home_panel, true) }, FrameLayout.LayoutParams(-1, -1))
    }

    /** The choice kept, then the tour: over the home as it is, or over the one rebuilt for the new style. */
    private fun choose(activity: Activity, style: Int) {
        val prefs = Prefs(activity)
        val rebuilt = prefs.homeStyle != style
        prefs.homeStyle = style
        prefs.raw.edit().remove(PENDING).apply()
        picked = Prefs.STYLE_SIMPLE
        if (rebuilt) {
            Tutorial.reopen = true
            Themes.publish(activity); Themes.recreateSmooth(activity)
            return
        }
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        root.findViewWithTag<View>(TAG)?.let { root.removeView(it) }
        Tutorial.show(activity)
    }

    /** One home screen: its name, its picture and its three lines. */
    private class Home(val style: Int, val name: Int, val picture: Int, val lines: List<Int>)

    private val HOMES = listOf(
        Home(Prefs.STYLE_SIMPLE, R.string.st_style_simple, R.drawable.hc_simple, listOf(R.string.hc_simple_t, R.string.hc_simple_1, R.string.hc_simple_2)),
        Home(Prefs.STYLE_STANDARD, R.string.st_style_standard, R.drawable.hc_standard, listOf(R.string.hc_std_t, R.string.hc_std_1, R.string.hc_std_2)),
        Home(Prefs.STYLE_BIG, R.string.st_style_big, R.drawable.hc_big, listOf(R.string.hc_big_t, R.string.hc_big_1, R.string.hc_big_2)),
    )

    /** Some of the widgets of Standard and Large display. */
    private val WIDGETS = listOf(R.string.wc_car to R.drawable.hc_card_car, R.string.wc_lyrics to R.drawable.hc_card_lyrics, R.string.hc_radar to R.drawable.hc_card_radar)

    // The screen it is drawn for, in dp; shrunk as a whole where there is less room
    private const val W = 1920
    private const val H = 720
    private const val TILE_W = 570
    private const val TILE_GAP = 40
    private const val SIDE = 64
    private const val POINTER = 44

    @SuppressLint("ViewConstructor")
    private class Screen(val activity: Activity) : FrameLayout(Themes.soft(activity)) {
        private val d = resources.displayMetrics.density
        private fun dp(v: Int) = (v * d).toInt()
        private val panel = Themes.color(context, R.color.panel)
        private val lit = Themes.color(context, R.color.lit)
        private val white = Themes.color(context, R.color.on_lit)
        private val grey = Themes.color(context, R.color.text_sub)
        /** The ring and the round of the tile chosen: the button colour, light. */
        private val select = Themes.color(Themes.classic(activity), R.color.on_lit)
        private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

        private val stage = FrameLayout(context)
        private val tiles = HOMES.map { Tile(it) }
        private val pointer = View(context).apply { background = GradientDrawable().apply { setColor(panel); cornerRadius = 8 * d }; rotation = 45f }
        private val lines = listOf(text(40f, white, medium), text(30f, grey), text(30f, grey))
        private val widgets = widgets()

        init {
            setBackgroundColor(Themes.color(context, R.color.bg_top))
            isClickable = true   // home underneath receives nothing
            addView(stage, LayoutParams(dp(W), dp(H), Gravity.CENTER))
            place(text(46f, white, medium).apply { setText(R.string.hc_title); fit(46f, 28f) }, SIDE, 22, W - 2 * SIDE, 62)
            tiles.forEachIndexed { i, t -> place(t, SIDE + i * (TILE_W + TILE_GAP), 98, TILE_W, 300) }
            place(pointer, 0, 424 - 14, POINTER, POINTER)
            place(panel(), SIDE, 424, W - 2 * SIDE, 180)
            place(ImageView(context).apply { setImageResource(R.drawable.ic_settings); setColorFilter(grey) }, SIDE, 645, 34, 34)
            place(text(30f, grey).apply { setText(R.string.hc_later); gravity = Gravity.CENTER_VERTICAL; fit(30f, 20f) }, SIDE + 50, 620, 1300, 84)
            place(text(36f, white, medium).apply {
                setText(R.string.hc_continue); gravity = Gravity.CENTER; setPadding(dp(24), 0, dp(24), 0); fit(36f, 24f)
                background = round(lit, 44)
                setOnClickListener { isEnabled = false; choose(activity, picked) }
            }, W - SIDE - 320, 618, 320, 88)
            render()
        }

        private fun place(v: View, x: Int, y: Int, w: Int, h: Int) =
            stage.addView(v, LayoutParams(dp(w), dp(h)).apply { leftMargin = dp(x); topMargin = dp(y) })

        private fun round(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = radius * d }

        private fun text(sp: Float, color: Int, face: Typeface = Typeface.DEFAULT) = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); setTextColor(color); typeface = face; maxLines = 1; includeFontPadding = false
        }
        private fun TextView.fit(max: Float, min: Float) = FitText.apply(this, max, min)

        private fun panel() = FrameLayout(context).apply {
            background = round(panel, 30)
            val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            lines.forEachIndexed { i, t ->
                t.fit(if (i == 0) 40f else 30f, 22f)
                column.addView(t, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = dp(8) })
            }
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(column, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(34); rightMargin = dp(34); topMargin = dp(20) })
            row.addView(widgets, LinearLayout.LayoutParams(-2, -1).apply { topMargin = dp(10); rightMargin = dp(20) })
            addView(row, LayoutParams(-1, -1))
        }

        private fun widgets() = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            WIDGETS.forEachIndexed { i, (name, picture) ->
                val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                column.addView(text(28f, grey).apply { setText(name); gravity = Gravity.CENTER; fit(28f, 18f) }, LinearLayout.LayoutParams(-1, dp(34)))
                column.addView(picture(picture, 18f), LinearLayout.LayoutParams(dp(212), dp(118)).apply { topMargin = dp(6) })
                addView(column, LinearLayout.LayoutParams(dp(212), -2).apply { if (i > 0) leftMargin = dp(16) })
            }
            addView(text(28f, grey).apply {
                setText(R.string.hc_more); gravity = Gravity.CENTER; setPadding(dp(8), 0, dp(8), 0); fit(28f, 18f)
                background = GradientDrawable().apply { cornerRadius = 18 * d; setStroke(dp(3), Themes.color(context, R.color.text_disabled), 10 * d, 8 * d) }
            }, LinearLayout.LayoutParams(dp(120), dp(118)).apply { leftMargin = dp(16); topMargin = dp(40) })
        }

        private fun picture(res: Int, radius: Float) = RoundedFrame(context, radiusDp = radius).apply {
            addView(ImageView(context).apply { setImageResource(res); scaleType = ImageView.ScaleType.FIT_XY }, LayoutParams(-1, -1))
        }

        private fun render() {
            val i = HOMES.indexOfFirst { it.style == picked }.coerceAtLeast(0)
            tiles.forEachIndexed { n, t -> t.render(n == i) }
            lines.forEachIndexed { n, t -> t.setText(HOMES[i].lines[n]) }
            widgets.visibility = if (HOMES[i].style == Prefs.STYLE_SIMPLE) View.GONE else View.VISIBLE
            (pointer.layoutParams as LayoutParams).leftMargin = dp(SIDE + i * (TILE_W + TILE_GAP) + (TILE_W - POINTER) / 2)
            pointer.requestLayout()
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            val s = minOf(1f, width / (W * d), height / (H * d))
            stage.scaleX = s; stage.scaleY = s
        }

        private inner class Tile(val home: Home) : FrameLayout(context) {
            private val shot = picture(home.picture, 22f)
            private val name = text(34f, grey, medium).apply { setText(home.name); gravity = Gravity.CENTER_VERTICAL; fit(34f, 24f) }
            private val dot = Dot()
            private val idle = round(panel, 30)
            private val on = round(ColorUtils.blendARGB(panel, lit, .3f), 30).apply { setStroke(dp(4), select) }

            init {
                addView(shot, LayoutParams(dp(550), dp(206)).apply { leftMargin = dp(10); topMargin = dp(10) })
                addView(dot, LayoutParams(dp(42), dp(42)).apply { leftMargin = dp(24); topMargin = dp(232) })
                addView(name, LayoutParams(dp(470), dp(74)).apply { leftMargin = dp(82); topMargin = dp(216) })
                contentDescription = context.getString(home.name)
                setOnClickListener { picked = home.style; this@Screen.render() }
            }

            fun render(chosen: Boolean) {
                isSelected = chosen
                background = if (chosen) on else idle
                shot.alpha = if (chosen) 1f else .55f
                name.setTextColor(if (chosen) white else grey)
                dot.chosen = chosen; dot.invalidate()
            }
        }

        /** An empty round, or a full one with a dark tick. */
        private inner class Dot : View(context) {
            var chosen = false
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val tick = context.getDrawable(R.drawable.ic_check)!!.mutate().apply { setTint(Themes.color(context, R.color.bg_top)) }
            override fun onDraw(c: Canvas) {
                val x = width / 2f
                if (!chosen) {
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = 3 * d; paint.color = Themes.color(context, R.color.text_disabled)
                    c.drawCircle(x, x, 19 * d - 1.5f * d, paint); return
                }
                paint.style = Paint.Style.FILL; paint.color = select
                c.drawCircle(x, x, x, paint)
                val m = dp(7); tick.setBounds(m, m, width - m, height - m); tick.draw(c)
            }
        }
    }
}
