package app.mg4dash.ui

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * How the two waves of the Waves gauge move, one for the power and one for the regeneration. Pure: no view here.
 *
 * Their speed follows how fast the power changes, not how high it is: the power is held against the one of the last second, so that
 * a constant load is calm at any level and the small jitter of a steady drive is not seen at all.
 */
class WaveMotion {
    /** One wave. [phase] is in crests, 0 to 1; [height] and [lit] go from 0 to 1. */
    class Wave internal constructor() {
        /** How many crests go past a point each second. */
        var hz = IDLE_HZ; internal set
        var phase = 0f; internal set
        var height = IDLE_HEIGHT; internal set
        /** 1: the one in use, bright and on top; 0: the other one. */
        var lit = 0f; internal set

        internal fun step(active: Boolean, surge: Float, tall: Float, dt: Float) {
            val to = if (active) CRUISE_HZ + (MAX_HZ - CRUISE_HZ) * surge else IDLE_HZ
            hz = eased(hz, to, dt, if (to > hz) TAU_SURGE else TAU_CALM_DOWN)
            height = eased(height, if (active) tall else IDLE_HEIGHT, dt, TAU_HEIGHT)
            lit = eased(lit, if (active) 1f else 0f, dt, TAU_LIT)
            phase = (phase + hz * dt).let { it - it.toInt() }
        }
    }

    val power = Wave()
    val regen = Wave().apply { phase = 0.5f }
    /** The wave drawn over the other one: the one in use, or the last that was. */
    var regenOnTop = false; private set
    val top: Wave get() = if (regenOnTop) regen else power

    /** Something more than the calm turning is going on: worth every frame. */
    var quick = false; private set

    private var before = 0f
    /** [kw] is below zero for the regeneration. */
    fun step(kw: Float, dtSec: Float, scale: DriftGaugeMath.PowerScale) {
        val dt = dtSec.coerceIn(0f, 0.1f)
        before = eased(before, kw, dt, TAU_BEFORE)
        val surge = ((abs(kw - before) - JITTER_KW) / (CAP_KW - JITTER_KW)).coerceIn(0f, 1f)
        val tall = heightAt(kw, scale)
        power.step(kw > REST_KW, surge, tall, dt)
        regen.step(kw < -REST_KW, surge, tall, dt)
        if (abs(kw) > REST_KW) regenOnTop = kw < 0f
        quick = top.hz > CRUISE_HZ * 1.25f || max(power.lit, regen.lit) in 0.02f..0.98f
    }

    /** At once as after a while at [kw] (still pictures and tests). */
    fun snap(kw: Float, scale: DriftGaugeMath.PowerScale) {
        before = kw; quick = false
        for ((wave, on) in listOf(power to (kw > REST_KW), regen to (kw < -REST_KW))) {
            wave.hz = if (on) CRUISE_HZ else IDLE_HZ; wave.height = if (on) heightAt(kw, scale) else IDLE_HEIGHT; wave.lit = if (on) 1f else 0f
        }
        power.phase = 0f; regen.phase = 0.5f; regenOnTop = kw < -REST_KW
    }

    companion object {
        /** Turning by itself, a constant load, and the most: still followed by eye. */
        const val IDLE_HZ = 0.3f
        const val CRUISE_HZ = 0.7f
        const val MAX_HZ = 3.6f
        /** A change this large is the fastest: full throttle is no faster. */
        const val CAP_KW = 100f
        /** A change this small is none. */
        const val JITTER_KW = 4f
        const val IDLE_HEIGHT = 0.16f
        private const val LOW_HEIGHT = 0.30f
        private const val REST_KW = 0.5f
        private const val TAU_BEFORE = 0.9f
        private const val TAU_SURGE = 0.10f
        private const val TAU_CALM_DOWN = 1.1f
        private const val TAU_HEIGHT = 0.25f
        private const val TAU_LIT = 0.18f

        /** How high the wave is at [kw]: quickly out of rest, then slower and slower. */
        fun heightAt(kw: Float, scale: DriftGaugeMath.PowerScale): Float {
            val load = (abs(kw) / (if (kw < 0f) scale.maxRegenKw else scale.maxDrawKw).coerceAtLeast(1f)).coerceIn(0f, 1f)
            return LOW_HEIGHT + (1f - LOW_HEIGHT) * load * (2f - load)
        }

        private fun eased(from: Float, to: Float, dt: Float, tau: Float) = from + (to - from) * (1f - exp(-dt / tau))
    }
}
