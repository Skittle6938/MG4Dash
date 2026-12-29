package app.mg4dash.radio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.mg4dash.BuildConfig
import app.mg4dash.radio.core.ClusterOverlay
import app.mg4dash.radio.core.DabFallback
import app.mg4dash.radio.core.DabReceptionMonitor
import app.mg4dash.radio.core.FmLogoBrands
import app.mg4dash.radio.core.FmLogoStore
import app.mg4dash.radio.core.Focus
import app.mg4dash.radio.core.LocalName
import app.mg4dash.radio.core.Names
import app.mg4dash.radio.core.Rds
import app.mg4dash.radio.core.Reception
import app.mg4dash.radio.core.Signal
import app.mg4dash.radio.model.DabAnnouncementFlags
import app.mg4dash.radio.model.DabStation
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RadioStation
import app.mg4dash.radio.model.RdsFlags
import app.mg4dash.radio.model.dabChannelLabel
import app.mg4dash.radio.store.LegacyRadioImporter
import app.mg4dash.radio.store.RadioStore
import app.mg4dash.radio.tuner.CarRadioTunerBackend
import app.mg4dash.radio.tuner.MockRadioTunerBackend
import app.mg4dash.radio.tuner.RadioTunerBackend
import app.mg4dash.system.FmCountry
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Snapshot of the integrated radio engine state exposed directly in memory to
 * `RadioPage`, `MediaHub`, and `RadioBridgeService`.
 */
data class RadioSnapshot(
    val band: Int = RadioBands.DAB,
    val playing: Boolean = false,
    val hasFocus: Boolean = false,
    val frequencyKhz: Int = RadioBands.FM_MIN_KHZ,
    val stationName: String = "",
    val displayName: String = "",
    val radioText: String = "",
    val ensembleName: String = "",
    val channelLabel: String = "",
    val dabServiceId: Long = 0L,
    val dabEnsembleId: Int = 0,
    val dabFrequencyIndex: Int = 0,
    val piCode: Int = 0,
    val favorite: Boolean = false,
    val favOnly: Boolean = true,
    val scanning: Boolean = false,
    val scanFound: Int = 0,
    val scanProgress: Int = 0,
    val announcementActive: Boolean = false,
    val announcementLabel: String = "",
    val signalState: Int = Signal.UNKNOWN,
    val signalBars: Int = 0,
    val art: Bitmap? = null,
    val artIsLogo: Boolean = true,
    val availableBands: List<Int> = listOf(RadioBands.DAB, RadioBands.FM),
    val fmStations: List<RadioStation> = emptyList(),
    val amStations: List<RadioStation> = emptyList(),
    val dabStations: List<DabStation> = emptyList(),
    val fmFavorites: List<RadioStation> = emptyList(),
    val amFavorites: List<RadioStation> = emptyList(),
    val dabFavorites: List<DabStation> = emptyList(),
    val rdsConfig: Int = RdsFlags.DEFAULT,
    val dabAnnouncements: Int = DabAnnouncementFlags.DEFAULT,
    val dabFallbackOn: Boolean = false,
    val fmLogosOn: Boolean = true,
    val viewing: Boolean = false,
    val artRev: Long = 0L,
) {
    val isAnalog: Boolean get() = band != RadioBands.DAB
}

/**
 * Unified native radio engine embedded inside MG4Dash.
 * Replaces both the patched SWI69 `com.saicmotor.radio` app and the legacy IPC layer.
 */
object RadioEngine : RadioTunerBackend.Listener {
    private const val TAG = "RadioEngine"
    private const val SLIDESHOW_MAX_AGE_MS = 5L * 60L * 1000L
    private const val FM_SCAN_TIMEOUT_MS = 5_000L
    private const val AM_SCAN_TIMEOUT_MS = 20_000L
    private const val DAB_SCAN_TIMEOUT_MS = 25_000L

    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(RadioSnapshot())
    val state: StateFlow<RadioSnapshot> = _state

    @Volatile private var started = false
    @Volatile private var tunerActive = false
    private var appContext: Context? = null
    private lateinit var store: RadioStore
    private lateinit var logos: FmLogoStore
    private lateinit var backend: RadioTunerBackend

    private val dabSlides = ConcurrentHashMap<Long, Pair<Bitmap, Long>>()
    private val dabLogosMem = ConcurrentHashMap<Long, Bitmap>()
    private var dabArtRev = 0L
    private var receptionMonitor: DabReceptionMonitor? = null
    private var fallbackSavedDab: DabStation? = null
    private var fallbackSavedFmKhz: Int = 0
    private var fallbackActive = false

