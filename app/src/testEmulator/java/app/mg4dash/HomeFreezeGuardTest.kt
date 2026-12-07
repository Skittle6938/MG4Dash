package app.mg4dash

import app.mg4dash.system.Rescue
import app.mg4dash.ui.BootSplashActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #193: a home that never showed or froze looked fine to MG4Dash Rescue, its sign of life given at the end of the
 * start. Now home's first frame gives it, or a start hidden behind another app a little later; the boot screen puts
 * SAIC home back when MG4Dash home cannot open.
 */
class HomeFreezeGuardTest {
    private val own = "app.mg4dash"
    private val homes = setOf("com.saicmotor.launcher", "com.android.settings", own)

    @Test fun hiddenBehindAnotherAppGivesTheSignOfLife() {
        assertTrue(Rescue.hiddenStart(false, "com.allgo.app.androidauto", own, homes))
    }

    @Test fun noSignOfLifeWithoutHomesFrame() {
        // MG4Dash itself in front without a frame: frozen or never drawn
        assertFalse(Rescue.hiddenStart(false, own, own, homes))
        // A home screen in front (SAIC home, Android's waiting home): MG4Dash home did not come
        assertFalse(Rescue.hiddenStart(false, "com.saicmotor.launcher", own, homes))
        assertFalse(Rescue.hiddenStart(false, "com.android.settings", own, homes))
        // Front unknown
        assertFalse(Rescue.hiddenStart(false, null, own, homes))
    }

    @Test fun homeDrawnAlreadyGaveIt() {
        assertFalse(Rescue.hiddenStart(true, "com.allgo.app.androidauto", own, homes))
    }

    @Test fun theEndOfTheStartNoLongerGivesTheSignOfLife() {
        val src = listOf(File("src/main/java/app/mg4dash/LauncherApp.kt"), File("app/src/main/java/app/mg4dash/LauncherApp.kt"))
            .first { it.exists() }.readText()
        // Only the maintenance start keeps it (MG4Dash is not home there: the rescue leaves it alone)
        assertEquals(1, Regex("""Rescue\.alive\(this\)""").findAll(src).count())
        assertTrue(src.contains("\"rescue\" -> { app.mg4dash.system.Rescue.start(this); app.mg4dash.system.Rescue.alive(this) }"))
        assertTrue(src.contains("Rescue.aliveIfHidden(this)"))
    }

    @Test fun bootScreenFallsBackOnlyOutsideMaintenance() {
        assertTrue(BootSplashActivity.fallsBackToStock(opened = false, maintenance = false))
        assertFalse(BootSplashActivity.fallsBackToStock(opened = true, maintenance = false))
        assertFalse(BootSplashActivity.fallsBackToStock(opened = false, maintenance = true))
    }

    /** The rescue file of a USB key: its own message, kept for MG4Dash's light start (home closes in maintenance). */
    @Test fun usbRescueHasItsMessage() {
        assertEquals(R.string.rescue_usb, Rescue.noticeText("usb"))
        assertEquals(null, Rescue.noticeText(null))
        assertEquals(null, Rescue.noticeText("recompiled"))
    }
}
