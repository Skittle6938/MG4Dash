package app.mg4dash

import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Intent
import android.os.Looper
import android.view.View
import app.mg4dash.system.Apps
import app.mg4dash.ui.CallBanner
import app.mg4dash.ui.Fullscreen
import app.mg4dash.ui.HfpCalls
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

/** #213: hmi.btcall firmwares get a banner while a call lasts; it opens MG4Dash's Phone page, never the car's call screen (21/12). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CallBannerTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val present = CallBanner.present
    private val inCall = Fullscreen.inCall
    private val calling = CallBanner.calling
    private val hfpEnd = CallBanner.hfpEnd
    private val hfpAccept = CallBanner.hfpAccept
    private val accept = CallBanner.acceptCall
    private val tell = CallBanner.tell
    private val told = mutableListOf<Int>()
    private val end = CallBanner.endCall
    private val number = CallBanner.number
    private val nameOf = CallBanner.nameOf

    // Public getters mirror the hidden BluetoothHeadsetClient APIs used by reflection.
    class Call(val state: Int, val number: String)
    class Phone(var calls: List<Call>) : BluetoothProfile {
        private val phone = requireNotNull(RuntimeEnvironment.getApplication().getSystemService(BluetoothManager::class.java))
            .adapter.getRemoteDevice("00:11:22:33:44:55")
        override fun getConnectedDevices() = listOf(phone)
        override fun getConnectionState(device: BluetoothDevice) = BluetoothProfile.STATE_CONNECTED
        override fun getDevicesMatchingConnectionStates(states: IntArray) = connectedDevices
        fun getCurrentCalls(device: BluetoothDevice) = if (device == phone) calls else emptyList()
    }

    @Test fun failedRequestsRetryOnNextPollWithoutDuplicatingAPendingRequest() {
        var requests = 0
        val hfp = HfpCalls { _, _ ->
            when (++requests) {
                1 -> null // No adapter yet.
                2 -> false
                3 -> throw SecurityException()
                else -> true
            }
        }
        repeat(5) { assertNull(hfp.count(ctx)) }
        assertEquals(4, requests)
        hfp.onServiceConnected(16, Phone(emptyList()))
        assertEquals(0, hfp.count(ctx))
        hfp.onServiceDisconnected(16)
        assertNull(hfp.count(ctx))
        assertEquals(5, requests)
    }

    @Test fun lingeringTerminatedCallsNeitherKeepTheBannerNorSupplyTheNumber() {
        val phone = Phone(listOf(Call(7, "ended")))
        val hfp = HfpCalls { _, _ -> true }
        hfp.onServiceConnected(16, phone)
        assertEquals(0, hfp.count(ctx))
        assertEquals(0, hfp.bannerCount(ctx))
        assertEquals(emptyList<Int>(), hfp.states(ctx))
        assertFalse(CallBanner.realCall(hfp.count(ctx)) { true })
        assertNull(hfp.number(ctx))
        phone.calls += Call(4, "incoming")
        assertEquals(1, hfp.count(ctx))
        assertEquals(0, hfp.bannerCount(ctx))
        assertEquals(listOf(4), hfp.states(ctx))
        assertEquals("incoming", hfp.number(ctx))
        phone.calls += Call(0, "active")
        assertEquals(2, hfp.count(ctx))
        assertEquals(1, hfp.bannerCount(ctx))
        assertEquals(listOf(4, 0), hfp.states(ctx))
        assertEquals("active", hfp.number(ctx))
    }

    @Test fun bannerCountExcludesRingingAndWaitingCallsOnly() {
        val phone = Phone(emptyList())
        val hfp = HfpCalls { _, _ -> true }
        hfp.onServiceConnected(16, phone)

        // INCOMING (4) and WAITING (5): hidden on floating banner, still visible to count() / current()
        for (ringState in listOf(4, 5)) {
            phone.calls = listOf(Call(ringState, "ring"))
            assertEquals("count sees state $ringState", 1, hfp.count(ctx))
            assertEquals("bannerCount excludes state $ringState", 0, hfp.bannerCount(ctx))
            assertEquals("states includes $ringState", listOf(ringState), hfp.states(ctx))
            assertEquals("current still sees $ringState", "ring", hfp.current(ctx)?.number)
        }

        // ACTIVE (0), HELD (1), DIALING (2), ALERTING (3): shown on floating banner
        for (st in listOf(0, 1, 2, 3)) {
            phone.calls = listOf(Call(st, "call"))
            assertEquals("bannerCount includes state $st", 1, hfp.bannerCount(ctx))
            assertEquals(listOf(st), hfp.states(ctx))
        }

        // ACTIVE (0) + WAITING (5) (+ lingering TERMINATED (7)): bannerCount == 1, states excludes 7
        phone.calls = listOf(Call(0, "active"), Call(5, "waiting"), Call(7, "ended"))
        assertEquals(1, hfp.bannerCount(ctx))
        assertEquals(listOf(0, 5), hfp.states(ctx))
        assertEquals(listOf(0, 5), hfp.lastStates)
    }

    @Test fun audioFallbackExcludesRingtoneAndAcceptsInCall() {
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        val prevMode = am.mode
        try {
            // Default CallBanner.calling uses hfp.bannerCount (null when proxy not connected) + audio fallback
            am.mode = android.media.AudioManager.MODE_RINGTONE
            Fullscreen.inCall = { true }
            assertFalse("MODE_RINGTONE must not show the floating banner", calling(ctx))

            am.mode = android.media.AudioManager.MODE_IN_CALL
            assertTrue("MODE_IN_CALL must show the floating banner when HFP is unavailable", calling(ctx))
        } finally {
            am.mode = prevMode
        }
    }

    /** As Android 9 gives them: the id stays, the creation date is a new one at every reading. */
    class RealCall(val state: Int, val number: String, val uuid: java.util.UUID, val creationElapsedMilli: Long) { fun getUUID() = uuid }
    class RealPhone(var state: Int?, var number: String, var uuid: java.util.UUID, val clock: () -> Long) : BluetoothProfile {
        private val phone = requireNotNull(RuntimeEnvironment.getApplication().getSystemService(BluetoothManager::class.java))
            .adapter.getRemoteDevice("00:11:22:33:44:55")
        override fun getConnectedDevices() = listOf(phone)
        override fun getConnectionState(device: BluetoothDevice) = BluetoothProfile.STATE_CONNECTED
        override fun getDevicesMatchingConnectionStates(states: IntArray) = connectedDevices
        fun getCurrentCalls(device: BluetoothDevice) =
            state?.takeIf { device == phone }?.let { listOf(RealCall(it, number, uuid, clock())) } ?: emptyList()
    }

    /** The timer of the three-pane phone page: from the answer, kept from one reading to the next. */
    @Test fun aCallsTimeCountsFromItsAnswer() {
        var now = 5_000L
        val phone = RealPhone(4, "a", java.util.UUID.randomUUID()) { now }
        val hfp = HfpCalls { _, _ -> true }
        hfp.now = { now }
        hfp.onServiceConnected(16, phone)
        assertTrue(hfp.current(ctx)!!.ringing)
        assertNull(hfp.current(ctx)!!.since)
        now = 9_000; phone.state = 0
        assertEquals(9_000L, hfp.current(ctx)!!.since)
        now = 60_000
        assertEquals("kept", 9_000L, hfp.current(ctx)!!.since)
        assertFalse(hfp.current(ctx)!!.ringing)
        // The same number again: another call
        phone.uuid = java.util.UUID.randomUUID()
        assertEquals(60_000L, hfp.current(ctx)!!.since)
        phone.state = null
        assertNull(hfp.current(ctx))
        // A firmware without the id: the number
        val plain = HfpCalls { _, _ -> true }
        plain.now = { now }
        plain.onServiceConnected(16, Phone(listOf(Call(0, "b"))))
        assertEquals(60_000L, plain.current(ctx)!!.since)
        now = 70_000
        assertEquals(60_000L, plain.current(ctx)!!.since)
    }

    private fun phones(btcall: Boolean, btphone: Boolean) {
        CallBanner.present = { _, n -> (n == Apps.BT_CALL && btcall) || (n == Apps.BT_PHONE && btphone) }
        CallBanner.reset()
    }

    @Before fun start() { Fullscreen.inCall = { false }; CallBanner.calling = { false }; CallBanner.tell = { _, r -> told += r } }
    @After fun end() {
        CallBanner.present = present; Fullscreen.inCall = inCall; CallBanner.reset()
        CallBanner.endCall = end; CallBanner.number = number; CallBanner.nameOf = nameOf
        CallBanner.calling = calling; CallBanner.hfpEnd = hfpEnd; CallBanner.hfpAccept = hfpAccept; CallBanner.acceptCall = accept; CallBanner.tell = tell
    }

    @Test fun onlyOnHmiBtcallFirmwares() {
        phones(btcall = true, btphone = false); assertTrue("SWI68: hmi.btcall only", CallBanner.applies(ctx))
        phones(btcall = false, btphone = true); assertFalse("SWI69: the A9 phone", CallBanner.applies(ctx))
        phones(btcall = true, btphone = true); assertFalse("both: the A9 phone's floating window wins", CallBanner.applies(ctx))
        phones(btcall = false, btphone = false); assertFalse(CallBanner.applies(ctx))
    }

    @Test fun aTouchOpensThePhonePageNotTheCarsScreen() {
        phones(btcall = true, btphone = false)
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        CallBanner.build(a).performClick()
        assertEquals("app.mg4dash.pages.PhoneActivity", shadowOf(a).nextStartedActivity.component?.className)
        val page = Robolectric.buildActivity(app.mg4dash.pages.PhoneActivity::class.java).get()
        CallBanner.phonePage(page)
        assertNull("already there: nothing", shadowOf(page).nextStartedActivity)
    }

    @Test fun answerFallsBackOnTheHandsFreeProfile() {
        var asked = 0
        CallBanner.acceptCall = { false }; CallBanner.hfpAccept = { asked++; true }
        CallBanner.answer(ctx)
        assertEquals(1, asked)
        assertNull("never the car's screen", shadowOf(ctx).nextStartedActivity)
        CallBanner.hfpAccept = { false }
        CallBanner.answer(ctx)
        assertEquals(listOf(R.string.call_answer_failed), told)
        assertNull(shadowOf(ctx).nextStartedActivity)
    }

    @Test fun bannerOnlyDuringACall() {
        phones(btcall = true, btphone = false)
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        CallBanner.attach(a); CallBanner.attach(a)
        fun banner(): View = a.window.decorView.findViewWithTag("call_banner")
        fun idle() = repeat(4) { shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS); Thread.sleep(60) }
        idle(); assertEquals("no call: hidden", View.GONE, banner().visibility)
        CallBanner.calling = { true }; idle(); assertEquals("call: shown", View.VISIBLE, banner().visibility)
        banner().performClick()
        assertEquals("a touch opens the Phone page", "app.mg4dash.pages.PhoneActivity", shadowOf(a).nextStartedActivity.component?.className)
        CallBanner.calling = { false }; idle(); assertEquals("call over: hidden", View.GONE, banner().visibility)
        val decor = a.window.decorView as android.view.ViewGroup
        assertEquals("attached once", 1, (0 until decor.childCount).count { decor.getChildAt(it).tag == "call_banner" })
    }

    @Test fun hangUpEndsTheCallElseThroughTheHandsFreeProfile() {
        phones(btcall = true, btphone = false)
        var ended = 0
        CallBanner.endCall = { ended++; true }
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        CallBanner.attach(a); CallBanner.calling = { true }
        repeat(4) { shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS); Thread.sleep(60) }
        val hang = a.window.decorView.findViewWithTag<View>(CallBanner.HANG_UP_TAG)
        hang.performClick()
        assertEquals("endCall asked", 1, ended)
        assertNull("ended: no call screen", shadowOf(ctx).nextStartedActivity)
        var hfp = 0
        CallBanner.endCall = { false }; CallBanner.hfpEnd = { hfp++; true }
        hang.performClick()
        assertEquals("refused: the hands-free profile ends it", 1, hfp)
        assertNull("never the car's screen", shadowOf(ctx).nextStartedActivity)
        CallBanner.hfpEnd = { false }
        hang.performClick()
        assertEquals(listOf(R.string.call_end_failed), told)
        assertNull(shadowOf(ctx).nextStartedActivity)
    }

    @Test fun twiceTheFirstSize() {
        phones(btcall = true, btphone = false)
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val v = CallBanner.build(a)
        v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        assertTrue("at least 112 dp high (56 before), was ${v.measuredHeight}", v.measuredHeight >= 112)
    }

    @Test fun whoTheCallIsWith() {
        CallBanner.number = { "+33 6 12 34 56 78" }; CallBanner.nameOf = { _, _ -> "Claire Martin" }
        assertEquals("a known contact: the name", "Claire Martin", CallBanner.peer(ctx))
        CallBanner.nameOf = { _, _ -> null }
        assertEquals("unknown: the number", "+33 6 12 34 56 78", CallBanner.peer(ctx))
        CallBanner.number = { null }
        assertNull("nothing readable: Call in progress alone", CallBanner.peer(ctx))
        CallBanner.number = { "  " }
        assertNull(CallBanner.peer(ctx))
    }

    @Test fun bannerShowsTheCaller() {
        phones(btcall = true, btphone = false)
        CallBanner.number = { "+33612345678" }; CallBanner.nameOf = { _, _ -> "Claire Martin" }
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        CallBanner.attach(a); CallBanner.calling = { true }
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS); Thread.sleep(50) }
        val peer = a.window.decorView.findViewWithTag<android.widget.TextView>("call_peer")
        assertEquals("Claire Martin", peer.text.toString())
        assertEquals(View.VISIBLE, peer.visibility)
    }

    @Test fun onlyARealCall() {
        assertFalse("the phone says no call: an assistant's audio mode is not a call", CallBanner.realCall(0) { true })
        assertTrue(CallBanner.realCall(1) { false })
        assertTrue("profile not reachable yet: the audio mode", CallBanner.realCall(null) { true })
        assertFalse(CallBanner.realCall(null) { false })
    }

    @Test fun noPollingOffScreen() {
        phones(btcall = true, btphone = false)
        var reads = 0
        CallBanner.calling = { reads++; false }
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        CallBanner.attach(a)
        repeat(4) { shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS); Thread.sleep(60) }
        assertTrue("polled while on screen", reads > 0)
        CallBanner.pause(a)
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS); Thread.sleep(60) }
        val after = reads
        repeat(4) { shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS); Thread.sleep(60) }
        assertEquals("no reading once paused", after, reads)
    }

    @Test fun noBannerOnTheA9Phone() {
        phones(btcall = false, btphone = true)
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        CallBanner.attach(a)
        assertNull(a.window.decorView.findViewWithTag<View>("call_banner"))
    }
}