    @Volatile private var band: Int = RadioBands.DAB
    @Volatile private var playing: Boolean = false
    @Volatile private var stoppedByUser: Boolean = false
    @Volatile private var pausedByTransientFocus: Boolean = false
    @Volatile private var currentFmKhz: Int = RadioBands.FM_MIN_KHZ
    @Volatile private var currentAmKhz: Int = RadioBands.AM_MIN_KHZ
    @Volatile private var currentPsName: String = ""
    @Volatile private var currentRadioText: String = ""
    @Volatile private var currentPi: Int = 0
    @Volatile private var lastDabDls: String = ""
    @Volatile private var currentDab: DabStation? = null
    @Volatile private var announcementActive = false
    @Volatile private var announcementLabel = ""
    @Volatile private var viewing = false

    // Scan FSM
    @Volatile private var scanning = false
    private var scanBeforeKhz = 0
    private var lastScanKhz = 0
    private val scanFoundMap = LinkedHashMap<Int, RadioStation>()
    private var scanTimeout: Runnable? = null

    private var fmStations: List<RadioStation> = emptyList()
    private var amStations: List<RadioStation> = emptyList()
    private var dabStations: List<DabStation> = emptyList()
    private var fmFavorites: List<RadioStation> = emptyList()
    private var amFavorites: List<RadioStation> = emptyList()
    private var dabFavorites: List<DabStation> = emptyList()

    /** Allows unit tests to inject a custom backend (e.g. MockRadioTunerBackend). */
    fun start(context: Context, customBackend: RadioTunerBackend? = null) {
        if (started && customBackend == null) return
        val ctx = context.applicationContext ?: context
        appContext = ctx
        store = RadioStore.get(ctx)
        logos = FmLogoStore.get(ctx)
        logos.onUpdated = { main.post { publish() } }
        backend = customBackend ?: if (BuildConfig.MOCK) MockRadioTunerBackend() else CarRadioTunerBackend(ctx)
        if (customBackend != null) tunerActive = false

        if (!BuildConfig.MOCK && customBackend == null && !store.legacyMigrated) {
            Thread({
                try {
                    val rep = LegacyRadioImporter.importIfNeeded(ctx, store)
                    if (rep.imported) main.post { reloadFromStore() }
                } catch (t: Throwable) {
                    Log.w(TAG, "legacy import: ${t.message}")
                }
            }, "mg4-radio-import").apply { isDaemon = true }.start()
        }

        band = store.band
        currentFmKhz = store.fmChannelKhz
        currentAmKhz = store.amChannelKhz
        currentDab = store.getCurrentDab()
        reloadLists()

        started = true
        val canOpenTuner = BuildConfig.MOCK || customBackend != null ||
            app.mg4dash.radio.bridge.BridgeInstall.isAnyBridgeInstalled(ctx)
        if (canOpenTuner) {
            activateTuner(ctx)
        } else {
            Log.i(TAG, "RadioEngine started in standby (waiting for radio bridge before opening hardware tuner)")
        }
        publish()
        Log.i(TAG, "RadioEngine started (mock=${backend.isMock}, band=$band, tunerActive=$tunerActive)")
    }

    private fun activateTuner(ctx: Context) {
        if (tunerActive) return
        backend.start(this)
        backend.setRdsConfig(store.rdsConfig)
        backend.setDabAnnouncements(store.dabAnnouncements)
        backend.setDabServiceFollow((store.rdsConfig and RdsFlags.SERVICE_FOLLOW) != 0)
        backend.openBand(band)
        if (!BuildConfig.MOCK && !backend.isMock) {
            receptionMonitor = DabReceptionMonitor(
                onFallbackAction = { act -> main.post { handleFallbackAction(act) } },
                onSignalChanged = { main.post { publish() } },
                isPlaying = { playing },
            )
            ClusterOverlay.attach(ctx)
        }
        tunerActive = true
        updateReceptionMonitor()
    }

    /** Synchronizes hardware tuner ownership with whether a radio bridge is currently installed. */
    fun syncBridgeState(context: Context) {
        if (!started || BuildConfig.MOCK || backend.isMock) return
        val ctx = context.applicationContext ?: context
        if (app.mg4dash.radio.bridge.BridgeInstall.isAnyBridgeInstalled(ctx)) {
            if (!tunerActive) {
                main.post {
                    if (started && !tunerActive) {
                        activateTuner(ctx)
                        publish()
                        Log.i(TAG, "Radio bridge detected: hardware tuner activated")
                    }
                }
            }
        } else if (tunerActive) {
            releaseTuner()
        }
    }

    /** Releases the hardware BroadcastRadio tuner so the stock radio can reclaim it cleanly. */
    fun releaseTuner() {
        if (!tunerActive) return
        stopScan(restore = false)
        receptionMonitor?.setActive(false)
        receptionMonitor = null
        backend.stop()
        tunerActive = false
        playing = false
        publish()
        Log.i(TAG, "Hardware tuner released")
    }

    fun isStarted(): Boolean = started

    fun isTunerActive(): Boolean = tunerActive

    fun stop() {
        if (!started) return
        releaseTuner()
        started = false
    }

