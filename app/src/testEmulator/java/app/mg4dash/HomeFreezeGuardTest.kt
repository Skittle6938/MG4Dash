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
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28])
class HomeFreezeGuardTest {
    private val own = "app.mg4dash"
    private val homes = setOf("com.saicmotor.launcher", "com.android.settings", own)

    private fun c(pkg: String, cls: String) = android.content.ComponentName(pkg, cls)

    @Test fun hiddenBehindAnotherAppGivesTheSignOfLife() {
        assertTrue(Rescue.hiddenStart(false, c("com.allgo.app.androidauto", "com.allgo.app.MainActivity"), own, homes))
    }

    @Test fun noSignOfLifeWithoutHomesFrame() {
        // MG4Dash itself in front without a frame: frozen or never drawn
        assertFalse(Rescue.hiddenStart(false, c(own, "app.mg4dash.MainActivity"), own, homes))
        // Front unknown
        assertFalse(Rescue.hiddenStart(false, null, own, homes))
    }

    @Test fun ownBootScreenInFrontIsNotHidden() {
        assertFalse(Rescue.hiddenStart(false, c(own, BootSplashActivity::class.java.name), own, homes))
    }

    @Test fun saicHomeInFrontIsNotHidden() {
        assertFalse(Rescue.hiddenStart(false, c("com.saicmotor.launcher", "com.saicmotor.launcher.view.MainActivity"), own, homes))
    }

    @Test fun androidsWaitingHomeInFrontIsNotHidden() {
        assertFalse(Rescue.hiddenStart(false, c("com.android.settings", "com.android.settings.FallbackHome"), own, homes))
    }

    @Test fun androidsHomeChooserInFrontIsNotHidden() {
        // Not a home itself (no HOME category): the chooser Android shows when no home is set
        assertFalse(Rescue.hiddenStart(false, c("android", "com.android.internal.app.ResolverActivity"), own, homes))
        assertFalse(Rescue.hiddenStart(false, c("android", "com.android.internal.app.ChooserActivity"), own, homes))
    }

    @Test fun rescuesUpdatingScreenInFrontIsNotHidden() {
        assertFalse(Rescue.hiddenStart(false, c(Rescue.PKG, "app.mg4dash.rescue.UpdatingActivity"), own, homes))
    }

    /** #222: another launcher picked in Android keeps its place, the rescue does not put MG4Dash back over it. */
    @Test fun anotherLauncherChosenGivesTheSignOfLife() {
        assertTrue(Rescue.otherHomeChosen(false, c("com.other.launcher", "com.other.launcher.Home"), own))
        assertFalse("already given", Rescue.otherHomeChosen(true, c("com.other.launcher", "com.other.launcher.Home"), own))
        for (home in listOf(null, c("com.saicmotor.launcher", "com.saicmotor.launcher.view.MainActivity"), c("com.saicmotor.hmi.launcher", "x.Main"),
            c("android", "com.android.internal.app.ResolverActivity"), c("com.android.settings", "com.android.settings.FallbackHome"),
            c(own, "app.mg4dash.MainActivity"), c(Rescue.PKG, "app.mg4dash.rescue.UpdatingActivity")))
            assertFalse("$home", Rescue.otherHomeChosen(false, home, own))
    }

    @Test fun homeDrawnAlreadyGaveIt() {
        assertFalse(Rescue.hiddenStart(true, c("com.allgo.app.androidauto", "com.allgo.app.MainActivity"), own, homes))
    }

    @Test fun theEndOfTheStartNoLongerGivesTheSignOfLife() {
        val src = listOf(File("src/main/java/app/mg4dash/LauncherApp.kt"), File("app/src/main/java/app/mg4dash/LauncherApp.kt"))
            .first { it.exists() }.readText()
        // Not even the maintenance start any more (audit A1: no home drawn there, RescueMaintenanceSignTest)
        assertEquals(0, Regex("""Rescue\.alive\(this\)""").findAll(src).count())
        assertTrue(src.contains("\"rescue\" -> app.mg4dash.system.Rescue.start(this)"))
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
        assertEquals(R.string.rescue_confirm, Rescue.noticeText("confirm"))
        assertEquals(R.string.rescue_star, Rescue.noticeText("star"))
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
        val src = listOf(File("src/main/java/app/mg4dash/settings/HomeReplacementController.kt"), File("app/src/main/java/app/mg4dash/settings/HomeReplacementController.kt"))
            .first { it.exists() }.readText()
        val confirm = src.substringAfter("fun confirmReplace()").substringBefore("fun confirmValet()")
        assertTrue(confirm.indexOf("Rescue.ready(activity)") in 0 until confirm.indexOf("HomeSwitcher.replaceStock"))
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
