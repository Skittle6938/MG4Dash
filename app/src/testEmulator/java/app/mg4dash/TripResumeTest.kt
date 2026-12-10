package app.mg4dash

import app.mg4dash.energy.TripLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #205: a trip split in two by a restart of MG4Dash during the drive; a real new start still opens a new trip. */
class TripResumeTest {
    private val now = 1_765_000_000_000L
    private val saved = TripLog.Trip(now - 40 * 60_000L, now - 20_000L, 12_000, 12_035, 35.4f, 5.1f, 80, 72, null, null)
    private val bootAt = now - 3 * 3_600_000L

    @Test fun restartDuringTheDriveGoesOn() =
        assertEquals(saved, TripLog.resumable(saved, now, bootAt, 12_036))

    @Test fun headUnitRestartedSinceIsANewTrip() =
        assertNull(TripLog.resumable(saved, now, bootAt = now - 10_000L, km = 12_036))

    @Test fun tooLongAgoOrOdometerOffIsANewTrip() {
        assertNull(TripLog.resumable(saved, now + 11 * 60_000L, bootAt, 12_036))
        assertNull(TripLog.resumable(saved, now, bootAt, 12_034))
        assertNull(TripLog.resumable(saved, now, bootAt, 12_100))
        assertNull(TripLog.resumable(saved, now, bootAt, null))
        assertNull(TripLog.resumable(null, now, bootAt, 12_036))
    }
}
