package app.mg4dash.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.ColorUtils
import app.mg4dash.R
import app.mg4dash.energy.DriveEnergy
import app.mg4dash.system.Units
import app.mg4dash.ui.DriftGaugeMath.DriftGaugeTelemetry
import app.mg4dash.ui.DriftGaugeMath.PowerScale
import app.mg4dash.ui.DriftGaugeThemes.ModeLayout
import app.mg4dash.ui.DriftGaugeThemes.ResolvedTheme
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The Vehicle page's power dials, drawn by [ResolvedTheme.layout]:
 *  - [ModeLayout.NORMAL_ARC]: the power in large figures under a single band
 *  - [ModeLayout.CUSTOM_DRIFT]: an arc between two slanted bars, over a row of figures
 *  - [ModeLayout.WAVES]: the power in large figures inside two waves ([WaveDial]), which turn by themselves
 *
 * Nothing moves in the others but the values. Each is drawn straight on its card: no background of its own.
 */
class DriftPowerGaugeView(context: Context) : View(context) {

    var powerScale: PowerScale = PowerScale.forModel(64, false)
        set(v) { if (field != v) { field = v; invalidate() } }

    /** For the small graph under it only: not needed without one. */
    internal var energy = DriveEnergy(); set(v) { if (field !== v) { field = v; if (targetTheme.under) invalidate() } }

    /** A picture of one moment: nothing moves, whatever is read. */
    internal var still = false; private set
    private val physics = DriftGaugePhysics()
    internal val motion = WaveMotion()
    private var telemetry = DriftGaugeTelemetry()
    private var lastFrameMs = 0L

    /** The look, and the one it comes from while it changes. */
    internal var targetTheme: ResolvedTheme = DriftGaugeThemes.design(ModeLayout.NORMAL_ARC); private set
    private var prevTheme = targetTheme
    private var activeTheme = targetTheme
    private var themeFadeStartMs = 0L
    private var themeAnimating = false

    /** The colour of the card it is drawn on, and the look made for it. */
    private val page = simplePaneColour(context)
    private var seatedFrom: ResolvedTheme? = null
    private lateinit var seatedTheme: ResolvedTheme

