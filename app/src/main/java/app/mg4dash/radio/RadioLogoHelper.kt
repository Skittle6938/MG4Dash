package app.mg4dash.radio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Logo analysis, station name formatting, and DAB signal bars ported from MG4Radio's
 * LogoBack / Pixels / Names / SignalBars so the integrated Radio page matches Radio Dash visually.
 */
internal object RadioLogoHelper {

    const val CARD_DARK = 0xFF0B0E14.toInt()
    const val CARD_LIGHT = 0xFFFFFFFF.toInt()
    private const val SOLID_ALPHA = 250
    private const val EDGE_ALPHA = 128
    private const val FAINT_ALPHA = 32
    private const val TOLERANCE = 24
    private const val OFF_SHARE = 2
    private const val LOST_RATIO = 2.0
    private const val SAMPLES = 48
    private const val LIGHT_POINT = 200
    private const val DARK_POINT = 60
    private const val CLEAR_SHARE = 10
    private const val LOST_SHARE = 150

    class Shape(val plate: Int?, val edge: IntArray, val box: IntArray?)

    private val shapes = WeakHashMap<Bitmap, Shape>()
    private val shadesOf = WeakHashMap<Bitmap, IntArray>()
    private val vivids = WeakHashMap<Bitmap, Int>()
    private const val NO_VIVID = 0

    fun shapeOf(logo: Bitmap): Shape {
        synchronized(shapes) { shapes[logo]?.let { return it } }
        val w = logo.width; val h = logo.height
        val px = IntArray(w * h)
        logo.getPixels(px, 0, w, 0, 0, w, h)
        val core = app.mg4dash.ui.LogoBack.shape(px, w, h)
        val s = Shape(core.plate, core.edge, core.box)
        synchronized(shapes) { shapes[logo] = s }
        return s
    }

    fun backing(s: Shape, theme: Int): Int =
        app.mg4dash.ui.LogoBack.backing(app.mg4dash.ui.LogoBack.Shape(s.plate, s.edge, s.box), theme)

    fun tileBacking(logo: Bitmap, lightTheme: Boolean): Int {
        val s = shades(logo)
        val lightShare = s[0]; val darkShare = s[1]; val filled = s[2] == 1
        if (filled) return if (lightTheme) CARD_LIGHT else CARD_DARK
        return if (lightTheme) {
            if (lightShare >= LOST_SHARE && lightShare >= darkShare) CARD_DARK else CARD_LIGHT
        } else {
            if (darkShare >= LOST_SHARE && darkShare > lightShare) CARD_LIGHT else CARD_DARK
        }
    }

    fun vividColor(b: Bitmap): Int? {
        synchronized(vivids) {
            vivids[b]?.let { return if (it == NO_VIVID) null else it }
        }
        val bw = b.width; val bh = b.height
        val w = FloatArray(12); val hsv = FloatArray(3)
        val sum = Array(12) { FloatArray(3) }
        val step = max(1, bw / 80)
        val row = IntArray(bw)
        var y = 0
        while (y < bh) {
            b.getPixels(row, 0, bw, 0, y, bw, 1)
            var x = 0
            while (x < bw) {
                Color.colorToHSV(row[x], hsv)
                if (hsv[1] >= 0.35f && hsv[2] >= 0.45f) {
                    val k = (hsv[0] / 30f).toInt() % 12
                    val wt = hsv[1] * hsv[2]
                    w[k] += wt; sum[k][0] += hsv[0] * wt; sum[k][1] += hsv[1] * wt; sum[k][2] += hsv[2] * wt
                }
                x += step
            }
            y += step
        }
        var best = 0
        for (k in 1 until 12) if (w[k] > w[best]) best = k
        val out = if (w[best] == 0f) null
        else Color.HSVToColor(floatArrayOf(sum[best][0] / w[best], max(0.65f, sum[best][1] / w[best]), max(0.85f, sum[best][2] / w[best])))
        synchronized(vivids) { vivids[b] = out ?: NO_VIVID }
        return out
    }

    private const val SIDE_BAR_TOLERANCE = 12

