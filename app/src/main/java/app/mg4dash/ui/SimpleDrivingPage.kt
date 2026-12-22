package app.mg4dash.ui

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.OnePedalConfig
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.energy.InstantCons
import app.mg4dash.system.Prefs
import app.mg4dash.ui.DriftGaugeMath.DriftGaugeTelemetry
import app.mg4dash.ui.DriftGaugeMath.GaugeConsSource
import app.mg4dash.ui.DriftGaugeMath.PowerScale
import app.mg4dash.ui.DriftGaugeMath.PowerUnit
import app.mg4dash.ui.DriftGaugeMath.VoltageRange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sin

/**
 * The Vehicle page's Driving pane when the driver chose the power gauge ([Prefs.simpleGauge], off by default): live motorsport-EV [DriftPowerGaugeView] (with optional
 * live HV pack voltage gauge) occupying the upper ~74%, paired with full Drive Mode and Regen
 * (KERS) chip rows pinned underneath.
 */
class SimpleDrivingPage(private val a: Activity) : LinearLayout(a) {
    private val prefs = Prefs(a)
    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private fun color(res: Int) = Themes.color(a, res)

    internal val gauge = DriftPowerGaugeView(a)
    var onCustomAdjust: (() -> Unit)? = null
    /** The option switched off from the gauge itself: the page puts its usual pane back. */
    var onTurnedOff: (() -> Unit)? = null
    private val instantCons = InstantCons()
    private var scope: CoroutineScope? = null
    private var xpowerHits = 0
    private var lastTripSeq = -1
    private var demoTick = 0
    private var lastRenderedDriveMode: Int? = null
    private var lastModeChipKey: Long = Long.MIN_VALUE
    private var lastRegenChipKey: Long = Long.MIN_VALUE
    private val medTypeface: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val regTypeface: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    internal val modeChips = mutableListOf<TextView>()
    internal val regenChips = mutableListOf<TextView>()
    private val modeRow = LinearLayout(a).apply { orientation = HORIZONTAL; isBaselineAligned = false }
    private val regenRow = LinearLayout(a).apply { orientation = HORIZONTAL; isBaselineAligned = false }
    private var onePedalShown: Boolean? = null

    init {
        orientation = VERTICAL
        // Let parent SwipeBox detect horizontal swipes starting anywhere between chips.
        isClickable = true

        gauge.onCycleCons = {
            val next = GaugeConsSource.next(GaugeConsSource.of(prefs.simpleGaugeCons))
            prefs.simpleGaugeCons = next.id
            pushCurrentTelemetry()
        }
        gauge.onOpenOptions = {
            SimpleGaugeOptions.show(
                a,
                customMode = CarBridge.state.value.driveMode == DriftGaugeThemes.MODE_CUSTOM,
                onResetPeaks = { gauge.resetSessionPeaks() },
            ) {
                if (!prefs.simpleGauge) onTurnedOff?.invoke() else refreshOptions()
            }
        }

        addView(gauge, LayoutParams(-1, 0, 1f))
        buildModeRow()
        buildRegenRow()
        addView(modeRow, LayoutParams(-1, dp(MODE_CHIP_H_DP)).apply { topMargin = dp(10) })
        addView(regenRow, LayoutParams(-1, dp(REGEN_CHIP_H_DP)).apply { topMargin = dp(8) })

        refreshOptions()
    }

    private fun buildModeRow() {
        modeRow.removeAllViews()
        modeChips.clear()
        val labels = listOf(
            a.getString(R.string.dm_snow),
            a.getString(R.string.dm_eco),
            a.getString(R.string.simple_mode_normal),
            a.getString(R.string.dm_sport),
            a.getString(R.string.simple_mode_custom),
        )
        labels.forEachIndexed { i, label ->
            val chip = makeChip(label, MODE_CHIP_MAX_SP, MODE_CHIP_MIN_SP, MODE_CHIP_WRAP_SP, padHDp = MODE_CHIP_PAD_H_DP) {
                val target = DriveSettings.DRIVE_MODES[i]
                if (target == 7 && CarBridge.state.value.driveMode == 7 && onCustomAdjust != null) {
                    onCustomAdjust?.invoke()
                } else {
                    CarBridge.setDriveMode(target)
                    render(CarBridge.state.value)
                }
            }
            modeChips += chip
            modeRow.addView(chip, LayoutParams(0, -1, 1f).apply { if (i > 0) leftMargin = dp(CHIP_GAP_DP) })
        }
        FitText.together(modeChips)
    }

