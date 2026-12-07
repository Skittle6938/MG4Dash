package app.mg4dash

import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * #193 review: maintenance left then entered again at once. The radios' way back, slower than the driver, must never
 * switch Radio Dash on again once maintenance mode is back: one ordered queue, maintenance re-read before each step.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RadiosOrderTest {
    private fun drain() = HomeSwitcher.radios.submit { }.get(5, TimeUnit.SECONDS)

    @Test fun maintenanceAgainBeforeTheRadiosCameBackLeavesThemOff() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = Prefs(ctx)
        prefs.valetMode = true
        // The queue busy (a package change taking its time)
        val hold = CountDownLatch(1)
        HomeSwitcher.radios.execute { hold.await(5, TimeUnit.SECONDS) }
        HomeSwitcher.leaveMaintenanceKeepStock(ctx)
        // Maintenance mode again before the radios' way back ran
        prefs.valetMode = true
        hold.countDown()
        drain()
        assertTrue(Log.snapshot().any { it.contains("radios: maintenance again, Radio Dash left off") })
        prefs.valetMode = false
    }

    @Test fun theMaintenanceRadioStepsGoThroughTheSameQueue() {
        val src = listOf(java.io.File("src/main/java/app/mg4dash/system/HomeSwitcher.kt"), java.io.File("app/src/main/java/app/mg4dash/system/HomeSwitcher.kt"))
            .first { it.exists() }.readText()
        assertTrue(src.contains("\"radio dash\" to { if (!auto) inRadioOrder { RadioDashGuard.maintenanceOn(context) } }"))
        assertTrue(src.contains("\"stock radio\" to { inRadioOrder { StockRadioSwitch.apply(context, \"maintenance\") } }"))
        // No other thread of its own for them
        assertTrue(!src.contains("\"radios-back\""))
    }
}
