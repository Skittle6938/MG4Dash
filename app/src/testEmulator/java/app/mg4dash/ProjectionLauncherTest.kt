package app.mg4dash

import android.content.ComponentName
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ServiceInfo
import android.os.Bundle
import app.mg4dash.system.Apps
import app.mg4dash.ui.Dock
import app.mg4dash.ui.ProjectionTileCard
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

/**
 * MG4Play detection ([Dock.isMg4Play], [Dock.carPlayConnects]) and no-phone projection opening rules
 * ([Dock.openProjectionWithoutPhone], [Dock.openLinkWithoutPhone], [Dock.openCarPlayWithoutPhone]).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProjectionLauncherTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun installCarPlay(meta: Bundle? = null) {
        val pkg = PackageInfo().apply {
            packageName = Apps.CARPLAY.packageName
            applicationInfo = ApplicationInfo().apply {
                packageName = Apps.CARPLAY.packageName
                metaData = meta
            }
        }
        shadowOf(app.packageManager).installPackage(pkg)
    }

    private fun registerCarPlayTileService() {
        val cn = ComponentName(Apps.CARPLAY.packageName, "${Apps.CARPLAY.packageName}.ProjectionTileService")
        val pm = shadowOf(app.packageManager)
        pm.addOrUpdateService(ServiceInfo().apply {
            packageName = cn.packageName
            name = cn.className
            exported = true
        })
        pm.addIntentFilterForService(cn, IntentFilter(ProjectionTileCard.CARPLAY_ACTION))
    }

    @Test fun isMg4PlayReturnsFalseWhenNotInstalledOrStock() {
        assertFalse(Dock.isMg4Play(app))
        installCarPlay(meta = null)
        assertFalse(Dock.isMg4Play(app))
        installCarPlay(meta = Bundle().apply { putString("other.key", "1") })
        assertFalse(Dock.isMg4Play(app))
    }

    @Test fun isMg4PlayDetectsMetaData() {
        installCarPlay(meta = Bundle().apply { putBoolean("mg4dash.shortcuts_pull", true) })
        assertTrue(Dock.isMg4Play(app))
    }

    @Test fun isMg4PlayDetectsTileServiceFallback() {
        installCarPlay(meta = null)
        assertFalse(Dock.isMg4Play(app))
        registerCarPlayTileService()
        assertTrue(Dock.isMg4Play(app))
    }

    @Test fun carPlayConnectsReadsConnectMetaData() {
        assertFalse(Dock.carPlayConnects(app))
        installCarPlay(meta = Bundle().apply { putBoolean(Dock.EXTRA_CONNECT, false) })
        assertFalse(Dock.carPlayConnects(app))
        installCarPlay(meta = Bundle().apply { putBoolean(Dock.EXTRA_CONNECT, true) })
        assertTrue(Dock.carPlayConnects(app))
    }

    @Test fun openWithoutPhoneDecisions() {
        // Android Auto button: opens MG4Link, never stock AllGo AA (even if MG4Play is installed)
        assertEquals(Apps.ANDROID_AUTO.packageName, Dock.openProjectionWithoutPhone(carPlay = false, mg4Link = true, mg4Play = false))
        assertEquals(Apps.ANDROID_AUTO.packageName, Dock.openProjectionWithoutPhone(carPlay = false, mg4Link = true, mg4Play = true))
        assertNull(Dock.openProjectionWithoutPhone(carPlay = false, mg4Link = false, mg4Play = false))
        assertNull(Dock.openProjectionWithoutPhone(carPlay = false, mg4Link = false, mg4Play = true))

        // CarPlay button: opens MG4Play, never stock AllGo CarPlay (even if MG4Link is installed)
        assertEquals(Apps.CARPLAY.packageName, Dock.openProjectionWithoutPhone(carPlay = true, mg4Link = false, mg4Play = true))
        assertEquals(Apps.CARPLAY.packageName, Dock.openProjectionWithoutPhone(carPlay = true, mg4Link = true, mg4Play = true))
        assertNull(Dock.openProjectionWithoutPhone(carPlay = true, mg4Link = false, mg4Play = false))
        assertNull(Dock.openProjectionWithoutPhone(carPlay = true, mg4Link = true, mg4Play = false))

        // Individual helpers stay consistent
        assertTrue(Dock.openLinkWithoutPhone(carPlay = false, mg4Link = true))
        assertFalse(Dock.openLinkWithoutPhone(carPlay = false, mg4Link = false))
        assertFalse(Dock.openLinkWithoutPhone(carPlay = true, mg4Link = true))

        assertTrue(Dock.openCarPlayWithoutPhone(carPlay = true, mg4Play = true))
        assertFalse(Dock.openCarPlayWithoutPhone(carPlay = true, mg4Play = false))
        assertFalse(Dock.openCarPlayWithoutPhone(carPlay = false, mg4Play = true))
    }
}
