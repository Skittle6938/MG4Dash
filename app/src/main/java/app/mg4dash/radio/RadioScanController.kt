package app.mg4dash.radio

import android.os.Handler
import android.os.SystemClock
import app.mg4dash.radio.core.FmLogoStore
import app.mg4dash.radio.core.Rds
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RadioStation
import app.mg4dash.radio.model.RdsFlags
import app.mg4dash.radio.store.RadioStore
import app.mg4dash.radio.tuner.RadioTunerBackend
import app.mg4dash.system.Log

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
        fun notePlaceholderFmPs(psNorm: String)
        fun clearSubtitlesForTransition(enteringBand: Int, targetFmKhz: Int = 0)
        fun reloadLists()
        fun publish()
    }

    internal sealed interface ScanPhase {
        data object Idle : ScanPhase
        data class FmStepDwell(
            val beforeKhz: Int,
            var highestKhz: Int = RadioBands.FM_MIN_KHZ,
            val startedAtMs: Long,
            var stationAtMs: Long,
            var lastMoveAtMs: Long,
            var seekIssuedAtMs: Long,
            var seekStartKhz: Int = RadioBands.FM_MIN_KHZ,
            var lastSeenKhz: Int = RadioBands.FM_MIN_KHZ,
            var initialTune: Boolean = true,
            var waitingSeek: Boolean = false,
            var seekRetried: Boolean = false,
            var freshPsForCurFreq: Boolean = false,
            val found: LinkedHashMap<Int, RadioStation> = LinkedHashMap(),
            val settledFound: MutableSet<Int> = HashSet(),
        ) : ScanPhase

        data class FmDsp(
            val beforeKhz: Int,
            var highestKhz: Int = RadioBands.FM_MIN_KHZ,
            val found: LinkedHashMap<Int, RadioStation> = LinkedHashMap(),
        ) : ScanPhase

        data class Am(
            val beforeKhz: Int,
            val startedAtMs: Long,
            val found: LinkedHashMap<Int, RadioStation> = LinkedHashMap(),
        ) : ScanPhase

        data class Dab(
            val startedAtMs: Long,
            var lastCount: Int = -1,
            var stablePolls: Int = 0,
            var listUpdates: Int = 0,
        ) : ScanPhase

        data class DoneBanner(val count: Int) : ScanPhase
    }

    @Volatile
    internal var phase: ScanPhase = ScanPhase.Idle
        private set

    val scanning: Boolean
        get() = when (phase) {
            ScanPhase.Idle, is ScanPhase.DoneBanner -> false
            is ScanPhase.FmStepDwell, is ScanPhase.FmDsp, is ScanPhase.Am, is ScanPhase.Dab -> true
        }

    val scanDoneCount: Int
        get() = (phase as? ScanPhase.DoneBanner)?.count ?: -1

    val isFmStepDwell: Boolean
        get() = phase is ScanPhase.FmStepDwell

    private var scanTimeout: Runnable? = null
    private var fmScanPollTask: Runnable? = null
    private var dabScanPollTask: Runnable? = null

    private val clearScanDoneTask = Runnable {
        if (phase is ScanPhase.DoneBanner) {
            phase = ScanPhase.Idle
            host.publish()
        }
    }

    val foundCount: Int
        get() = when (val p = phase) {
            is ScanPhase.FmStepDwell -> p.found.size
            is ScanPhase.FmDsp -> p.found.size
            is ScanPhase.Am -> p.found.size
            ScanPhase.Idle, is ScanPhase.Dab, is ScanPhase.DoneBanner -> 0
        }

    fun progress(band: Int, currentFmKhz: Int, currentAmKhz: Int): Int = when (val p = phase) {
        is ScanPhase.FmStepDwell -> if (band == RadioBands.FM) {
            (((maxOf(currentFmKhz, p.highestKhz) - RadioBands.FM_MIN_KHZ) * 100f) /
                (RadioBands.FM_MAX_KHZ - RadioBands.FM_MIN_KHZ)).toInt().coerceIn(0, 100)
        } else 0
        is ScanPhase.FmDsp -> if (band == RadioBands.FM) {
            (((maxOf(currentFmKhz, p.highestKhz) - RadioBands.FM_MIN_KHZ) * 100f) /
                (RadioBands.FM_MAX_KHZ - RadioBands.FM_MIN_KHZ)).toInt().coerceIn(0, 100)
        } else 0
        is ScanPhase.Am -> if (band == RadioBands.AM) {
            (((currentAmKhz - RadioBands.AM_MIN_KHZ) * 100f) /
                (RadioBands.AM_MAX_KHZ - RadioBands.AM_MIN_KHZ)).toInt().coerceIn(0, 100)
        } else 0
        ScanPhase.Idle, is ScanPhase.Dab, is ScanPhase.DoneBanner -> 0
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
                phase = ScanPhase.Dab(startedAtMs = now)
                backend.scanDab(true)
                if (phase is ScanPhase.Dab) {
                    scheduleDabScanPoll()
                    host.publish()
                }
            }
            RadioBands.AM -> {
                phase = ScanPhase.Am(
                    beforeKhz = host.currentAmKhz,
                    startedAtMs = SystemClock.elapsedRealtime(),
                )
                backend.scanAnalog(true)
                if (phase is ScanPhase.Am) {
                    scheduleScanTimeout(if (backend.isDsp) DSP_SCAN_TIMEOUT_MS else AM_SCAN_TIMEOUT_MS) { finishAmScan() }
                    host.publish()
                }
            }
            else -> {
                val now = SystemClock.elapsedRealtime()
                if (backend.isDsp) {
                    phase = ScanPhase.FmDsp(beforeKhz = host.currentFmKhz)
                    backend.scanAnalog(true)
                    if (phase is ScanPhase.FmDsp) {
                        scheduleScanTimeout(DSP_SCAN_TIMEOUT_MS) { finishFmScan() }
                        host.publish()
                    }
                } else {
                    phase = ScanPhase.FmStepDwell(
                        beforeKhz = host.currentFmKhz,
                        startedAtMs = now,
                        stationAtMs = now,
                        lastMoveAtMs = now,
                        seekIssuedAtMs = now,
                    )
                    // Temporarily suspend hardware RDS AF during FM scan so the tuner never jumps
                    // backward to an alternative frequency mid-scan (#294).
                    val rdsCfg = host.store.rdsConfig
                    if ((rdsCfg and RdsFlags.AF) != 0) {
                        backend.setRdsConfig(rdsCfg and RdsFlags.AF.inv())
                    }
                    Log.i(TAG, "FM step-dwell scan started (before=${host.currentFmKhz} kHz)")
                    host.currentFmKhz = RadioBands.FM_MIN_KHZ
                    host.currentPsName = ""
                    host.currentPi = 0
                    backend.tuneAnalog(RadioBands.FM, RadioBands.FM_MIN_KHZ)
                    if (phase is ScanPhase.FmStepDwell) {
                        scheduleFmScanPoll()
                        host.publish()
                    }
                }
            }
        }
    }

    fun stopScan(restore: Boolean = true) {
        val active = phase
        if (active is ScanPhase.Idle || active is ScanPhase.DoneBanner) return
        val backend = host.backend
        phase = ScanPhase.Idle
        stopFmScanPoll()
        stopDabScanPoll()
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        when (active) {
            is ScanPhase.Dab -> backend.scanDab(false)
            is ScanPhase.Am -> {
                backend.cancelAnalog()
                if (restore && active.beforeKhz > 0) {
                    host.currentAmKhz = active.beforeKhz
                    host.store.amChannelKhz = active.beforeKhz
                    host.currentPsName = host.store.amName(active.beforeKhz)
                    host.currentPi = 0
                    host.clearSubtitlesForTransition(RadioBands.AM)
                    backend.tuneAnalog(RadioBands.AM, active.beforeKhz)
                }
            }
            is ScanPhase.FmStepDwell, is ScanPhase.FmDsp -> {
                backend.cancelAnalog()
                if (active is ScanPhase.FmStepDwell && (host.store.rdsConfig and RdsFlags.AF) != 0) {
                    backend.setRdsConfig(host.store.rdsConfig)
                }
                val beforeKhz = if (active is ScanPhase.FmStepDwell) active.beforeKhz else (active as ScanPhase.FmDsp).beforeKhz
                if (restore && beforeKhz > 0) {
                    host.currentFmKhz = beforeKhz
                    host.store.fmChannelKhz = beforeKhz
                    host.currentPsName = host.store.fmName(beforeKhz)
                    host.currentPi = host.logos.piForFreq(beforeKhz)
                    host.clearSubtitlesForTransition(RadioBands.FM, targetFmKhz = beforeKhz)
                    backend.tuneAnalog(RadioBands.FM, beforeKhz)
                }
            }
            ScanPhase.Idle, is ScanPhase.DoneBanner -> return
        }
        host.publish()
    }

    fun clearScanDone() {
        main.removeCallbacks(clearScanDoneTask)
        if (phase is ScanPhase.DoneBanner) {
            phase = ScanPhase.Idle
        }
    }

    fun onAmProgramChanged(frequencyKhz: Int, isTuned: Boolean) {
        val s = phase as? ScanPhase.Am ?: return
        if (!isTuned) return
        val pastInitial = host.backend.isMock || frequencyKhz != s.beforeKhz ||
            (SystemClock.elapsedRealtime() - s.startedAtMs >= AM_SCAN_INITIAL_GUARD_MS)
        if (pastInitial) {
            val st = RadioStation(frequencyKhz, 0, RadioBands.AM, host.store.amName(frequencyKhz))
            s.found[frequencyKhz] = st
            host.store.upsertPreScanned(st)
            host.reloadLists()
        }
    }

    fun onFmProgramChanged(khz: Int, psName: String, piCode: Int, isTuned: Boolean) {
        val backend = host.backend
        val store = host.store
        val logos = host.logos
        when (val s = phase) {
            is ScanPhase.FmDsp -> {
                if (khz in 64_000..RadioBands.FM_MAX_KHZ) {
                    host.currentFmKhz = khz
                    if (khz > s.highestKhz) s.highestKhz = khz
                    val decoded = Rds.decode(psName).orEmpty().trim()
                    if (decoded.isNotEmpty() && !store.isFmNameCustom(khz)) {
                        host.currentPsName = decoded
                        store.setFmName(khz, decoded)
                    }
                    if (piCode > 0) {
                        host.currentPi = piCode
                        logos.rememberPi(khz, piCode)
                    }
                    if (isTuned) {
                        val prev = s.found[khz]
                        val mergedPs = decoded.ifBlank { prev?.programService.orEmpty().ifBlank { store.fmName(khz) } }
                        val mergedPi = if (piCode > 0) piCode else (prev?.piCode ?: 0)
                        s.found[khz] = RadioStation(khz, 0, RadioBands.FM, mergedPs, piCode = mergedPi)
                    }
                    host.publish()
                }
            }
            is ScanPhase.FmStepDwell -> {
                val now = SystemClock.elapsedRealtime()
                // Ignore RDS AF frequency jumps while dwelling on a station (not actively seeking).
                if (!s.waitingSeek && !s.initialTune && khz != s.lastSeenKhz) {
                    return
                }
                if (s.highestKhz > 88_500 && khz < s.highestKhz - 1_000) {
                    finishFmScan("wraparound:$khz<${s.highestKhz}")
                    return
                }
                val seekElapsed = now - s.seekIssuedAtMs
                // Require the tuner to have moved off seekStartKhz whenever >= 2 stations are settled,
                // so a delayed callback on the frequency we just left never falsely terminates the scan (#294).
                // For a single-station band (settledFound.size == 1), allow same-frequency wraparound after 4 s.
                val movedFromSeekStart = khz != s.seekStartKhz
                val singleStationWrap = !movedFromSeekStart && s.settledFound.size == 1 && (backend.isMock || seekElapsed >= 4_000L)
                val multiStationWrap = movedFromSeekStart && (backend.isMock || seekElapsed >= 300L)
                val singleOrNarrowWrap = !s.initialTune && isTuned && s.waitingSeek &&
                    (singleStationWrap || multiStationWrap) &&
                    (s.settledFound.contains(khz) || (s.highestKhz > RadioBands.FM_MIN_KHZ && khz < s.highestKhz))
                if (singleOrNarrowWrap) {
                    finishFmScan("narrow-wrap:$khz")
                    return
                }
                val moved = khz != s.lastSeenKhz
                if (moved) {
                    s.lastSeenKhz = khz
                    s.lastMoveAtMs = now
                    s.freshPsForCurFreq = false
                    if (khz > s.highestKhz) s.highestKhz = khz
                }
                if (khz != host.currentFmKhz) {
                    host.currentPsName = ""
                    host.currentPi = logos.piForFreq(khz)
                }
                host.currentFmKhz = khz
                val decoded = Rds.decode(psName).orEmpty().trim()
                if (decoded.isNotEmpty() && !store.isFmNameCustom(khz)) {
                    host.currentPsName = decoded
                    store.setFmName(khz, decoded)
                    if (decoded.length >= 2) s.freshPsForCurFreq = true
                }
                if (piCode > 0) {
                    host.currentPi = piCode
                    logos.rememberPi(khz, piCode)
                    host.countryCode()?.let { logos.requestLogo(piCode, it) }
                }
                val fakeEmptyMin = khz == RadioBands.FM_MIN_KHZ && decoded.isEmpty() && piCode == 0 && s.found.isEmpty()
                val acceptInitial = (!s.initialTune && !fakeEmptyMin) || decoded.length >= 2 || piCode > 0
                if (isTuned && acceptInitial) {
                    if (s.initialTune && (khz > RadioBands.FM_MIN_KHZ || decoded.length >= 2 || piCode > 0)) {
                        s.initialTune = false
                    }
                    if (moved || (s.waitingSeek && khz != s.seekStartKhz)) {
                        s.waitingSeek = false
                        s.seekRetried = false
                        s.stationAtMs = now
                    }
                    val prev = s.found[khz]
                    val mergedPs = decoded.ifBlank { host.currentPsName.ifBlank { prev?.programService.orEmpty().ifBlank { store.fmName(khz) } } }
                    val mergedPi = if (host.currentPi > 0) host.currentPi else (prev?.piCode ?: 0)
                    val st = RadioStation(khz, 0, RadioBands.FM, mergedPs, piCode = mergedPi)
                    s.found[khz] = st
                    store.upsertPreScanned(st)
                    host.reloadLists()
                }
                host.publish()
            }
            else -> return
        }
    }

    fun onFmRdsMainInfo(decoded: String, piCode: Int) {
        val found = when (val s = phase) {
            is ScanPhase.FmStepDwell -> s.found
            is ScanPhase.FmDsp -> s.found
            else -> return
        }
        val stepDwell = phase as? ScanPhase.FmStepDwell
        val khz = host.currentFmKhz
        val store = host.store
        val logos = host.logos
        if (decoded.isNotEmpty() && (khz <= 0 || !store.isFmNameCustom(khz))) {
            host.currentPsName = decoded
            if (khz > 0) store.setFmName(khz, decoded)
            if (decoded.length >= 2 && stepDwell != null) stepDwell.freshPsForCurFreq = true
        }
        if (piCode > 0) {
            host.currentPi = piCode
            if (khz > 0) logos.rememberPi(khz, piCode)
            host.countryCode()?.let { logos.requestLogo(piCode, it) }
        }
        val initialTune = stepDwell?.initialTune ?: false
        val waitingSeek = stepDwell?.waitingSeek ?: false
        val hasRdsLock = decoded.length >= 2 || piCode > 0
        val fakeEmptyMin = khz == RadioBands.FM_MIN_KHZ && !hasRdsLock && found.isEmpty()
        if (khz > 0 && !fakeEmptyMin && (found.containsKey(khz) || (!initialTune && !waitingSeek) || hasRdsLock)) {
            if (stepDwell != null) {
                if (stepDwell.initialTune && hasRdsLock) {
                    stepDwell.initialTune = false
                }
                if (stepDwell.waitingSeek && hasRdsLock && khz != stepDwell.seekStartKhz) {
                    val now = SystemClock.elapsedRealtime()
                    val wrapAround = !stepDwell.initialTune &&
                        (host.backend.isMock || now - stepDwell.seekIssuedAtMs >= 300L) &&
                        (stepDwell.settledFound.contains(khz) || (stepDwell.highestKhz > RadioBands.FM_MIN_KHZ && khz < stepDwell.highestKhz))
                    if (wrapAround) {
                        finishFmScan()
                        return
                    }
                    stepDwell.waitingSeek = false
                    stepDwell.seekRetried = false
                    stepDwell.stationAtMs = now
                    stepDwell.lastMoveAtMs = now
                }
            }
            val prev = found[khz]
            val mergedPs = decoded.ifBlank { host.currentPsName.ifBlank { prev?.programService.orEmpty().ifBlank { store.fmName(khz) } } }
            val mergedPi = if (host.currentPi > 0) host.currentPi else (prev?.piCode ?: 0)
            val st = RadioStation(khz, 0, RadioBands.FM, mergedPs, piCode = mergedPi)
            found[khz] = st
            store.upsertPreScanned(st)
            host.reloadLists()
        }
        host.publish()
    }

    fun onAnalogScanList(band: Int, stations: List<RadioStation>) {
        val found = when (val s = phase) {
            is ScanPhase.Am -> if (band == RadioBands.AM && host.band == RadioBands.AM) s.found else return
            is ScanPhase.FmStepDwell -> if (band == RadioBands.FM && host.band == RadioBands.FM) s.found else return
            is ScanPhase.FmDsp -> if (band == RadioBands.FM && host.band == RadioBands.FM) s.found else return
            else -> return
        }
        val store = host.store
        val logos = host.logos
        val placeholder = if (band == RadioBands.FM) detectPlaceholderPs(stations) else null
        if (placeholder != null) host.notePlaceholderFmPs(placeholder)
        found.clear()
        for (st in stations) {
            val rawDecoded = Rds.decode(st.programService).orEmpty().trim()
            val isPlaceholder = placeholder != null && st.piCode <= 0 &&
                rawDecoded.lowercase(java.util.Locale.ROOT) == placeholder
            val decoded = if (isPlaceholder) "" else rawDecoded
            if (band == RadioBands.FM && !store.isFmNameCustom(st.channelNumber)) {
                if (isPlaceholder && store.fmName(st.channelNumber).lowercase(java.util.Locale.ROOT) == placeholder) {
                    store.setFmName(st.channelNumber, "")
                } else if (decoded.isNotEmpty()) {
                    store.setFmName(st.channelNumber, decoded)
                }
            }
            val name = decoded.ifBlank {
                if (band == RadioBands.AM) store.amName(st.channelNumber) else store.fmName(st.channelNumber)
            }
            if (band == RadioBands.FM && st.piCode > 0) {
                logos.rememberPi(st.channelNumber, st.piCode)
                host.countryCode()?.let { logos.requestLogo(st.piCode, it) }
            }
            found[st.channelNumber] = st.copy(programService = name)
        }
        if (band == RadioBands.AM) finishAmScan() else finishFmScan()
    }

    /** Returns true if a mock DAB scan finished immediately and the caller should return. */
    fun onDabStationListUpdated(): Boolean {
        val s = phase as? ScanPhase.Dab ?: return false
        if (host.band != RadioBands.DAB) return false
        s.listUpdates++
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
                val s = phase as? ScanPhase.Dab ?: return
                if (host.band != RadioBands.DAB) return
                val now = SystemClock.elapsedRealtime()
                val elapsed = now - s.startedAtMs
                if (elapsed >= DAB_SCAN_MAX_MS) {
                    finishDabScan()
                    return
                }
                host.backend.queryDabStationList()
                if (phase !== s) return
                val count = host.dabStationCount
                if (s.listUpdates > 0 && count > 0 && count == s.lastCount) {
                    s.stablePolls++
                } else {
                    s.lastCount = if (s.listUpdates > 0) count else -1
                    s.stablePolls = 0
                }
                if (elapsed >= DAB_SCAN_MIN_SETTLE_MS && s.listUpdates > 0 && count > 0 && s.stablePolls >= DAB_SCAN_STABLE_POLLS) {
                    finishDabScan()
                    return
                }
                if (phase === s && host.band == RadioBands.DAB) {
                    main.postDelayed(this, DAB_SCAN_POLL_MS)
                }
            }
        }
        dabScanPollTask = r
        main.postDelayed(r, DAB_SCAN_POLL_MS)
    }

    private fun showScanDone(count: Int) {
        phase = ScanPhase.DoneBanner(count.coerceAtLeast(0))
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
    }

    private fun scheduleFmScanPoll() {
        stopFmScanPoll()
        val r = object : Runnable {
            override fun run() {
                val s = phase as? ScanPhase.FmStepDwell ?: return
                if (host.band != RadioBands.FM) return
                val now = SystemClock.elapsedRealtime()
                if (now - s.startedAtMs >= FM_SCAN_MAX_TOTAL_MS) {
                    finishFmScan("max-total")
                    return
                }
                if (s.initialTune) {
                    if (now - s.startedAtMs >= FM_SCAN_POLL_MS) {
                        s.initialTune = false
                        s.waitingSeek = true
                        s.seekRetried = false
                        s.seekIssuedAtMs = now
                        s.seekStartKhz = host.currentFmKhz
                        s.lastMoveAtMs = now
                        host.backend.seekAnalog(true)
                    }
                    if (phase === s && host.band == RadioBands.FM) main.postDelayed(this, FM_SCAN_POLL_MS)
                    return
                }
                if (now - s.lastMoveAtMs >= FM_SCAN_STALL_TIMEOUT_MS) {
                    finishFmScan("stall@${host.currentFmKhz}")
                    return
                }
                if (s.waitingSeek) {
                    if (!host.backend.isMock && !s.seekRetried && now - s.seekIssuedAtMs >= FM_SCAN_SEEK_RETRY_MS) {
                        s.seekRetried = true
                        s.seekIssuedAtMs = now
                        Log.i(TAG, "FM scan seek retry from ${host.currentFmKhz} kHz (found=${s.found.size})")
                        host.backend.cancelAnalog()
                        host.backend.seekAnalog(true)
                    }
                } else {
                    val dwell = now - s.stationAtMs
                    val ready = dwell >= FM_SCAN_MAX_DWELL_MS ||
                        (dwell >= FM_SCAN_MIN_DWELL_MS && s.freshPsForCurFreq)
                    if (ready) {
                        if (host.currentFmKhz >= RadioBands.FM_MAX_KHZ) {
                            finishFmScan("max-freq")
                            return
                        }
                        if (s.found.containsKey(host.currentFmKhz)) s.settledFound.add(host.currentFmKhz)
                        s.waitingSeek = true
                        s.seekRetried = false
                        s.seekIssuedAtMs = now
                        s.seekStartKhz = host.currentFmKhz
                        s.lastMoveAtMs = now
                        host.backend.seekAnalog(true)
                    }
                }
                if (phase === s && host.band == RadioBands.FM) {
                    main.postDelayed(this, FM_SCAN_POLL_MS)
                }
            }
        }
        fmScanPollTask = r
        main.postDelayed(r, FM_SCAN_POLL_MS)
    }

    private fun finishFmScan(reason: String = "done") {
        val active = phase
        val (beforeKhz, found) = when (active) {
            is ScanPhase.FmStepDwell -> active.beforeKhz to active.found
            is ScanPhase.FmDsp -> active.beforeKhz to active.found
            else -> return
        }
        phase = ScanPhase.Idle
        stopFmScanPoll()
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        host.backend.cancelAnalog()
        if (active is ScanPhase.FmStepDwell && (host.store.rdsConfig and RdsFlags.AF) != 0) {
            host.backend.setRdsConfig(host.store.rdsConfig)
        }
        val foundCount = found.size
        Log.i(TAG, "FM scan finished ($reason): found=$foundCount, restoring=$beforeKhz kHz")
        // Preserve existing pre-scanned FM list if scan found 0 stations (e.g. underground garage).
        if (foundCount > 0) {
            val merged = LinkedHashMap<Int, RadioStation>()
            for (fav in host.fmFavorites) merged[fav.channelNumber] = fav
            for ((k, v) in found) merged[k] = v
            host.store.replacePreScanned(RadioBands.FM, merged.values.sortedBy { it.channelNumber })
            host.reloadLists()
        }
        if (beforeKhz > 0) {
            host.currentFmKhz = beforeKhz
            host.store.fmChannelKhz = beforeKhz
            host.currentPsName = host.store.fmName(beforeKhz)
            host.currentPi = host.logos.piForFreq(beforeKhz)
            host.clearSubtitlesForTransition(RadioBands.FM, targetFmKhz = beforeKhz)
            host.backend.tuneAnalog(RadioBands.FM, beforeKhz)
        }
        showScanDone(foundCount)
    }

    private fun finishAmScan() {
        val s = phase as? ScanPhase.Am ?: return
        phase = ScanPhase.Idle
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        host.backend.cancelAnalog()
        val foundCount = s.found.size
        if (foundCount > 0) {
            val merged = LinkedHashMap<Int, RadioStation>()
            for (fav in host.amFavorites) merged[fav.channelNumber] = fav
            for ((k, v) in s.found) merged[k] = v
            host.store.replacePreScanned(RadioBands.AM, merged.values.sortedBy { it.channelNumber })
            host.reloadLists()
        }
        if (s.beforeKhz > 0) {
            host.currentAmKhz = s.beforeKhz
            host.store.amChannelKhz = s.beforeKhz
            host.currentPsName = host.store.amName(s.beforeKhz)
            host.currentPi = 0
            host.clearSubtitlesForTransition(RadioBands.AM)
            host.backend.tuneAnalog(RadioBands.AM, s.beforeKhz)
        }
        showScanDone(foundCount)
    }

    private fun finishDabScan() {
        if (phase !is ScanPhase.Dab) return
        phase = ScanPhase.Idle
        stopDabScanPoll()
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        host.backend.scanDab(false)
        showScanDone(host.dabStationCount)
    }

    companion object {
        private const val TAG = "RadioScan"
        private const val FM_SCAN_POLL_MS = 500L
        private const val FM_SCAN_MIN_DWELL_MS = 1_000L
        private const val FM_SCAN_MAX_DWELL_MS = 5_000L
        private const val FM_SCAN_SEEK_RETRY_MS = 6_000L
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

        /**
         * Detects a constant placeholder RDS PS string emitted across most stations of a HAL 2.0 DSP
         * scan (e.g. "rockband" on all 42 FM frequencies on SWI173).
         * Returns the lowercased placeholder string if the same PS appears on at least 3 stations and
         * at least 50% of all named stations without a shared valid PI code.
         */
        internal fun detectPlaceholderPs(stations: List<RadioStation>): String? {
            val named = stations.mapNotNull { st ->
                val ps = Rds.decode(st.programService).orEmpty().trim()
                if (ps.isEmpty()) null else ps.lowercase(java.util.Locale.ROOT) to st.piCode
            }
            if (named.size < 3) return null
            val (topPs, entries) = named.groupBy { it.first }.maxByOrNull { it.value.size } ?: return null
            if (entries.size < 3 || entries.size * 2 < named.size || entries.size * 2 < stations.size) return null
            val withPi = entries.filter { it.second > 0 }
            val distinctPis = withPi.map { it.second }.toSet()
            // A real national network repeating its PS on several frequencies shares a single valid PI.
            if (distinctPis.size == 1 && withPi.size * 2 >= entries.size) return null
            return topPs
        }
    }
}
