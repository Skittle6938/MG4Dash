package app.mg4dash

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import app.mg4dash.system.BootScreenGuard
import app.mg4dash.system.BootScreenGuard.Home
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * #222 / discussion 221: MG4Dash's startup screen (a home Android opens before the unlock, priority −1) switched off
 * while another launcher's could tie with it, as MG4Launcher's does; on again once alone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BootScreenGuardTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val pm = ctx.packageManager
    private val splash = ComponentName(ctx.packageName, BootScreenGuard.SPLASH)

    private val ownMain = Home("app.mg4dash", "app.mg4dash.MainActivity", 0, false, false)
    private val ownSplash = Home("app.mg4dash", BootScreenGuard.SPLASH, -1, true, false)
    private val rescue = Home("app.mg4dash.rescue", "app.mg4dash.rescue.UpdatingActivity", -2, false, false)
    private val fallback = Home("com.android.settings", "com.android.settings.FallbackHome", -1000, true, true)
    private val saic = Home("com.saicmotor.launcher", "com.saicmotor.launcher.view.MainActivity", 2, false, true)
    private val mg4Launcher = Home("com.mg4.launcher", "com.mg4.launcher.BootSplashActivity", -1, true, false)
    private val mg4LauncherMain = Home("com.mg4.launcher", "com.mg4.launcher.MainActivity", 0, false, false)

    private fun rivals(vararg h: Home) = BootScreenGuard.rivals(h.toList()).map { it.cls }

    @Test fun whichHomesKeepOursOff() {
        // Alone (ours, the rescue, Android's waiting screen, SAIC home that waits for the unlock): ours on
        assertEquals(emptyList<String>(), rivals(ownMain, ownSplash, rescue, fallback, saic))
        assertEquals("Android's waiting screen alone", emptyList<String>(), rivals(fallback))
        // MG4Launcher's startup screen at −1: a tie, ours off
        assertEquals(listOf(mg4Launcher.cls), rivals(ownMain, ownSplash, fallback, saic, mg4Launcher, mg4LauncherMain))
        // Another one above ours (0): ours would never open anyway, off
        assertEquals(listOf("x.Boot"), rivals(ownSplash, Home("x", "x.Boot", 0, true, false)))
        // Below ours (−2): no tie
        assertEquals(emptyList<String>(), rivals(ownSplash, Home("x", "x.Boot", -2, true, false)))
        // Only normal homes from other launchers (not before the unlock): no tie
        assertEquals(emptyList<String>(), rivals(ownSplash, mg4LauncherMain))
        // Ours already off (Android leaves it out of the list): the decision is the same
        assertEquals(listOf(mg4Launcher.cls), rivals(ownMain, mg4Launcher))
        assertEquals(emptyList<String>(), rivals(ownMain))
        // Named in the settings: launchers the driver added, not the car's own
        assertEquals(listOf("com.mg4.launcher"), BootScreenGuard.addedLaunchers(BootScreenGuard.rivals(listOf(mg4Launcher,
            Home("com.saicmotor.x", "com.saicmotor.x.Boot", 0, true, true)))))
    }

    private fun addHome(h: Home) {
        val ri = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = h.pkg; name = h.cls; directBootAware = h.directBoot
                applicationInfo = ApplicationInfo().apply { packageName = h.pkg; flags = if (h.system) ApplicationInfo.FLAG_SYSTEM else 0 }
            }
            priority = h.priority
            match = IntentFilter.MATCH_CATEGORY_EMPTY
        }
        shadowOf(pm).addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), ri)
    }

    @Test fun offInTheManifestOnWhenAloneOffWithAnotherLauncher() {
        assertEquals("off until checked", PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, pm.getComponentEnabledSetting(splash))
        addHome(fallback)
        BootScreenGuard.apply(ctx, "test")
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, pm.getComponentEnabledSetting(splash))
        addHome(mg4Launcher)
        BootScreenGuard.apply(ctx, "test")
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, pm.getComponentEnabledSetting(splash))
        assertEquals(listOf("com.mg4.launcher"), BootScreenGuard.conflicting(ctx))
        shadowOf(pm).removeResolveInfosForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), "com.mg4.launcher")
        BootScreenGuard.apply(ctx, "test")
        assertEquals("on again once alone", PackageManager.COMPONENT_ENABLED_STATE_ENABLED, pm.getComponentEnabledSetting(splash))
    }
}
