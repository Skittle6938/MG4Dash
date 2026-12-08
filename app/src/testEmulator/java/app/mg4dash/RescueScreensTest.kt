package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.HomeConfirm
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import app.mg4dash.system.Rescue
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * 1.9.1 review, the screens: Settings' "Replace anyway" once the rescue has been refused long enough, the maintenance
 * banner's second tap within 30 s, and the #196 confirmation shown again over a recreated Settings.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RescueScreensTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        Rescue.refusalsDone(ctx)
        Prefs(ctx).valetMode = false
    }

    @After fun tearDown() {
        Rescue.testReady = null
        HomeConfirm.testPending = null
        Rescue.refusalsDone(ctx)
        Maintenance.kill = {}
    }

    private fun texts(v: View): Sequence<TextView> = sequence {
        if (v is TextView) yield(v)
        else if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(texts(v.getChildAt(i)))
    }

    private fun dialogTexts() = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView?.let { texts(it).map { t -> t.text.toString() }.toList() } ?: emptyList()

    /** Refused [count] times so far, the first [minutesAgo] minutes ago. */
    private fun refusedBefore(count: Int, minutesAgo: Int) {
        Prefs(ctx).raw.edit().putLong("rescue_refused_since", System.currentTimeMillis() - minutesAgo * 60_000L)
            .putInt("rescue_refused_count", count).commit()
    }

    private fun confirmReplace(a: SettingsActivity) {
        SettingsActivity::class.java.getDeclaredMethod("confirmReplace").apply { isAccessible = true }.invoke(a)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun settingsRefusesFirstWithTheWaitMessage() {
        Rescue.testReady = false
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val toasts = app.mg4dash.ui.Toasts.sent.size
        confirmReplace(a)
        assertTrue("told to wait", app.mg4dash.ui.Toasts.sent.size > toasts)
        assertFalse("no way on yet", dialogTexts().contains(a.getString(R.string.st_replace_anyway)))
        assertTrue("SAIC home kept", HomeSwitcher.isStockEnabled(ctx))
    }

    @Test fun settingsOffersReplaceAnywayAfterTenMinutes() {
        Rescue.testReady = false
        refusedBefore(2, 11)
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        confirmReplace(a)
        val shown = dialogTexts()
        assertTrue(shown.toString(), shown.contains(a.getString(R.string.st_replace_no_rescue_title)))
        assertTrue("the warning", shown.any { it.contains(a.getString(R.string.st_replace_no_rescue_msg)) })
        assertTrue("SAIC home kept until the driver chooses", HomeSwitcher.isStockEnabled(ctx))
        val d = ShadowDialog.getLatestDialog()
        texts(d.window!!.decorView).first { it.text == a.getString(R.string.st_replace_anyway) && it.isClickable }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("SAIC home replaced", HomeSwitcher.isStockEnabled(ctx))
    }

    @Test fun bannerGoesBackOnASecondTapWithin30s() {
        Rescue.testReady = false
        Maintenance.kill = {}
        val prefs = Prefs(ctx)
        prefs.valetMode = true
        refusedBefore(2, 11)
        assertFalse("first tap: warned", Maintenance.backToDash(ctx, ready = false))
        assertTrue(app.mg4dash.ui.Toasts.sent.last().text.toString().contains(ctx.getString(R.string.st_back_no_rescue)))
        assertTrue("still in maintenance", prefs.valetMode)
        assertTrue("second tap: back", Maintenance.backToDash(ctx, ready = false))
        assertFalse("maintenance left", prefs.valetMode)
    }

    @Test fun bannerNeverGoesBackWithoutTheWarning() {
        Rescue.testReady = false
        Maintenance.kill = {}
        val prefs = Prefs(ctx)
        prefs.valetMode = true
        // Refused only now and then: no warning, so a second tap is no consent
        assertFalse(Maintenance.backToDash(ctx, ready = false))
        assertFalse(Maintenance.backToDash(ctx, ready = false))
        assertTrue(prefs.valetMode)
        prefs.valetMode = false
    }

    @Test fun theConfirmationComesBackOverARecreatedSettings() {
        val c = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        HomeConfirm.testPending = 20_000L
        c.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()
        val title = ctx.getString(R.string.home_confirm_title)
        val first = ShadowDialog.getLatestDialog()
        assertNotNull(first)
        assertTrue("shown", dialogTexts().contains(title))
        // A theme or language change recreates Settings during the 30 s
        c.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        val again = ShadowDialog.getLatestDialog()
        assertNotSame("a new window over the new Settings", first, again)
        assertTrue("shown again", again.isShowing)
        assertTrue(dialogTexts().contains(title))
        HomeConfirm.testPending = null
        again.dismiss()
    }
}
