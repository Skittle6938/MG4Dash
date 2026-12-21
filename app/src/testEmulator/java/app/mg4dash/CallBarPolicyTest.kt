package app.mg4dash

import android.provider.Settings
import app.mg4dash.system.Firmware
import app.mg4dash.system.Prefs
import app.mg4dash.ui.EmbeddedApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The SAIC call window kept in full screen (17/11), always since 24/11. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CallBarPolicyTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val policy get() = Settings.Global.getString(ctx.contentResolver, "policy_control").orEmpty()
    private fun firmware(gen: Firmware.Gen?) = Firmware::class.java.getDeclaredField("cached").apply { isAccessible = true }.set(Firmware, gen)
    private fun set(fullscreen: Boolean, callBar: Boolean) =
        ctx.getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE).edit()
            .putBoolean("fullscreen", fullscreen).putBoolean("call_bar_hidden", callBar).remove("map_app").commit()

    @After fun reset() { firmware(null); Prefs(ctx).valetMode = false }

    @Test fun onByDefault() {
        ctx.getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        EmbeddedApp.refreshImmersive(ctx)
        assertTrue(policy, policy.contains(EmbeddedApp.SAIC_PHONE))
    }

    /** Always (24/11, the settings are gone): an "off" stored before is ignored, another app's entry is kept. */
    @Test fun alwaysOnAndOthersKept() {
        Settings.Global.putString(ctx.contentResolver, "policy_control", "immersive.full=com.iternio.abrpapp")
        set(fullscreen = false, callBar = false)
        EmbeddedApp.refreshImmersive(ctx)
        assertTrue(policy, policy.contains(EmbeddedApp.SAIC_PHONE))
        assertTrue(policy, policy.contains("com.iternio.abrpapp"))
    }

    /** SystemUI claimed in status on A9 and full on legacy _P (SWI68/133/165), released in maintenance mode. */
    @Test fun systemUiClaimedByFirmwareAndReleasedInMaintenance() {
        ctx.getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        firmware(Firmware.Gen.SWI69)
        EmbeddedApp.refreshImmersive(ctx)
        assertEquals("immersive.full=${EmbeddedApp.SAIC_PHONE}:immersive.status=${EmbeddedApp.SAIC_PHONE},${EmbeddedApp.SYSTEMUI}", policy)

        firmware(Firmware.Gen.SWI165)
        EmbeddedApp.refreshImmersive(ctx)
        assertEquals("immersive.full=${EmbeddedApp.SAIC_PHONE},${EmbeddedApp.SYSTEMUI}", policy)

        Prefs(ctx).valetMode = true
        EmbeddedApp.refreshImmersive(ctx)
        assertFalse(policy, policy.contains(EmbeddedApp.SYSTEMUI))
    }
}
