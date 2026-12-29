package app.mg4dash.ui

/**
 * Background put under a downloaded station logo (logo collection, FM as DAB+) in the media card. The owner's rule
 * (14/12/2026), the same as Radio Dash's player (MG4Radio helper LogoBack.java, ported as it is):
 *  - a plate, that is a full logo with straight edges and one colour all around (a square, a rectangle): the colour of
 *    its edge, the logo extends in its own colour;
 *  - any other shape: the theme's background, unless at least half of the logo's edge points are lost on it (WCAG
 *    contrast under [LOST_RATIO]): then white or almost black, the one it loses least on.
 * Computed on the logo's ARGB points stored row by row (tested on the JVM, without Android).
 */
object LogoBack {
    /** White and almost black (the tiles' and the player's black) when the theme's background does not do. */
    const val WHITE = 0xFFFFFFFF.toInt()
    const val BLACK = 0xFF0B0E14.toInt()
    /** Alpha of a solid point (a plate's edges) and of a logo point (another shape's edge). */
    const val SOLID_ALPHA = 250
    const val EDGE_ALPHA = 128
    /** Under this alpha, a point of the very first row is only anti-aliasing left over: its colour is not judged. */
    const val FAINT_ALPHA = 32
    /** Gap allowed on each channel around a plate's edge colour. */
    const val TOLERANCE = 24
    /** At most this share (in %) of a plate's edge points off its colour. */
    const val OFF_SHARE = 2
    /** Contrast (WCAG ratio) under which an edge point is lost on the background. */
    const val LOST_RATIO = 2.0
    /** Points taken along one side. */
    private const val SAMPLES = 48

    /** What matters about a logo, computed once: plate colour (null when it is not one), edge points, and visible box. */
    class Shape(val plate: Int?, val edge: IntArray, val box: IntArray? = null)

    fun shape(px: IntArray, w: Int, h: Int): Shape {
        val box = box(px, w, h) ?: return Shape(null, IntArray(0), null)
        return Shape(plate(px, w, box), edge(px, w, box), box)
    }

    /** Published cover height: square for wide logos (> 4:3), otherwise own height. */
    fun coverHeight(w: Int, h: Int): Int = if (w * 3 > h * 4) w else h

    /** Blue tint applied to near-black border pixels so MG4Dash cover checks never strip/reject logos. */
    const val NOT_BLACK = 40

    fun asCover(px: IntArray, w: Int, h: Int) {
        val last = (h - 1) * w
        for (x in 0 until w) {
            px[x] = notBlack(px[x])
            px[last + x] = notBlack(px[last + x])
        }
        val centre = px[(h / 2) * w + w / 2]
        val pts = intArrayOf(w / 4, h / 4, 3 * w / 4, h / 4, w / 4, 3 * h / 4, 3 * w / 4, 3 * h / 4, w / 2, h / 4, w / 2, 3 * h / 4)
        var i = 0
        while (i < pts.size) {
            if (!closeColor(px[pts[i + 1] * w + pts[i]], centre)) return
            i += 2
        }
        val blue = centre and 0xFF
        px[(h / 4) * w + w / 4] = (centre and 0xFFFFFF00.toInt()) or (if (blue < 128) blue + 16 else blue - 16)
    }

    private fun notBlack(c: Int): Int =
        if (((c shr 16) and 0xFF) > 28 || ((c shr 8) and 0xFF) > 28 || (c and 0xFF) > 28) c else (c and 0xFFFFFF00.toInt()) or NOT_BLACK

