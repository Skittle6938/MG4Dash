package app.mg4dash.props

import app.mg4dash.car.CarBridge
import app.mg4dash.car.DriveSettings
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.float
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** B1, B2: what the car ends in after MG4Dash's climate and front collision commands. */
class CarProps {
    @After fun restore() { CarBridge.cycleSink = null; CarBridge.driveSink = null; DriveSettings.fcwSink = null; DriveSettings.fcwRead = null; DriveSettings.testRoute = null }

    /** B1: whatever the climate shows (read, stale or unread) and really is, setHvac(c) leaves it at c; twice changes nothing. */
    @Test fun setHvacEndsAtTheWantedState() = runBlocking<Unit> {
        checkAll(Props.config(), Arb.boolean().orNull(0.33), Arb.boolean(), Arb.boolean(), Arb.boolean()) { shown, real, want, twice ->
            var car = real
            CarBridge.cycleSink = { label, target -> if (label == "power") car = target == 1 }
            CarBridge.testState { it.copy(hvacOn = shown) }
            CarBridge.setHvac(want)
            if (twice) CarBridge.setHvac(want)
            assertEquals("shown $shown, really $real, setHvac($want)${if (twice) " twice" else ""}", want, car)
        }
    }

    data class Tap(val gapMs: Long, val choice: Int)

    /** B2: any taps on the front collision choice, 0 to 1000 ms apart: the car ends with the last choice. */
    @Test fun theCarEndsWithTheLastFcwChoice() = runBlocking<Unit> {
        checkAll(Props.config(), Arb.list(Arb.bind(Arb.long(0, 1_000), Arb.int(0, 2)) { g, c -> Tap(g, c) }, 1..6),
            Arb.boolean(), Arb.int(1, 2), Arb.element(DriveSettings.Route.VSM_68, DriveSettings.Route.VPM_133)) { taps, enabled0, mode0, route ->
            // The car: the system on or off, its mode; read back as 2 (on) / 1 (off)
            var on = enabled0; var mode = mode0
            fun read() = CarBridge.testState { it.copy(fcwState = if (on) 2 else 1, fcwBrakeMode = mode) }
            read()
            DriveSettings.testRoute = route
            DriveSettings.fcwSink = { what, v -> if (what == "enabled") on = v == 1 else mode = v; true }
            DriveSettings.fcwRead = { if (on) 2 else 1 }
            // drive()'s scheduling: the last command of the group sent 350 ms after its tap, the car read 600 ms later
            val jobs = sortedMapOf<Long, MutableList<() -> Unit>>()
            var pendingJob: Pair<Long, () -> Boolean>? = null
            CarBridge.driveSink = { _, action -> pendingJob = null; pendingJob = Pair(-1L, action) }
            var now = 0L
            fun runUntil(t: Long) {
                while (true) {
                    val next = jobs.keys.firstOrNull()?.takeIf { it <= t } ?: break
                    jobs.remove(next)!!.forEach { it() }
                }
                now = t
            }
            for (tap in taps) {
                runUntil(now + tap.gapMs)
                // A newer tap of the same setting drops the command not sent yet
                jobs.values.forEach { l -> l.removeAll { it is Cancellable } }
                CarBridge.setFcw(tap.choice)
                val action = pendingJob!!.second
                val at = now + CarBridge.DRIVE_DEBOUNCE_MS
                jobs.getOrPut(at) { mutableListOf() } += Cancellable { action(); jobs.getOrPut(at + 600) { mutableListOf() } += { read() } }
            }
            runUntil(Long.MAX_VALUE / 2)
            val last = taps.last().choice
            assertTrue("$route, car ${if (enabled0) "on" else "off"} mode $mode0, taps $taps: car on=$on mode=$mode",
                if (last == 0) !on else on && mode == last)
        }
    }
    private class Cancellable(val f: () -> Unit) : () -> Unit { override fun invoke() = f() }
}

/** B5: a wall-clock jump (GPS, network time) of -24 h to +24 h never changes how long a choice waits for the car. */
class ClockProps {
    @After fun restore() { CarBridge.wallClock = { System.currentTimeMillis() }; CarBridge.monoClock = { android.os.SystemClock.elapsedRealtime() }; CarBridge.clearPending() }

    @Test fun aWaitLastsItsNominalTime() = runBlocking<Unit> {
        checkAll(Props.config(), Arb.long(-86_400_000L, 86_400_000L), Arb.long(0, 3 * CarBridge.PENDING_MS), Arb.long(0, 2 * CarBridge.PENDING_MS)) { jump, elapsed, jumpAt ->
            var mono = 1_000_000L; var wall = 1_765_000_000_000L
            CarBridge.wallClock = { wall }; CarBridge.monoClock = { mono }
            val normal = app.mg4dash.car.VehicleState(driveMode = 3)
            CarBridge.clearPending(); CarBridge.testState { normal.copy(driveMode = 4) }
            CarBridge.setPending("driveMode", 4, CarBridge.pendingUntil())
            // Time goes by; the wall clock is set again at some point
            val first = minOf(jumpAt, elapsed); mono += first; wall += first
            if (jumpAt <= elapsed) wall += jump
            mono += elapsed - first; wall += elapsed - first
            val (_, refused) = CarBridge.settleNow(normal)
            assertEquals("waited $elapsed ms, wall clock moved by $jump ms after $jumpAt ms", elapsed >= CarBridge.PENDING_MS, refused == "driveMode")
        }
    }
}

/** B3: the set point limits test never acts against the driver: it starts only stopped, and leaves the driver's climate as set. */
class ProbeProps {
    @Test fun startsOnlyKnownStopped() = runBlocking<Unit> {
        checkAll(Props.config(), Arb.boolean().orNull(0.3), Arb.float(0f, 130f).orNull(0.3)) { on, speed ->
            if (CarBridge.probeMayStart(on, speed)) assertTrue("climate $on, speed $speed", on == false && speed != null && speed <= 1f)
        }
    }
    @Test fun neverUndoesTheDriversCommand() = runBlocking<Unit> {
        checkAll(Props.config(), Arb.boolean().orNull(0.3), Arb.boolean()) { on, driver ->
            if (driver) assertTrue("climate read $on, a command of the driver's during the test: switched off", !CarBridge.probeSwitchesOff(on, driver))
        }
    }
}