    fun hasDabModule(): Boolean = if (tunerActive) backend.hasDabModule else true

    /** Re-reads all persisted radio state & station lists after a backup restore or legacy import. */
    fun reloadFromStore() {
        if (!::store.isInitialized) return
        band = store.band
        currentFmKhz = store.fmChannelKhz
        currentAmKhz = store.amChannelKhz
        currentDab = store.getCurrentDab()
        reloadLists()
        if (tunerActive) {
            backend.setRdsConfig(store.rdsConfig)
            backend.setDabAnnouncements(store.dabAnnouncements)
            backend.setDabServiceFollow((store.rdsConfig and RdsFlags.SERVICE_FOLLOW) != 0)
        }
        updateReceptionMonitor()
        publish()
    }

    /** Re-publishes snapshot after band visibility preferences change (e.g. AM toggle). */
    fun refreshBands() {
        if (started) publish()
    }

    fun availableBands(): List<Int> {
        val ctx = appContext
        val amAllowed = ctx != null && Prefs(ctx).radioDashAm
        val out = ArrayList<Int>(3)
        if (hasDabModule()) out.add(RadioBands.DAB)
        out.add(RadioBands.FM)
        if (amAllowed) out.add(RadioBands.AM)
        if (out.isEmpty()) out.add(RadioBands.FM)
        return out
    }

    fun setViewing(active: Boolean) {
        viewing = active
        updateReceptionMonitor()
        publish()
    }

    private fun updateReceptionMonitor() {
        val ctx = appContext ?: return
        val need = (viewing && band == RadioBands.DAB) || DabFallback.isOn(ctx)
        receptionMonitor?.setActive(need && !BuildConfig.MOCK)
    }

    private fun handleFallbackAction(act: Int) {
        val ctx = appContext ?: return
        when (act) {
            DabFallback.TO_FM -> {
                val dab = currentDab ?: return
                val ownKey = FmLogoBrands.piHex((dab.serviceId and 0xFFFFL).toInt())
                val brand = LocalName.core(dab.serviceName, dab.ensembleName).ifEmpty { FmLogoBrands.brand(dab.serviceName) }
                val names = HashMap<String, String>()
                for (st in fmStations) {
                    val pi = logos.piForFreq(st.channelNumber)
                    if (pi > 0) names[FmLogoBrands.piHex(pi)] = st.programService
                }
                val khz = DabFallback.fallbackKhz(ownKey, brand, logos.piMap(), names)
                if (khz <= 0) {
                    receptionMonitor?.onNoFmAvailable()
                    return
                }
                fallbackSavedDab = dab
                fallbackSavedFmKhz = currentFmKhz
                fallbackActive = true
                Log.i(TAG, "Auto FM: ${dab.serviceName} -> FM $khz kHz")
                band = RadioBands.FM
                currentFmKhz = khz
                backend.openBand(RadioBands.FM)
                backend.tuneAnalog(RadioBands.FM, khz)
                receptionMonitor?.onFellBackToFm()
                publish()
            }
            DabFallback.TRY_DAB -> {
                val dab = fallbackSavedDab ?: return
                Log.i(TAG, "Auto FM: probing DAB+ ${dab.serviceName}")
                band = RadioBands.DAB
                backend.openBand(RadioBands.DAB)
                backend.tuneDab(dab)
                publish()
            }
            DabFallback.BACK_TO_FM -> {
                val khz = currentFmKhz
                band = RadioBands.FM
                backend.openBand(RadioBands.FM)
                backend.tuneAnalog(RadioBands.FM, khz)
                publish()
            }
            DabFallback.BACK_ON_DAB -> {
                Log.i(TAG, "Auto FM: back on DAB+")
                if (fallbackSavedFmKhz > 0) currentFmKhz = fallbackSavedFmKhz
                fallbackActive = false
                fallbackSavedDab = null
                fallbackSavedFmKhz = 0
                publish()
            }
        }
    }

    // ── Playback & Band Controls ────────────────────────────────────────────

    fun play() {
        if (!started || !tunerActive) return
        stoppedByUser = false
        pausedByTransientFocus = false
        receptionMonitor?.onUserTook()
        fallbackActive = false
        backend.requestAudioFocus(band)
        backend.setMute(false)
        playing = true
        when (band) {
            RadioBands.DAB -> currentDab?.let { backend.tuneDab(it) }
            RadioBands.AM -> backend.tuneAnalog(RadioBands.AM, currentAmKhz)
            else -> backend.tuneAnalog(RadioBands.FM, currentFmKhz)
        }
        publish()
    }

    fun pause() {
        if (!started || !tunerActive) return
        stoppedByUser = true
        pausedByTransientFocus = false
        // Pause = mute hardware while keeping RDS/DLS/artwork updates alive
        backend.setMute(true)
        playing = false
        publish()
    }

    fun togglePlayPause() {
        if (playing) pause() else play()
    }

