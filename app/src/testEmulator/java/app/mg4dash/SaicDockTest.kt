package app.mg4dash

import app.mg4dash.ui.Fullscreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #215: SAIC's dock hidden again by home on the older firmwares only, never in maintenance, only in full screen. */
class SaicDockTest {
    @Test fun onlyOlderFirmwaresInFullScreenOutOfMaintenance() {
        assertTrue(Fullscreen.redoWanted(legacy = true, maintenance = false, fullscreen = true))
        assertFalse("A9 firmwares: nothing changes", Fullscreen.redoWanted(legacy = false, maintenance = false, fullscreen = true))
        assertFalse("maintenance", Fullscreen.redoWanted(legacy = true, maintenance = true, fullscreen = true))
        assertFalse("full screen off", Fullscreen.redoWanted(legacy = true, maintenance = false, fullscreen = false))
    }

    @Test fun systemUiWindowsFromTheDump() {
        val dump = """
          Window #2 Window{a1 u0 NavigationBar}:
            mDisplayId=0 stackId=0 mSession=Session{x 2780:1000} mClient=y
            mOwnerUid=1000 mShowToOwnerOnly=false package=com.android.systemui appop=NONE
            mAttrs={(0,0)(80x720) gr=LEFT ty=NAVIGATION_BAR fmt=TRANSLUCENT}
            mFrame=[0,0][80,720] last=[0,0][80,720]
            isOnScreen=true
            isVisible=true
          Window #1 Window{b2 u0 hvac page}:
            mOwnerUid=1000 mShowToOwnerOnly=false package=com.android.systemui appop=SYSTEM_ALERT_WINDOW
            mAttrs={(0,0)(fillxfill) ty=SYSTEM_ALERT fmt=TRANSLUCENT}
            mFrame=[0,0][1920,720] last=[0,0][1920,720]
            isOnScreen=false
          Window #0 Window{c3 u0 app.mg4dash/app.mg4dash.MainActivity}:
            package=app.mg4dash
            mAttrs={(0,0)(fillxfill) ty=BASE_APPLICATION}
            mFrame=[0,0][1920,720] last=[0,0][1920,720]
            isOnScreen=true
        """.trimIndent().lines()
        assertEquals(listOf("NavigationBar NAVIGATION_BAR 80x720@0,0"), Fullscreen.parseSystemUiWindows(dump))
    }
}
