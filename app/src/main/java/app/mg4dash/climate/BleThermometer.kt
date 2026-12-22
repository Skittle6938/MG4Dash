package app.mg4dash.climate

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.SparseArray
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A Bluetooth thermometer left in the car, read from what it announces to all around it: no pairing, no connection, its
 * battery not used more. The kinds that announce their temperature in clear: BTHome v2 (Shelly BLU H&T, Xiaomi with a
 * free firmware), ATC and pvvx (the same Xiaomi), Xiaomi's own when not encrypted, Govee H5072 and H5075, SwitchBot
 * meters, RuuviTag.
 *
 * Only the thermometer chosen in the settings is listened to: one heard in the next car never counts. The radio is left
 * to the phone as much as possible (calls, music): a light search, stopped at the first value, once a minute.
 */
object BleThermometer {
    private const val TAG = "BleThermometer"
    /** The longest a thermometer is waited for: the slowest announce themselves every 10 s or so. */
    private const val LISTEN_MS = 60_000L

    /** A thermometer heard: its address, the name it gives (often none) and its temperature. */
    data class Heard(val address: String, val name: String, val tempC: Float)

    /** Starts listening and gives what stops it, null when Bluetooth is off or absent. Replaced by the tests. */
    internal var listen: (filters: List<ScanFilter>?, settings: ScanSettings, heard: (ScanResult) -> Unit) -> (() -> Unit)? = ::listenFor

    /** The next temperature of the chosen thermometer. */
    internal suspend fun read(c: Context, byHand: Boolean): CabinTemp.Reading {
        val address = Prefs(c).cabinBleMac
        if (address.isNullOrEmpty()) throw CabinTemp.Failed(CabinTemp.Trouble.NOT_SET)
        val found = CompletableDeferred<Heard>()
        val stop = scan(address, fast = byHand) { found.complete(it) } ?: throw CabinTemp.Failed(CabinTemp.Trouble.NO_BLUETOOTH)
        val heard = try { withTimeoutOrNull(LISTEN_MS) { found.await() } } finally { stop() }
        if (heard == null) throw CabinTemp.Failed(CabinTemp.Trouble.SILENT)
        return CabinTemp.Reading(heard.tempC, SystemClock.elapsedRealtime(), CabinTemp.Source.BLE)
    }

    /**
     * Listens to the thermometer at [address], to all of them without one (the settings' list, [fast] there: the time of
     * a choice). Gives what stops it; null when Bluetooth is off or absent.
     */
    fun scan(address: String?, fast: Boolean, heard: (Heard) -> Unit): (() -> Unit)? {
        val filters = address?.let { listOf(ScanFilter.Builder().setDeviceAddress(it).build()) }
        val settings = ScanSettings.Builder().setScanMode(if (fast) ScanSettings.SCAN_MODE_LOW_LATENCY else ScanSettings.SCAN_MODE_LOW_POWER).build()
        return listen(filters, settings) { r -> of(r)?.let { if (address == null || it.address == address) heard(it) } }
    }

    @SuppressLint("MissingPermission")
    private fun listenFor(filters: List<ScanFilter>?, settings: ScanSettings, heard: (ScanResult) -> Unit): (() -> Unit)? = try {
        val adapter = BluetoothAdapter.getDefaultAdapter()?.takeIf { it.isEnabled }
        adapter?.bluetoothLeScanner?.let { scanner ->
            val back = object : ScanCallback() {
                override fun onScanResult(type: Int, result: ScanResult) = heard(result)
                override fun onBatchScanResults(results: List<ScanResult>) = results.forEach(heard)
                override fun onScanFailed(error: Int) { Log.w(TAG, "search refused by Android: $error") }
            }
            scanner.startScan(filters, settings, back)
            // Refused when Bluetooth was switched off meanwhile: there is nothing left to stop
            val stop: () -> Unit = { try { scanner.stopScan(back) } catch (e: Exception) { Log.i(TAG, "already stopped: ${e.javaClass.simpleName}") } }
            stop
        }
    } catch (e: Exception) { Log.w(TAG, "no search: ${e.message}"); null }

    private fun of(r: ScanResult): Heard? {
        val said = r.scanRecord ?: return null
        val t = temperature(said.serviceData.orEmpty(), said.manufacturerSpecificData) ?: return null
        return Heard(r.device.address, said.deviceName?.trim().orEmpty(), t)
    }

    private fun service(id: String) = ParcelUuid.fromString("0000$id-0000-1000-8000-00805f9b34fb")
    private val BTHOME = service("fcd2")
    private val ENVIRONMENT = service("181a")
    private val XIAOMI = service("fe95")
    private val SWITCHBOT = service("fd3d")
    private const val SWITCHBOT_MAKER = 0x0969
    private const val GOVEE_MAKER = 0xEC88
    private const val RUUVI_MAKER = 0x0499

    /** The temperature in what a device announces; null when it is not a thermometer known here, or an impossible value. */
    internal fun temperature(services: Map<ParcelUuid, ByteArray>, makers: SparseArray<ByteArray>?): Float? {
        val t = services[BTHOME]?.let(::btHome)
            ?: services[ENVIRONMENT]?.let(::atc)
            ?: services[XIAOMI]?.let(::xiaomi)
            ?: services[SWITCHBOT]?.let { switchBot(it, makers?.get(SWITCHBOT_MAKER)) }
            ?: makers?.get(GOVEE_MAKER)?.let(::govee)
            ?: makers?.get(RUUVI_MAKER)?.let(::ruuvi)
        return t?.let(CabinTemp::plausible)
    }

