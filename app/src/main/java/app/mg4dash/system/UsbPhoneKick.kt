package app.mg4dash.system

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import app.mg4dash.BuildConfig
import app.mg4dash.ui.Dock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Boot-time USB phone re-detection (adapted from Skittle6938/MG4-AndroidAuto-BootFix "AA Kick"),
 * extended to include wired CarPlay iPhones (VID 0x05ac) while guarding against resetting an
 * already active projection session via [Projection.session].
 *
 * Opt-in and disabled when MG4Link is installed (MG4Link already handles Android Auto USB wake).
 */
object UsbPhoneKick {
    private const val TAG = "UsbKick"

    internal const val VID_APPLE = 0x05ac
    internal const val VID_AOAP = 0x18d1
    internal const val VID_ROOTHUB = 0x1d6b

    internal const val CLASS_MASS_STORAGE = UsbConstants.USB_CLASS_MASS_STORAGE
    internal const val CLASS_HUB = UsbConstants.USB_CLASS_HUB

    internal const val INITIAL_DELAY_MS = 4_000L
    internal const val RETRY_DELAY_MS = 4_000L
    internal const val RESET_TO_ATTACH_MS = 1_000L
    internal const val POST_RESET_MS = 14_000L
    internal const val POLL_STEP_MS = 1_000L
    internal const val MAX_ATTEMPTS = 10

    private val started = AtomicBoolean(false)

    internal data class Candidate(
        val key: String,
        val deviceName: String,
        val vendorId: Int,
        val productId: Int,
        val interfaceClasses: List<Int>,
    )

    internal interface Ops {
        fun isEnabled(): Boolean
        fun isMg4LinkInstalled(): Boolean
        fun isAdbGadgetOn(): Boolean
        fun hasActiveSession(): Boolean
        fun listDevices(): List<Candidate>
        fun resetDevice(device: Candidate): Boolean
        fun sendAttach(device: Candidate)
        fun sleep(ms: Long)
    }

    /** Starts the one-shot startup check on a daemon thread if enabled and applicable. */
    fun startAtBoot(context: Context) {
        if (BuildConfig.MOCK) return
        val app = context.applicationContext ?: context
        if (!Prefs(app).usbPhoneKick) return
        if (Dock.isMg4Link(app)) {
            Log.i(TAG, "skipped: MG4Link installed")
            return
        }
        if (AdbSwitch.isGadgetOn()) {
            Log.i(TAG, "skipped: ADB USB gadget mode active")
            return
        }
        if (!started.compareAndSet(false, true)) return
        Thread({
            try {
                runLoop(androidOps(app))
            } catch (t: Throwable) {
                Log.w(TAG, "loop error: ${t.message}")
            }
        }, "usb-phone-kick").apply { isDaemon = true }.start()
    }

    /** Pure orchestration loop, directly unit-testable with fake [Ops]. */
    internal fun runLoop(ops: Ops) {
        ops.sleep(INITIAL_DELAY_MS)
        for (attempt in 1..MAX_ATTEMPTS) {
            if (!ops.isEnabled()) { Log.i(TAG, "stopped: setting disabled"); return }
            if (ops.isMg4LinkInstalled()) { Log.i(TAG, "stopped: MG4Link installed"); return }
            if (ops.isAdbGadgetOn()) { Log.i(TAG, "stopped: ADB gadget active"); return }
            if (ops.hasActiveSession()) { Log.i(TAG, "projection session active -> done (attempt $attempt)"); return }

            val devices = ops.listDevices()
            if (hasAoapDevice(devices)) { Log.i(TAG, "AOAP device present -> done (attempt $attempt)"); return }

            val phone = findCandidatePhone(devices)
            if (phone != null) {
                // Re-check immediately before resetting: iPhones keep VID 0x05ac while CarPlay is live.
                if (ops.hasActiveSession()) { Log.i(TAG, "projection session came up before reset -> done"); return }
                Log.i(TAG, "kicking ${phone.deviceName} (vid=0x${Integer.toHexString(phone.vendorId)} pid=0x${Integer.toHexString(phone.productId)}, attempt $attempt)")
                ops.resetDevice(phone)
                ops.sleep(RESET_TO_ATTACH_MS)
                if (ops.isEnabled() && !ops.hasActiveSession()) ops.sendAttach(phone)
                if (waitForProjection(ops)) {
                    Log.i(TAG, "projection or AOAP reached -> done")
                    return
                }
                continue
            }
            ops.sleep(RETRY_DELAY_MS)
        }
        Log.i(TAG, "giving up after $MAX_ATTEMPTS attempts")
    }

