package app.mg4dash

import android.os.Looper
import app.mg4dash.car.CarProps
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * #193: a car read stuck in the car service (CarPropertyManager → CarService → VHAL, a binder call with no time limit)
 * must never freeze the home. On the main thread every read is waited for a bounded time, then left aside.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarReadsMainThreadTest {
    private val release = CountDownLatch(1)
    private var saved = 0L

    @Before fun short() { saved = CarProps.mainWaitMs; CarProps.mainWaitMs = 100 }
    @After fun reset() { release.countDown(); CarProps.mainWaitMs = saved; waitUntil { (1..20).none { CarProps.stuckOn(it) } } }

    private fun stuckRead(): Int? { release.await(); return 7 }

    private fun waitUntil(cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!cond() && System.currentTimeMillis() < end) Thread.sleep(10)
    }

    @Test fun theTestRunsOnTheMainThread() {
        assertEquals(Looper.getMainLooper(), Looper.myLooper())
    }

    @Test fun aStuckReadOnTheMainThreadGivesUpWithinTheBound() {
        val t0 = System.currentTimeMillis()
        assertNull(CarProps.bounded(1) { stuckRead() })
        val took = System.currentTimeMillis() - t0
        assertTrue("main thread held $took ms", took < 1_000)
        assertTrue(CarProps.stuckOn(1))
    }

    @Test fun theStuckPropertyIsNotAskedAgainUntilItAnswers() {
        val asked = AtomicInteger()
        assertNull(CarProps.bounded(2) { asked.incrementAndGet(); stuckRead() })
        val t0 = System.currentTimeMillis()
        repeat(50) { assertNull(CarProps.bounded(2) { asked.incrementAndGet(); 1 }) }
        assertTrue("left aside: answered at once", System.currentTimeMillis() - t0 < 200)
        assertEquals(1, asked.get())
        // It answers: asked again as usual
        release.countDown()
        waitUntil { !CarProps.stuckOn(2) }
        assertFalse(CarProps.stuckOn(2))
        assertEquals(5, CarProps.bounded(2) { 5 })
    }

    @Test fun otherPropertiesStillReadWhileOneIsStuck() {
        assertNull(CarProps.bounded(3) { stuckRead() })
        assertEquals(42, CarProps.bounded(4) { 42 })
        assertEquals("x", CarProps.bounded(5) { "x" })
    }

    @Test fun pastTheStuckLimitTheMainThreadAsksNothingMore() {
        for (id in 6 until 6 + CarProps.MAX_STUCK) assertNull(CarProps.bounded(id) { stuckRead() })
        val asked = AtomicInteger()
        val t0 = System.currentTimeMillis()
        assertNull(CarProps.bounded(19) { asked.incrementAndGet(); 1 })
        assertEquals(0, asked.get())
        assertTrue(System.currentTimeMillis() - t0 < 100)
        // One answers: reads come back
        release.countDown()
        waitUntil { (6 until 6 + CarProps.MAX_STUCK).none { CarProps.stuckOn(it) } }
        assertEquals(1, CarProps.bounded(19) { 1 })
    }

    @Test fun aQuickReadOnTheMainThreadGivesItsValue() {
        assertEquals(12, CarProps.bounded(20) { 12 })
        assertNull(CarProps.bounded(20) { null as Int? })
        assertFalse(CarProps.stuckOn(20))
    }

    @Test fun offTheMainThreadAReadWaitsAsLongAsItTakes() {
        var got: Int? = null
        val done = CountDownLatch(1)
        Thread {
            got = CarProps.bounded(11) { Thread.sleep(300); 9 }
            done.countDown()
        }.start()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(9, got)
        assertFalse(CarProps.stuckOn(11))
    }

    @Test fun readyAndGearAreBoundedToo() {
        // Their own keys, never a car property's
        assertTrue(app.mg4dash.car.ReadyState.READY_READ < 0 && app.mg4dash.car.ReadyState.GEAR_READ < 0)
        assertTrue(app.mg4dash.car.ReadyState.READY_READ != app.mg4dash.car.ReadyState.GEAR_READ)
    }
}
