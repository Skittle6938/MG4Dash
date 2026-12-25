package app.mg4dash.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The Electric ring: a loop of lightning around the power. Thin and calm at a low one, wild at a high one, with sparks going out for the
 * power and in for the regeneration. A change of the power stirs it too ([WaveMotion]).
 */
internal class LiveRing(v: SimpleGaugeView) : LiveGauge(v) {
    private val bolt = Path()
    /** What turns the strands, over and over [TURN]; which of the [NOISE] the lightning takes, and how far it is on the way to the next. */
    private var clock = 0f
    private var jolt = 0
    private var between = 0f

    override fun moved(dt: Float) {
        clock = (clock + dt * (0.7f + 0.8f * motion.top.hz)) % TURN
        between += dt * (7f + 3f * motion.top.hz); while (between >= 1f) { between -= 1f; jolt = (jolt + 1) % NOISE.size }
    }

    private var haloOf = 0
    private var haloR = 0f
    private var halo: Shader? = null

    override fun top(c: Canvas, radius: Float, kw: Float?, colour: Int) {
        lightning(c, radius, kw, colour)
        figures(c, radius * 0.52f, radius * 1.22f, word = if (abs(v.snapshot.powerKw ?: 0f) <= 0.5f) t.textSub else colour, unit = t.textSub)
    }

    private fun lightning(c: Canvas, radius: Float, kw: Float?, colour: Int) {
        val light = ColorUtils.calculateLuminance(v.page or OPAQUE) > 0.35
        val load = load(kw)
        val rough = rough()
        val wild = radius * (0.012f + 0.062f * load + 0.020f * rough)

        if (haloOf != colour || haloR != radius) {
            haloOf = colour; haloR = radius; val none = ColorUtils.setAlphaComponent(colour, 0)
            halo = RadialGradient(0f, 0f, radius * HALO, intArrayOf(none, none, colour, none), floatArrayOf(0f, 0.46f, BASE / HALO, 1f), Shader.TileMode.CLAMP)
        }
        soft.shader = halo; soft.alpha = ((if (light) 26 else 34) + 48 * load).toInt(); c.drawCircle(0f, 0f, radius * HALO, soft)

        // Hot in the middle; on a light page the colour itself is what is seen
        val hot = if (light) colour else ColorUtils.blendARGB(colour, Color.WHITE, 0.65f); val warm = if (light) colour else ColorUtils.blendARGB(colour, Color.WHITE, 0.22f)
        val thin = radius * 0.007f
        for (strand in STRANDS - 1 downTo 0) {
            strand(radius * BASE, wild * if (strand == 0) 0.55f else 1f, strand)
            if (strand == 0) light(c, colour, hot, radius * 0.015f, 255) else light(c, colour, warm, thin, (125 + 90 * load).toInt())
        }
        if (kw == null) return
        // The sparks: away from the loop, or into it
        bolt.rewind()
        for (i in 0 until (SPARKS * load + 2 * rough).toInt()) {
            val from = noise(i * 13 + jolt * 57) * 2 * PI.toFloat(); var a = from; var out = radius * BASE
            bolt.moveTo(out * cos(a), out * sin(a))
            for (k in 1..4) {
                out += (if (kw < 0f) -0.75f else 1f) * radius * (0.016f + 0.026f * noise(i * 29 + k * 7 + jolt * 57)); a += (noise(i * 41 + k * 11 + jolt * 57) - 0.5f) * 0.14f
                bolt.lineTo(out * cos(a), out * sin(a))
            }
        }
        light(c, colour, hot, thin, 235)
    }

    /** One closed line around [base], at most [wild] away from it: slow waves, and the jolts over them. */
    private fun strand(base: Float, wild: Float, n: Int) {
        bolt.rewind()
        for (i in 0 until POINTS) {
            val slow = sin(2 * PI.toFloat() * (3 + n) * i / POINTS + (if (n % 2 == 0) 1f else -1f) * clock * (1.3f + 0.5f * n)) * 0.7f
            val a = noise(i + jolt * 131 + n * 331); val b = noise(i + (jolt + 1) % NOISE.size * 131 + n * 331)
            val out = base + wild * (slow + 1.5f * (a + (b - a) * between - 0.5f))
            if (i == 0) bolt.moveTo(out * COS[i], out * SIN[i]) else bolt.lineTo(out * COS[i], out * SIN[i])
        }
        bolt.close()
    }

    private fun noise(i: Int) = NOISE[Math.floorMod(i * 31, NOISE.size)]

    /** [bolt] in [core], with the light of [colour] around it. */
    private fun light(c: Canvas, colour: Int, core: Int, wide: Float, alpha: Int) {
        val line = v.line; line.strokeJoin = Paint.Join.ROUND
        line.strokeWidth = wide * 3.6f; line.color = ColorUtils.setAlphaComponent(colour, alpha / 5); c.drawPath(bolt, line)
        line.strokeWidth = wide; line.color = ColorUtils.setAlphaComponent(core, alpha); c.drawPath(bolt, line)
    }

    private companion object {
        /** The middle of the loop, of the gauge's radius. */
        const val BASE = 0.82f
        /** As far as its light goes: up to the top of the gauge, not cut there. */
        const val HALO = 1.03f
        const val STRANDS = 4
        const val POINTS = 108
        const val SPARKS = 11
        /** After this the strands are all where they were. */
        const val TURN = (20 * PI).toFloat()
        /** 0 to 1, with no order to be seen; always the same. */
        val NOISE = FloatArray(4093) { val x = sin(it * 12.9898) * 43758.5453; (x - kotlin.math.floor(x)).toFloat() }
        val COS = FloatArray(POINTS) { cos(2 * PI * it / POINTS).toFloat() }
        val SIN = FloatArray(POINTS) { sin(2 * PI * it / POINTS).toFloat() }
    }
}
