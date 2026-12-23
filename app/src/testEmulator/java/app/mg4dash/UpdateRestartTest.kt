package app.mg4dash

import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import app.mg4dash.system.AirlinkUpdater
import app.mg4dash.system.InstallSession
import app.mg4dash.system.OldProcess
import app.mg4dash.system.RadioDashUpdater
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * MG4Link and Radio Dash updated from MG4Dash (20/12): not killed by the install (Android 9 then let them start again
 * while it still compiled their code, which ended unusable), their old process ended once it is over.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UpdateRestartTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val realRunning = OldProcess.running
    private val realKill = OldProcess.kill
    private val realPause = OldProcess.pause
    private val realBackground = AirlinkUpdater.background
    private val realRadioBackground = RadioDashUpdater.background
    private val firmwareField = app.mg4dash.system.Firmware::class.java.getDeclaredField("cached").apply { isAccessible = true }
    private var realFirmware: app.mg4dash.system.Firmware.Gen? = null
    /** What happened, in order. */
    private val done = mutableListOf<String>()
    private val told = mutableListOf<Boolean>()
    private val gone = mutableSetOf<Int>()
    private var slow = false

    @Before fun start() {
        realFirmware = firmwareField.get(app.mg4dash.system.Firmware) as? app.mg4dash.system.Firmware.Gen
        firmwareField.set(app.mg4dash.system.Firmware, app.mg4dash.system.Firmware.Gen.SWI68)
        OldProcess.running = { _ -> listOf("app.mg4dash" to 1, AirlinkUpdater.PKG to 10, "${AirlinkUpdater.PKG}:x" to 11, "${AirlinkUpdater.PKG}other" to 12,
            "com.allgo.rui" to 20, RadioDashUpdater.PKG to 30, "com.saicmotor.radioother" to 31, "com.saicmotor.launcher" to 40).filter { it.second !in gone } }
        OldProcess.kill = { done += "kill $it"; if (!slow) gone += it }
        // A process slow to end: gone at the first wait
        OldProcess.pause = { done += "pause $it, ${sent()} start"; gone += setOf(10, 11) }
        AirlinkUpdater.background = { it() }
        RadioDashUpdater.background = { it() }
        AirlinkUpdater.listener = { told += it }; RadioDashUpdater.listener = { told += it }
    }

    @After fun end() {
        firmwareField.set(app.mg4dash.system.Firmware, realFirmware)
        OldProcess.running = realRunning; OldProcess.kill = realKill; OldProcess.pause = realPause
        AirlinkUpdater.background = realBackground; RadioDashUpdater.background = realRadioBackground
        AirlinkUpdater.listener = null; RadioDashUpdater.listener = null; AirlinkUpdater.end()
    }

    private val started = mutableListOf<Intent>()
    private fun starts(): List<Intent> { generateSequence { shadowOf(ctx).nextStartedService }.forEach { started += it }; return started }
    private fun sent() = starts().size

    private fun answer(status: Int, restart: Boolean? = null) = Intent().putExtra(PackageInstaller.EXTRA_STATUS, status)
        .apply { restart?.let { putExtra("restart", it) } }

    @Test fun mg4LinkUpToBeta18EndedThenStartedThenRui() {
        AirlinkUpdater.begin()
        AirlinkUpdater.Result().onReceive(ctx, answer(PackageInstaller.STATUS_SUCCESS, restart = true))
        assertEquals(listOf("kill 10", "kill 11", "pause 3000, 1 start", "kill 20"), done)
        assertEquals(AirlinkUpdater.PKG, starts().single().component?.packageName)
        assertEquals("com.andrerinas.openheadunit.aap.AapService", starts().single().component?.className)
        assertEquals(listOf(true), told)
        assertFalse("the next update allowed", AirlinkUpdater.running)
    }

    @Test fun startedOnlyOnceTheOldProcessIsGone() {
        slow = true
        AirlinkUpdater.Result().onReceive(ctx, answer(PackageInstaller.STATUS_SUCCESS, restart = true))
        assertEquals(listOf("kill 10", "kill 11", "pause 100, 0 start", "pause 3000, 1 start", "kill 20"), done)
    }

    @Test fun mg4LinkFromBeta19LeftToItself() {
        AirlinkUpdater.begin()
        AirlinkUpdater.Result().onReceive(ctx, answer(PackageInstaller.STATUS_SUCCESS, restart = false))
        assertEquals(emptyList<String>(), done); assertEquals(0, sent())
        assertEquals(listOf(true), told); assertFalse(AirlinkUpdater.running)
    }

    @Test fun aRefusedInstallEndsNothing() {
        AirlinkUpdater.begin()
        AirlinkUpdater.Result().onReceive(ctx, answer(PackageInstaller.STATUS_FAILURE, restart = true))
        RadioDashUpdater.Result().onReceive(ctx, answer(PackageInstaller.STATUS_FAILURE, restart = true))
        assertEquals(emptyList<String>(), done); assertEquals(0, sent())
        assertEquals(listOf(false, false), told); assertFalse(AirlinkUpdater.running)
    }

    @Test fun radioDashEndedOnlyWhenItDoesNotDoItItself() {
        RadioDashUpdater.Result().onReceive(ctx, answer(PackageInstaller.STATUS_SUCCESS, restart = false))
        assertEquals(emptyList<String>(), done)
        RadioDashUpdater.Result().onReceive(ctx, answer(PackageInstaller.STATUS_SUCCESS, restart = true))
        assertEquals("nothing else is ended on LEGACY", listOf("kill 30"), done)
        assertEquals(0, sent())
        assertEquals(listOf(true, true), told)
    }

    @Test fun radioDashRestartsStockLauncherOnA9() {
        firmwareField.set(app.mg4dash.system.Firmware, app.mg4dash.system.Firmware.Gen.SWI69)
        OldProcess.restartRadio(ctx, killRadio = true) { done += "radioReady" }
        assertEquals(listOf("kill 30", "radioReady", "pause 2500, 0 start", "kill 40"), done)
        val svc = starts().single()
        assertEquals("com.saicmotor.ILauncherService", svc.action)
        assertEquals("com.saicmotor.launcher", svc.`package`)
    }

    @Test fun radioDashLeavesStockLauncherAloneOnLegacy() {
        firmwareField.set(app.mg4dash.system.Firmware, app.mg4dash.system.Firmware.Gen.SWI68)
        OldProcess.restartRadio(ctx, killRadio = true) { done += "radioReady" }
        assertEquals(listOf("kill 30", "radioReady"), done)
        assertEquals(0, sent())
    }

    @Test fun theVersionReplacedDecides() {
        assertFalse("beta18", AirlinkUpdater.restartsItself(2271)); assertTrue("beta19", AirlinkUpdater.restartsItself(2272))
        assertFalse("unknown", AirlinkUpdater.restartsItself(0))
        assertFalse("no Radio Dash does yet", RadioDashUpdater.restartsItself("1.6.5-beta.20"))
        assertFalse(RadioDashUpdater.restartsItself("1.6.5-beta.20", from = "1.6.5-beta.21"))
        assertTrue(RadioDashUpdater.restartsItself("1.6.5-beta.21", from = "1.6.5-beta.21"))
        assertTrue(RadioDashUpdater.restartsItself("1.6.5", from = "1.6.5-beta.21"))
        assertFalse("the stock radio", RadioDashUpdater.restartsItself(null, from = "1.6.5-beta.21"))
    }

    /** Both sessions carry INSTALL_DONT_KILL_APP, as MG4Dash's own. */
    @Test fun installedWithoutBeingKilled() {
        shadowOf(ctx.packageManager).installPackage(PackageInfo().apply { packageName = AirlinkUpdater.PKG; versionCode = 2271 })
        val apk = File(ctx.cacheDir, "a.apk").apply { writeText("apk") }
        val flags = mutableListOf<Int>()
        InstallSession.asked = { flags += it.javaClass.getField("installFlags").getInt(it) }
        try {
            AirlinkUpdater.install(ctx, apk, "2.3.1-beta19")
            RadioDashUpdater.install(ctx, apk, "1.6.5-beta.21")
        } finally { InstallSession.asked = null }
        assertEquals(2, flags.size)
        flags.forEach { assertTrue(it.toString(16), it and InstallSession.DONT_KILL != 0 && it and InstallSession.INTERNAL != 0) }
    }
}
