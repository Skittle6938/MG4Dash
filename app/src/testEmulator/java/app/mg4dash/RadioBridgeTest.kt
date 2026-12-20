package app.mg4dash

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.provider.Settings
import app.mg4dash.system.RadioBridge
import app.mg4dash.system.RadioDashGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** MG4Dash's side of Radio Dash's bridge (the contract with MG4Radio): the names, and what an older MG4Dash left undone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RadioBridgeTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val pm get() = ctx.packageManager
    private fun install(pkg: String, version: String?) = shadowOf(pm).installPackage(PackageInfo().apply { packageName = pkg; versionName = version })
    private fun global(key: String): String? = Settings.Global.getString(ctx.contentResolver, key)
    private fun mark(key: String, v: String) { Settings.Global.putString(ctx.contentResolver, key, v) }
    private fun state(pkg: String) = pm.getApplicationEnabledSetting(pkg)
    private val off = PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
    private val default = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT

    @Test fun theNamesOfTheContract() {
        assertEquals("com.saicmotor.hmi.radio", RadioBridge.SCREEN)
        assertEquals("com.saicmotor.service.radio", RadioBridge.SERVICE)
        assertTrue(RadioBridge.ours("radiodash-bridge-3")); assertTrue(RadioBridge.ours("radiodash-shortcut-3"))
        assertFalse(RadioBridge.ours("1.0.1")); assertFalse(RadioBridge.ours(null))
        install(RadioBridge.SERVICE, "radiodash-bridge-3"); install(RadioBridge.SCREEN, "1.0")
        assertEquals(listOf(RadioBridge.SERVICE), RadioBridge.installed(ctx))
    }

    @Test fun whatTheTrialSwitchedOffComesBackOnce() {
        for (p in listOf(RadioBridge.SERVICE, RadioBridge.SCREEN)) { install(p, "1.0"); pm.setApplicationEnabledSetting(p, off, 0) }
        // Switched off by someone else: left alone
        RadioBridge.switchOn(ctx, "test")
        assertEquals(off, state(RadioBridge.SERVICE))
        mark(RadioBridge.OFF_KEY, "1")
        RadioBridge.switchOn(ctx, "test")
        assertEquals(default, state(RadioBridge.SERVICE)); assertEquals(default, state(RadioBridge.SCREEN))
        assertEquals("0", global(RadioBridge.OFF_KEY))
        assertNull("Radio Dash's own, never written here", global("radiodash_stock_takeover"))
    }

    @Test fun maintenanceKeepsRadioDashWithItsBridge() {
        install(RadioDashGuard.RADIO_DASH, "1.0"); install(RadioBridge.SCREEN, "radiodash-shortcut-3")
        RadioDashGuard.switchOff(ctx)
        assertEquals(default, state(RadioDashGuard.RADIO_DASH))
        // Left off by a version that did not know the bridge
        pm.setApplicationEnabledSetting(RadioDashGuard.RADIO_DASH, off, 0); mark(RadioDashGuard.KEY, "1")
        RadioDashGuard.switchOff(ctx)
        assertEquals(default, state(RadioDashGuard.RADIO_DASH)); assertEquals("0", global(RadioDashGuard.KEY))
    }

    @Test fun maintenanceStillSwitchesItOffBesideTheCarsOwnRadio() {
        install(RadioDashGuard.RADIO_DASH, "1.0"); install(RadioBridge.SCREEN, "1.0")
        RadioDashGuard.switchOff(ctx)
        assertEquals(off, state(RadioDashGuard.RADIO_DASH))
    }
}
