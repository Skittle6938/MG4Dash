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
                     parked: Boolean? = true, call: Boolean = false, waited: Long = 0L) =
        SystemUiRace.decide(raced, on, loaded, done, maintenance, parked, call, waited)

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
        assertEquals(Step.WAIT, step(parked = false, waited = 0))
        assertEquals(Step.WAIT, step(parked = null, waited = 60_000))
        assertEquals(Step.RESTART, step(parked = true, waited = 120_000))
    }

    @Test fun neverDuringACall() {
        assertEquals(Step.WAIT, step(call = true, waited = 10_000))
        assertEquals(Step.GIVE_UP, step(call = true, waited = SystemUiRace.WAIT_P_MS))
    }

    @Test fun notInPUntilTheEndGivesUp() {
        assertEquals(Step.WAIT, step(parked = false, waited = SystemUiRace.WAIT_P_MS - 1))
        assertEquals(Step.GIVE_UP, step(parked = false, waited = SystemUiRace.WAIT_P_MS))
    }
}
