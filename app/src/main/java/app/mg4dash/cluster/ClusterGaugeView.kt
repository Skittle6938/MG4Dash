/*
 * MG4Dash — 260×260 custom 7" instrument cluster gauge view.
 * Drawn in a virtual 260×260 canvas scaled cleanly to either the real Display #1 cluster cutout
 * or the live Settings preview window. Always rendered on the MG4 cluster's exact #0C0C0C black
 * so it blends seamlessly with the surrounding instrument panel.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.mg4dash.cluster

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import app.mg4dash.R
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeKind
import app.mg4dash.ui.DriftGaugeMath
import app.mg4dash.ui.DriftGaugeThemes
import app.mg4dash.ui.DriftPowerGaugeView
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class ClusterGaugeView(context: Context) : FrameLayout(context) {

    /** Embedded high-fidelity [DriftPowerGaugeView] running in compact 260×260 cluster mode. */
    internal val driftView = DriftPowerGaugeView(context).apply {
        clusterMode = true
        clusterBgColor = CLUSTER_BG
        visibility = View.VISIBLE
    }

    private var lastDriftMode: Int? = null

    /** Active gauge kind being drawn. */
    var gaugeKind: ClusterGaugeKind = ClusterGaugeKind.DRIFT_POWER
        private set

    init {
        setWillNotDraw(false)
        addView(driftView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** Latest snapshot. */
    private var snapshot: ClusterSnapshot = ClusterSnapshot()

    /** Animated values for butter-smooth needle/arc motion between ticks. */
    private var shownPowerKw: Float? = null
    private var shownArcFrac: Float = 0f
    private var peakHoldFrac: Float = 0f
    private var peakHoldUntilMs: Long = 0L
    private var anim: ValueAnimator? = null

    private val locale: Locale get() = resources.configuration.locales[0]

    // ── Palette (high-contrast dark cluster theme) ──
    private val bgColor = CLUSTER_BG
    private val trackColor = Color.rgb(0x23, 0x28, 0x33)
    private val dividerColor = Color.rgb(0x2C, 0x33, 0x42)
    private val textPrimary = Color.WHITE
    private val textMuted = Color.rgb(0x9A, 0xA5, 0xB8)
    private val textDim = Color.rgb(0x63, 0x6E, 0x82)
    private val powerColor = Color.rgb(0xFF, 0x8A, 0x2B)      // vibrant amber-orange
    private val powerHighColor = Color.rgb(0xFF, 0x4B, 0x3A)  // sport red-coral
    private val regenColor = Color.rgb(0x29, 0xC7, 0xFF)      // crisp electric cyan
    private val chargeColor = Color.rgb(0x2E, 0xDF, 0x86)     // emerald green
    private val warnColor = Color.rgb(0xFF, 0xC0, 0x4D)
    private val dangerColor = Color.rgb(0xFF, 0x4D, 0x5A)

    // ── Pre-allocated Paints, Paths & Rects (zero allocation in onDraw) ──
    private val arcRect = RectF()
    private val pillRect = RectF()
    private val barRect = RectF()
    private val carRect = RectF()
    private val wheelRect = RectF()
    private val needlePath = Path()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = trackColor
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
        color = textDim
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.0f
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val bigText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textPrimary
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        fontFeatureSettings = "tnum"
    }
    private val labelText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textMuted
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val smallText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textMuted
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
    }
    private val valueText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textPrimary
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        fontFeatureSettings = "tnum"
    }

    /** Push a new gauge kind + telemetry snapshot and smoothly animate arc/needle changes. */
    fun bind(kind: ClusterGaugeKind, snap: ClusterSnapshot, animateMs: Long = 360L) {
        val kindChanged = kind != gaugeKind
        gaugeKind = kind
        snapshot = snap

        if (kind == ClusterGaugeKind.DRIFT_POWER) {
            anim?.cancel()
            if (driftView.visibility != View.VISIBLE) driftView.visibility = View.VISIBLE
            bindDriftView(snap, animateMs)
            invalidate()
            return
        }

        if (driftView.visibility != View.GONE) driftView.visibility = View.GONE

        val targetFrac = targetFraction(kind, snap)
        val targetKw = snap.powerKw
        val nowMs = android.os.SystemClock.uptimeMillis()
        if (targetFrac > peakHoldFrac || nowMs > peakHoldUntilMs) {
            peakHoldFrac = maxOf(0f, targetFrac)
            peakHoldUntilMs = nowMs + 2_200L
        }

        val startFrac = if (kindChanged) targetFrac else shownArcFrac
        val startKw = if (kindChanged) targetKw else shownPowerKw

        anim?.cancel()
        if (animateMs <= 0L || kindChanged || !isAttachedToWindow) {
            shownArcFrac = targetFrac
            shownPowerKw = targetKw
            invalidate()
            return
        }

        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = animateMs
            interpolator = DecelerateInterpolator()
            addUpdateListener { va ->
                val t = va.animatedValue as Float
                shownArcFrac = startFrac + (targetFrac - startFrac) * t
                shownPowerKw = when {
                    targetKw == null -> null
                    startKw == null -> targetKw
                    else -> startKw + (targetKw - startKw) * t
                }
                invalidate()
            }
            start()
        }
    }

    private fun bindDriftView(s: ClusterSnapshot, animateMs: Long) {
        val theme = s.driftTheme ?: DriftGaugeThemes.modeFor(s.driveMode ?: DriftGaugeThemes.MODE_NORMAL).toResolved()
        val baseScale = DriftGaugeMath.PowerScale.forModel(s.batteryModel, s.xpower, s.maxKw.toFloat())
        driftView.powerScale = baseScale.copy(maxDrawKw = s.maxKw.toFloat().coerceAtLeast(100f))
        driftView.voltageRange = DriftGaugeMath.VoltageRange.forModel(s.batteryModel)
        driftView.showHvGauge = s.showHvPack
        driftView.powerUnit = s.powerUnit
        driftView.shiftLights = s.shiftLights
        driftView.openingSweep = s.openingSweep
        driftView.clusterFxEnabled = s.clusterFx
        driftView.clusterSocPercent = s.socPercent
        driftView.clusterSocExact = s.socExact

        val telemetry = DriftGaugeMath.DriftGaugeTelemetry(
            kw = s.powerKw,
            volts = s.packVolts,
            amps = s.packAmps,
            consPer100 = s.consPer100 ?: s.tripAvgPer100,
            tripAvgPer100 = s.tripAvgPer100,
            consSource = s.consSource,
            plugged = s.charging || s.chargeDone,
            charging = s.charging,
            speedKmh = s.speedKmh,
        )

        val prevMode = lastDriftMode
        if (s.driveMode != null) lastDriftMode = s.driveMode
        val modeChanged = prevMode != null && s.driveMode != null && prevMode != s.driveMode

        if (animateMs <= 0L) {
            driftView.setThemeForTest(theme, fxTimeMs = 1_200L)
            driftView.setSnapshotForTest(
                t = telemetry,
                holdDrawKw = (s.powerKw ?: 0f).coerceAtLeast(0f),
                peakDrawKw = maxOf(s.powerKw ?: 0f, 0f),
            )
        } else {
            driftView.staticForTest = false
            driftView.setTheme(theme, animate = true)
            if (modeChanged) driftView.triggerModeSweepIfEnabled()
            driftView.updateTelemetry(telemetry)
        }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        anim = null
        super.onDetachedFromWindow()
    }

    private fun targetFraction(kind: ClusterGaugeKind, s: ClusterSnapshot): Float = when (kind) {
        ClusterGaugeKind.DRIFT_POWER, ClusterGaugeKind.DRIFT_LITE, ClusterGaugeKind.POWER ->
            s.powerKw?.let { ClusterPolicy.powerArcFraction(it, s.maxKw.toFloat()) } ?: 0f
        ClusterGaugeKind.CONSUMPTION -> {
            val kw = s.powerKw
            when {
                kw == null -> 0f
                kw < 0f -> ClusterPolicy.powerArcFraction(kw, s.maxKw.toFloat()) // negative -1..0
                else -> ClusterPolicy.instantWhPerUnit(kw, s.speedKmh, s.miles)
                    ?.let { ClusterPolicy.consumptionFraction(it) }
                    ?: ClusterPolicy.idlePowerFraction(kw)
            }
        }
        ClusterGaugeKind.BATTERY_CABIN -> ((s.socPercent ?: 0f) / 100f).coerceIn(0f, 1f)
        ClusterGaugeKind.CHARGING -> {
            val inKw = s.powerKw?.let { abs(it) } ?: 0f
            val cap = if (s.chargeKind == ChargeKind.DC) 140f else 11f
            (inKw / cap).coerceIn(0f, 1f)
        }
        ClusterGaugeKind.TYRES -> 0f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Always paint solid #0C0C0C so nothing from SAIC's stock navigation screen bleeds through.
        canvas.drawColor(bgColor)
        if (gaugeKind == ClusterGaugeKind.DRIFT_POWER) return
        val minDim = minOf(width, height)
        if (minDim <= 0) return

        val scale = minDim / ClusterPolicy.SIDE_PX.toFloat()
        canvas.save()
        canvas.translate((width - minDim) / 2f, (height - minDim) / 2f)
        canvas.scale(scale, scale)

        when (gaugeKind) {
            ClusterGaugeKind.DRIFT_POWER -> Unit
            ClusterGaugeKind.DRIFT_LITE -> drawDriftLiteGauge(canvas)
            ClusterGaugeKind.POWER -> drawPowerGauge(canvas)
            ClusterGaugeKind.CONSUMPTION -> drawConsumptionGauge(canvas)
            ClusterGaugeKind.BATTERY_CABIN -> drawBatteryCabinGauge(canvas)
            ClusterGaugeKind.TYRES -> drawTyresGauge(canvas)
            ClusterGaugeKind.CHARGING -> drawChargingGauge(canvas)
        }
        canvas.restore()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (gaugeKind != ClusterGaugeKind.CHARGING) {
            val minDim = minOf(width, height)
            if (minDim > 0) {
                val scale = minDim / ClusterPolicy.SIDE_PX.toFloat()
                canvas.save()
                canvas.translate((width - minDim) / 2f, (height - minDim) / 2f)
                canvas.scale(scale, scale)
                drawPageDots(canvas, gaugeKind)
                canvas.restore()
            }
        }
    }

    // ── 0b. Lightweight Vector Drift Power Gauge (5 Drive Modes, zero shaders/particles) ──
    private fun drawDriftLiteGauge(c: Canvas) {
        val s = snapshot
        val theme = s.driftTheme ?: DriftGaugeThemes.modeFor(s.driveMode ?: DriftGaugeThemes.MODE_NORMAL).toResolved()
        when (theme.layout) {
            DriftGaugeThemes.ModeLayout.NORMAL_ARC -> drawDriftLiteNormalArc(c, s, theme)
            DriftGaugeThemes.ModeLayout.ECO_BALANCE -> drawDriftLiteEcoBalance(c, s, theme)
            DriftGaugeThemes.ModeLayout.SPORT_IMPACT -> drawDriftLiteSportImpact(c, s, theme)
            DriftGaugeThemes.ModeLayout.SNOW_DIAL -> drawDriftLiteSnowDial(c, s, theme)
            DriftGaugeThemes.ModeLayout.CUSTOM_DRIFT -> drawDriftLiteCustomCockpit(c, s, theme)
        }
    }

    private fun driftColorFor(frac: Float, theme: DriftGaugeThemes.ResolvedTheme): Int = when {
        frac < -0.01f -> theme.regen
        frac > 0.78f -> theme.redline
        frac > 0.45f -> theme.boost
        else -> theme.cruise
    }

    private fun drawDriftLiteFooter(c: Canvas, s: ClusterSnapshot, theme: DriftGaugeThemes.ResolvedTheme) {
        if (s.showHvPack && (s.packVolts != null || s.packAmps != null)) {
            drawFooterPair(
                c,
                leftLabel = "HV PACK",
                leftVal = s.packVolts?.let { "${it.roundToInt()} V" } ?: "—",
                rightLabel = "AMPS",
                rightVal = s.packAmps?.let { "${if (it > 0.5f) "+" else ""}${it.roundToInt()} A" } ?: "—",
                leftColor = theme.hv,
                rightColor = if ((s.packAmps ?: 0f) < -1f) theme.regen else textPrimary,
            )
        } else {
            drawFooterPair(
                c,
                leftLabel = context.getString(R.string.cluster_lbl_trip),
                leftVal = formatTripAvg(s) ?: s.packVolts?.let { "${it.roundToInt()} V" } ?: "—",
                rightLabel = context.getString(R.string.cluster_lbl_regen),
                rightVal = s.tripRegenKwh?.takeIf { it > 0.05f }?.let { String.format(locale, "%.1f kWh", it) }
                    ?: s.packAmps?.let { "${it.roundToInt()} A" } ?: "—",
                leftColor = textPrimary,
                rightColor = theme.regen,
            )
        }
    }

    private fun drawDriftLiteNormalArc(c: Canvas, s: ClusterSnapshot, theme: DriftGaugeThemes.ResolvedTheme) {
        drawHeaderPill(c, driveModeTitle(s.driveMode), theme.accent, socRightText(s))

        val cx = 130f
        val cy = 132f
        val r = 84f
        val startAngle = 150f
        val totalSweep = 240f
        val zeroAngle = startAngle + totalSweep * 0.28f

        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        trackPaint.color = withAlpha(theme.trackOff, 220)
        trackPaint.strokeWidth = 12f
        c.drawArc(arcRect, startAngle, totalSweep, false, trackPaint)
        drawRadialTick(c, cx, cy, r - 8f, r + 8f, zeroAngle, Color.WHITE, 2.2f)

        val frac = shownArcFrac.coerceIn(-1f, 1f)
        val col = driftColorFor(frac, theme)
        if (abs(frac) > 0.005f) {
            val sweep = if (frac < 0f) frac * (totalSweep * 0.28f) else frac * (totalSweep * 0.72f)
            glowPaint.strokeWidth = 22f
            glowPaint.color = withAlpha(col, 55)
            c.drawArc(arcRect, zeroAngle, sweep, false, glowPaint)
            fillPaint.strokeWidth = 12f
            fillPaint.color = col
            c.drawArc(arcRect, zeroAngle, sweep, false, fillPaint)
        }

        drawCentralPowerHero(c, s, cx, cy, if (abs(frac) > 0.02f) col else theme.textHero)
        drawDriftLiteFooter(c, s, theme)
    }

    private fun drawDriftLiteEcoBalance(c: Canvas, s: ClusterSnapshot, theme: DriftGaugeThemes.ResolvedTheme) {
        drawHeaderPill(c, driveModeTitle(s.driveMode), theme.accent, socRightText(s))

        val cx = 130f
        val cy = 114f
        val r = 68f
        val startAngle = 150f
        val totalSweep = 240f
        val zeroAngle = startAngle + totalSweep * 0.30f

        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        trackPaint.color = withAlpha(theme.trackOff, 230)
        trackPaint.strokeWidth = 11f
        c.drawArc(arcRect, startAngle, totalSweep, false, trackPaint)
        drawRadialTick(c, cx, cy, r - 7f, r + 7f, zeroAngle, Color.WHITE, 2f)

        val frac = shownArcFrac.coerceIn(-1f, 1f)
        val col = driftColorFor(frac, theme)
        if (abs(frac) > 0.005f) {
            val sweep = if (frac < 0f) frac * (totalSweep * 0.30f) else frac * (totalSweep * 0.70f)
            glowPaint.strokeWidth = 19f
            glowPaint.color = withAlpha(col, 60)
            c.drawArc(arcRect, zeroAngle, sweep, false, glowPaint)
            fillPaint.strokeWidth = 11f
            fillPaint.color = col
            c.drawArc(arcRect, zeroAngle, sweep, false, fillPaint)
        }

        drawCentralPowerHero(c, s, cx, cy - 2f, if (frac < -0.02f) theme.regen else theme.textHero, heroSize = 38f)

        val barL = 28f
        val barR = 232f
        val barY = 186f
        val barH = 10f
        barRect.set(barL, barY - barH / 2f, barR, barY + barH / 2f)
        pillPaint.color = Color.rgb(0x18, 0x24, 0x22)
        c.drawRoundRect(barRect, 5f, 5f, pillPaint)
        val sweetL = barL + (barR - barL) * 0.34f
        val sweetR = barL + (barR - barL) * 0.62f
        barRect.set(sweetL, barY - barH / 2f, sweetR, barY + barH / 2f)
        pillPaint.color = withAlpha(theme.accent, 95)
        c.drawRoundRect(barRect, 5f, 5f, pillPaint)
        val norm = ((frac + 0.5f) / 1.5f).coerceIn(0f, 1f)
        val dotX = barL + (barR - barL) * norm
        dotPaint.color = withAlpha(col, 80)
        c.drawCircle(dotX, barY, 8.5f, dotPaint)
        dotPaint.color = col
        c.drawCircle(dotX, barY, 4.8f, dotPaint)

        drawDriftLiteFooter(c, s, theme)
    }

    private fun drawDriftLiteSportImpact(c: Canvas, s: ClusterSnapshot, theme: DriftGaugeThemes.ResolvedTheme) {
        drawHeaderPill(c, driveModeTitle(s.driveMode), theme.accent, socRightText(s))

        val cx = 130f
        val cy = 134f
        val rIn = 74f
        val rOut = 92f
        val startAngle = 148f
        val totalSweep = 244f
        val segCount = 28
        val zeroIdx = 7
        val frac = shownArcFrac.coerceIn(-1f, 1f)
        val activeIdx = if (frac < 0f) {
            zeroIdx - ((-frac) * zeroIdx).roundToInt()
        } else {
            zeroIdx + (frac * (segCount - 1 - zeroIdx)).roundToInt()
        }
        val peakIdx = (zeroIdx + (peakHoldFrac.coerceIn(0f, 1f) * (segCount - 1 - zeroIdx)).roundToInt())
            .coerceIn(zeroIdx, segCount - 1)

        for (i in 0 until segCount) {
            val angle = startAngle + (totalSweep * i / (segCount - 1).toFloat())
            val lit = if (frac < 0f) i in activeIdx until zeroIdx else if (frac > 0.01f) i in zeroIdx..activeIdx else i == zeroIdx
            val isPeak = i == peakIdx && peakHoldFrac > 0.08f
            val segCol = when {
                i < zeroIdx -> theme.regen
                i >= segCount - 6 -> theme.redline
                i >= zeroIdx + 10 -> theme.boost
                else -> theme.accent
            }
            val rad = angle * PI / 180.0
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()
            if (lit) {
                tickPaint.color = withAlpha(segCol, 70)
                tickPaint.strokeWidth = 7.5f
                c.drawLine(cx + rIn * cosA, cy + rIn * sinA, cx + rOut * cosA, cy + rOut * sinA, tickPaint)
                tickPaint.color = segCol
                tickPaint.strokeWidth = 4.2f
                c.drawLine(cx + rIn * cosA, cy + rIn * sinA, cx + rOut * cosA, cy + rOut * sinA, tickPaint)
            } else if (isPeak) {
                tickPaint.color = Color.WHITE
                tickPaint.strokeWidth = 3.2f
                c.drawLine(cx + (rIn - 2f) * cosA, cy + (rIn - 2f) * sinA, cx + (rOut + 2f) * cosA, cy + (rOut + 2f) * sinA, tickPaint)
            } else {
                tickPaint.color = withAlpha(theme.trackOff, 210)
                tickPaint.strokeWidth = 3.4f
                c.drawLine(cx + rIn * cosA, cy + rIn * sinA, cx + rOut * cosA, cy + rOut * sinA, tickPaint)
            }
        }

        val col = driftColorFor(frac, theme)
        drawCentralPowerHero(c, s, cx, cy, if (frac > 0.72f || frac < -0.02f) col else Color.WHITE, heroSize = 48f)
        drawDriftLiteFooter(c, s, theme)
    }

    private fun drawDriftLiteSnowDial(c: Canvas, s: ClusterSnapshot, theme: DriftGaugeThemes.ResolvedTheme) {
        drawHeaderPill(c, driveModeTitle(s.driveMode), theme.accent, socRightText(s))

        val cx = 130f
        val cy = 130f
        val r = 84f
        val startAngle = 145f
        val totalSweep = 250f
        val zeroAngle = startAngle + totalSweep * 0.28f

        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        trackPaint.color = withAlpha(theme.accent, 65)
        trackPaint.strokeWidth = 3f
        c.drawArc(arcRect, startAngle, totalSweep, false, trackPaint)

        for (i in 0..20) {
            val a = startAngle + totalSweep * (i / 20f)
            val major = i % 5 == 0
            drawRadialTick(
                c, cx, cy,
                if (major) r - 12f else r - 6f, r,
                a,
                if (major) theme.tickMajor else theme.tickMinor,
                if (major) 2.2f else 1.2f,
            )
        }
        drawRadialTick(c, cx, cy, r - 14f, r + 2f, zeroAngle, Color.WHITE, 2.4f)

        val frac = shownArcFrac.coerceIn(-1f, 1f)
        val needleAngle = if (frac < 0f) {
            zeroAngle + frac * (totalSweep * 0.28f)
        } else {
            zeroAngle + frac * (totalSweep * 0.72f)
        }
        val col = driftColorFor(frac, theme)

        if (abs(frac) > 0.005f) {
            fillPaint.strokeWidth = 7f
            fillPaint.color = withAlpha(col, 190)
            c.drawArc(arcRect, zeroAngle, needleAngle - zeroAngle, false, fillPaint)
        }

        val rad = needleAngle * PI / 180.0
        val tipX = cx + (r - 10f) * cos(rad).toFloat()
        val tipY = cy + (r - 10f) * sin(rad).toFloat()
        val tailX = cx - 14f * cos(rad).toFloat()
        val tailY = cy - 14f * sin(rad).toFloat()
        tickPaint.color = withAlpha(theme.needleGlow, 80)
        tickPaint.strokeWidth = 7f
        c.drawLine(tailX, tailY, tipX, tipY, tickPaint)
        tickPaint.color = theme.needleCore
        tickPaint.strokeWidth = 2.6f
        c.drawLine(tailX, tailY, tipX, tipY, tickPaint)
        dotPaint.color = theme.accent
        c.drawCircle(cx, cy, 6.5f, dotPaint)
        dotPaint.color = bgColor
        c.drawCircle(cx, cy, 3f, dotPaint)

        val kw = shownPowerKw
        val unitLabel = if (s.useHp) context.getString(R.string.cluster_unit_hp) else "kW"
        val displayVal = kw?.let { ClusterPolicy.displayPower(it, s.useHp) }
        bigText.textSize = 26f
        bigText.color = if (frac < -0.02f) theme.regen else Color.WHITE
        val sign = if (kw != null && kw < -0.05f) "\u2212" else ""
        val numStr = displayVal?.let { sign + ClusterPolicy.formatPower(it, locale) } ?: "—"
        c.drawText("$numStr $unitLabel", cx, cy + 44f, bigText)

        drawDriftLiteFooter(c, s, theme)
    }

    private fun drawDriftLiteCustomCockpit(c: Canvas, s: ClusterSnapshot, theme: DriftGaugeThemes.ResolvedTheme) {
        val gridCol = withAlpha(theme.accent, 36)
        gridPaint.color = gridCol
        val horizonY = 166f
        val baseY = 204f
        c.drawLine(14f, horizonY, 246f, horizonY, gridPaint)
        c.drawLine(10f, horizonY + 12f, 250f, horizonY + 12f, gridPaint)
        c.drawLine(6f, horizonY + 26f, 254f, horizonY + 26f, gridPaint)
        for (i in -3..3) {
            val topX = 130f + i * 24f
            val botX = 130f + i * 44f
            c.drawLine(topX, horizonY, botX, baseY, gridPaint)
        }

        drawHeaderPill(c, driveModeTitle(s.driveMode), theme.accent, socRightText(s))

        val cx = 130f
        val cy = 132f
        val r = 84f
        val startAngle = 152f
        val totalSweep = 236f
        val zeroAngle = startAngle + totalSweep * 0.28f

        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        trackPaint.color = withAlpha(theme.trackOff, 225)
        trackPaint.strokeWidth = 14f
        c.drawArc(arcRect, startAngle, totalSweep, false, trackPaint)

        val innerR = r - 12f
        arcRect.set(cx - innerR, cy - innerR, cx + innerR, cy + innerR)
        trackPaint.color = withAlpha(theme.accent, 55)
        trackPaint.strokeWidth = 2f
        c.drawArc(arcRect, startAngle, totalSweep, false, trackPaint)

        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        drawRadialTick(c, cx, cy, r - 10f, r + 9f, zeroAngle, Color.WHITE, 2.4f)

        val frac = shownArcFrac.coerceIn(-1f, 1f)
        val col = driftColorFor(frac, theme)
        if (abs(frac) > 0.005f) {
            val sweep = if (frac < 0f) frac * (totalSweep * 0.28f) else frac * (totalSweep * 0.72f)
            glowPaint.strokeWidth = 24f
            glowPaint.color = withAlpha(col, 68)
            c.drawArc(arcRect, zeroAngle, sweep, false, glowPaint)

            fillPaint.strokeWidth = 14f
            fillPaint.color = col
            c.drawArc(arcRect, zeroAngle, sweep, false, fillPaint)
        }

        if (peakHoldFrac > 0.06f) {
            val peakAngle = zeroAngle + peakHoldFrac.coerceIn(0f, 1f) * (totalSweep * 0.72f)
            drawRadialTick(c, cx, cy, r - 9f, r + 9f, peakAngle, theme.needleCore, 2.8f)
        }

        drawCentralPowerHero(c, s, cx, cy, if (abs(frac) > 0.02f) col else theme.textHero, heroSize = 46f)
        drawDriftLiteFooter(c, s, theme)
    }

    private fun drawCentralPowerHero(
        c: Canvas,
        s: ClusterSnapshot,
        cx: Float,
        cy: Float,
        numColor: Int,
        heroSize: Float = 46f,
    ) {
        val kw = shownPowerKw
        val unitLabel = if (s.useHp) context.getString(R.string.cluster_unit_hp) else "kW"
        val displayVal = kw?.let { ClusterPolicy.displayPower(it, s.useHp) }
        bigText.textSize = heroSize
        bigText.color = if (kw == null) textDim else numColor
        val sign = if (kw != null && kw < -0.05f) "\u2212" else ""
        val numStr = displayVal?.let { sign + ClusterPolicy.formatPower(it, locale) } ?: "—"
        c.drawText(numStr, cx, cy + 12f, bigText)

        labelText.textSize = 14f
        labelText.color = textMuted
        c.drawText(unitLabel, cx, cy + 32f, labelText)
    }

    // ── 1. Classic Power & Regen Arc Gauge ──
    private fun drawPowerGauge(c: Canvas) {
        val s = snapshot
        drawHeaderPill(c, driveModeTitle(s.driveMode), driveModeAccent(s.driveMode), socRightText(s))

        val cx = 130f
        val cy = 134f
        val r = 84f
        val startAngle = 150f
        val totalSweep = 240f
        val zeroAngle = startAngle + totalSweep * 0.30f

        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        trackPaint.color = trackColor
        trackPaint.strokeWidth = 14f
        c.drawArc(arcRect, startAngle, totalSweep, false, trackPaint)

        drawRadialTick(c, cx, cy, r - 9f, r + 9f, zeroAngle, Color.WHITE, 2.4f)

        for (pct in listOf(0.25f, 0.5f, 0.75f, 1.0f)) {
            drawRadialTick(c, cx, cy, r - 5f, r + 5f, zeroAngle + (totalSweep * 0.70f) * pct, textDim, 1.4f)
        }

        val frac = shownArcFrac.coerceIn(-1f, 1f)
        if (abs(frac) > 0.005f) {
            val isRegen = frac < 0f
            val sweep = if (isRegen) frac * (totalSweep * 0.30f) else frac * (totalSweep * 0.70f)
            val color = when {
                isRegen -> regenColor
                frac > 0.72f -> powerHighColor
                else -> powerColor
            }
            glowPaint.strokeWidth = 20f
            glowPaint.color = Color.argb(65, Color.red(color), Color.green(color), Color.blue(color))
            c.drawArc(arcRect, zeroAngle, sweep, false, glowPaint)

            fillPaint.strokeWidth = 14f
            fillPaint.color = color
            c.drawArc(arcRect, zeroAngle, sweep, false, fillPaint)
        }

        smallText.textSize = 11f
        smallText.color = regenColor
        c.drawText("-${ClusterPolicy.REGEN_MAX_KW.toInt()}", 46f, 189f, smallText)
        smallText.color = textDim
        val maxDisp = ClusterPolicy.displayPower(s.maxKw.toFloat(), s.useHp).roundToInt()
        c.drawText("$maxDisp", 214f, 189f, smallText)

        val kw = shownPowerKw
        val unitLabel = if (s.useHp) context.getString(R.string.cluster_unit_hp) else "kW"
        val displayVal = kw?.let { ClusterPolicy.displayPower(it, s.useHp) }
        bigText.textSize = 46f
        bigText.color = when {
            kw == null -> textDim
            kw < -0.5f -> regenColor
            frac > 0.72f -> powerHighColor
            else -> textPrimary
        }
        val sign = if (kw != null && kw < -0.05f) "\u2212" else ""
        val numStr = displayVal?.let { sign + ClusterPolicy.formatPower(it, locale) } ?: "—"
        c.drawText(numStr, cx, cy + 12f, bigText)

        labelText.textSize = 14f
        labelText.color = textMuted
        c.drawText(unitLabel, cx, cy + 32f, labelText)

        drawFooterPair(
            c,
            leftLabel = context.getString(R.string.cluster_lbl_trip),
            leftVal = formatTripAvg(s) ?: s.packVolts?.let { "${it.roundToInt()} V" } ?: "—",
            rightLabel = context.getString(R.string.cluster_lbl_regen),
            rightVal = s.tripRegenKwh?.takeIf { it > 0.05f }?.let { String.format(locale, "%.1f kWh", it) }
                ?: s.packAmps?.let { "${it.roundToInt()} A" } ?: "—",
            rightColor = regenColor,
        )
    }

    // ── 2. Instant Consumption Ring Gauge ──
    private fun drawConsumptionGauge(c: Canvas) {
        val s = snapshot
        drawHeaderPill(c, context.getString(R.string.cluster_gauge_cons), powerColor, socRightText(s))

        val cx = 130f
        val cy = 134f
        val r = 84f
        val startAngle = 145f
        val totalSweep = 250f

        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        trackPaint.color = trackColor
        trackPaint.strokeWidth = 14f
        c.drawArc(arcRect, startAngle, totalSweep, false, trackPaint)

        val kw = shownPowerKw
        val isRegen = kw != null && kw < -0.1f
        val whUnit = ClusterPolicy.instantWhPerUnit(kw, s.speedKmh, s.miles)
        val frac = abs(shownArcFrac).coerceIn(0f, 1f)
        val arcColor = when {
            isRegen -> regenColor
            whUnit == null -> powerColor
            whUnit > 320f -> powerHighColor
            else -> powerColor
        }

        if (frac > 0.005f) {
            glowPaint.strokeWidth = 20f
            glowPaint.color = Color.argb(65, Color.red(arcColor), Color.green(arcColor), Color.blue(arcColor))
            c.drawArc(arcRect, startAngle, totalSweep * frac, false, glowPaint)

            fillPaint.strokeWidth = 14f
            fillPaint.color = arcColor
            c.drawArc(arcRect, startAngle, totalSweep * frac, false, fillPaint)
        }

        val distShort = if (s.miles) "mi" else "km"
        val (mainText, unitText, subColor) = when {
            kw == null -> Triple("—", if (s.consUnit == ClusterConsUnit.WH_PER_DIST) "Wh/$distShort" else "kWh/100$distShort", textDim)
            isRegen -> Triple("\u2212" + ClusterPolicy.formatPower(kw, locale), "kW ${context.getString(R.string.cluster_lbl_regen)}", regenColor)
            whUnit != null -> Triple(
                ClusterPolicy.formatConsumption(whUnit, s.consUnit, locale),
                if (s.consUnit == ClusterConsUnit.WH_PER_DIST) "Wh/$distShort" else "kWh/100$distShort",
                textPrimary,
            )
            else -> Triple(ClusterPolicy.formatPower(kw, locale), "kW", textPrimary)
        }

        bigText.textSize = if (mainText.length >= 4) 40f else 46f
        bigText.color = subColor
        c.drawText(mainText, cx, cy + 10f, bigText)

        labelText.textSize = 13f
        labelText.color = textMuted
        c.drawText(unitText, cx, cy + 30f, labelText)

        if (whUnit != null && kw != null) {
            smallText.textSize = 12f
            smallText.color = powerColor
            c.drawText("${ClusterPolicy.formatPower(kw, locale)} kW", cx, cy + 48f, smallText)
        }

        drawFooterPair(
            c,
            leftLabel = context.getString(R.string.cluster_lbl_avg),
            leftVal = formatTripAvg(s) ?: "—",
            rightLabel = context.getString(R.string.cluster_lbl_range),
            rightVal = s.rangeKm?.let { "${distValue(it.toFloat(), s.miles).roundToInt()} $distShort" } ?: "—",
            rightColor = textPrimary,
        )
    }

    // ── 3. Battery, Pack V/A & Real Cabin Temp Gauge ──
    private fun drawBatteryCabinGauge(c: Canvas) {
        val s = snapshot
        val soc = s.socPercent
        val socColor = when {
            soc == null -> textDim
            soc < 15f -> dangerColor
            soc < 35f -> warnColor
            else -> chargeColor
        }
        val distShort = if (s.miles) "mi" else "km"
        drawHeaderPill(
            c,
            context.getString(R.string.cluster_gauge_battery),
            socColor,
            s.battery12V?.let { String.format(locale, "%.1fV", it) } ?: "",
        )

        val cx = 130f
        val cy = 104f
        val r = 56f
        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        trackPaint.color = trackColor
        trackPaint.strokeWidth = 11f
        c.drawArc(arcRect, 140f, 260f, false, trackPaint)

        val frac = ((soc ?: 0f) / 100f).coerceIn(0f, 1f)
        if (frac > 0.005f) {
            fillPaint.strokeWidth = 11f
            fillPaint.color = socColor
            c.drawArc(arcRect, 140f, 260f * frac, false, fillPaint)
        }

        bigText.textSize = 31f
        bigText.color = textPrimary
        val socStr = when {
            soc == null -> "—"
            s.socExact -> String.format(locale, "%.1f%%", soc)
            else -> "${soc.roundToInt()}%"
        }
        c.drawText(socStr, cx, cy + 7f, bigText)

        smallText.textSize = 12f
        smallText.color = textMuted
        val rangeStr = s.rangeKm?.let { "${distValue(it.toFloat(), s.miles).roundToInt()} $distShort" } ?: "—"
        c.drawText(rangeStr, cx, cy + 25f, smallText)

        strokePaint.color = dividerColor
        c.drawLine(18f, 168f, 242f, 168f, strokePaint)

        val vStr = s.packVolts?.let { "${it.roundToInt()} V" } ?: "— V"
        val aStr = s.packAmps?.let { "${if (it > 0.5f) "+" else ""}${it.roundToInt()} A" } ?: "— A"
        val kwStr = s.powerKw?.let {
            val sg = if (it < -0.05f) "\u2212" else ""
            "$sg${ClusterPolicy.formatPower(it, locale)} kW"
        } ?: "— kW"
        valueText.textSize = 14f
        valueText.color = textPrimary
        c.drawText(vStr, 52f, 188f, valueText)
        c.drawText(aStr, 130f, 188f, valueText)
        valueText.color = if ((s.powerKw ?: 0f) < -0.2f) regenColor else powerColor
        c.drawText(kwStr, 208f, 188f, valueText)

        strokePaint.color = dividerColor
        c.drawLine(18f, 198f, 242f, 198f, strokePaint)

        drawFooterPair(
            c,
            leftLabel = context.getString(R.string.cluster_lbl_cabin),
            leftVal = s.cabinTempC?.let { String.format(locale, "%.1f°C", it) } ?: "—",
            rightLabel = context.getString(R.string.cluster_lbl_outside),
            rightVal = s.outsideTempC?.let { "${it.roundToInt()}°C" } ?: "—",
            leftColor = if (s.cabinTempC != null) regenColor else textDim,
            rightColor = textPrimary,
        )
    }

    // ── 4. Tyre Pressures (TPMS) Gauge ──
    private fun drawTyresGauge(c: Canvas) {
        val s = snapshot
        drawHeaderPill(c, context.getString(R.string.cluster_gauge_tyres), regenColor, socRightText(s))

        val cx = 130f
        val cy = 136f
        carRect.set(cx - 28f, cy - 56f, cx + 28f, cy + 56f)
        pillPaint.color = Color.rgb(0x1B, 0x21, 0x2C)
        c.drawRoundRect(carRect, 18f, 18f, pillPaint)
        strokePaint.color = Color.rgb(0x46, 0x52, 0x66)
        strokePaint.strokeWidth = 2f
        c.drawRoundRect(carRect, 18f, 18f, strokePaint)

        pillPaint.color = Color.rgb(0x2D, 0x3A, 0x4E)
        carRect.set(cx - 20f, cy - 34f, cx + 20f, cy - 12f)
        c.drawRoundRect(carRect, 6f, 6f, pillPaint)
        carRect.set(cx - 18f, cy + 20f, cx + 18f, cy + 36f)
        c.drawRoundRect(carRect, 6f, 6f, pillPaint)

        val wheelCoords = listOf(
            Triple(cx - 33f, cy - 36f, true),
            Triple(cx + 33f, cy - 36f, false),
            Triple(cx - 33f, cy + 36f, true),
            Triple(cx + 33f, cy + 36f, false),
        )

        for (i in 0..3) {
            val tyre = s.tyres.getOrNull(i)
            val (wx, wy, isLeft) = wheelCoords[i]
            val col = when (tyre?.status) {
                ClusterTyreAlert.LOW, ClusterTyreAlert.SENSOR -> dangerColor
                ClusterTyreAlert.WATCH -> warnColor
                else -> textPrimary
            }
            val wheelCol = if (tyre?.status == ClusterTyreAlert.NORMAL || tyre == null) Color.rgb(0x55, 0x62, 0x76) else col
            pillPaint.color = wheelCol
            wheelRect.set(wx - 4.5f, wy - 12f, wx + 4.5f, wy + 12f)
            c.drawRoundRect(wheelRect, 3f, 3f, pillPaint)

            val tx = if (isLeft) 44f else 216f
            valueText.textSize = 20f
            valueText.color = col
            c.drawText(tyre?.pressureText ?: "—", tx, wy + 2f, valueText)

            smallText.textSize = 12f
            smallText.color = textMuted
            c.drawText(tyre?.tempC?.let { "$it°C" } ?: "", tx, wy + 18f, smallText)
        }

        smallText.textSize = 11f
        smallText.color = textDim
        val unitWord = when (app.mg4dash.system.Prefs(context).pressureUnit.let { if (it == 0) (if (s.miles) 2 else 1) else it }) {
            2 -> "psi"
            3 -> "kPa"
            else -> "bar"
        }
        c.drawText(unitWord, cx, 232f, smallText)
    }

    // ── 5. Charging Monitor Gauge ──
    private fun drawChargingGauge(c: Canvas) {
        val s = snapshot
        val badge = when (s.chargeKind) {
            ChargeKind.DC -> "DC"
            ChargeKind.AC -> "AC"
            else -> context.getString(R.string.cluster_gauge_charging)
        }
        val activeCol = if (s.chargeDone) chargeColor else regenColor
        drawHeaderPill(c, badge, activeCol, s.chargeTargetPct?.let { "\u2192 $it%" } ?: "")

        val cx = 130f
        val cy = 126f
        val r = 74f
        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        trackPaint.color = trackColor
        trackPaint.strokeWidth = 13f
        c.drawArc(arcRect, 145f, 250f, false, trackPaint)

        val socFrac = ((s.socPercent ?: 0f) / 100f).coerceIn(0f, 1f)
        if (socFrac > 0.005f) {
            glowPaint.strokeWidth = 19f
            glowPaint.color = Color.argb(60, Color.red(chargeColor), Color.green(chargeColor), Color.blue(chargeColor))
            c.drawArc(arcRect, 145f, 250f * socFrac, false, glowPaint)

            fillPaint.strokeWidth = 13f
            fillPaint.color = chargeColor
            c.drawArc(arcRect, 145f, 250f * socFrac, false, fillPaint)
        }

        bigText.textSize = 38f
        bigText.color = textPrimary
        val socStr = when {
            s.socPercent == null -> "—"
            s.socExact -> String.format(locale, "%.1f%%", s.socPercent)
            else -> "${s.socPercent.roundToInt()}%"
        }
        c.drawText(socStr, cx, cy + 8f, bigText)

        val kwIn = s.powerKw?.let { abs(it) }
        labelText.textSize = 15f
        labelText.color = chargeColor
        val kwLabel = when {
            s.chargeDone -> context.getString(R.string.cluster_charge_done)
            kwIn != null -> "+${ClusterPolicy.formatPower(kwIn, locale)} kW"
            else -> "—"
        }
        c.drawText(kwLabel, cx, cy + 30f, labelText)

        val remStr = s.chargeRemainMin?.let { formatRemaining(it) } ?: "—"
        val addedStr = s.chargeAddedKwh?.let { String.format(locale, "+%.1f kWh", it) }
            ?: s.packVolts?.let { "${it.roundToInt()} V" } ?: "—"

        drawFooterPair(
            c,
            leftLabel = context.getString(R.string.cluster_lbl_remaining),
            leftVal = remStr,
            rightLabel = context.getString(R.string.cluster_lbl_added),
            rightVal = addedStr,
            leftColor = textPrimary,
            rightColor = chargeColor,
        )
    }

    // ── Shared chrome helpers ──
    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun drawHeaderPill(c: Canvas, title: String, accent: Int, rightText: String) {
        labelText.textSize = 12f
        val tw = labelText.measureText(title).coerceAtMost(132f)
        val pw = tw + 20f
        pillRect.set(14f, 12f, 14f + pw, 34f)
        pillPaint.color = withAlpha(accent, 45)
        c.drawRoundRect(pillRect, 11f, 11f, pillPaint)
        strokePaint.color = withAlpha(accent, 170)
        strokePaint.strokeWidth = 1.3f
        c.drawRoundRect(pillRect, 11f, 11f, strokePaint)

        labelText.color = accent
        labelText.textAlign = Paint.Align.CENTER
        c.drawText(title, pillRect.centerX(), 27.5f, labelText)

        if (rightText.isNotEmpty()) {
            valueText.textSize = 13f
            valueText.color = textMuted
            valueText.textAlign = Paint.Align.RIGHT
            c.drawText(rightText, 246f, 28f, valueText)
            valueText.textAlign = Paint.Align.CENTER
        }
    }

    private fun drawFooterPair(
        c: Canvas,
        leftLabel: String,
        leftVal: String,
        rightLabel: String,
        rightVal: String,
        leftColor: Int = textPrimary,
        rightColor: Int = textPrimary,
    ) {
        smallText.textSize = 11f
        smallText.color = textMuted
        c.drawText(leftLabel, 68f, 215f, smallText)
        c.drawText(rightLabel, 192f, 215f, smallText)

        valueText.textSize = 16f
        valueText.color = leftColor
        c.drawText(leftVal, 68f, 235f, valueText)
        valueText.color = rightColor
        c.drawText(rightVal, 192f, 235f, valueText)
    }

    private fun drawPageDots(c: Canvas, active: ClusterGaugeKind) {
        val list = ClusterGaugeKind.DRIVING_CYCLE
        val idx = list.indexOf(active)
        if (idx < 0) return
        val spacing = 12f
        val startX = 130f - (list.size - 1) * spacing / 2f
        val y = 250f
        for (i in list.indices) {
            dotPaint.color = if (i == idx) textPrimary else textDim
            c.drawCircle(startX + i * spacing, y, if (i == idx) 3f else 2f, dotPaint)
        }
    }

    private fun drawRadialTick(c: Canvas, cx: Float, cy: Float, rIn: Float, rOut: Float, angleDeg: Float, color: Int, width: Float) {
        val rad = angleDeg * PI / 180.0
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        tickPaint.color = color
        tickPaint.strokeWidth = width
        c.drawLine(cx + rIn * cosA, cy + rIn * sinA, cx + rOut * cosA, cy + rOut * sinA, tickPaint)
    }

    private fun driveModeTitle(mode: Int?): String = when (mode) {
        2, 3, 4, 6, 7 -> VehicleState.driveModeLabel(mode).uppercase(locale)
        else -> context.getString(R.string.cluster_gauge_drift).uppercase(locale)
    }

    private fun driveModeAccent(mode: Int?): Int = when (mode) {
        2 -> chargeColor
        3 -> regenColor
        4 -> powerHighColor
        6 -> Color.rgb(0x90, 0xD5, 0xFF)
        7 -> Color.rgb(0xC0, 0x84, 0xFC)
        else -> powerColor
    }

    private fun socRightText(s: ClusterSnapshot): String = s.socPercent?.let { "${it.roundToInt()}%" } ?: ""

    private fun formatTripAvg(s: ClusterSnapshot): String? {
        val per100 = s.tripAvgPer100 ?: return null
        return if (s.miles) {
            val miPerKwh = (100f / ClusterPolicy.KM_PER_MI) / per100
            String.format(locale, "%.1f mi/kWh", miPerKwh)
        } else {
            String.format(locale, "%.1f kWh", per100)
        }
    }

    private fun formatRemaining(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return if (h > 0) context.getString(R.string.cluster_dur_hm, h, m)
        else context.getString(R.string.cluster_dur_m, m)
    }

    private fun distValue(km: Float, miles: Boolean): Float = if (miles) km / ClusterPolicy.KM_PER_MI else km

    companion object {
        /** Exact dark backlit background of the MG4 7" instrument cluster panel. */
        val CLUSTER_BG: Int = Color.rgb(0x0C, 0x0C, 0x0C)
    }
}
