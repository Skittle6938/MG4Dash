package app.mg4dash.showroom

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Prepare the moving wheel faces and the layers that stay fixed on the car. */
internal object RimLayers {
    class Layers(val spokes: Bitmap, val still: Bitmap)

    /** The brightest threshold for the silver spoke faces, adjusted for shade under the wheel arch. */
    private const val LIGHT = .55f
    private const val GREY = .25f
    /** The spokes' dark sides and the hub, in fractions of the rim radius. */
    private const val GROW = .045f
    // Sample the brake beyond the dark sidewalls and shadows cast by the parked spokes.
    private const val BRAKE_CLEARANCE = .13f
    private const val HUB = .14f

    /** [rimRadius] measures the fitted face inside the padded bitmap. [skip] marks the separately drawn badge. */
    fun split(disc: Bitmap, rimRadius: Float, view: PaintShop.View, skip: BooleanArray? = null): Layers {
        val n = disc.width
        val r = n / 2f
        val px = IntArray(n * n).also { disc.getPixels(it, 0, n, 0, 0, n, n) }
        val rad = FloatArray(n * n)
        val ang = FloatArray(n * n)
        for (y in 0 until n) for (x in 0 until n) {
            val dx = x + .5f - r; val dy = y + .5f - r
            rad[y * n + x] = hypot(dx, dy)
            ang[y * n + x] = atan2(dy, dx)
        }
        val spokeThreshold = spokeThreshold(px, rad, rimRadius)
        val light = BooleanArray(px.size) { i ->
            val p = px[i]
            val hi = max(Color.red(p), max(Color.green(p), Color.blue(p)))
            val lo = min(Color.red(p), min(Color.green(p), Color.blue(p)))
            rad[i] < r && hi > spokeThreshold && hi - lo < GREY * hi
        }
        val caliper = BooleanArray(px.size) { isCaliper(px[it]) }
        val mask = grow(light, n, max(1, (GROW * rimRadius).roundToInt()))
        val covered = grow(light, n, max(1, (BRAKE_CLEARANCE * rimRadius).roundToInt()))
        for (i in mask.indices) {
            if (rad[i] < HUB * rimRadius) { mask[i] = true; covered[i] = true }
            if (rad[i] >= r || caliper[i]) {
                mask[i] = false
                covered[i] = false
            }
            if (skip?.get(i) == true) { mask[i] = false; covered[i] = true }
        }

        // Behind the spokes: each ring filled across them, round the circle, from its pixels on either side
        val still = px.copyOf()
        val rings = Array(r.toInt() + 2) { ArrayList<Int>() }
        for (i in px.indices) { val ri = rad[i].toInt(); if (ri < rings.size) rings[ri] += i }
        for (ring in rings) {
            if (ring.isEmpty()) continue
            val sorted = ring.sortedBy { ang[it] }
            val known = sorted.filter { !covered[it] && !caliper[it] }
            if (known.size < 3) {
                // Behind the hub the brake is completely hidden. Sampling a spoke or the badge leaves a fixed star.
                val shadow = px[ring.minBy { Color.green(px[it]) }]
                for (i in ring) if (covered[i]) still[i] = shadow
                continue
            }
            var j = 0
            for (i in sorted) {
                if (!covered[i]) continue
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
        // The tall caliper is visible on both sides of a passing spoke. Join those exposed edges in its own colour.
        // Using it as a sample for an entire circular groove would paint an orange streak around the rotor.
        for (x in 0 until n) {
            var previous = -1
            for (y in 0 until n) {
                val i = y * n + x
                if (!caliper[i]) continue
                if (previous >= 0) for (yy in previous + 1 until y) {
                    val j = yy * n + x
                    if (covered[j]) still[j] = mix(px[previous * n + x], px[i], (yy - previous).toFloat() / (y - previous))
                }
                previous = y
            }
        }

        val profile = view == PaintShop.View.SIDE
        if (profile) restoreProfileBrake(still, px, rad, n, rimRadius)

        // A dark edge in front of the reconstructed brake belongs to the moving spoke too.
        for (i in mask.indices) {
            if (covered[i] && skip?.get(i) != true && Color.green(still[i]) - Color.green(px[i]) > 18) mask[i] = true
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
            if (skip?.get(i) == true) continue
            if (!caliper[i]) {
                var coverage = s.toFloat() / w
                if (profile && isCaliper(still[i])) {
                    // A silver or black spoke hides the orange behind it. Recover its opacity from the remaining
                    // orange tint so its edge also looks like metal as it passes over the grey rotor.
                    val tint = (Color.red(px[i]) - Color.blue(px[i])).toFloat()
                    val enamel = Color.red(still[i]) - Color.blue(still[i])
                    coverage = max(coverage, 1f - (tint / enamel).coerceIn(0f, 1f))
                }
                spokes[i] = foreground(px[i], still[i], coverage)
            } else if (profile && isCaliper(still[i])) {
                // Only the shadow of a passing spoke moves across the orange enamel.
                val shade = (1f - Color.red(px[i]).toFloat() / Color.red(still[i])).coerceAtLeast(0f)
                spokes[i] = Color.argb((Color.alpha(px[i]) * shade).roundToInt(), 0, 0, 0)
            }
        }
        return Layers(
            Bitmap.createBitmap(spokes, n, n, Bitmap.Config.ARGB_8888),
            Bitmap.createBitmap(still, n, n, Bitmap.Config.ARGB_8888),
        )
    }

    private val upperOpening = (-12..12 step 3).map { degrees ->
        val angle = Math.toRadians(degrees.toDouble())
        sin(angle).toFloat() to cos(angle).toFloat()
    }

    /** Sample the exposed metal and the dark wheel well through the opening at twelve o'clock. */
    private fun profileGrooves(cx: Float, cy: Float, radius: Float, pixel: (Int, Int) -> Int): IntArray =
        IntArray(radius.toInt() + 2) { ring ->
            val samples = upperOpening.map { (dx, dy) ->
                pixel((cx + (ring + .5f) * dx).toInt(), (cy - (ring + .5f) * dy).toInt())
            }.sortedBy { Color.green(it) }
            samples[samples.size / 2]
        }

    private fun grooveAt(grooves: IntArray, distance: Float): Int {
        val pos = (distance - .5f).coerceAtLeast(0f)
        val ring = pos.toInt()
        return mix(grooves[ring], grooves[ring + 1], pos - ring)
    }

    /** Remove the orange tab outside the caliper silhouette in the parked profile artwork.
     * The opposite end gives the outline. Silver and black pixels of the actual alloy are kept. */
    fun trimProfileCaliper(car: Bitmap, cx: Float, cy: Float, radius: Float, side: Int) {
        val reach = .89f * radius
        val grooves = profileGrooves(cx, cy, reach) { x, y ->
            car.getPixel(x.coerceIn(0, car.width - 1), y.coerceIn(0, car.height - 1))
        }
        val near = cx + side * .24f * radius
        val far = cx + side * .85f * radius
        val firstX = minOf(near, far).toInt().coerceAtLeast(0)
        val lastX = maxOf(near, far).toInt().coerceAtMost(car.width - 1)
        val firstY = (cy + .32f * radius).toInt().coerceAtLeast(0)
        val lastY = (cy + .74f * radius).toInt().coerceAtMost(car.height - 1)
        for (y in firstY..lastY) {
            val upper = (2 * cy - 1 - y).roundToInt().coerceIn(0, car.height - 1)
            for (x in firstX..lastX) {
                if (!isCaliper(car.getPixel(x, y)) || isCaliper(car.getPixel(x, upper))) continue
                val distance = hypot(x + .5f - cx, y + .5f - cy)
                if (distance < reach) car.setPixel(x, y, grooveAt(grooves, distance))
            }
        }
    }

    /** The upper half of the side-on caliper is exposed, while a parked spoke hides its lower face. */
    private fun restoreProfileBrake(still: IntArray, source: IntArray, radii: FloatArray, n: Int, rimRadius: Float) {
        val centre = n / 2f
        val caliper = BooleanArray(still.size) { i ->
            abs(i % n + .5f - centre) > .26f * rimRadius &&
                abs(i / n + .5f - centre) < .78f * rimRadius && isCaliper(still[i])
        }
        val nearCaliper = grow(caliper, n, max(1, (.02f * rimRadius).roundToInt()))
        val grooves = profileGrooves(centre, centre, .85f * rimRadius) { x, y ->
            source[y.coerceIn(0, n - 1) * n + x.coerceIn(0, n - 1)]
        }
        // Keep the original subtle variations in the metal. Replace outlying spoke shadows and bright tabs
        // with metal (or the dark opening beyond it) sampled at the same distance from the axle.
        val rotor = (.27f * rimRadius)..(.85f * rimRadius)
        for (i in still.indices) {
            if (nearCaliper[i] || radii[i] !in rotor) continue
            val ref = grooveAt(grooves, radii[i])
            val old = still[i]
            val delta = maxOf(abs(Color.red(old) - Color.red(ref)), abs(Color.green(old) - Color.green(ref)),
                abs(Color.blue(old) - Color.blue(ref)))
            val surface = when {
                old != source[i] || delta >= 30 -> ref
                delta <= 12 -> old
                else -> mix(old, ref, (delta - 12) / 18f)
            }
            // Transparent gaps would reveal the parked wheel already drawn beneath the animation.
            still[i] = surface or (0xFF shl 24)
        }
        for (y in n / 2 until n) {
            for (x in 0 until n) {
                val i = y * n + x
                val upper = (n - 1 - y) * n + x
                if (nearCaliper[i] || nearCaliper[upper]) still[i] = still[upper]
            }
        }
    }

    /** Recover the edge colour before it was blended onto the brake, so it can pass over a different background. */
    private fun foreground(pixel: Int, background: Int, coverage: Float): Int {
        fun opacity(s: Int, b: Int): Float = when {
            s < b -> (b - s).toFloat() / b
            s > b -> (s - b).toFloat() / (255 - b)
            else -> 0f
        }
        val sr = Color.red(pixel); val sg = Color.green(pixel); val sb = Color.blue(pixel)
        val br = Color.red(background); val bg = Color.green(background); val bb = Color.blue(background)
        val a = max(coverage, maxOf(opacity(sr, br), opacity(sg, bg), opacity(sb, bb)))
        if (a == 0f) return 0
        fun channel(s: Int, b: Int) = (b + (s - b) / a).roundToInt().coerceIn(0, 255)
        return Color.argb((Color.alpha(pixel) * a).roundToInt(), channel(sr, br), channel(sg, bg), channel(sb, bb))
    }

    private fun grow(seeds: BooleanArray, n: Int, radius: Int): BooleanArray {
        val out = BooleanArray(seeds.size)
        val spans = IntArray(2 * radius + 1) { row ->
            val dy = row - radius
            kotlin.math.sqrt((radius * radius - dy * dy).toDouble()).toInt()
        }
        for (y in 0 until n) for (x in 0 until n) {
            if (!seeds[y * n + x]) continue
            for (row in spans.indices) {
                val yy = y + row - radius
                if (yy !in 0 until n) continue
                val from = yy * n + max(0, x - spans[row])
                val until = yy * n + min(n, x + spans[row] + 1)
                out.fill(true, from, until)
            }
        }
        return out
    }

    /** A bright reference on this wheel, excluding the hub, the lip and the coloured caliper. */
    private fun spokeThreshold(pixels: IntArray, radius: FloatArray, rimRadius: Float): Float {
        val histogram = IntArray(256)
        val sampleBand = rimRadius * .25f..rimRadius * .85f
        var samples = 0
        for (i in pixels.indices) {
            if (radius[i] !in sampleBand) continue
            val p = pixels[i]
            val hi = max(Color.red(p), max(Color.green(p), Color.blue(p)))
            val lo = min(Color.red(p), min(Color.green(p), Color.blue(p)))
            if (Color.alpha(p) < 128 || hi - lo > GREY * hi) continue
            histogram[hi]++
            samples++
        }
        var count = 0
        for (level in histogram.indices) {
            count += histogram[level]
            if (count > samples * .9f) return min(LIGHT * 255f, level * .72f)
        }
        return LIGHT * 255f
    }

    /** The orange caliper stays behind the spokes, including its dim edge in three-quarter view. */
    private fun isCaliper(p: Int): Boolean {
        val r = Color.red(p)
        return r - Color.blue(p) > 18 && r > Color.green(p) * 1.35f && r > Color.blue(p) * 1.6f
    }

    /**
     * The Luxury face is closed and its silver spokes carry the lighting of the three-quarter render.
     * Lift that lighting out of the mutable wheel cut and return it as a stationary translucent black overlay.
     * This runs once per wheel on the cutter, before the neutral face is used for both rotation and blur.
     */
    fun extractLuxuryShade(face: Bitmap): Bitmap? {
        val n = face.width
        val r = n / 2f
        val pixels = IntArray(n * n).also { face.getPixels(it, 0, n, 0, 0, n, n) }
        val sectors = 10 // two 36° sectors per spoke pitch
        val binsPerRadian = (sectors / (2 * Math.PI)).toFloat()
        val metalBand = (.25f * r)..(.88f * r)
        val hist = Array(sectors) { IntArray(256) }
        val azimuth = FloatArray(pixels.size)
        val radius = FloatArray(pixels.size)
        for (i in pixels.indices) {
            val x = i % n + .5f - r
            val y = i / n + .5f - r
            radius[i] = hypot(x, y)
            azimuth[i] = ((atan2(y, x) + Math.PI.toFloat()) * binsPerRadian) % sectors
            // Read the metal between the badge and the outer lip.
            if (radius[i] in metalBand && Color.alpha(pixels[i]) >= 128)
                hist[azimuth[i].toInt()][Color.green(pixels[i])]++
        }
        // A whole spoke pitch at each sample: its 95th percentile follows the silver, clear of the dark openings.
        val light = IntArray(sectors) { i ->
            val left = hist[(i + sectors - 1) % sectors]
            val right = hist[i]
            val fivePercent = (left.sum() + right.sum()) / 20
            var count = 0
            (255 downTo 1).firstOrNull { level ->
                count += left[level] + right[level]
                count > fivePercent
            } ?: 0
        }
        val peak = light.max()
        val dimmest = light.min()
        if (dimmest == 0 || dimmest == peak) return null
        val shadow = IntArray(pixels.size)
        for (i in pixels.indices) {
            val coverage = (r - radius[i] + .5f).coerceIn(0f, 1f)
            if (coverage == 0f) continue
            val sector = azimuth[i].toInt()
            val fraction = azimuth[i] - sector
            val level = light[sector] + fraction * (light[(sector + 1) % sectors] - light[sector])
            // Fade the angular gradient to a single value at the centre of the hub.
            val shade = ((1f - level / peak) * (radius[i] / (.2f * r)).coerceAtMost(1f) * 255).roundToInt()
            val transmission = (255 - shade).coerceAtLeast(1)
            fun lift(channel: Int) = ((channel * 255 + transmission / 2) / transmission).coerceAtMost(255)
            val p = pixels[i]
            val alpha = Color.alpha(p)
            pixels[i] = Color.argb(alpha, lift(Color.red(p)), lift(Color.green(p)), lift(Color.blue(p)))
            shadow[i] = (shade * coverage * alpha / 255f).roundToInt() shl 24
        }
        face.setPixels(pixels, 0, n, 0, 0, n, n)
        return Bitmap.createBitmap(shadow, n, n, Bitmap.Config.ARGB_8888)
    }

    /** Average the turning pixels around the axle. Open spokes keep their coverage so the fixed brake shows through. */
    fun motionBlur(spokes: Bitmap, still: Bitmap?): Bitmap {
        val n = spokes.width
        val r = n / 2f
        val pixels = IntArray(n * n).also { spokes.getPixels(it, 0, n, 0, 0, n, n) }
        val radii = FloatArray(pixels.size)
        val rings = Array(r.toInt() + 2) { Ring() }
        for (y in 0 until n) for (x in 0 until n) {
            val i = y * n + x
            val radius = hypot(x + .5f - r, y + .5f - r)
            radii[i] = radius
            if (radius < rings.size) rings[radius.toInt()].add(pixels[i])
        }
        val angularMean = IntArray(rings.size) { rings[it].color() }
        val colors = if (still != null) blurSpokeTips(angularMean, r) else angularMean
        for (i in pixels.indices) {
            val radius = radii[i]
            val from = (radius - .5f).coerceAtLeast(0f)
            val b = from.toInt()
            pixels[i] = if (radius >= r + .5f) 0 else mix(colors[b], colors[b + 1], from - b)
        }
        val blur = Bitmap.createBitmap(pixels, n, n, Bitmap.Config.ARGB_8888)
        // A complete fast frame can fade over the sharp one without exposing the original, unturned spokes beneath.
        return still?.copy(Bitmap.Config.ARGB_8888, true)?.also { Canvas(it).drawBitmap(blur, 0f, 0f, null) } ?: blur
    }

    /**
     * The blur of a closed face whose five spokes are cross-faded from one 72° gap to the next (the light stays with the
     * car): at each place the mean of everything that passes there, so the frames fade into it with no step in the light.
     * That mean is the face weighed by a triangle of 72° on each side, two sliding means of 72° along each ring.
     */
    fun litMotionBlur(face: Bitmap): Bitmap {
        val n = face.width
        val r = n / 2f
        val pixels = IntArray(n * n).also { face.getPixels(it, 0, n, 0, 0, n, n) }
        fun at(x: Float, y: Float): Int {
            val x0 = (x - .5f).coerceIn(0f, n - 1.001f); val y0 = (y - .5f).coerceIn(0f, n - 1.001f)
            val i = y0.toInt() * n + x0.toInt()
            return mix(mix(pixels[i], pixels[i + 1], x0 % 1f), mix(pixels[i + n], pixels[i + n + 1], x0 % 1f), y0 % 1f)
        }
        val turn = 360; val gap = turn / 5
        val cos = FloatArray(turn) { cos(Math.toRadians(it.toDouble())).toFloat() }
        val sin = FloatArray(turn) { sin(Math.toRadians(it.toDouble())).toFloat() }
        val rings = Array(r.toInt() + 2) { ring ->
            // Inside the soft edge, whose colour is not the face's
            val distance = (ring + .5f).coerceAtMost(r - 1.5f)
            val line = IntArray(turn) { at(r + distance * cos[it], r + distance * sin[it]) }
            val channels = Array(3) { c -> FloatArray(turn) { (line[it] shr (16 - 8 * c) and 255).toFloat() } }
            for (c in channels.indices) for (first in intArrayOf(-gap / 2, 1 - gap / 2)) {
                val from = channels[c]
                var sum = 0f
                for (j in first until first + gap) sum += from[(j + turn) % turn]
                channels[c] = FloatArray(turn) { i ->
                    (sum / gap).also { sum += from[(i + first + gap + turn) % turn] - from[(i + first + turn) % turn] }
                }
            }
            IntArray(turn) { (0xFF shl 24) or (channels[0][it].roundToInt() shl 16) or (channels[1][it].roundToInt() shl 8) or channels[2][it].roundToInt() }
        }
        for (i in pixels.indices) {
            val x = i % n + .5f - r; val y = i / n + .5f - r
            val from = (hypot(x, y) - .5f).coerceAtLeast(0f)
            val ring = from.toInt()
            if (ring + 1 >= rings.size) { pixels[i] = 0; continue }
            val a = (Math.toDegrees(atan2(y, x).toDouble()).toFloat() + turn) % turn
            val b = a.toInt() % turn; val next = (b + 1) % turn
            pixels[i] = mix(mix(rings[ring][b], rings[ring][next], a % 1f), mix(rings[ring + 1][b], rings[ring + 1][next], a % 1f), from - ring)
        }
        return round(Bitmap.createBitmap(pixels, n, n, Bitmap.Config.ARGB_8888))
    }

    /** In a full turn the five bright tips cross the same narrow band. Soften that reflection across the wheel
     * face as well, keeping the tyre clear and the brake underneath sharp. */
    private fun blurSpokeTips(colors: IntArray, radius: Float): IntArray {
        val maxSpread = max(1, (radius * .1f).roundToInt())
        return IntArray(colors.size) { i ->
            val spread = (i - radius * .8f).roundToInt().coerceIn(0, maxSpread)
            if (spread == 0) colors[i] else {
                val average = Ring()
                for (j in i - spread..i + spread) average.add(colors.getOrElse(j) { Color.TRANSPARENT })
                val soft = average.color()
                val face = colors[i]
                // Let the reflection die away towards the tyre, keeping the black edge of the artwork.
                val fade = ((radius - i) / (radius * .16f)).coerceIn(0f, 1f)
                val alpha = (min(Color.alpha(soft), Color.alpha(face)) * fade).roundToInt()
                Color.argb(alpha, min(Color.red(soft), Color.red(face)),
                    min(Color.green(soft), Color.green(face)), min(Color.blue(soft), Color.blue(face)))
            }
        }
    }

    private class Ring {
        private var count = 0
        private var alpha = 0
        private var red = 0
        private var green = 0
        private var blue = 0

        fun add(p: Int) {
            val a = Color.alpha(p)
            count++
            alpha += a
            red += a * Color.red(p)
            green += a * Color.green(p)
            blue += a * Color.blue(p)
        }

        fun color(): Int = if (alpha == 0) 0 else Color.argb(alpha / count, red / alpha, green / alpha, blue / alpha)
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
