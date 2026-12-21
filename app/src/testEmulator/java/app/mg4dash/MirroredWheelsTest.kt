package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import app.mg4dash.showroom.CarImage
import app.mg4dash.showroom.CarMotion
import app.mg4dash.showroom.CarPaint
import app.mg4dash.showroom.PaintShop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/** 21/12: the wheels turn in the floor's mirror too, upside down, at the same angle; standing, nothing changes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class MirroredWheelsTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    /** The car and its motion layer, as on the page and the card, over a plain floor. */
    private inner class Scene(val view: PaintShop.View, val wheel: PaintShop.Wheel, val scale: Float) {
        val cfg = PaintShop.Config(view, 0, CarPaint.byId("red"), false, wheel, true)
        val pic = kotlinx.coroutines.runBlocking { PaintShop.render(ctx, cfg, scale) }
        val car = CarImage(ctx).apply { floor = false; reflection = view == PaintShop.View.SIDE }
        val motion = CarMotion(ctx).apply { picture = { car.picture }; settled = { car.settled }; config = { car.shown }; threeQuarter = view == PaintShop.View.Q34; mirror = car }
        val root = FrameLayout(ctx).apply { setBackgroundColor(FLOOR); addView(car); addView(motion) }
        val ground = PaintShop.meta(ctx).getValue(view).anchors.getJSONObject("front").getJSONArray("ground").getDouble(1).toFloat() * scale
        val rims = motion.rims(view, wheel.id)
        private var time = SystemClock.uptimeMillis()

        init {
            fun set(name: String, v: Any?) = CarImage::class.java.getDeclaredField(name).apply { isAccessible = true }.set(car, v)
            set("image", pic); set("config", cfg)
            val h = (ground + pic.height * .42f).toInt()
            root.measure(View.MeasureSpec.makeMeasureSpec(pic.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, pic.width, h)
            car.box.set(0f, 0f, pic.width.toFloat(), pic.height.toFloat()); motion.box.set(car.box); car.groundY = ground
            assertTrue(motion.prepareWheels())
        }

        fun draw(): Bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        fun turn(speedKmh: Float, ms: Int) {
            motion.setMotion(speedKmh, false); motion.advance(time)
            repeat(ms / 33) { time += 33; motion.advance(time) }
        }
        /** The points well inside a wheel's disc and high enough in its mirror image to be seen. */
        fun points(): List<Pair<Int, Int>> = rims.flatMap { r ->
            val cx = r.ex * scale; val cy = r.ey * scale; val a = r.a * scale
            (0 until 4000).map { i -> val t = i * 2.399963; val d = a * .93 * Math.sqrt(i / 4000.0); (cx + d * Math.cos(t)).toInt() to (cy + d * Math.sin(t)).toInt() }
                .filter { (_, y) -> 2 * ground - y < ground + pic.height * .3f }
        }.distinct()
    }

    private fun gap(p: Int, q: Int) = maxOf(abs(Color.red(p) - Color.red(q)), abs(Color.green(p) - Color.green(q)), abs(Color.blue(p) - Color.blue(q)))
    /** The colour [up] seen in the floor, [below] the mirror's line. */
    private fun inFloor(up: Int, below: Float, reach: Float): Int {
        val a = .27f * (1 - below / reach)
        fun mix(s: Int) = Math.round((FLOOR shr s and 255) * (1 - a) + (up shr s and 255) * a)
        return Color.rgb(mix(16), mix(8), mix(0))
    }

    @Test fun sameWheelUpsideDownWithNoStillRimUnderIt() {
        for (wheel in PaintShop.Wheel.entries) for (scale in listOf(1f, .32f)) for (speed in listOf(20f, 40f, 70f)) {
            val s = Scene(PaintShop.View.SIDE, wheel, scale)
            val still = s.draw()
            s.turn(speed, 1200); s.draw()                // the first turned frame asks the car to leave the wheels' places
            val b = s.draw()
            val reach = s.pic.height * .4f
            var worst = 0; var sum = 0L; var old = 0L; val pts = s.points()
            for ((x, y) in pts) {
                val my = Math.floor(2.0 * s.ground - y - .5).toInt()   // the mirrored pixel's row
                val want = inFloor(b.getPixel(x, y), my + .5f - s.ground, reach)
                val g = gap(want, b.getPixel(x, my)); worst = maxOf(worst, g); sum += g; old += gap(want, still.getPixel(x, my))
            }
            val mean = sum.toDouble() / pts.size
            println("MIRROR ${wheel.id} $scale $speed km/h: ${pts.size} points, mean $mean, worst $worst, still picture ${old.toDouble() / pts.size}")
            assertTrue("${wheel.id} $scale $speed: mean $mean", pts.size > 100 && mean < 2 && old > 1.3 * sum)
        }
    }

    @Test fun nothingChangesStandingNorAroundTheWheels() {
        for (wheel in PaintShop.Wheel.entries) {
        val s = Scene(PaintShop.View.SIDE, wheel, 1f)
        val withLayer = s.draw()
        s.motion.mirror = null; s.car.reflectedWheels = null
        assertTrue("standing: the picture as before", withLayer.sameAs(s.draw()))
        s.motion.mirror = s.car
        s.turn(20f, 600); s.draw(); val b = s.draw()
        var out = 0
        for (y in s.ground.toInt() until b.height) for (x in 0 until b.width) {
            val near = s.rims.any { hypot(x + .5f - it.ex, y + .5f - (2 * s.ground - it.ey)) < it.a * 1.07f + 2 }   // the XPower's spokes reach a little past the lip
            if (!near && b.getPixel(x, y) != withLayer.getPixel(x, y)) out++
        }
        assertEquals("${wheel.id}: pixels changed around the mirrored wheels", 0, out)
        }
    }

    @Test fun theCarIsNotDrawnAgainWhileTheWheelsTurn() {
        val s = Scene(PaintShop.View.SIDE, PaintShop.Wheel.LUX18, .32f)
        s.draw(); assertFalse(s.car.mirrorCut)
        s.turn(20f, 300); s.draw(); assertTrue(s.car.mirrorCut)
        fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()
        idle(); shadowOf(s.car).clearWasInvalidated()
        repeat(10) { s.turn(20f, 33); s.motion.draw(Canvas(Bitmap.createBitmap(s.root.width, s.root.height, Bitmap.Config.ARGB_8888))); idle() }
        assertFalse("only the wheels at each frame", shadowOf(s.car).wasInvalidated())
    }

    @Test fun noMirrorInThreeQuarterView() {
        val s = Scene(PaintShop.View.Q34, PaintShop.Wheel.LUX18, .32f)
        s.turn(20f, 300); s.draw()
        assertFalse(s.car.mirrorCut)
        val b = s.draw(); val y = (s.ground + s.pic.height * .2f).toInt()
        assertTrue((0 until b.width).all { b.getPixel(it, minOf(y, b.height - 1)) == FLOOR || y < s.pic.height })
    }

    /** One turn of the wheels with their mirror image, for an animation (build/screenshots/mirrored). */
    @Test @Category(Screenshot::class)
    fun frames() {
        val dir = File("build/screenshots/mirrored").apply { mkdirs() }
        for (wheel in PaintShop.Wheel.entries) {
            val s = Scene(PaintShop.View.SIDE, wheel, .75f)
            val speed = 10f / .066f / CarMotion.DEG_PER_KMH   // 10° a frame
            s.turn(speed, 990)
            repeat(36) { i ->
                s.turn(speed, 66); s.draw()
                File(dir, "${wheel.id}_${"%02d".format(i)}.png").outputStream().use { s.draw().compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    private companion object { const val FLOOR = 0xFF14181D.toInt() }
}
