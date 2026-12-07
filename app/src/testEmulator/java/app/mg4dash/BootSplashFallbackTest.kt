package app.mg4dash

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import android.os.UserManager
import app.mg4dash.system.Prefs
import app.mg4dash.ui.BootSplashActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * #193 review: the boot screen puts SAIC home back only when MG4Dash home is refused, once unlocked; never on a delay
 * (a slow start or a late unlock is a healthy car), never in maintenance mode.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BootSplashFallbackTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val main = ComponentName(ctx, "app.mg4dash.MainActivity")

    private fun locked(on: Boolean) = shadowOf(ctx.getSystemService(Context.USER_SERVICE) as UserManager).setUserUnlocked(!on)

    @Test fun aLateUnlockOpensMg4DashNeverSaicHome() {
        locked(true)
        val a = Robolectric.buildActivity(BootSplashActivity::class.java).setup().get()
        // 60 s still locked: waiting, nothing opened, nothing switched
        repeat(60) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)) }
        assertNull(shadowOf(a).nextStartedActivity)
        assertFalse(Prefs(ctx).valetMode)
        locked(false)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(main, shadowOf(a).nextStartedActivity.component)
        assertFalse("SAIC home never put back", Prefs(ctx).valetMode)
        assertTrue(a.isFinishing)
    }

    @Test fun mg4DashRefusedPutsSaicHomeBack() {
        locked(false)
        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true)
        ctx.packageManager.setComponentEnabledSetting(main, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        try {
            Robolectric.buildActivity(BootSplashActivity::class.java).setup()
            assertTrue("SAIC home back (maintenance, put by the guard)", Prefs(ctx).valetMode)
            assertTrue(Prefs(ctx).valetAuto)
        } finally {
            ctx.packageManager.setComponentEnabledSetting(main, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP)
            Prefs(ctx).valetMode = false; Prefs(ctx).valetAuto = false
        }
    }

    @Test fun refusedInMaintenanceChangesNothing() {
        locked(false)
        Prefs(ctx).valetMode = true; Prefs(ctx).valetAuto = false
        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true)
        ctx.packageManager.setComponentEnabledSetting(main, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        try {
            Robolectric.buildActivity(BootSplashActivity::class.java).setup()
            assertFalse("the driver's own maintenance kept", Prefs(ctx).valetAuto)
        } finally {
            ctx.packageManager.setComponentEnabledSetting(main, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP)
            Prefs(ctx).valetMode = false
        }
    }
}