    private fun waitForProjection(ops: Ops): Boolean {
        var waited = 0L
        while (waited < POST_RESET_MS) {
            ops.sleep(POLL_STEP_MS)
            waited += POLL_STEP_MS
            if (!ops.isEnabled() || ops.isAdbGadgetOn()) return true
            if (ops.hasActiveSession() || hasAoapDevice(ops.listDevices())) return true
        }
        return false
    }

    internal fun hasAoapDevice(devices: List<Candidate>): Boolean =
        devices.any { it.vendorId == VID_AOAP }

    internal fun findCandidatePhone(devices: List<Candidate>): Candidate? =
        devices.firstOrNull { isCandidatePhone(it) }

    internal fun isCandidatePhone(d: Candidate): Boolean {
        if (d.vendorId == VID_ROOTHUB || d.vendorId == VID_AOAP) return false
        // Skip the internal "gray port" bus (/dev/bus/usb/001/...) carrying modem/MCU/internal hub.
        if (d.deviceName.contains("/001/")) return false
        // Skip hubs and mass-storage devices (USB sticks).
        if (d.interfaceClasses.any { it == CLASS_HUB || it == CLASS_MASS_STORAGE }) return false
        return true
    }

    private fun androidOps(app: Context): Ops = object : Ops {
        private val um = app.getSystemService(Context.USB_SERVICE) as? UsbManager

        override fun isEnabled(): Boolean = Prefs(app).usbPhoneKick
        override fun isMg4LinkInstalled(): Boolean = Dock.isMg4Link(app)
        override fun isAdbGadgetOn(): Boolean = AdbSwitch.isGadgetOn()
        override fun hasActiveSession(): Boolean =
            (Projection.session(app) as? Projection.Session.Read)?.target != null

        override fun listDevices(): List<Candidate> {
            val map = try { um?.deviceList } catch (_: Throwable) { null } ?: return emptyList()
            return map.entries.map { (key, d) ->
                val classes = try {
                    (0 until d.interfaceCount).map { d.getInterface(it).interfaceClass }
                } catch (_: Throwable) { emptyList() }
                Candidate(key, d.deviceName ?: "", d.vendorId, d.productId, classes)
            }
        }

        override fun resetDevice(device: Candidate): Boolean {
            val manager = um ?: return false
            val target: UsbDevice = try { manager.deviceList?.get(device.key) } catch (_: Throwable) { null } ?: return false
            var conn: UsbDeviceConnection? = null
            return try {
                conn = manager.openDevice(target) ?: run {
                    Log.w(TAG, "openDevice returned null for ${device.deviceName}")
                    return false
                }
                val r = UsbDeviceConnection::class.java.getMethod("resetDevice").invoke(conn)
                val ok = (r as? Boolean) ?: true
                Log.i(TAG, "resetDevice ${device.deviceName} -> $ok")
                ok
            } catch (t: Throwable) {
                Log.w(TAG, "resetDevice failed for ${device.deviceName}: ${t.message}")
                false
            } finally {
                try { conn?.close() } catch (_: Throwable) {}
            }
        }

        override fun sendAttach(device: Candidate) {
            val target: UsbDevice = try { um?.deviceList?.get(device.key) } catch (_: Throwable) { null } ?: return
            try {
                app.sendBroadcast(
                    Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                        .putExtra(UsbManager.EXTRA_DEVICE, target)
                )
                Log.i(TAG, "sent USB_DEVICE_ATTACHED for ${device.deviceName}")
            } catch (t: Throwable) {
                Log.w(TAG, "sendAttach failed: ${t.message}")
            }
        }

        override fun sleep(ms: Long) {
            try { Thread.sleep(ms) } catch (_: InterruptedException) {}
        }
    }
}
