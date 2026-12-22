package app.mg4dash

import android.os.Bundle
import android.os.Looper
import app.mg4dash.map.NavRepo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** When a guidance starts and ends (#238), with the messages as MG4Link sends them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class NavEndTest {
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun send(vararg x: Pair<String, Int>) = NavRepo.take(NavRepo.fromExtras(Bundle().apply {
        // Always there, also at the stop: MG4Link's NavigationUpdateIntent puts -1 for what it does not have
        for (k in listOf("distance_meters", "time_seconds", "total_distance_meters", "turn_number", "turn_angle", "arrival_battery_percent")) putInt(k, -1)
        putLong("total_time_seconds", -1L); putInt("next_event_type", 0)
        putString("road", "—"); putString("action_text", "Unknown"); x.forEach { putInt(it.first, it.second) }
    }))
    private fun stop() = send("next_event_type" to 0)
    private fun turn(m: Int) = send("next_event_type" to 4, "distance_meters" to m, "total_distance_meters" to 9_000)

    @Before @After fun none() { idle(20_000); NavRepo.setForTest(null) }

    @Test fun anEmptyMessageStartsNothing() { stop(); assertNull(NavRepo.nav.value) }

    @Test fun theStopEndsItSoon() {
        turn(300); stop()
        assertNotNull("a reroute sends the same, then a real one", NavRepo.nav.value)
        // More of them do not keep it going
        repeat(2) { idle(1_000); stop() }
        idle(NavRepo.ENDING_MS - 2_000 + 50)
        assertNull(NavRepo.nav.value)
    }

    @Test fun aRerouteKeepsIt() {
        turn(300); stop(); idle(1_500); turn(800); idle(NavRepo.ENDING_MS + 1_000)
        assertEquals(800, NavRepo.nav.value?.distanceMeters)
        // Then the usual 8 s without news
        idle(8_000); assertNull(NavRepo.nav.value)
    }

    /** The contract of 22/12: at a standstill the phone says nothing, MG4Link says its last message again. */
    @Test fun theLastMessageSaidAgainKeepsIt() {
        turn(300)
        repeat(100) { idle(REPEAT_MS); turn(300); assertEquals(300, NavRepo.nav.value?.distanceMeters) }
        idle(2 * REPEAT_MS + 1_000)
        assertNotNull("five minutes later, two of them lost: still there", NavRepo.nav.value)
        idle(1_000)
        assertNull("none any more (the phone gone): the usual 8 s", NavRepo.nav.value)
    }

    @Test fun theStopEndsItAfterRepeatsToo() {
        turn(300); repeat(5) { idle(REPEAT_MS); turn(300) }
        stop(); idle(NavRepo.ENDING_MS + 50)
        assertNull("nothing is repeated after the phone's stop", NavRepo.nav.value)
    }

    @Test fun theArrivalIsAGuidance() { send("next_event_type" to 19, "distance_meters" to 0); assertNotNull(NavRepo.nav.value) }

    @Test fun aRouteWithoutAManoeuvreYetIsAGuidance() { send("next_event_type" to 0, "total_distance_meters" to 9_000); assertNotNull(NavRepo.nav.value) }

    private companion object { /** The longest MG4Link waits between two messages while a route is followed. */ const val REPEAT_MS = 3_000L }
}
