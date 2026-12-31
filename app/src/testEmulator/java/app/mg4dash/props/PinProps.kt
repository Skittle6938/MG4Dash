package app.mg4dash.props

import app.mg4dash.media.MediaHub
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** C3: whatever the car answers a choice (accepted, refused, no answer), the card shows its real source once the window is over. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28])
class PinProps {
    // The car's real source names: radio, USB, Bluetooth, Android Auto
    private val sources = listOf("com.saicmotor.radio", "com.saicmotor.media", "com.android.bluetooth", "com.allgo.remoteui.mediabrowserservice", null)
    private val aa = "com.allgo.remoteui.mediabrowserservice"

    @Test fun thePinIsTheRealSourceAfterTheWindow() = runBlocking<Unit> {
        // Each step: 0 a choice on the card, 1 the car accepts the last choice, 2 the car takes another source, 3 time passes
        checkAll(Props.config(), Arb.list(Arb.bind(Arb.int(0, 3), Arb.int(0, 9_000)) { k, n -> k to n }, 1..40)) { steps ->
            var now = 0L
            var source: String? = sources[0]
            var pin: Pair<String, Long>? = null
            for ((k, n) in steps) {
                when (k) {
                    0 -> pin = sources[n % 4]!! to now
                    1 -> pin?.let { source = it.first }
                    2 -> { source = sources[n % 5]; pin = null }   // a change of the car's ends the pin, as onSourceChanged does
                    else -> now += n
                }
                val shown = pin?.let { (p, at) -> MediaHub.pinShown(p, at, source, now, true) } ?: source
                // Hardware car sources (radio, USB, BT) expire back to the car's real source after the window;
                // Android Auto (#282) stays pinned while connected because paused AA never takes car audio focus.
                pin?.let { (p, at) ->
                    if (now - at >= MediaHub.PIN_CONFIRM_MS) {
                        val expected = if (p == aa) aa else source
                        assertEquals("$steps", expected, shown)
                    }
                    if (p == aa) {
                        assertEquals("$steps", source, MediaHub.pinShown(p, at, source, now, true, aaAvailable = false) ?: source)
                    }
                }
                // Inside the window the driver's choice is what is shown
                pin?.let { (p, at) -> if (now - at < MediaHub.PIN_CONFIRM_MS) assertEquals("$steps", p, shown) }
            }
        }
    }

    /** A car that never tells its source: the pin stays (it is all the card has). */
    @Test fun withoutTheCarsSourceThePinStays() = runBlocking<Unit> {
        checkAll(Props.config(), Arb.int(0, 4), Arb.int(0, Int.MAX_VALUE), Arb.boolean()) { i, later, _ ->
            assertEquals(sources[i % 4], MediaHub.pinShown(sources[i % 4]!!, 0L, sources[(i + 1) % 5], later.toLong(), false))
        }
    }

    /** An app of the screen pinned on the card (the car never announces it): it stays after the window, whatever the car reads. */
    @Test fun aScreenAppPinnedStays() = runBlocking<Unit> {
        checkAll(Props.config(), Arb.int(0, 4), Arb.int(0, Int.MAX_VALUE)) { i, later ->
            for (app in listOf("com.spotify.music", "app.mg4dash.webapp.deezer"))
                assertEquals(app, MediaHub.pinShown(app, 0L, sources[i], later.toLong(), true))
        }
    }

}
