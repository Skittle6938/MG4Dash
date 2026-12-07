package app.mg4dash

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Maintenance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * #193 review: in maintenance mode, MG4Dash chosen as the home in Android's settings while its rescue is not ready.
 * Refused, and the choice undone: HOME back to SAIC's, else Android opens MG4Dash again and again (a toast each time).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HomeChoiceRefusedTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

    private fun addHome(c: ComponentName) {
        val ri = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = c.packageName; name = c.className
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = c.packageName }
            }
            match = IntentFilter.MATCH_CATEGORY_EMPTY
        }
        shadowOf(ctx.packageManager).addResolveInfoForIntent(home, ri)
    }

    @Suppress("DEPRECATION")
    @Test fun theChoiceIsUndoneAndToldOnce() {
        val stock = HomeSwitcher.STOCK
        val ours = HomeSwitcher.ours(ctx)
        addHome(stock); addHome(ours)
        val filter = IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT) }
        ctx.packageManager.addPreferredActivity(filter, IntentFilter.MATCH_CATEGORY_EMPTY, arrayOf(stock, ours), ours)

        val toasts = app.mg4dash.ui.Toasts.sent.size
        Maintenance.refuseChosenHome(ctx, now = 100_000)
        assertEquals("HOME resolves to SAIC's again", stock, preferred())
        // Android would only open MG4Dash again if HOME still pointed to it; even so, told once
        Maintenance.refuseChosenHome(ctx, now = 101_000)
        Maintenance.refuseChosenHome(ctx, now = 130_000)
        assertEquals("one toast", toasts + 1, app.mg4dash.ui.Toasts.sent.size)
        assertEquals(ctx.getString(R.string.st_home_choice_wait_rescue), app.mg4dash.ui.Toasts.sent.last().text.toString())
        assertEquals(stock, preferred())
    }

    @Suppress("DEPRECATION")
    private fun preferred(): ComponentName? {
        val filters = ArrayList<IntentFilter>(); val acts = ArrayList<ComponentName>()
        ctx.packageManager.getPreferredActivities(filters, acts, null)
        return acts.zip(filters).lastOrNull { it.second.hasCategory(Intent.CATEGORY_HOME) }?.first
    }

    @Test fun maintenanceClosesWithoutLoopingWhenRefused() {
        val m = listOf(java.io.File("src/main/java/app/mg4dash/system/Maintenance.kt"), java.io.File("app/src/main/java/app/mg4dash/system/Maintenance.kt"))
            .first { it.exists() }.readText()
        val branch = m.substringAfter("// #193: not without the rescue ready").substringBefore("// Opened from an app list")
        assertTrue(branch.contains("refuseChosenHome(activity)"))
        assertTrue(branch.contains("return true"))
    }
}
