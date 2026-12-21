package app.mg4dash.climate

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import android.util.SparseArray
import app.mg4dash.system.Log
import java.util.Locale

/**
 * Passive Bluetooth LE cabin thermometer reader (no pairing, no GATT connection, works fully offline).
 *
 * Parses standard open advertisement broadcasts from common cabin thermometers:
 *  - BTHome v2 (service data UUID 0xFCD2: flashed Xiaomi LYWSD03MMC, Shelly BLU H&T, etc.)
 *  - ATC1441 & pvvx custom (service data UUID 0x181A: flashed Xiaomi LYWSD03MMC)
 *  - Xiaomi MiBeacon unencrypted (service data UUID 0xFE95: object 0x1004 / 0x100D)
 *  - Govee H5075 / H5072 (manufacturer ID 0xEC88)
 *  - SwitchBot Meter / Meter Plus / Indoor-Outdoor (service data 0xFD3D or manufacturer 0x0969)
 *  - RuuviTag RAWv2 (manufacturer ID 0x0499, format 0x05)
 *
 * Uses only BLUETOOTH / BLUETOOTH_ADMIN / ACCESS_FINE_LOCATION already declared for the car head unit (API 28-30).
 */
object BleCabinTemp {
    private const val TAG = "CabinBle"

    const val MIN_VALID_C = -40f
    const val MAX_VALID_C = 70f

    private val UUID_BTHOME = ParcelUuid.fromString("0000fcd2-0000-1000-8000-00805f9b34fb")
    private val UUID_ENV_SENSING = ParcelUuid.fromString("0000181a-0000-1000-8000-00805f9b34fb")
    private val UUID_MIBEACON = ParcelUuid.fromString("0000fe95-0000-1000-8000-00805f9b34fb")
    private val UUID_SWITCHBOT = ParcelUuid.fromString("0000fd3d-0000-1000-8000-00805f9b34fb")

    private const val MFG_GOVEE = 0xEC88
    private const val MFG_RUUVI = 0x0499
    private const val MFG_SWITCHBOT = 0x0969

    data class Sample(
        val mac: String,
        val name: String,
        val protocol: String,
        val tempC: Float,
        val rssi: Int,
        val seenAt: Long = System.currentTimeMillis(),
    )

    @Volatile private var scanner: BluetoothLeScanner? = null
    @Volatile private var callback: ScanCallback? = null

