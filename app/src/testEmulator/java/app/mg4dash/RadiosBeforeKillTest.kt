package app.mg4dash

import android.os.Looper
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

/**
 * #193 review: the radios' package changes run on their own queue; every path that stops MG4Dash's process on purpose
 * right after (back to MG4Dash, opened as an app, into maintenance, the crash guard) waits for them first.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RadiosBeforeKillTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val saved = Maintenance.kill

    @After fun reset() { Maintenance.kill = saved; Prefs(ctx).valetMode = false; HomeSwitcher.awaitRadios(5_000) }

    /** Two slow radio steps queued (Radio Dash, the stock radio); the simulated kill records whether both were done. */
    private fun slowRadios(): Pair<AtomicBoolean, () -> Boolean> {
        val first = AtomicBoolean(); val second = AtomicBoolean()
        HomeSwitcher.radios.execute { Thread.sleep(200); first.set(true) }
        HomeSwitcher.radios.execute { Thread.sleep(200); second.set(true) }
        val doneAtKill = AtomicBoolean()
        val killed = AtomicBoolean()
        Maintenance.kill = { killed.set(true); doneAtKill.set(first.get() && second.get()) }
        return doneAtKill to { killed.get() }
    }

    @Test fun backToDashWaitsForTheRadios() {
        Prefs(ctx).valetMode = true
        val (done, killed) = slowRadios()
        assertTrue(Maintenance.backToDash(ctx, ready = true))
        assertTrue("killed", killed())
        assertTrue("both radio steps done before the kill", done.get())
    }

    @Test fun openAsAppWaitsForTheRadios() {
        Prefs(ctx).valetMode = true
        val (done, killed) = slowRadios()
        Maintenance.openAsApp(ctx)
        assertTrue(killed())
        assertTrue(done.get())
    }

    @Test fun restartLightWaitsForTheRadios() {
        val (done, killed) = slowRadios()
        Maintenance.restartLight(ctx)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(700))
        assertTrue(killed())
        assertTrue(done.get())
    }

    @Test fun theCrashGuardWaitsForTheRadios() {
        val first = AtomicBoolean()
        HomeSwitcher.radios.execute { Thread.sleep(200); first.set(true) }
        LauncherApp.fallBack(ctx)
        assertTrue("the guard returns (and the process dies) only once the radios are done", first.get())
        assertTrue(Prefs(ctx).valetMode)
    }

    @Test fun neverMoreThanFiveSeconds() {
        val hold = java.util.concurrent.CountDownLatch(1)
        HomeSwitcher.radios.execute { hold.await() }
        val t0 = System.currentTimeMillis()
        assertEquals(false, HomeSwitcher.awaitRadios(300))
        assertTrue(System.currentTimeMillis() - t0 < 2_000)
        hold.countDown()
    }

    @Test fun everyStopOfTheProcessGoesThroughTheWait() {
        val m = listOf(java.io.File("src/main/java/app/mg4dash/system/Maintenance.kt"), java.io.File("app/src/main/java/app/mg4dash/system/Maintenance.kt"))
            .first { it.exists() }.readText()
        assertEquals("one killProcess, inside the hook", 1, Regex("killProcess").findAll(m).count())
        assertEquals(3, m.split("stopProcess()").size - 2)
    }
}
