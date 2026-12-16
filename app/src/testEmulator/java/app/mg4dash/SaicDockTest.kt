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

    @Test fun atStartHiddenAgainOnceSystemUiHasHadTimeToPutItsDockUp() {
        // 15/12 (R46): no SystemUI window 2 s after the first hide, the dock came later and stayed
        assertEquals(0L, Fullscreen.START_REDO_MS.first())
        assertTrue(Fullscreen.START_REDO_MS.any { it >= 5_000L })
        assertTrue(Fullscreen.START_REDO_MS.last() in 10_000L..30_000L)
    }

    @Test fun afterTheClimatePageWaitsForHomeToHaveTheFocusBack() {
        // 15/12 18:28:51 and 18:36:20: page closed, home not focused yet 600 ms later, bars left
        assertEquals(Fullscreen.PageStep.REDO, Fullscreen.pageStep(focused = true, waited = 0L))
        assertEquals(Fullscreen.PageStep.WAIT, Fullscreen.pageStep(focused = false, waited = 0L))
        assertEquals(Fullscreen.PageStep.REDO, Fullscreen.pageStep(focused = true, waited = 1_500L))
        assertEquals(Fullscreen.PageStep.GIVE_UP, Fullscreen.pageStep(focused = false, waited = Fullscreen.FOCUS_WAIT_MS))
        var waited = 0L; var polls = 0
        while (Fullscreen.pageStep(false, waited) == Fullscreen.PageStep.WAIT) { waited += Fullscreen.FOCUS_POLL_MS; polls++ }
        assertTrue("a few seconds at most", waited <= Fullscreen.FOCUS_WAIT_MS && polls in 5..20)
    }
}
