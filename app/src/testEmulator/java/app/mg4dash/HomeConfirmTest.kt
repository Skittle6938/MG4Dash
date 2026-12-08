package app.mg4dash

import app.mg4dash.system.HomeConfirm
import app.mg4dash.system.HomeSwitcher
import org.junit.Assert.assertEquals
import org.junit.Test

/** #196: MG4Dash confirmed as the home within 30 s after "Replace SAIC home" (the rescue keeps the time). */
class HomeConfirmTest {
    @Test fun timeLeft() {
        val rows = listOf(
            // value, boot, now → time left (null: nothing to show)
            Triple(null, 7, 1_000L) to null,
            Triple("7:31000", 7, 1_000L) to 30_000L,
            Triple("7:31000", 7, 30_999L) to 1L,
            Triple("7:31000", 7, 31_000L) to null,
            // Another boot's: the rescue decides, the window shows nothing
            Triple("6:31000", 7, 1_000L) to null,
            Triple("x:31000", 7, 1_000L) to null,
            Triple("7", 7, 1_000L) to null,
        )
        for ((r, want) in rows) assertEquals("$r", want, HomeConfirm.remainingMs(r.first, r.second, r.third))
    }

    @Test fun theValueMatchesTheRescue() {
        assertEquals("7:31000", HomeConfirm.value(7, 1_000L))
        assertEquals(30_000L, HomeConfirm.WINDOW_MS)
        assertEquals("app.mg4dash.rescue.CONFIRM", HomeConfirm.ACTION)
        assertEquals("mg4dash_confirm", HomeConfirm.KEY)
    }

    @Test fun ownHomesAreTheRescuesList() {
        assertEquals(listOf("app.mg4dash.MainActivity", "app.mg4dash.ui.BootSplashActivity"), HomeSwitcher.OWN_HOMES)
    }
}
