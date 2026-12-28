package app.mg4dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * 09/12: the car version's embedded APKs are the versions MG4Dash expects (the audit found Rescue's code at 20 and its
 * embedded APK still at 19: MG4Dash would have taken the old one for the new).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class EmbeddedApksTest {
    private fun versionOf(asset: String): Long {
        val f = File("src/car/assets/$asset")
        val info = RuntimeEnvironment.getApplication().packageManager.getPackageArchiveInfo(f.absolutePath, 0)
            ?: error("$asset unreadable")
        return info.longVersionCode
    }

    @Test fun rescueIsTheBundledVersion() {
        assertEquals(app.mg4dash.system.Rescue.BUNDLED_VERSION, versionOf("rescue.apk"))
        val gradle = File("../rescue/build.gradle.kts").readText()
        assertEquals(Regex("""versionCode = (\d+)""").find(gradle)!!.groupValues[1].toLong(), versionOf("rescue.apk"))
    }

    /** Its code too, not only its number: what the last changes added is in it. */
    @Test fun rescueKnowsTheRadioBridge() {
        val dex = java.util.zip.ZipFile(File("src/car/assets/rescue.apk")).use { z -> z.getInputStream(z.getEntry("classes.dex")).readBytes() }
        assertTrue("rescue.apk was not rebuilt", String(dex, Charsets.ISO_8859_1).contains(app.mg4dash.system.RadioBridge.PREFIX))
    }

    @Test fun overlaysAreTheBundledVersions() {
        assertEquals(app.mg4dash.system.FogOverlay.BUNDLED_VERSION, versionOf("overlay_nofog.apk"))
        assertEquals(app.mg4dash.system.HvacPopupOverlay.BUNDLED_VERSION, versionOf("overlay_hvacpopup.apk"))
        for (v in app.mg4dash.system.VolumeOverlay.Variant.values()) assertEquals(app.mg4dash.system.VolumeOverlay.BUNDLED_VERSION, versionOf(v.asset))
    }

    @Test fun radioBridgesAreValidAndHaveExactVersionCodes() {
        val pm = RuntimeEnvironment.getApplication().packageManager
        fun info(asset: String) = pm.getPackageArchiveInfo(File("src/car/assets/$asset").absolutePath, 0)
            ?: error("$asset unreadable")

        val a9 = info(app.mg4dash.radio.bridge.BridgeInstall.A9_ASSET)
        assertEquals("com.saicmotor.radio", a9.packageName)
        assertEquals(2L, a9.longVersionCode)
        assertTrue(a9.versionName!!.startsWith(app.mg4dash.radio.bridge.BridgeInstall.A9_PREFIX))

        for (asset in listOf(app.mg4dash.radio.bridge.BridgeInstall.SWI68_ASSET, app.mg4dash.radio.bridge.BridgeInstall.SWI133_ASSET)) {
            val p = info(asset)
            assertEquals("com.saicmotor.service.radio", p.packageName)
            assertEquals(1L, p.longVersionCode)
            assertTrue(p.versionName!!.startsWith(app.mg4dash.radio.bridge.BridgeInstall.P_BRIDGE_PREFIX))
        }

        val sc = info(app.mg4dash.radio.bridge.BridgeInstall.SHORTCUT_ASSET)
        assertEquals("com.saicmotor.hmi.radio", sc.packageName)
        assertEquals(1L, sc.longVersionCode)
        assertTrue(sc.versionName!!.startsWith(app.mg4dash.radio.bridge.BridgeInstall.P_SHORTCUT_PREFIX))
    }
}
