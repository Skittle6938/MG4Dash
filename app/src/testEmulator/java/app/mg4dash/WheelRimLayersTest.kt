package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import app.mg4dash.showroom.CarMotion
import app.mg4dash.showroom.CarPaint
import app.mg4dash.showroom.PaintShop
import app.mg4dash.showroom.RimLayers
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** The XPower's five silver spokes turn past the fixed brake. Black gaps separate their tips. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class WheelRimLayersTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    private class Shot(val car: Bitmap, val frames: List<Bitmap>, val rims: List<CarMotion.Companion.Rim>)

    /** The car with its wheels turned to each of [angles] (degrees, forward). */
    private fun shoot(view: PaintShop.View, wheel: PaintShop.Wheel, angles: List<Float>, spokes: Boolean = true,
        speedKmh: Float = 30f, scale: Float = 1f): Shot {
        val cfg = PaintShop.Config(view, 0, CarPaint.byId("red"), false, wheel, true)
        val car = kotlinx.coroutines.runBlocking { PaintShop.render(ctx, cfg, scale) }
        val m = CarMotion(ctx)
        m.threeQuarter = view == PaintShop.View.Q34
        m.picture = { car }; m.settled = { true }; m.config = { cfg }
        m.measure(View.MeasureSpec.makeMeasureSpec(car.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(car.height, View.MeasureSpec.EXACTLY))
        m.layout(0, 0, car.width, car.height)
        m.box.set(0f, 0f, car.width.toFloat(), car.height.toFloat())
        m.prepareWheels()
        m.drawSpokes = spokes
        m.setMotion(speedKmh, false)
        val w = CarMotion.degreesPerSecond(speedKmh, false)
        fun advance(ms: Long) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
            m.advance(SystemClock.uptimeMillis())
        }
        repeat(30) { advance(33) }
        val frames = angles.map { target ->
            // Forward the angle only goes down: the next time it reaches target (mod 360)
            var left = ((target - m.wheelAngle) % 360f + 360f) % 360f - 360f
            if (left == -360f) left = 0f
            if (w != 0f) advance(Math.round(left / w * 1000.0))
            Bitmap.createBitmap(car.width, car.height, Bitmap.Config.ARGB_8888).also { b ->
                val c = Canvas(b); c.drawBitmap(car, 0f, 0f, null); m.draw(c)
            }
        }
        m.stop()
        return Shot(car, frames, m.rims(view, wheel.id))
    }

    private fun orange(p: Int): Boolean {
        val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
        return r > 40 && r - b > 20 && r > g * 1.4f && r > b * 1.65f
    }

    /** The pixels inside [rim]'s lip, render pixels. */
    private fun inside(rim: CarMotion.Companion.Rim, car: Bitmap, scale: Float = 1f): List<Pair<Int, Int>> {
        val inv = android.graphics.Matrix().also { CarMotion.rimMatrix(rim).invert(it) }
        val out = ArrayList<Pair<Int, Int>>()
        val p = FloatArray(2)
        val e = maxOf(rim.a, rim.b).toInt() + 2
        for (y in ((rim.ey - e) * scale).toInt()..((rim.ey + e) * scale).toInt()) for (x in ((rim.ex - e) * scale).toInt()..((rim.ex + e) * scale).toInt()) {
            if (x !in 0 until car.width || y !in 0 until car.height) continue
            p[0] = (x + .5f) / scale; p[1] = (y + .5f) / scale; inv.mapPoints(p)
            if (Math.hypot(p[0].toDouble(), p[1].toDouble()) < .9) out += x to y
        }
        return out
    }

    private val angles = listOf(-15f, -36f, -50f, -100f, -150f)

    private fun light(p: Int): Boolean {
        val hsv = FloatArray(3); android.graphics.Color.colorToHSV(p, hsv)
        return hsv[2] > .55f && hsv[1] < .25f
    }

    @Test fun theBrakeStaysStillWithNoTraceOfTheSpokes() {
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) {
            // Without the turning spokes: what is drawn is the still layers alone
            val s = shoot(view, PaintShop.Wheel.XP18, angles, spokes = false)
            for ((i, rim) in s.rims.withIndex()) {
                val px = inside(rim, s.car)
                // The same pixels at every angle: disc and caliper never turn
                for ((a, f) in angles.zip(s.frames).drop(1)) {
                    val diff = px.count { (x, y) -> f.getPixel(x, y) != s.frames[0].getPixel(x, y) }
                    assertTrue("${view.key} rim $i at $a°: $diff pixels changed", diff == 0)
                }
                val f = s.frames[0]
                // The caliper whole (as much as the spokes let see, give or take its smoothed edge), the spokes' grey gone
                val o0 = px.count { (x, y) -> orange(s.car.getPixel(x, y)) }
                val o1 = px.count { (x, y) -> orange(f.getPixel(x, y)) }
                val l0 = px.count { (x, y) -> light(s.car.getPixel(x, y)) }
                val l1 = px.count { (x, y) -> light(f.getPixel(x, y)) }
                println("LAYERS ${view.key} rim $i still layer: caliper $o0 -> $o1 px, light grey $l0 -> $l1 px")
                assertTrue("${view.key} rim $i: caliper $o0 -> $o1", o0 > 25 && o1 >= o0 * .97)
                assertTrue("${view.key} rim $i: spokes left $l1 of $l0", l1 < l0 * .08)
            }
        }
    }

    /** Sample the outer ends of the spokes in the plane of the wheel, including the perspective view. */
    private fun edgeProfile(image: Bitmap, rim: CarMotion.Companion.Rim, radius: Float): IntArray {
        val points = FloatArray(360 * 2)
        for (degree in 0 until 360) {
            val angle = Math.toRadians(degree.toDouble())
            points[2 * degree] = radius * Math.cos(angle).toFloat()
            points[2 * degree + 1] = radius * Math.sin(angle).toFloat()
        }
        CarMotion.rimMatrix(rim).mapPoints(points)
        return IntArray(360) { i -> Color.green(image.getPixel(points[2 * i].toInt(), points[2 * i + 1].toInt())) }
    }

    @Test fun theSilverTipsTurnThroughTheBlackGaps() {
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) {
            val s = shoot(view, PaintShop.Wheel.XP18, listOf(-36f), speedKmh = 20f)
            for ((index, rim) in s.rims.withIndex()) {
                fun peaks(b: Bitmap): IntArray {
                    val band = listOf(.975f, .99f, 1f, 1.02f, 1.035f).map { edgeProfile(b, rim, it) }
                    return IntArray(360) { i -> band.maxOf { it[i] } }
                }
                val parked = peaks(s.car)
                val turned = peaks(s.frames.single())
                val tyre = edgeProfile(s.car, rim, 1.14f)
                assertTrue("${view.key} rim $index: tyre moved", tyre.contentEquals(edgeProfile(s.frames.single(), rim, 1.14f)))
                // Half a spoke apart, a dark opening replaces a silver end and vice versa.
                for (direction in listOf(1, -1)) {
                    var samples = 0
                    var matches = 0
                    for (i in parked.indices) {
                        val before = parked[i]
                        val contrast = minOf(direction * (parked[(i + 36) % 360] - before),
                            direction * (parked[(i + 324) % 360] - before))
                        if (contrast < 65) continue
                        samples++
                        if (direction * (turned[i] - before) > contrast / 2) matches++
                    }
                    assertTrue("${view.key} rim $index direction $direction: $matches/$samples ends moved",
                        samples > 20 && matches >= samples * .8)
                }
            }
        }
    }

    @Test fun fullSpeedAddsNoBrightOutline() {
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) {
            val s = shoot(view, PaintShop.Wheel.XP18, listOf(-36f), speedKmh = 65f)
            for ((index, rim) in s.rims.withIndex()) for (radius in listOf(.97f, .98f, .99f, 1f, 1.01f, 1.02f)) {
                val art = edgeProfile(s.car, rim, radius).average()
                val fast = s.frames.single()
                val blurred = edgeProfile(fast, rim, radius).average()
                assertTrue("${view.key} rim $index at $radius: original $art, blurred $blurred", blurred <= art + 20)
                // A bright narrow line around the tyre would also stand out from the reflection on either side.
                val nearby = (edgeProfile(fast, rim, radius - .04f).average() + edgeProfile(fast, rim, radius + .04f).average()) / 2
                assertTrue("${view.key} rim $index at $radius: outline $blurred, neighbours $nearby", blurred <= nearby + 18)
            }
        }
    }

    @Test fun theSpokesTurn() {
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) {
            val s = shoot(view, PaintShop.Wheel.XP18, listOf(-36f))
            for ((i, rim) in s.rims.withIndex()) {
                val px = inside(rim, s.car)
                val d = px.sumOf { (x, y) ->
                    val p = s.car.getPixel(x, y); val q = s.frames[0].getPixel(x, y)
                    (Math.abs((p shr 16 and 255) - (q shr 16 and 255)) + Math.abs((p shr 8 and 255) - (q shr 8 and 255)) + Math.abs((p and 255) - (q and 255))) / 3.0
                } / px.size
                println("LAYERS ${view.key} rim $i half a spoke: $d")
                assertTrue("${view.key} rim $i: the spokes moved by half a gap ($d)", d > 20)
            }
        }
    }

    @Test fun otherWheelsAreNotSplit() {
        for (wheel in PaintShop.Wheel.entries) assertTrue((wheel == PaintShop.Wheel.XP18) == (wheel.id in CarMotion.BRAKE_WHEELS))
    }

    @Test fun both18InchRimsTurnAtLowSpeedAndLoseTheStrobeAtSpeed() {
        val angles = listOf(-7f, -43f) // Half a gap between the five spokes
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE))
            for (wheel in listOf(PaintShop.Wheel.LUX18, PaintShop.Wheel.XP18))
                for (scale in listOf(1f, .32f)) {
                    fun differences(speed: Float): List<Double> {
                        val shot = shoot(view, wheel, angles, speedKmh = speed, scale = scale)
                        return shot.rims.map { rim ->
                            inside(rim, shot.car, scale).map { (x, y) ->
                                val a = android.graphics.Color.green(shot.frames[0].getPixel(x, y))
                                val b = android.graphics.Color.green(shot.frames[1].getPixel(x, y))
                                kotlin.math.abs(a - b)
                            }.average()
                        }
                    }
                    val slow = differences(20f)
                    val medium = differences(40f)
                    val fast = differences(70f)
                    for (i in slow.indices) {
                        val description = "${view.key} ${wheel.id} rim $i at $scale: ${slow[i]}, ${medium[i]}, ${fast[i]}"
                        assertTrue(description, slow[i] > 15)
                        assertTrue(description, medium[i] in slow[i] * .25..slow[i] * .75)
                        assertTrue(description, fast[i] < 1)
                    }
                }
    }

    /** Compare the silver faces on the lit side (lower right) and under the arch (upper left).
     * A 72° sector includes a complete spoke pitch wherever the wheel is in its turn. */
    private fun luxuryLightContrast(image: Bitmap, rim: CarMotion.Companion.Rim, scale: Float): Double {
        val map = CarMotion.rimMatrix(rim).apply { postScale(scale, scale) }
        fun silver(direction: Int): Int {
            val samples = ArrayList<Int>()
            val point = FloatArray(2)
            for (degrees in direction - 36 until direction + 36 step 2) {
                val angle = Math.toRadians(degrees.toDouble())
                for (radius in 30..85 step 3) {
                    point[0] = (radius * .01 * Math.cos(angle)).toFloat()
                    point[1] = (radius * .01 * Math.sin(angle)).toFloat()
                    map.mapPoints(point)
                    samples += Color.green(image.getPixel(point[0].toInt(), point[1].toInt()))
                }
            }
            samples.sort()
            return samples[samples.size * 95 / 100]
        }
        val lit = silver(45)
        val shade = silver(225)
        return (lit - shade).toDouble() / (lit + shade)
    }

    @Test fun luxuryThreeQuarterLightingStaysWithTheCar() {
        val phases = listOf(-36f, -108f, -180f, -252f)
        val failures = mutableListOf<String>()
        for (scale in listOf(1f, .32f)) for (speed in listOf(20f, 40f, 65f)) {
            val s = shoot(PaintShop.View.Q34, PaintShop.Wheel.LUX18, phases, speedKmh = speed, scale = scale)
            for ((axle, rim) in s.rims.withIndex()) {
                val parked = luxuryLightContrast(s.car, rim, scale)
                val turning = s.frames.map { luxuryLightContrast(it, rim, scale) }
                if (parked < .035 || turning.any { it < parked * .45 })
                    failures += "axle $axle, scale $scale, $speed km/h: parked $parked, turning $turning"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** The silver's level towards [direction], a whole spoke pitch wide: the brightest tenth's mean. */
    private fun silver(image: Bitmap, map: android.graphics.Matrix, direction: Int): Double {
        val samples = ArrayList<Int>()
        val point = FloatArray(2)
        for (degrees in direction - 36 until direction + 36) for (radius in 30..85 step 2) {
            val angle = Math.toRadians(degrees.toDouble())
            point[0] = (radius * .01 * Math.cos(angle)).toFloat(); point[1] = (radius * .01 * Math.sin(angle)).toFloat()
            map.mapPoints(point)
            samples += Color.green(image.getPixel(point[0].toInt(), point[1].toInt()))
        }
        samples.sort()
        return samples.takeLast(samples.size / 10).average()
    }

    /** 21/12: no darker spoke going round. At each fixed place of the car the silver keeps its level at every angle,
     * in both views, on both axles, on the card and on the page, up to the start of the blur. */
    @Test fun luxuryLightDoesNotTurnWithTheWheel() {
        val turns = (0 until 20).map { -(9f + 18f * it) }
        val failures = mutableListOf<String>()
        for (view in listOf(PaintShop.View.SIDE, PaintShop.View.Q34)) for (scale in listOf(1f, .32f)) {
            val s = shoot(view, PaintShop.Wheel.LUX18, turns, speedKmh = 20f, scale = scale)
            for ((axle, rim) in s.rims.withIndex()) {
                val map = CarMotion.rimMatrix(rim).apply { postScale(scale, scale) }
                val change = (0 until 360 step 45).map { d ->
                    val levels = s.frames.map { silver(it, map, d) }
                    (levels.max() - levels.min()) / levels.average()
                }
                val line = "${view.key} axle $axle scale $scale: " + change.joinToString { "%.3f".format(it) }
                println("LIGHT $line")
                if (change.max() > (if (view == PaintShop.View.SIDE) .05 else .085)) failures += line
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** The parked spokes' tips left no thin still arc between the turning face and the lip (21/12, front rim in 3/4). */
    @Test fun luxuryParkedTipsAreCovered() {
        val s = shoot(PaintShop.View.Q34, PaintShop.Wheel.LUX18, listOf(-20f, -28f, -36f, -44f, -52f), speedKmh = 20f)
        for ((axle, rim) in s.rims.withIndex()) {
            val map = CarMotion.rimMatrix(rim); val p = FloatArray(2)
            // Light in every frame with a darker line on both sides, before the lip's own light: an arc
            var still = 0
            for (degrees in 0 until 360) {
                val a = Math.toRadians(degrees.toDouble())
                val line = (940..1100 step 4).map { r ->
                    p[0] = (r * .001 * Math.cos(a)).toFloat(); p[1] = (r * .001 * Math.sin(a)).toFloat(); map.mapPoints(p)
                    s.frames.minOf { Color.green(it.getPixel(p[0].toInt(), p[1].toInt())) }
                }
                if ((1 until line.size - 1).any { i -> line[i] > 45 && line.take(i).min() < line[i] - 15 && line.drop(i + 1).let { after -> val gap = after.indices.firstOrNull { after[it] < line[i] - 8 }; gap != null && after.drop(gap).max() > after[gap] + 25 } }) still++
            }
            println("ARCS axle $axle: $still°")
            assertTrue("axle $axle: still arcs over $still°", still < 12)
        }
    }

    @Test @org.junit.experimental.categories.Category(Screenshot::class)
    fun luxuryLightingFrames() {
        val folder = java.io.File("build/screenshots/luxury-light/frames").apply { mkdirs() }
        val scale = .75f
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) {
        val shot = shoot(view, PaintShop.Wheel.LUX18, (0 until 48).map { -7.5f * it }, speedKmh = 20f, scale = scale)
        for ((i, frame) in shot.frames.withIndex()) for ((axle, rim) in shot.rims.withIndex()) {
            val r = (maxOf(rim.a, rim.b) * scale * 1.65f).toInt()
            val crop = Bitmap.createBitmap(frame, (rim.ex * scale).toInt() - r, (rim.ey * scale).toInt() - r, 2 * r, 2 * r)
            java.io.File(folder, "${view.key}_${axle}_$i.png").outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        }
    }

    @Test fun theShadowedRearSpokesLeaveTheBrakeWhenTheyTurn() {
        val s = shoot(PaintShop.View.Q34, PaintShop.Wheel.XP18, listOf(-36f), spokes = false)
        val p = FloatArray(2)
        val map = CarMotion.rimMatrix(s.rims.last())
        // Mid-grey faces in the shadow of the rear arch. With the spokes removed, only the dark backing is here.
        for ((u, v) in listOf(-.525f to -.595f, .505f to -.715f, .865f to .055f)) {
            p[0] = u; p[1] = v; map.mapPoints(p)
            val x = p[0].toInt(); val y = p[1].toInt()
            val original = android.graphics.Color.green(s.car.getPixel(x, y))
            val fixed = android.graphics.Color.green(s.frames[0].getPixel(x, y))
            assertTrue("rear spoke ($u,$v): $original on the artwork, $fixed on the brake", original - fixed > 40)
        }
    }

    /** Check the brake alone and as it appears through the spinning spokes in the side view. */
    private fun forEachProfileBrake(check: (Bitmap, CarMotion.Companion.Rim, Float, Int) -> Unit) {
        for (scale in listOf(1f, .5f)) for (spokes in listOf(false, true)) {
            val shot = shoot(PaintShop.View.SIDE, PaintShop.Wheel.XP18, listOf(-36f),
                spokes = spokes, speedKmh = 65f, scale = scale)
            for ((axle, rim) in shot.rims.withIndex()) check(shot.frames.single(), rim, scale, axle)
        }
    }

    @Test fun noParkedSpokeShadowAcrossTheProfileCaliper() = forEachProfileBrake { frame, rim, scale, axle ->
        val side = if (axle == 0) 1 else -1
        val upper = mutableListOf<Int>()
        val lower = mutableListOf<Int>()
        for (u in listOf(.54f, .58f, .62f, .66f)) for (v in listOf(.10f, .16f, .22f, .28f)) {
            val x = ((rim.hx + side * u * rim.a) * scale).toInt()
            upper += Color.red(frame.getPixel(x, ((rim.hy - v * rim.b) * scale).toInt()))
            lower += Color.red(frame.getPixel(x, ((rim.hy + v * rim.b) * scale).toInt()))
        }
        val top = upper.average()
        val bottom = lower.average()
        assertTrue("Caliper face on axle $axle at $scale: above $top, below $bottom",
            top > 115 && kotlin.math.abs(top - bottom) < 25)
    }

    @Test fun noSpokeFragmentsOnOrBelowTheProfileBrakeDisc() = forEachProfileBrake { frame, rim, scale, axle ->
        val r = rim.a * scale
        val cx = rim.hx * scale
        val cy = rim.hy * scale
        // The rotor face and the dark opening just beyond its edge are both exposed at twelve o'clock.
        for (band in listOf(0.42f..0.64f, 0.72f..0.80f)) {
            var samples = 0
            var fragments = 0
            for (x in (cx - .20f * r).toInt()..(cx + .20f * r).toInt())
                for (y in (cy + .36f * r).toInt()..(cy + .81f * r).toInt()) {
                    val radius = kotlin.math.hypot(x + .5f - cx, y + .5f - cy)
                    if (radius / r !in band) continue
                    val top = frame.getPixel(cx.toInt(), (cy - radius).toInt())
                    val bottom = frame.getPixel(x, y)
                    if (maxOf(kotlin.math.abs(Color.red(top) - Color.red(bottom)),
                            kotlin.math.abs(Color.green(top) - Color.green(bottom)),
                            kotlin.math.abs(Color.blue(top) - Color.blue(bottom))) > 35) fragments++
                    samples++
                }
            assertTrue("Rotor on axle $axle at $scale in $band: $fragments fragments among $samples pixels",
                samples > 20 && fragments <= samples * .02)
        }
    }

    @Test fun noOrangeTabBeyondTheLowerEndOfEitherProfileCaliper() {
        for (scale in listOf(1f, .5f)) for (speed in listOf(0f, 20f, 65f)) {
            val phases = if (speed == 20f) listOf(-7f, -36f, -60f) else listOf(0f)
            val shot = shoot(PaintShop.View.SIDE, PaintShop.Wheel.XP18, phases, speedKmh = speed, scale = scale)
            for ((axle, rim) in shot.rims.withIndex()) for ((frameIndex, frame) in shot.frames.withIndex()) {
                val side = if (axle == 0) 1 else -1
                var orangePixels = 0
                for (u in listOf(.42f, .44f, .46f, .48f)) for (v in listOf(.49f, .51f, .53f)) {
                    val x = ((rim.hx + side * u * rim.a) * scale).toInt()
                    val y = ((rim.hy + v * rim.b) * scale).toInt()
                    if (orange(frame.getPixel(x, y))) orangePixels++
                }
                assertTrue("Orange tab on axle $axle at $speed km/h, ${phases[frameIndex]}°, scale $scale: $orangePixels",
                    orangePixels <= 1)
            }
        }
    }

    @Test fun theOrangeCaliperStaysVisibleInPlaceThroughTheBlur() {
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) {
            val backing = shoot(view, PaintShop.Wheel.XP18, listOf(-25f), spokes = false).frames.single()
            val shot = shoot(view, PaintShop.Wheel.XP18, listOf(-25f), speedKmh = 65f)
            for (rim in shot.rims) {
                val px = inside(rim, shot.car)
                val original = px.count { (x, y) -> orange(shot.car.getPixel(x, y)) }
                val visible = px.filter { (x, y) -> orange(shot.frames.single().getPixel(x, y)) }
                val onBrake = visible.count { (x, y) -> orange(backing.getPixel(x, y)) }
                assertTrue("Caliper in ${view.key} at ${rim.ex}: ${visible.size} visible of $original", original > 25 && visible.size > original * .3)
                assertTrue("Caliper moved in ${view.key}", onBrake >= visible.size * .98)
            }
        }
    }

    @Test fun theOriginal18InchArtworkIsShownWhenParked() {
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE))
            for (wheel in listOf(PaintShop.Wheel.LUX18, PaintShop.Wheel.XP18)) {
                val s = shoot(view, wheel, listOf(0f), speedKmh = 0f)
                assertTrue("${view.key} ${wheel.id} when parked", s.car.sameAs(s.frames.single()))
            }
    }

    @Test fun rotationalBlurPreservesSpokeCoverageAndBrakeColour() {
        val face = Bitmap.createBitmap(41, 41, Bitmap.Config.ARGB_8888)
        for (y in 0 until 41) for (x in 0 until 20) face.setPixel(x, y, Color.WHITE)
        val average = RimLayers.motionBlur(face, null)
        val alpha = Color.alpha(average.getPixel(11, 20))
        assertTrue("half of each ring is a spoke", alpha in 115..135)
        assertTrue(average.getPixel(11, 20) == average.getPixel(29, 20))
        val backing = Bitmap.createBitmap(41, 41, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLACK)
            setPixel(11, 20, Color.rgb(255, 96, 0))
        }
        val fast = RimLayers.motionBlur(face, backing)
        assertTrue(Color.red(fast.getPixel(11, 20)) == 255)
        assertTrue(Color.red(fast.getPixel(29, 20)) in 115..135)
    }
}
