package app.mg4dash

import app.mg4dash.car.CarBridge
import app.mg4dash.map.RainRadar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The beta review's fixes (12/12): update while driving, limits test, rain radar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ReviewFixesTest {
    private val c get() = RuntimeEnvironment.getApplication()

    @Test fun limitsTestPutsTheSetPointBack() {
        val tested = listOf(22f, 15f, 15.5f, 16f)
        assertTrue("stopped on 15.5 by a fan touch: put back", CarBridge.restoreAfterProbe(15.5f, tested, driverTemp = false))
        assertTrue("SWI69 reads 15.5 back as 15", CarBridge.restoreAfterProbe(15f, listOf(15.5f), driverTemp = false))
        assertFalse("the driver chose a set point: kept", CarBridge.restoreAfterProbe(15.5f, tested, driverTemp = true))
        assertFalse("already back to the driver's", CarBridge.restoreAfterProbe(20f, tested, driverTemp = false))
        assertFalse("unread: nothing sent blind", CarBridge.restoreAfterProbe(null, tested, driverTemp = false))
    }

    @Test fun radarKeptAcrossAPause() {
        val r = RainRadar(c)
        val at = RainRadar::class.java.getDeclaredField("frameAt").apply { isAccessible = true }
        val frame = RainRadar::class.java.getDeclaredField("frame").apply { isAccessible = true }
        frame.set(r, RainRadar.Frame("https://x", "/a", 1L)); at.setLong(r, System.currentTimeMillis())
        r.stop(free = false)
        assertTrue("kept: no new request within 10 min", at.getLong(r) != 0L && frame.get(r) != null)
        assertFalse(RainRadar.due(at.getLong(r), System.currentTimeMillis()))
        r.stop()
        assertEquals("the option off: dropped", 0L, at.getLong(r))
    }

    @Test fun updateInstallsWhileDriving() {
        assertTrue(app.mg4dash.system.InstallGate.updateAllowed(c))
    }
}
