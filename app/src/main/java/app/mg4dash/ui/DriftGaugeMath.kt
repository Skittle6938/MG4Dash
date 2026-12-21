package app.mg4dash.ui

import app.mg4dash.R
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure calibration, physics, zone, and formatting math for the Simple Home drift-meets-modern-EV
 * power gauge and optional live HV pack voltage gauge. No Android View dependencies.
 */
object DriftGaugeMath {

    /** Selectable motorsport-EV gauge faces. */
    enum class GaugeStyle(val id: Int, val labelRes: Int, val shortLabelRes: Int) {
        DEFI_DIAL(0, R.string.sg_style_dial, R.string.sg_style_short_dial),
        LED_TACH(1, R.string.sg_style_tach, R.string.sg_style_short_tach),
        MULTI_POD(2, R.string.sg_style_pod, R.string.sg_style_short_pod),
        EV_ARC(3, R.string.sg_style_arc, R.string.sg_style_short_arc);

        companion object {
            fun of(id: Int): GaugeStyle = entries.firstOrNull { it.id == id } ?: DEFI_DIAL
            fun next(cur: GaugeStyle): GaugeStyle = entries[(cur.ordinal + 1) % entries.size]
        }
    }

    /** Displayed power unit on the gauge hero readout. */
    enum class PowerUnit(val id: Int, val labelRes: Int) {
        KW(0, R.string.sg_unit_kw),
        HP(1, R.string.sg_unit_hp),
        BOTH(2, R.string.sg_unit_both);

        companion object {
            fun of(id: Int): PowerUnit = entries.firstOrNull { it.id == id } ?: KW
        }
    }

    /** Consumption metric shown inside the gauge telemetry pod. */
    enum class GaugeConsSource(val id: Int, val labelRes: Int) {
        INSTANT(0, R.string.sg_cons_instant),
        TRIP(1, R.string.en_trip),
        LAST_KM(2, R.string.cs_last_km),
        CHARGE(3, R.string.en_since_charge);

        companion object {
            fun of(id: Int): GaugeConsSource = entries.firstOrNull { it.id == id } ?: INSTANT
            fun next(cur: GaugeConsSource): GaugeConsSource = entries[(cur.ordinal + 1) % entries.size]
        }
    }

    enum class PowerZone { REGEN, IDLE, CRUISE, BOOST, REDLINE }

    enum class VoltageZone { LOW_WARN, SAG, NOMINAL, HIGH }

    /** Power scale calibrated for the MG4 battery/motor variant, auto-widening if exceeded. */
    data class PowerScale(
        val maxRegenKw: Float,
        val continuousKw: Float,
        val peakKw: Float,
        val maxDrawKw: Float,
    ) {
        fun widenFor(kw: Float): PowerScale {
            if (!kw.isFinite()) return this
            var draw = maxDrawKw
            var regen = maxRegenKw
            if (kw > draw) draw = ceil(kw / 50.0).toFloat() * 50f
            if (-kw > regen) regen = ceil(-kw / 25.0).toFloat() * 25f
            return if (draw == maxDrawKw && regen == maxRegenKw) this else copy(maxRegenKw = regen, maxDrawKw = draw)
        }

        fun zoneFor(kw: Float): PowerZone = when {
            kw < -0.5f -> PowerZone.REGEN
            abs(kw) <= 0.5f -> PowerZone.IDLE
            kw >= peakKw * 0.80f -> PowerZone.REDLINE
            kw > continuousKw -> PowerZone.BOOST
            else -> PowerZone.CRUISE
        }

        /** Maps [-maxRegenKw .. 0 .. +maxDrawKw] into [-1f .. 0f .. +1f]. */
        fun signedFraction(kw: Float): Float = when {
            kw >= 0f -> (kw / maxDrawKw.coerceAtLeast(1f)).coerceIn(0f, 1f)
            else -> -((-kw) / maxRegenKw.coerceAtLeast(1f)).coerceIn(0f, 1f)
        }

        companion object {
            const val DEFAULT_REGEN_KW = 50f

            fun forModel(batteryModel: Int, xpower: Boolean, rememberedMaxKw: Float = 0f): PowerScale {
                val cont = PowerBar.continuousFor(batteryModel, xpower)
                val peak = PowerBar.peakFor(batteryModel, xpower)
                val baseMax = when {
                    xpower -> 350f
                    batteryModel == 77 -> 200f
                    batteryModel == 64 -> 170f
                    else -> 140f
                }
                return PowerScale(
                    maxRegenKw = DEFAULT_REGEN_KW,
                    continuousKw = cont,
                    peakKw = peak,
                    maxDrawKw = maxOf(baseMax, rememberedMaxKw),
                )
            }
        }
    }

