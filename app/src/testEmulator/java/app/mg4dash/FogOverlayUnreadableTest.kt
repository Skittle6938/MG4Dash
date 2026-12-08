package app.mg4dash

import app.mg4dash.system.FogOverlay
import app.mg4dash.system.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * 08/12: SystemUI's ids unreadable for a moment must never switch the overlay off (the fog light button came back at
 * the next start of the head unit): unknown, left as it is, read again later. Only a real "does not fit" or the
 * driver's choice switches it off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FogOverlayUnreadableTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val SWI69 = Triple(0x7f0800b8, 0x7f0800ba, true)

    /** The overlay manager: its state and every change asked. */
    private class Fake(var on: Boolean?) : FogOverlay.OverlayAccess {
        val changes = mutableListOf<Boolean>()
        override fun enabled() = on
        override fun setEnabled(on: Boolean) { changes += on; this.on = on }
    }

    @Before fun setUp() {
        FogOverlay.resetForTests()
        Prefs(ctx).shortcutsMenu = true; Prefs(ctx).valetMode = false
    }
    @After fun tearDown() { FogOverlay.resetForTests() }

    @Test fun unreadableNeverSwitchesItOff() {
        val om = Fake(true); FogOverlay.overlay = om
        FogOverlay.retryMs = 60_000
        FogOverlay.readIds = { throw IllegalStateException("package manager busy") }
        assertNull(FogOverlay.fitsOrNull(ctx))
        FogOverlay.apply(ctx, "test")
        assertEquals("left as it is", emptyList<Boolean>(), om.changes)
        assertEquals(true, om.on)
    }

    @Test fun aFailureIsNotKept() {
        val reads = AtomicInteger()
        FogOverlay.readIds = { if (reads.incrementAndGet() == 1) throw IllegalStateException("busy") else SWI69 }
        assertNull(FogOverlay.fitsOrNull(ctx))
        assertEquals("read again", true, FogOverlay.fitsOrNull(ctx))
        // A real answer is kept
        assertEquals(true, FogOverlay.fitsOrNull(ctx))
        assertEquals(2, reads.get())
    }

    @Test fun readAgainLaterThenApplied() {
        val om = Fake(false); FogOverlay.overlay = om
        FogOverlay.retryMs = 20
        val reads = AtomicInteger()
        FogOverlay.readIds = { if (reads.incrementAndGet() < 3) throw IllegalStateException("busy") else SWI69 }
        FogOverlay.apply(ctx, "test")
        val end = System.currentTimeMillis() + 5_000
        while (om.changes.isEmpty() && System.currentTimeMillis() < end) Thread.sleep(10)
        assertEquals("enabled once SystemUI could be read", listOf(true), om.changes)
    }

    @Test fun aRealMismatchSwitchesItOff() {
        val om = Fake(true); FogOverlay.overlay = om
        // SWI173-like ids out of the overlay's range
        FogOverlay.readIds = { Triple(0x7f0801b6, 0x7f0801b8, true) }
        FogOverlay.apply(ctx, "test")
        assertEquals(listOf(false), om.changes)
    }

    @Test fun theDriversChoiceSwitchesItOffWithoutReading() {
        val om = Fake(true); FogOverlay.overlay = om
        FogOverlay.readIds = { throw IllegalStateException("busy") }
        Prefs(ctx).valetMode = true
        FogOverlay.apply(ctx, "maintenance")
        assertEquals(listOf(false), om.changes)
        Prefs(ctx).valetMode = false
    }

    @Test fun theLayoutKeepsTheRoomWhileUnknown() {
        FogOverlay.readIds = { throw IllegalStateException("busy") }
        assertTrue("unknown: the button's room kept", !FogOverlay.hides(ctx))
    }
}
