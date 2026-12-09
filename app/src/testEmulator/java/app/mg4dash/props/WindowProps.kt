package app.mg4dash.props

import app.mg4dash.car.WindowAutoCloseTrigger
import app.mg4dash.car.WindowAutoCloseTrigger.Outcome
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.float
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/** B6, B7: the automatic window close, for any sequence of what WindowAutoClose feeds its trigger. */
class WindowProps {
    sealed class Ev {
        data object Ready : Ev()
        data class ReadyLost(val park: Boolean?) : Ev()
        data class Tick(val speed: Float?, val park: Boolean?) : Ev()
        /** The option turned off (WindowAutoClose.apply), or the close cancelled by the driver coming back. */
        data object Off : Ev()
    }
    private val events = Arb.choice(
        Arb.constant(Ev.Ready as Ev), Arb.boolean().orNull(0.3).map { Ev.ReadyLost(it) as Ev },
        Arb.bind(Arb.float(0f, 60f).orNull(0.2), Arb.boolean().orNull(0.3)) { s, p -> Ev.Tick(s, p) as Ev },
        Arb.constant(Ev.Off as Ev),
    )
    private fun trigger() = WindowAutoCloseTrigger(WindowAutoCloseTrigger.Arming(20f, 60_000L, false), delayMs = 5_000L)

    /** B6: once turned off, no close is set before a new trip (READY on again). */
    @Test fun offMeansNoCloseBeforeANewTrip() = runBlocking<Unit> {
        checkAll(Props.config(), Arb.list(events, 1..60), Arb.long(1_000, 30_000)) { evs, step ->
            val t = trigger(); var now = 0L; var offSinceReady = false
            for ((i, e) in evs.withIndex()) {
                now += step
                val o = when (e) {
                    Ev.Ready -> { offSinceReady = false; t.onReady(now) }
                    is Ev.ReadyLost -> t.onReadyLost(now, e.park)
                    is Ev.Tick -> t.onTick(now, e.speed, e.park)
                    Ev.Off -> { offSinceReady = true; t.cancelPending(); Outcome.NONE }
                }
                assertTrue("$evs: step $i $e gave $o after an off with no new trip", !offSinceReady || (o != Outcome.PENDING && o != Outcome.CLOSE))
            }
        }
    }

    /** B7: a close only on a tick that knows the lever in P and the car stopped. */
    @Test fun aCloseOnlyWhenParkAndStopAreKnown() = runBlocking<Unit> {
        checkAll(Props.config(), Arb.list(events, 1..60), Arb.long(1_000, 30_000)) { evs, step ->
            val t = trigger(); var now = 0L
            for ((i, e) in evs.withIndex()) {
                now += step
                val o = when (e) {
                    Ev.Ready -> t.onReady(now)
                    is Ev.ReadyLost -> t.onReadyLost(now, e.park)
                    is Ev.Tick -> t.onTick(now, e.speed, e.park)
                    Ev.Off -> { t.cancelPending(); Outcome.NONE }
                }
                if (o == Outcome.CLOSE) { e as Ev.Tick; assertTrue("$evs: step $i closed on $e", e.park == true && e.speed != null && e.speed <= 1f) }
            }
        }
    }
}
