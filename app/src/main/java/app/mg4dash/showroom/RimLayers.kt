package app.mg4dash.showroom

import android.graphics.Bitmap
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * An open rim's round picture split in three (owner 08/12 11:51: the caliper and the disc must not turn with the rim, and
 * its lip must show): the spokes alone, to turn; what lies behind them, still; the lip's colour, to draw it over them.
 *
 * The spokes are the rim's light grey (bright, nearly colourless), grown a little so that their dark sides go with them,
 * and the hub. Behind them, each ring of pixels at the same distance from the centre is filled across the spokes from
 * its pixels on either side, so the disc's grooves and the caliper's colour run on and no trace of a spoke stays. The
 * rim's own lip is left out of the spokes: it stays where it is, still, and a ring of its colour is drawn on its inner
 * edge, over the spokes' ends, so there is one lip only.
 */
internal object RimLayers {
    /** [lip]: where the rim's own lip starts, in the disc's radius: the spokes stop there and the ring is drawn from there. */
    class Layers(val spokes: Bitmap, val still: Bitmap, val ring: Int, val lip: Float)

    /** Light grey: the spokes' face. */
    private const val LIGHT = .55f
    private const val GREY = .25f
    /** The spokes grown by this much of the radius (their dark sides), the hub's radius, and the lip's inner edge. */
    private const val GROW = .045f
    private const val HUB = .14f
    /** Where the lip is looked for, and how much of a ring of pixels must be light grey to be it (none found: [INSIDE]). */
    private const val LIP_FROM = .85f
    private const val LIP_LIGHT = .3f
    private const val INSIDE = .97f
    /** The ring drawn over the lip's inner edge: this much of the radius, so it covers where the spokes meet the lip. */
    const val RING = .03f

