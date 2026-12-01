package app.mg4dash

import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargeRecorder
import app.mg4dash.energy.ChargeRecorder.Event
import app.mg4dash.energy.ChargeRecorder.Sample
import app.mg4dash.energy.ChargeSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The charge history's recorder (01/12/2026) with a simulated car: one sample a second, as ChargeLog gives them. */
class ChargeRecorderTest {
    private val t0 = 1_764_576_000_000L   // 1 Dec 2025, 08:00 UTC
    private val cap = 60f

    /** A simulated car: a pack at [volt] V, the % rising with the energy that goes in. */
    private inner class Car(var soc: Float, var status: Int = 0) {
        val rec = ChargeRecorder { cap }
        var now = t0
        var volt = 380f
        val events = mutableListOf<Event>()
        var dc = false
        /** [seconds] at [kw] (charge: into the battery; V2L: out of it). */
        fun run(seconds: Int, kw: Float, status: Int = this.status) {
            this.status = status
            repeat(seconds) {
                now += 1000
                val charging = app.mg4dash.car.VehicleState.isCharging(status) || status == 13
                val p = if (charging) kw else 0f
                val v2l = app.mg4dash.car.VehicleState.isDischargeMode(status)
                soc += (if (v2l) -p else p) / 3600f / cap * 100f
                val amp = (if (v2l) p else -p) * 1000f / volt
                rec.step(Sample(now, status, soc, volt, amp, dcGun = dc, lat = 48.8, lon = 2.3))?.let { events += it }
            }
        }
        fun sleep(seconds: Int, socAfter: Float) { now += seconds * 1000L; soc = socAfter }
        fun unplug(): Event? { now += 1000; return rec.step(Sample(now, 0, soc, volt, 0f)).also { if (it != null) events += it } }
    }

    private fun ended(c: Car): ChargeSession = (c.events.filterIsInstance<Event.Ended>().single()).session

    @Test fun slowChargeIsOneAcSession() {
        val c = Car(40f)
        c.run(5, 0f, status = 7)          // plugged in, not charging yet
        c.run(3600, 7f, status = 1)       // an hour at 7 kW
        c.run(60, 0f, status = 2)         // complete
        c.unplug()
        val s = ended(c)
        assertEquals(ChargeKind.AC, s.kind)
        assertEquals(7f, s.kwh, 0.05f)
        assertEquals(7f, s.kwMax, 0.1f)
        assertEquals(40f, s.socStart!!, 0.01f)
        assertEquals(40f + 7f / cap * 100f, s.socEnd!!, 0.1f)
        assertEquals(3600f, s.activeMs / 1000f, 5f)
        // A point every 30 s, plus the changes of state
        assertTrue("${s.points.size} points", s.points.size in 120..130)
        assertFalse(s.partial); assertFalse(s.open)
    }

    @Test fun fastChargeIsDcWithItsTenToEighty() {
        val c = Car(8f)
        c.dc = true
        c.run(2, 0f, status = 5)
        // 100 kW from 8 to 85 %: 46.2 kWh, 27.7 min; 10 → 80 %: 42 kWh, 25.2 min
        while (c.soc < 85f) c.run(1, 100f, status = 10)
        c.unplug()
        val s = ended(c)
        assertEquals(ChargeKind.DC, s.kind)
        assertEquals(25.2f, s.tenToEighty!!, 0.2f)
        // A point every 5 s
        assertTrue(s.points.size > 300)
    }

    @Test fun tenToEightyNeedsTheWholeRange() {
        val c = Car(20f); c.dc = true
        while (c.soc < 85f) c.run(1, 100f, status = 10)
        c.unplug()
        assertNull(ended(c).tenToEighty)
    }

    @Test fun v2lCountsTheEnergyGivenOut() {
        val c = Car(80f)
        c.run(3, 0f, status = 11)
        c.run(1800, 2f, status = 13)      // half an hour at 2 kW
        c.run(3, 0f, status = 14)
        c.unplug()
        val s = ended(c)
        assertEquals(ChargeKind.V2L, s.kind)
        assertEquals(1f, s.kwh, 0.02f)
        assertTrue(s.socEnd!! < s.socStart!!)
    }

    @Test fun stoppedThenRestartedStaysOneSession() {
        val c = Car(30f)
        c.run(600, 7f, status = 1)
        c.run(600, 0f, status = 8)        // stopped
        c.run(600, 7f, status = 1)        // started again
        c.unplug()
        assertEquals(1, c.events.filterIsInstance<Event.Ended>().size)
        assertEquals(1, c.events.filterIsInstance<Event.Started>().size)
        val s = ended(c)
        assertEquals(7f * 1200 / 3600, s.kwh, 0.05f)
        assertEquals(1200f, s.activeMs / 1000f, 5f)
        assertEquals(1800f, s.durationMs / 1000f, 5f)
    }

