package app.mg4dash

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import app.mg4dash.system.FogOverlay
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.HvacPopupOverlay
import app.mg4dash.system.Overlays
import app.mg4dash.system.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Every way out of maintenance puts both SystemUI overlays back (09/12: the climate popup's was left out). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MaintenanceLeftOverlaysTest {
    private val a = RuntimeEnvironment.getApplication()
    private val calls = ArrayList<String>()
    private val default = Overlays.afterMaintenance

    @Before fun watch() {
        Overlays.afterMaintenance = { _, why -> calls += why }
    }

    @After fun restore() {
        Overlays.afterMaintenance = default
        Prefs(a).valetMode = false; Prefs(a).valetAuto = false
    }

    private fun inMaintenance(auto: Boolean) { Prefs(a).valetMode = true; Prefs(a).valetAuto = auto }

    @Test fun mg4dashHomeBack() {
        inMaintenance(auto = false)
        HomeSwitcher.replaceStock(a)
        assertEquals(listOf("maintenance left, MG4Dash home"), calls)
    }

    @Test fun saicHomeKept() {
        inMaintenance(auto = false)
        HomeSwitcher.leaveMaintenanceKeepStock(a)
        assertEquals(listOf("maintenance left, SAIC home kept"), calls)
    }

    @Test fun crashGuardsMaintenanceLeftAfterTheRescue() {
        // MG4Dash resolves as the home, as after the rescue's repair
        val home = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply { packageName = a.packageName; name = HomeSwitcher.ours(a).className }
            filter = IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) }
            isDefault = true; priority = 1000
        }
        shadowOf(a.packageManager).addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), home)
        assertEquals(HomeSwitcher.ours(a), HomeSwitcher.currentHome(a))
        inMaintenance(auto = true)
        HomeSwitcher.backAfterRescue(a)
        assertEquals(listOf("service mode left after the rescue"), calls)
        assertEquals(false, Prefs(a).valetMode)
    }

    /** The real entry point reaches both overlays, not only the fog light's. */
    @Test fun bothOverlaysAreReapplied() {
        val src = java.io.File("src/main/java/app/mg4dash/system/Overlays.kt").readText()
        val body = src.substringAfter("internal var afterMaintenance").substringBefore("\n    }")
        assertEquals(true, body.contains("FogOverlay.maintenanceLeft(") && body.contains("HvacPopupOverlay.applyAsync(") && body.contains("HvacDrawerOverlay.applyAsync(") && body.contains("GlobalCallBanner.start("))
        // All exist as called (a rename breaks the compile, not this test)
        FogOverlay::maintenanceLeft; HvacPopupOverlay::applyAsync; app.mg4dash.system.HvacDrawerOverlay::applyAsync; app.mg4dash.ui.GlobalCallBanner::start
    }
}
