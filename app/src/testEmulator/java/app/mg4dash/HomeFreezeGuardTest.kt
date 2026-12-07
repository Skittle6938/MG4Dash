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

    // ── Replace SAIC home only with the safety net in place (#193 review, case 10) ──

    @Test fun replaceWaitsForTheRescueOfThisVersion() {
        val v = Rescue.BUNDLED_VERSION
        assertTrue(Rescue.ready(v, "$v:1700000000000", v))
        assertTrue("a later rescue", Rescue.ready(v + 1, "${v + 1}:1", v))
        assertFalse("not installed yet (first install, 30 s after the start)", Rescue.ready(-1, null, v))
        assertFalse("older rescue installed", Rescue.ready(v - 1, "${v - 1}:1", v))
        assertFalse("installed, never answered", Rescue.ready(v, null, v))
        assertFalse("installed, only the old one answered", Rescue.ready(v, "${v - 1}:1", v))
        assertFalse("damaged answer", Rescue.ready(v, "garbage", v))
    }

    @Test fun theReplaceButtonAsksTheRescueFirst() {
        val src = listOf(File("src/main/java/app/mg4dash/settings/SettingsActivity.kt"), File("app/src/main/java/app/mg4dash/settings/SettingsActivity.kt"))
            .first { it.exists() }.readText()
        val confirm = src.substringAfter("private fun confirmReplace()").substringBefore("private fun confirmValet()")
        assertTrue(confirm.indexOf("Rescue.ready(this)") in 0 until confirm.indexOf("HomeSwitcher.replaceStock"))
    }

    // ── The main thread's stack written once per stall (case 16) ──

    @Test fun aStallIsWrittenOnceThenNothing() {
        assertEquals(app.mg4dash.system.MainWatch.Report.NONE, app.mg4dash.system.MainWatch.report(5_000, false))
        assertEquals(app.mg4dash.system.MainWatch.Report.NONE, app.mg4dash.system.MainWatch.report(10_000, false))
        assertEquals(app.mg4dash.system.MainWatch.Report.WRITE, app.mg4dash.system.MainWatch.report(10_001, false))
        assertEquals("once", app.mg4dash.system.MainWatch.Report.NONE, app.mg4dash.system.MainWatch.report(60_000, true))
        assertEquals(app.mg4dash.system.MainWatch.Report.RESET, app.mg4dash.system.MainWatch.report(2_000, true))
    }

    // ── Package changes of "Replace SAIC home" off the main thread (case 15) ──

    @Test fun replaceSwitchesTheRadiosOffTheMainThread() {
        val src = listOf(File("src/main/java/app/mg4dash/system/HomeSwitcher.kt"), File("app/src/main/java/app/mg4dash/system/HomeSwitcher.kt"))
            .first { it.exists() }.readText()
        val replace = src.substringAfter("fun replaceStock(").substringBefore("private fun radiosBack")
        assertFalse(replace.contains("RadioDashGuard.maintenanceOff(context)"))
        assertTrue(replace.contains("radiosBack(context)"))
    }
}