    /** HV pack voltage scale calibrated from MG4 chemistry (51 LFP vs 64/77 NMC). */
    data class VoltageRange(
        val minV: Float,
        val warnV: Float,
        val nominalV: Float,
        val maxV: Float,
    ) {
        fun widenFor(volts: Float): VoltageRange {
            if (!volts.isFinite() || volts !in 100f..900f) return this
            var lo = minV
            var hi = maxV
            if (volts < lo) lo = floor(volts / 10.0).toFloat() * 10f
            if (volts > hi) hi = ceil(volts / 10.0).toFloat() * 10f
            return if (lo == minV && hi == maxV) this else copy(minV = lo, maxV = hi)
        }

        fun fraction(volts: Float): Float =
            ((volts - minV) / (maxV - minV).coerceAtLeast(1f)).coerceIn(0f, 1f)

        fun zoneFor(volts: Float, sagVolts: Float): VoltageZone = when {
            volts < warnV -> VoltageZone.LOW_WARN
            sagVolts >= SAG_WARN_V -> VoltageZone.SAG
            volts > nominalV + (maxV - nominalV) * 0.70f -> VoltageZone.HIGH
            else -> VoltageZone.NOMINAL
        }

        companion object {
            const val SAG_WARN_V = 15f

            fun forModel(batteryModel: Int): VoltageRange = when (batteryModel) {
                51 -> VoltageRange(minV = 300f, warnV = 320f, nominalV = 345f, maxV = 380f)
                77 -> VoltageRange(minV = 330f, warnV = 365f, nominalV = 415f, maxV = 470f)
                else -> VoltageRange(minV = 310f, warnV = 345f, nominalV = 395f, maxV = 450f)
            }
        }
    }

    /** Latest live electrical telemetry snapshot fed into the gauge view. */
    data class DriftGaugeTelemetry(
        val kw: Float? = null,
        val volts: Float? = null,
        val amps: Float? = null,
        val consPer100: Float? = null,
        val tripAvgPer100: Float? = null,
        val consSource: GaugeConsSource = GaugeConsSource.INSTANT,
        val plugged: Boolean = false,
        val charging: Boolean = false,
        val speedKmh: Float? = null,
    )

    const val HP_PER_KW = 1.35962f
    const val TAU_ATTACK = 0.085f
    const val TAU_RELEASE = 0.15f
    const val PEAK_HOLD_MS = 6_000L
    const val PEAK_DECAY_KW_PER_S = 14f
    const val SWEEP_MS = 650L
    const val MIN_SETTLE_KW = 0.08f
    const val MIN_SETTLE_V = 0.08f
    const val MIN_SETTLE_CONS = 0.08f
    const val REST_CURRENT_MAX_A = 10f
    const val REST_EMA_ALPHA = 0.08f
    private const val KM_PER_MI = 1.609344f

    fun hp(kw: Float): Int = (kw * HP_PER_KW).roundToInt()

    /** Maps consumption (kWh/100 km) into a 0..1 dial fraction (-15..40 kWh/100 km). */
    fun consToFraction(per100: Float, miles: Boolean): Float {
        return if (!miles) {
            ((per100 + 15f) / 55f).coerceIn(0f, 1f)
        } else {
            val miPerKwh = if (per100 <= 0.5f) 8f else (100f / KM_PER_MI) / per100
            (miPerKwh / 8f).coerceIn(0f, 1f)
        }
    }