    fun setBand(target: Int) {
        if (!started || !tunerActive) return
        val allowed = availableBands()
        val chosen = if (target in allowed) target else allowed.first()
        if (chosen == band && !scanning) return
        stopScan(restore = false)
        receptionMonitor?.onUserTook()
        fallbackActive = false
        band = chosen
        store.band = chosen
        currentRadioText = ""
        currentPsName = ""
        backend.openBand(chosen)
        if (playing) {
            backend.requestAudioFocus(chosen)
            backend.setMute(false)
        }
        when (chosen) {
            RadioBands.DAB -> {
                val st = currentDab ?: dabFavorites.firstOrNull() ?: dabStations.firstOrNull()
                if (st != null) {
                    currentDab = st
                    store.setCurrentDab(st)
                    receptionMonitor?.onTuned()
                    backend.tuneDab(st)
                }
            }
            RadioBands.AM -> backend.tuneAnalog(RadioBands.AM, currentAmKhz)
            else -> backend.tuneAnalog(RadioBands.FM, currentFmKhz)
        }
        updateReceptionMonitor()
        publish()
    }

    fun nextBand() {
        val list = availableBands()
        if (list.isEmpty()) return
        val i = list.indexOf(band)
        setBand(list[(i + 1) % list.size])
    }

    fun prevBand() {
        val list = availableBands()
        if (list.isEmpty()) return
        val i = list.indexOf(band)
        setBand(list[(i - 1 + list.size) % list.size])
    }

    // ── Tuning & Cycling ────────────────────────────────────────────────────

    fun tuneAnalog(targetBand: Int, khz: Int) {
        if (!started || !tunerActive || khz <= 0) return
        stopScan(restore = false)
        receptionMonitor?.onUserTook()
        fallbackActive = false
        val b = if (targetBand == RadioBands.AM) RadioBands.AM else RadioBands.FM
        if (band != b) {
            band = b
            store.band = b
            backend.openBand(b)
        }
        if (b == RadioBands.AM) {
            currentAmKhz = khz
            store.amChannelKhz = khz
        } else {
            currentFmKhz = khz
            store.fmChannelKhz = khz
        }
        currentPsName = if (b == RadioBands.AM) store.amName(khz) else store.fmName(khz)
        currentRadioText = ""
        backend.tuneAnalog(b, khz)
        publish()
    }

    fun tuneDab(station: DabStation) {
        if (!started || !tunerActive) return
        stopScan(restore = false)
        receptionMonitor?.onUserTook()
        fallbackActive = false
        if (band != RadioBands.DAB) {
            band = RadioBands.DAB
            store.band = RadioBands.DAB
            backend.openBand(RadioBands.DAB)
        }
        currentDab = station
        store.setCurrentDab(station)
        currentRadioText = ""
        receptionMonitor?.onTuned()
        backend.tuneDab(station)
        publish()
    }

    fun nextStation() = cycleStation(forward = true)
    fun previousStation() = cycleStation(forward = false)

    private fun cycleStation(forward: Boolean) {
        if (!started || !tunerActive) return
        val favOnly = store.favOnly
        when (band) {
            RadioBands.DAB -> {
                val list = if (favOnly && dabFavorites.isNotEmpty()) dabFavorites else dabStations
                if (list.isEmpty()) { backend.stepDab(forward); return }
                val idx = list.indexOfFirst { it.serviceId == currentDab?.serviceId }
                val next = if (idx < 0) 0 else (idx + (if (forward) 1 else -1) + list.size) % list.size
                tuneDab(list[next])
            }
            RadioBands.AM -> {
                val list = if (favOnly && amFavorites.isNotEmpty()) amFavorites else amStations
                if (list.isEmpty()) { backend.seekAnalog(forward); return }
                val idx = list.indexOfFirst { it.channelNumber == currentAmKhz }
                val next = if (idx < 0) 0 else (idx + (if (forward) 1 else -1) + list.size) % list.size
                tuneAnalog(RadioBands.AM, list[next].channelNumber)
            }
            else -> {
                val list = if (favOnly && fmFavorites.isNotEmpty()) fmFavorites else fmStations
                if (list.isEmpty()) { backend.seekAnalog(forward); return }
                val idx = list.indexOfFirst { it.channelNumber == currentFmKhz }
                val next = if (idx < 0) 0 else (idx + (if (forward) 1 else -1) + list.size) % list.size
                tuneAnalog(RadioBands.FM, list[next].channelNumber)
            }
        }
    }

