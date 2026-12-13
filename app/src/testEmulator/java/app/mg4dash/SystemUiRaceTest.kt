package app.mg4dash

import app.mg4dash.system.SystemUiRace
import app.mg4dash.system.SystemUiRace.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** SystemUI restarted once when the boot's log shows it started before the overlays were registered (09/12). */
class SystemUiRaceTest {
    // The two lines as the car logged them at 17:14 on 09/12 ("-v monotonic")
    private val sysui = "     10.100  2672  2707 I ActivityManager: Start proc 2804:com.android.systemui/1000 for service com.android.systemui/.SystemUIService"
    private val commit = "     10.104  2672  2720 I commit_sys_config_file: [overlays,9]"
    private val other = "     10.050  2672  2707 I ActivityManager: Start proc 2700:com.android.phone/1001 for added application"

    private fun step(raced: Boolean? = true, on: Boolean = true, loaded: Boolean? = null, done: Boolean = false, maintenance: Boolean = false,
                     parked: Boolean? = true, ready: Boolean? = true, call: Boolean = false) =
        SystemUiRace.decide(raced, on, loaded, done, maintenance, parked, ready, call)

    @Test fun theRaceIsReadFromTheTwoLines() {
        val l = SystemUiRace.parse(sequenceOf(other, sysui, commit))
        assertEquals(10.100, l.sysuiStart!!, 0.0)
        assertEquals(10.104, l.overlaysCommit!!, 0.0)
        assertEquals(true, SystemUiRace.raced(l))
    }

    @Test fun overlaysFirstIsNoRace() {
        val first = "     10.454  2666  2713 I commit_sys_config_file: [overlays,9]"
        val later = "     10.532  2666  2701 I ActivityManager: Start proc 2797:com.android.systemui/1000 for service com.android.systemui/.SystemUIService"
        assertEquals(false, SystemUiRace.raced(SystemUiRace.parse(sequenceOf(first, later))))
        assertEquals(Step.NOTHING, step(raced = false))
    }

    /** A rotated events buffer keeps only a later commit (an overlay switched on after maintenance): not the boot's. */
    @Test fun linesLongAfterTheBootSayNothing() {
        val late = "    812.330  2666  2713 I commit_sys_config_file: [overlays,9]"
        assertNull(SystemUiRace.raced(SystemUiRace.parse(sequenceOf(sysui, late))))
    }

    @Test fun aLogWithoutTheLinesSaysNothing() {
        assertNull(SystemUiRace.raced(SystemUiRace.parse(sequenceOf(other, commit))))
        assertNull(SystemUiRace.raced(SystemUiRace.parse(sequenceOf(sysui))))
        assertNull(SystemUiRace.raced(SystemUiRace.parse(emptySequence())))
        assertEquals(Step.NOTHING, step(raced = null))
    }

    @Test fun onlyTheFirstStartCounts() {
        // SystemUI restarted later (by this very check): its new start is not the boot's
        val again = "    300.000  2672  2707 I ActivityManager: Start proc 9000:com.android.systemui/1000 for restart"
        assertEquals(true, SystemUiRace.raced(SystemUiRace.parse(sequenceOf(sysui, commit, again))))
        // Without the boot's own start (rotated away), a later one says nothing either way (09/12, review)
        assertNull(SystemUiRace.raced(SystemUiRace.parse(sequenceOf(commit, again))))
    }

    @Test fun raceInPRestarts() = assertEquals(Step.RESTART, step())

    @Test fun nothingWithoutAnOverlayEnabled() = assertEquals(Step.NOTHING, step(on = false))

    @Test fun nothingWhenSystemUiHasThemAnyway() {
        assertEquals(Step.NOTHING, step(loaded = true))
        assertEquals(Step.RESTART, step(loaded = false))
    }

    @Test fun onceABoot() = assertEquals(Step.NOTHING, step(done = true))

    @Test fun neverInMaintenance() = assertEquals(Step.NOTHING, step(maintenance = true))

    @Test fun notInPWaitsThenRestartsInP() {
        assertEquals(Step.WAIT, step(parked = false))
        assertEquals(Step.WAIT, step(parked = null))
        assertEquals(Step.RESTART, step(parked = true))
    }

    @Test fun preHeatNotReadyGearUnreadableRestarts() {
        // 13/12: pre-heat, the car not READY and the gear unreadable: it cannot move, a safe moment
        assertEquals(Step.RESTART, step(parked = null, ready = false))
        assertEquals("READY unreadable too: wait", Step.WAIT, step(parked = null, ready = null))
    }

    @Test fun drivingAwayInDThenPLongAfter() {
        // Gone in D at once: never given up, restarted at the first P, 20 min later or more
        assertEquals(Step.WAIT, step(parked = false, ready = true))
        assertEquals(Step.RESTART, step(parked = true, ready = true))
        assertEquals(SystemUiRace.POLL_MS, SystemUiRace.pause(0))
        assertEquals(SystemUiRace.SLOW_POLL_MS, SystemUiRace.pause(20 * 60_000L))
    }

    @Test fun unreadableWhileDrivingNeverRestarts() {
        // A read that failed (slow car link, bounded read expired) is never "not READY" nor "in P"
        assertEquals(Step.WAIT, step(parked = false, ready = null))
        assertEquals(Step.WAIT, step(parked = null, ready = null))
        assertEquals(Step.WAIT, step(parked = null, ready = true))
        assertEquals("lever read out of P: not safe whatever READY says", Step.WAIT, step(parked = false, ready = false))
    }

    @Test fun neverDuringACall() {
        assertEquals(Step.WAIT, step(call = true))
        assertEquals(Step.WAIT, step(call = true, parked = null, ready = false))
        assertEquals(Step.RESTART, step(call = false))
    }
}