    private val d = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    private val strip = GaugeStrip(context, d, sp)
    private val waves = WaveDial()
    private val heroFont: Typeface = Themes.valueFont(context)
    private val medFont: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val boldFont: Typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)

    private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        fontFeatureSettings = "tnum"
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val redRect = RectF()
    private val path = Path()

    /** The band's colours all along it, made again for another size or look only. */
    private var bandShader: SweepGradient? = null
    private val bandAt = RectF()
    private var bandOf: ResolvedTheme? = null

    private var peakKey = -1
    private var peakText = ""

    private fun title(res: Int) = context.getString(res).caps(context)
    private val sPeak = title(R.string.sg_peak_short)
    private val sRegen = title(R.string.sg_regen_short)
    private val sPower = title(R.string.ch_power)
    private val sReady = title(R.string.ch_ready)
    private val sCharge = title(R.string.charge_btn)
    private val sAmps = title(R.string.sg_amps_short)
    private val sNow = title(R.string.sg_cons_instant)
    private val sInstant = context.getString(R.string.sg_cons_instant)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun onDetachedFromWindow() {
        lastFrameMs = 0L
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) lastFrameMs = 0L
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) lastFrameMs = 0L
    }

    /** Another look, little by little when it is seen. */
    fun setTheme(theme: ResolvedTheme, animate: Boolean = true) {
        if (theme == targetTheme) return
        val seen = isAttachedToWindow && windowVisibility == VISIBLE && visibility == VISIBLE
        if (!animate || still || !seen) return showTheme(theme)

        if (DriftGaugeThemes.sameVisuals(targetTheme, theme)) {
            targetTheme = theme
            if (!themeAnimating) {
                activeTheme = theme
                invalidate()
            }
            return
        }

        prevTheme = activeTheme
        targetTheme = theme
        themeFadeStartMs = SystemClock.uptimeMillis()
        themeAnimating = true
        postInvalidateOnAnimation()
    }

    private fun showTheme(theme: ResolvedTheme) {
        prevTheme = theme
        targetTheme = theme
        activeTheme = theme
        themeAnimating = false
        invalidate()
    }

    fun updateTelemetry(next: DriftGaugeTelemetry) {
        telemetry = next
        if (!next.plugged) next.kw?.let { powerScale = powerScale.widenFor(it) }
        physics.update(next.kw, next.consPer100, next.plugged, next.charging)
        updateAccessibility()
        if (!still) postInvalidateOnAnimation()
    }

    fun resetSessionPeaks() {
        physics.resetSessionPeaks()
        invalidate()
    }

    /** For a picture: this look at once. */
    internal fun stillTheme(theme: ResolvedTheme) {
        still = true
        showTheme(theme)
    }

    /** For a picture: these values at once. */
    internal fun stillAt(t: DriftGaugeTelemetry, peakDrawKw: Float = 0f) {
        still = true
        telemetry = t
        if (!t.plugged) t.kw?.let { powerScale = powerScale.widenFor(it) }
        physics.snap(DriftGaugeMath.shownKw(t.kw, t.plugged, t.charging), t.consPer100, peakDrawKw)
        motion.snap(signedKw(), powerScale)
        updateAccessibility()
        invalidate()
    }

    internal val currentShownKw: Float get() = physics.shownKw
    internal val currentTargetKw: Float get() = physics.targetKw
    internal val sessionPeakKw: Float get() = physics.sessionPeakKw

    private fun updateAccessibility() {
        val parts = mutableListOf<String>()
        val kwTxt = telemetry.kw?.let { "${DriftGaugeMath.formatKw(DriftGaugeMath.shownKw(it, telemetry.plugged, telemetry.charging))} $UNIT" } ?: "—"
        parts += "${context.getString(R.string.sg_title)}: $kwTxt"
        telemetry.consPer100?.let {
            val miles = Units.miles(context)
            parts += "${DriftGaugeMath.formatConsNumber(it, miles)} ${consUnitShort(miles)}"
        }
        contentDescription = parts.joinToString(", ")
    }

    // ── Words and colours ──

    /** [txt] at the smallest size allowed, never made smaller: cut with an ellipsis when wider than [maxW]. */
    private fun small(txt: String, maxW: Float): String {
        textP.textSize = MIN_TEXT_SP * sp
        return if (textP.measureText(txt) <= maxW) txt
        else android.text.TextUtils.ellipsize(txt, android.text.TextPaint(textP), maxW, android.text.TextUtils.TruncateAt.END).toString()
    }

    /** A word in capitals, in small letters where these do not fit in [maxW]: narrower. */
    private fun fitting(maxW: Float, word: String): String {
        textP.textSize = MIN_TEXT_SP * sp
        if (textP.measureText(word) <= maxW) return word
        val locale = Locale.getDefault()
        return small(word.lowercase(locale).replaceFirstChar { it.titlecase(locale) }, maxW)
    }

    /** The width free for a text at [dy] from the centre of a dial of inner radius [r]. */
    private fun chord(r: Float, dy: Float) = 2f * kotlin.math.sqrt((r * r - dy * dy).coerceAtLeast(1f))

    private fun consUnitShort(miles: Boolean) = if (miles) "mi/kWh" else "kWh/100"

    /** The power in figures; none until it is read. */
    private fun figures(kw: Float) = DriftGaugeMath.formatPower(if (telemetry.kw == null && !still) null else kw)

    /** The highest power of the drive, in figures. */
    private fun peak(): String {
        val kw = physics.sessionPeakKw
        if (kw <= 1f) return "—"
        val key = (kw * 10f).roundToInt()
        if (key != peakKey) { peakKey = key; peakText = DriftGaugeMath.formatKw(kw) }
        return peakText
    }

    /** What the battery is doing. */
    private fun state(kw: Float) = when {
        telemetry.charging -> sCharge
        kw < -0.5f -> sRegen
        kw <= 0.5f -> sReady
        else -> sPower
    }

    private fun stateColour(kw: Float, theme: ResolvedTheme) = when {
        telemetry.charging || kw < -0.5f -> theme.regen
        kw > powerScale.continuousKw -> theme.boost
        else -> theme.accent
    }

    /** The colour of a power, [calm] up to what the motor can keep giving. */
    private fun colourOf(kw: Float, theme: ResolvedTheme, calm: Int) = when {
        kw < -0.5f -> theme.regen
        kw >= powerScale.peakKw * DriftGaugeThemes.RED -> theme.redline
        kw > powerScale.continuousKw -> theme.boost
        else -> calm
    }

    /** The end of a lit band. */
    private fun tipColour(kw: Float, theme: ResolvedTheme) = if (abs(kw) <= 0.5f) theme.textSub else colourOf(kw, theme, theme.cruise)

    /** Where the power [kw] is on an arc: [draw] degrees after [zero] at most, or [regen] before it. */
    private fun angle(kw: Float, zero: Float, draw: Float, regen: Float) =
        if (kw >= 0f) zero + (kw / powerScale.maxDrawKw.coerceAtLeast(1f)).coerceIn(0f, 1f) * draw
        else zero - (-kw / powerScale.maxRegenKw.coerceAtLeast(1f)).coerceIn(0f, 1f) * regen

    /** The power shown, below zero for the regeneration and for what a charge brings in. */
    private fun signedKw() = if (telemetry.charging) -physics.shownKw else physics.shownKw

    private fun seated(t: ResolvedTheme): ResolvedTheme {
        if (seatedFrom != t) { seatedFrom = t; seatedTheme = DriftGaugeThemes.onPage(t, page) }
        return seatedTheme
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 1 || height <= 1) return
        val w = width.toFloat()
        val h = height.toFloat()

        val now = SystemClock.uptimeMillis()
        var keepAnimating = false
        if (!still) {
            val dt = if (lastFrameMs == 0L) 0.016f else ((now - lastFrameMs) / 1000f).coerceIn(0f, 0.1f)
            lastFrameMs = now
            keepAnimating = physics.step(dt)
            if (activeTheme.layout == ModeLayout.WAVES) motion.step(signedKw(), dt, powerScale)

            if (themeAnimating) {
                val t = ((now - themeFadeStartMs).toFloat() / THEME_FADE_MS).coerceIn(0f, 1f)
                activeTheme = if (t >= 1f) {
                    themeAnimating = false
                    targetTheme
                } else {
                    keepAnimating = true
                    DriftGaugeThemes.lerp(prevTheme, targetTheme, 1f - (1f - t) * (1f - t) * (1f - t))
                }
            }
        }

        val theme = seated(activeTheme)
        // What the small graph leaves for the gauge
        val free = h - GaugeStrip.room(theme, d)
        val kw = physics.shownKw
        when (theme.layout) {
            ModeLayout.NORMAL_ARC -> drawNormalArc(canvas, w, free, kw, physics.shownCons, theme)
            ModeLayout.CUSTOM_DRIFT -> drawCustomDrift(canvas, w, free, kw, physics.shownCons, theme)
            ModeLayout.WAVES -> drawWaves(canvas, w, free, kw, theme)
        }
        if (free < h) strip.draw(canvas, w, free + GaugeStrip.above(d), h - GaugeStrip.under(d), energy, if (telemetry.kw == null) null else signedKw(), theme, still = still)

        // Drawn again only while a value or the look is still on its way; the waves always, at half the pace while they
        // are calm, those of both sides in the same frame
        if (still) return
        if (theme.layout == ModeLayout.WAVES) {
            if (themeAnimating || motion.quick || abs(physics.targetKw - physics.shownKw) > 2f) postInvalidateOnAnimation()
            else postInvalidateDelayed(CALM_FRAME_MS - now % CALM_FRAME_MS)
        } else if (keepAnimating) postInvalidateOnAnimation() else lastFrameMs = 0L
    }

    // ── The waves ──

    /** The figures alone in the middle: what it is doing, the power, then its unit. */
    private fun drawWaves(c: Canvas, w: Float, h: Float, kw: Float, theme: ResolvedTheme) {
        val signed = signedKw()
        waves.loop(c, w, h, motion, theme, theme.powerAt(signed.coerceAtLeast(0f), powerScale))

        val cx = w / 2f; val cy = h / 2f; val r = waves.radius(w, h); val free = r * WaveDial.FREE
        val size = r * 0.56f; val base = cy + size * 0.33f

        textP.textAlign = Paint.Align.CENTER
        textP.typeface = boldFont; textP.color = theme.textHero; textP.textSize = size
        c.drawText(figures(kw), cx, base, textP)

        val wordY = base - size * 0.72f - r * 0.075f
        textP.color = if (abs(signed) <= 0.5f) theme.textSub else theme.powerAt(signed, powerScale)
        c.drawText(fitting(chord(free, cy - wordY + 14f * d), state(kw)), cx, wordY, textP)

        // Clear of the decimal comma, which goes under the line
        textP.typeface = medFont; textP.textSize = MIN_TEXT_SP * sp; textP.color = theme.textSub
        c.drawText(UNIT, cx, base + size * 0.21f + 18f * d, textP)
    }

    // ── The arc ──

    private fun drawNormalArc(c: Canvas, w: Float, h: Float, kw: Float, cons: Float?, theme: ResolvedTheme) {
        val cx = w * 0.50f
        val cy = h * 0.53f
        val r = min(w * 0.42f, h * 0.445f)
        val zero = 192f
        val draw = 196f
        val regen = 40f
        val band = r * 0.115f
        rect.set(cx - r, cy - r, cx + r, cy + r)

        if (bandShader == null || bandAt != rect || bandOf !== theme) {
            bandAt.set(rect); bandOf = theme
            bandShader = SweepGradient(
                cx, cy,
                intArrayOf(theme.cruise, theme.boost, theme.redline, theme.redline, theme.regen, theme.cruise),
                floatArrayOf(0f, 0.30f, 0.48f, 0.55f, 0.62f, 1f),
            ).apply { setLocalMatrix(Matrix().apply { setRotate(zero, cx, cy) }) }
        }

        // What is not lit
        strokeP.strokeCap = Paint.Cap.ROUND
        strokeP.strokeWidth = band
        strokeP.color = theme.trackOff
        c.drawArc(rect, zero - regen, regen + draw, false, strokeP)

        if (abs(kw) > 0.3f) {
            val tip = angle(kw, zero, draw, regen)
            val colour = tipColour(kw, theme)
            DriftGaugeEffects.drawBloomArc(c, rect, zero, tip - zero, band, colour, theme.bloomStrength * 0.92f)
            strokeP.strokeWidth = band * 0.90f
            strokeP.color = theme.regen
            if (kw > 0f) strokeP.shader = bandShader
            c.drawArc(rect, zero, tip - zero, false, strokeP)
            strokeP.shader = null

            // The light at its end
            val at = Math.toRadians(tip.toDouble())
            val tx = cx + cos(at).toFloat() * r
            val ty = cy + sin(at).toFloat() * r
            fillP.color = ColorUtils.setAlphaComponent(colour, 80)
            c.drawCircle(tx, ty, band * 1.15f, fillP)
            fillP.color = Color.WHITE
            c.drawCircle(tx, ty, band * 0.38f, fillP)
        }

        // The mark at zero
        val at = Math.toRadians(zero.toDouble())
        strokeP.strokeWidth = 2.0f * d
        strokeP.color = ColorUtils.setAlphaComponent(theme.textHero, 185)
        c.drawLine(
            cx + cos(at).toFloat() * (r - band * 0.78f),
            cy + sin(at).toFloat() * (r - band * 0.78f),
            cx + cos(at).toFloat() * (r + band * 0.78f),
            cy + sin(at).toFloat() * (r + band * 0.78f),
            strokeP,
        )

        drawPowerInTheMiddle(c, cx, cy + r * 0.02f, r * 1.24f, kw, theme)
        drawConsumption(c, cx, cy + r * 0.67f, w - 40f * d, cons, theme)
    }

    /** What it is doing, the power in large figures, then its unit. */
    private fun drawPowerInTheMiddle(c: Canvas, cx: Float, cy: Float, r: Float, kw: Float, theme: ResolvedTheme) {
        val size = (r * 0.42f).coerceIn(22f * sp, 84f * sp)
        val room = r * 0.62f
        textP.textAlign = Paint.Align.CENTER

        val stateY = cy - size * 0.45f - 6f * d
        textP.typeface = boldFont
        textP.color = stateColour(kw, theme)
        c.drawText(fitting(chord(room, cy - stateY + 14f * d), state(kw)), cx, stateY, textP)

        textP.typeface = heroFont
        textP.textSize = size
        val base = cy + size * 0.29f
        textP.color = if (kw < -0.5f) theme.regen else theme.textHero
        c.drawText(figures(kw), cx, base, textP)

        textP.typeface = medFont
        textP.color = theme.textSub
        // Clear of the decimal comma, which goes under the line
        val unitY = base + size * 0.12f + 18.5f * d
        c.drawText(small(UNIT, chord(room, unitY - cy)), cx, unitY, textP)
    }

    /** The consumption on one line, after a dot of its colour; that it is the one of now is said where there is room for it. */
    private fun drawConsumption(c: Canvas, cx: Float, cy: Float, maxW: Float, cons: Float?, theme: ResolvedTheme) {
        val miles = Units.miles(context)
        val value = "${DriftGaugeMath.formatConsNumber(cons, miles)} ${consUnitShort(miles)}"
        textP.typeface = medFont
        textP.textSize = MIN_TEXT_SP * sp
        val valueW = textP.measureText(value)
        val fullW = valueW + textP.measureText(sInstant) + 48f * d
        val full = fullW <= maxW
        val half = (if (full) fullW else valueW + 36f * d) / 2f
        val base = cy - (textP.descent() + textP.ascent()) / 2f + 1f * d

        val back = !miles && (cons ?: 0f) < -0.1f
        val dot = if (back) theme.regen else theme.accent
        fillP.color = ColorUtils.setAlphaComponent(dot, 85)
        c.drawCircle(cx - half + 12f * d, cy, 5.0f * d, fillP)
        fillP.color = dot
        c.drawCircle(cx - half + 12f * d, cy, 2.7f * d, fillP)

        textP.textAlign = Paint.Align.LEFT
        textP.color = if (back) theme.regen else theme.textHero
        c.drawText(value, cx - half + 21f * d, base, textP)
        textP.textAlign = Paint.Align.RIGHT
        textP.color = theme.textSub
        if (full) c.drawText(sInstant, cx + half - 13f * d, base, textP)
    }

    // ── The arcade one ──

    private fun drawCustomDrift(c: Canvas, w: Float, h: Float, kw: Float, cons: Float?, theme: ResolvedTheme) {
        // The arc, wider than high: 23° for the regeneration, 107° for the power
        val rx = (w * 0.39f).coerceAtLeast(140f)
        val ry = (h * 0.34f).coerceAtLeast(95f)
        val cx = w * 0.50f
        val cy = 26f * d + ry
        val start = 205f; val zero = 228f; val end = 335f
        val band = (h * 0.032f).coerceIn(10f * d, 16f * d)
        val red = powerScale.peakKw * DriftGaugeThemes.RED
        fun at(v: Float) = angle(v, zero, end - zero, zero - start)
        fun arc(oval: RectF, from: Float, sweep: Float, width: Float, colour: Int, cap: Paint.Cap) {
            strokeP.strokeCap = cap; strokeP.strokeWidth = width; strokeP.color = colour
            c.drawArc(oval, from, sweep, false, strokeP)
        }

        rect.set(cx - rx, cy - ry, cx + rx, cy + ry)
        arc(rect, start, end - start, band, theme.trackOff, Paint.Cap.ROUND)

        // The red zone, along its outside
        val redFrom = at(red)
        redRect.set(rect); redRect.inset(-band * 0.85f, -band * 0.85f)
        arc(redRect, redFrom, (end - redFrom).coerceAtLeast(4f), 3.2f * d, theme.redline, Paint.Cap.ROUND)

        // The power, in the colour of each zone it goes through
        if (kw > 0.3f) {
            val steady = powerScale.continuousKw
            arc(rect, zero, at(kw.coerceAtMost(steady)) - zero, band, theme.cruise, Paint.Cap.BUTT)
            if (kw > steady) arc(rect, at(steady), (at(kw.coerceAtMost(red)) - at(steady)).coerceAtLeast(0.6f), band, theme.boost, Paint.Cap.BUTT)
            if (kw > red) arc(rect, redFrom, (at(kw) - redFrom).coerceAtLeast(0.6f), band, theme.redline, Paint.Cap.BUTT)
        } else if (kw < -0.3f) arc(rect, zero, at(kw) - zero, band, theme.regen, Paint.Cap.BUTT)

        // The marks, along its inside
        strokeP.strokeCap = Paint.Cap.ROUND
        strokeP.strokeWidth = 1.6f * d
        for (i in 0..10) {
            val deg = start + (end - start) * (i / 10f)
            val rad = Math.toRadians(deg.toDouble())
            val x = cos(rad).toFloat(); val y = sin(rad).toFloat()
            strokeP.color = when {
                abs(deg - zero) < 7f -> theme.textHero
                deg >= redFrom -> theme.redline
                deg < zero -> theme.regen
                else -> theme.tickMinor
            }
            c.drawLine(cx + x * (rx - band * 0.95f), cy + y * (ry - band * 0.95f), cx + x * (rx - band * 1.55f), cy + y * (ry - band * 1.55f), strokeP)
        }

        // The needle, just inside it, and the light at the end of the power
        val tip = Math.toRadians(at(kw).toDouble()).toFloat()
        val nx = cos(tip); val ny = sin(tip)
        val px = cx + nx * rx; val py = cy + ny * ry
        val needle = (h * 0.135f).coerceIn(32f * d, 50f * d)
        DriftGaugeEffects.drawRimNeedle(
            c, px - nx * (band * 1.1f + needle), py - ny * (band * 1.1f + needle),
            innerR = needle * 0.12f, outerR = needle + band * 1.45f, angleRad = tip,
            coreColor = theme.needleCore, glowColor = colourOf(kw, theme, theme.needleGlow), density = d,
        )
        fillP.color = ColorUtils.setAlphaComponent(tipColour(kw, theme), 90)
        c.drawCircle(px, py, band * 1.05f, fillP)
        fillP.color = theme.needleCore
        c.drawCircle(px, py, band * 0.36f, fillP)

        // The regeneration on the left bar, the power on the right one
        val barW = (w * 0.036f).coerceIn(18f * d, 28f * d)
        val slant = (w * 0.028f).coerceIn(12f * d, 24f * d)
        val side = 24f * d
        drawBar(c, true, side, side + slant, h * 0.31f, h * 0.65f, barW, if (kw < -0.3f) (-kw / powerScale.maxRegenKw.coerceAtLeast(1f)).coerceIn(0f, 1f) else 0f, theme)
        drawBar(c, false, w - side - barW, w - side - barW - slant, h * 0.31f, h * 0.65f, barW, if (kw > 0.3f) (kw / powerScale.maxDrawKw.coerceAtLeast(1f)).coerceIn(0f, 1f) else 0f, theme)

        // Between them, what it is doing, the power and its unit
        val middle = h * 0.52f
        textP.typeface = boldFont
        textP.textAlign = Paint.Align.CENTER
        textP.color = stateColour(kw, theme)
        c.drawText(small(state(kw), w * 0.5f), cx, middle - h * 0.125f, textP)

        val size = (h * 0.19f).coerceIn(50f * sp, 84f * sp)
        val base = middle + size * 0.28f
        textP.typeface = heroFont
        textP.textSize = size
        textP.color = if (kw < -0.5f) theme.regen else theme.textHero
        c.drawText(figures(kw), cx, base, textP)

        textP.typeface = boldFont
        textP.textSize = MIN_TEXT_SP * sp
        textP.color = theme.textSub
        c.drawText(UNIT, cx, base + 28f * d, textP)

        // Under it all, the drive's peak, the battery's current, the consumption
        val miles = Units.miles(context)
        val pad = 14f * d; val gap = 8f * d
        val cell = (w - pad * 2f - gap * 2f) / 3f
        val amps = telemetry.amps
        drawFigure(c, pad, cell, h, sPeak, peak(), UNIT, theme.boost, theme)
        drawFigure(
            c, pad + cell + gap, cell, h, sAmps, amps?.let { (if (it < -0.5f) "−" else "") + String.format(Locale.getDefault(), "%.0f", abs(it)) } ?: "—", "A",
            if ((amps ?: 0f) < -0.5f) theme.regen else theme.cruise, theme,
        )
        drawFigure(
            c, pad + 2 * (cell + gap), cell, h, sNow, DriftGaugeMath.formatConsNumber(cons, miles), consUnitShort(miles),
            if (!miles && (cons ?: 0f) < -0.1f) theme.regen else theme.accent, theme,
        )
    }

    /** A bar in twelve steps, slanting from [xBot] to [xTop], [full] of it lit, its name under it. */
    private fun drawBar(c: Canvas, left: Boolean, xBot: Float, xTop: Float, yTop: Float, yBot: Float, barW: Float, full: Float, theme: ResolvedTheme) {
        val lit = (full * BAR_STEPS).roundToInt()
        val step = (yBot - yTop) / BAR_STEPS
        for (i in 0 until BAR_STEPS) {
            val from = i.toFloat() / BAR_STEPS
            val y = yBot - i * step
            val yUp = y - step * 0.76f
            val x = xBot + (xTop - xBot) * from
            val xUp = xBot + (xTop - xBot) * ((i + 1f) / BAR_STEPS - 0.02f)
            path.reset()
            path.moveTo(xUp, yUp)
            path.lineTo(xUp + barW, yUp)
            path.lineTo(x + barW, y)
            path.lineTo(x, y)
            path.close()
            fillP.color = when {
                i >= lit -> ColorUtils.setAlphaComponent(theme.trackOff, 210)
                left -> theme.regen
                from >= 0.78f -> theme.redline
                from >= 0.48f -> theme.boost
                else -> theme.cruise
            }
            c.drawPath(path, fillP)
        }

        textP.typeface = boldFont
        textP.textAlign = if (left) Paint.Align.LEFT else Paint.Align.RIGHT
        textP.color = if (left) theme.regen else theme.accent
        c.drawText(small(if (left) sRegen else sPower, width * 0.24f), if (left) xBot - 6f * d else xBot + barW + 6f * d, yBot + 22f * d, textP)
    }

    /** One of the figures at the bottom: a line of its colour, its name, the value, its unit. */
    private fun drawFigure(c: Canvas, l: Float, w: Float, h: Float, title: String, value: String, unit: String, colour: Int, theme: ResolvedTheme) {
        val t = h * 0.745f; val b = h - 10f * d; val r = l + w; val cx = (l + r) / 2f
        val end = 11f * d
        strokeP.strokeWidth = 2.0f * d
        strokeP.color = colour
        c.drawLine(l + end, t + 1f * d, r - end, t + 1f * d, strokeP)

        textP.textAlign = Paint.Align.CENTER
        textP.typeface = boldFont
        textP.color = colour
        c.drawText(small(title, w - 12f * d), cx, t + 24f * d, textP)

        textP.typeface = heroFont
        textP.textSize = ((b - t) * 0.40f).coerceIn(MIN_TEXT_SP * sp, 29f * sp)
        textP.color = theme.textHero
        c.drawText(value, cx, t + 24f * d + (b - t - 32f * d) * 0.52f, textP)

        textP.typeface = medFont
        textP.color = theme.textSub
        c.drawText(small(unit, w - 12f * d), cx, b - 8f * d, textP)
    }

    private companion object {
        /** Nothing is written smaller on the Vehicle page, the drawn texts included. */
        const val MIN_TEXT_SP = 20f
        const val UNIT = "kW"
        const val THEME_FADE_MS = 320L
        const val CALM_FRAME_MS = 33L
        const val BAR_STEPS = 12
    }
}
