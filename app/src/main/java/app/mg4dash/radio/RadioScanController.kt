package app.mg4dash.radio

import android.os.Handler
import android.os.SystemClock
import app.mg4dash.radio.core.FmLogoStore
import app.mg4dash.radio.core.Rds
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RadioStation
import app.mg4dash.radio.store.RadioStore
import app.mg4dash.radio.tuner.RadioTunerBackend
import app.mg4dash.system.FmCountry

/**
 * Owns the FM step/dwell and HAL 2.0 DSP auto-store scan, AM timeout scan,
 * and DAB+ stability-polled scan state machines extracted from [RadioEngine].
 */
internal class RadioScanController(
    private val main: Handler,
    private val host: Host,
) {
    interface Host {
        val band: Int
        val backend: RadioTunerBackend
        val store: RadioStore
        val logos: FmLogoStore
        var currentFmKhz: Int
        var currentAmKhz: Int
        var currentPsName: String
        var currentPi: Int
        val fmFavorites: List<RadioStation>
        val amFavorites: List<RadioStation>
        val dabStationCount: Int
        fun countryCode(): String?
        fun clearSubtitlesForTransition(enteringBand: Int, targetFmKhz: Int = 0)
        fun reloadLists()
        fun publish()
    }

    @Volatile var scanning: Boolean = false
        private set
    @Volatile var scanDoneCount: Int = -1
        private set

    private var scanBeforeKhz = 0
    private var scanHighestKhz = 0
    private var scanStartedAtMs = 0L
    private var scanStationAtMs = 0L
    private var scanLastMoveAtMs = 0L
    private var scanSeekIssuedAtMs = 0L
    private var scanSeekStartKhz = 0
    private var scanLastSeenKhz = 0
    private var scanInitialTune = false
    private var scanWaitingSeek = false
    private var scanFreshPsForCurFreq = false
    private var amScanStartedAtMs = 0L
    private var dabScanStartedAtMs = 0L
    private var dabScanLastCount = -1
    private var dabScanStablePolls = 0
    private var dabScanListUpdates = 0
    private val scanFoundMap = LinkedHashMap<Int, RadioStation>()
    private var scanTimeout: Runnable? = null
    private var fmScanPollTask: Runnable? = null
    private var dabScanPollTask: Runnable? = null

    private val clearScanDoneTask = Runnable {
        if (scanDoneCount >= 0) {
            scanDoneCount = -1
            host.publish()
        }
    }

    val foundCount: Int get() = scanFoundMap.size

    fun progress(band: Int, currentFmKhz: Int, currentAmKhz: Int): Int = when {
        scanning && band == RadioBands.FM ->
            (((maxOf(currentFmKhz, scanHighestKhz) - RadioBands.FM_MIN_KHZ) * 100f) /
                (RadioBands.FM_MAX_KHZ - RadioBands.FM_MIN_KHZ)).toInt().coerceIn(0, 100)
        scanning && band == RadioBands.AM ->
            (((currentAmKhz - RadioBands.AM_MIN_KHZ) * 100f) /
                (RadioBands.AM_MAX_KHZ - RadioBands.AM_MIN_KHZ)).toInt().coerceIn(0, 100)
        else -> 0
    }

    fun startScan() {
        if (scanning) return
        val band = host.band
        val backend = host.backend
        clearScanDone()
        host.clearSubtitlesForTransition(band)
        when (band) {
            RadioBands.DAB -> {
                if (!backend.hasDabModule) return
                val now = SystemClock.elapsedRealtime()
                scanning = true
                dabScanStartedAtMs = now
                dabScanLastCount = -1
                dabScanStablePolls = 0
                dabScanListUpdates = 0
                scanFoundMap.clear()
                backend.scanDab(true)
                if (scanning) {
                    scheduleDabScanPoll()
                    host.publish()
                }
            }
            RadioBands.AM -> {
                scanning = true
                scanBeforeKhz = host.currentAmKhz
                amScanStartedAtMs = SystemClock.elapsedRealtime()
                scanFoundMap.clear()
                backend.scanAnalog(true)
                scheduleScanTimeout(if (backend.isDsp) DSP_SCAN_TIMEOUT_MS else AM_SCAN_TIMEOUT_MS) { finishAmScan() }
                host.publish()
            }
            else -> {
                val now = SystemClock.elapsedRealtime()
                scanning = true
                scanBeforeKhz = host.currentFmKhz
                scanFoundMap.clear()
                if (backend.isDsp) {
                    scanHighestKhz = RadioBands.FM_MIN_KHZ
                    backend.scanAnalog(true)
                    scheduleScanTimeout(DSP_SCAN_TIMEOUT_MS) { finishFmScan() }
                } else {
                    scanHighestKhz = RadioBands.FM_MIN_KHZ
                    scanStartedAtMs = now
                    scanStationAtMs = now
                    scanLastMoveAtMs = now
                    scanSeekIssuedAtMs = now
                    scanSeekStartKhz = RadioBands.FM_MIN_KHZ
                    scanLastSeenKhz = RadioBands.FM_MIN_KHZ
                    scanInitialTune = true
                    scanWaitingSeek = false
                    scanFreshPsForCurFreq = false
                    host.currentFmKhz = RadioBands.FM_MIN_KHZ
                    host.currentPsName = ""
                    host.currentPi = 0
                    backend.tuneAnalog(RadioBands.FM, RadioBands.FM_MIN_KHZ)
                    scheduleFmScanPoll()
                }
                host.publish()
            }
        }
    }

    fun stopScan(restore: Boolean = true) {
        if (!scanning) return
        val band = host.band
        val backend = host.backend
        scanning = false
        stopFmScanPoll()
        stopDabScanPoll()
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        if (band == RadioBands.DAB) {
            backend.scanDab(false)
        } else {
            backend.cancelAnalog()
        }
        if (restore && scanBeforeKhz > 0 && band != RadioBands.DAB) {
            if (band == RadioBands.AM) {
                host.currentAmKhz = scanBeforeKhz
                host.store.amChannelKhz = scanBeforeKhz
                host.currentPsName = host.store.amName(scanBeforeKhz)
                host.currentPi = 0
            } else {
                host.currentFmKhz = scanBeforeKhz
                host.store.fmChannelKhz = scanBeforeKhz
                host.currentPsName = host.store.fmName(scanBeforeKhz)
                host.currentPi = host.logos.piForFreq(scanBeforeKhz)
            }
            host.clearSubtitlesForTransition(band, targetFmKhz = if (band == RadioBands.FM) scanBeforeKhz else 0)
            backend.tuneAnalog(band, scanBeforeKhz)
        }
        host.publish()
    }

    fun clearScanDone() {
        main.removeCallbacks(clearScanDoneTask)
        scanDoneCount = -1
    }

    fun onAmProgramChanged(frequencyKhz: Int, isTuned: Boolean) {
        if (!isTuned) return
        val pastInitial = host.backend.isMock || frequencyKhz != scanBeforeKhz ||
            (SystemClock.elapsedRealtime() - amScanStartedAtMs >= AM_SCAN_INITIAL_GUARD_MS)
        if (pastInitial) {
            val st = RadioStation(frequencyKhz, 0, RadioBands.AM, host.store.amName(frequencyKhz))
            scanFoundMap[frequencyKhz] = st
            host.store.upsertPreScanned(st)
            host.reloadLists()
        }
    }

    fun onFmProgramChanged(khz: Int, psName: String, piCode: Int, isTuned: Boolean) {
        val backend = host.backend
        val store = host.store
        val logos = host.logos
        if (backend.isDsp) {
            if (khz in 64_000..RadioBands.FM_MAX_KHZ) {
                host.currentFmKhz = khz
                if (khz > scanHighestKhz) scanHighestKhz = khz
                val decoded = Rds.decode(psName).orEmpty().trim()
                if (decoded.isNotEmpty()) {
                    host.currentPsName = decoded
                    store.setFmName(khz, decoded)
                }
                if (piCode > 0) {
                    host.currentPi = piCode
                    logos.rememberPi(khz, piCode)
                }
                if (isTuned) {
                    val prev = scanFoundMap[khz]
                    val mergedPs = decoded.ifBlank { prev?.programService.orEmpty().ifBlank { store.fmName(khz) } }
                    val mergedPi = if (piCode > 0) piCode else (prev?.piCode ?: 0)
                    scanFoundMap[khz] = RadioStation(khz, 0, RadioBands.FM, mergedPs, piCode = mergedPi)
                }
                host.publish()
            }
            return
        }
        val now = SystemClock.elapsedRealtime()
        // Ignore RDS AF frequency jumps while dwelling on a station (not actively seeking).
        if (!scanWaitingSeek && !scanInitialTune && khz != scanLastSeenKhz) {
            return
        }
        if (scanHighestKhz > 88_500 && khz < scanHighestKhz - 1_000) {
            finishFmScan()
            return
        }
        val seekElapsed = now - scanSeekIssuedAtMs
        // Require the tuner to have moved (or elapsed >= 1.5 s after seek) so RDS updates on the
        // current station right after issuing seekAnalog(true) never falsely trip wraparound.
        val movedFromSeekStart = khz != scanSeekStartKhz
        val singleOrNarrowWrap = !scanInitialTune && isTuned && scanWaitingSeek &&
            (backend.isMock || (movedFromSeekStart && seekElapsed >= 300L) || seekElapsed >= 1_500L) &&
            (scanFoundMap.containsKey(khz) || (scanHighestKhz > RadioBands.FM_MIN_KHZ && khz < scanHighestKhz))
        if (singleOrNarrowWrap) {
            finishFmScan()
            return
        }
        val moved = khz != scanLastSeenKhz
        if (moved) {
            scanLastSeenKhz = khz
            scanLastMoveAtMs = now
            scanFreshPsForCurFreq = false
            if (khz > scanHighestKhz) scanHighestKhz = khz
        }
        if (khz != host.currentFmKhz) {
            host.currentPsName = ""
            host.currentPi = logos.piForFreq(khz)
        }
        host.currentFmKhz = khz
        val decoded = Rds.decode(psName).orEmpty().trim()
        if (decoded.isNotEmpty()) {
            host.currentPsName = decoded
            store.setFmName(khz, decoded)
            if (decoded.length >= 2) scanFreshPsForCurFreq = true
        }
        if (piCode > 0) {
            host.currentPi = piCode
            logos.rememberPi(khz, piCode)
            host.countryCode()?.let { logos.requestLogo(piCode, it) }
        }
        val fakeEmptyMin = khz == RadioBands.FM_MIN_KHZ && decoded.isEmpty() && piCode == 0 && scanFoundMap.isEmpty()
        val acceptInitial = (!scanInitialTune && !fakeEmptyMin) || decoded.length >= 2 || piCode > 0
        if (isTuned && acceptInitial) {
            if (scanInitialTune && (khz > RadioBands.FM_MIN_KHZ || decoded.length >= 2 || piCode > 0)) {
                scanInitialTune = false
            }
            if (moved || (scanWaitingSeek && !scanFoundMap.containsKey(khz))) {
                scanWaitingSeek = false
                scanStationAtMs = now
            }
            val prev = scanFoundMap[khz]
            val mergedPs = decoded.ifBlank { host.currentPsName.ifBlank { prev?.programService.orEmpty().ifBlank { store.fmName(khz) } } }
            val mergedPi = if (host.currentPi > 0) host.currentPi else (prev?.piCode ?: 0)
            val st = RadioStation(khz, 0, RadioBands.FM, mergedPs, piCode = mergedPi)
            scanFoundMap[khz] = st
            store.upsertPreScanned(st)
            host.reloadLists()
        }
        host.publish()
    }

    fun onFmRdsMainInfo(decoded: String, piCode: Int) {
        val khz = host.currentFmKhz
        val store = host.store
        val logos = host.logos
        if (decoded.isNotEmpty()) {
            host.currentPsName = decoded
            if (khz > 0) store.setFmName(khz, decoded)
            if (decoded.length >= 2) scanFreshPsForCurFreq = true
        }
        if (piCode > 0) {
            host.currentPi = piCode
            if (khz > 0) logos.rememberPi(khz, piCode)
            host.countryCode()?.let { logos.requestLogo(piCode, it) }
        }
        val fakeEmptyMin = khz == RadioBands.FM_MIN_KHZ && decoded.isEmpty() && piCode == 0 && scanFoundMap.isEmpty()
        if (khz > 0 && !fakeEmptyMin && (scanFoundMap.containsKey(khz) || !scanInitialTune || decoded.length >= 2 || piCode > 0)) {
            if (scanInitialTune && (decoded.length >= 2 || piCode > 0)) scanInitialTune = false
            val prev = scanFoundMap[khz]
            val mergedPs = decoded.ifBlank { host.currentPsName.ifBlank { prev?.programService.orEmpty().ifBlank { store.fmName(khz) } } }
            val mergedPi = if (host.currentPi > 0) host.currentPi else (prev?.piCode ?: 0)
            val st = RadioStation(khz, 0, RadioBands.FM, mergedPs, piCode = mergedPi)
            scanFoundMap[khz] = st
            store.upsertPreScanned(st)
            host.reloadLists()
        }
        host.publish()
    }

    fun onAnalogScanList(band: Int, stations: List<RadioStation>) {
        if (!scanning || band != host.band || band == RadioBands.DAB) return
        val store = host.store
        val logos = host.logos
        scanFoundMap.clear()
        for (st in stations) {
            val decoded = Rds.decode(st.programService).orEmpty().trim()
            val name = decoded.ifBlank {
                if (band == RadioBands.AM) store.amName(st.channelNumber) else store.fmName(st.channelNumber)
            }
            if (band == RadioBands.FM && decoded.isNotEmpty()) store.setFmName(st.channelNumber, decoded)
            if (band == RadioBands.FM && st.piCode > 0) {
                logos.rememberPi(st.channelNumber, st.piCode)
                host.countryCode()?.let { logos.requestLogo(st.piCode, it) }
            }
            scanFoundMap[st.channelNumber] = st.copy(programService = name)
        }
        if (band == RadioBands.AM) finishAmScan() else finishFmScan()
    }

    /** Returns true if a mock DAB scan finished immediately and the caller should return. */
    fun onDabStationListUpdated(): Boolean {
        if (!scanning || host.band != RadioBands.DAB) return false
        dabScanListUpdates++
        if (host.backend.isMock) {
            finishDabScan()
            return true
        }
        return false
    }

    private fun stopDabScanPoll() {
        dabScanPollTask?.let { main.removeCallbacks(it) }
        dabScanPollTask = null
    }

    private fun scheduleDabScanPoll() {
        stopDabScanPoll()
        val r = object : Runnable {
            override fun run() {
                if (!scanning || host.band != RadioBands.DAB) return
                val now = SystemClock.elapsedRealtime()
                val elapsed = now - dabScanStartedAtMs
                if (elapsed >= DAB_SCAN_MAX_MS) {
                    finishDabScan()
                    return
                }
                host.backend.queryDabStationList()
                val count = host.dabStationCount
                if (dabScanListUpdates > 0 && count > 0 && count == dabScanLastCount) {
                    dabScanStablePolls++
                } else {
                    dabScanLastCount = if (dabScanListUpdates > 0) count else -1
                    dabScanStablePolls = 0
                }
                if (elapsed >= DAB_SCAN_MIN_SETTLE_MS && dabScanListUpdates > 0 && count > 0 && dabScanStablePolls >= DAB_SCAN_STABLE_POLLS) {
                    finishDabScan()
                    return
                }
                if (scanning && host.band == RadioBands.DAB) {
                    main.postDelayed(this, DAB_SCAN_POLL_MS)
                }
            }
        }
        dabScanPollTask = r
        main.postDelayed(r, DAB_SCAN_POLL_MS)
    }

    private fun showScanDone(count: Int) {
        scanDoneCount = count.coerceAtLeast(0)
        main.removeCallbacks(clearScanDoneTask)
        main.postDelayed(clearScanDoneTask, SCAN_DONE_DISPLAY_MS)
        host.publish()
    }

    private fun scheduleScanTimeout(delayMs: Long, onDone: () -> Unit) {
        scanTimeout?.let { main.removeCallbacks(it) }
        val r = Runnable {
            if (!scanning) return@Runnable
            onDone()
        }
        scanTimeout = r
        main.postDelayed(r, delayMs)
    }

    private fun stopFmScanPoll() {
        fmScanPollTask?.let { main.removeCallbacks(it) }
        fmScanPollTask = null
        scanInitialTune = false
        scanWaitingSeek = false
        scanFreshPsForCurFreq = false
    }

    private fun scheduleFmScanPoll() {
        val keepInitial = scanInitialTune
        val keepFresh = scanFreshPsForCurFreq
        stopFmScanPoll()
        scanInitialTune = keepInitial
        scanFreshPsForCurFreq = keepFresh
        val r = object : Runnable {
            override fun run() {
                if (!scanning || host.band != RadioBands.FM) return
                val now = SystemClock.elapsedRealtime()
                if (now - scanStartedAtMs >= FM_SCAN_MAX_TOTAL_MS) {
                    finishFmScan()
                    return
                }
                if (scanInitialTune) {
                    if (now - scanStartedAtMs >= FM_SCAN_POLL_MS) {
                        scanInitialTune = false
                        scanWaitingSeek = true
                        scanSeekIssuedAtMs = now
                        scanSeekStartKhz = host.currentFmKhz
                        scanLastMoveAtMs = now
                        host.backend.seekAnalog(true)
                    }
                    if (scanning && host.band == RadioBands.FM) main.postDelayed(this, FM_SCAN_POLL_MS)
                    return
                }
                if (now - scanLastMoveAtMs >= FM_SCAN_STALL_TIMEOUT_MS) {
                    finishFmScan()
                    return
                }
                if (!scanWaitingSeek) {
                    val dwell = now - scanStationAtMs
                    val ready = dwell >= FM_SCAN_MAX_DWELL_MS ||
                        (dwell >= FM_SCAN_MIN_DWELL_MS && scanFreshPsForCurFreq)
                    if (ready) {
                        if (host.currentFmKhz >= RadioBands.FM_MAX_KHZ) {
                            finishFmScan()
                            return
                        }
                        scanWaitingSeek = true
                        scanSeekIssuedAtMs = now
                        scanSeekStartKhz = host.currentFmKhz
                        host.backend.seekAnalog(true)
                    }
                }
                if (scanning && host.band == RadioBands.FM) {
                    main.postDelayed(this, FM_SCAN_POLL_MS)
                }
            }
        }
        fmScanPollTask = r
        main.postDelayed(r, FM_SCAN_POLL_MS)
    }

    private fun finishFmScan() {
        if (!scanning) return
        scanning = false
        stopFmScanPoll()
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        host.backend.cancelAnalog()
        val foundCount = scanFoundMap.size
        // Preserve existing pre-scanned FM list if scan found 0 stations (e.g. underground garage).
        if (foundCount > 0) {
            val merged = LinkedHashMap<Int, RadioStation>()
            for (fav in host.fmFavorites) merged[fav.channelNumber] = fav
            for ((k, v) in scanFoundMap) merged[k] = v
            host.store.replacePreScanned(RadioBands.FM, merged.values.sortedBy { it.channelNumber })
            host.reloadLists()
        }
        if (scanBeforeKhz > 0) {
            host.currentFmKhz = scanBeforeKhz
            host.store.fmChannelKhz = scanBeforeKhz
            host.currentPsName = host.store.fmName(scanBeforeKhz)
            host.currentPi = host.logos.piForFreq(scanBeforeKhz)
            host.clearSubtitlesForTransition(RadioBands.FM, targetFmKhz = scanBeforeKhz)
            host.backend.tuneAnalog(RadioBands.FM, scanBeforeKhz)
        }
        showScanDone(foundCount)
    }

    private fun finishAmScan() {
        if (!scanning) return
        scanning = false
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        host.backend.cancelAnalog()
        val foundCount = scanFoundMap.size
        if (foundCount > 0) {
            val merged = LinkedHashMap<Int, RadioStation>()
            for (fav in host.amFavorites) merged[fav.channelNumber] = fav
            for ((k, v) in scanFoundMap) merged[k] = v
            host.store.replacePreScanned(RadioBands.AM, merged.values.sortedBy { it.channelNumber })
            host.reloadLists()
        }
        if (scanBeforeKhz > 0) {
            host.currentAmKhz = scanBeforeKhz
            host.store.amChannelKhz = scanBeforeKhz
            host.currentPsName = host.store.amName(scanBeforeKhz)
            host.currentPi = 0
            host.clearSubtitlesForTransition(RadioBands.AM)
            host.backend.tuneAnalog(RadioBands.AM, scanBeforeKhz)
        }
        showScanDone(foundCount)
    }

    private fun finishDabScan() {
        if (!scanning) return
        scanning = false
        stopDabScanPoll()
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        host.backend.scanDab(false)
        showScanDone(host.dabStationCount)
    }

    companion object {
        private const val FM_SCAN_POLL_MS = 500L
        private const val FM_SCAN_MIN_DWELL_MS = 1_000L
        private const val FM_SCAN_MAX_DWELL_MS = 5_000L
        private const val FM_SCAN_STALL_TIMEOUT_MS = 15_000L
        private const val FM_SCAN_MAX_TOTAL_MS = 15L * 60L * 1000L
        private const val AM_SCAN_TIMEOUT_MS = 20_000L
        private const val AM_SCAN_INITIAL_GUARD_MS = 400L
        private const val DSP_SCAN_TIMEOUT_MS = 60_000L
        private const val DAB_SCAN_POLL_MS = 3_000L
        private const val DAB_SCAN_MIN_SETTLE_MS = 15_000L
        private const val DAB_SCAN_MAX_MS = 30_000L
        private const val DAB_SCAN_STABLE_POLLS = 3
        private const val SCAN_DONE_DISPLAY_MS = 10_000L
    }
}
