package app.mg4dash.props

import app.mg4dash.media.WheelLatch
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** C4: the car's source changes and the steering wheel's presses interleaved in any order. */
class WheelProps {
    /**
     * Deterministic interleavings: each press is acted on at most once (radio passage or fallback, never both), and
     * what the source callback reads is one press, whole, the last one.
     */
    @Test fun onePressActedOnOnceAndWhole() = runBlocking<Unit> {
        // Each step: 0 a press, 1 the source changes (radio or not), 2 the fallback of a press fires, 3 time passes
        checkAll(Props.config(), Arb.list(Arb.bind(Arb.int(0, 3), Arb.int(0, 2500), Arb.boolean()) { k, n, b -> Triple(k, n, b) }, 1..40)) { steps ->
            val latch = WheelLatch()
            var now = 0L
            val pressed = mutableListOf<WheelLatch.Press>()
            val acted = java.util.IdentityHashMap<WheelLatch.Press, Int>()
            for ((k, n, b) in steps) when (k) {
                0 -> pressed += WheelLatch.Press("app${n % 3}", now, if (n % 3 == 0) null else b, n % 2 == 0, b).also { latch.press(it) }
                1 -> latch.takeBack(b, now)?.let { p ->
                    // Whole: the very object of one press, the last one, less than 2 s old, with the radio
                    assertTrue("$steps", pressed.lastOrNull() === p && b && now - p.at < WheelLatch.BACK_MS)
                    acted[p] = (acted[p] ?: 0) + 1
                }
                2 -> pressed.getOrNull(n % maxOf(1, pressed.size))?.let { p -> if (latch.takeFallback(p)) {
                    assertTrue("$steps", pressed.last() === p)
                    acted[p] = (acted[p] ?: 0) + 1
                } }
                else -> now += n
            }
            acted.forEach { (p, times) -> assertEquals("$p in $steps", 1, times) }
        }
    }

    /** Real threads: the binder thread and the main thread race on the same press; it is taken exactly once. */
    @Test fun takenOnceAcrossThreads() = runBlocking<Unit> {
        checkAll(Props.config(2_000), Arb.int(0, 50)) { spin ->
            val latch = WheelLatch()
            val p = WheelLatch.Press("app", 0L, true, true, false)
            latch.press(p)
            val taken = AtomicInteger()
            val go = CountDownLatch(1)
            val a = Thread { go.await(); repeat(spin) { Thread.onSpinWait() }; if (latch.takeBack(true, 10L) != null) taken.incrementAndGet() }
            val b = Thread { go.await(); if (latch.takeFallback(p)) taken.incrementAndGet() }
            a.start(); b.start(); go.countDown(); a.join(); b.join()
            assertEquals(1, taken.get())
        }
    }
}