    /** Progressive shift-light activation across 65% .. 96% of model peak power. */
    fun shiftLightCount(kw: Float, peakKw: Float, ledCount: Int): Int {
        if (ledCount <= 0 || peakKw <= 1f || kw < peakKw * 0.65f) return 0
        val start = peakKw * 0.65f
        val end = peakKw * 0.96f
        val ratio = ((kw - start) / (end - start)).coerceIn(0f, 1f)
        return (1 + floor(ratio * (ledCount - 1) + 0.0001f).toInt()).coerceIn(1, ledCount)
    }

    fun isRedlineFlash(kw: Float, peakKw: Float): Boolean = peakKw > 1f && kw >= peakKw * 0.95f

    fun formatKw(kw: Float, locale: Locale = Locale.getDefault()): String {
        val a = abs(kw)
        return if (a >= 100f) String.format(locale, "%.0f", a) else String.format(locale, "%.1f", a)
    }

    fun formatPower(kw: Float?, unit: PowerUnit, locale: Locale = Locale.getDefault()): String {
        if (kw == null || !kw.isFinite()) return "—"
        val a = abs(kw)
        return when (unit) {
            PowerUnit.KW -> formatKw(a, locale)
            PowerUnit.HP -> hp(a).toString()
            PowerUnit.BOTH -> formatKw(a, locale)
        }
    }

    fun formatVolts(volts: Float?, decimals: Int = 1, locale: Locale = Locale.getDefault()): String {
        if (volts == null || !volts.isFinite()) return "—"
        return String.format(locale, "%.${decimals}f", volts)
    }

    fun formatAmps(amps: Float?, locale: Locale = Locale.getDefault()): String {
        if (amps == null || !amps.isFinite()) return "—"
        val sign = if (amps < -0.5f) "−" else ""
        return sign + String.format(locale, "%.0f A", abs(amps))
    }

    fun formatConsNumber(per100: Float?, miles: Boolean, locale: Locale = Locale.getDefault()): String {
        if (per100 == null || !per100.isFinite()) return "—"
        return if (!miles) {
            val fmt = if (abs(per100) >= 99.95f) "%.0f" else "%.1f"
            val sign = if (per100 < -0.05f) "−" else ""
            sign + String.format(locale, fmt, abs(per100))
        } else {
            if (per100 < 0.5f) "—" else String.format(locale, "%.1f", (100f / KM_PER_MI) / per100)
        }
    }
}

/**
 * Stateful damping, peak-hold, voltage-sag, and opening sweep engine for [DriftPowerGaugeView].
 */
class DriftGaugePhysics {
    var targetKw = 0f; private set
    var shownKw = 0f; private set
    var targetVolts: Float? = null; private set
    var shownVolts: Float? = null; private set
    var targetCons: Float? = null; private set
    var shownCons: Float? = null; private set

    var holdPeakKw = 0f; private set
    var holdPeakAtMs = 0L; private set
    var holdPeakRegenKw = 0f; private set
    var holdPeakRegenAtMs = 0L; private set

    var sessionPeakKw = 0f; private set
    var sessionPeakRegenKw = 0f; private set
    var sessionMinVolts: Float? = null; private set
    var restRefVolts: Float? = null; private set

    private var sweepStartMs = -1L

    /** Voltage sag below the learned resting pack voltage (>= 0 V). */
    val sagVolts: Float
        get() {
            val rest = restRefVolts ?: return 0f
            val cur = targetVolts ?: return 0f
            return (rest - cur).coerceAtLeast(0f)
        }

    fun startSweep(nowMs: Long) {
        sweepStartMs = nowMs
    }

    fun cancelSweep() {
        sweepStartMs = -1L
    }

