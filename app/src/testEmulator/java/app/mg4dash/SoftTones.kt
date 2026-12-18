package app.mg4dash

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The Soft style's "lit" tone: what is on shows as a full background, in the hue of the button colour chosen, dark enough
 * for its words and far enough from a button that is off. Nothing of Android here, so it is tested on any colour. The
 * ready-made ones (themes_soft.xml) come from i18n/soft_gen.py, whose arithmetic this repeats.
 */
object SoftTones {
    // Between 3:1 against an idle button and 4.5:1 for what is written on it, the dark look leaves only 0.1711 to 0.1732
    private const val AIM_DARK = 0.17215
    private const val AIM_LIGHT = 0.1810
    private const val SATURATION_DARK = 0.505
    private const val SATURATION_LIGHT = 0.59

    /** [color]'s lit tone: same hue, its saturation capped, the luminance the two contrasts ask for. */
    fun lit(color: Int, light: Boolean): Int {
        val aim = if (light) AIM_LIGHT else AIM_DARK
        val (h, s) = hueSaturation(color)
        val sat = min(s, if (light) SATURATION_LIGHT else SATURATION_DARK)
        var lo = 0.0; var hi = 1.0
        repeat(40) { val mid = (lo + hi) / 2; if (luminance(fromHsl(h, sat, mid)) < aim) lo = mid else hi = mid }
        return nearest(fromHsl(h, sat, (lo + hi) / 2), aim)
    }

    /** The colour within one step per channel whose luminance is the closest to [aim]. */
    private fun nearest(c: Int, aim: Double): Int {
        var best = c; var off = Double.MAX_VALUE
        for (dr in STEPS) for (dg in STEPS) for (db in STEPS) {
            val v = rgb((red(c) + dr).coerceIn(0, 255), (green(c) + dg).coerceIn(0, 255), (blue(c) + db).coerceIn(0, 255))
            val e = abs(luminance(v) - aim)
            if (e < off - 1e-9) { off = e; best = v }
        }
        return best
    }
    private val STEPS = intArrayOf(0, -1, 1)

    /** WCAG contrast of two opaque colours. */
    fun contrast(a: Int, b: Int): Double { val x = luminance(a); val y = luminance(b); return (max(x, y) + .05) / (min(x, y) + .05) }

    fun luminance(c: Int) = 0.2126 * linear(red(c)) + 0.7152 * linear(green(c)) + 0.0722 * linear(blue(c))

    private fun linear(v: Int): Double { val x = v / 255.0; return if (x <= 0.04045) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4) }
    private fun red(c: Int) = c shr 16 and 0xFF
    private fun green(c: Int) = c shr 8 and 0xFF
    private fun blue(c: Int) = c and 0xFF
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun hueSaturation(c: Int): Pair<Double, Double> {
        val r = red(c) / 255.0; val g = green(c) / 255.0; val b = blue(c) / 255.0
        val hi = maxOf(r, g, b); val lo = minOf(r, g, b); val d = hi - lo
        if (d == 0.0) return 0.0 to 0.0
        val h = when (hi) { r -> ((g - b) / d).mod(6.0); g -> (b - r) / d + 2; else -> (r - g) / d + 4 }
        return h * 60 to d / (1 - abs(hi + lo - 1))
    }

    private fun fromHsl(h: Double, s: Double, l: Double): Int {
        val c = (1 - abs(2 * l - 1)) * s
        val x = c * (1 - abs((h / 60).mod(2.0) - 1))
        val m = l - c / 2
        val (r, g, b) = when ((h / 60).toInt() % 6) {
            0 -> Triple(c, x, 0.0); 1 -> Triple(x, c, 0.0); 2 -> Triple(0.0, c, x)
            3 -> Triple(0.0, x, c); 4 -> Triple(x, 0.0, c); else -> Triple(c, 0.0, x)
        }
        fun ch(v: Double) = floor((v + m) * 255 + 0.5).toInt().coerceIn(0, 255)
        return rgb(ch(r), ch(g), ch(b))
    }
}
