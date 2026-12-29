package app.mg4dash.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.energy.TrueSoc
import app.mg4dash.system.TrueSocStore
import java.util.Locale

/**
 * True SOC's details (17/12), read only: the table as a curve in the smart brightness's style (car's % across, true SOC
 * up, 0 to 100 on both, the diagonal dashed, the point of the moment), then each 5 % band (kWh per % kept, drop
 * measured, source), the capacity used, the last update, and a reset of the table after a confirmation.
 */
object TrueSocDetails {
    fun show(a: Activity, onClose: () -> Unit = {}) {
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val avail = (Rows.contentRoom(a, buttons = true) - dp(12)).coerceAtLeast(dp(200))
        // Two columns: the curve on the left, the bands on the right (the whole fits the screen's height)
        val body = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        val leftCol = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val rightCol = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        // The curve and the line "now" with the table in use (the % shown everywhere); the bands are the learnt ones
        val curve = Curve(
            a,
            { TrueSocStore.shared },
            { TrueSocStore.car(app.mg4dash.car.CarBridge.state.value) },
            maxHeightPx = (avail - dp(120)).coerceAtLeast(dp(180)),
        )
        val now = TextView(a).apply { setTextColor(Themes.color(a, R.color.text_sub)); windowTextSize(Rows.SUB_SP); gravity = Gravity.CENTER }
        val header = line(a, listOf(a.getString(R.string.tsoc_col_band), a.getString(R.string.tsoc_col_kwh), a.getString(R.string.tsoc_col_drop),
            a.getString(R.string.tsoc_col_source)), head = true)
        val table = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val tableScroll = android.widget.ScrollView(a).apply {
            isVerticalScrollBarEnabled = true; isScrollbarFadingEnabled = false; scrollBarStyle = View.SCROLLBARS_OUTSIDE_INSET
            isVerticalFadingEdgeEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
            addView(table, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        val foot = TextView(a).apply { setTextColor(Themes.color(a, R.color.text_sub)); windowTextSize(Rows.SUB_SP); gravity = Gravity.CENTER }
        fun f1(v: Float) = String.format(Locale.getDefault(), "%.1f", v)
        fun f3(v: Float) = String.format(Locale.getDefault(), "%.3f", v)
        fun paint() {
            curve.invalidate()
            val car = TrueSocStore.car(app.mg4dash.car.CarBridge.state.value)
            now.text = car?.let { a.getString(R.string.tsoc_now, f1(it) + " %", f1(TrueSoc.toTrue(it, TrueSocStore.shared)) + " %") } ?: ""
            now.visibility = if (car == null) View.GONE else View.VISIBLE
            table.removeAllViews()
            val bands = TrueSocStore.bands(a)
            // The top band first, as the battery fills from the bottom
            for (i in TrueSoc.BANDS - 1 downTo 0) {
                val b = bands[i]
                val src = a.getString(when (b.source) { TrueSoc.Source.MEASURED -> R.string.tsoc_src_measured; TrueSoc.Source.MIX -> R.string.tsoc_src_mix
                    TrueSoc.Source.VOLTAGE -> R.string.tsoc_src_voltage })
                table.addView(line(a, listOf("${(i * 5)}–${(i + 1) * 5}", f3(b.kwhPerPct), formatPasses(b.drop), src), head = false))
            }
            val up = TrueSocStore.bins(a).updated
            foot.text = a.getString(R.string.tsoc_capacity, f1(TrueSocStore.capacity(a))) + "  ·  " +
                (if (up > 0L) a.getString(R.string.tsoc_updated, android.text.format.DateFormat.getDateFormat(a).format(java.util.Date(up)) + " " +
                    android.text.format.DateFormat.getTimeFormat(a).format(java.util.Date(up))) else a.getString(R.string.tsoc_never))
        }
        leftCol.addView(curve, LinearLayout.LayoutParams(-1, -2))
        leftCol.addView(now, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        leftCol.addView(foot, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        rightCol.addView(header, LinearLayout.LayoutParams(-1, -2))
        rightCol.addView(tableScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(leftCol, LinearLayout.LayoutParams(0, -2, 1.15f))
        body.addView(rightCol, LinearLayout.LayoutParams(0, avail, 1f).apply { marginStart = dp(28) })
        paint()
        val reset = Rows.ghostButton(a, a.getString(R.string.tsoc_reset)) {
            Windows.confirm(a, a.getString(R.string.tsoc_reset), a.getString(R.string.tsoc_reset_confirm), a.getString(R.string.tsoc_reset)) {
                Thread { TrueSocStore.reset(a); a.runOnUiThread { paint() } }.start()
            }
        }
        Windows.show(a, a.getString(R.string.tsoc_option), body, R.drawable.ic_battery, widthDp = 1500, buttons = listOf(reset), onDismiss = onClose)
    }

    /** The bands' table's text: 20 rows under a fixed header, sized to fit a 720p screen without scrolling. */
    private const val ROW_SP = 12f

    /** Cumulative % drop across a 5 % band shown as passes (e.g. 11.4 % -> "2.3×"), never "0.0×". */
    internal fun formatPasses(drop: Float, locale: Locale = Locale.getDefault()): String {
        if (!drop.isFinite() || drop <= 0f) return "—"
        val tenths = Math.round(drop / TrueSoc.STEP * 10f)
        return if (tenths > 0) String.format(locale, "%.1f×", tenths / 10f) else "—"
    }

    /** One row of the bands' table: the band on the left, the numbers right-aligned. */
    private fun line(c: Context, cells: List<String>, head: Boolean): View = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        val d = c.resources.displayMetrics.density
        if (head) setPadding(0, 0, 0, (2f * d).toInt())
        cells.forEachIndexed { i, t ->
            addView(TextView(c).apply {
                text = t; setTextColor(Themes.color(c, if (head) R.color.text_title else if (i == 0) R.color.text_sub else R.color.text_value))
                windowTextSize(ROW_SP); includeFontPadding = false
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = if (i == 0) Gravity.START else Gravity.END
                fontFeatureSettings = "tnum"
                if (head) titleSpacing = 0.04f
            }, LinearLayout.LayoutParams(0, -2, if (i == 0) 0.8f else 1f))
        }
    }

    /**
     * The table as a curve, read only, in the smart brightness curve's style ([app.mg4dash.brightness.CurveView]):
     * same grid, colours and type; the diagonal (the car's % itself) dashed, the table solid, its points, the car now.
     */
    @SuppressLint("ViewConstructor")
    class Curve(
        context: Context,
        private val table: () -> FloatArray,
        private val now: () -> Float?,
        private val maxHeightPx: Int = (380 * context.resources.displayMetrics.density).toInt(),
    ) : View(context) {
        private val d = resources.displayMetrics.density
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = Rows.VALUE_SP * Rows.scale(context) * resources.displayMetrics.scaledDensity }
        private val value = Themes.color(context, R.color.text_value)
        private val sub = Themes.color(context, R.color.text_sub)
        private val title = Themes.color(context, R.color.text_title)
        private val grid = Themes.color(context, R.color.panel_border)

        private val left get() = text.measureText("100 %") + 12 * d
        private val right get() = width - 10 * d
        private val top get() = 18 * d
        private val bottom get() = height - 36 * d
        internal fun x(car: Float) = left + (right - left) * car / 100f
        internal fun y(t: Float) = bottom - (bottom - top) * t / 100f

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            setMeasuredDimension(w, (w * 0.6f).toInt().coerceAtMost(maxHeightPx))
        }

        override fun onDraw(c: Canvas) {
            // Grid: 0, 25, 50, 75, 100 on both axes
            line.pathEffect = null; line.strokeWidth = 1 * d; line.color = grid
            for (v in listOf(0f, 25f, 50f, 75f, 100f)) { c.drawLine(left, y(v), right, y(v), line); c.drawLine(x(v), top, x(v), bottom, line) }
            text.color = title; text.textAlign = Paint.Align.RIGHT
            val baseline = -(text.ascent() + text.descent()) / 2f
            for (v in listOf(0f, 50f, 100f)) c.drawText("${v.toInt()} %", left - 6 * d, y(v) + baseline, text)
            text.textAlign = Paint.Align.CENTER
            for (v in listOf(0f, 50f, 100f)) {
                val label = "${v.toInt()} %"; val half = text.measureText(label) / 2f
                c.drawText(label, x(v).coerceIn(left + half, width - half), height - 8 * d, text)
            }
            // The axes' names: the car's % across (bottom, between the numbers), the true SOC up (top left)
            text.color = sub
            c.drawText(context.getString(R.string.tsoc_axis_car), (x(25f) + x(50f)) / 2f, height - 8 * d, text)
            text.textAlign = Paint.Align.LEFT
            c.drawText(context.getString(R.string.tsoc_axis_true), left + 6 * d, top - text.ascent() + 2 * d, text)
            // The diagonal: the car's % itself, dashed
            line.color = title; line.strokeWidth = 2 * d; line.pathEffect = DashPathEffect(floatArrayOf(7 * d, 6 * d), 0f)
            c.drawLine(x(0f), y(0f), x(100f), y(100f), line)
            // The table
            val t = table()
            line.pathEffect = null; line.color = value; line.strokeWidth = 3 * d
            c.drawPath(Path().apply { moveTo(x(0f), y(t[0])); for (k in 1 until TrueSoc.POINTS) lineTo(x(k * TrueSoc.STEP), y(t[k])) }, line)
            fill.color = value
            for (k in 0 until TrueSoc.POINTS) c.drawCircle(x(k * TrueSoc.STEP), y(t[k]), 3.5f * d, fill)
            // The car now
            now()?.let { car ->
                val tv = TrueSoc.toTrue(car, t)
                line.color = sub; line.strokeWidth = 1.5f * d; line.pathEffect = DashPathEffect(floatArrayOf(3 * d, 5 * d), 0f)
                c.drawLine(x(car), top, x(car), bottom, line); line.pathEffect = null
                fill.color = sub; c.drawCircle(x(car), y(tv), 6 * d, fill)
            }
        }
    }
}