    fun step(forward: Boolean) {
        if (!started || !tunerActive) return
        when (band) {
            RadioBands.DAB -> backend.stepDab(forward)
            RadioBands.AM -> {
                val next = (currentAmKhz + if (forward) RadioBands.AM_STEP_KHZ else -RadioBands.AM_STEP_KHZ)
                    .coerceIn(RadioBands.AM_MIN_KHZ, RadioBands.AM_MAX_KHZ)
                tuneAnalog(RadioBands.AM, next)
            }
            else -> {
                val next = (currentFmKhz + if (forward) RadioBands.FM_STEP_KHZ else -RadioBands.FM_STEP_KHZ)
                    .coerceIn(RadioBands.FM_MIN_KHZ, RadioBands.FM_MAX_KHZ)
                tuneAnalog(RadioBands.FM, next)
            }
        }
    }

    fun seek(forward: Boolean) {
        if (!started || !tunerActive) return
        if (band == RadioBands.DAB) backend.stepDab(forward) else backend.seekAnalog(forward)
    }

    // ── Favorites & Custom Names ────────────────────────────────────────────

    fun setFavOnly(on: Boolean) {
        if (!started) return
        store.favOnly = on
        publish()
    }

    fun toggleFavorite(): Boolean {
        if (!started) return false
        return when (band) {
            RadioBands.DAB -> currentDab?.let { toggleDabFavorite(it) } ?: false
            RadioBands.AM -> toggleAnalogFavorite(RadioBands.AM, currentAmKhz, currentPsName)
            else -> toggleAnalogFavorite(RadioBands.FM, currentFmKhz, currentPsName)
        }
    }

    fun toggleAnalogFavorite(targetBand: Int, khz: Int, name: String): Boolean {
        if (!started || khz <= 0) return false
        val list = if (targetBand == RadioBands.AM) amFavorites else fmFavorites
        val exists = list.any { it.channelNumber == khz }
        if (exists) {
            store.removeFavorite(khz, targetBand)
        } else {
            val saved = name.ifBlank { if (targetBand == RadioBands.AM) store.amName(khz) else store.fmName(khz) }
            store.addFavorite(RadioStation(khz, 0, targetBand, saved))
        }
        reloadLists()
        publish()
        return !exists
    }

    fun toggleDabFavorite(station: DabStation): Boolean {
        if (!started || station.serviceId <= 0L) return false
        val exists = dabFavorites.any { it.serviceId == station.serviceId }
        if (exists) {
            store.removeDabFavorite(station.serviceId)
        } else {
            store.addDabFavorite(station)
        }
        reloadLists()
        publish()
        return !exists
    }

    fun reorderFavorites(targetBand: Int, keys: List<Long>) {
        if (!started) return
        store.saveFavoriteOrder(targetBand, keys)
        reloadLists()
        publish()
    }

    fun setAmName(khz: Int, name: String) {
        if (!started || khz <= 0) return
        store.setAmName(khz, name)
        if (band == RadioBands.AM && currentAmKhz == khz) currentPsName = name.trim()
        reloadLists()
        publish()
    }

    // ── Scan ────────────────────────────────────────────────────────────────

    fun startScan() {
        if (!started || !tunerActive || scanning) return
        when (band) {
            RadioBands.DAB -> {
                scanning = true
                scanFoundMap.clear()
                backend.scanDab(true)
                scheduleScanTimeout(DAB_SCAN_TIMEOUT_MS) { finishDabScan() }
                publish()
            }
            RadioBands.AM -> {
                scanning = true
                scanBeforeKhz = currentAmKhz
                lastScanKhz = 0
                scanFoundMap.clear()
                backend.scanAnalog(true)
                scheduleScanTimeout(AM_SCAN_TIMEOUT_MS) { finishAmScan() }
                publish()
            }
            else -> {
                scanning = true
                scanBeforeKhz = currentFmKhz
                lastScanKhz = RadioBands.FM_MIN_KHZ
                currentFmKhz = RadioBands.FM_MIN_KHZ
                scanFoundMap.clear()
                backend.tuneAnalog(RadioBands.FM, RadioBands.FM_MIN_KHZ)
                scheduleFmScanStep()
                publish()
            }
        }
    }