    private fun u8(b: ByteArray, at: Int) = b[at].toInt() and 0xFF
    private fun u16(b: ByteArray, at: Int) = u8(b, at) or (u8(b, at + 1) shl 8)
    private fun s16(b: ByteArray, at: Int) = u16(b, at).toShort().toInt()
    private fun s16BigEnd(b: ByteArray, at: Int) = ((u8(b, at) shl 8) or u8(b, at + 1)).toShort().toInt()

    /** How many bytes each BTHome v2 value takes (https://bthome.io/format), to walk over those before the temperature. */
    private val BTHOME_SIZE: Map<Int, Int> = buildMap {
        fun all(size: Int, vararg ids: Int) = ids.forEach { put(it, size) }
        all(1, 0x00, 0x01, 0x09, 0x2E, 0x2F, 0x3A, 0x46, 0x57, 0x58, 0x59, 0x60)
        (0x0F..0x11).forEach { put(it, 1) }
        (0x15..0x2D).forEach { put(it, 1) }
        all(2, 0x02, 0x03, 0x06, 0x07, 0x08, 0x0C, 0x0D, 0x0E, 0x12, 0x13, 0x14, 0x3C, 0x3D, 0x3F, 0x40, 0x41, 0x43, 0x44, 0x45,
            0x47, 0x48, 0x49, 0x4A, 0x51, 0x52, 0x56, 0x5A, 0x5D, 0x5E, 0x5F, 0x61, 0xF0)
        all(3, 0x04, 0x05, 0x0A, 0x0B, 0x42, 0x4B, 0xF2)
        all(4, 0x3E, 0x4C, 0x4D, 0x4E, 0x4F, 0x50, 0x55, 0x5B, 0x5C, 0xF1)
    }

    /** BTHome v2: a byte of flags (version 2, not encrypted), then each value after its number. */
    internal fun btHome(b: ByteArray): Float? {
        if (b.isEmpty() || u8(b, 0) and 0xE1 != 0x40) return null
        var i = 1
        while (i < b.size) {
            val id = u8(b, i++)
            // A text or raw data gives its own length
            val size = if (id == 0x53 || id == 0x54) { if (i >= b.size) return null; 1 + u8(b, i) } else BTHOME_SIZE[id] ?: return null
            if (i + size > b.size) return null
            when (id) {
                0x02 -> return s16(b, i) / 100f
                0x45 -> return s16(b, i) / 10f
                0x57 -> return b[i].toFloat()
                0x58 -> return b[i] * 0.35f
            }
            i += size
        }
        return null
    }

    /** ATC (13 bytes, tenths, the high byte first) and pvvx (15 bytes, hundredths, the low byte first), after the address. */
    internal fun atc(b: ByteArray): Float? = when (b.size) {
        13 -> s16BigEnd(b, 6) / 10f
        15 -> s16(b, 6) / 100f
        else -> null
    }

    /** Xiaomi's own announcements, when they are not encrypted: values 0x1004 (temperature) and 0x100D (with the humidity). */
    internal fun xiaomi(b: ByteArray): Float? {
        if (b.size < 5) return null
        val flags = u16(b, 0)
        if (flags and 0x08 != 0 || flags and 0x40 == 0) return null
        var i = 5
        if (flags and 0x10 != 0) i += 6
        if (flags and 0x20 != 0) { if (i >= b.size) return null; i += if (u8(b, i) and 0x20 != 0) 3 else 1 }
        while (i + 3 <= b.size) {
            val id = u16(b, i)
            val size = u8(b, i + 2)
            i += 3
            if (i + size > b.size) return null
            if ((id == 0x1004 || id == 0x100D) && size >= 2) return s16(b, i) / 10f
            i += size
        }
        return null
    }

    /** Govee H5072 and H5075: six bytes, temperature and humidity in one number, its top bit for below zero. Other Govee use the same maker number for something else. */
    internal fun govee(b: ByteArray): Float? {
        if (b.size != 6) return null
        val both = (u8(b, 1) shl 16) or (u8(b, 2) shl 8) or u8(b, 3)
        val t = (both and 0x7FFFFF) / 1000 / 10f
        return if (both and 0x800000 != 0) -t else t
    }

    /**
     * SwitchBot: the meters say their temperature in their service data ('T', 'i'), the outdoor one ('w') beside the maker's
     * number. The model is always read first: their curtains and locks announce themselves the same way.
     */
    internal fun switchBot(service: ByteArray, maker: ByteArray?): Float? {
        if (service.isEmpty()) return null
        val model = (u8(service, 0) and 0x7F).toChar()
        val (b, at) = when {
            model in "Ti" && service.size >= 6 -> service to 3
            model in "Tiw" && maker != null && maker.size >= 11 -> maker to 8
            else -> return null
        }
        val tenths = u8(b, at) and 0x0F
        if (tenths > 9) return null
        val t = (u8(b, at + 1) and 0x7F) + tenths / 10f
        return if (u8(b, at + 1) and 0x80 != 0) t else -t
    }

    /** RuuviTag, format 5: steps of 0.005 °C. 0x8000: no value. */
    internal fun ruuvi(b: ByteArray): Float? {
        if (b.size < 3 || u8(b, 0) != 5) return null
        return s16BigEnd(b, 1).takeIf { it != Short.MIN_VALUE.toInt() }?.let { it * 0.005f }
    }
}