    private fun buildRegenRow() {
        regenRow.removeAllViews()
        regenChips.clear()
        onePedalShown = OnePedalConfig.offered()
        val labels = buildList {
            add(a.getString(R.string.rg_low))
            add(a.getString(R.string.rg_medium))
            add(a.getString(R.string.rg_high))
            add(a.getString(R.string.rg_adaptive))
            if (onePedalShown == true) add(a.getString(R.string.rg_one_pedal))
        }
        labels.forEachIndexed { i, label ->
            val chip = makeChip(label, REGEN_CHIP_MAX_SP, REGEN_CHIP_MIN_SP, REGEN_CHIP_WRAP_SP, padHDp = REGEN_CHIP_PAD_H_DP) {
                if (i == 4) CarBridge.setOnePedal() else CarBridge.setRegenLevel(i)
                render(CarBridge.state.value)
            }
            regenChips += chip
            regenRow.addView(chip, LayoutParams(0, -1, 1f).apply { if (i > 0) leftMargin = dp(CHIP_GAP_DP) })
        }
        FitText.together(regenChips)
    }

    private fun makeChip(
        label: String,
        maxSp: Float,
        minSp: Float,
        wrapBelowSp: Float,
        padHDp: Int,
        onClick: () -> Unit,
    ): TextView = TextView(a).apply {
        text = label
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        includeFontPadding = false
        setPadding(dp(padHDp), dp(2), dp(padHDp), dp(2))
        foreground = RippleDrawable(
            ColorStateList.valueOf((color(R.color.text_value) and 0x00FFFFFF) or (0x40 shl 24)),
            null,
            GradientDrawable().apply { corners(a, dp(14).toFloat()); setColor(0xFF000000.toInt()) },
        )
        setOnClickListener { if (isEnabled) onClick() }
        FitText.apply(this, maxSp, minSp, lines = 2, wrapBelow = wrapBelowSp)
    }

    internal fun activeTheme(): DriftGaugeThemes.ResolvedTheme = resolveTheme(CarBridge.state.value.driveMode)

    private fun resolveTheme(driveMode: Int?): DriftGaugeThemes.ResolvedTheme = DriftGaugeThemes.resolve(
        driveMode = driveMode,
        customLayout = prefs.simpleGaugeLayout,
        accentOverride = prefs.simpleGaugeAccent,
        regenOverride = prefs.simpleGaugeRegenColor,
        needleOverride = prefs.simpleGaugeNeedle,
        finishOverride = prefs.simpleGaugeFinish,
    ).let { t ->
        // Off unless chosen: nothing moves on the dial but the power. A mode without effects (Normal) never gets any
        val chosen = DriftGaugeThemes.FxLevel.of(prefs.simpleGaugeFx)
        if (t.fxLevel == DriftGaugeThemes.FxLevel.OFF) t else t.copy(fxLevel = chosen)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    /** Ensures bright neon accents stay crisp and high-contrast against light chip frames. */
    private fun readableLightAccent(accent: Int): Int {
        val opaque = withAlpha(accent, 0xFF)
        val lum = ColorUtils.calculateLuminance(opaque)
        return when {
            lum > 0.65 -> ColorUtils.blendARGB(opaque, 0xFF0F172A.toInt(), 0.58f)
            lum > 0.42 -> ColorUtils.blendARGB(opaque, 0xFF0F172A.toInt(), 0.36f)
            lum > 0.25 -> ColorUtils.blendARGB(opaque, 0xFF0F172A.toInt(), 0.16f)
            else -> opaque
        }
    }

    /** Ensures active dark-mode chip labels hit strong legibility against the tinted active fill. */
    private fun readableOnDarkFill(accent: Int, bg: Int): Int {
        val opaque = withAlpha(accent, 0xFF)
        val bgOpaque = withAlpha(bg, 0xFF)
        var c = if (ColorUtils.calculateLuminance(opaque) < 0.26) {
            ColorUtils.blendARGB(opaque, 0xFFFFFFFF.toInt(), 0.45f)
        } else {
            opaque
        }
        if (ColorUtils.calculateContrast(c, bgOpaque) < 4.5) {
            c = ColorUtils.blendARGB(c, 0xFFFFFFFF.toInt(), 0.55f)
        }
        return c
    }

    private fun chipBackground(
        theme: DriftGaugeThemes.ResolvedTheme,
        on: Boolean,
        enabled: Boolean,
        waiting: Boolean,
        light: Boolean,
        soft: Boolean,
    ): Drawable {
        if (!on) {
            return GradientDrawable().apply {
                corners(a, dp(14).toFloat())
                if (light) {
                    val lightAccent = readableLightAccent(theme.accent)
                    setColor(color(R.color.button_idle))
                    edge(
                        a,
                        (1.5f * d).toInt().coerceAtLeast(1),
                        if (enabled) withAlpha(lightAccent, 0x55) else color(R.color.panel_border),
                    )
                } else {
                    setColor(if (enabled) theme.chipBg else withAlpha(theme.chipBg, 0x99))
                    edge(
                        a,
                        (1.5f * d).toInt().coerceAtLeast(1),
                        if (enabled) theme.chipStroke else color(R.color.panel_border),
                    )
                }
            }
        }

        if (light) {
            val lightAccent = readableLightAccent(theme.accent)
            return GradientDrawable().apply {
                corners(a, dp(14).toFloat())
                if (soft) {
                    val base = ColorUtils.blendARGB(withAlpha(theme.chipActiveBg, 0xFF), lightAccent, 0.22f)
                    setColor(if (waiting) withAlpha(base, 0xA6) else base)
                } else {
                    val fill = ColorUtils.blendARGB(0xFFFFFFFF.toInt(), lightAccent, if (waiting) 0.10f else 0.18f)
                    setColor(fill)
                    if (waiting) {
                        setStroke(dp(2), lightAccent, dp(6).toFloat(), dp(4).toFloat())
                    } else {
                        edge(a, dp(2), lightAccent)
                    }
                }
            }
        }

        val glowStroke = withAlpha(theme.chipActiveGlow, 0xFF)
        if (soft) {
            val top = ColorUtils.blendARGB(withAlpha(theme.chipActiveBg, 0xFF), withAlpha(theme.chipActiveGlow, 0xFF), 0.22f)
            val bottom = ColorUtils.blendARGB(withAlpha(theme.chipActiveBg, 0xFF), withAlpha(theme.accent, 0xFF), 0.14f)
            return GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    if (waiting) withAlpha(top, 0x99) else top,
                    if (waiting) withAlpha(bottom, 0x99) else bottom,
                ),
            ).apply {
                corners(a, dp(14).toFloat())
            }
        }