    fun stopScan(restore: Boolean = true) {
        if (!scanning) return
        scanning = false
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        if (band != RadioBands.DAB) backend.cancelAnalog()
        if (restore && scanBeforeKhz > 0 && band != RadioBands.DAB) {
            backend.tuneAnalog(band, scanBeforeKhz)
            if (band == RadioBands.AM) currentAmKhz = scanBeforeKhz else currentFmKhz = scanBeforeKhz
        }
        publish()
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

    private fun scheduleFmScanStep() {
        scheduleScanTimeout(FM_SCAN_TIMEOUT_MS) {
            if (band != RadioBands.FM) return@scheduleScanTimeout
            if (currentFmKhz >= RadioBands.FM_MAX_KHZ - RadioBands.FM_STEP_KHZ) {
                finishFmScan()
            } else {
                lastScanKhz = currentFmKhz
                backend.seekAnalog(true)
                scheduleFmScanStep()
            }
        }
    }

    private fun finishFmScan() {
        scanning = false
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        val merged = LinkedHashMap<Int, RadioStation>()
        for (fav in fmFavorites) merged[fav.channelNumber] = fav
        for ((k, v) in scanFoundMap) merged[k] = v
        store.replacePreScanned(RadioBands.FM, merged.values.sortedBy { it.channelNumber })
        reloadLists()
        publish()
    }

    private fun finishAmScan() {
        scanning = false
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        val merged = LinkedHashMap<Int, RadioStation>()
        for (fav in amFavorites) merged[fav.channelNumber] = fav
        for ((k, v) in scanFoundMap) merged[k] = v
        store.replacePreScanned(RadioBands.AM, merged.values.sortedBy { it.channelNumber })
        reloadLists()
        publish()
    }

    private fun finishDabScan() {
        scanning = false
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        publish()
    }

    // ── Settings ────────────────────────────────────────────────────────────

    fun setRdsFlag(flag: Int, enabled: Boolean) {
        if (!started) return
        val cur = store.rdsConfig
        val next = if (enabled) cur or flag else cur and flag.inv()
        store.rdsConfig = next
        if (tunerActive) {
            backend.setRdsConfig(next)
            if (flag == RdsFlags.SERVICE_FOLLOW) backend.setDabServiceFollow(enabled)
        }
        publish()
    }

    fun setDabFallbackOn(on: Boolean) {
        val ctx = appContext ?: return
        DabFallback.setOn(ctx, on)
        updateReceptionMonitor()
        publish()
    }

    fun setDabAnnouncementFlag(flag: Int, enabled: Boolean) {
        if (!started) return
        val cur = store.dabAnnouncements
        val next = if (enabled) cur or flag else cur and flag.inv()
        store.dabAnnouncements = next
        if (tunerActive) backend.setDabAnnouncements(next)
        publish()
    }

    fun stopDabAnnouncement() {
        if (!started || !tunerActive) return
        announcementActive = false
        backend.stopDabAnnouncement()
        publish()
    }

    fun fmLogoCacheStats(): Pair<Int, Long> = if (::logos.isInitialized) logos.cacheStats() else 0 to 0L
    fun clearFmLogoCache() { if (::logos.isInitialized) logos.clearCache() }

    /** Returns tile artwork (Bitmap + isLogo flag) for a station tile without blocking the network. */
    fun tileLogo(targetBand: Int, khz: Int, serviceId: Long, name: String): Pair<Bitmap, Boolean>? {
        if (!started) return null
        return if (targetBand == RadioBands.DAB) {
            val slide = dabSlides[serviceId]?.takeIf { SystemClock.elapsedRealtime() - it.second < SLIDESHOW_MAX_AGE_MS }?.first
            val fmLogo = logos.forDab(serviceId, name)
            val spi = dabLogosMem[serviceId] ?: store.getDabLogo(serviceId)?.let { bytes ->
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { dabLogosMem[serviceId] = it }
            }
            when {
                fmLogo != null -> fmLogo to true
                spi != null -> spi to true
                slide != null -> slide to false
                else -> null
            }
        } else if (targetBand == RadioBands.FM) {
            logos.forChannel(khz)?.let { it to true }
        } else null
    }

    // ── Tuner Callbacks ─────────────────────────────────────────────────────

    override fun onProgramChanged(band: Int, frequencyKhz: Int, psName: String, piCode: Int, isTuned: Boolean) {
        if (frequencyKhz <= 0) return
        if (this.band == RadioBands.DAB) return // Ignore background FM RDS leaks while listening to DAB+
        if (band == RadioBands.AM) {
            currentAmKhz = frequencyKhz
            if (this.band == RadioBands.AM) store.amChannelKhz = frequencyKhz
            if (scanning && this.band == RadioBands.AM && isTuned) {
                scanFoundMap[frequencyKhz] = RadioStation(frequencyKhz, 0, RadioBands.AM, store.amName(frequencyKhz))
                store.upsertPreScanned(scanFoundMap[frequencyKhz]!!)
                reloadLists()
            }
        } else {
            val khz = CarRadioTunerBackend.normalizeFmKhz(frequencyKhz)
            if (scanning && this.band == RadioBands.FM && khz < lastScanKhz) {
                finishFmScan()
                return
            }
            currentFmKhz = khz
            if (this.band == RadioBands.FM) store.fmChannelKhz = khz
            val decoded = Rds.decode(psName).orEmpty().trim()
            if (decoded.isNotEmpty()) {
                currentPsName = decoded
                store.setFmName(khz, decoded)
            }
            if (piCode > 0) {
                currentPi = piCode
                logos.rememberPi(khz, piCode)
                appContext?.let { logos.requestLogo(piCode, FmCountry.current(it).orEmpty()) }
            }
            if (scanning && this.band == RadioBands.FM && isTuned) {
                lastScanKhz = khz
                val st = RadioStation(khz, 0, RadioBands.FM, currentPsName, piCode = currentPi)
                scanFoundMap[khz] = st
                store.upsertPreScanned(st)
                reloadLists()
            }
        }
        publish()
    }

    override fun onRdsMainInfo(frequencyKhz: Int, psName: String, piCode: Int) {
        if (band != RadioBands.FM) return // Never leak FM RDS echoes into DAB+ / AM
        val khz = CarRadioTunerBackend.normalizeFmKhz(frequencyKhz)
        if (khz > 0 && khz != currentFmKhz) return
        val decoded = Rds.decode(psName).orEmpty().trim()
        if (decoded.isNotEmpty()) {
            currentPsName = decoded
            if (khz > 0) store.setFmName(khz, decoded)
        }
        if (piCode > 0) {
            currentPi = piCode
            if (khz > 0) logos.rememberPi(khz, piCode)
            appContext?.let { logos.requestLogo(piCode, FmCountry.current(it).orEmpty()) }
        }
        publish()
    }

    override fun onRdsText(text: String) {
        val decoded = Rds.decode(text).orEmpty().trim()
        if (band == RadioBands.DAB) {
            lastDabDls = decoded
            currentRadioText = decoded
        } else {
            // Filter stale DAB+ DLS echoed back on FM
            if (decoded.isNotEmpty() && decoded == lastDabDls) return
            currentRadioText = decoded
        }
        publish()
    }

    override fun onSignalInfo(signalLogLine: String) {
        // Signal quality bars are driven by DabReceptionMonitor (`radio_hw_resp` frame 0x0c).
    }

    override fun onDabMainInfo(frequencyKhz: Int, serviceId: Long, ensembleId: Int, pty: Int) {
        if (band != RadioBands.DAB) return
        val match = dabStations.firstOrNull { it.serviceId == serviceId }
            ?: dabFavorites.firstOrNull { it.serviceId == serviceId }
            ?: DabStation(pty = pty, serviceId = serviceId, ensembleId = ensembleId, frequencyChannel = frequencyKhz)
        currentDab = match
        store.setCurrentDab(match)
        receptionMonitor?.onTuned()
        appContext?.let {
            logos.requestDabLogo(serviceId, match.serviceName, FmCountry.current(it).orEmpty())
        }
        publish()
    }

    override fun onDabStationList(stations: List<DabStation>) {
        if (stations.isEmpty()) return
        store.replaceDabStations(stations)
        reloadLists()
        if (currentDab == null) {
            currentDab = dabFavorites.firstOrNull() ?: stations.firstOrNull()
            currentDab?.let { store.setCurrentDab(it) }
        }
        if (scanning && band == RadioBands.DAB) {
            finishDabScan()
            return
        }
        publish()
    }

    override fun onDabLogo(buffer: ByteArray) {
        val sid = currentDab?.serviceId ?: return
        val eid = currentDab?.ensembleId ?: 0
        store.saveDabLogo(sid, eid, buffer)
        BitmapFactory.decodeByteArray(buffer, 0, buffer.size)?.let {
            dabLogosMem[sid] = it
            dabArtRev++
        }
        if (band == RadioBands.DAB) publish()
    }

    override fun onDabSlideshow(bitmap: Bitmap) {
        val sid = currentDab?.serviceId ?: return
        dabSlides[sid] = bitmap to SystemClock.elapsedRealtime()
        dabArtRev++
        if (band == RadioBands.DAB) publish()
    }

    override fun onDabAnnouncement(active: Boolean, label: String) {
        announcementActive = active
        announcementLabel = label
        publish()
    }

    override fun onAudioFocusChanged(focusChange: Int, hadFocus: Boolean) {
        val ctx = appContext ?: return
        if (Focus.skip(ctx, focusChange, hadFocus, stoppedByUser)) return
        when (focusChange) {
            android.media.AudioManager.AUDIOFOCUS_LOSS -> {
                playing = false
                pausedByTransientFocus = false
                backend.setMute(true)
            }
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (playing) pausedByTransientFocus = true
                backend.setMute(true)
            }
            android.media.AudioManager.AUDIOFOCUS_GAIN -> {
                if (!stoppedByUser && pausedByTransientFocus) {
                    pausedByTransientFocus = false
                    playing = true
                    backend.setMute(false)
                }
            }
        }
        publish()
    }

