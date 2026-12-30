package app.mg4dash

import app.mg4dash.system.UsbPhoneKick
import app.mg4dash.system.UsbPhoneKick.Candidate
import app.mg4dash.system.UsbPhoneKick.Ops
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UsbPhoneKickTest {
    private val iphone = Candidate("k1", "/dev/bus/usb/002/003", UsbPhoneKick.VID_APPLE, 0x12a8, listOf(6))
    private val android = Candidate("k2", "/dev/bus/usb/002/004", 0x04e8, 0x6860, listOf(6))
    private val aoap = Candidate("k3", "/dev/bus/usb/002/005", UsbPhoneKick.VID_AOAP, 0x2d00, listOf(255))
    private val rootHub = Candidate("k4", "/dev/bus/usb/002/001", UsbPhoneKick.VID_ROOTHUB, 0x0002, listOf(UsbPhoneKick.CLASS_HUB))
    private val internalBus = Candidate("k5", "/dev/bus/usb/001/002", 0x1234, 0x5678, listOf(255))
    private val usbStick = Candidate("k6", "/dev/bus/usb/002/006", 0x0781, 0x5583, listOf(UsbPhoneKick.CLASS_MASS_STORAGE))
    private val extHub = Candidate("k7", "/dev/bus/usb/002/007", 0x05e3, 0x0610, listOf(UsbPhoneKick.CLASS_HUB))

    private class FakeOps(
        var enabled: Boolean = true,
        var mg4Link: Boolean = false,
        var adbGadget: Boolean = false,
        var sessionChecks: ArrayDeque<Boolean> = ArrayDeque(),
        var devices: List<Candidate> = emptyList(),
        var devicesAfterAttach: List<Candidate>? = null,
    ) : Ops {
        val events = mutableListOf<String>()
        var defaultSession = false

        override fun isEnabled() = enabled
        override fun isMg4LinkInstalled() = mg4Link
        override fun isAdbGadgetOn() = adbGadget
        override fun hasActiveSession() = if (sessionChecks.isNotEmpty()) sessionChecks.removeFirst() else defaultSession
        override fun listDevices() = devices
        override fun resetDevice(device: Candidate): Boolean {
            events += "reset:${device.key}"
            return true
        }
        override fun sendAttach(device: Candidate) {
            events += "attach:${device.key}"
            devicesAfterAttach?.let { devices = it }
        }
        override fun sleep(ms: Long) {
            events += "sleep:$ms"
        }
    }

    @Test
    fun candidateFilteringIncludesIphoneAndAndroidAndSkipsSystemOrStorage() {
        assertTrue(UsbPhoneKick.isCandidatePhone(iphone))
        assertTrue(UsbPhoneKick.isCandidatePhone(android))
        assertFalse(UsbPhoneKick.isCandidatePhone(aoap))
        assertFalse(UsbPhoneKick.isCandidatePhone(rootHub))
        assertFalse(UsbPhoneKick.isCandidatePhone(internalBus))
        assertFalse(UsbPhoneKick.isCandidatePhone(usbStick))
        assertFalse(UsbPhoneKick.isCandidatePhone(extHub))
    }

    @Test
    fun activeCarPlaySessionPreventsIphoneReset() {
        val ops = FakeOps(
            devices = listOf(iphone),
            sessionChecks = ArrayDeque(listOf(true)),
        )
        UsbPhoneKick.runLoop(ops)
        assertTrue("must not reset active CarPlay", ops.events.none { it.startsWith("reset:") || it.startsWith("attach:") })
    }

    @Test
    fun sessionAppearingRightBeforeResetAbortsKick() {
        val ops = FakeOps(
            devices = listOf(iphone),
            sessionChecks = ArrayDeque(listOf(false, true)),
        )
        UsbPhoneKick.runLoop(ops)
        assertTrue(ops.events.none { it.startsWith("reset:") || it.startsWith("attach:") })
    }

    @Test
    fun existingAoapDeviceSkipsReset() {
        val ops = FakeOps(devices = listOf(aoap, iphone))
        UsbPhoneKick.runLoop(ops)
        assertTrue(ops.events.none { it.startsWith("reset:") || it.startsWith("attach:") })
    }

    @Test
    fun skipsWhenMg4LinkInstalledOrAdbGadgetActive() {
        val linkOps = FakeOps(mg4Link = true, devices = listOf(iphone))
        UsbPhoneKick.runLoop(linkOps)
        assertTrue(linkOps.events.none { it.startsWith("reset:") })

        val adbOps = FakeOps(adbGadget = true, devices = listOf(android))
        UsbPhoneKick.runLoop(adbOps)
        assertTrue(adbOps.events.none { it.startsWith("reset:") })
    }

    @Test
    fun kicksIphoneOnceAndStopsWhenCarPlayStarts() {
        val ops = FakeOps(
            devices = listOf(rootHub, internalBus, usbStick, iphone),
            sessionChecks = ArrayDeque(listOf(false, false, false, true)),
        )
        UsbPhoneKick.runLoop(ops)
        assertEquals(listOf("reset:k1", "attach:k1"), ops.events.filter { it.startsWith("reset:") || it.startsWith("attach:") })
    }

    @Test
    fun kicksAndroidOnceAndStopsWhenAoapAppears() {
        val ops = FakeOps(
            devices = listOf(android),
            devicesAfterAttach = listOf(aoap),
        )
        UsbPhoneKick.runLoop(ops)
        assertEquals(listOf("reset:k2", "attach:k2"), ops.events.filter { it.startsWith("reset:") || it.startsWith("attach:") })
    }
}
