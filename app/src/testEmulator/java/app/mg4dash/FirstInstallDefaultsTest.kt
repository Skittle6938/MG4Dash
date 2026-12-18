package app.mg4dash

import android.content.Context
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A new user gets the Hero view, slim left dock and no panel outline; an existing install keeps what it had, and the defaults come once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FirstInstallDefaultsTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(c)

    @Before fun empty() { prefs.raw.edit().clear().commit() }

    @Test fun freshInstallHeroView() {
        assertTrue(LauncherApp.firstInstallDefaults(prefs.raw))
        assertEquals(Prefs.STYLE_HERO, prefs.homeStyle)
        assertTrue(prefs.fullscreen)
        assertTrue(prefs.verticalDock)
        assertEquals(1, prefs.barSide)
        assertFalse(prefs.wideBar)
        assertTrue(prefs.dockSlim)
        assertTrue(prefs.dockShowMap)
        assertEquals(2, prefs.panelOutline)
    }

    @Test fun existingInstallUnchanged() {
        prefs.raw.edit().putInt("theme_bg", 1).putBoolean("fullscreen", false).commit()
        assertFalse(LauncherApp.firstInstallDefaults(prefs.raw))
        assertEquals("standard home kept", 0, prefs.homeStyle)
        assertFalse("bottom dock kept", prefs.verticalDock); assertFalse("narrow kept", prefs.wideBar)
        assertFalse("slim dock not forced", prefs.dockSlim)
        assertFalse(prefs.raw.contains("vertical_dock")); assertFalse(prefs.raw.contains("wide_bar"))
        assertFalse(prefs.raw.contains("home_style")); assertFalse(prefs.raw.contains("panel_none"))
    }

    @Test fun onlyOnce() {
        LauncherApp.firstInstallDefaults(prefs.raw)
        prefs.homeStyle = 0
        prefs.verticalDock = false; prefs.wideBar = false; prefs.dockSlim = false
        prefs.raw.edit().commit()
        // A restart
        assertFalse(LauncherApp.firstInstallDefaults(prefs.raw))
        assertEquals(0, prefs.homeStyle)
        assertFalse(prefs.verticalDock); assertFalse(prefs.wideBar); assertFalse(prefs.dockSlim)
    }
}
