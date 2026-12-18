package app.mg4dash

import android.graphics.Bitmap
import android.os.SystemClock
import app.mg4dash.showroom.CarMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * #182 (19:23): the wheels turn evenly, with no jump at a turn or a spoke. Their angle is a running total: each
 * frame adds the turning speed × the real time since the last one; it is never set back, and a new speed read changes
 * only the turning speed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarMotionAngleTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test fun failedWheelCutRetriesAfterDelayThenKeepsTheSuccessfulDiscs() {
        val m = CarMotion(ctx)
        val pic = Bitmap.createBitmap(320, 144, Bitmap.Config.ARGB_8888)
        m.picture = { pic }
        var attempts = 0
        m.readRims = { view, wheel ->
            if (++attempts == 1) error("Transient rim failure")
            m.rims(view, wheel)
        }
        assertFalse(m.prepareWheels())
        ShadowSystemClock.advanceBy(Duration.ofMillis(499))
        repeat(10) { assertFalse(m.prepareWheels()) }
        assertEquals(1, attempts)
        ShadowSystemClock.advanceBy(Duration.ofMillis(1))
        assertTrue(m.prepareWheels())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        assertTrue(m.prepareWheels())
        assertEquals(2, attempts)
    }

    @Test fun persistentWheelFailureHasABudgetPerRender() {
        val m = CarMotion(ctx)
        val pic = Bitmap.createBitmap(320, 144, Bitmap.Config.ARGB_8888)
        m.picture = { pic }
        var attempts = 0
        m.readRims = { _, _ -> attempts++; emptyList() }
        repeat(6) {
            assertFalse(m.prepareWheels())
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        }
        assertEquals(3, attempts)
        m.threeQuarter = true
        assertFalse(m.prepareWheels())
        assertEquals(4, attempts)
        m.pictureChanged()
        m.readRims = m::rims
        assertTrue(m.prepareWheels())
    }

    /** The step between two angles, in (-180, 180]. */
    private fun step(a: Float, b: Float): Double {
        var d = (b - a).toDouble() % 360.0
        if (d > 180) d -= 360; if (d <= -180) d += 360
        return d
    }

    private fun steady(kmh: Float, reverse: Boolean) {
        val m = CarMotion(ctx)
        m.setMotion(kmh, reverse)
        val w = CarMotion.degreesPerSecond(kmh, reverse)
        var t = SystemClock.uptimeMillis()
        // Up to speed first
        repeat(100) { t += 33; m.advance(t) }
        var turned = 0.0
        var spokes = 0; var turns = 0
        val rnd = java.util.Random(7)
        // 10 s: regular frames, then irregular ones
        val dts = MutableList(150) { 33L }
        var irregular = 0L
        while (irregular < 5_000) { val d = 5L + rnd.nextInt(60); dts += d; irregular += d }
        for (dt in dts) {
            val before = m.wheelAngle
            t += dt; m.advance(t)
            val s = step(before, m.wheelAngle)
            assertEquals("each step is ω·dt (dt $dt ms, from $before°)", w * dt / 1000.0, s, .1)
            val from = turned; turned += s
            if (Math.floor(Math.abs(turned) / 72) != Math.floor(Math.abs(from) / 72)) spokes++
            if (Math.floor(Math.abs(turned) / 360) != Math.floor(Math.abs(from) / 360)) turns++
        }
        assertTrue("past spokes and whole turns", spokes >= 5 && turns >= 1)
    }

    @Test fun evenForward() = steady(30f, false)
    @Test fun evenInReverse() = steady(6f, true)
    @Test fun evenAtTheCap() = steady(90f, false)

    @Test fun brakingAfterCruisingWithBlurStartsFromTheCurrentSpeed() {
        val m = CarMotion(ctx)
        m.setMotion(65f, false)
        fun advance(ms: Long) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
            m.advance(SystemClock.uptimeMillis())
        }
        repeat(30) { advance(33) }
        // The fully blurred wheel needs no more frames until the next speed change.
        ShadowSystemClock.advanceBy(Duration.ofSeconds(30))
        val before = m.wheelAngle
        m.setMotion(0f, false)
        advance(33)
        assertTrue("first braking frame still turns", step(before, m.wheelAngle) in -18.0..-16.0)
        repeat(30) { advance(33) }
        val stopped = m.wheelAngle
        advance(1000)
        assertEquals(stopped, m.wheelAngle, 0f)
    }

    @Test fun aNewSpeedNeverMovesTheWheelByItself() {
        val m = CarMotion(ctx)
        m.setMotion(20f, false)
        var t = SystemClock.uptimeMillis()
        repeat(100) { t += 33; m.advance(t) }
        val a = m.wheelAngle
        m.setMotion(40f, false)
        assertEquals("a speed read alone leaves the angle", a, m.wheelAngle, 0f)
        val lo = CarMotion.degreesPerSecond(20f, false) * .033; val hi = CarMotion.degreesPerSecond(40f, false) * .033
        repeat(60) {
            val b = m.wheelAngle; t += 33; m.advance(t)
            val s = step(b, m.wheelAngle)
            assertTrue("between the two speeds' steps: $s", s <= lo + 1e-3 && s >= hi - 1e-3)
        }
        // Standing: slowing down, then the wheel stays where it is
        m.setMotion(0f, false)
        repeat(100) { t += 33; m.advance(t) }
        val still = m.wheelAngle
        repeat(30) { t += 33; m.advance(t) }
        assertEquals(still, m.wheelAngle, 0f)
    }
}
