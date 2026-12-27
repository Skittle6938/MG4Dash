package app.mg4dash

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.view.View
import android.widget.TextView
import app.mg4dash.system.CallScreenGuard
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.ui.CallBanner
import app.mg4dash.ui.GlobalCallBanner
import app.mg4dash.ui.GlobalCallBanner.BannerUi
import app.mg4dash.ui.GlobalCallBanner.DisplayState
import app.mg4dash.ui.GlobalCallBanner.Mode
import app.mg4dash.ui.HfpCalls
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

/** Tests for MG4Dash's global floating call banner (draws, suppression, HFP snapshots, 3-way actions, layouts). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class GlobalCallBannerTest {
    private val c get() = RuntimeEnvironment.getApplication()

    private val origReject = CallBanner.hfpReject
    private val origEnd = CallBanner.endCall
    private val origHold = CallBanner.hfpAcceptHold
    private val origTerm = CallBanner.hfpAcceptTerminate
    private val origSwap = CallBanner.hfpHold
    private val origTermActive = CallBanner.hfpTerminateActive
    private val origTell = CallBanner.tell

    @After fun restore() {
        GlobalCallBanner.resetForTests()
        CallBanner.hfpReject = origReject
        CallBanner.endCall = origEnd
        CallBanner.hfpAcceptHold = origHold
        CallBanner.hfpAcceptTerminate = origTerm
        CallBanner.hfpHold = origSwap
        CallBanner.hfpTerminateActive = origTermActive
        CallBanner.tell = origTell
        Prefs(c).raw.edit().clear().commit()
    }

    @Test fun drawsTruthTable() {
        assertTrue(GlobalCallBanner.draws(able = true, wanted = true, active = true, empty = false))
        assertFalse(GlobalCallBanner.draws(able = true, wanted = true, active = false, empty = false))
        assertTrue(GlobalCallBanner.draws(able = true, wanted = false, active = false, empty = true))
        assertFalse(GlobalCallBanner.draws(able = true, wanted = false, active = true, empty = false))
        assertFalse(GlobalCallBanner.draws(able = false, wanted = true, active = true, empty = true))
    }

    @Test fun defaultOffAndSharedAcrossProfiles() {
        assertFalse(Prefs(c).callBannerOverlay)
        assertTrue("call_banner_overlay" in Profiles.SHARED)
        assertTrue("call_overlay_refused" in Profiles.SHARED)
    }

    @Test fun saicA9CardVisibilityDetection() {
        val visiblePanel = """
            Window #3 Window{1234 u0 com.saicmotor.btphone}:
              mAttrs={(0,0)(wrapxwrap) ty=STATUS_BAR_PANEL fl=0x1000a28}
              mViewVisibility=0x0
              mHasSurface=true
              mFrame=[1559,108][1920,288] last=[1559,108][1920,288]
        """.trimIndent().lines()
        assertTrue(GlobalCallBanner.saicA9CardVisible(visiblePanel))

        val invisiblePanel = """
            Window #3 Window{1234 u0 com.saicmotor.btphone}:
              mAttrs={(0,0)(wrapxwrap) ty=STATUS_BAR_PANEL fl=0x1000a28}
              mViewVisibility=0x4
              mHasSurface=false
              mFrame=[1559,108][1920,288] last=[1559,108][1920,288]
        """.trimIndent().lines()
        assertFalse(GlobalCallBanner.saicA9CardVisible(invisiblePanel))

        val smallDialog = """
            Window #4 Window{5678 u0 com.saicmotor.btphone}:
              mAttrs={(0,0)(1062xwrap) ty=SYSTEM_DIALOG fl=0x1000a20}
              mViewVisibility=0x0
              mHasSurface=true
              mFrame=[429,0][1491,360] last=[429,0][1491,360]
        """.trimIndent().lines()
        assertTrue(GlobalCallBanner.saicA9CardVisible(smallDialog))

        val largeDialog = """
            Window #4 Window{5678 u0 com.saicmotor.btphone}:
              mAttrs={(0,0)(1920x720) ty=SYSTEM_DIALOG fl=0x1000a20}
              mViewVisibility=0x0 mHasSurface=true
              mFrame=[0,0][1920,720] last=[0,0][1920,720]
        """.trimIndent().lines()
        assertFalse(GlobalCallBanner.saicA9CardVisible(largeDialog))
    }

    class FakeCall(val state: Int, val number: String, val uuid: UUID = UUID.randomUUID()) {
        fun getUUID() = uuid
    }

    class FakePhone(var calls: List<FakeCall>) : BluetoothProfile {
        private val dev = requireNotNull(RuntimeEnvironment.getApplication().getSystemService(BluetoothManager::class.java))
            .adapter.getRemoteDevice("00:11:22:33:44:55")
        override fun getConnectedDevices() = listOf(dev)
        override fun getConnectionState(device: BluetoothDevice) = BluetoothProfile.STATE_CONNECTED
        override fun getDevicesMatchingConnectionStates(states: IntArray) = connectedDevices
        fun getCurrentCalls(device: BluetoothDevice) = if (device == dev) calls else emptyList()
    }

    @Test fun hfpSnapshotHandlesAllStatesAndIgnoresTerminated() {
        var now = 10_000L
        val phone = FakePhone(emptyList())
        val hfp = HfpCalls { _, _ -> true }.apply { this.now = { now } }
        hfp.onServiceConnected(16, phone)

        assertTrue(hfp.snapshot(c)!!.calls.isEmpty())

        // Incoming + lingering terminated
        phone.calls = listOf(FakeCall(4, "+33611111111"), FakeCall(7, "old"))
        val s1 = hfp.snapshot(c)!!
        assertEquals(1, s1.calls.size)
        assertEquals("+33611111111", s1.incoming?.number)
        assertNull(s1.primary)
        assertNull(s1.since)

        // Active + waiting
        val activeId = UUID.randomUUID()
        phone.calls = listOf(FakeCall(0, "+33611111111", activeId), FakeCall(5, "+33622222222"))
        val s2 = hfp.snapshot(c)!!
        assertEquals(10_000L, s2.since)
        assertEquals("+33611111111", s2.primary?.number)
        assertEquals("+33622222222", s2.waiting?.number)

        // Active + held
        now = 25_000L
        phone.calls = listOf(FakeCall(0, "+33611111111", activeId), FakeCall(1, "+33633333333"))
        val s3 = hfp.snapshot(c)!!
        assertEquals(10_000L, s3.since)
        assertEquals("+33633333333", s3.held?.number)

        // Dialing
        phone.calls = listOf(FakeCall(2, "+33644444444"))
        val s4 = hfp.snapshot(c)!!
        assertEquals(2, s4.primary?.state)
        assertNull(s4.since)
    }

    @Test fun waitingDeclineNeverCallsTelecomEndCall() {
        var rejected = 0
        var ended = 0
        val told = mutableListOf<Int>()
        CallBanner.hfpReject = { rejected++; false }
        CallBanner.endCall = { ended++; true }
        CallBanner.tell = { _, r -> told += r }

        CallBanner.declineWaiting(c)
        assertEquals(1, rejected)
        assertEquals("never drop active call with Telecom endCall", 0, ended)
        assertEquals(listOf(R.string.call_end_failed), told)

        CallBanner.hfpReject = { rejected++; true }
        CallBanner.declineWaiting(c)
        assertEquals(2, rejected)
        assertEquals(0, ended)
    }

    @Test fun threeWayActionsDispatchToHfp() {
        var hold = 0; var end = 0; var swap = 0
        CallBanner.hfpAcceptHold = { hold++; true }
        CallBanner.hfpAcceptTerminate = { end++; true }
        CallBanner.hfpHold = { swap++; true }

        CallBanner.answerHold(c)
        CallBanner.answerEnd(c)
        CallBanner.swap(c)
        assertEquals(1, hold)
        assertEquals(1, end)
        assertEquals(1, swap)
    }

    @Test fun bannerBuildsAndBindsAllThreeModesAcrossThemes() {
        for (style in 1..2) for (night in listOf(1, 2)) {
            Prefs(c).raw.edit().putInt("theme_style", style).putInt("theme_mode", night).commit()

            val inc = BannerUi.build(c, Mode.INCOMING, {}, {}, {}, {}, {}, {}, {}, {})
            BannerUi.bind(c, inc, DisplayState(Mode.INCOMING, "Claire", "+33 6 12", null, CallScreenGuard.INCOMING, null, false, true))
            assertEquals("Claire", inc.findViewWithTag<TextView>(BannerUi.TAG_PEER).text.toString())
            assertNotNull(inc.findViewWithTag<View>(BannerUi.TAG_ANSWER))
            assertNotNull(inc.findViewWithTag<View>(BannerUi.TAG_DECLINE))

            val wait = BannerUi.build(c, Mode.WAITING, {}, {}, {}, {}, {}, {}, {}, {})
            BannerUi.bind(c, wait, DisplayState(Mode.WAITING, "Bob", null, "Alice", CallScreenGuard.ACTIVE, 1000L, false, true))
            assertEquals("Bob", wait.findViewWithTag<TextView>(BannerUi.TAG_PEER).text.toString())
            assertTrue(wait.findViewWithTag<TextView>(BannerUi.TAG_SECONDARY).text.toString().contains("Alice"))
            assertNotNull(wait.findViewWithTag<View>(BannerUi.TAG_HOLD_ANSWER))
            assertNotNull(wait.findViewWithTag<View>(BannerUi.TAG_END_ANSWER))

            val act = BannerUi.build(c, Mode.ACTIVE, {}, {}, {}, {}, {}, {}, {}, {})
            BannerUi.bind(c, act, DisplayState(Mode.ACTIVE, "Alice", null, "Bob", CallScreenGuard.ACTIVE, 1000L, true, false))
            assertEquals("Alice", act.findViewWithTag<TextView>(BannerUi.TAG_PEER).text.toString())
            assertEquals(View.VISIBLE, act.findViewWithTag<View>(BannerUi.TAG_SWAP).visibility)
            assertNotNull(act.findViewWithTag<View>(BannerUi.TAG_HANG_UP))
        }
    }

    @Test fun durationFormatsMmSs() {
        assertEquals("00:00", GlobalCallBanner.formatDuration(1_000L, 1_000L))
        assertEquals("01:05", GlobalCallBanner.formatDuration(1_000L, 66_000L))
        assertEquals("00:00", GlobalCallBanner.formatDuration(5_000L, 2_000L))
    }
}
