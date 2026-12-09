package app.mg4dash

import app.mg4dash.showroom.CarMotion
import app.mg4dash.showroom.CarMotion.Signal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #182 (owner, 07/12): the car card's indicators and wheels, from the values the car gives. */
class CarMotionTest {
    @Test fun indicatorValues() {
        assertEquals(Signal.NONE, CarMotion.signalOf(0))
        assertEquals(Signal.LEFT, CarMotion.signalOf(1))
        assertEquals(Signal.RIGHT, CarMotion.signalOf(2))
        assertEquals("another firmware's 3", Signal.HAZARD, CarMotion.signalOf(3))
        assertEquals("unreadable", Signal.NONE, CarMotion.signalOf(null))
        assertEquals("unknown value", Signal.NONE, CarMotion.signalOf(7))
    }

    @Test fun blinksFourTenthsOnFourTenthsOff() {
        assertTrue("lit at once", CarMotion.blinkOn(0))
        assertTrue(CarMotion.blinkOn(399))
        assertFalse(CarMotion.blinkOn(400)); assertFalse(CarMotion.blinkOn(799))
        assertTrue(CarMotion.blinkOn(800))
    }

    @Test fun wheelsTurnForwardAnticlockwiseBackwardInR() {
        val fwd = CarMotion.degreesPerSecond(20f, reverse = false)
        val rev = CarMotion.degreesPerSecond(5f, reverse = true)
        assertTrue("forward: anticlockwise (the car drawn nose to the left)", fwd < 0f)
        assertTrue("R: clockwise", rev > 0f)
        assertEquals("proportional", 2f, CarMotion.degreesPerSecond(20f, false) / CarMotion.degreesPerSecond(10f, false), 1e-4f)
    }

    @Test fun cappedAgainstStrobing() {
        assertEquals(CarMotion.MAX_DEG_S, -CarMotion.degreesPerSecond(130f, false), 0f)
        assertEquals(CarMotion.MAX_DEG_S, -CarMotion.degreesPerSecond(50f, false), 0f)
        // At 30 frames a second, never more than a quarter of a five-spoke wheel's gap a frame
        assertTrue(CarMotion.MAX_DEG_S * CarMotion.FRAME_MS / 1000f <= 72f / 4f)
    }

    @Test fun theRimsBlurProgressivelyInEitherDirection() {
        for (reverse in listOf(false, true)) {
            fun blur(kmh: Float) = CarMotion.blurFraction(CarMotion.degreesPerSecond(kmh, reverse))
            assertEquals(0f, blur(0f), 0f)
            assertEquals(0f, blur(30f), 0f)
            assertEquals(.5f, blur(40f), .001f)
            assertEquals(1f, blur(50f), 0f)
            assertEquals(1f, blur(110f), 0f)
        }
    }

    @Test fun stopsAtOnceStandingOrUnknown() {
        assertEquals(0f, CarMotion.degreesPerSecond(0f, false), 0f)
        assertEquals(0f, CarMotion.degreesPerSecond(.3f, true), 0f)
        assertEquals(0f, CarMotion.degreesPerSecond(null, false), 0f)
        assertEquals(0f, CarMotion.degreesPerSecond(Float.NaN, false), 0f)
    }

    @Test fun halosInEachView() {
        for (q in listOf(false, true)) {
            assertEquals("headlight, mirror, rear lamp", 3, CarMotion.haloCount(q, Signal.LEFT))
            assertTrue("the right side, seen from the left", CarMotion.haloCount(q, Signal.RIGHT) >= 1)
            assertEquals(CarMotion.haloCount(q, Signal.LEFT) + CarMotion.haloCount(q, Signal.RIGHT), CarMotion.haloCount(q, Signal.HAZARD))
            assertEquals(0, CarMotion.haloCount(q, Signal.NONE))
        }
    }

    /**
     * The direction, frozen (owner 19:06): the cars are drawn nose to the left; going forward, the top of a wheel moves
     * towards the nose (left on the screen, anticlockwise), in R towards the tail (clockwise). The canvas's rotation, y
     * down: x' = x cos θ − y sin θ.
     */
    @Test fun topOfTheWheelGoesTowardsTheNoseForward() {
        fun topAfter(degPerSec: Float): Double {
            val th = Math.toRadians(degPerSec * CarMotion.FRAME_MS / 1000.0)
            return 0.0 * Math.cos(th) - (-1.0) * Math.sin(th)   // the top point (0, -1), one frame later
        }
        assertTrue("forward: towards the nose, on the left", topAfter(CarMotion.degreesPerSecond(30f, false)) < 0)
        assertTrue("R: towards the tail, on the right", topAfter(CarMotion.degreesPerSecond(5f, true)) > 0)
    }
}
