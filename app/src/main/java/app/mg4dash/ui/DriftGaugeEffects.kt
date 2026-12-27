package app.mg4dash.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.ColorUtils
import kotlin.math.abs

/** What [DriftPowerGaugeView] draws with, on the main thread: a glowing arc and the needle. No blur filter, so that it is quick. */
internal object DriftGaugeEffects {
    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()

    /** An arc, with a halo around it as strong as [bloomStrength]; 0: none. */
    fun drawBloomArc(
        canvas: Canvas,
        oval: RectF,
        startAngle: Float,
        sweepAngle: Float,
        strokeWidth: Float,
        color: Int,
        bloomStrength: Float,
    ) {
        if (abs(sweepAngle) < 0.05f || strokeWidth <= 0f) return
        fun arc(width: Float, colour: Int) {
            strokeP.strokeWidth = width; strokeP.color = colour
            canvas.drawArc(oval, startAngle, sweepAngle, false, strokeP)
        }
        strokeP.strokeCap = Paint.Cap.ROUND
        val bloom = bloomStrength.coerceIn(0f, 1.5f) * 0.45f
        if (bloom > 0.04f) {
            // The halo, from the outside in
            arc(strokeWidth * (2.65f + bloom * 0.35f), ColorUtils.setAlphaComponent(color, (26f * bloom).toInt()))
            arc(strokeWidth * (1.75f + bloom * 0.18f), ColorUtils.setAlphaComponent(color, (56f * bloom).toInt()))
            arc(strokeWidth * 1.24f, ColorUtils.setAlphaComponent(color, (96f * bloom).toInt()))
        }
        arc(strokeWidth, color)
        // A strong one is lighter in its middle
        if (bloom > 0.55f && strokeWidth >= 2.2f) {
            arc((strokeWidth * 0.32f).coerceAtLeast(1f), ColorUtils.setAlphaComponent(ColorUtils.blendARGB(color, Color.WHITE, 0.58f), (115f * (bloom - 0.3f)).toInt()))
        }
    }

    /** The arcade dial's needle, from [innerR] to [outerR] only: the figures in the middle stay clear. */
    fun drawRimNeedle(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        innerR: Float,
        outerR: Float,
        angleRad: Float,
        coreColor: Int,
        glowColor: Int,
        density: Float,
    ) {
        val d = density.coerceAtLeast(0.75f)
        val save = canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(Math.toDegrees(angleRad.toDouble()).toFloat())
        drawArrow(canvas, innerR, outerR, (outerR - innerR).coerceAtLeast(4f), d, coreColor, glowColor, ColorUtils.blendARGB(coreColor, Color.WHITE, 0.55f))
        canvas.restoreToCount(save)
    }

    /** An arrow pointing right, from [startR] to [endR], with a smaller one in its tail. */
    private fun drawArrow(
        c: Canvas, startR: Float, endR: Float, len: Float, d: Float,
        coreColor: Int, glowColor: Int, hotCore: Int,
    ) {
        val wingHalf = 6.4f * d
        val shaftHalf = 2.2f * d
        val headBack = endR - len * 0.42f
        val notchX = headBack + len * 0.14f

        path.reset()
        path.moveTo(endR + 2f * d, 0f)
        path.lineTo(headBack, -wingHalf)
        path.lineTo(notchX, -shaftHalf)
        path.lineTo(startR, -shaftHalf * 0.85f)
        path.lineTo(startR + len * 0.08f, 0f)
        path.lineTo(startR, shaftHalf * 0.85f)
        path.lineTo(notchX, shaftHalf)
        path.lineTo(headBack, wingHalf)
        path.close()

        // Its light, then the arrow
        strokeP.strokeWidth = 8.5f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 46)
        c.drawPath(path, strokeP)
        strokeP.strokeWidth = 4.0f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 112)
        c.drawPath(path, strokeP)
        fillP.color = coreColor
        c.drawPath(path, fillP)

        val tailX = startR + len * 0.24f
        path.reset()
        path.moveTo(tailX + 4f * d, 0f)
        path.lineTo(tailX - 4f * d, -wingHalf * 0.72f)
        path.lineTo(tailX - 1f * d, 0f)
        path.lineTo(tailX - 4f * d, wingHalf * 0.72f)
        path.close()
        fillP.color = ColorUtils.setAlphaComponent(hotCore, 200)
        c.drawPath(path, fillP)

        // The line along its middle, and the light at its tip
        strokeP.strokeCap = Paint.Cap.ROUND
        strokeP.strokeWidth = 1.6f * d
        strokeP.color = hotCore
        c.drawLine(startR + len * 0.14f, 0f, endR + 0.5f * d, 0f, strokeP)
        fillP.color = Color.WHITE
        c.drawCircle(endR + 1.5f * d, 0f, 1.35f * d, fillP)
    }
}
