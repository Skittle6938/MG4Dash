package app.mg4dash

import app.mg4dash.system.WebEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #180: the recent web engine's install checks the room first and says why it failed. */
class WebEngineTest {
    @Test fun roomIsTheDownloadTwiceAndAMargin() {
        // About 0.64 GB: the download and the installer's copy of it
        assertEquals(2 * WebEngine.SIZE + 150_000_000L, WebEngine.NEEDED)
        assertTrue(WebEngine.NEEDED in 600_000_000L..700_000_000L)
    }

    @Test fun notEnoughRoomStopsBeforeTheDownload() {
        assertFalse(WebEngine.roomFor(400_000_000L))
        assertTrue(WebEngine.roomFor(WebEngine.NEEDED))
        // A download left by an earlier try counts as room already taken
        assertTrue(WebEngine.roomFor(WebEngine.NEEDED - WebEngine.SIZE, WebEngine.SIZE))
    }

    @Test fun theRefusalShowsTheInstallersCodeAndWords() {
        assertEquals("-4 INSTALL_FAILED_INSUFFICIENT_STORAGE: no room", WebEngine.refusal(-4, "INSTALL_FAILED_INSUFFICIENT_STORAGE: no room"))
        assertEquals("status 1", WebEngine.refusal(1, null))
        assertEquals("status 1", WebEngine.refusal(1, " "))
    }

    @Test fun theInstallerIsGivenAWideMargin() {
        // 3 s on the car for #98: 15 minutes never cut an install still running
        assertEquals(15 * 60_000L, WebEngine.ANSWER_MS)
    }
}