    /**
     * Crops uniform pillarbox side bars from wide DAB+ slideshow images (e.g. 320x240 with a centered
     * square album cover) to match standalone MG4Radio's `DabTunerCallback.onDabSlideShowChanged`
     * behaviour, keeping full native resolution. Real widescreen photos/banners are left untouched.
     */
    fun cropUniformSideBars(b: Bitmap): Bitmap {
        val w = b.width
        val h = b.height
        if (w <= h || h < 16) return b
        val margin = (w - h) / 2
        if (margin <= 0) return b
        val leftMid = margin / 2
        val rightMid = (w - 1) - leftMid
        val y1 = h / 4
        val y2 = h / 2
        val y3 = (h * 3) / 4
        val ref = b.getPixel(0, y2)
        val samples = intArrayOf(
            b.getPixel(0, y1),
            b.getPixel(0, y3),
            b.getPixel(leftMid, y1),
            b.getPixel(leftMid, y2),
            b.getPixel(leftMid, y3),
            b.getPixel(w - 1, y1),
            b.getPixel(w - 1, y2),
            b.getPixel(w - 1, y3),
            b.getPixel(rightMid, y1),
            b.getPixel(rightMid, y2),
            b.getPixel(rightMid, y3),
        )
        for (c in samples) {
            if (!closeColor(c, ref, SIDE_BAR_TOLERANCE)) return b
        }
        return Bitmap.createBitmap(b, margin, 0, h, h)
    }

    private fun closeColor(a: Int, b: Int, tol: Int): Boolean =
        abs(Color.alpha(a) - Color.alpha(b)) <= tol &&
            abs(Color.red(a) - Color.red(b)) <= tol &&
            abs(Color.green(a) - Color.green(b)) <= tol &&
            abs(Color.blue(a) - Color.blue(b)) <= tol

    fun cropBars(b: Bitmap, frameW: Int, frameH: Int): Bitmap {
        val h = b.height; val w = b.width
        if (h < 20 || w < 20) return b
        val maxCut = h * 35 / 100
        var top = 0; var bottom = 0
        val row = IntArray(w)
        while (top < maxCut && darkRow(b, top, row, w)) top++
        while (bottom < maxCut && darkRow(b, h - 1 - bottom, row, w)) bottom++
        if (top + bottom < h / 20) return b
        val minH = ((w.toLong() * frameH + frameW - 1) / frameW).toInt()
        val newH = max(h - top - bottom, minH)
        if (newH >= h) return b
        val cut = h - newH
        val cutTop = min(top, (cut * top / (top + bottom).toFloat()).roundToInt())
        return Bitmap.createBitmap(b, 0, cutTop, w, newH)
    }

    fun ratio(a: Int, b: Int): Double = app.mg4dash.ui.LogoBack.ratio(a, b)

    fun glyphOn(color: Int): Int = if (ratio(0xFFFFFFFF.toInt(), color) >= 3.0) 0xFFFFFFFF.toInt() else 0xFF1A1A1A.toInt()

    private fun shades(logo: Bitmap): IntArray {
        synchronized(shadesOf) { shadesOf[logo]?.let { return it } }
        val w = logo.width; val h = logo.height
        val step = max(1, max(w, h) / 40)
        val cols = (w + step - 1) / step; val rows = (h + step - 1) / step
        val px = IntArray(w * h)
        logo.getPixels(px, 0, w, 0, 0, w, h)
        var n = 0; var light = 0; var dark = 0
        var x0 = Int.MAX_VALUE; var x1 = -1; var y0 = Int.MAX_VALUE; var y1 = -1
        var sum = 0L
        var r = 0
        var y = 0
        while (y < h) {
            val rowOff = y * w
            var c = 0
            var x = 0
            while (x < w) {
                val pxColor = px[rowOff + x]
                if ((pxColor ushr 24) >= 128) {
                    val l = (((pxColor shr 16) and 0xFF) * 30 + ((pxColor shr 8) and 0xFF) * 59 + (pxColor and 0xFF) * 11) / 100
                    n++; sum += l
                    if (l >= LIGHT_POINT) light++ else if (l < DARK_POINT) dark++
                    if (c < x0) x0 = c; if (c > x1) x1 = c
                    if (r < y0) y0 = r; if (r > y1) y1 = r
                }
                x += step; c++
            }
            y += step; r++
        }
        val out = if (n == 0) intArrayOf(0, 0, 0, -1)
        else {
            val box = (x1 - x0 + 1) * (y1 - y0 + 1)
            intArrayOf(light * 1000 / n, dark * 1000 / n, if ((box - n) * 100 < box * CLEAR_SHARE) 1 else 0, (sum / n).toInt())
        }
        synchronized(shadesOf) { shadesOf[logo] = out }
        return out
    }

