package app.mg4dash

import app.mg4dash.system.MainWatch
import app.mg4dash.system.Rescue
import app.mg4dash.system.RescueLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 08/12: the main thread blocked for more than 20 s as the home, screen on, not in maintenance: MG4Dash Rescue asked to
 * check at once, once per stall. A legitimate short stall (start, a picture decoded) never asks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MainWatchAlertTest {
    /** The watch's looks, every 5 s, over a stall of [stallS] seconds then free again; the alerts it sent. */
    private fun run(stallS: Int, alarm: MainWatch.Alarm = MainWatch.Alarm(), home: Boolean = true, screenOn: Boolean = true): Int {
        var alerts = 0
        var t = 5
        while (t <= stallS) { if (alarm.step(t * 1000L, { home }, { screenOn })) alerts++; t += 5 }
        if (alarm.step(1000L, { home }, { screenOn })) alerts++
        return alerts
    }

    @Test fun aStallOf25sAlerts() = assertEquals(1, run(25))

    @Test fun aStallOf15sDoesNot() = assertEquals(0, run(15))

    @Test fun exactly20sDoesNot() = assertEquals(0, run(20))

    @Test fun oncePerStall() {
        assertEquals("a long freeze: one alert", 1, run(300))
        val alarm = MainWatch.Alarm()
        assertEquals(1, run(60, alarm))
        assertEquals("a new stall after it ended: again", 1, run(60, alarm))
    }

    @Test fun neverInMaintenanceNorScreenOff() {
        assertEquals(0, run(120, home = false))
        assertEquals(0, run(120, screenOn = false))
    }

    @Test fun theScreenComingOnDuringTheStallAlerts() {
        val alarm = MainWatch.Alarm()
        assertFalse(alarm.step(25_000, { true }, { false }))
        assertTrue(alarm.step(30_000, { true }, { true }))
        assertFalse(alarm.step(35_000, { true }, { true }))
    }

    @Test fun theAlertIsTheRescuesWatchAtOnce() {
        val i = MainWatch.alert()
        assertEquals("app.mg4dash.rescue.CHECK", i.action)
        assertEquals(Rescue.PKG, i.`package`)
        assertEquals("watch", i.getStringExtra("mode"))
        assertEquals(0L, i.getLongExtra("delay_ms", -1))
    }

    @Test fun watchedByTheRescueOnlyAsTheHome() {
        assertTrue(RescueLink.wanted("1"))
        for (w in listOf("0", "auto", null)) assertFalse("$w", RescueLink.wanted(w))
    }
}