    @Test fun scheduledChargeWaitsFlatInTheSameSession() {
        val c = Car(30f)
        c.run(2 * 3600, 0f, status = 9)   // waiting for the night
        c.run(3600, 7f, status = 1)
        c.unplug()
        val s = ended(c)
        assertTrue(s.points.take(200).all { it.kw < 0.01f })
        assertEquals(7f, s.kwh, 0.05f)
    }

    @Test fun aSleepingScreenGivesADashedGapFromThePercent() {
        val c = Car(40f)
        c.run(600, 7f, status = 1)
        val before = c.soc
        c.sleep(3 * 3600, before + 30f)   // asleep 3 h, 30 % more
        c.run(60, 7f, status = 1)
        c.unplug()
        val s = ended(c)
        assertTrue(s.partial)
        val gap = s.points.single { it.gap }
        assertEquals(before + 30f, gap.soc, 0.2f)
        // 30 % of 60 kWh during the gap, plus the 11 minutes measured
        assertEquals(18f + 7f * 660 / 3600, s.kwh, 0.1f)
    }

    @Test fun unpluggedWhileAsleepEndsAtTheLastPercent() {
        val c = Car(40f)
        c.run(600, 7f, status = 1)
        c.sleep(5 * 3600, 90f)
        c.unplug()
        val s = ended(c)
        assertEquals(90f, s.socEnd!!, 0.01f)
        assertTrue(s.partial)
        assertTrue(s.points.last().gap)
        // Ended at a time estimated from the last power: (90 − 41.7) % of 60 kWh at 7 kW ≈ 4 h 08, not at the unplugging seen
        val h = (s.end - s.start) / 3_600_000f
        assertTrue("$h h", h in 4f..4.5f)
    }

    @Test fun aRestartOfMg4DashContinuesTheSession() {
        val c = Car(40f)
        c.run(600, 7f, status = 1)
        val saved = c.rec.current!!
        // MG4Dash restarted: a new recorder takes the saved session back
        val c2 = Car(c.soc, status = 1)
        c2.now = c.now + 5_000
        c2.rec.resume(saved)
        c2.run(600, 7f, status = 1)
        c2.unplug()
        val s = ended(c2)
        assertEquals(saved.id, s.id)
        assertEquals(7f * 1200 / 3600, s.kwh, 0.05f)
        assertTrue(c2.events.none { it is Event.Started })
    }

    @Test fun aPlugInWithoutChargeIsDropped() {
        val c = Car(50f)
        c.run(120, 0f, status = 7)
        c.run(60, 7f, status = 1)          // 0.12 kWh
        assertTrue(c.unplug() is Event.Dropped)
    }

    @Test fun nothingWhileUnplugged() {
        val c = Car(50f)
        c.run(30, 0f, status = 0)
        assertTrue(c.events.isEmpty())
        assertNull(c.rec.current)
    }

    @Test fun aSessionSeenSlowThenFastBecomesDc() {
        val c = Car(20f)
        c.run(10, 0f, status = 5)
        c.run(60, 50f, status = 10)
        c.unplug()
        assertEquals(ChargeKind.DC, ended(c).kind)
    }

    @Test fun theCostFollowsThePriceTheTotalOrFree() {
        val s = ChargeSession(1L, ChargeKind.DC, 0L, 1L, kwh = 40f)
        assertNull(s.cost)
        assertEquals(20f, s.copy(price = 0.5f).cost!!, 0.001f)
        assertEquals(17.08f, s.copy(price = 0.5f, paid = 17.08f).cost!!, 0.001f)
        assertEquals(0.427f, s.copy(paid = 17.08f).pricePerKwh!!, 0.001f)
        assertEquals(0f, s.copy(free = true, price = 0.5f).cost!!, 0.001f)
        assertNull(s.copy(kind = ChargeKind.V2L, price = 0.5f).cost)
        // Slow charge: billed on the kWh taken at the plug when measured
        assertEquals(11f, ChargeSession(1L, ChargeKind.AC, 0L, 1L, kwh = 10f, gridKwh = 11f, price = 1f).cost!!, 0.001f)
        assertNotNull(s.copy(price = 0.5f).pricePerKwh)
    }
}
