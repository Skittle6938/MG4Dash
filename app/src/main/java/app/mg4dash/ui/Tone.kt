package app.mg4dash.ui

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A colour as the eye sees it (OKLCH): how light [l] (0 to 1), how strong [c] and its hue [h] in degrees. Made lighter or darker here
 * it stays the same colour, where white or black mixed in makes it pale or muddy. Pure: no view here.
 */
data class Tone(val l: Double, val c: Double, val h: Double) {

    /** The colour, as strong as a screen shows it when it cannot be stronger. */
    val colour: Int get() {
        if (l <= 0.0) return BLACK
        if (l >= 1.0) return WHITE
        rgb(l, c)?.let { return it }
        var most = 0.0; var over = c
        repeat(12) { val k = (most + over) / 2; if (rgb(l, k) != null) most = k else over = k }
        return rgb(l, most) ?: if (l > 0.5) WHITE else BLACK
    }

    /**
     * The same colour at another lightness. Darker, a pale one gets stronger, and yellow leans to its neighbours, orange or green:
     * dark yellow is brown or olive. An [ink], for words, gets nearer to grey instead.
     */
    fun at(light: Double, ink: Boolean = false): Tone {
        if (ink) return copy(l = light, c = c * 0.6)
        val down = ((l - light) / 0.2).coerceIn(0.0, 1.0)
        val lean = when (h) { in 45.0..104.0 -> (45 - h) * 0.8; in 104.0..150.0 -> (150 - h) * 0.45; else -> 0.0 }
        return Tone(light, if (c < STRONG) (c * (1 + 1.2 * down)).coerceAtMost(STRONG) else c, h + lean * down)
    }

    /** The colour [k] of the way to [other], the short way round the hues: never through grey. */
    fun to(other: Tone, k: Double): Tone = Tone(l + (other.l - l) * k, c + (other.c - c) * k, (h + ((other.h - h + 540) % 360 - 180) * k + 360) % 360)

    private fun rgb(l: Double, c: Double): Int? {
        val a = c * cos(h * PI / 180); val b = c * sin(h * PI / 180)
        val x = (l + 0.3963377774 * a + 0.2158037573 * b).pow(3); val y = (l - 0.1055613458 * a - 0.0638541728 * b).pow(3); val z = (l - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        val out = doubleArrayOf(4.0767416621 * x - 3.3077115913 * y + 0.2309699292 * z, -1.2684380046 * x + 2.6097574011 * y - 0.3413193965 * z, -0.0041960863 * x - 0.7034186147 * y + 1.7076147010 * z)
        if (out.any { it < -SLACK || it > 1 + SLACK }) return null
        return out.fold(0xFF) { all, v ->
            val on = v.coerceIn(0.0, 1.0)
            (all shl 8) or ((if (on <= 0.0031308) on * 12.92 else 1.055 * on.pow(1 / 2.4) - 0.055) * 255).roundToInt()
        }
    }

    companion object {
        /** As strong as a pale colour gets when it is made darker. */
        private const val STRONG = 0.15
        private const val SLACK = 0.0005
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val BLACK = 0xFF000000.toInt()

        fun of(colour: Int): Tone {
            fun lit(shift: Int) = ((colour shr shift and 255) / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
            val r = lit(16); val g = lit(8); val b = lit(0)
            val x = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b); val y = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b); val z = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
            val p = 1.9779984951 * x - 2.4285922050 * y + 0.4505937099 * z; val q = 0.0259040371 * x + 0.7827717662 * y - 0.8086757660 * z
            return Tone(0.2104542553 * x + 0.7936177850 * y - 0.0040720468 * z, hypot(p, q), (atan2(q, p) * 180 / PI + 360) % 360)
        }
    }
}
