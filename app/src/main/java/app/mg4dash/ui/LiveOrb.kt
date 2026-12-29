package app.mg4dash.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The Liquid orb: a glass ball filled as high as the power goes, green for the regeneration. The liquid is moved by [WaveMotion]: calm
 * under a constant load, rough when the power changes.
 */
internal class LiveOrb(v: SimpleGaugeView) : LiveGauge(v) {
    private val r = RectF()
    private val glass = Path()
    private val liquid = Path()
    /** Where the surface and the bubbles are, 0 to 1. */
    private var surface = 0f
    private var rise = 0f

    override fun moved(dt: Float) {
        surface = (surface + motion.top.hz * 0.55f * dt) % 1f; rise = (rise + (0.10f + 0.09f * motion.top.hz) * dt) % 1f
    }

    private var glassTheme: Any? = null
    private var glassR = -1f
    private lateinit var empty: Shader
    private var liquidTheme: Any? = null
    private var liquidR = -1f
    private var liquidColor = 0
    private lateinit var front: Shader
    private lateinit var back: Shader

    override fun top(c: Canvas, radius: Float, kw: Float?, colour: Int) {
        ball(c, radius, kw, colour)
        figures(c, radius * 0.60f, radius * 1.45f, word = t.textHero, unit = t.textHero)
    }

    private fun ball(c: Canvas, radius: Float, kw: Float?, colour: Int) {
        val ball = radius * 0.93f; val inside = ball * 0.955f; val behind = t.wellTop or OPAQUE; val light = ColorUtils.calculateLuminance(behind) > 0.35
        if (glassTheme !== t || glassR != radius) {
            glassTheme = t; glassR = radius; glass.rewind(); glass.addCircle(0f, 0f, inside, Path.Direction.CW)
            empty = RadialGradient(0f, -radius * 0.25f, radius * 1.25f, intArrayOf(ColorUtils.blendARGB(behind, Color.WHITE, if (light) 0.5f else 0.07f), behind, ColorUtils.blendARGB(behind, Color.BLACK, if (light) 0.06f else 0.55f)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        }
        if (liquidTheme !== t || liquidR != radius || liquidColor != colour) {
            liquidTheme = t; liquidR = radius; liquidColor = colour
            val top = ColorUtils.blendARGB(colour, behind, if (light) 0.60f else 0.26f); val low = ColorUtils.blendARGB(top, t.wellBottom or OPAQUE, if (light) 0.35f else 0.72f)
            front = LinearGradient(0f, -ball, 0f, ball, ColorUtils.setAlphaComponent(top, 245), ColorUtils.setAlphaComponent(low, 245), Shader.TileMode.CLAMP)
            back = LinearGradient(0f, -ball, 0f, ball, ColorUtils.setAlphaComponent(top, 120), ColorUtils.setAlphaComponent(low, 120), Shader.TileMode.CLAMP)
        }
        val load = load(kw)
        val rough = rough()
        // Quickly off the bottom, then slower: a gentle drive is seen too
        val at = ball * (0.80f - 1.62f * sqrt(load)); val high = ball * (0.022f + 0.020f * load + 0.055f * rough)

        glow(c, 0f, 0f, radius * 1.14f, colour, (45 + 90 * load).toInt())
        v.fill.shader = empty; c.drawCircle(0f, 0f, ball, v.fill)
        c.save(); c.clipPath(glass)
        if (kw != null) {
            // Two surfaces going through each other
            v.fill.shader = back; c.drawPath(surface(ball, at - ball * 0.03f, high * 1.15f, 3.4f, 0.35f - surface), v.fill)
            v.fill.shader = front; val body = surface(ball, at, high, 4.4f, surface); c.drawPath(body, v.fill); v.fill.shader = null
            v.line.strokeWidth = radius * 0.012f; v.line.color = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(colour, Color.WHITE, 0.45f), 210); c.drawPath(body, v.line)
            // Bubbles stay below wave base without nested concave clipPath stencil on Mali HWUI
            bubbles(c, ball, at + high)
        }
        // The bubbles are faint: what is drawn next is not
        c.restore(); v.fill.shader = null; v.fill.color = OPAQUE

        // The glass: its edge, and the light on it
        val line = v.line
        line.strokeWidth = radius * 0.055f; line.color = ColorUtils.setAlphaComponent(colour, 60); c.drawCircle(0f, 0f, ball, line)
        line.strokeWidth = radius * 0.018f; line.color = ColorUtils.blendARGB(colour, if (light) colour else Color.WHITE, 0.25f); c.drawCircle(0f, 0f, ball, line)
        val x = ball * 0.87f; r.set(-x, -x, x, x)
        line.strokeWidth = radius * 0.03f; line.color = ColorUtils.setAlphaComponent(Color.WHITE, if (light) 170 else 75); c.drawArc(r, 208f, 40f, false, line); c.drawArc(r, 256f, 4f, false, line)
    }

    /** What is under a surface at [at], its waves [high], [bends] of them (in radians over half the ball), moved by [phase] turns. */
    private fun surface(ball: Float, at: Float, high: Float, bends: Float, phase: Float): Path = liquid.apply {
        rewind(); moveTo(-ball * 1.1f, ball * 1.1f)
        for (i in 0..POINTS) { val x = -1.1f + 2.2f * i / POINTS; lineTo(ball * x, at + high * sin(bends * x + 2 * PI.toFloat() * phase)) }
        lineTo(ball * 1.1f, ball * 1.1f); close()
    }

    /** Small ones, faint, from the bottom up to the surface. */
    private fun bubbles(c: Canvas, ball: Float, at: Float) {
        if (at > ball * 0.6f) return
        for (i in 0 until BUBBLES) {
            val up = (rise + i * 0.381966f) % 1f; val x = ball * (0.72f * sin(i * 2.4f) + 0.03f * sin(2 * PI.toFloat() * (up * 2 + i * 0.3f)))
            v.fill.color = ColorUtils.setAlphaComponent(Color.WHITE, (75 * sin(PI.toFloat() * up)).toInt())
            c.drawCircle(x, ball * 0.92f + (at - ball * 0.92f) * up, ball * (0.012f + 0.006f * (i % 3)), v.fill)
        }
    }

    private companion object {
        const val POINTS = 48
        const val BUBBLES = 11
    }
}
