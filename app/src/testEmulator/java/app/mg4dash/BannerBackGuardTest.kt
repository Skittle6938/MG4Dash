package app.mg4dash

import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * #193 review: the maintenance banner's "Back to MG4Dash" (and MG4Dash chosen again as the home) makes it the home, as
 * Settings' Replace: the same guard, the rescue of this version installed and answering first.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BannerBackGuardTest {
    @Test fun refusedWhileTheRescueIsNotReady() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = Prefs(ctx)
        prefs.valetMode = true
        val toasts = app.mg4dash.ui.Toasts.sent.size
        assertFalse(Maintenance.backToDash(ctx, ready = false))
        assertTrue("maintenance kept, SAIC home not replaced", prefs.valetMode)
        assertTrue("told", app.mg4dash.ui.Toasts.sent.size > toasts)
        assertEquals(ctx.getString(R.string.st_replace_wait_rescue), app.mg4dash.ui.Toasts.sent.last().text.toString())
        prefs.valetMode = false
    }

    @Test fun goesBackOnceReady() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = Prefs(ctx)
        prefs.valetMode = true
        Maintenance.backToDash(ctx, ready = true)
        assertFalse("maintenance left", prefs.valetMode)
    }

    @Test fun theBannerGoesThroughTheGuard() {
        // The banner's button and the "chosen as the home" path both call backToDash, whose default is Rescue.ready
        val src = listOf(java.io.File("src/main/java/app/mg4dash/ui/ValetBanner.kt"), java.io.File("app/src/main/java/app/mg4dash/ui/ValetBanner.kt"))
            .first { it.exists() }.readText()
        assertTrue(src.contains("Maintenance.backToDash(app)"))
        val m = listOf(java.io.File("src/main/java/app/mg4dash/system/Maintenance.kt"), java.io.File("app/src/main/java/app/mg4dash/system/Maintenance.kt"))
            .first { it.exists() }.readText()
        assertTrue(m.contains("fun backToDash(context: Context, ready: Boolean = Rescue.ready(context))"))
        assertEquals("one replaceStock in maintenance, inside backToDash", 1, Regex("""HomeSwitcher.replaceStock""").findAll(m).count())
    }
}
