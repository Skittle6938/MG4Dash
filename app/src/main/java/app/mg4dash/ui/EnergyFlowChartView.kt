package app.mg4dash.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import app.mg4dash.energy.PowerFlowHistory
import app.mg4dash.energy.PowerFlowHistory.Snapshot
import app.mg4dash.energy.PowerFlowHistory.Window
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

/**
 * Glowing live Energy Flow spline chart (Drivetrain Out above 0 kW in cyan, Regen Braking below 0 kW in emerald)
 * with layered long-tail ribbons, zero-line, NOW beam, and live NET / OUT / REGEN callouts.
 *
 * Zero BlurMaskFilter usage and pre-allocated paths/paints for silky 60fps hardware-accelerated rendering.
 */
class EnergyFlowChartView(context: Context) : View(context) {

    private val d = resources.displayMetrics.density
    private val medFont = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val boldFont = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private val valueFont = Themes.valueFont(context)

    private var snapshot: Snapshot? = null
    private var window: Window = Window.M15

    // Pre-allocated drawing objects (zero GC in onDraw)
    private val bgRect = RectF()
    private val pillRect = RectF()
    private val driveLine = Path()
    private val driveFill = Path()
    private val driveTail1 = Path()
    private val driveTail2 = Path()
    private val regenLine = Path()
    private val regenFill = Path()
    private val regenTail1 = Path()
    private val regenTail2 = Path()

