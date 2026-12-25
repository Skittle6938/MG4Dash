package app.mg4dash.ui

import app.mg4dash.system.Prefs
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp

/** The power gauges' scale, the values they are given and how these are written. Pure: no view here. */
object DriftGaugeMath {

    /** How far the gauges go for this car's battery and motor; further once more was seen. */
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

        companion object {
            const val DEFAULT_REGEN_KW = 50f

            /** This car's, up to the highest power seen in it. */
            fun of(prefs: Prefs) = forModel(prefs.batteryModel, prefs.xpower, prefs.raw.getFloat("power_scale_kw", 0f))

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

    /** What a power dial shows, as it was read. */
    data class DriftGaugeTelemetry(
        val kw: Float? = null,
        val amps: Float? = null,
        val consPer100: Float? = null,
        val plugged: Boolean = false,
        val charging: Boolean = false,
    )

    /** The power to show: while charging what goes into the battery (the car counts it below zero), nothing when only plugged in. */
    fun shownKw(kw: Float?, plugged: Boolean, charging: Boolean): Float = when {
        kw == null || !kw.isFinite() -> 0f
        charging -> (-kw).coerceAtLeast(0f)
        plugged -> 0f
        else -> kw
    }

    const val TAU_ATTACK = 0.085f
    const val TAU_RELEASE = 0.15f
    const val MIN_SETTLE_KW = 0.08f
    const val MIN_SETTLE_CONS = 0.08f
    private const val KM_PER_MI = 1.609344f

    fun formatKw(kw: Float, locale: Locale = Locale.getDefault()): String {
        val a = abs(kw)
        return if (a >= 100f) String.format(locale, "%.0f", a) else String.format(locale, "%.1f", a)
    }

    /** A drive made up for the previews and the simulated car, over and over: gentle, full power, then regeneration. In kW, at [ms]. */
    fun demoKw(ms: Long): Float {
        val at = Math.floorMod(ms, DEMO_MS).toFloat() / DEMO_MS
        val i = DEMO.indexOfLast { it.first <= at }.coerceIn(0, DEMO.size - 2)
        val (from, a) = DEMO[i]; val (to, b) = DEMO[i + 1]
        val x = (at - from) / (to - from)
        return a + (b - a) * x * x * (3f - 2f * x)
    }
    private const val DEMO_MS = 14_000L
    private val DEMO = listOf(0f to 12f, 0.30f to 27f, 0.46f to 148f, 0.56f to 146f, 0.68f to 6f, 0.78f to -44f, 0.90f to -38f, 1f to 12f)

    /** This reading, or none when it is not a number that can be drawn: a round or a gradient of one throws. */
    fun Float?.real(): Float? = this?.takeIf { it.isFinite() }

    /** The size of a power, without its sign. */
    fun formatPower(kw: Float?, locale: Locale = Locale.getDefault()): String = if (kw == null || !kw.isFinite()) "—" else formatKw(kw, locale)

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
 * The values of [DriftPowerGaugeView] on their way to the last ones read, and the highest power of the drive.
 */
class DriftGaugePhysics {
    var targetKw = 0f; private set
    var shownKw = 0f; private set
    var targetCons: Float? = null; private set
    var shownCons: Float? = null; private set

    var sessionPeakKw = 0f; private set

    fun update(kw: Float?, consPer100: Float?, plugged: Boolean = false, charging: Boolean = false) {
        targetKw = DriftGaugeMath.shownKw(kw, plugged, charging)
        if (!plugged && !charging && targetKw > 0.5f && targetKw > sessionPeakKw) sessionPeakKw = targetKw

        targetCons = consPer100?.takeIf { it.isFinite() }
        if (targetCons == null || shownCons == null) shownCons = targetCons
    }

    /** [dtSec] seconds later; true while they are still on their way. */
    fun step(dtSec: Float): Boolean {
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

        return moving
    }

    /** At once at these values (still pictures and tests). */
    fun snap(kw: Float?, consPer100: Float?, peakDrawKw: Float = 0f) {
        targetKw = kw?.takeIf { it.isFinite() } ?: 0f
        shownKw = targetKw
        targetCons = consPer100?.takeIf { it.isFinite() }
        shownCons = targetCons
        sessionPeakKw = maxOf(peakDrawKw, targetKw)
    }

    fun resetSessionPeaks() { sessionPeakKw = targetKw.coerceAtLeast(0f) }
}
