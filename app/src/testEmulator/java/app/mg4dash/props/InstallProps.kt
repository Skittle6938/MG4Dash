package app.mg4dash.props

import app.mg4dash.car.CarBridge
import app.mg4dash.system.Download
import app.mg4dash.system.Prefs
import app.mg4dash.system.Updater
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.float
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** E2: an update is started outside maintenance mode only, whatever the speed (12/12: updates install while driving). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class InstallProps {
    private val c = RuntimeEnvironment.getApplication()
    private val attempt = Download.attempt
    private val networks = Download.networks
    private val lease = Download.tboxLease
    private val sleep = Download.sleep
    private val awaited = Download.awaitValidated
    @After fun restore() {
        Download.attempt = attempt; Download.networks = networks; Download.tboxLease = lease; Download.sleep = sleep; Download.awaitValidated = awaited
        Prefs(c).valetMode = false
    }

    @Test fun startedOutOfMaintenanceWhateverTheSpeed() = runBlocking<Unit> {
        // Nothing really fetched: every try fails at once, on one plain network. The real list adds the TBox, whose
        // request Robolectric never answers (an 11 s wait): a task still waiting outlived the test and later called
        // the Download.attempt of another test class sharing the JVM (OneWriterProps counted it as a second writer).
        Download.attempt = { _, _, _, _, _, _ -> throw Download.Failure(Download.Reason.HTTP) }
        Download.networks = { listOf(Download.Pick(null, "default", true)) }
        Download.tboxLease = { null }
        Download.sleep = {}
        // No wait for Android to validate a network (its callback needs the main looper, held by runBlocking here)
        Download.awaitValidated = { _, _ -> true }
        checkAll(Props.config(1_000), Arb.float(0f, 130f).orNull(0.2), Arb.boolean()) { speed, maintenance ->
            CarBridge.testState { it.copy(speedKmh = speed) }
            Prefs(c).valetMode = maintenance
            val started = Updater.start(c, Updater.Release("9.9.9", "https://example.org/x.apk", 10, ""))
            // 12/12: an update installs while driving too; only maintenance mode refuses it
            assertEquals("speed $speed km/h, maintenance $maintenance", !maintenance, started)
            if (started) {
                // The task really over before the next try (Failed is set once it has released the update)
                val deadline = System.currentTimeMillis() + 30_000
                while (Updater.state.value !is Updater.State.Failed && System.currentTimeMillis() < deadline) Thread.sleep(2)
                assertTrue("task finished: ${Updater.state.value}", Updater.state.value is Updater.State.Failed)
                Updater.forget()
            }
        }
    }
}

/** E3: one writer at a time per download file, whatever two callers do (two dialogs, Settings reopened). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class OneWriterProps {
    private val c = RuntimeEnvironment.getApplication()
    private val defaults = Triple(Download.attempt, Download.networks, Download.sleep)
    @After fun restore() { Download.attempt = defaults.first; Download.networks = defaults.second; Download.sleep = defaults.third; Download.awaitValidated = awaited }
    private val awaited = Download.awaitValidated

    @Test fun neverTwoWritersOnOneFile() = runBlocking<Unit> {
        Download.networks = { listOf(Download.Pick(null, "default", true)) }
        Download.sleep = {}
        // No wait for Android to validate a network (its callback needs the main looper, held by join() here)
        Download.awaitValidated = { _, _ -> true }
        checkAll(Props.config(300), io.kotest.property.Arb.long(0, 20), io.kotest.property.Arb.long(1, 20)) { gap, work ->
            val inside = java.util.concurrent.atomic.AtomicInteger(); val most = java.util.concurrent.atomic.AtomicInteger()
            Download.attempt = { _, _, part, _, _, _ ->
                // Only this test's own file: a task left by another test class must never be counted
                if (part.name != "same.apk.part") throw Download.Failure(Download.Reason.HTTP)
                most.accumulateAndGet(inside.incrementAndGet(), ::maxOf)
                Thread.sleep(work); part.appendBytes(ByteArray(10)); inside.decrementAndGet()
            }
            val out = java.io.File(c.cacheDir, "same.apk").also { it.delete(); java.io.File(it.path + ".part").delete() }
            val t = Thread { try { Download.fetch(c, "https://example.org/same.apk", out, 10) {} } catch (_: Exception) {} }
            t.start(); Thread.sleep(gap)
            try { Download.fetch(c, "https://example.org/same.apk", out, 10) {} } catch (_: Exception) {}
            t.join()
            assertTrue("second caller after $gap ms, work $work ms: ${most.get()} writers at once", most.get() <= 1)
        }
    }
}
