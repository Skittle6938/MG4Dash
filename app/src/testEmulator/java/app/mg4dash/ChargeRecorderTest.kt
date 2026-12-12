package app.mg4dash

import app.mg4dash.car.VehicleState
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

    /** A simulated car: a pack at [volt] V, the % following the energy that goes in or out. */
    private inner class Car(var soc: Float, var status: Int = 0) {
        val rec = ChargeRecorder { cap }
        var now = t0
        var volt = 380f
        val events = mutableListOf<Event>()
        var dc = false
        /** V2L switched on by its button (the state may stay 11, "adapter in"). */
        var v2lButton = false
        val odometer = 12_000
        /**
         * [seconds] at [kw] while the car charges (into the battery) or V2L is on (out of it), and [draw], the car's own
         * use, out of the battery all the time.
         */
        fun run(seconds: Int, kw: Float, status: Int = this.status, draw: Float = 0f) {
            this.status = status
            repeat(seconds) {
                now += 1000
                val v2l = VehicleState.isDischargeMode(status)
                val on = if (v2l) status == 13 || v2lButton else VehicleState.isCharging(status)
                val p = if (on) kw else 0f
                val out = (if (v2l) p else -p) + draw
                soc -= out / 3600f / cap * 100f
                rec.step(Sample(now, status, soc, volt, out * 1000f / volt, dcGun = dc, odometer = odometer, lat = 48.8, lon = 2.3,
                    discharging = v2l && on))?.let { events += it }
            }
        }
        fun sleep(seconds: Int, socAfter: Float) { now += seconds * 1000L; soc = socAfter }
        fun unplug(): Event? { now += 1000; return rec.step(Sample(now, 0, soc, volt, 0f)).also { if (it != null) events += it } }
    }

    private fun ended(c: Car): ChargeSession = (c.events.filterIsInstance<Event.Ended>().single()).session

    @Test fun slowChargeIsOneAcSession() {
        val c = Car(40f)
        c.run(5, 0f, status = 7)          // plugged in, not charging yet
        assertNull("no session before the charge starts", c.rec.current)
        c.run(3600, 7f, status = 1)       // an hour at 7 kW
        c.run(60, 0f, status = 2)         // complete
        c.unplug()
        val s = ended(c)
        assertEquals(ChargeKind.AC, s.kind)
        assertEquals(7f, s.kwh, 0.05f)
        assertEquals(7f, s.kwMax, 0.1f)
        assertEquals(40f, s.socStart!!, 0.02f)
        assertEquals(40f + 7f / cap * 100f, s.socEnd!!, 0.1f)
        assertEquals(3600f, s.activeMs / 1000f, 5f)
        // Ended when the charge did, not at the unplugging a minute later
        assertEquals(3600f, s.durationMs / 1000f, 10f)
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

    /** the owner, 01/12/2026: the V2L adapter in, nothing until V2L is switched on; switched off, the session ends there. */
    @Test fun v2lStartsWhenSwitchedOnAndEndsWhenSwitchedOff() {
        val c = Car(80f)
        c.run(120, 0f, status = 11, draw = 0.3f)    // adapter in, V2L off
        assertNull(c.rec.current)
        c.v2lButton = true
        c.run(10, 0f, status = 11, draw = 0.3f)     // switched on, nothing plugged into it yet: started
        assertNotNull(c.rec.current)
        c.run(600, 2f, status = 13, draw = 0.3f)    // 10 min at 2 kW
        c.v2lButton = false
        c.run(1800, 0f, status = 14, draw = 0.3f)   // switched off, the adapter left in: the car's own use is not V2L
        c.unplug()
        val s = ended(c)
        assertEquals(ChargeKind.V2L, s.kind)
        assertEquals((2.3f * 600 + 0.3f * 8) / 3600, s.kwh, 0.01f)
        assertEquals(610f, s.durationMs / 1000f, 15f)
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

    /** the owner, 01/12/2026: plugged in outside the charging hours, nothing until the charge starts, then no flat start. */
    @Test fun aScheduledChargeStartsWhenItsHoursCome() {
        val c = Car(30f)
        c.run(2 * 3600, 0f, status = 9)   // waiting for the night
        assertNull(c.rec.current)
        assertTrue(c.events.isEmpty())
        c.run(3600, 7f, status = 1)
        c.unplug()
        assertEquals(1, c.events.filterIsInstance<Event.Started>().size)
        val s = ended(c)
        assertTrue("starts at the power: ${s.points.first().kw}", s.points.take(5).all { it.kw > 6.5f })
        assertEquals(3600f, s.durationMs / 1000f, 10f)
        assertEquals(7f, s.kwh, 0.05f)
        assertEquals(30f, s.socStart!!, 0.02f)
    }

    @Test fun pluggedInWithoutChargingIsNoSession() {
        val c = Car(50f)
        c.run(600, 0f, status = 7, draw = 0.4f)    // connected, not charging, the car's own use
        c.run(2, 7f, status = 1)                    // two seconds of power: not sure yet
        c.run(600, 0f, status = 8)
        assertNull(c.rec.current)
        assertNull(c.unplug())
        assertTrue(c.events.isEmpty())
    }

    @Test fun aMomentsReadingStartsOrStopsNothing() {
        val c = Car(50f)
        c.run(60, 0f, status = 7)
        c.run(1, 7f, status = 1); c.run(60, 0f, status = 7)
        assertNull(c.rec.current)
        c.run(600, 7f, status = 1)
        c.run(1, 0f, status = 1)                    // one reading at 0 while charging
        c.run(600, 7f, status = 1)
        c.unplug()
        val s = ended(c)
        assertTrue("no drop in the middle", s.points.drop(1).dropLast(1).none { it.kw < 6f })
    }

    @Test fun aPauseIsFlatAndTheRestartSteep() {
        val c = Car(30f)
        c.run(600, 7f, status = 1)
        c.run(3600, 0f, status = 8)       // stopped for an hour
        c.run(600, 7f, status = 1)
        c.unplug()
        val s = ended(c)
        val pause = s.points.filter { it.t in 610_000L..4_190_000L }
        assertTrue("a point every 5 min while paused: ${pause.size}", pause.size in 10..16)
        assertTrue(pause.all { it.kw < 0.3f })
        // Flat until the restart: the line does not slope across the pause
        val restart = s.points.indexOfFirst { it.t > 4_190_000L && it.kw > 6f }
        assertTrue(s.points[restart].t - s.points[restart - 1].t <= 5_000L)
        assertTrue(s.points[restart - 1].kw < 0.3f)
        assertEquals(7f * 1200 / 3600, s.kwh, 0.05f)
    }

    /** The charge done, the car left plugged in for hours: the session ends with the charge, and its kWh then. */
    @Test fun theTimeLeftPluggedInIsNotPartOfIt() {
        val c = Car(40f)
        c.run(1800, 7f, status = 1)
        c.run(4 * 3600, 0.2f, status = 3)  // a trickle, below a charge's power
        c.unplug()
        val s = ended(c)
        assertEquals(3.5f, s.kwh, 0.05f)
        assertEquals(1800f, s.durationMs / 1000f, 15f)
        assertTrue("${s.points.size} points", s.points.size < 70)
        assertTrue("the drop at its end", s.points.last().kw < 0.3f)
        assertEquals(s.points.last().soc, s.socEnd!!, 0.001f)
    }

    /** Plugged in waiting, the screen asleep through the night's charge: the session afterwards, from the %, dashed. */
    @Test fun chargedWhileTheScreenSlept() {
        val c = Car(30f)
        c.run(60, 0f, status = 9)          // waiting for its hours
        val lastSeen = c.now
        c.sleep(9 * 3600, 70f)            // asleep; 40 % gained meanwhile
        c.run(60, 0f, status = 2)          // awake, the charge done
        assertTrue(c.events.single() is Event.Started)
        c.unplug()
        val s = ended(c)
        assertEquals(ChargeKind.AC, s.kind)
        assertTrue(s.partial)
        assertTrue(s.points.any { it.gap })
        assertEquals(24f, s.kwh, 0.05f)    // 40 % of 60 kWh
        assertEquals(30f, s.socStart!!, 0.01f); assertEquals(70f, s.socEnd!!, 0.01f)
        // From the last moment seen, for as long as 24 kWh take at 7 kW
        assertEquals(lastSeen, s.start)
        assertEquals(24f / 7f, s.durationMs / 3_600_000f, 0.02f)
    }

    @Test fun stillChargingWhenTheScreenWakes() {
        val c = Car(30f)
        c.run(60, 0f, status = 9)
        c.sleep(2 * 3600, 40f)            // 10 % meanwhile, still charging
        val woke = c.now + 1000
        c.run(600, 7f, status = 1)
        c.unplug()
        val s = ended(c)
        // Started as long before the waking as 6 kWh take at the power then
        assertEquals(6f / 7f, (woke - s.start) / 3_600_000f, 0.02f)
        assertEquals(6f + 7f * 600 / 3600, s.kwh, 0.05f)
    }

    /** the owner's slow charges: the car switched off by the option just after the start, woken in the morning. */
    @Test fun switchedOffJustAfterTheStart() {
        val c = Car(30f)
        c.run(60, 0f, status = 7)
        c.run(10, 7f, status = 1)
        c.run(3, 0f, status = 1)              // going to sleep: nothing read as flowing
        val asleep = c.now
        c.sleep(8 * 3600, 70f)
        c.run(60, 0f, status = 2)             // awake, the charge done
        c.unplug()
        val s = ended(c)
        assertEquals(24f, s.kwh, 0.1f)
        // From where it went to sleep, for as long as 24 kWh take at the power seen
        assertEquals(24f / 7f, (s.end - asleep) / 3_600_000f, 0.05f)
        // Flat and dashed, not a slope up from nothing across the night
        val g = s.points.filter { it.gap }
        assertTrue("${g.map { it.kw }}", g.size == 2 && g.all { it.kw > 6.5f })
    }

    @Test fun asleepWhilePausedIsNotAGap() {
        val c = Car(40f)
        c.run(600, 7f, status = 1)
        c.run(60, 0f, status = 8)
        c.sleep(3 * 3600, c.soc)
        c.run(600, 7f, status = 1)
        c.unplug()
        val s = ended(c)
        assertFalse(s.partial)
        assertTrue(s.points.none { it.gap })
        assertEquals(7f * 1200 / 3600, s.kwh, 0.05f)
        // Flat until the waking, then rising at once
        val restart = s.points.indexOfFirst { it.t > 700_000L && it.kw > 6f }
        assertTrue(s.points[restart].t - s.points[restart - 1].t <= 5_000L)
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