    /** Returns 0..1 eased sweep fraction during the opening ceremony, or null when finished. */
    fun sweepFraction(nowMs: Long): Float? {
        if (sweepStartMs < 0L) return null
        val elapsed = nowMs - sweepStartMs
        if (elapsed < 0L) return 0f
        if (elapsed >= DriftGaugeMath.SWEEP_MS) {
            sweepStartMs = -1L
            return null
        }
        val t = elapsed.toFloat() / DriftGaugeMath.SWEEP_MS
        return sin(PI * t).toFloat().coerceIn(0f, 1f)
    }

    fun update(kw: Float?, volts: Float?, amps: Float?, consPer100: Float?, nowMs: Long, plugged: Boolean = false) {
        val nextKw = if (plugged) 0f else (kw?.takeIf { it.isFinite() } ?: 0f)
        targetKw = nextKw
        if (!plugged && nextKw > 0.5f) {
            if (nextKw >= holdPeakKw || nowMs - holdPeakAtMs > DriftGaugeMath.PEAK_HOLD_MS) {
                if (nextKw >= holdPeakKw) {
                    holdPeakKw = nextKw
                    holdPeakAtMs = nowMs
                }
            }
            if (nextKw > sessionPeakKw) sessionPeakKw = nextKw
        }
        if (!plugged && nextKw < -0.5f) {
            val r = -nextKw
            if (r >= holdPeakRegenKw || nowMs - holdPeakRegenAtMs > DriftGaugeMath.PEAK_HOLD_MS) {
                if (r >= holdPeakRegenKw) {
                    holdPeakRegenKw = r
                    holdPeakRegenAtMs = nowMs
                }
            }
            if (r > sessionPeakRegenKw) sessionPeakRegenKw = r
        }

        val validV = volts?.takeIf { it.isFinite() && it in 100f..900f }
        targetVolts = validV
        if (validV != null) {
            if (shownVolts == null) shownVolts = validV
            if (!plugged) {
                val curMin = sessionMinVolts
                if (curMin == null || validV < curMin) sessionMinVolts = validV
                if (amps != null && amps.isFinite() && abs(amps) < DriftGaugeMath.REST_CURRENT_MAX_A) {
                    val prev = restRefVolts
                    restRefVolts = if (prev == null) validV else prev + (validV - prev) * DriftGaugeMath.REST_EMA_ALPHA
                }
            }
        }

        val validCons = consPer100?.takeIf { it.isFinite() }
        targetCons = validCons
        if (validCons != null && shownCons == null) shownCons = validCons
        if (validCons == null) shownCons = null
    }