    private val xs = FloatArray(64)
    private val driveYs = FloatArray(64)
    private val regenYs = FloatArray(64)
    private val smoothDrive1 = FloatArray(64)
    private val smoothDrive2 = FloatArray(64)
    private val smoothRegen1 = FloatArray(64)
    private val smoothRegen2 = FloatArray(64)

    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val gridP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * d
        color = 0x16FFFFFF
    }
    private val zeroLineP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * d
        color = 0x5594A3B8
        pathEffect = DashPathEffect(floatArrayOf(5f * d, 4f * d), 0f)
    }
    private val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        fontFeatureSettings = "tnum"
    }

    // Cached shaders rebuilt only on size change
    private var cachedW = 0f
    private var cachedH = 0f
    private var bgShader: LinearGradient? = null
    private var driveFillShader: LinearGradient? = null
    private var driveTailShader: LinearGradient? = null
    private var regenFillShader: LinearGradient? = null
    private var regenTailShader: LinearGradient? = null
    private var nowBeamShader: LinearGradient? = null
    private var leftFadeShader: LinearGradient? = null

    fun setSnapshot(next: Snapshot, w: Window) {
        snapshot = next
        window = w
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cachedW = 0f
        cachedH = 0f
    }

    private fun ensureShaders(w: Float, h: Float, plotTop: Float, zeroY: Float, plotBottom: Float, plotLeft: Float) {
        if (cachedW == w && cachedH == h && bgShader != null) return
        cachedW = w
        cachedH = h
        bgShader = LinearGradient(0f, 0f, 0f, h, BG_TOP, BG_BOTTOM, Shader.TileMode.CLAMP)
        driveFillShader = LinearGradient(
            0f, plotTop, 0f, zeroY,
            intArrayOf(0x6622D3EE, 0x2606B6D4, 0x0506B6D4),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        driveTailShader = LinearGradient(
            0f, plotTop, 0f, zeroY,
            intArrayOf(0x2E38BDF8, 0x100EA5E9, 0x000EA5E9),
            floatArrayOf(0f, 0.6f, 1f),
            Shader.TileMode.CLAMP,
        )
        regenFillShader = LinearGradient(
            0f, zeroY, 0f, plotBottom,
            intArrayOf(0x0610B981, 0x2E10B981, 0x7034D399),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        regenTailShader = LinearGradient(
            0f, zeroY, 0f, plotBottom,
            intArrayOf(0x0010B981, 0x1410B981, 0x3034D399),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        nowBeamShader = LinearGradient(
            0f, plotTop, 0f, plotBottom,
            intArrayOf(0x1822D3EE, 0xAA22D3EE.toInt(), 0xAA34D399.toInt(), 0x1834D399),
            floatArrayOf(0f, 0.42f, 0.72f, 1f),
            Shader.TileMode.CLAMP,
        )
        leftFadeShader = LinearGradient(
            plotLeft, 0f, plotLeft + 34f * d, 0f,
            intArrayOf(BG_BOTTOM, 0x00070D17),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        val padL = 36f * d
        val padR = 14f * d
        val padT = 14f * d
        val padB = 26f * d
        val plotLeft = padL
        val plotRight = w - padR
        val plotTop = padT + 4f * d
        val plotBottom = h - padB
        val plotW = (plotRight - plotLeft).coerceAtLeast(1f)
        val plotH = (plotBottom - plotTop).coerceAtLeast(1f)
        val zeroY = plotTop + plotH * 0.60f
        val posH = (zeroY - plotTop).coerceAtLeast(1f)
        val negH = (plotBottom - zeroY).coerceAtLeast(1f)

        ensureShaders(w, h, plotTop, zeroY, plotBottom, plotLeft)

        // 1. Dark cockpit card background
        bgRect.set(0f, 0f, w, h)
        val cornerR = 16f * d
        fillP.shader = bgShader
        canvas.drawRoundRect(bgRect, cornerR, cornerR, fillP)
        fillP.shader = null

        strokeP.color = 0x2238BDF8
        strokeP.strokeWidth = 1f * d
        canvas.drawRoundRect(bgRect, cornerR, cornerR, strokeP)

        val snap = snapshot ?: return
        val n = snap.driveSeries.size.coerceAtMost(xs.size)
        if (n < 2) return

        // Auto-scale Y bounds cleanly
        var peakDrive = 35f
        var peakRegen = 20f
        for (i in 0 until n) {
            if (snap.driveSeries[i] > peakDrive) peakDrive = snap.driveSeries[i]
            if (snap.regenSeries[i] > peakRegen) peakRegen = snap.regenSeries[i]
        }
        val maxDriveKw = niceCeil(peakDrive * 1.15f, 20f)
        val maxRegenKw = niceCeil(peakRegen * 1.15f, 20f)

        // 2. Subtle grid & Y-axis labels
        val gridCols = 4
        for (c in 0..gridCols) {
            val gx = plotLeft + plotW * (c.toFloat() / gridCols)
            canvas.drawLine(gx, plotTop, gx, plotBottom, gridP)
        }
        val posSteps = 2
        for (s in 1..posSteps) {
            val gy = zeroY - posH * (s.toFloat() / posSteps)
            canvas.drawLine(plotLeft, gy, plotRight, gy, gridP)
        }
        val negY = zeroY + negH * 0.72f
        canvas.drawLine(plotLeft, negY, plotRight, negY, gridP)

        // Dashed 0 kW baseline
        canvas.drawLine(plotLeft, zeroY, plotRight, zeroY, zeroLineP)

        textP.typeface = medFont
        textP.textSize = 10.5f * d
        textP.textAlign = Paint.Align.RIGHT
        textP.color = 0x8094A3B8.toInt()
        canvas.drawText("+${maxDriveKw.toInt()}", plotLeft - 6f * d, plotTop + 8f * d, textP)
        canvas.drawText("+${(maxDriveKw / 2f).toInt()}", plotLeft - 6f * d, zeroY - posH * 0.5f + 4f * d, textP)
        canvas.drawText("0", plotLeft - 6f * d, zeroY + 4f * d, textP)
        canvas.drawText("-${maxRegenKw.toInt()}", plotLeft - 6f * d, plotBottom - 2f * d, textP)

        // 3. Compute coordinates + two longer-tail smoothed echoes
        val stepX = plotW / (n - 1).toFloat()
        var emaD1 = snap.driveSeries[0]
        var emaD2 = snap.driveSeries[0]
        var emaR1 = snap.regenSeries[0]
        var emaR2 = snap.regenSeries[0]
        for (i in 0 until n) {
            xs[i] = plotLeft + i * stepX
            val dv = snap.driveSeries[i]
            val rv = snap.regenSeries[i]
            emaD1 = emaD1 * 0.72f + dv * 0.28f
            emaD2 = emaD2 * 0.86f + dv * 0.14f
            emaR1 = emaR1 * 0.72f + rv * 0.28f
            emaR2 = emaR2 * 0.86f + rv * 0.14f

            driveYs[i] = zeroY - (dv / maxDriveKw).coerceIn(0f, 1f) * posH
            smoothDrive1[i] = zeroY - (emaD1 / maxDriveKw).coerceIn(0f, 1f) * posH
            smoothDrive2[i] = zeroY - (emaD2 / maxDriveKw).coerceIn(0f, 1f) * posH

            regenYs[i] = zeroY + (rv / maxRegenKw).coerceIn(0f, 1f) * negH
            smoothRegen1[i] = zeroY + (emaR1 / maxRegenKw).coerceIn(0f, 1f) * negH
            smoothRegen2[i] = zeroY + (emaR2 / maxRegenKw).coerceIn(0f, 1f) * negH
        }

        // Build smooth cubic spline paths
        buildSpline(xs, smoothDrive2, n, driveTail2, null, zeroY)
        buildSpline(xs, smoothDrive1, n, driveTail1, null, zeroY)
        buildSpline(xs, driveYs, n, driveLine, driveFill, zeroY)

        buildSpline(xs, smoothRegen2, n, regenTail2, null, zeroY)
        buildSpline(xs, smoothRegen1, n, regenTail1, null, zeroY)
        buildSpline(xs, regenYs, n, regenLine, regenFill, zeroY)

        // 4. Draw layered glowing ribbons (Drivetrain Out — Cyan)
        fillP.shader = driveFillShader
        canvas.drawPath(driveFill, fillP)
        fillP.shader = null

        // Longer trailing echo ribbons
        strokeP.color = 0x2638BDF8
        strokeP.strokeWidth = 3.2f * d
        canvas.drawPath(driveTail2, strokeP)
        strokeP.color = 0x4522D3EE
        strokeP.strokeWidth = 2.0f * d
        canvas.drawPath(driveTail1, strokeP)

        // Main neon glow (3-pass, zero BlurMaskFilter)
        strokeP.color = 0x2822D3EE
        strokeP.strokeWidth = 8.5f * d
        canvas.drawPath(driveLine, strokeP)
        strokeP.color = 0x6622D3EE
        strokeP.strokeWidth = 4.2f * d
        canvas.drawPath(driveLine, strokeP)
        strokeP.color = CYAN_CORE
        strokeP.strokeWidth = 2.1f * d
        canvas.drawPath(driveLine, strokeP)

        // 5. Draw layered glowing ribbons (Regen Braking — Emerald)
        fillP.shader = regenFillShader
        canvas.drawPath(regenFill, fillP)
        fillP.shader = null

        strokeP.color = 0x2434D399
        strokeP.strokeWidth = 3.2f * d
        canvas.drawPath(regenTail2, strokeP)
        strokeP.color = 0x4510B981
        strokeP.strokeWidth = 2.0f * d
        canvas.drawPath(regenTail1, strokeP)

        strokeP.color = 0x2810B981
        strokeP.strokeWidth = 8.5f * d
        canvas.drawPath(regenLine, strokeP)
        strokeP.color = 0x6634D399
        strokeP.strokeWidth = 4.2f * d
        canvas.drawPath(regenLine, strokeP)
        strokeP.color = REGEN_CORE
        strokeP.strokeWidth = 2.1f * d
        canvas.drawPath(regenLine, strokeP)

        // Soft fade on the left edge so old tails dissolve smoothly
        fillP.shader = leftFadeShader
        canvas.drawRect(plotLeft, plotTop, plotLeft + 34f * d, plotBottom, fillP)
        fillP.shader = null

        // 6. Glowing NOW vertical beam + live endpoint dots
        strokeP.shader = nowBeamShader
        strokeP.strokeWidth = 2f * d
        canvas.drawLine(plotRight, plotTop, plotRight, plotBottom, strokeP)
        strokeP.shader = null

        val lastDriveY = driveYs[n - 1]
        val lastRegenY = regenYs[n - 1]
        drawLiveDot(canvas, plotRight, lastDriveY, CYAN_CORE)
        drawLiveDot(canvas, plotRight, lastRegenY, REGEN_CORE)

        // 7. Live compact callouts anchored near NOW (top-right NET + OUT / REGEN pills)
        val netColor = if (snap.netKw < -0.5f) REGEN_CORE else CYAN_CORE
        val netSign = if (snap.netKw >= 0f) "+" else "−"
        val netText = String.format(Locale.US, "%s%.1f kW", netSign, kotlin.math.abs(snap.netKw))

        textP.textAlign = Paint.Align.RIGHT
        textP.typeface = medFont
        textP.textSize = 10f * d
        textP.color = 0x99CBD5E1.toInt()
        canvas.drawText("NET", plotRight - 8f * d, plotTop + 12f * d, textP)

        textP.typeface = valueFont
        textP.textSize = 21f * d
        textP.color = netColor
        canvas.drawText(netText, plotRight - 8f * d, plotTop + 34f * d, textP)

        // Compact OUT / REGEN pills on top-left of chart
        drawSeriesPill(
            canvas,
            plotLeft + 8f * d,
            plotTop + 6f * d,
            String.format(Locale.US, "OUT +%.1f", snap.liveDriveKw),
            CYAN_CORE,
            0x2806B6D4,
        )
        drawSeriesPill(
            canvas,
            plotLeft + 8f * d,
            plotBottom - 26f * d,
            String.format(Locale.US, "REGEN -%.1f", snap.liveRegenKw),
            REGEN_CORE,
            0x2810B981,
        )

        // 8. Time axis labels along bottom
        textP.typeface = medFont
        textP.textSize = 10.5f * d
        textP.color = 0x8094A3B8.toInt()
        val labelY = h - 8f * d
        val totalMin = max(1, (snap.spanMs / 60_000L).toInt())
        textP.textAlign = Paint.Align.LEFT
        canvas.drawText("${totalMin}m ago", plotLeft, labelY, textP)
        textP.textAlign = Paint.Align.CENTER
        if (totalMin >= 4) {
            canvas.drawText("${totalMin / 2}m", plotLeft + plotW * 0.5f, labelY, textP)
        }
        textP.textAlign = Paint.Align.RIGHT
        textP.color = 0xCC22D3EE.toInt()
        canvas.drawText("NOW", plotRight, labelY, textP)
    }

    private fun drawLiveDot(canvas: Canvas, x: Float, y: Float, color: Int) {
        fillP.color = (color and 0x00FFFFFF) or (0x40 shl 24)
        canvas.drawCircle(x, y, 8f * d, fillP)
        fillP.color = color
        canvas.drawCircle(x, y, 4.2f * d, fillP)
        fillP.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(x, y, 1.8f * d, fillP)
    }

    private fun drawSeriesPill(canvas: Canvas, left: Float, top: Float, label: String, dotColor: Int, bgColor: Int) {
        textP.typeface = boldFont
        textP.textSize = 10.5f * d
        textP.textAlign = Paint.Align.LEFT
        val tw = textP.measureText(label)
        val h = 21f * d
        val w = tw + 22f * d
        pillRect.set(left, top, left + w, top + h)
        fillP.color = bgColor
        canvas.drawRoundRect(pillRect, h * 0.5f, h * 0.5f, fillP)
        strokeP.color = (dotColor and 0x00FFFFFF) or (0x55 shl 24)
        strokeP.strokeWidth = 1f * d
        canvas.drawRoundRect(pillRect, h * 0.5f, h * 0.5f, strokeP)
        fillP.color = dotColor
        canvas.drawCircle(left + 8.5f * d, top + h * 0.5f, 3f * d, fillP)
        textP.color = 0xFFE2E8F0.toInt()
        canvas.drawText(label, left + 15f * d, top + h * 0.67f, textP)
    }

    private fun buildSpline(
        xs: FloatArray,
        ys: FloatArray,
        n: Int,
        lineOut: Path,
        fillOut: Path?,
        zeroY: Float,
    ) {
        lineOut.rewind()
        lineOut.moveTo(xs[0], ys[0])
        for (i in 0 until n - 1) {
            val x0 = xs[max(0, i - 1)]
            val y0 = ys[max(0, i - 1)]
            val x1 = xs[i]
            val y1 = ys[i]
            val x2 = xs[i + 1]
            val y2 = ys[i + 1]
            val x3 = xs[kotlin.math.min(n - 1, i + 2)]
            val y3 = ys[kotlin.math.min(n - 1, i + 2)]

            val cp1x = x1 + (x2 - x0) / 6f
            val cp1y = y1 + (y2 - y0) / 6f
            val cp2x = x2 - (x3 - x1) / 6f
            val cp2y = y2 - (y3 - y1) / 6f
            lineOut.cubicTo(cp1x, cp1y, cp2x, cp2y, x2, y2)
        }
        if (fillOut != null) {
            fillOut.rewind()
            fillOut.addPath(lineOut)
            fillOut.lineTo(xs[n - 1], zeroY)
            fillOut.lineTo(xs[0], zeroY)
            fillOut.close()
        }
    }

    private fun niceCeil(v: Float, step: Float): Float =
        (ceil((v / step).toDouble()).toFloat() * step).coerceAtLeast(step)

    companion object {
        private const val BG_TOP = 0xFF0A1422.toInt()
        private const val BG_BOTTOM = 0xFF060B14.toInt()
        private const val CYAN_CORE = 0xFF22D3EE.toInt()
        private const val REGEN_CORE = 0xFF34D399.toInt()
    }
}
