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

    private fun step(raced: Boolean? = true, on: Boolean = true, done: Boolean = false, maintenance: Boolean = false) =
        SystemUiRace.decide(raced, on, done, maintenance)

    private fun sysuiAt(t: String) = "$t  2672  2707 I ActivityManager: Start proc 2804:com.android.systemui/1000 for service com.android.systemui/.SystemUIService"
    private fun commitAt(t: String) = "$t  2672  2720 I commit_sys_config_file: [overlays,9]"
    /** The race read with the commit at [commit] and SystemUI's start [gapMs] after it (negative: before). */
    private fun racedAt(gapMs: Int, commit: Double = 10.300): Boolean? {
        val s = String.format(java.util.Locale.US, "%12.3f", commit + gapMs / 1000.0)
        val c = String.format(java.util.Locale.US, "%12.3f", commit)
        return SystemUiRace.raced(SystemUiRace.parse(sequenceOf(commitAt(c), sysuiAt(s))))
    }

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

    /** 14/12: SystemUI started just after the overlays' registration is a race too, under 25 ms (13/12 16:51: 4 ms). */
    @Test fun theMarginAroundTheRegistration() {
        assertEquals(true, racedAt(-4))   // 09/12 17:14
        assertEquals(true, racedAt(4))    // 13/12 16:51
        assertEquals(true, racedAt(19))   // 13/12 21:56
        assertEquals(true, racedAt(24))
        assertEquals(false, racedAt(25))  // the limit: not a race
        assertEquals(false, racedAt(37))  // 13/12 13:17
        assertEquals(false, racedAt(66))
        assertEquals(false, racedAt(122)) // 14/12 06:44
        assertEquals(false, racedAt(250))
    }

    /** The clock set (2019 → 2026) shifts "-v monotonic" by about -2.5e8 s: both lines then read against each other. */
    @Test fun negativeTimesReadRelativeToEachOther() {
        // 13/12 13:10, as MG4Dash logged it: SystemUI 67 ms before the registration
        val l = SystemUiRace.parse(sequenceOf(commitAt("-250863016.241"), sysuiAt("-250863016.308")))
        assertEquals(true, SystemUiRace.raced(l))
        assertEquals(-67L, SystemUiRace.gapMs(l))
        assertEquals(true, racedAt(4, commit = -250863016.241))
        assertEquals(false, racedAt(37, commit = -250863016.241))
    }

    @Test fun timesThatDoNotFitTogetherSayNothing() {
        // One shifted by the clock and not the other
        assertNull(SystemUiRace.raced(SystemUiRace.parse(sequenceOf(commitAt("10.300"), sysuiAt("-250863016.308")))))
        // Both shifted but minutes apart: one of them is not the boot's
        val l = SystemUiRace.parse(sequenceOf(commitAt("-250862400.000"), sysuiAt("-250863016.308")))
        assertNull(SystemUiRace.raced(l))
        assertNull(SystemUiRace.gapMs(l))
    }

    /** SystemUI's memory map is unreadable on the car: a race restarts whatever it says. */
    @Test fun theMemoryMapIsNoCondition() = assertEquals(Step.RESTART, step())

    @Test fun onceABoot() = assertEquals(Step.NOTHING, step(done = true))

    @Test fun neverInMaintenance() = assertEquals(Step.NOTHING, step(maintenance = true))

    @Test fun raceFoundWhileDrivingOrInACallRestartsAtOnce() {
        // 13/12, the owner: as soon as possible, no need for P; nothing about the gear, READY or a call is read
        assertEquals(Step.RESTART, step())
    }

    @Test fun secondTimeInTheSameBootDoesNothing() = assertEquals(Step.NOTHING, step(done = true))
}