        val innerBg = withAlpha(theme.chipActiveBg, if (waiting) 0x99 else 0xFF)
        val inner = GradientDrawable().apply {
            corners(a, dp(12).toFloat())
            setColor(innerBg)
            if (waiting) {
                setStroke(dp(2), glowStroke, dp(6).toFloat(), dp(4).toFloat())
            } else {
                edge(a, dp(2), glowStroke)
            }
        }
        val halo = GradientDrawable().apply {
            corners(a, dp(14).toFloat())
            setColor(withAlpha(theme.chipActiveGlow, if (waiting) 0x22 else 0x48))
        }
        val inset = dp(2)
        return LayerDrawable(arrayOf(halo, inner)).apply {
            setLayerInset(1, inset, inset, inset, inset)
        }
    }

    private fun paintChipRow(
        chips: List<TextView>,
        selected: Int?,
        enabled: Boolean,
        pendingFields: List<String>,
        theme: DriftGaugeThemes.ResolvedTheme,
    ) {
        val waiting = pendingFields.any { it in CarBridge.drivePending.value }
        val light = Themes.isLight(a)
        val soft = Soft.on(a)
        val lightAccent = readableLightAccent(theme.accent)
        val softLightBg = ColorUtils.blendARGB(withAlpha(theme.chipActiveBg, 0xFF), lightAccent, 0.22f)
        val softDarkBg = ColorUtils.blendARGB(withAlpha(theme.chipActiveBg, 0xFF), withAlpha(theme.chipActiveGlow, 0xFF), 0.20f)
        chips.forEachIndexed { i, c ->
            val on = enabled && i == selected
            c.isEnabled = enabled
            c.isSelected = on
            c.setTextColor(
                when {
                    !enabled -> color(R.color.text_disabled)
                    on && light && soft -> Themes.on(softLightBg)
                    on && light -> ColorUtils.blendARGB(lightAccent, 0xFF0F172A.toInt(), 0.25f)
                    on && soft -> Themes.on(softDarkBg)
                    on -> readableOnDarkFill(theme.accent, theme.chipActiveBg)
                    light -> color(R.color.text_value)
                    else -> theme.chipText
                },
            )
            c.typeface = if (on) medTypeface else regTypeface
            c.background = chipBackground(theme, on, enabled, waiting, light, soft)
            c.tag = if (on && waiting) DrivingCard.PENDING else null
        }
    }

    fun render(s: VehicleState = CarBridge.state.value) {
        if (onePedalShown != null && onePedalShown != OnePedalConfig.offered()) {
            buildRegenRow()
            lastRegenChipKey = Long.MIN_VALUE
        }
        val prevMode = lastRenderedDriveMode
        if (s.driveMode != null) lastRenderedDriveMode = s.driveMode
        val modeChanged = prevMode != null && s.driveMode != null && prevMode != s.driveMode

        val theme = resolveTheme(s.driveMode)
        gauge.setTheme(theme, animate = true)
        if (modeChanged) {
            gauge.triggerModeSweepIfEnabled()
        }

        val modeSel = s.driveMode?.let { DriveSettings.DRIVE_MODES.indexOf(it) }?.takeIf { it >= 0 }
        val modeEnabled = s.driveMode != null
        val modeWaiting = "driveMode" in CarBridge.drivePending.value
        val modeKey = chipStateKey(modeSel, modeEnabled, modeWaiting, theme)
        if (modeKey != lastModeChipKey) {
            lastModeChipKey = modeKey
            paintChipRow(
                chips = modeChips,
                selected = modeSel,
                enabled = modeEnabled,
                pendingFields = listOf("driveMode"),
                theme = theme,
            )
        }
        val regen = when {
            s.onePedal == 1 || s.regenLevel == DriveSettings.REGEN_ONE_PEDAL -> 4
            s.regenLevel in 0..3 -> s.regenLevel
            else -> null
        }
        val regenEnabled = s.regenLevel != null || s.onePedal != null
        val regenWaiting = CarBridge.drivePending.value.let { "regenLevel" in it || "onePedal" in it }
        val regenKey = chipStateKey(regen, regenEnabled, regenWaiting, theme)
        if (regenKey != lastRegenChipKey) {
            lastRegenChipKey = regenKey
            paintChipRow(
                chips = regenChips,
                selected = regen,
                enabled = regenEnabled,
                pendingFields = listOf("regenLevel", "onePedal"),
                theme = theme,
            )
        }
    }

    private fun chipStateKey(
        selected: Int?,
        enabled: Boolean,
        waiting: Boolean,
        theme: DriftGaugeThemes.ResolvedTheme,
    ): Long {
        var h = (selected ?: -1).toLong() * 31L
        h = h * 31L + (if (enabled) 1L else 0L)
        h = h * 31L + (if (waiting) 1L else 0L)
        h = h * 31L + theme.accent.toLong()
        h = h * 31L + theme.chipActiveBg.toLong()
        h = h * 31L + theme.chipText.toLong()
        h = h * 31L + (if (Themes.isLight(a)) 1L else 0L)
        h = h * 31L + (if (Soft.on(a)) 1L else 0L)
        return h
    }

    fun refreshOptions() {
        gauge.showHvGauge = prefs.simpleGaugeHv
        gauge.powerUnit = PowerUnit.of(prefs.simpleGaugeUnit)
        gauge.shiftLights = prefs.simpleGaugeShift
        gauge.openingSweep = prefs.simpleGaugeSweep
        val remembered = prefs.raw.getFloat("power_scale_kw", 0f)
        gauge.powerScale = PowerScale.forModel(prefs.batteryModel, prefs.xpower, remembered)
        gauge.voltageRange = VoltageRange.forModel(prefs.batteryModel)
        render(CarBridge.state.value)
        pushCurrentTelemetry()
    }

    fun shown(on: Boolean) {
        if (on == (scope != null)) return
        scope?.cancel()
        scope = null
        if (!on) return

        refreshOptions()

        scope = MainScope().also { s ->
            s.launch {
                var seen: VehicleState? = null
                CarBridge.state.collect { st ->
                    val quiet = st.copy(speedKmh = null, odometerKm = null)
                    if (quiet != seen) {
                        seen = quiet
                        render(st)
                    }
                }
            }
            s.launch { CarBridge.drivePending.collect { render() } }
            s.launch {
                while (isActive) {
                    pollTelemetryOnce()
                    delay(POLL_MS)
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        shown(false)
        super.onDetachedFromWindow()
    }

    private var lastKw: Float? = null
    private var lastVolts: Float? = null
    private var lastAmps: Float? = null

    private suspend fun pollTelemetryOnce() {
        if (gauge.staticForTest) return
        val trip = EnergyMonitor.tripSeq
        if (trip != lastTripSeq) {
            if (lastTripSeq >= 0) gauge.resetSessionPeaks()
            lastTripSeq = trip
        }

        val state = CarBridge.state.value
        val plugged = VehicleState.isPlugged(state.chargeStatus)
        val charging = VehicleState.isCharging(state.chargeStatus)

        val (volts, amps) = if (BuildConfig.MOCK && !isRobolectric) {
            mockDemoSample()
        } else {
            withContext(Dispatchers.IO) {
                val v = CarProps.getFloat(CarProps.BMS_PACK_VOL)?.takeIf { it in 100f..900f }
                val i = CarProps.getFloat(CarProps.BMS_PACK_CRNT)?.takeIf { it.isFinite() }
                v to i
            }
        }
        val kw = if (volts != null && amps != null) volts * amps / 1000f else null

        // Remember XPower auto-detection and scale widening just like MainActivity
        val rolling = (state.speedKmh ?: 0f) > 5f && !plugged
        xpowerHits = if (rolling && kw != null && kw >= PowerBar.XPOWER_DETECT_KW && kw < 400f) xpowerHits + 1 else 0
        if (xpowerHits >= 2 && !prefs.xpower) {
            prefs.xpower = true
            gauge.powerScale = PowerScale.forModel(prefs.batteryModel, true, prefs.raw.getFloat("power_scale_kw", 0f))
        }
        if (kw != null && !plugged) {
            val prevMax = gauge.powerScale.maxDrawKw
            val next = gauge.powerScale.widenFor(kw)
            if (next.maxDrawKw > prevMax) prefs.raw.edit().putFloat("power_scale_kw", next.maxDrawKw).apply()
        }

        lastKw = kw
        lastVolts = volts
        lastAmps = amps
        pushCurrentTelemetry(plugged = plugged, charging = charging, speedKmh = InstantCons.speedNow())
    }

    private fun pushCurrentTelemetry(
        plugged: Boolean = VehicleState.isPlugged(CarBridge.state.value.chargeStatus),
        charging: Boolean = VehicleState.isCharging(CarBridge.state.value.chargeStatus),
        speedKmh: Float? = CarBridge.state.value.speedKmh,
    ) {
        if (gauge.staticForTest) return
        val src = GaugeConsSource.of(prefs.simpleGaugeCons)
        val instantVal = if (BuildConfig.MOCK && !isRobolectric) {
            lastKw?.let { (it / 82f * 100f).coerceIn(-14f, 38f) }
        } else if (plugged) {
            instantCons.clear(); null
        } else {
            instantCons.add(SystemClock.elapsedRealtime(), lastKw, speedKmh)
        }

        val tripAvg = EnergyMonitor.sinceStart.value.per100
        val cons = when (src) {
            GaugeConsSource.INSTANT -> instantVal ?: tripAvg
            GaugeConsSource.TRIP -> tripAvg
            GaugeConsSource.LAST_KM -> EnergyMonitor.lastKm.value
            GaugeConsSource.CHARGE -> EnergyMonitor.sinceCharge.value.per100
        }

        gauge.updateTelemetry(
            DriftGaugeTelemetry(
                kw = lastKw,
                volts = lastVolts,
                amps = lastAmps,
                consPer100 = cons,
                tripAvgPer100 = tripAvg,
                consSource = src,
                plugged = plugged,
                charging = charging,
                speedKmh = speedKmh,
            ),
        )
    }

    /** Smooth 14-second synthetic drive wave for emulator showcase (cruise -> boost -> regen). */
    private fun mockDemoSample(): Pair<Float, Float> {
        val phase = (demoTick++ * 0.045f) % (2f * Math.PI.toFloat())
        val wave = sin(phase)
        val kw = when {
            wave > 0.2f -> 18f + ((wave - 0.2f) / 0.8f).let { it * it } * 124f
            wave < -0.35f -> -(((-wave) - 0.35f) / 0.65f) * 42f
            else -> 12f + wave * 18f
        }
        val baseV = when (prefs.batteryModel) {
            51 -> 346f
            77 -> 414f
            else -> 398f
        }
        val volts = (baseV - kw * 0.16f).coerceIn(305f, 455f)
        val amps = kw * 1000f / volts
        return volts to amps
    }

    internal val pollingActive: Boolean get() = scope != null

    companion object {
        private const val POLL_MS = 160L
        private const val MODE_CHIP_H_DP = 62
        private const val REGEN_CHIP_H_DP = 58
        private const val CHIP_GAP_DP = 6
        private const val MODE_CHIP_PAD_H_DP = 4
        private const val REGEN_CHIP_PAD_H_DP = 4
        private const val MODE_CHIP_MAX_SP = 26f
        private const val MODE_CHIP_WRAP_SP = 22f
        private const val MODE_CHIP_MIN_SP = 20f
        private const val REGEN_CHIP_MAX_SP = 22f
        private const val REGEN_CHIP_WRAP_SP = 21f
        private const val REGEN_CHIP_MIN_SP = 20f
        private val isRobolectric: Boolean
            get() = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
    }
}
