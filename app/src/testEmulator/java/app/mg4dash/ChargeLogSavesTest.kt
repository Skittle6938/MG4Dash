package app.mg4dash

import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargePoint
import app.mg4dash.energy.ChargeSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #111: the charge in progress written every 3 minutes at most, only when it changed, and at once when the power starts or stops. */
class ChargeLogSavesTest {
    /** One simulated second a step: [writes] counts what went to disk. */
    private class Run {
        var s = ChargeSession(id = 1, kind = ChargeKind.AC, start = 0, end = 0, open = true)
        var savedAt = 0L; var savedKey: ChargeSession? = ChargeLog.saveKey(s); var wasFlowing: Boolean? = null
        var writes = 0
        fun step(tick: Long, flowing: Boolean) {
            if (ChargeLog.saveDue(tick, savedAt, ChargeLog.saveKey(s), savedKey, flowing, wasFlowing)) {
                writes++; savedAt = tick; savedKey = ChargeLog.saveKey(s)
            }
            wasFlowing = flowing
        }
    }

    @Test fun anHourOfChargeThenAnHourPluggedInOnceDone() {
        val r = Run()
        // An hour at 7 kW: the kWh change every second, a point every 30 s
        for (i in 1..3600) {
            val t = i * 1000L
            val pts = if (i % 30 == 0) r.s.points + ChargePoint(t, 50f, 7f, 400f, 17f, i * 7f / 3600) else r.s.points
            r.s = r.s.copy(end = t, kwh = i * 7f / 3600, activeMs = t, points = pts)
            r.step(t, flowing = true)
        }
        val charging = r.writes
        // Done, still plugged in: only the end time moves, a point every 5 minutes
        for (i in 3601..7200) {
            val t = i * 1000L
            val pts = if (i % 300 == 0) r.s.points + ChargePoint(t, 80f, 0f, 400f, 0f, 7f) else r.s.points
            r.s = r.s.copy(end = t, points = pts)
            r.step(t, flowing = false)
        }
        val done = r.writes - charging
        println("charge log: $charging writes charging, $done plugged in once done (was 60 + 60)")
        // Every 3 minutes at most while charging
        assertTrue("charging $charging", charging <= 20)
        // Once at the stop, then only when a point is added
        assertTrue("done $done", done <= 13)
    }

    @Test fun thePowerStoppingIsWrittenAtOnce() {
        val r = Run()
        r.step(1000, flowing = true)
        val before = r.writes
        r.s = r.s.copy(end = 2000)
        r.step(2000, flowing = false)
        assertEquals(before + 1, r.writes)
    }

    @Test fun nothingChangedNothingWritten() {
        val r = Run()
        r.step(1000, flowing = false)
        for (i in 2..3600) { r.s = r.s.copy(end = i * 1000L); r.step(i * 1000L, flowing = false) }
        assertEquals(0, r.writes)
    }
}
