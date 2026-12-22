package app.mg4dash

import android.os.Looper
import app.mg4dash.car.CarBridge
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The air direction (idea from #251): shown at once, a touch alone sent at once, quick touches sending only the last
 * choice a second after the last one, so that stepping through the directions does not move the flaps at each step.
 */
@RunWith(RobolectricTestRunner::class)
class AirDirectionSettleTest {
    private val sent = CopyOnWriteArrayList<Int>()
    /** The other tests share this car: AUTO left on hid the fan bar they touch. */
    private val before = CarBridge.state.value

    @Before fun hook() {
        CarBridge.resetDirectionForTest()
        CarBridge.testDirectionSent = { sent += it }
    }
    @After fun unhook() { CarBridge.testDirectionSent = null; CarBridge.resetDirectionForTest(); CarBridge.testState { before } }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun touch(v: Int) = CarBridge.setFanDirection(v)

    @Test fun aTouchAloneIsSentAtOnce() {
        touch(2)
        assertEquals(listOf(2), sent.toList())
        pass(3_000)
        assertEquals(listOf(2), sent.toList())
    }

    @Test fun quickTouchesSendTheFirstAndTheLast() {
        touch(1); pass(300); touch(2); pass(300); touch(3); pass(300); touch(4)
        assertEquals("shown at once", 4, CarBridge.state.value.fanDirection)
        assertEquals(listOf(1), sent.toList())
        pass(CarBridge.DIR_SETTLE_MS - 100)
        assertEquals("the last waits a second after the last touch", listOf(1), sent.toList())
        pass(200)
        assertEquals(listOf(1, 4), sent.toList())
    }

    @Test fun slowTouchesToo() {
        touch(1); pass(900); touch(2); pass(900); touch(3)
        assertEquals(listOf(1), sent.toList())
        pass(1_100)
        assertEquals(listOf(1, 3), sent.toList())
    }

    @Test fun touchesFurtherApartAreEachAlone() {
        touch(1); pass(1_200); touch(2)
        assertEquals(listOf(1, 2), sent.toList())
        pass(2_000)
        assertEquals(listOf(1, 2), sent.toList())
    }

    @Test fun autoDropsTheOneWaiting() {
        touch(1); pass(300); touch(2)
        CarBridge.toggleAuto()
        pass(2_000)
        assertEquals(listOf(1), sent.toList())
    }

    @Test fun theTemperatureDoesNot() {
        touch(1); pass(300); touch(2)
        CarBridge.stepTemp(1)
        pass(2_000)
        assertEquals(listOf(1, 2), sent.toList())
    }

    @Test fun aProfileSendsItsOwnAtOnce() {
        touch(1); pass(300); touch(2)
        CarBridge.withProfileRequest(kotlinx.coroutines.Job(), { false }) { touch(5) }
        assertEquals(listOf(1, 5), sent.toList())
        pass(2_000)
        assertEquals(listOf(1, 5), sent.toList())
        assertEquals(5, CarBridge.state.value.fanDirection)
    }
}