    /** Advances needle damping & peak-hold decay. Returns true while more frames are needed. */
    fun step(nowMs: Long, dtSec: Float): Boolean {
        val dt = dtSec.coerceIn(0f, 0.1f)
        var moving = false

        val kwDelta = targetKw - shownKw
        if (abs(kwDelta) > DriftGaugeMath.MIN_SETTLE_KW) {
            val tau = if (abs(targetKw) > abs(shownKw)) DriftGaugeMath.TAU_ATTACK else DriftGaugeMath.TAU_RELEASE
            shownKw += kwDelta * (1f - exp((-dt / tau).toDouble()).toFloat())
            if (abs(targetKw - shownKw) <= DriftGaugeMath.MIN_SETTLE_KW) shownKw = targetKw else moving = true
        } else {
            shownKw = targetKw
        }

        val tv = targetVolts
        val sv = shownVolts
        if (tv != null && sv != null) {
            val vd = tv - sv
            if (abs(vd) > DriftGaugeMath.MIN_SETTLE_V) {
                val tau = if (tv < sv) DriftGaugeMath.TAU_ATTACK else DriftGaugeMath.TAU_RELEASE
                shownVolts = sv + vd * (1f - exp((-dt / tau).toDouble()).toFloat())
                if (abs(tv - (shownVolts ?: tv)) <= DriftGaugeMath.MIN_SETTLE_V) shownVolts = tv else moving = true
            } else {
                shownVolts = tv
            }
        }

        val tc = targetCons
        val sc = shownCons
        if (tc != null && sc != null) {
            val cd = tc - sc
            if (abs(cd) > DriftGaugeMath.MIN_SETTLE_CONS) {
                shownCons = sc + cd * (1f - exp((-dt / DriftGaugeMath.TAU_RELEASE).toDouble()).toFloat())
                if (abs(tc - (shownCons ?: tc)) <= DriftGaugeMath.MIN_SETTLE_CONS) shownCons = tc else moving = true
            } else {
                shownCons = tc
            }
        }

        val drawFloor = targetKw.coerceAtLeast(0f)
        if (holdPeakKw > drawFloor + 0.5f && nowMs - holdPeakAtMs > DriftGaugeMath.PEAK_HOLD_MS) {
            holdPeakKw = (holdPeakKw - DriftGaugeMath.PEAK_DECAY_KW_PER_S * dt).coerceAtLeast(drawFloor)
            if (holdPeakKw > drawFloor + 0.5f) moving = true
        }

        val regenFloor = (-targetKw).coerceAtLeast(0f)
        if (holdPeakRegenKw > regenFloor + 0.5f && nowMs - holdPeakRegenAtMs > DriftGaugeMath.PEAK_HOLD_MS) {
            holdPeakRegenKw = (holdPeakRegenKw - DriftGaugeMath.PEAK_DECAY_KW_PER_S * dt).coerceAtLeast(regenFloor)
            if (holdPeakRegenKw > regenFloor + 0.5f) moving = true
        }

        if (sweepFraction(nowMs) != null) moving = true
        return moving
    }

    /** Milliseconds until an active static peak-hold starts decaying, or null if none pending. */
    fun nextHoldWakeMs(nowMs: Long): Long? {
        val drawWait = if (holdPeakKw > targetKw.coerceAtLeast(0f) + 0.5f) {
            (DriftGaugeMath.PEAK_HOLD_MS - (nowMs - holdPeakAtMs)).takeIf { it > 0L }
        } else null
        val regenWait = if (holdPeakRegenKw > (-targetKw).coerceAtLeast(0f) + 0.5f) {
            (DriftGaugeMath.PEAK_HOLD_MS - (nowMs - holdPeakRegenAtMs)).takeIf { it > 0L }
        } else null
        return listOfNotNull(drawWait, regenWait).minOrNull()
    }

    /** Immediately snaps all damped values & optional extremes (for deterministic tests/shots). */
    fun snap(
        kw: Float?,
        volts: Float?,
        consPer100: Float?,
        holdDrawKw: Float = 0f,
        holdRegenKw: Float = 0f,
        peakDrawKw: Float = holdDrawKw,
        peakRegenKw: Float = holdRegenKw,
        minVolts: Float? = volts,
        restVolts: Float? = volts,
        nowMs: Long = 0L,
    ) {
        sweepStartMs = -1L
        val vKw = kw?.takeIf { it.isFinite() } ?: 0f
        targetKw = vKw
        shownKw = vKw
        targetVolts = volts?.takeIf { it.isFinite() && it in 100f..900f }
        shownVolts = targetVolts
        targetCons = consPer100?.takeIf { it.isFinite() }
        shownCons = targetCons
        holdPeakKw = holdDrawKw
        holdPeakAtMs = nowMs
        holdPeakRegenKw = holdRegenKw
        holdPeakRegenAtMs = nowMs
        sessionPeakKw = maxOf(peakDrawKw, vKw.coerceAtLeast(0f))
        sessionPeakRegenKw = maxOf(peakRegenKw, (-vKw).coerceAtLeast(0f))
        sessionMinVolts = minVolts
        restRefVolts = restVolts
    }

    fun resetSessionPeaks() {
        holdPeakKw = 0f
        holdPeakRegenKw = 0f
        sessionPeakKw = targetKw.coerceAtLeast(0f)
        sessionPeakRegenKw = (-targetKw).coerceAtLeast(0f)
        sessionMinVolts = targetVolts
    }
}
