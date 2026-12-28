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
        val dock = listOf(Fullscreen.Win("NavigationBar", "com.android.systemui", "NAVIGATION_BAR", "142x640@0,80"),
            Fullscreen.Win("StatusBar", "com.android.systemui", "STATUS_BAR", "1920x80@0,0"))
        assertTrue(Fullscreen.dockShown(dock))
        assertFalse(Fullscreen.dockShown(dock.drop(1)))
        assertFalse("another app's window of that name", Fullscreen.dockShown(listOf(Fullscreen.Win("NavigationBar", "com.other", "APPLICATION_OVERLAY", "142x640@0,80"))))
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

    @Test fun windowsBesidesMg4DashByPackageAndOnScreen() {
        // #215: what a bar left over at start really is, whoever owns it
        val dump = """
          Window #3 Window{a1 u0 NavigationBar}:
            mOwnerUid=10012 mShowToOwnerOnly=false package=com.android.systemui appop=NONE
            mAttrs={(0,80)(142x640) ty=NAVIGATION_BAR fmt=TRANSLUCENT}
            mFrame=[0,80][142,720] last=[0,80][142,720]
            isOnScreen=true
          Window #2 Window{b2 u0 SideDock}:
            mOwnerUid=10050 mShowToOwnerOnly=false package=com.saicmotor.hmi.launcher appop=SYSTEM_ALERT_WINDOW
            mAttrs={(0,0)(142x720) ty=APPLICATION_OVERLAY fmt=TRANSLUCENT}
            mFrame=[0,0][142,720] last=[0,0][142,720]
            isOnScreen=true
          Window #1 Window{c3 u0 Hidden}:
            mOwnerUid=10051 mShowToOwnerOnly=false package=com.other appop=NONE
            mAttrs={(0,0)(fillxfill) ty=APPLICATION_OVERLAY fmt=TRANSLUCENT}
            mFrame=[0,0][1920,720] last=[0,0][1920,720]
            isOnScreen=false
          Window #0 Window{d4 u0 app.mg4dash/app.mg4dash.MainActivity}:
            mOwnerUid=10100 mShowToOwnerOnly=true package=app.mg4dash appop=NONE
            mAttrs={(0,0)(fillxfill) ty=BASE_APPLICATION}
            mFrame=[0,0][1920,720] last=[0,0][1920,720]
            isOnScreen=true
        """.trimIndent().lines()
        val wins = Fullscreen.parseWindows(dump)
        assertEquals(listOf("com.android.systemui", "com.saicmotor.hmi.launcher", "app.mg4dash"), wins.map { it.pkg })
        assertEquals("NavigationBar com.android.systemui NAVIGATION_BAR 142x640@0,80 | SideDock com.saicmotor.hmi.launcher APPLICATION_OVERLAY 142x720@0,0",
            Fullscreen.othersLine(wins))
        assertEquals("none", Fullscreen.othersLine(wins.filter { it.pkg == "app.mg4dash" }))
        assertEquals(listOf("NavigationBar NAVIGATION_BAR 142x640@0,80"), Fullscreen.parseSystemUiWindows(dump))
        assertTrue(Fullscreen.AFTER_PAGE_LOOK_MS == 5_000L)
    }

    @Test fun afterClimatePageSkipsForceWhenNoSaicBarVisible() {
        val nav = Fullscreen.Win("NavigationBar", "com.android.systemui", "NAVIGATION_BAR", "142x640@0,80")
        val status = Fullscreen.Win("StatusBar", "com.android.systemui", "STATUS_BAR", "1920x80@0,0")
        val hvac = Fullscreen.Win("hvac page", "com.android.systemui", "APPLICATION_OVERLAY", "1920x640@0,80")
        val fakeNav = Fullscreen.Win("NavigationBar", "com.other", "APPLICATION_OVERLAY", "142x640@0,80")
        val fakeStatus = Fullscreen.Win("StatusBar", "com.other", "APPLICATION_OVERLAY", "1920x80@0,0")

        assertTrue(Fullscreen.saicBarsShown(listOf(nav)))
        assertTrue(Fullscreen.saicBarsShown(listOf(status)))
        assertTrue(Fullscreen.saicBarsShown(listOf(nav, status)))
        assertFalse(Fullscreen.saicBarsShown(listOf(hvac)))
        assertFalse(Fullscreen.saicBarsShown(listOf(fakeNav, fakeStatus)))
        assertFalse(Fullscreen.saicBarsShown(emptyList()))
        assertEquals(null, Fullscreen.barsState(emptyList()))
        assertEquals(false, Fullscreen.barsState(listOf(hvac)))
        assertEquals(true, Fullscreen.barsState(listOf(status)))

        assertFalse("no bar on screen: skip blind force flash", Fullscreen.pageRedo(wanted = true, focused = true, saicBars = false))
        assertTrue("bar visible: force hide", Fullscreen.pageRedo(wanted = true, focused = true, saicBars = true))
        assertTrue("unreadable dump: keep #215 fallback", Fullscreen.pageRedo(wanted = true, focused = true, saicBars = null))
        assertFalse(Fullscreen.pageRedo(wanted = false, focused = true, saicBars = true))
        assertFalse(Fullscreen.pageRedo(wanted = true, focused = false, saicBars = true))
        assertFalse(Fullscreen.pageRedo(wanted = false, focused = true, saicBars = null))
        assertFalse(Fullscreen.pageRedo(wanted = true, focused = false, saicBars = null))
    }
}
