package app.mg4dash.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.ColorUtils
import app.mg4dash.ui.DriftGaugeThemes.ResolvedTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The loop of the Waves gauge, around the figures: the two waves of [WaveMotion] on one same circle at its edge, weaving through each
 * other. Nothing else is drawn there: the power is read in the figures, and seen in the height and the pace of its wave.
 *
 * A wave keeps its shape while it turns, so that it is only drawn again when its height changes.
 */
internal class WaveDial {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    /** A closed wave of [crests], drawn at the height [at]. */
    private class Ring(val crests: Int) {
        val path = Path(); var r = 0f; var at = -1f
        val shape = FloatArray(POINTS) { sin(2 * PI * crests * it / POINTS).toFloat() }
    }
    private val power = Ring(CRESTS)
    private val regen = Ring(REGEN_CRESTS)

    fun radius(w: Float, h: Float) = min(w, h) * RADIUS

    /** [lit]: the colour of the power's wave, red near the peak ([ResolvedTheme.powerAt]). */
    fun loop(c: Canvas, w: Float, h: Float, m: WaveMotion, t: ResolvedTheme, lit: Int) {
        val r = radius(w, h)
        c.save(); c.translate(w / 2f, h / 2f)
        if (m.regenOnTop) { power(c, r, m, lit); regen(c, r, m, t) } else { regen(c, r, m, t); power(c, r, m, lit) }
        c.restore()
    }

    private fun power(c: Canvas, r: Float, m: WaveMotion, lit: Int) = turned(c, angle(m.power.phase)) { wave(c, power.at(r, m.power.height), r, m.power, lit) }
    private fun regen(c: Canvas, r: Float, m: WaveMotion, t: ResolvedTheme) = turned(c, regenAngle(m.regen.phase)) { wave(c, regen.at(r, m.regen.height), r, m.regen, t.regen) }

    private inline fun turned(c: Canvas, by: Float, paint: () -> Unit) { c.save(); c.rotate(by); paint(); c.restore() }

    private fun wave(c: Canvas, path: Path, r: Float, wave: WaveMotion.Wave, colour: Int) {
        // The light of a calm wave breathes with its crests; a quick one is steady
        val calm = 1f - ((wave.hz - WaveMotion.CRUISE_HZ) / (WaveMotion.MAX_HZ - WaveMotion.CRUISE_HZ)).coerceIn(0f, 1f)
        val glow = wave.lit * (1f - 0.22f * calm * (0.5f - 0.5f * cos(2 * PI * wave.phase).toFloat()))
        if (glow > 0.02f) {
            line.strokeWidth = r * 0.050f; line.color = ColorUtils.setAlphaComponent(colour, (54 * glow).toInt()); c.drawPath(path, line)
        }
        line.strokeWidth = r * (0.014f + 0.008f * wave.lit)
        line.color = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(colour, Color.WHITE, 0.16f * glow), (145 + 110 * wave.lit).toInt())
        c.drawPath(path, line)
    }

    private fun Ring.at(r: Float, height: Float): Path {
        if (this.r != r || abs(at - height) * r * WAVE_HEIGHT > 0.2f) {
            this.r = r; at = height
            path.rewind()
            for (i in 0 until POINTS) {
                val out = r * (BASE + WAVE_HEIGHT * height * shape[i])
                if (i == 0) path.moveTo(out * COS[i], out * SIN[i]) else path.lineTo(out * COS[i], out * SIN[i])
            }
            path.close()
        }
        return path
    }

    companion object {
        /** The gauge's radius, of its side. */
        const val RADIUS = 0.476f
        /** Not as many on each: they cross all around, and never lie one on the other. */
        const val CRESTS = 8
        const val REGEN_CRESTS = 6
        /** The middle of both waves, and the most they go from it: of the gauge's radius. */
        const val BASE = 0.880f
        const val WAVE_HEIGHT = 0.095f
        /** What is free for the figures. */
        const val FREE = BASE - WAVE_HEIGHT - 0.03f
        private const val POINTS = 360
        private val COS = FloatArray(POINTS) { cos(2 * PI * it / POINTS).toFloat() }
        private val SIN = FloatArray(POINTS) { sin(2 * PI * it / POINTS).toFloat() }

        /** How far the power's wave is turned at [phase], clockwise; the regeneration's the other way. */
        fun angle(phase: Float) = phase * 360f / CRESTS
        fun regenAngle(phase: Float) = -phase * 360f / REGEN_CRESTS
    }
}
