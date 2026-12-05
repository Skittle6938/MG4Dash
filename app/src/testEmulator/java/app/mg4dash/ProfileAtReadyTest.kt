package app.mg4dash

import app.mg4dash.system.ProfileAtReady
import app.mg4dash.system.ProfileAtReady.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

/** #176/#177: the profile again at READY only after a real stop; the first READY sends the aids again. */
class ProfileAtReadyTest {
    private val min = 60_000L

    @Test fun firstReadyAfterTheStartSendsTheProfileAgain() {
        val w = ProfileAtReady.Watch()
        assertEquals(Decision.NONE, w.step(false, null, 0))
        assertEquals(Decision.NONE, w.step(false, null, 5_000))
        assertEquals(Decision.FIRST_READY, w.step(true, null, 30_000))
        assertEquals(Decision.NONE, w.step(true, null, 32_000))
    }

    @Test fun alreadyReadyWhenDashStartsNothingToCatchUp() {
        val w = ProfileAtReady.Watch()
        assertEquals(Decision.READY_AT_START, w.step(true, null, 0))
        assertEquals(Decision.NONE, w.step(true, null, 2_000))
        assertEquals(Decision.NONE, w.step(false, null, 10_000))
        assertEquals(Decision.SHORT_STOP, w.step(true, null, 70_000))
    }

    @Test fun shortStopKeepsTheProfile() {
        val w = ProfileAtReady.Watch()
        w.step(false, null, 0); w.step(true, null, 1_000)
        w.step(false, false, 10 * min)
        assertEquals(Decision.SHORT_STOP, w.step(true, null, 12 * min))
        assertEquals(2 * min, w.lastStopMs)
    }

    @Test fun moreThanThreeMinutesIsARealStop() {
        val w = ProfileAtReady.Watch()
        w.step(false, null, 0); w.step(true, null, 1_000)
        w.step(false, false, 10 * min)
        assertEquals(Decision.REAL_STOP, w.step(true, null, 13 * min))
    }

    @Test fun lockedMeanwhileIsARealStopEvenShort() {
        val w = ProfileAtReady.Watch()
        w.step(false, null, 0); w.step(true, null, 1_000)
        w.step(false, false, 10 * min)
        w.step(false, true, 10 * min + 20_000)
        w.step(false, false, 10 * min + 40_000)
        assertEquals(Decision.REAL_STOP, w.step(true, null, 11 * min))
        // The next short stop, not locked: short again
        w.step(false, false, 20 * min)
        assertEquals(Decision.SHORT_STOP, w.step(true, null, 21 * min))
    }

    @Test fun unknownReadingsChangeNothing() {
        val w = ProfileAtReady.Watch()
        w.step(false, null, 0); w.step(true, null, 1_000)
        w.step(false, null, 10 * min)
        assertEquals(Decision.NONE, w.step(null, null, 11 * min))
        assertEquals(Decision.SHORT_STOP, w.step(true, null, 12 * min))
    }
}