    private fun closeColor(a: Int, b: Int): Boolean =
        kotlin.math.abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) <= 12 &&
            kotlin.math.abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) <= 12 &&
            kotlin.math.abs((a and 0xFF) - (b and 0xFF)) <= 12

    /** The logo's background on a theme whose background is [theme] (opaque). */
    fun backing(s: Shape, theme: Int): Int {
        s.plate?.let { return it }
        val n = s.edge.size
        if (n == 0 || lost(s.edge, theme) * 2 < n) return theme
        val white = lost(s.edge, WHITE); val black = lost(s.edge, BLACK)
        if (white != black) return if (white < black) WHITE else BLACK
        return if (meanRatio(s.edge, WHITE) >= meanRatio(s.edge, BLACK)) WHITE else BLACK
    }

    /** Box of the visible points (alpha > 0): {x0, y0, x1, y1}; null when there are none. */
    fun box(px: IntArray, w: Int, h: Int): IntArray? {
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (px[row + x] ushr 24 == 0) continue
                if (x < x0) x0 = x
                if (x > x1) x1 = x
                if (y < y0) y0 = y
                y1 = y
            }
        }
        return if (x1 < 0) null else intArrayOf(x0, y0, x1, y1)
    }

    /**
     * A plate's edge colour; null when the logo is not one. Points taken on three rings of the box: the very first row
     * (its colour only, unless almost see-through), the second one and the one d points in (d = 2 % of the short side,
     * at least 2), both solid. The first two rings stop d from the corners, the third goes to (d, d) from each corner:
     * a rounded corner of a radius over about 3.4 d is not straight.
     */
    fun plate(px: IntArray, w: Int, b: IntArray): Int? {
        val bw = b[2] - b[0] + 1; val bh = b[3] - b[1] + 1
        if (bw < 16 || bh < 16) return null
        val d = maxOf(2, Math.round(minOf(bw, bh) * 0.02f))
        val across = along(bw, d); val down = along(bh, d)
        val pts = IntArray(3 * 2 * (across.size + down.size))
        var n = 0
        for (inset in intArrayOf(0, 1, d)) {
            for (t in across) {
                n = keep(pts, n, px[(b[1] + inset) * w + b[0] + t], inset)
                n = keep(pts, n, px[(b[3] - inset) * w + b[0] + t], inset)
                if (n < 0) return null
            }
            for (t in down) {
                n = keep(pts, n, px[(b[1] + t) * w + b[0] + inset], inset)
                n = keep(pts, n, px[(b[1] + t) * w + b[2] - inset], inset)
                if (n < 0) return null
            }
        }
        if (n == 0) return null
        val r = median(pts, n, 16); val g = median(pts, n, 8); val bl = median(pts, n, 0)
        var off = 0
        for (i in 0 until n) {
            val c = pts[i]
            if (Math.abs(((c shr 16) and 0xFF) - r) > TOLERANCE || Math.abs(((c shr 8) and 0xFF) - g) > TOLERANCE
                || Math.abs((c and 0xFF) - bl) > TOLERANCE) off++
        }
        if (off * 100 > n * OFF_SHARE) return null
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }

    /**
     * A ring's point kept for the colour. Row 0: an almost see-through point is left out. Next rows: a point that is
     * not solid fails the plate (-1, which stays -1 afterwards).
     */
    private fun keep(pts: IntArray, n: Int, c: Int, inset: Int): Int {
        if (n < 0) return n
        val a = c ushr 24
        if (inset == 0) {
            if (a < FAINT_ALPHA) return n
        } else if (a < SOLID_ALPHA) return -1
        pts[n] = c
        return n + 1
    }

    /** Positions along a side of length [len]: from d to len - 1 - d, both ends included. */
    fun along(len: Int, d: Int): IntArray {
        val last = len - 1 - d
        if (last < d) return IntArray(0)
        val step = maxOf(1, len / SAMPLES)
        val out = IntArray((last - d) / step + 2)
        var k = 0
        var t = d
        while (t < last) { out[k++] = t; t += step }
        out[k++] = last
        return out.copyOf(k)
    }

    private fun median(pts: IntArray, n: Int, shift: Int): Int {
        val v = IntArray(n) { (pts[it] shr shift) and 0xFF }
        v.sort()
        return v[n / 2]
    }

    /** Edge points: the first and the last logo point (alpha >= [EDGE_ALPHA]) of each row and of each column. */
    fun edge(px: IntArray, w: Int, b: IntArray): IntArray {
        val bw = b[2] - b[0] + 1; val bh = b[3] - b[1] + 1
        val sy = maxOf(1, bh / SAMPLES); val sx = maxOf(1, bw / SAMPLES)
        val out = IntArray(2 * ((bh + sy - 1) / sy + (bw + sx - 1) / sx))
        var n = 0
        var y = b[1]
        while (y <= b[3]) {
            val row = y * w
            var first = -1; var last = -1
            for (x in b[0]..b[2]) if (px[row + x] ushr 24 >= EDGE_ALPHA) { first = x; break }
            if (first >= 0) {
                for (x in b[2] downTo first) if (px[row + x] ushr 24 >= EDGE_ALPHA) { last = x; break }
                out[n++] = px[row + first]; out[n++] = px[row + last]
            }
            y += sy
        }
        var x = b[0]
        while (x <= b[2]) {
            var first = -1; var last = -1
            for (yy in b[1]..b[3]) if (px[yy * w + x] ushr 24 >= EDGE_ALPHA) { first = yy; break }
            if (first >= 0) {
                for (yy in b[3] downTo first) if (px[yy * w + x] ushr 24 >= EDGE_ALPHA) { last = yy; break }
                out[n++] = px[first * w + x]; out[n++] = px[last * w + x]
            }
            x += sx
        }
        return out.copyOf(n)
    }

    /** Number of edge points lost on this background. */
    fun lost(edge: IntArray, bg: Int): Int = edge.count { ratio(it, bg) < LOST_RATIO }

    fun meanRatio(edge: IntArray, bg: Int): Double = if (edge.isEmpty()) 0.0 else edge.sumOf { ratio(it, bg) } / edge.size

    /** WCAG contrast ratio between two colours (alpha ignored), from 1 to 21. */
    fun ratio(a: Int, b: Int): Double {
        val la = luminance(a); val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /** WCAG relative luminance (linear sRGB). */
    fun luminance(c: Int): Double =
        0.2126 * linear((c shr 16) and 0xFF) + 0.7152 * linear((c shr 8) and 0xFF) + 0.0722 * linear(c and 0xFF)

    private fun linear(v: Int): Double {
        val s = v / 255.0
        return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
    }
}
