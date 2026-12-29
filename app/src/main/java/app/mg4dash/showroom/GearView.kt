package app.mg4dash.showroom

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import app.mg4dash.R
import app.mg4dash.ui.Kit
import app.mg4dash.ui.Themes

/**
 * Hardware-accelerated gear lever indicator (P R N D) with 2-pass alpha glow instead of LAYER_TYPE_SOFTWARE / BlurMaskFilter.
 */
class GearView(context: Context, private val kit: Kit) : View(context) {
    var gear: Int? = null
        set(v) { if (field != v) { field = v; invalidate() } }

    private val cell = kit.dp(38).toFloat()
    private val epbW = kit.dp(42).toFloat(); private val epbH = kit.dp(30).toFloat(); private val epbGap = kit.dp(12).toFloat()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = app.mg4dash.ui.Fonts.medium }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val on = Themes.color(context, R.color.text_value)
    private val off = Themes.color(context, R.color.text_sub)
    private val action = Themes.color(context, R.color.accent_action)
    private val danger = Themes.color(context, R.color.accent_danger)
    private val barRect = RectF()
    private val epbPath = Path().apply {
        addCircle(18f, 13f, 8.6f, Path.Direction.CW)
        addArc(RectF(2.8f, -1f, 30.8f, 27f), 141f, 78f)
        addArc(RectF(5.2f, -1f, 33.2f, 27f), -39f, 78f)
    }
    private val pLetter = Path().apply {
        moveTo(15.7f, 17.6f); lineTo(15.7f, 8.6f); lineTo(18.7f, 8.6f)
        arcTo(RectF(16f, 8.6f, 21.4f, 14f), -90f, 180f); lineTo(15.7f, 14f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension((epbW + epbGap + 4 * cell).toInt(), kit.dp(46))

    override fun onDraw(c: Canvas) {
        val g = gear ?: return
        val x0 = width - 4 * cell
        val mid = kit.dp(21).toFloat()
        val pad = kit.dp(8).toFloat()
        val h = kit.dp(3).toFloat()
        val r = kit.dp(2).toFloat()
        val glowExpand = kit.dp(3).toFloat()
        val spActive = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 34f, resources.displayMetrics)
        val spIdle = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 26f, resources.displayMetrics)
        for (i in 0 until 4) {
            val active = i == g - 1
            text.color = if (active) on else off
            text.textSize = if (active) spActive else spIdle
            val cx = x0 + cell * (i + .5f)
            c.drawText(GEARS[i], cx, mid - (text.descent() + text.ascent()) / 2, text)
            if (active) {
                val y = mid + kit.dp(21)
                line.color = action
                line.alpha = 72
                barRect.set(cx - cell / 2 + pad - glowExpand, y - glowExpand * 0.6f, cx + cell / 2 - pad + glowExpand, y + h + glowExpand * 0.6f)
                c.drawRoundRect(barRect, r + glowExpand, r + glowExpand, line)
                line.alpha = 255
                barRect.set(cx - cell / 2 + pad, y, cx + cell / 2 - pad, y + h)
                c.drawRoundRect(barRect, r, r, line)
            }
        }
        if (g == 1) telltale(c, x0 - epbGap - epbW, mid - epbH / 2)
    }

    private fun telltale(c: Canvas, left: Float, top: Float) {
        c.save(); c.translate(left, top); c.scale(epbW / 36f, epbH / 26f)
        icon.color = danger
        // Soft outer glow pass (hardware-accelerated)
        icon.alpha = 65; icon.strokeWidth = 4.6f; c.drawPath(epbPath, icon)
        icon.strokeWidth = 4.0f; c.drawPath(pLetter, icon)
        // Crisp foreground pass
        icon.alpha = 255; icon.strokeWidth = 2.2f; c.drawPath(epbPath, icon)
        icon.strokeWidth = 2.0f; c.drawPath(pLetter, icon)
        c.restore()
    }

    private companion object { val GEARS = arrayOf("P", "R", "N", "D") }
}