    private fun darkRow(b: Bitmap, y: Int, row: IntArray, w: Int): Boolean {
        b.getPixels(row, 0, w, 0, y, w, 1)
        val step = max(1, w / 60)
        var n = 0; var bright = 0
        var x = 0
        while (x < w) {
            val c = row[x]; n++
            if (((c shr 16) and 0xFF) > 28 || ((c shr 8) and 0xFF) > 28 || (c and 0xFF) > 28) bright++
            x += step
        }
        return bright * 20 <= n
    }

    private fun findBox(px: IntArray, w: Int, h: Int): IntArray? {
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if ((px[row + x] ushr 24) == 0) continue
                if (x < x0) x0 = x
                if (x > x1) x1 = x
                if (y < y0) y0 = y
                y1 = y
            }
        }
        return if (x1 < 0) null else intArrayOf(x0, y0, x1, y1)
    }

    private fun findPlate(px: IntArray, w: Int, b: IntArray): Int? {
        val bw = b[2] - b[0] + 1; val bh = b[3] - b[1] + 1
        if (bw < 16 || bh < 16) return null
        val d = max(2, (min(bw, bh) * 0.02f).roundToInt())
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
            if (abs(((c shr 16) and 0xFF) - r) > TOLERANCE || abs(((c shr 8) and 0xFF) - g) > TOLERANCE || abs((c and 0xFF) - bl) > TOLERANCE) off++
        }
        return if (off * 100 > n * OFF_SHARE) null else (0xFF000000.toInt() or (r shl 16) or (g shl 8) or bl)
    }

    private fun keep(pts: IntArray, n: Int, c: Int, inset: Int): Int {
        if (n < 0) return n
        val a = c ushr 24
        if (inset == 0) { if (a < FAINT_ALPHA) return n }
        else if (a < SOLID_ALPHA) return -1
        pts[n] = c
        return n + 1
    }

    private fun along(len: Int, d: Int): IntArray {
        val last = len - 1 - d
        if (last < d) return IntArray(0)
        val step = max(1, len / SAMPLES)
        val out = IntArray((last - d) / step + 2)
        var k = 0; var t = d
        while (t < last) { out[k++] = t; t += step }
        out[k++] = last
        return out.copyOf(k)
    }

    private fun median(pts: IntArray, n: Int, shift: Int): Int {
        val v = IntArray(n) { (pts[it] shr shift) and 0xFF }
        v.sort()
        return v[n / 2]
    }

    private fun findEdge(px: IntArray, w: Int, b: IntArray): IntArray {
        val bw = b[2] - b[0] + 1; val bh = b[3] - b[1] + 1
        val sy = max(1, bh / SAMPLES); val sx = max(1, bw / SAMPLES)
        val out = IntArray(2 * ((bh + sy - 1) / sy + (bw + sx - 1) / sx))
        var n = 0
        var y = b[1]
        while (y <= b[3]) {
            val row = y * w; var first = -1; var last = -1
            for (x in b[0]..b[2]) if ((px[row + x] ushr 24) >= EDGE_ALPHA) { first = x; break }
            if (first >= 0) {
                for (x in b[2] downTo first) if ((px[row + x] ushr 24) >= EDGE_ALPHA) { last = x; break }
                out[n++] = px[row + first]; out[n++] = px[row + last]
            }
            y += sy
        }
        var x = b[0]
        while (x <= b[2]) {
            var first = -1; var last = -1
            for (yy in b[1]..b[3]) if ((px[yy * w + x] ushr 24) >= EDGE_ALPHA) { first = yy; break }
            if (first >= 0) {
                for (yy in b[3] downTo first) if ((px[yy * w + x] ushr 24) >= EDGE_ALPHA) { last = yy; break }
                out[n++] = px[first * w + x]; out[n++] = px[last * w + x]
            }
            x += sx
        }
        return out.copyOf(n)
    }

    private fun lost(edge: IntArray, bg: Int): Int {
        var n = 0; for (c in edge) if (ratio(c, bg) < LOST_RATIO) n++; return n
    }

    private fun meanRatio(edge: IntArray, bg: Int): Double {
        if (edge.isEmpty()) return 0.0
        var s = 0.0; for (c in edge) s += ratio(c, bg); return s / edge.size
    }

    private fun luminance(c: Int): Double =
        0.2126 * linear((c shr 16) and 0xFF) + 0.7152 * linear((c shr 8) and 0xFF) + 0.0722 * linear(c and 0xFF)

    private fun linear(v: Int): Double {
        val s = v / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    // ── Station names & frequencies ──────────────────────────────────────────

    private val WHOLE = mapOf(
        "CHERIE FM" to "Chérie FM", "CHERIEFM" to "Chérie FM",
        "FRANCEINFO" to "France Info", "FRANCEINTER" to "France Inter",
        "FUNRADIO" to "Fun Radio", "SUDRADIO" to "Sud Radio",
        "EUROPE1" to "Europe 1", "EUROPE2" to "Europe 2",
        "RIRE ET CHANSONS" to "Rire & Chansons",
    )

    private val WORDS = mapOf(
        "FUN" to "Fun", "HIT" to "Hit", "SUD" to "Sud", "TOP" to "Top", "BIG" to "Big", "HOT" to "Hot",
        "POP" to "Pop", "MIX" to "Mix", "ONE" to "One", "MAX" to "Max", "THE" to "The", "NEW" to "New",
        "OLD" to "Old", "LES" to "Les", "LE" to "Le", "LA" to "La", "DE" to "de", "DU" to "du",
        "DES" to "des", "ET" to "et", "AND" to "and", "OF" to "of", "UND" to "und",
        "CHERIE" to "Chérie", "GENERATIONS" to "Générations", "GENERATION" to "Génération",
        "MEDITERRANEE" to "Méditerranée",
    )

    fun pretty(name: String?): String {
        if (name.isNullOrBlank()) return ""
        val n = name.trim()
        var upper = false
        for (c in n) {
            if (c.isLowerCase() || (c.code > 0xFF && c.isLetter())) return n
            if (c.isUpperCase()) upper = true
        }
        if (!upper) return n
        WHOLE[n]?.let { return it }
        val out = StringBuilder(n.length + 2)
        var i = 0
        while (i < n.length) {
            var j = i
            while (j < n.length && n[j].isLetter()) j++
            if (j > i) out.append(word(n.substring(i, j), out.isEmpty()))
            else out.append(n[j++])
            i = j
        }
        return out.toString()
    }

    private fun word(w: String, first: Boolean): String {
        WORDS[w]?.let { known ->
            return if (first) known[0].uppercaseChar() + known.substring(1) else known
        }
        if (w.length <= 3) return w
        if (w.length > 5 && w.endsWith("FM")) return word(w.substring(0, w.length - 2), first) + "FM"
        val hasVowel = w.any { "AEIOUYÀÂÄÉÈÊËÎÏÔÖÙÛÜÅØÆÁÍÓÚÃÕ".indexOf(it) >= 0 }
        return if (hasVowel) w[0] + w.substring(1).lowercase(Locale.ROOT) else w
    }

    private val NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{N}]+")

    fun initials(name: String?): String {
        if (name.isNullOrBlank()) return ""
        val out = StringBuilder()
        var words = 0
        for (w in name.trim().split(NON_ALNUM_REGEX)) {
            if (w.isEmpty()) continue
            if (words == 0 && w.length <= 4 && w == w.uppercase(Locale.ROOT)) return w
            out.appendCodePoint(Character.toUpperCase(w.codePointAt(0)))
            if (++words == 2) break
        }
        return out.toString()
    }

    fun frequency(khz: Int, am: Boolean): String =
        if (am) khz.toString() else String.format(Locale.US, if (khz % 100 == 0) "%.1f" else "%.2f", khz / 1000.0)

    fun unit(am: Boolean): String = if (am) "kHz" else "MHz"

    /** 4-bar DAB signal strength drawable (matching SignalBars.java). */
    class SignalBarsDrawable : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var lit = 0; private var onColor = 0; private var offColor = 0; private var curAlpha = 255

        fun set(lit: Int, on: Int, off: Int): Boolean {
            if (lit == this.lit && on == onColor && off == offColor) return false
            this.lit = lit; onColor = on; offColor = off
            invalidateSelf()
            return true
        }

        override fun draw(c: Canvas) {
            val b = bounds
            val w = b.width().toFloat(); val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val bar = w * 9f / 42f; val gap = w * 2f / 42f; val r = w * 3f / 42f
            for (i in 0 until 4) {
                val top = b.bottom - h * (12 + 8 * i) / 36f
                val left = b.left + i * (bar + gap)
                paint.color = if (i < lit) onColor else offColor
                if (curAlpha != 255) paint.alpha = paint.alpha * curAlpha / 255
                c.drawRoundRect(left, top, left + bar, b.bottom.toFloat(), r, r, paint)
            }
        }

        override fun setAlpha(alpha: Int) { if (curAlpha != alpha) { curAlpha = alpha; invalidateSelf() } }
        override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