    /** [skip]: pixels left out of the spokes (a logo turned on its own), kept as they are in the still layer. */
    fun split(disc: Bitmap, skip: BooleanArray? = null): Layers {
        val n = disc.width
        val r = n / 2f
        val px = IntArray(n * n).also { disc.getPixels(it, 0, n, 0, 0, n, n) }
        val rad = FloatArray(n * n)
        val ang = FloatArray(n * n)
        for (y in 0 until n) for (x in 0 until n) {
            val dx = x + .5f - r; val dy = y + .5f - r
            rad[y * n + x] = hypot(dx, dy) / r
            ang[y * n + x] = atan2(dy, dx)
        }
        // The light grey (the spokes' face, the lip)
        val light = BooleanArray(n * n)
        for (i in px.indices) {
            val p = px[i]
            val cr = p shr 16 and 255; val cg = p shr 8 and 255; val cb = p and 255
            val hi = max(cr, max(cg, cb)); val lo = min(cr, min(cg, cb))
            light[i] = hi / 255f > LIGHT && (hi - lo).toFloat() / hi < GREY
        }
        // The lip: the first ring of pixels out from LIP_FROM that is mostly light grey
        val bins = r.toInt() + 2
        val all = IntArray(bins); val lit = IntArray(bins)
        for (i in px.indices) { val b = (rad[i] * r).toInt(); if (b < bins) { all[b]++; if (light[i]) lit[b]++ } }
        var lip = INSIDE
        for (b in (LIP_FROM * r).toInt() until bins) if (all[b] > 0 && lit[b] >= all[b] * LIP_LIGHT) { lip = b / r; break }
        lip = lip.coerceAtMost(INSIDE + .02f)
        // The ring's colour: the lip's own light grey, where the ring is drawn
        var sr = 0L; var sg = 0L; var sb = 0L; var count = 0
        for (i in px.indices) if (light[i] && rad[i] >= lip && rad[i] < lip + RING) { val p = px[i]; sr += p shr 16 and 255; sg += p shr 8 and 255; sb += p and 255; count++ }
        for (i in light.indices) if (rad[i] >= lip) light[i] = false
        // Grown by a round brush, the hub added, nothing beyond the lip's inner edge
        val k = max(1, (GROW * r).roundToInt())
        val mask = BooleanArray(n * n)
        for (y in 0 until n) for (x in 0 until n) {
            if (!light[y * n + x]) continue
            for (dy in -k..k) {
                val yy = y + dy; if (yy !in 0 until n) continue
                for (dx in -k..k) {
                    val xx = x + dx; if (xx !in 0 until n || dx * dx + dy * dy > k * k) continue
                    mask[yy * n + xx] = true
                }
            }
        }
        for (i in mask.indices) { if (rad[i] < HUB) mask[i] = true; if (rad[i] >= lip) mask[i] = false }
        if (skip != null) for (i in mask.indices) if (skip[i]) mask[i] = false

        // Behind the spokes: each ring filled across them, round the circle, from its pixels on either side
        val still = px.copyOf()
        val rings = Array(r.toInt() + 2) { ArrayList<Int>() }
        for (i in px.indices) { val ri = (rad[i] * r).toInt(); if (ri < rings.size) rings[ri] += i }
        for (ring in rings) {
            if (ring.isEmpty()) continue
            val sorted = ring.sortedBy { ang[it] }
            val known = sorted.filter { !mask[it] }
            if (known.size < 3) continue
            var j = 0
            for (i in sorted) {
                if (!mask[i]) continue
                val a = ang[i]
                // The known pixels before and after a, round the circle
                while (j < known.size && ang[known[j]] < a) j++
                val after = if (j < known.size) known[j] else known[0]
                val before = if (j > 0) known[j - 1] else known[known.size - 1]
                var span = ang[after] - ang[before]; if (span <= 0f) span += (2 * Math.PI).toFloat()
                var into = a - ang[before]; if (into < 0f) into += (2 * Math.PI).toFloat()
                still[i] = mix(px[before], px[after], (into / span).coerceIn(0f, 1f))
            }
        }

        // The spokes: the picture seen only through the mask, its edge softened (a small blur of the mask)
        val spokes = IntArray(n * n)
        for (y in 0 until n) for (x in 0 until n) {
            var s = 0; var w = 0
            for (dy in -1..1) for (dx in -1..1) {
                val yy = y + dy; val xx = x + dx
                val wt = (2 - Math.abs(dx)) * (2 - Math.abs(dy))
                w += wt
                if (yy in 0 until n && xx in 0 until n && mask[yy * n + xx]) s += wt
            }
            val i = y * n + x
            val a = (px[i] ushr 24) * s / w
            spokes[i] = (a shl 24) or (px[i] and 0xFFFFFF)
        }
        val ring = if (count == 0) 0xFFB4B4B4.toInt() else {
            fun c(v: Long) = (v / count).toInt().coerceIn(0, 255)
            (0xFF shl 24) or (c(sr) shl 16) or (c(sg) shl 8) or c(sb)
        }
        return Layers(
            Bitmap.createBitmap(spokes, n, n, Bitmap.Config.ARGB_8888),
            Bitmap.createBitmap(still, n, n, Bitmap.Config.ARGB_8888),
            ring, lip,
        )
    }

    /** [b] made round: nothing beyond its circle, one pixel of soft edge (it is drawn as it is, no clip). */
    fun round(b: Bitmap): Bitmap {
        val n = b.width; val r = n / 2f
        val px = IntArray(n * n).also { b.getPixels(it, 0, n, 0, 0, n, n) }
        for (y in 0 until n) for (x in 0 until n) {
            val i = y * n + x
            val k = (r - hypot(x + .5f - r, y + .5f - r) + .5f).coerceIn(0f, 1f)
            if (k < 1f) px[i] = (((px[i] ushr 24) * k).roundToInt() shl 24) or (px[i] and 0xFFFFFF)
        }
        return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
    }

    private fun mix(p: Int, q: Int, t: Float): Int {
        fun ch(s: Int) = (((p shr s) and 255) * (1 - t) + ((q shr s) and 255) * t).roundToInt()
        return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