    // ── Internals ───────────────────────────────────────────────────────────

    private fun reloadLists() {
        fmStations = store.getPreScanned(RadioBands.FM)
        amStations = store.getPreScanned(RadioBands.AM)
        dabStations = store.getDabStations().sortedBy { it.serviceName.lowercase(Locale.ROOT) }
        fmFavorites = applyOrder(store.getFavorites(RadioBands.FM), store.favoriteOrder(RadioBands.FM)) { it.channelNumber.toLong() }
        amFavorites = applyOrder(store.getFavorites(RadioBands.AM), store.favoriteOrder(RadioBands.AM)) { it.channelNumber.toLong() }
        dabFavorites = applyOrder(store.getDabFavorites(), store.favoriteOrder(RadioBands.DAB)) { it.serviceId }
    }

    private fun <T> applyOrder(items: List<T>, order: List<Long>, keyOf: (T) -> Long): List<T> {
        if (order.isEmpty() || items.size <= 1) return items
        val rank = HashMap<Long, Int>(order.size)
        order.forEachIndexed { idx, k -> rank[k] = idx }
        return items.sortedBy { rank[keyOf(it)] ?: Int.MAX_VALUE }
    }

    private fun publish() {
        val freq = when (band) {
            RadioBands.DAB -> currentDab?.frequencyKhz ?: 0
            RadioBands.AM -> currentAmKhz
            else -> currentFmKhz
        }
        val rawName = when (band) {
            RadioBands.DAB -> currentDab?.serviceName.orEmpty()
            RadioBands.AM -> store.amName(currentAmKhz).ifBlank { currentPsName }
            else -> currentPsName.ifBlank { store.fmName(currentFmKhz) }
        }
        val display = if (rawName.isNotEmpty()) Names.pretty(rawName)
        else if (band != RadioBands.DAB && freq > 0) "${Names.frequency(freq, band == RadioBands.AM)} ${Names.unit(band == RadioBands.AM)}"
        else ""
        val isFav = when (band) {
            RadioBands.DAB -> dabFavorites.any { it.serviceId == currentDab?.serviceId }
            RadioBands.AM -> amFavorites.any { it.channelNumber == currentAmKhz }
            else -> fmFavorites.any { it.channelNumber == currentFmKhz }
        }
        val sig = if (band == RadioBands.DAB) Signal.now(SystemClock.elapsedRealtime()) else intArrayOf(Signal.UNKNOWN, 0)
        val artPair = currentArt()
        val scanProgress = if (scanning && band == RadioBands.FM) {
            (((currentFmKhz - RadioBands.FM_MIN_KHZ) * 100f) / (RadioBands.FM_MAX_KHZ - RadioBands.FM_MIN_KHZ)).toInt().coerceIn(0, 100)
        } else 0

        _state.value = RadioSnapshot(
            band = band,
            playing = playing,
            hasFocus = if (started) backend.hasAudioFocus else false,
            frequencyKhz = freq,
            stationName = rawName,
            displayName = display,
            radioText = currentRadioText,
            ensembleName = currentDab?.ensembleName.orEmpty(),
            channelLabel = dabChannelLabel(currentDab?.frequencyKhz ?: 0),
            dabServiceId = currentDab?.serviceId ?: 0L,
            dabEnsembleId = currentDab?.ensembleId ?: 0,
            dabFrequencyIndex = currentDab?.frequencyIndex ?: 0,
            piCode = currentPi,
            favorite = isFav,
            favOnly = if (::store.isInitialized) store.favOnly else true,
            scanning = scanning,
            scanFound = scanFoundMap.size,
            scanProgress = scanProgress,
            announcementActive = announcementActive,
            announcementLabel = announcementLabel,
            signalState = sig[0],
            signalBars = sig[1],
            art = artPair?.first,
            artIsLogo = artPair?.second ?: true,
            availableBands = availableBands(),
            fmStations = fmStations,
            amStations = amStations,
            dabStations = dabStations,
            fmFavorites = fmFavorites,
            amFavorites = amFavorites,
            dabFavorites = dabFavorites,
            rdsConfig = if (::store.isInitialized) store.rdsConfig else RdsFlags.DEFAULT,
            dabAnnouncements = if (::store.isInitialized) store.dabAnnouncements else DabAnnouncementFlags.DEFAULT,
            dabFallbackOn = appContext?.let { DabFallback.isOn(it) } ?: false,
            fmLogosOn = appContext?.let { Prefs(it).fmLogosDownload } ?: true,
            viewing = viewing,
            artRev = dabArtRev,
        )
        ClusterOverlay.onSnapshot(_state.value)
    }

    private fun currentArt(): Pair<Bitmap, Boolean>? {
        if (!started) return null
        return if (band == RadioBands.DAB) {
            val d = currentDab ?: return null
            val slide = dabSlides[d.serviceId]
            val recentSlide = slide?.takeIf { SystemClock.elapsedRealtime() - it.second < SLIDESHOW_MAX_AGE_MS }?.first
            val fmLogo = logos.forDab(d.serviceId, d.serviceName)
            val spi = dabLogosMem[d.serviceId] ?: store.getDabLogo(d.serviceId)?.let { bytes ->
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { dabLogosMem[d.serviceId] = it }
            }
            when {
                recentSlide != null -> recentSlide to false
                fmLogo != null -> fmLogo to true
                spi != null -> spi to true
                else -> null
            }
        } else if (band == RadioBands.FM) {
            logos.forChannel(currentFmKhz)?.let { it to true }
        } else null
    }
}
