package app.mg4dash

import android.app.Activity
import android.content.Intent
import android.os.Looper
import android.view.View
import app.mg4dash.system.Apps
import app.mg4dash.ui.CallBanner
import app.mg4dash.ui.Fullscreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** #213: hmi.btcall firmwares get their call screen opened after a call and a banner back to it while it lasts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CallBannerTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val present = CallBanner.present
    private val top = CallBanner.topPackage
    private val inCall = Fullscreen.inCall

    private fun phones(btcall: Boolean, btphone: Boolean) {
        CallBanner.present = { _, n -> (n == Apps.BT_CALL && btcall) || (n == Apps.BT_PHONE && btphone) }
        CallBanner.reset()
    }

    @Before fun start() { CallBanner.topPackage = { "app.mg4dash" }; Fullscreen.inCall = { false } }
    @After fun end() { CallBanner.present = present; CallBanner.topPackage = top; Fullscreen.inCall = inCall; CallBanner.reset() }

    @Test fun onlyOnHmiBtcallFirmwares() {
        phones(btcall = true, btphone = false); assertTrue("SWI68: hmi.btcall only", CallBanner.applies(ctx))
        phones(btcall = false, btphone = true); assertFalse("SWI69: the A9 phone", CallBanner.applies(ctx))
        phones(btcall = true, btphone = true); assertFalse("both: the A9 phone's floating window wins", CallBanner.applies(ctx))
        phones(btcall = false, btphone = false); assertFalse(CallBanner.applies(ctx))
    }

    @Test fun theStockServicesIntent() {
        val i = CallBanner.intent()
        assertEquals("com.saicmotor.hmi.btcall/.BtCallActivity", i.component?.flattenToShortString())
        assertEquals("android.intent.action.BT_DIALING", i.action)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, i.flags)
        assertNull("no extra beyond pullUpPhone's", i.extras)
    }

    @Test fun openedUnlessInFront() {
        phones(btcall = true, btphone = false)
        assertTrue(CallBanner.open(ctx))
        assertEquals(Apps.BT_CALL, shadowOf(ctx).nextStartedActivity.component)
        CallBanner.topPackage = { CallBanner.PKG }
        assertFalse("already in front", CallBanner.open(ctx))
        phones(btcall = false, btphone = true); CallBanner.topPackage = { "app.mg4dash" }
        assertFalse("SWI69: the A9 phone does its own", CallBanner.open(ctx))
    }

    @Test fun bannerOnlyDuringACall() {
        phones(btcall = true, btphone = false)
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        CallBanner.attach(a); CallBanner.attach(a)
        fun banner(): View = a.window.decorView.findViewWithTag("call_banner")
        fun idle() = shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
        idle(); assertEquals("no call: hidden", View.GONE, banner().visibility)
        Fullscreen.inCall = { true }; idle(); assertEquals("call: shown", View.VISIBLE, banner().visibility)
        banner().performClick()
        assertEquals("a touch opens the call screen", Apps.BT_CALL, shadowOf(ctx).nextStartedActivity.component)
        Fullscreen.inCall = { false }; idle(); assertEquals("call over: hidden", View.GONE, banner().visibility)
        val decor = a.window.decorView as android.view.ViewGroup
        assertEquals("attached once", 1, (0 until decor.childCount).count { decor.getChildAt(it).tag == "call_banner" })
    }

    @Test fun noBannerOnTheA9Phone() {
        phones(btcall = false, btphone = true)
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        CallBanner.attach(a)
        assertNull(a.window.decorView.findViewWithTag<View>("call_banner"))
    }
}
