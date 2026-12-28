package app.mg4dash

import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import app.mg4dash.media.MediaHub
import app.mg4dash.radio.RadioBridgeClient
import kotlinx.coroutines.delay
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RadioBootStartupTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val radio = "com.saicmotor.radio"
    private val bt = "com.android.bluetooth"
    private val aa = "com.allgo.remoteui.mediabrowserservice"

    @Before
    fun setUp() {
        RadioBridgeClient.stop(ctx)
        RadioBridgeClient.sleepForRetry = { /* immediate in tests */ }
        setBridgeField("appContext", ctx)
        setBridgeField("started", true)
    }

    @After
    fun tearDown() {
        RadioBridgeClient.stop(ctx)
        RadioBridgeClient.sleepForRetry = { delay(it) }
        setBridgeField("appContext", null)
    }

    private fun setBridgeField(name: String, value: Any?) {
        RadioBridgeClient::class.java.getDeclaredField(name).apply { isAccessible = true }.set(RadioBridgeClient, value)
    }

    private fun getBridgeField(name: String): Any? =
        RadioBridgeClient::class.java.getDeclaredField(name).apply { isAccessible = true }.get(RadioBridgeClient)

    private class FakeBridgeBinder(
        private val alive: Boolean = true,
        private val failStates: Int = 0,
        private val failLogoTimes: Int = 0,
        private val failListTimes: Int = 0,
    ) : Binder() {
        val helloCalls = AtomicInteger(0)
        val stateCalls = AtomicInteger(0)
        val logoCalls = AtomicInteger(0)
        val listCalls = AtomicInteger(0)

        override fun isBinderAlive(): Boolean = alive

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("app.mg4dash.radiodash.Bridge")
            when (code) {
                1 -> { // TX_HELLO
                    helloCalls.incrementAndGet()
                    reply?.writeNoException()
                    reply?.writeInt(1)
                }
                2 -> { // TX_STATE
                    val n = stateCalls.incrementAndGet()
                    if (n <= failStates) {
                        reply?.writeException(IllegalStateException("timeout"))
                    } else {
                        reply?.writeNoException()
                        reply?.writeBundle(Bundle().apply {
                            putInt("band", RadioBridgeClient.BAND_FM)
                            putBoolean("favOnly", false)
                            putInt("type", RadioBridgeClient.TYPE_FM)
                            putString("name", "France Inter")
                        })
                    }
                }
                3 -> { // TX_LAST
                    reply?.writeNoException()
                    reply?.writeBundle(Bundle())
                }
                4 -> { // TX_LIST
                    val n = listCalls.incrementAndGet()
                    if (n <= failListTimes) {
                        reply?.writeException(IllegalStateException("list timeout"))
                    } else {
                        reply?.writeNoException()
                        reply?.writeTypedList(arrayListOf<Bundle>())
                    }
                }
                5 -> { // TX_LOGO
                    val n = logoCalls.incrementAndGet()
                    if (n <= failLogoTimes) {
                        reply?.writeException(IllegalStateException("logo timeout"))
                    } else {
                        reply?.writeNoException()
                        reply?.writeInt(0)
                    }
                }
                else -> return super.onTransact(code, data, reply, flags)
            }
            return true
        }
    }

    private fun awaitCondition(timeoutMs: Long = 2_000L, check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (check()) return
            Thread.sleep(20)
        }
        assertTrue("condition not met within ${timeoutMs}ms", check())
    }

    @Test
    fun retryDelayUsesExponentialBackoffCappedAt15s() {
        assertEquals(1_000L, RadioBridgeClient.retryDelayMs(0))
        assertEquals(1_000L, RadioBridgeClient.retryDelayMs(1))
        assertEquals(2_000L, RadioBridgeClient.retryDelayMs(2))
        assertEquals(4_000L, RadioBridgeClient.retryDelayMs(3))
        assertEquals(8_000L, RadioBridgeClient.retryDelayMs(4))
        assertEquals(15_000L, RadioBridgeClient.retryDelayMs(5))
        assertEquals(15_000L, RadioBridgeClient.retryDelayMs(10))
    }

    @Test
    fun liveBinderStateTimeoutKeepsBindingAndDoesNotResendHello() {
        val binder = FakeBridgeBinder(alive = true, failStates = 2)
        setBridgeField("remote", binder)
        RadioBridgeClient.onConnected(binder)
        awaitCondition {
            RadioBridgeClient.state.value.connected &&
                RadioBridgeClient.state.value.lists.keys.containsAll(listOf(RadioBridgeClient.TYPE_FM_FAVS, RadioBridgeClient.TYPE_FM_ALL)) &&
                binder.logoCalls.get() == 1 &&
                binder.listCalls.get() == 2 &&
                getBridgeField("stateRetryJob") == null &&
                getBridgeField("syncRetryJob") == null
        }
        assertEquals("HELLO must only be sent once", 1, binder.helloCalls.get())
        assertEquals(3, binder.stateCalls.get())
        assertEquals(1, binder.logoCalls.get())
        assertEquals(2, binder.listCalls.get())
        assertTrue("binder must stay attached", getBridgeField("remote") === binder)
    }

    @Test
    fun transientLogoAndListTimeoutsRetryWithoutRebinding() {
        val binder = FakeBridgeBinder(alive = true, failStates = 0, failLogoTimes = 1, failListTimes = 2)
        setBridgeField("remote", binder)
        RadioBridgeClient.onConnected(binder)
        awaitCondition {
            RadioBridgeClient.state.value.lists.keys.containsAll(listOf(RadioBridgeClient.TYPE_FM_FAVS, RadioBridgeClient.TYPE_FM_ALL)) &&
                getBridgeField("syncRetryJob") == null &&
                binder.logoCalls.get() == 2 &&
                binder.listCalls.get() == 4
        }
        assertEquals("HELLO must only be sent once", 1, binder.helloCalls.get())
        assertEquals(2, binder.logoCalls.get())
        assertEquals(4, binder.listCalls.get())
        assertTrue("binder must stay attached", getBridgeField("remote") === binder)
    }

    @Test
    fun deadBinderStateTimeoutDropsRemoteConnection() {
        val binder = FakeBridgeBinder(alive = false, failStates = 1)
        setBridgeField("remote", binder)
        RadioBridgeClient.onConnected(binder)
        assertEquals(1, binder.helloCalls.get())
        assertEquals(1, binder.stateCalls.get())
        assertNull("dead binder must be cleared", getBridgeField("remote"))
        assertFalse(RadioBridgeClient.state.value.connected)
    }

    @Test
    fun playDecisionNeverFallsBackWhenExplicitPkgNotReady() {
        assertEquals(MediaHub.PlayRoute.SKIP, MediaHub.playDecision(pkg = radio, hasController = false, legacyRadio = false, serviceMedia = false, usbShown = true, radioShown = false))
        assertEquals(MediaHub.PlayRoute.CONTROLLER, MediaHub.playDecision(pkg = radio, hasController = true, legacyRadio = false, serviceMedia = false, usbShown = false, radioShown = false))
        assertEquals(MediaHub.PlayRoute.SAIC_RADIO, MediaHub.playDecision(pkg = radio, hasController = false, legacyRadio = true, serviceMedia = false, usbShown = false, radioShown = false))
        assertEquals(MediaHub.PlayRoute.SAIC_USB, MediaHub.playDecision(pkg = "com.saicmotor.media", hasController = false, legacyRadio = false, serviceMedia = true, usbShown = false, radioShown = false))
        assertEquals(MediaHub.PlayRoute.CURRENT, MediaHub.playDecision(pkg = null, hasController = false, legacyRadio = false, serviceMedia = false, usbShown = false, radioShown = false))
        assertEquals(MediaHub.PlayRoute.SAIC_USB, MediaHub.playDecision(pkg = null, hasController = false, legacyRadio = false, serviceMedia = false, usbShown = true, radioShown = false))
    }

    @Test
    fun waitingForExpectedAtBootHonorsGraceWindowAndConditions() {
        assertTrue(MediaHub.waitingForExpectedAtBoot(radio, expectedReady = false, anyPlaying = false, elapsedSinceStartMs = 3_000L, isBrowserPkg = true, isGone = false))
        assertFalse(MediaHub.waitingForExpectedAtBoot(radio, expectedReady = true, anyPlaying = false, elapsedSinceStartMs = 3_000L, isBrowserPkg = true, isGone = false))
        assertFalse(MediaHub.waitingForExpectedAtBoot(radio, expectedReady = false, anyPlaying = true, elapsedSinceStartMs = 3_000L, isBrowserPkg = true, isGone = false))
        assertFalse(MediaHub.waitingForExpectedAtBoot(radio, expectedReady = false, anyPlaying = false, elapsedSinceStartMs = MediaHub.BOOT_EXPECTED_WAIT_MS, isBrowserPkg = true, isGone = false))
        assertFalse(MediaHub.waitingForExpectedAtBoot(bt, expectedReady = false, anyPlaying = false, elapsedSinceStartMs = 3_000L, isBrowserPkg = true, isGone = true))
        assertFalse(MediaHub.waitingForExpectedAtBoot("com.other.app", expectedReady = false, anyPlaying = false, elapsedSinceStartMs = 3_000L, isBrowserPkg = false, isGone = false))
    }

    @Test
    fun fallbackNeverPicksGoneBluetoothOrAndroidAuto() {
        val goneSet = setOf(bt, aa)
        assertNull(MediaHub.pickFallbackPkg(listOf(aa, bt), listOf(bt, aa)) { it in goneSet })
        assertEquals(radio, MediaHub.pickFallbackPkg(listOf(aa), listOf(bt, radio)) { it in goneSet })
        assertEquals("com.spotify.music", MediaHub.pickFallbackPkg(listOf(aa, "com.spotify.music"), listOf(bt)) { it in goneSet })
    }
}
