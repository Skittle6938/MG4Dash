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

/** The beta review's fixes (12/12): update while driving, limits test, rain radar, the minor items. */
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
        assertTrue(app.mg4dash.system.InstallGate.allowed(c))
    }

    @Test fun tripWaitsForTheOdometer() {
        assertTrue("first pass, km unread: wait", app.mg4dash.energy.EnergyMonitor.waitForKm(null, 1_000L))
        assertTrue(app.mg4dash.energy.EnergyMonitor.waitForKm(1_000L, 30_000L))
        assertFalse("a minute without it: decided without", app.mg4dash.energy.EnergyMonitor.waitForKm(1_000L, 61_000L))
    }

    @Test fun maintenanceWritesNothing() {
        val p = c.getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE)
        p.edit().clear().putBoolean("valet_mode", true).commit()
        try {
            app.mg4dash.system.Prefs(c).tripByDefault
            assertFalse("trip_default not written", p.contains("trip_default"))
            CarBridge.markDisplayOff(p, true, boot = 1)
            assertFalse("screen-off flag not written", CarBridge.restoreDisplayAtStart(p, boot = 1))
        } finally { p.edit().clear().commit() }
    }

    @Test fun overlayInstallOnceAtATime() {
        assertTrue(app.mg4dash.system.Overlays.stillInstalling(1_000L, 2_000L))
        assertFalse(app.mg4dash.system.Overlays.stillInstalling(null, 2_000L))
        assertFalse("stuck install: tried again", app.mg4dash.system.Overlays.stillInstalling(0L, app.mg4dash.system.Overlays.INSTALL_WAIT_MS))
    }

    @Test fun nonStandardInstalledNameStillOffered() {
        assertTrue(app.mg4dash.system.Updater.isNewer("2.2.5", "2.2.5-beta9-debug"))
        assertTrue(app.mg4dash.system.Updater.isNewer("2.2.6-beta1", "2.2.5.dev"))
        assertFalse(app.mg4dash.system.Updater.isNewer("2.2.5-beta9", "2.2.5-beta9-debug"))
        assertFalse("a remote tag that is not a version: never offered", app.mg4dash.system.Updater.isNewer("latest", "2.2.5"))
    }

    @Test fun radarBacksOff() {
        assertEquals(0L, RainRadar.backoff(0))
        assertEquals(30_000L, RainRadar.backoff(1))
        assertEquals(60_000L, RainRadar.backoff(2))
        assertEquals(RainRadar.REFRESH_MS, RainRadar.backoff(20))
    }

    @Test fun fmCountryChecksEvery30s() {
        assertTrue(app.mg4dash.system.FmCountry.checkDue(0L, 5_000L))
        assertFalse(app.mg4dash.system.FmCountry.checkDue(5_000L, 6_000L))
        assertTrue(app.mg4dash.system.FmCountry.checkDue(5_000L, 35_000L))
    }

    @Test fun climatePowerNotSentTwice() {
        assertTrue(CarBridge.legacyPowerSkip(true, true))
        assertFalse(CarBridge.legacyPowerSkip(false, true))
        assertFalse("unread: sent", CarBridge.legacyPowerSkip(null, false))
    }

}
