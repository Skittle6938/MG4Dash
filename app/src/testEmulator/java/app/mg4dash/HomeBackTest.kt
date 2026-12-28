package app.mg4dash

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Overlays
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * MG4Dash set as home again after an update dropped the preference (15/11), only when the driver chose it, and never
 * over another launcher the user picked (#222).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HomeBackTest {
    private val ours = ComponentName("app.mg4dash", "app.mg4dash.MainActivity")
    private val chooser = ComponentName("com.android.support.car.lenspicker", "com.android.support.car.lenspicker.LensResolverActivity")
    private val resolver = ComponentName("android", "com.android.internal.app.ResolverActivity")
    private val fallback = ComponentName("com.android.settings", "com.android.settings.FallbackHome")
    private val other = ComponentName("com.mg4.launcher", "com.mg4.launcher.MainActivity")

    @Test fun backAfterTheChooser() {
        assertTrue(HomeSwitcher.needsHomeBack(valet = false, stockDisabled = true, current = chooser, ours = ours))
        assertTrue("nothing resolved", HomeSwitcher.needsHomeBack(false, true, null, ours))
        assertTrue("Android's own chooser", HomeSwitcher.needsHomeBack(false, true, resolver, ours))
        assertTrue("Settings' FallbackHome", HomeSwitcher.needsHomeBack(false, true, fallback, ours))
    }

    @Test fun anotherLauncherChosenStays() {
        assertFalse("another launcher picked by the user", HomeSwitcher.needsHomeBack(false, true, other, ours))
        assertFalse("another launcher, maintenance mode", HomeSwitcher.needsHomeBack(true, true, other, ours))
        assertFalse("another launcher, SAIC home on", HomeSwitcher.needsHomeBack(false, false, other, ours))
    }

    @Test fun leftAloneOtherwise() {
        assertFalse("already home", HomeSwitcher.needsHomeBack(false, true, ours, ours))
        assertFalse("maintenance mode: SAIC home on purpose", HomeSwitcher.needsHomeBack(true, true, chooser, ours))
        assertFalse("SAIC home never replaced: MG4Dash used as an app", HomeSwitcher.needsHomeBack(false, false, chooser, ours))
    }

    @Test fun replaceStockSetsPreferredHomeAfterDisablingStock() {
        val src = File("src/main/java/app/mg4dash/system/HomeSwitcher.kt").readText()
        val body = src.substringAfter("fun replaceStock(context: Context): Boolean").substringBefore("\n    /** MG4Dash's activities")
        val disableAt = body.indexOf("COMPONENT_ENABLED_STATE_DISABLED")
        val setAfterAt = body.indexOf("setPreferred(context, ours(context))", startIndex = disableAt)
        assertTrue("replaceStock disables STOCK", disableAt > 0)
        assertTrue("replaceStock re-registers preferred HOME after disabling STOCK", setAfterAt > disableAt)

        val app = RuntimeEnvironment.getApplication()
        val prevAfter = Overlays.afterMaintenance
        Overlays.afterMaintenance = { _, _ -> }
        try {
            val pm = shadowOf(app.packageManager)
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            fun homeRi(pkg: String, cls: String, prio: Int) = ResolveInfo().apply {
                activityInfo = ActivityInfo().apply { packageName = pkg; name = cls }
                filter = IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT) }
                isDefault = true; priority = prio
            }
            pm.addResolveInfoForIntent(homeIntent, homeRi(HomeSwitcher.STOCK.packageName, HomeSwitcher.STOCK.className, 2))
            pm.addResolveInfoForIntent(homeIntent, homeRi("com.tommasov.mg4simplelauncher", "com.tommasov.mg4simplelauncher.MainActivity", 0))
            pm.addResolveInfoForIntent(homeIntent, homeRi(app.packageName, "app.mg4dash.MainActivity", 0))

            assertTrue(HomeSwitcher.replaceStock(app))
            assertFalse(HomeSwitcher.isStockEnabled(app))
            assertEquals(HomeSwitcher.ours(app), HomeSwitcher.currentHome(app))
        } finally {
            Overlays.afterMaintenance = prevAfter
            Prefs(app).valetMode = false
        }
    }
}
