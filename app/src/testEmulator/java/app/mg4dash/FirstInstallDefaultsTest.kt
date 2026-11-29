package app.mg4dash

import android.content.Context
import app.mg4dash.system.Prefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A new user gets the wide side bar (29/11, owner); an existing install keeps what it had, and the defaults come once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FirstInstallDefaultsTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(c)

    @Before fun empty() { prefs.raw.edit().clear().commit() }

    @Test fun freshInstallWideSideBar() {
        assertTrue(LauncherApp.firstInstallDefaults(prefs.raw))
        assertTrue(prefs.verticalDock); assertTrue(prefs.wideBar)
    }

    @Test fun existingInstallUnchanged() {
        prefs.raw.edit().putInt("theme_bg", 1).putBoolean("fullscreen", false).commit()
        assertFalse(LauncherApp.firstInstallDefaults(prefs.raw))
        assertFalse("bottom dock kept", prefs.verticalDock); assertFalse("narrow kept", prefs.wideBar)
        assertFalse(prefs.raw.contains("vertical_dock")); assertFalse(prefs.raw.contains("wide_bar"))
    }

    @Test fun onlyOnce() {
        LauncherApp.firstInstallDefaults(prefs.raw)
        prefs.verticalDock = false; prefs.wideBar = false
        prefs.raw.edit().commit()
        // A restart
        assertFalse(LauncherApp.firstInstallDefaults(prefs.raw))
        assertFalse(prefs.verticalDock); assertFalse(prefs.wideBar)
    }
}
