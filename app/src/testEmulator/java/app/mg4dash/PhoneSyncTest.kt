package app.mg4dash

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import app.mg4dash.pages.PhoneActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneSyncTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val device: BluetoothDevice
        get() = requireNotNull(ctx.getSystemService(BluetoothManager::class.java))
            .adapter.getRemoteDevice("AA:BB:CC:DD:EE:FF")

    class FakePbap(
        private val connected: List<BluetoothDevice>,
        private val connectResult: Any? = true,
        private val connectError: Throwable? = null,
    ) : BluetoothProfile {
        val downloaded = mutableListOf<String>()
        val connectCalls = mutableListOf<BluetoothDevice>()

        override fun getConnectedDevices(): List<BluetoothDevice> = connected
        override fun getConnectionState(device: BluetoothDevice): Int =
            if (device in connected) BluetoothProfile.STATE_CONNECTED else BluetoothProfile.STATE_DISCONNECTED
        override fun getDevicesMatchingConnectionStates(states: IntArray): List<BluetoothDevice> = connected

        fun downloadPhoneBook(device: BluetoothDevice): Boolean {
            downloaded += "phoneBook:${device.address}"
            return true
        }

        fun downloadCallLog(device: BluetoothDevice): Boolean {
            downloaded += "callLog:${device.address}"
            return true
        }

        fun connect(device: BluetoothDevice): Boolean {
            connectCalls += device
            connectError?.let { throw it }
            return connectResult as? Boolean ?: false
        }
    }

    @Test fun connectedPbapDownloadsPhoneBookAndCallLog() {
        val dev = device
        val proxy = FakePbap(connected = listOf(dev))
        val ok = PhoneActivity.syncWithProxy(
            ctx = ctx,
            proxy = proxy,
            pbapState = BluetoothProfile.STATE_CONNECTED,
            fallbackDevice = { null },
            manual = false,
        )
        assertTrue(ok)
        assertEquals(listOf("phoneBook:${dev.address}", "callLog:${dev.address}"), proxy.downloaded)
        assertTrue(proxy.connectCalls.isEmpty())
    }

    @Test fun emptyPbapWithConnectedBtPhoneAttemptsConnect() {
        val dev = device

        // connect() -> true
        val proxyTrue = FakePbap(connected = emptyList(), connectResult = true)
        assertTrue(PhoneActivity.syncWithProxy(ctx, proxyTrue, BluetoothProfile.STATE_DISCONNECTED, { dev }, manual = false))
        assertEquals(listOf(dev), proxyTrue.connectCalls)
        assertTrue(proxyTrue.downloaded.isEmpty())

        // connect() -> false
        val proxyFalse = FakePbap(connected = emptyList(), connectResult = false)
        assertFalse(PhoneActivity.syncWithProxy(ctx, proxyFalse, BluetoothProfile.STATE_DISCONNECTED, { dev }, manual = false))
        assertEquals(listOf(dev), proxyFalse.connectCalls)

        // connect() throws
        val proxyErr = FakePbap(connected = emptyList(), connectError = SecurityException("no perm"))
        assertFalse(PhoneActivity.syncWithProxy(ctx, proxyErr, BluetoothProfile.STATE_DISCONNECTED, { dev }, manual = false))
        assertEquals(listOf(dev), proxyErr.connectCalls)
    }

    @Test fun emptyPbapWithoutBtPhoneDoesNotCallConnect() {
        val proxy = FakePbap(connected = emptyList())
        val ok = PhoneActivity.syncWithProxy(
            ctx = ctx,
            proxy = proxy,
            pbapState = BluetoothProfile.STATE_DISCONNECTED,
            fallbackDevice = { null },
            manual = false,
        )
        assertFalse(ok)
        assertTrue(proxy.connectCalls.isEmpty())
        assertTrue(proxy.downloaded.isEmpty())
    }

    @Test fun connectedDevicesThrowingFallsBackToConnect() {
        val dev = device
        val throwingProxy = object : BluetoothProfile {
            val connectCalls = mutableListOf<BluetoothDevice>()
            override fun getConnectedDevices(): List<BluetoothDevice> = throw SecurityException("boom")
            override fun getConnectionState(device: BluetoothDevice): Int = BluetoothProfile.STATE_DISCONNECTED
            override fun getDevicesMatchingConnectionStates(states: IntArray): List<BluetoothDevice> = emptyList()
            @Suppress("unused")
            fun connect(device: BluetoothDevice): Boolean {
                connectCalls += device
                return true
            }
        }
        assertTrue(
            PhoneActivity.syncWithProxy(
                ctx = ctx,
                proxy = throwingProxy,
                pbapState = BluetoothProfile.STATE_DISCONNECTED,
                fallbackDevice = { dev },
                manual = false,
            ),
        )
        assertEquals(listOf(dev), throwingProxy.connectCalls)
    }

    @Test fun connectedDeviceHandlesNullAndMissingAdapterWithoutCrash() {
        // Should never throw even with null / unconfigured adapter in Robolectric
        val dev = PhoneActivity.connectedDevice(null)
        assertTrue(dev == null || dev.address.isNotEmpty())
    }
}
