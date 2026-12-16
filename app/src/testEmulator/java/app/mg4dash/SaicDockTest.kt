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

    @Test fun atStartLookedForLaterAndHiddenOnlyWhenOnScreen() {
        // 15/12 (R46): no SystemUI window 2 s after the first hide; the dock looked for until 2 min after start
        assertTrue(Fullscreen.START_CHECK_MS.toList() == listOf(5_000L, 15_000L, 30_000L, 60_000L, 120_000L))
        val dock = listOf("NavigationBar NAVIGATION_BAR 142x640@0,80", "StatusBar STATUS_BAR 1920x80@0,0")
        assertTrue(Fullscreen.dockShown(dock))
        assertFalse(Fullscreen.dockShown(listOf("StatusBar STATUS_BAR 1920x80@0,0")))
        assertFalse(Fullscreen.dockShown(emptyList()))
        // Dock absent (R59 to R73, already hidden): nothing moves
        assertFalse(Fullscreen.startRedo(wanted = true, dock = false, focused = true))
        // Dock seen at +30 s, home in front: hidden again
        assertTrue(Fullscreen.startRedo(wanted = true, dock = true, focused = true))
        // Home without the focus (an app opened meanwhile): nothing
        assertFalse(Fullscreen.startRedo(wanted = true, dock = true, focused = false))
        // A9 firmware, maintenance or full screen off: nothing
        assertFalse(Fullscreen.startRedo(wanted = false, dock = true, focused = true))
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
