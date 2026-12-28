package app.mg4dash

import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import app.mg4dash.system.AirlinkUpdater
import app.mg4dash.system.InstallSession
import app.mg4dash.system.OldProcess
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
 * MG4Link updated from MG4Dash: not killed by the install, old process ended once it is over.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UpdateRestartTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val realRunning = OldProcess.running
    private val realKill = OldProcess.kill
    private val realPause = OldProcess.pause
    private val realBackground = AirlinkUpdater.background
    private val firmwareField = app.mg4dash.system.Firmware::class.java.getDeclaredField("cached").apply { isAccessible = true }
    private var realFirmware: app.mg4dash.system.Firmware.Gen? = null
    private val done = mutableListOf<String>()
    private val told = mutableListOf<Boolean>()
    private val gone = mutableSetOf<Int>()
    private var slow = false

    @Before fun start() {
        realFirmware = firmwareField.get(app.mg4dash.system.Firmware) as? app.mg4dash.system.Firmware.Gen
        firmwareField.set(app.mg4dash.system.Firmware, app.mg4dash.system.Firmware.Gen.SWI68)
        OldProcess.running = { _ -> listOf("app.mg4dash" to 1, AirlinkUpdater.PKG to 10, "${AirlinkUpdater.PKG}:x" to 11, "${AirlinkUpdater.PKG}other" to 12,
            "com.allgo.rui" to 20, "com.saicmotor.radio" to 30, "com.saicmotor.radioother" to 31, "com.saicmotor.launcher" to 40).filter { it.second !in gone } }
        OldProcess.kill = { done += "kill $it"; if (!slow) gone += it }
        OldProcess.pause = { done += "pause $it, ${sent()} start"; gone += setOf(10, 11) }
        AirlinkUpdater.background = { it() }
        AirlinkUpdater.listener = { told += it }
    }

    @After fun end() {
        firmwareField.set(app.mg4dash.system.Firmware, realFirmware)
        OldProcess.running = realRunning; OldProcess.kill = realKill; OldProcess.pause = realPause
        AirlinkUpdater.background = realBackground
        AirlinkUpdater.listener = null; AirlinkUpdater.end()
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
        assertEquals(emptyList<String>(), done); assertEquals(0, sent())
        assertEquals(listOf(false), told); assertFalse(AirlinkUpdater.running)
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
    }

    @Test fun installedWithoutBeingKilled() {
        shadowOf(ctx.packageManager).installPackage(PackageInfo().apply { packageName = AirlinkUpdater.PKG; versionCode = 2271 })
        val apk = File(ctx.cacheDir, "a.apk").apply { writeText("apk") }
        val flags = mutableListOf<Int>()
        InstallSession.asked = { flags += it.javaClass.getField("installFlags").getInt(it) }
        try {
            AirlinkUpdater.install(ctx, apk, "2.3.1-beta19")
        } finally { InstallSession.asked = null }
        assertEquals(1, flags.size)
        flags.forEach { assertTrue(it.toString(16), it and InstallSession.DONT_KILL != 0 && it and InstallSession.INTERNAL != 0) }
    }
}
