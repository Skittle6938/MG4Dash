package app.mg4dash

import android.content.ComponentName
import android.os.Binder
import android.os.Looper
import android.os.Parcel
import android.provider.Settings
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Maintenance
import app.mg4dash.system.RescueLink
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
import java.time.Duration

/**
 * 08/12: MG4Dash, the home, hands the rescue a token of its process. Every stop on purpose lets go first (no death to
 * check, no second relaunch); the rescue's own death or update: bound again, a few times at most.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RescueLinkTest {
    private val ctx = RuntimeEnvironment.getApplication()

    /** The rescue's WatchService: what MG4Dash told it, in order. */
    private class Watch : Binder() {
        val told = mutableListOf<Int>()
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean { told += code; return true }
    }
    private val watch = Watch()

    @Before fun setUp() {
        RescueLink.resetForTests()
        RescueLink.enabled = true
        shadowOf(ctx).setComponentNameAndServiceForBindService(RescueLink.SERVICE, watch)
        Settings.Global.putString(ctx.contentResolver, HomeSwitcher.KEY_HOME, "1")
    }
    @After fun tearDown() { RescueLink.sync(ctx, "0"); RescueLink.resetForTests(); Maintenance.kill = { } }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun watchedAsTheHomeLetGoInMaintenance() {
        RescueLink.sync(ctx, "1"); idle()
        assertEquals(listOf(RescueLink.WATCH), watch.told)
        assertTrue(RescueLink.boundForTests())
        RescueLink.sync(ctx, "auto"); idle()
        assertEquals(listOf(RescueLink.WATCH, RescueLink.RELEASE), watch.told)
        assertFalse(RescueLink.boundForTests())
    }

    @Test fun everyStopOnPurposeLetsGoFirst() {
        RescueLink.sync(ctx, "1"); idle()
        val order = mutableListOf<String>()
        Maintenance.kill = { order += "kill after ${watch.told}" }
        // restartLight, backToDash, openAsApp: all through stopProcess
        Maintenance.stopProcess()
        assertEquals(listOf("kill after ${listOf(RescueLink.WATCH, RescueLink.RELEASE)}"), order)
    }

    @Test fun theRescuesDeathIsFollowedByItsReturn() {
        RescueLink.sync(ctx, "1"); idle()
        RescueLink.connection.onServiceDisconnected(RescueLink.SERVICE)
        // Android binds again when the rescue's process is back
        RescueLink.connection.onServiceConnected(RescueLink.SERVICE, watch)
        assertEquals(listOf(RescueLink.WATCH, RescueLink.WATCH), watch.told)
    }

    @Test fun theRescuesUpdateBindsAgain() {
        RescueLink.sync(ctx, "1"); idle()
        RescueLink.connection.onBindingDied(RescueLink.SERVICE)
        assertFalse(RescueLink.boundForTests())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(RescueLink.REBIND_MS)); idle()
        assertTrue(RescueLink.boundForTests())
        assertEquals(listOf(RescueLink.WATCH, RescueLink.WATCH), watch.told)
    }

    @Test fun bindingAgainHasALimit() {
        RescueLink.sync(ctx, "1"); idle()
        // The new rescue never answers: its binding dies again and again
        repeat(RescueLink.REBINDS + 3) {
            RescueLink.connection.onBindingDied(RescueLink.SERVICE)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(RescueLink.REBIND_MS)); idle()
        }
        assertEquals("the first binding, then ${RescueLink.REBINDS} tries", 1 + RescueLink.REBINDS, watch.told.count { it == RescueLink.WATCH })
    }

    @Test fun notBoundAgainInMaintenance() {
        RescueLink.sync(ctx, "1"); idle()
        RescueLink.connection.onBindingDied(RescueLink.SERVICE)
        Settings.Global.putString(ctx.contentResolver, HomeSwitcher.KEY_HOME, "0")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(RescueLink.REBIND_MS)); idle()
        assertFalse(RescueLink.boundForTests())
    }

    @Test fun aNewRescueAnsweringIsBoundAtOnce() {
        // MG4Dash started with an older rescue (no watch service: not bound), the home all along
        assertFalse(RescueLink.boundForTests())
        // Rescue 16 installed and answering: bound without waiting for MG4Dash's next start
        app.mg4dash.system.Rescue.answeredAfterInstall(ctx); idle()
        assertTrue(RescueLink.boundForTests())
        assertEquals(listOf(RescueLink.WATCH), watch.told)
    }

    @Test fun aNewRescueAnsweringInMaintenanceIsNotBound() {
        Settings.Global.putString(ctx.contentResolver, HomeSwitcher.KEY_HOME, "0")
        app.mg4dash.system.Rescue.answeredAfterInstall(ctx); idle()
        assertFalse(RescueLink.boundForTests())
        assertTrue(watch.told.isEmpty())
    }
}