    /** Starts passive BLE scanning for [targetMac] (blank = accept any supported thermometer). */
    @SuppressLint("MissingPermission")
    fun start(context: Context, targetMac: String, onSample: (Sample) -> Unit): Boolean {
        stop()
        val want = normalizeMac(targetMac)
        val bm = try { context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager } catch (_: Throwable) { null }
        val adapter = bm?.adapter ?: return false
        if (!adapter.isEnabled) { Log.i(TAG, "Bluetooth adapter disabled"); return false }
        val sc = try { adapter.bluetoothLeScanner } catch (e: Throwable) { Log.w(TAG, "no BLE scanner: ${e.message}"); null } ?: return false
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handleResult(result, want, onSample)
            }
            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { handleResult(it, want, onSample) }
            }
            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "BLE scan failed: code $errorCode")
            }
        }
        return try {
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
            sc.startScan(null, settings, cb)
            scanner = sc; callback = cb
            Log.i(TAG, "BLE cabin scan started (target=${want.ifEmpty { "any" }})")
            true
        } catch (e: Throwable) {
            Log.w(TAG, "BLE startScan failed: ${e.message}")
            false
        }
    }

    /** Stops the active background cabin scan. */
    @SuppressLint("MissingPermission")
    fun stop() {
        val sc = scanner; val cb = callback
        scanner = null; callback = null
        if (sc != null && cb != null) try { sc.stopScan(cb) } catch (_: Throwable) {}
    }

    /** One-off discovery scan for the Settings picker; returns a handle that stops the scan. */
    @SuppressLint("MissingPermission")
    fun discover(context: Context, onSample: (Sample) -> Unit): () -> Unit {
        val bm = try { context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager } catch (_: Throwable) { null }
        val adapter = bm?.adapter
        val sc = if (adapter?.isEnabled == true) try { adapter.bluetoothLeScanner } catch (_: Throwable) { null } else null
        if (sc == null) return {}
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) { handleResult(result, "", onSample) }
            override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach { handleResult(it, "", onSample) } }
        }
        try {
            sc.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
            return { try { sc.stopScan(cb) } catch (_: Throwable) {} }
        } catch (e: Throwable) {
            Log.w(TAG, "BLE discover failed: ${e.message}")
            return {}
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleResult(result: ScanResult, wantMac: String, onSample: (Sample) -> Unit) {
        val mac = normalizeMac(result.device?.address ?: "")
        if (wantMac.isNotEmpty() && mac != wantMac) return
        val record = result.scanRecord ?: return
        val parsed = parseScanData(record.serviceData, record.manufacturerSpecificData) ?: return
        val name = try { record.deviceName ?: result.device?.name ?: "" } catch (_: Throwable) { "" }
        onSample(Sample(mac = mac, name = name.trim(), protocol = parsed.first, tempC = parsed.second, rssi = result.rssi))
    }

    internal fun normalizeMac(mac: String): String = mac.trim().uppercase(Locale.US)

    /** Extracts (protocol, temperature °C) from Android ScanRecord maps, or null if not a supported thermometer. */
    internal fun parseScanData(
        serviceData: Map<ParcelUuid, ByteArray>?,
        mfgData: SparseArray<ByteArray>?,
    ): Pair<String, Float>? {
        serviceData?.get(UUID_BTHOME)?.let { parseBTHomeV2(it)?.let { t -> return "BTHome" to t } }
        serviceData?.get(UUID_ENV_SENSING)?.let { parseAtcOrPvvx(it)?.let { (p, t) -> return p to t } }
        serviceData?.get(UUID_MIBEACON)?.let { parseMiBeacon(it)?.let { t -> return "MiBeacon" to t } }
        serviceData?.get(UUID_SWITCHBOT)?.let { parseSwitchBotService(it)?.let { t -> return "SwitchBot" to t } }
        if (mfgData != null) {
            mfgData.get(MFG_GOVEE)?.let { parseGovee(it)?.let { t -> return "Govee" to t } }
            mfgData.get(MFG_RUUVI)?.let { parseRuuviV5(it)?.let { t -> return "Ruuvi" to t } }
            mfgData.get(MFG_SWITCHBOT)?.let { parseSwitchBotMfg(it)?.let { t -> return "SwitchBot" to t } }
        }
        return null
    }

    internal fun validTemp(t: Float?): Float? = t?.takeIf { it.isFinite() && it in MIN_VALID_C..MAX_VALID_C }

    private fun s16LE(b: ByteArray, off: Int): Int =
        ((b[off + 1].toInt() shl 8) or (b[off].toInt() and 0xFF)).toShort().toInt()

    private fun s16BE(b: ByteArray, off: Int): Int =
        ((b[off].toInt() shl 8) or (b[off + 1].toInt() and 0xFF)).toShort().toInt()

    private fun u16LE(b: ByteArray, off: Int): Int =
        ((b[off + 1].toInt() and 0xFF) shl 8) or (b[off].toInt() and 0xFF)

    /**
     * BTHome v2 (UUID 0xFCD2):
     * byte 0 = device info (bits 5..7 = version 2 -> 0x40, bit 0 = encrypted).
     * Walks known fixed-size objects until temperature (0x02 = sint16*0.01°C, 0x45 = sint16*0.1°C, 0x57 = sint8°C, 0x58 = sint8*0.35°C).
     */
    internal fun parseBTHomeV2(data: ByteArray): Float? {
        if (data.size < 4) return null
        val info = data[0].toInt() and 0xFF
        if ((info and 0xE0) != 0x40) return null   // not BTHome v2
        if ((info and 0x01) != 0) return null      // encrypted
        var i = 1
        while (i < data.size) {
            val id = data[i++].toInt() and 0xFF
            when (id) {
                0x02 -> {
                    if (i + 2 > data.size) return null
                    return validTemp(s16LE(data, i) / 100f)
                }
                0x45 -> {
                    if (i + 2 > data.size) return null
                    return validTemp(s16LE(data, i) / 10f)
                }
                0x57 -> {
                    if (i + 1 > data.size) return null
                    return validTemp(data[i].toFloat())
                }
                0x58 -> {
                    if (i + 1 > data.size) return null
                    return validTemp(data[i] * 0.35f)
                }
                else -> {
                    val skip = bthomeObjectSize(id, data, i) ?: return null
                    i += skip
                }
            }
        }
        return null
    }

    /** Byte size of common BTHome v2 object IDs so the walker skips preceding fields (packet id, battery, humidity, etc.). */
    private fun bthomeObjectSize(id: Int, data: ByteArray, pos: Int): Int? = when (id) {
        0x00, 0x01, 0x09, 0x2E, 0x2F, 0x3A, 0x3C, 0x46, 0x60 -> 1
        in 0x0F..0x2D -> 1   // binary sensors (1 byte)
        0x03, 0x06, 0x07, 0x08, 0x0C, 0x0D, 0x0E, 0x12, 0x13, 0x14, 0x3D, 0x3F, 0x40, 0x41, 0x43, 0x44, 0x47, 0x48, 0x49, 0x4A, 0x4B, 0x4D, 0x51, 0x52, 0x56, 0x59, 0x5A, 0x5C, 0x5D, 0x5E, 0x5F -> 2
        0x04, 0x05, 0x0A, 0x0B, 0x42, 0x4C -> 3
        0x3E, 0x4E, 0x4F, 0x50, 0x55, 0x5B -> 4
        0x53, 0x54 -> if (pos < data.size) 1 + (data[pos].toInt() and 0xFF) else null
        else -> null
    }

    /**
     * ATC1441 (13 bytes, UUID 0x181A): MAC(6) + temp_s16_BE/10(2) + hum(1) + batt%(1) + batt_mV(2) + cnt(1).
     * pvvx custom (15 bytes, UUID 0x181A): MAC_rev(6) + temp_s16_LE/100(2) + hum_u16_LE/100(2) + batt_mV(2) + batt%(1) + cnt(1) + flags(1).
     */
    internal fun parseAtcOrPvvx(data: ByteArray): Pair<String, Float>? = when (data.size) {
        13 -> validTemp(s16BE(data, 6) / 10f)?.let { "ATC1441" to it }
        15 -> validTemp(s16LE(data, 6) / 100f)?.let { "pvvx" to it }
        else -> null
    }

    /** Xiaomi MiBeacon unencrypted (UUID 0xFE95): objects 0x1004 (temp s16 LE / 10) and 0x100D (temp+hum, temp s16 LE / 10). */
    internal fun parseMiBeacon(data: ByteArray): Float? {
        if (data.size < 10) return null
        val fc = u16LE(data, 0)
        if ((fc and 0x0008) != 0) return null   // encrypted
        if ((fc and 0x0040) == 0) return null   // no object data
        var i = 5                               // frameCtrl(2) + productId(2) + frameCnt(1)
        if ((fc and 0x0010) != 0) i += 6        // MAC present
        if ((fc and 0x0020) != 0) {             // capability present
            if (i >= data.size) return null
            val cap = data[i++].toInt() and 0xFF
            if ((cap and 0x20) != 0) i += 2     // IO capability present
        }
        while (i + 3 <= data.size) {
            val objId = u16LE(data, i)
            val len = data[i + 2].toInt() and 0xFF
            i += 3
            if (i + len > data.size) return null
            if ((objId == 0x1004 && len >= 2) || (objId == 0x100D && len >= 4)) {
                return validTemp(s16LE(data, i) / 10f)
            }
            i += len
        }
        return null
    }

    /** Govee H5075 / H5072 (manufacturer ID 0xEC88, 6+ bytes): bytes 1..3 encode packed temp+humidity (bit 23 = negative). */
    internal fun parseGovee(data: ByteArray): Float? {
        if (data.size < 6) return null
        val raw = ((data[1].toInt() and 0xFF) shl 16) or ((data[2].toInt() and 0xFF) shl 8) or (data[3].toInt() and 0xFF)
        val negative = (raw and 0x800000) != 0
        val mag = raw and 0x7FFFFF
        val t = (mag / 1000) / 10f
        return validTemp(if (negative) -t else t)
    }

    /** SwitchBot Meter / Meter Plus / Indoor-Outdoor (service data UUID 0xFD3D, 6+ bytes). */
    internal fun parseSwitchBotService(data: ByteArray): Float? {
        if (data.size < 6) return null
        val model = data[0].toInt() and 0x7F
        if (model != 'T'.code && model != 'i'.code && model != 'w'.code) return null
        return decodeSwitchBotTemp(data[3], data[4])
    }

    /** SwitchBot Meter / Outdoor Meter (manufacturer ID 0x0969, 11+ bytes: MAC(6) + seq/flags(2) + tempFrac(1) + tempInt(1) + hum(1)). */
    internal fun parseSwitchBotMfg(data: ByteArray): Float? {
        if (data.size < 11) return null
        return decodeSwitchBotTemp(data[8], data[9])
    }

    private fun decodeSwitchBotTemp(fracByte: Byte, intByte: Byte): Float? {
        val frac = (fracByte.toInt() and 0x0F)
        if (frac > 9) return null
        val intPart = intByte.toInt() and 0x7F
        val positive = (intByte.toInt() and 0x80) != 0
        val t = intPart + frac * 0.1f
        return validTemp(if (positive) t else -t)
    }

    /** RuuviTag RAWv2 (manufacturer ID 0x0499, format 0x05): bytes 1..2 = sint16 BE * 0.005 °C (0x8000 = invalid). */
    internal fun parseRuuviV5(data: ByteArray): Float? {
        if (data.size < 3 || (data[0].toInt() and 0xFF) != 0x05) return null
        val raw = s16BE(data, 1)
        if (raw == -32768) return null
        return validTemp(raw * 0.005f)
    }
}
