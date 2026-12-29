package app.mg4dash.radio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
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
import app.mg4dash.system.Firmware
import app.mg4dash.system.FmCountry
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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
    val dabDls: String = "",
    val fmRadioText: String = "",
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
    val scanDoneCount: Int = -1,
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
    val bridgeReady: Boolean = true,
    val bridgeInstalling: Boolean = false,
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
    private const val FM_RT_SETTLE_MS = 500L
    private const val PENDING_FREQ_GUARD_MS = 1_200L
    private const val STALE_RT_GRACE_MS = 2_500L

    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(RadioSnapshot())
    val state: StateFlow<RadioSnapshot> = _state

    @Volatile private var started = false
    @Volatile private var tunerActive = false
    private var appContext: Context? = null
    private lateinit var store: RadioStore
    private lateinit var logos: FmLogoStore
    private lateinit var backend: RadioTunerBackend

    private val dabSlides = LruCache<Long, Pair<Bitmap, Long>>(12)
    private val dabLogosMem = LruCache<Long, Bitmap>(64)
    private val dabLogosNegative = ConcurrentHashMap.newKeySet<Long>()
    private val dabLogosLoading = ConcurrentHashMap.newKeySet<Long>()
    private val logoIo = Executors.newSingleThreadExecutor { r -> Thread(r, "mg4-radio-spi").apply { isDaemon = true } }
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
    @Volatile private var currentDabDls: String = ""
    @Volatile private var currentFmRadioText: String = ""
    @Volatile private var currentPi: Int = 0
    @Volatile private var lastNonEmptyDabDlsNorm: String = ""
    @Volatile private var lastDabServiceId: Long = 0L
    @Volatile private var lastDabBrand: String = ""
    @Volatile private var prevFmRtNorm: String = ""
    @Volatile private var prevDabDlsNorm: String = ""
    @Volatile private var fmTuneAtMs: Long = 0L
    @Volatile private var fmRdsConfirmedForFreq: Boolean = false
    @Volatile private var pendingFmFreqKhz: Int = 0
    @Volatile private var dabTuneAtMs: Long = 0L
    @Volatile private var dabConfirmedForSid: Boolean = false
    @Volatile private var currentDab: DabStation? = null
    @Volatile private var dabAnnouncementActive = false
    @Volatile private var dabAnnouncementLabel = ""
    @Volatile private var fmTaActive = false
    @Volatile private var fmTaLabel = ""
    @Volatile private var announcementActive = false
    @Volatile private var announcementLabel = ""
    @Volatile private var viewing = false

    // Scan FSM
    @Volatile private var scanning = false
    @Volatile private var scanDoneCount = -1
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
            publish()
        }
    }

    private var fmStations: List<RadioStation> = emptyList()
    private var amStations: List<RadioStation> = emptyList()
    private var dabStations: List<DabStation> = emptyList()
    private var fmFavorites: List<RadioStation> = emptyList()
    private var amFavorites: List<RadioStation> = emptyList()
    private var dabFavorites: List<DabStation> = emptyList()

    /** Allows unit tests to inject a custom backend (e.g. MockRadioTunerBackend). */
    fun start(context: Context, customBackend: RadioTunerBackend? = null) {
        if (started && customBackend == null) return
        if (started && customBackend != null) stop()
        val ctx = context.applicationContext ?: context
        appContext = ctx
        store = RadioStore.get(ctx)
        logos = FmLogoStore.get(ctx)
        logos.onUpdated = { main.post { dabArtRev++; publish() } }
        backend = customBackend ?: if (BuildConfig.MOCK) MockRadioTunerBackend() else CarRadioTunerBackend(ctx)
        if (customBackend != null) tunerActive = false

        if (!BuildConfig.MOCK && customBackend == null) {
            ClusterOverlay.registerYieldReceiver(ctx)
        }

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
        if (tunerActive && !backend.hasDabModule && band == RadioBands.DAB) {
            band = RadioBands.FM
            store.band = RadioBands.FM
        }
        currentFmKhz = store.fmChannelKhz
        currentAmKhz = store.amChannelKhz
        currentPsName = when (band) {
            RadioBands.FM -> store.fmName(currentFmKhz)
            RadioBands.AM -> store.amName(currentAmKhz)
            else -> ""
        }
        currentPi = if (band == RadioBands.FM) logos.piForFreq(currentFmKhz) else 0
        lastNonEmptyDabDlsNorm = ""
        lastDabServiceId = 0L
        lastDabBrand = ""
        clearScanDone()
        clearAnnouncements()
        clearSubtitlesForTransition(band)
        reloadLists()
        currentDab = store.getCurrentDab() ?: dabFavorites.firstOrNull() ?: dabStations.firstOrNull()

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
        if (!backend.hasDabModule && band == RadioBands.DAB) {
            band = RadioBands.FM
            store.band = RadioBands.FM
            currentPsName = store.fmName(currentFmKhz)
            currentPi = logos.piForFreq(currentFmKhz)
            clearSubtitlesForTransition(RadioBands.FM, targetFmKhz = currentFmKhz)
        }
        backend.setRdsConfig(store.rdsConfig)
        if (backend.hasDabModule) {
            backend.setDabAnnouncements(store.dabAnnouncements)
            backend.setDabServiceFollow((store.rdsConfig and RdsFlags.SERVICE_FOLLOW) != 0)
        }
        backend.openBand(band)
        if (backend.hasDabModule) {
            backend.queryDabStationList()
        }
        if (!BuildConfig.MOCK && !backend.isMock) {
            if (backend.hasDabModule) {
                receptionMonitor = DabReceptionMonitor(
                    onFallbackAction = { act -> main.post { handleFallbackAction(act) } },
                    onSignalChanged = { main.post { publish() } },
                    isPlaying = { playing },
                )
            }
            ClusterOverlay.attach(ctx)
        }
        tunerActive = true
        val cc = FmCountry.resolved(ctx)
        if (backend.hasDabModule) {
            currentDab?.let { logos.requestDabLogo(it.serviceId, it.serviceName, cc) }
        }
        updateReceptionMonitor()
    }

    /** Publishes updated bridge installation progress to the UI. */
    fun publishBridgeProgress() {
        if (!started) return
        main.post { publish() }
    }

    /** Triggers a bridge check when the user interacts with RadioPage while tuner is still standby. */
    fun retryBridgeIfNeeded(context: Context) {
        if (!started || tunerActive || BuildConfig.MOCK || backend.isMock) return
        val ctx = context.applicationContext ?: context
        if (app.mg4dash.radio.bridge.BridgeInstall.isOn(ctx) && !app.mg4dash.radio.bridge.BridgeInstall.isInstalling()) {
            app.mg4dash.radio.bridge.BridgeInstall.check(ctx, "user_retry") { syncBridgeState(ctx) }
        }
    }

    /** Synchronizes hardware tuner ownership with whether a radio bridge is currently installed. */
    fun syncBridgeState(context: Context) {
        if (!started || BuildConfig.MOCK || backend.isMock) return
        val ctx = context.applicationContext ?: context
        val wantActive = app.mg4dash.radio.bridge.BridgeInstall.isOn(ctx) &&
            app.mg4dash.radio.bridge.BridgeInstall.isAnyBridgeInstalled(ctx)
        if (wantActive) {
            if (!tunerActive) {
                main.post {
                    if (started && !tunerActive) {
                        activateTuner(ctx)
                        publish()
                        Log.i(TAG, "Radio bridge detected: hardware tuner activated")
                    }
                }
            } else {
                main.post { publish() }
            }
        } else {
            if (tunerActive) releaseTuner() else main.post { publish() }
        }
    }

    /** Releases the hardware BroadcastRadio tuner so the stock radio can reclaim it cleanly. */
    fun releaseTuner() {
        if (!tunerActive) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            val latch = CountDownLatch(1)
            main.post {
                try { releaseTuner() } finally { latch.countDown() }
            }
            try { latch.await(2, TimeUnit.SECONDS) } catch (_: InterruptedException) {}
            return
        }
        if (!tunerActive) return
        stopScan(restore = false)
        clearScanDone()
        receptionMonitor?.setActive(false)
        receptionMonitor = null
        backend.stop()
        tunerActive = false
        playing = false
        lastNonEmptyDabDlsNorm = ""
        lastDabServiceId = 0L
        lastDabBrand = ""
        clearAnnouncements()
        clearSubtitlesForTransition(band)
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
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { reloadFromStore() }
            return
        }
        if (!::store.isInitialized) return
        if (::logos.isInitialized) {
            logos.reloadPiMap()
            logos.retryMissed()
        }
        dabLogosNegative.clear()
        band = store.band
        if (tunerActive && !backend.hasDabModule && band == RadioBands.DAB) {
            band = RadioBands.FM
            store.band = RadioBands.FM
        }
        currentFmKhz = store.fmChannelKhz
        currentAmKhz = store.amChannelKhz
        currentPsName = when (band) {
            RadioBands.FM -> store.fmName(currentFmKhz)
            RadioBands.AM -> store.amName(currentAmKhz)
            else -> ""
        }
        currentPi = if (band == RadioBands.FM) logos.piForFreq(currentFmKhz) else 0
        lastNonEmptyDabDlsNorm = ""
        lastDabServiceId = 0L
        lastDabBrand = ""
        clearScanDone()
        clearAnnouncements()
        clearSubtitlesForTransition(band)
        reloadLists()
        currentDab = store.getCurrentDab() ?: dabFavorites.firstOrNull() ?: dabStations.firstOrNull()
        if (tunerActive) {
            backend.setRdsConfig(store.rdsConfig)
            if (backend.hasDabModule) {
                backend.setDabAnnouncements(store.dabAnnouncements)
                backend.setDabServiceFollow((store.rdsConfig and RdsFlags.SERVICE_FOLLOW) != 0)
            }
        }
        updateReceptionMonitor()
        publish()
    }

    /** Re-publishes snapshot after band visibility preferences change (e.g. AM toggle). */
    fun refreshBands() {
        if (!started) return
        val allowed = availableBands()
        if (band !in allowed && tunerActive) {
            setBand(allowed.first())
        } else {
            if (band !in allowed) {
                band = allowed.first()
                store.band = band
            }
            publish()
        }
    }

    /** Retries station logo downloads immediately after country or logo-download preference changes. */
    fun refreshLogos() {
        if (!started || !::logos.isInitialized) return
        val ctx = appContext ?: return
        logos.retryMissed()
        val cc = FmCountry.resolved(ctx)
        if (band == RadioBands.DAB) {
            currentDab?.let { logos.requestDabLogo(it.serviceId, it.serviceName, cc) }
        } else if (band == RadioBands.FM) {
            val pi = if (currentPi > 0) currentPi else logos.piForFreq(currentFmKhz)
            if (pi > 0) logos.requestLogo(pi, cc)
        }
        publish()
    }

    fun availableBands(): List<Int> {
        val ctx = appContext
        val amAllowed = ctx != null && Prefs(ctx).radioDashAm &&
            (Firmware.family != Firmware.Family.A9 || !hasDabModule())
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

    internal fun handleFallbackAction(act: Int) {
        val ctx = appContext ?: return
        if (!DabFallback.isOn(ctx)) {
            // Never switch bands automatically when Auto FM is OFF (monitor may still run for signal bars).
            fallbackActive = false
            fallbackSavedDab = null
            fallbackSavedFmKhz = 0
            return
        }
        when (act) {
            DabFallback.TO_FM -> {
                if (band != RadioBands.DAB || !playing) return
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
                currentPsName = store.fmName(khz)
                currentPi = logos.piForFreq(khz)
                clearSubtitlesForTransition(RadioBands.FM, targetFmKhz = khz)
                backend.openBand(RadioBands.FM)
                backend.requestAudioFocus(RadioBands.FM)
                backend.tuneAnalog(RadioBands.FM, khz)
                receptionMonitor?.onFellBackToFm()
                publish()
            }
            DabFallback.TRY_DAB -> {
                if (!fallbackActive || band != RadioBands.FM) return
                val dab = fallbackSavedDab ?: return
                Log.i(TAG, "Auto FM: probing DAB+ ${dab.serviceName}")
                band = RadioBands.DAB
                clearSubtitlesForTransition(RadioBands.DAB)
                backend.openBand(RadioBands.DAB)
                backend.requestAudioFocus(RadioBands.DAB)
                backend.tuneDab(dab)
                publish()
            }
            DabFallback.BACK_TO_FM -> {
                if (!fallbackActive || band != RadioBands.DAB) return
                val khz = currentFmKhz
                band = RadioBands.FM
                currentPsName = store.fmName(khz)
                currentPi = logos.piForFreq(khz)
                clearSubtitlesForTransition(RadioBands.FM, targetFmKhz = khz)
                backend.openBand(RadioBands.FM)
                backend.requestAudioFocus(RadioBands.FM)
                backend.tuneAnalog(RadioBands.FM, khz)
                publish()
            }
            DabFallback.BACK_ON_DAB -> {
                if (!fallbackActive) return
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
        backend.openBand(band)
        val gotFocus = backend.requestAudioFocus(band) || backend.hasAudioFocus
        if (gotFocus) {
            backend.setMute(false)
            playing = true
        }
        when (band) {
            RadioBands.DAB -> {
                val raw = currentDab ?: dabFavorites.firstOrNull() ?: dabStations.firstOrNull()
                val st = raw?.let { resolveDabStation(it) }
                if (st != null) {
                    currentDab = st
                    store.setCurrentDab(st)
                    receptionMonitor?.onTuned()
                    backend.tuneDab(st)
                }
            }
            RadioBands.AM -> backend.tuneAnalog(RadioBands.AM, currentAmKhz)
            else -> {
                clearSubtitlesForTransition(RadioBands.FM, targetFmKhz = currentFmKhz)
                backend.tuneAnalog(RadioBands.FM, currentFmKhz)
            }
        }
        publish()
    }

    fun pause() {
        if (!started || !tunerActive) return
        if (scanning) stopScan(restore = false)
        val wasTransientLost = pausedByTransientFocus
        stoppedByUser = true
        pausedByTransientFocus = false
        // Only mute the shared DSP channel 0 if radio actually holds active focus
        // (never mute another active source like Android Auto, Bluetooth, USB, or a transient prompt).
        if (backend.hasAudioFocus && !wasTransientLost) {
            backend.setMute(true)
        }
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
        clearScanDone()
        clearAnnouncements()
        receptionMonitor?.onUserTook()
        fallbackActive = false
        band = chosen
        store.band = chosen
        currentPsName = when (chosen) {
            RadioBands.FM -> store.fmName(currentFmKhz)
            RadioBands.AM -> store.amName(currentAmKhz)
            else -> ""
        }
        currentPi = if (chosen == RadioBands.FM) logos.piForFreq(currentFmKhz) else 0
        clearSubtitlesForTransition(chosen, targetFmKhz = if (chosen == RadioBands.FM) currentFmKhz else 0)
        backend.openBand(chosen)
        if (playing) {
            val gotFocus = backend.requestAudioFocus(chosen) || backend.hasAudioFocus
            if (gotFocus) backend.setMute(false) else playing = false
        }
        when (chosen) {
            RadioBands.DAB -> {
                val raw = currentDab ?: dabFavorites.firstOrNull() ?: dabStations.firstOrNull()
                val st = raw?.let { resolveDabStation(it) }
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
        stoppedByUser = false
        pausedByTransientFocus = false
        receptionMonitor?.onUserTook()
        fallbackActive = false
        val b = if (targetBand == RadioBands.AM) RadioBands.AM else RadioBands.FM
        val resolvedKhz = if (b == RadioBands.FM) resolveFmFavoriteKhz(khz) else khz
        val sameBandDiffFm = band == RadioBands.FM && b == RadioBands.FM && resolvedKhz != currentFmKhz
        if (band != b) {
            band = b
            store.band = b
            backend.openBand(b)
        }
        if (b == RadioBands.AM) {
            currentAmKhz = resolvedKhz
            store.amChannelKhz = resolvedKhz
        } else {
            currentFmKhz = resolvedKhz
            store.fmChannelKhz = resolvedKhz
        }
        currentPsName = if (b == RadioBands.AM) store.amName(resolvedKhz) else store.fmName(resolvedKhz)
        currentPi = if (b == RadioBands.FM) logos.piForFreq(resolvedKhz) else 0
        clearSubtitlesForTransition(
            enteringBand = b,
            targetFmKhz = if (b == RadioBands.FM) resolvedKhz else 0,
            rememberPrevFmRt = sameBandDiffFm,
        )
        val gotFocus = backend.requestAudioFocus(b) || backend.hasAudioFocus
        if (gotFocus) {
            backend.setMute(false)
            playing = true
        }
        backend.tuneAnalog(b, resolvedKhz)
        updateReceptionMonitor()
        publish()
    }

    fun tuneDab(station: DabStation) {
        if (!started || !tunerActive || !backend.hasDabModule) return
        stopScan(restore = false)
        stoppedByUser = false
        pausedByTransientFocus = false
        receptionMonitor?.onUserTook()
        fallbackActive = false
        val resolved = resolveDabStation(station)
        val diffDabSid = band == RadioBands.DAB && currentDab?.serviceId != resolved.serviceId
        if (band != RadioBands.DAB) {
            band = RadioBands.DAB
            store.band = RadioBands.DAB
            backend.openBand(RadioBands.DAB)
        }
        currentDab = resolved
        store.setCurrentDab(resolved)
        clearSubtitlesForTransition(RadioBands.DAB, rememberPrevDabDls = diffDabSid)
        receptionMonitor?.onTuned()
        val gotFocus = backend.requestAudioFocus(RadioBands.DAB) || backend.hasAudioFocus
        if (gotFocus) {
            backend.setMute(false)
            playing = true
        }
        backend.tuneDab(resolved)
        appContext?.let { logos.requestDabLogo(resolved.serviceId, resolved.serviceName, FmCountry.resolved(it)) }
        updateReceptionMonitor()
        publish()
    }

    /**
     * Resolves a DAB+ favorite or remembered station onto the locally received multiplex:
     * 1) exact `(serviceId, ensembleId, frequencyIndex)` match in `dabStations`,
     * 2) same `serviceId` on a local multiplex,
     * 3) alternate `serviceId` remembered in `rd_fav_dab_<sid>` (multi-city DAB+ follow),
     * 4) normalized station name match in `dabStations` (records alternate `serviceId` for future trips).
     */
    internal fun resolveDabStation(target: DabStation): DabStation {
        if (dabStations.isEmpty()) return target
        dabStations.firstOrNull {
            it.serviceId == target.serviceId &&
                (target.ensembleId == 0 || it.ensembleId == target.ensembleId) &&
                (target.frequencyIndex == 0 || it.frequencyIndex == target.frequencyIndex)
        }?.let { return it }
        dabStations.firstOrNull { it.serviceId == target.serviceId }?.let { return it }
        val altCodes = store.dabFavCodes(target.serviceId)
        if (altCodes.isNotEmpty()) {
            dabStations.firstOrNull { it.serviceId in altCodes }?.let { return it }
        }
        val wantName = Names.pretty(target.serviceName).trim()
        if (wantName.isNotEmpty()) {
            dabStations.firstOrNull {
                Names.pretty(it.serviceName).trim().equals(wantName, ignoreCase = true)
            }?.let { match ->
                if (target.serviceId > 0L && match.serviceId > 0L && match.serviceId != target.serviceId) {
                    store.rememberDabFavCode(target.serviceId, match.serviceId)
                }
                return match
            }
        }
        return target
    }

    /** Resolves an out-of-area FM favorite via its remembered RDS PI (`rd_fav_pi_<khz>`) when another local frequency broadcasts the same PI. */
    private fun resolveFmFavoriteKhz(khz: Int): Int {
        if (fmStations.isEmpty() || fmStations.any { it.channelNumber == khz }) return khz
        if (fmFavorites.none { it.channelNumber == khz }) return khz
        val favPi = store.fmFavPi(khz).takeIf { it > 0 } ?: logos.piForFreq(khz)
        if (favPi > 0) {
            val local = fmStations.firstOrNull { st ->
                val p = if (st.piCode > 0) st.piCode else logos.piForFreq(st.channelNumber)
                p == favPi
            }
            if (local != null) {
                store.setFmFavAt(khz, local.channelNumber)
                return local.channelNumber
            }
        }
        return khz
    }

    fun nextStation() = cycleStation(forward = true)
    fun previousStation() = cycleStation(forward = false)

    private fun cycleStation(forward: Boolean) {
        if (!started || !tunerActive) return
        val favOnly = store.favOnly
        when (band) {
            RadioBands.DAB -> {
                val list = if (favOnly && dabFavorites.isNotEmpty()) dabFavorites else dabStations
                if (list.isEmpty()) { seek(forward); return }
                val idx = list.indexOfFirst { dabMatches(it, currentDab) }
                    .takeIf { it >= 0 }
                    ?: list.indexOfFirst { it.serviceId == currentDab?.serviceId }
                val next = if (idx < 0) 0 else (idx + (if (forward) 1 else -1) + list.size) % list.size
                tuneDab(list[next])
            }
            RadioBands.AM -> {
                val list = if (favOnly && amFavorites.isNotEmpty()) amFavorites else amStations
                if (list.isEmpty()) { seek(forward); return }
                val idx = list.indexOfFirst { it.channelNumber == currentAmKhz }
                val next = if (idx < 0) 0 else (idx + (if (forward) 1 else -1) + list.size) % list.size
                tuneAnalog(RadioBands.AM, list[next].channelNumber)
            }
            else -> {
                val list = if (favOnly && fmFavorites.isNotEmpty()) fmFavorites else fmStations
                if (list.isEmpty()) { seek(forward); return }
                val idx = list.indexOfFirst { it.channelNumber == currentFmKhz }
                val next = if (idx < 0) 0 else (idx + (if (forward) 1 else -1) + list.size) % list.size
                tuneAnalog(RadioBands.FM, list[next].channelNumber)
            }
        }
    }

    fun step(forward: Boolean) {
        if (!started || !tunerActive) return
        when (band) {
            RadioBands.DAB -> {
                clearSubtitlesForTransition(RadioBands.DAB, rememberPrevDabDls = true)
                backend.stepDab(forward)
                publish()
            }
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
        if (band == RadioBands.DAB) {
            clearSubtitlesForTransition(RadioBands.DAB, rememberPrevDabDls = true)
            backend.stepDab(forward)
        } else {
            clearSubtitlesForTransition(band, targetFmKhz = 0, rememberPrevFmRt = (band == RadioBands.FM))
            backend.seekAnalog(forward)
        }
        publish()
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
            if (targetBand == RadioBands.FM) {
                val pi = if (khz == currentFmKhz && currentPi > 0) currentPi else logos.piForFreq(khz)
                if (pi > 0) store.setFmFavPi(khz, pi)
            }
        }
        reloadLists()
        publish()
        return !exists
    }

    fun toggleDabFavorite(station: DabStation): Boolean {
        if (!started || station.serviceId <= 0L) return false
        val exists = dabFavorites.any { dabMatches(it, station) }
        if (exists) {
            store.removeDabFavorite(station.serviceId, station.ensembleId)
        } else {
            store.addDabFavorite(station)
        }
        reloadLists()
        publish()
        return !exists
    }

    internal fun dabOrderKey(st: DabStation): Long =
        if (st.ensembleId > 0) ((st.serviceId shl 16) xor (st.ensembleId.toLong() and 0xFFFFL)) else st.serviceId

    private fun dabMatches(a: DabStation, b: DabStation?): Boolean =
        b != null && a.serviceId == b.serviceId &&
            (a.ensembleId == 0 || b.ensembleId == 0 || a.ensembleId == b.ensembleId)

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
        clearScanDone()
        clearSubtitlesForTransition(band)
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
                    publish()
                }
            }
            RadioBands.AM -> {
                scanning = true
                scanBeforeKhz = currentAmKhz
                amScanStartedAtMs = SystemClock.elapsedRealtime()
                scanFoundMap.clear()
                backend.scanAnalog(true)
                scheduleScanTimeout(if (backend.isDsp) DSP_SCAN_TIMEOUT_MS else AM_SCAN_TIMEOUT_MS) { finishAmScan() }
                publish()
            }
            else -> {
                val now = SystemClock.elapsedRealtime()
                scanning = true
                scanBeforeKhz = currentFmKhz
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
                    currentFmKhz = RadioBands.FM_MIN_KHZ
                    currentPsName = ""
                    currentPi = 0
                    backend.tuneAnalog(RadioBands.FM, RadioBands.FM_MIN_KHZ)
                    scheduleFmScanPoll()
                }
                publish()
            }
        }
    }

    fun stopScan(restore: Boolean = true) {
        if (!scanning) return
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
                currentAmKhz = scanBeforeKhz
                store.amChannelKhz = scanBeforeKhz
                currentPsName = store.amName(scanBeforeKhz)
                currentPi = 0
            } else {
                currentFmKhz = scanBeforeKhz
                store.fmChannelKhz = scanBeforeKhz
                currentPsName = store.fmName(scanBeforeKhz)
                currentPi = logos.piForFreq(scanBeforeKhz)
            }
            clearSubtitlesForTransition(band, targetFmKhz = if (band == RadioBands.FM) scanBeforeKhz else 0)
            backend.tuneAnalog(band, scanBeforeKhz)
        }
        publish()
    }

    private fun stopDabScanPoll() {
        dabScanPollTask?.let { main.removeCallbacks(it) }
        dabScanPollTask = null
    }

    private fun scheduleDabScanPoll() {
        stopDabScanPoll()
        val r = object : Runnable {
            override fun run() {
                if (!scanning || band != RadioBands.DAB) return
                val now = SystemClock.elapsedRealtime()
                val elapsed = now - dabScanStartedAtMs
                if (elapsed >= DAB_SCAN_MAX_MS) {
                    finishDabScan()
                    return
                }
                backend.queryDabStationList()
                val count = dabStations.size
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
                if (scanning && band == RadioBands.DAB) {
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
        publish()
    }

    private fun clearScanDone() {
        main.removeCallbacks(clearScanDoneTask)
        scanDoneCount = -1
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
                if (!scanning || band != RadioBands.FM) return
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
                        scanSeekStartKhz = currentFmKhz
                        scanLastMoveAtMs = now
                        backend.seekAnalog(true)
                    }
                    if (scanning && band == RadioBands.FM) main.postDelayed(this, FM_SCAN_POLL_MS)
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
                        if (currentFmKhz >= RadioBands.FM_MAX_KHZ) {
                            finishFmScan()
                            return
                        }
                        scanWaitingSeek = true
                        scanSeekIssuedAtMs = now
                        scanSeekStartKhz = currentFmKhz
                        backend.seekAnalog(true)
                    }
                }
                if (scanning && band == RadioBands.FM) {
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
        backend.cancelAnalog()
        val foundCount = scanFoundMap.size
        // Preserve existing pre-scanned FM list if scan found 0 stations (e.g. underground garage).
        if (foundCount > 0) {
            val merged = LinkedHashMap<Int, RadioStation>()
            for (fav in fmFavorites) merged[fav.channelNumber] = fav
            for ((k, v) in scanFoundMap) merged[k] = v
            store.replacePreScanned(RadioBands.FM, merged.values.sortedBy { it.channelNumber })
            reloadLists()
        }
        if (scanBeforeKhz > 0) {
            currentFmKhz = scanBeforeKhz
            store.fmChannelKhz = scanBeforeKhz
            currentPsName = store.fmName(scanBeforeKhz)
            currentPi = logos.piForFreq(scanBeforeKhz)
            clearSubtitlesForTransition(RadioBands.FM, targetFmKhz = scanBeforeKhz)
            backend.tuneAnalog(RadioBands.FM, scanBeforeKhz)
        }
        showScanDone(foundCount)
    }

    private fun finishAmScan() {
        if (!scanning) return
        scanning = false
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        backend.cancelAnalog()
        val foundCount = scanFoundMap.size
        if (foundCount > 0) {
            val merged = LinkedHashMap<Int, RadioStation>()
            for (fav in amFavorites) merged[fav.channelNumber] = fav
            for ((k, v) in scanFoundMap) merged[k] = v
            store.replacePreScanned(RadioBands.AM, merged.values.sortedBy { it.channelNumber })
            reloadLists()
        }
        if (scanBeforeKhz > 0) {
            currentAmKhz = scanBeforeKhz
            store.amChannelKhz = scanBeforeKhz
            currentPsName = store.amName(scanBeforeKhz)
            currentPi = 0
            clearSubtitlesForTransition(RadioBands.AM)
            backend.tuneAnalog(RadioBands.AM, scanBeforeKhz)
        }
        showScanDone(foundCount)
    }

    private fun finishDabScan() {
        if (!scanning) return
        scanning = false
        stopDabScanPoll()
        scanTimeout?.let { main.removeCallbacks(it) }
        scanTimeout = null
        backend.scanDab(false)
        showScanDone(dabStations.size)
    }

    // ── Settings ────────────────────────────────────────────────────────────

    fun setRdsFlag(flag: Int, enabled: Boolean) {
        if (!started) return
        val cur = store.rdsConfig
        val next = if (enabled) cur or flag else cur and flag.inv()
        store.rdsConfig = next
        if (tunerActive) {
            backend.setRdsConfig(next)
            if (flag == RdsFlags.SERVICE_FOLLOW && backend.hasDabModule) backend.setDabServiceFollow(enabled)
        }
        publish()
    }

    fun setDabFallbackOn(on: Boolean) {
        val ctx = appContext ?: return
        DabFallback.setOn(ctx, on)
        if (!on) {
            receptionMonitor?.onUserTook()
            fallbackActive = false
            fallbackSavedDab = null
            fallbackSavedFmKhz = 0
        }
        updateReceptionMonitor()
        publish()
    }

    fun setDabAnnouncementFlag(flag: Int, enabled: Boolean) {
        if (!started) return
        val cur = store.dabAnnouncements
        val next = if (enabled) cur or flag else cur and flag.inv()
        store.dabAnnouncements = next
        if (tunerActive && backend.hasDabModule) backend.setDabAnnouncements(next)
        publish()
    }

    fun stopDabAnnouncement() = cancelAnnouncement()

    /** Dismisses an active DAB+ announcement or FM TA interruption and re-tunes the current station. */
    fun cancelAnnouncement() {
        if (!started || !tunerActive) return
        val wasDab = dabAnnouncementActive
        val wasTa = fmTaActive
        clearAnnouncements()
        if (wasDab && band == RadioBands.DAB && backend.hasDabModule) {
            backend.stopDabAnnouncement()
            currentDab?.let { backend.tuneDab(it) }
        }
        if (wasTa && band == RadioBands.FM) {
            backend.cancelAnalog()
            backend.tuneAnalog(RadioBands.FM, currentFmKhz)
        }
        publish()
    }

    private fun clearAnnouncements() {
        dabAnnouncementActive = false
        dabAnnouncementLabel = ""
        fmTaActive = false
        fmTaLabel = ""
        announcementActive = false
        announcementLabel = ""
    }

    fun fmLogoCacheStats(): Pair<Int, Long> = if (::logos.isInitialized) logos.cacheStats() else 0 to 0L
    fun clearFmLogoCache() { if (::logos.isInitialized) logos.clearCache() }

    private fun lookupDabSpiLogoAsync(serviceId: Long): Bitmap? {
        if (serviceId <= 0L) return null
        dabLogosMem.get(serviceId)?.let { if (!it.isRecycled) return it }
        if (serviceId in dabLogosNegative) return null
        if (dabLogosLoading.add(serviceId)) {
            logoIo.execute {
                try {
                    val bytes = store.getDabLogo(serviceId)
                    val bmp = bytes?.takeIf { it.isNotEmpty() }?.let {
                        BitmapFactory.decodeByteArray(it, 0, it.size)
                    }
                    if (bmp != null) {
                        dabLogosMem.put(serviceId, bmp)
                        main.post { dabArtRev++; publish() }
                    } else {
                        dabLogosNegative.add(serviceId)
                    }
                } catch (_: Throwable) {
                    dabLogosNegative.add(serviceId)
                } finally {
                    dabLogosLoading.remove(serviceId)
                }
            }
        }
        return null
    }

    /** Returns tile artwork (Bitmap + isLogo flag) without blocking the UI thread on disk/SQLite/network I/O. */
    fun tileLogo(targetBand: Int, khz: Int, serviceId: Long, name: String): Pair<Bitmap, Boolean>? {
        if (!started) return null
        return if (targetBand == RadioBands.DAB) {
            val slide = dabSlides.get(serviceId)?.first?.takeUnless { it.isRecycled }
            val fmLogo = logos.forDab(serviceId, name)
            val spi = lookupDabSpiLogoAsync(serviceId)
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
        if (band != this.band) return // Ignore callbacks from inactive bands (e.g. FM RDS leaks on DAB+/AM)
        if (band == RadioBands.AM) {
            if (frequencyKhz !in RadioBands.AM_MIN_KHZ..RadioBands.AM_MAX_KHZ) return
            if (frequencyKhz != currentAmKhz) {
                currentAmKhz = frequencyKhz
                currentPsName = store.amName(frequencyKhz)
                currentPi = 0
            }
            if (!scanning) {
                if (isTuned) store.amChannelKhz = frequencyKhz
            } else if (isTuned) {
                val pastInitial = backend.isMock || frequencyKhz != scanBeforeKhz ||
                    (SystemClock.elapsedRealtime() - amScanStartedAtMs >= AM_SCAN_INITIAL_GUARD_MS)
                if (pastInitial) {
                    val st = RadioStation(frequencyKhz, 0, RadioBands.AM, store.amName(frequencyKhz))
                    scanFoundMap[frequencyKhz] = st
                    store.upsertPreScanned(st)
                    reloadLists()
                }
            }
        } else {
            val khz = CarRadioTunerBackend.normalizeFmKhz(frequencyKhz)
            if (scanning) {
                if (backend.isDsp) {
                    if (khz in 64_000..RadioBands.FM_MAX_KHZ) {
                        currentFmKhz = khz
                        if (khz > scanHighestKhz) scanHighestKhz = khz
                        val decoded = Rds.decode(psName).orEmpty().trim()
                        if (decoded.isNotEmpty()) {
                            currentPsName = decoded
                            store.setFmName(khz, decoded)
                        }
                        if (piCode > 0) {
                            currentPi = piCode
                            logos.rememberPi(khz, piCode)
                        }
                        if (isTuned) {
                            val prev = scanFoundMap[khz]
                            val mergedPs = decoded.ifBlank { prev?.programService.orEmpty().ifBlank { store.fmName(khz) } }
                            val mergedPi = if (piCode > 0) piCode else (prev?.piCode ?: 0)
                            scanFoundMap[khz] = RadioStation(khz, 0, RadioBands.FM, mergedPs, piCode = mergedPi)
                        }
                        publish()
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
                if (khz != currentFmKhz) {
                    currentPsName = ""
                    currentPi = logos.piForFreq(khz)
                }
                currentFmKhz = khz
                val decoded = Rds.decode(psName).orEmpty().trim()
                if (decoded.isNotEmpty()) {
                    currentPsName = decoded
                    store.setFmName(khz, decoded)
                    if (decoded.length >= 2) scanFreshPsForCurFreq = true
                }
                if (piCode > 0) {
                    currentPi = piCode
                    logos.rememberPi(khz, piCode)
                    appContext?.let { logos.requestLogo(piCode, FmCountry.resolved(it)) }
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
                    val mergedPs = decoded.ifBlank { currentPsName.ifBlank { prev?.programService.orEmpty().ifBlank { store.fmName(khz) } } }
                    val mergedPi = if (currentPi > 0) currentPi else (prev?.piCode ?: 0)
                    val st = RadioStation(khz, 0, RadioBands.FM, mergedPs, piCode = mergedPi)
                    scanFoundMap[khz] = st
                    store.upsertPreScanned(st)
                    reloadLists()
                }
                publish()
                return
            }
            if (!backend.isMock && pendingFmFreqKhz > 0 && khz != pendingFmFreqKhz) {
                if (SystemClock.elapsedRealtime() - fmTuneAtMs < PENDING_FREQ_GUARD_MS) {
                    Log.i(TAG, "Ignoring stale FM program info $khz kHz while tuning to $pendingFmFreqKhz kHz")
                    return
                }
                pendingFmFreqKhz = 0
            }
            if (khz == pendingFmFreqKhz) pendingFmFreqKhz = 0
            if (khz != currentFmKhz) {
                clearSubtitlesForTransition(RadioBands.FM, targetFmKhz = 0, rememberPrevFmRt = true)
                currentPsName = store.fmName(khz)
                currentPi = logos.piForFreq(khz)
            }
            currentFmKhz = khz
            store.fmChannelKhz = khz
            val decoded = Rds.decode(psName).orEmpty().trim()
            if (decoded.isNotEmpty()) {
                currentPsName = decoded
                store.setFmName(khz, decoded)
            }
            if (piCode > 0) {
                currentPi = piCode
                logos.rememberPi(khz, piCode)
                appContext?.let { logos.requestLogo(piCode, FmCountry.resolved(it)) }
            }
        }
        publish()
    }

    override fun onRdsMainInfo(frequencyKhz: Int, psName: String, piCode: Int) {
        if (band != RadioBands.FM) return // Never leak FM RDS echoes into DAB+ / AM
        val khz = CarRadioTunerBackend.normalizeFmKhz(frequencyKhz)
        if (khz > 0 && khz != currentFmKhz) return
        val decoded = Rds.decode(psName).orEmpty().trim()
        if (scanning) {
            if (decoded.isNotEmpty()) {
                currentPsName = decoded
                if (currentFmKhz > 0) store.setFmName(currentFmKhz, decoded)
                if (decoded.length >= 2) scanFreshPsForCurFreq = true
            }
            if (piCode > 0) {
                currentPi = piCode
                if (currentFmKhz > 0) logos.rememberPi(currentFmKhz, piCode)
                appContext?.let { logos.requestLogo(piCode, FmCountry.resolved(it)) }
            }
            val fakeEmptyMin = currentFmKhz == RadioBands.FM_MIN_KHZ && decoded.isEmpty() && piCode == 0 && scanFoundMap.isEmpty()
            if (currentFmKhz > 0 && !fakeEmptyMin && (scanFoundMap.containsKey(currentFmKhz) || !scanInitialTune || decoded.length >= 2 || piCode > 0)) {
                if (scanInitialTune && (decoded.length >= 2 || piCode > 0)) scanInitialTune = false
                val prev = scanFoundMap[currentFmKhz]
                val mergedPs = decoded.ifBlank { currentPsName.ifBlank { prev?.programService.orEmpty().ifBlank { store.fmName(currentFmKhz) } } }
                val mergedPi = if (currentPi > 0) currentPi else (prev?.piCode ?: 0)
                val st = RadioStation(currentFmKhz, 0, RadioBands.FM, mergedPs, piCode = mergedPi)
                scanFoundMap[currentFmKhz] = st
                store.upsertPreScanned(st)
                reloadLists()
            }
            publish()
            return
        }
        if (khz == currentFmKhz) {
            if (decoded.isNotEmpty() || piCode > 0) fmRdsConfirmedForFreq = true
            if (pendingFmFreqKhz == khz) pendingFmFreqKhz = 0
        }
        if (decoded.isNotEmpty()) {
            currentPsName = decoded
            if (khz > 0) {
                store.setFmName(khz, decoded)
                reloadLists()
            }
        }
        if (piCode > 0) {
            currentPi = piCode
            if (khz > 0) logos.rememberPi(khz, piCode)
            appContext?.let { logos.requestLogo(piCode, FmCountry.resolved(it)) }
        }
        publish()
    }

    override fun onRdsText(text: String) {
        if (band != RadioBands.FM || scanning) return // Strictly FM-only (never leak into DAB+ or AM)
        val decoded = Rds.decode(text).orEmpty().trim()
        val norm = normalizeSubtitle(decoded)
        val now = SystemClock.elapsedRealtime()
        if (!backend.isMock) {
            val sinceTune = now - fmTuneAtMs
            if (pendingFmFreqKhz > 0 && pendingFmFreqKhz == currentFmKhz && sinceTune < PENDING_FREQ_GUARD_MS) {
                Log.i(TAG, "Dropping pre-lock FM RT while tuning to $pendingFmFreqKhz kHz")
                return
            }
            if (decoded.isNotEmpty() && sinceTune < FM_RT_SETTLE_MS) {
                Log.i(TAG, "Dropping early FM RT (${sinceTune}ms after tune)")
                return
            }
        }
        // Filter stale DAB+ DLS echoed back onto FM by the SAIC HAL; only allow an identical string
        // on FM once the tuned FM station is confirmed to be the same broadcaster past the grace window.
        if (norm.isNotEmpty() && norm == lastNonEmptyDabDlsNorm) {
            val samePi = currentPi > 0 && lastDabServiceId > 0L &&
                (currentPi and 0xFFFF) == (lastDabServiceId and 0xFFFFL).toInt()
            val curBrand = FmLogoBrands.brand(currentPsName.ifBlank { store.fmName(currentFmKhz) })
            val sameBrand = lastDabBrand.isNotEmpty() && curBrand.isNotEmpty() && curBrand == lastDabBrand
            val sameStationConfirmed = (samePi || sameBrand) && fmRdsConfirmedForFreq &&
                (now - fmTuneAtMs >= STALE_RT_GRACE_MS)
            if (!sameStationConfirmed) {
                Log.i(TAG, "Dropping stale DAB+ DLS echoed on FM")
                return
            }
        }
        // Filter stale RT from the previously tuned FM station immediately after changing frequency
        if (norm.isNotEmpty() && norm == prevFmRtNorm && (!fmRdsConfirmedForFreq || now - fmTuneAtMs < STALE_RT_GRACE_MS)) {
            Log.i(TAG, "Dropping stale previous-station FM RT")
            return
        }
        if (norm.isNotEmpty()) {
            lastNonEmptyDabDlsNorm = ""
            prevFmRtNorm = ""
        }
        if (decoded == currentFmRadioText) return
        currentFmRadioText = decoded
        publish()
    }

    override fun onDabDlsText(text: String) {
        val decoded = Rds.decode(text).orEmpty().trim()
        val norm = normalizeSubtitle(decoded)
        // Always remember last non-empty DAB+ DLS (even if callback arrives late on FM) to filter HAL echoes
        if (norm.isNotEmpty()) {
            lastNonEmptyDabDlsNorm = norm
            currentDab?.let { d ->
                if (d.serviceId > 0L) lastDabServiceId = d.serviceId
                val b = FmLogoBrands.brand(d.serviceName)
                if (b.isNotEmpty()) lastDabBrand = b
            }
        }
        if (band != RadioBands.DAB || scanning) return
        val now = SystemClock.elapsedRealtime()
        if (norm.isNotEmpty() && norm == prevDabDlsNorm && (!dabConfirmedForSid || now - dabTuneAtMs < STALE_RT_GRACE_MS)) {
            Log.i(TAG, "Dropping stale previous-station DAB+ DLS")
            return
        }
        if (norm.isNotEmpty()) prevDabDlsNorm = ""
        if (decoded == currentDabDls) return
        currentDabDls = decoded
        publish()
    }

    override fun onSignalInfo(signalLogLine: String) {
        // Signal quality bars are driven by DabReceptionMonitor (`radio_hw_resp` frame 0x0c).
    }

    override fun onDabMainInfo(frequencyKhz: Int, serviceId: Long, ensembleId: Int, pty: Int) {
        if (band != RadioBands.DAB) return
        val prevSid = currentDab?.serviceId ?: 0L
        if (serviceId > 0L && prevSid > 0L && serviceId != prevSid) {
            clearSubtitlesForTransition(RadioBands.DAB, rememberPrevDabDls = true)
        }
        dabConfirmedForSid = true
        val match = dabStations.firstOrNull { it.serviceId == serviceId && (ensembleId == 0 || it.ensembleId == ensembleId) }
            ?: dabFavorites.firstOrNull { it.serviceId == serviceId && (ensembleId == 0 || it.ensembleId == ensembleId) }
            ?: currentDab?.takeIf { it.serviceId == serviceId && (ensembleId == 0 || it.ensembleId == ensembleId) }
            ?: dabStations.firstOrNull { it.serviceId == serviceId }
            ?: dabFavorites.firstOrNull { it.serviceId == serviceId }
            ?: currentDab?.takeIf { it.serviceId == serviceId }
            ?: DabStation(pty = pty, serviceId = serviceId, ensembleId = ensembleId, frequencyChannel = frequencyKhz)
        currentDab = match
        store.setCurrentDab(match)
        receptionMonitor?.onTuned()
        appContext?.let {
            logos.requestDabLogo(serviceId, match.serviceName, FmCountry.resolved(it))
        }
        publish()
    }

    override fun onAnalogScanList(band: Int, stations: List<RadioStation>) {
        if (!scanning || band != this.band || band == RadioBands.DAB) return
        scanFoundMap.clear()
        for (st in stations) {
            val decoded = Rds.decode(st.programService).orEmpty().trim()
            val name = decoded.ifBlank {
                if (band == RadioBands.AM) store.amName(st.channelNumber) else store.fmName(st.channelNumber)
            }
            if (band == RadioBands.FM && decoded.isNotEmpty()) store.setFmName(st.channelNumber, decoded)
            if (band == RadioBands.FM && st.piCode > 0) {
                logos.rememberPi(st.channelNumber, st.piCode)
                appContext?.let { logos.requestLogo(st.piCode, FmCountry.resolved(it)) }
            }
            scanFoundMap[st.channelNumber] = st.copy(programService = name)
        }
        if (band == RadioBands.AM) finishAmScan() else finishFmScan()
    }

    override fun onTunerReopened() {
        if (!started || !tunerActive) return
        if (!backend.hasDabModule && band == RadioBands.DAB) {
            band = RadioBands.FM
            store.band = RadioBands.FM
            currentPsName = store.fmName(currentFmKhz)
            currentPi = logos.piForFreq(currentFmKhz)
        }
        clearSubtitlesForTransition(band, targetFmKhz = if (band == RadioBands.FM) currentFmKhz else 0)
        backend.setRdsConfig(store.rdsConfig)
        if (backend.hasDabModule) {
            backend.setDabAnnouncements(store.dabAnnouncements)
            backend.setDabServiceFollow((store.rdsConfig and RdsFlags.SERVICE_FOLLOW) != 0)
        }
        backend.openBand(band)
        if (backend.hasDabModule) backend.queryDabStationList()
        if (playing) {
            val gotFocus = backend.hasAudioFocus || backend.requestAudioFocus(band)
            if (gotFocus) {
                backend.setMute(false)
                when (band) {
                    RadioBands.DAB -> currentDab?.let { backend.tuneDab(resolveDabStation(it)) }
                    RadioBands.AM -> backend.tuneAnalog(RadioBands.AM, currentAmKhz)
                    else -> backend.tuneAnalog(RadioBands.FM, currentFmKhz)
                }
            } else {
                playing = false
            }
        }
        publish()
    }

    override fun onDabAvailabilityChanged() {
        if (!started) return
        if (band == RadioBands.DAB && !hasDabModule()) {
            band = RadioBands.FM
            store.band = RadioBands.FM
            currentPsName = store.fmName(currentFmKhz)
            currentPi = logos.piForFreq(currentFmKhz)
            clearSubtitlesForTransition(RadioBands.FM, targetFmKhz = currentFmKhz)
            if (tunerActive) backend.openBand(RadioBands.FM)
        }
        publish()
    }

    override fun onDabStationList(stations: List<DabStation>) {
        if (stations.isEmpty()) return
        store.replaceDabStations(stations)
        reloadLists()
        val cur = currentDab
        if (cur == null) {
            currentDab = dabFavorites.firstOrNull() ?: stations.firstOrNull()
            currentDab?.let { store.setCurrentDab(it) }
        } else {
            stations.firstOrNull { it.serviceId == cur.serviceId }?.let { enriched ->
                if (enriched.serviceName.isNotBlank() && (cur.serviceName.isBlank() || cur.ensembleName.isBlank())) {
                    currentDab = enriched
                    store.setCurrentDab(enriched)
                }
            }
        }
        if (scanning && band == RadioBands.DAB) {
            dabScanListUpdates++
            if (backend.isMock) {
                finishDabScan()
                return
            }
        }
        publish()
    }

    override fun onDabLogo(buffer: ByteArray) {
        val sid = currentDab?.serviceId ?: return
        val eid = currentDab?.ensembleId ?: 0
        store.saveDabLogo(sid, eid, buffer)
        dabLogosNegative.remove(sid)
        BitmapFactory.decodeByteArray(buffer, 0, buffer.size)?.let {
            dabLogosMem.put(sid, it)
            dabArtRev++
        }
        if (band == RadioBands.DAB) publish()
    }

    override fun onDabSlideshow(bitmap: Bitmap) {
        val sid = currentDab?.serviceId ?: return
        dabSlides.put(sid, bitmap to SystemClock.elapsedRealtime())
        dabArtRev++
        if (band == RadioBands.DAB) publish()
    }

    override fun onDabAnnouncement(active: Boolean, label: String) {
        dabAnnouncementActive = active
        dabAnnouncementLabel = label.trim()
        syncAnnouncementState()
        publish()
    }

    override fun onRdsTaInfo(frequencyKhz: Int, psName: String, active: Boolean) {
        if (band != RadioBands.FM) return
        fmTaActive = active
        val decoded = Rds.decode(psName).orEmpty().trim()
        fmTaLabel = if (active) {
            decoded.ifBlank { if (frequencyKhz > 0) "${Names.frequency(frequencyKhz, false)} MHz" else "TA" }
        } else ""
        syncAnnouncementState()
        publish()
    }

    private fun syncAnnouncementState() {
        announcementActive = dabAnnouncementActive || fmTaActive
        announcementLabel = when {
            dabAnnouncementActive -> dabAnnouncementLabel
            fmTaActive -> fmTaLabel
            else -> ""
        }
    }

    override fun onAudioFocusChanged(focusChange: Int, hadFocus: Boolean) {
        val ctx = appContext ?: return
        if (Focus.skip(ctx, focusChange, hadFocus, stoppedByUser)) return
        when (focusChange) {
            android.media.AudioManager.AUDIOFOCUS_LOSS -> {
                if (scanning) stopScan(restore = false)
                backend.setFocusState(held = false, transientLost = false)
                playing = false
                pausedByTransientFocus = false
                // Stock SWI69 RadioStationManager.closeRadio() unmutes shared DSP channel 0
                // before abandoning focus so Android Auto / BT / USB media is never silenced.
                backend.setMute(false)
                backend.abandonAudioFocus()
            }
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                backend.setFocusState(held = hadFocus, transientLost = true)
                if (playing) {
                    pausedByTransientFocus = true
                    playing = false
                }
                // Unconditionally unmute shared DSP channel 0 on transient focus loss (stock
                // RadioService / SWI68 AudioController parity) so voice assistants/calls on bus 0
                // are never silenced even if radio was previously paused.
                backend.setMute(false)
            }
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // Voice guidance mixes on a separate DSP bus; keep current radio play/mute state.
            }
            android.media.AudioManager.AUDIOFOCUS_GAIN -> {
                backend.setFocusState(held = true, transientLost = false)
                if (!stoppedByUser && pausedByTransientFocus) {
                    pausedByTransientFocus = false
                    playing = true
                    backend.setMute(false)
                } else if (stoppedByUser && backend.hasAudioFocus) {
                    backend.setMute(true)
                }
            }
        }
        publish()
    }

    // ── Internals ───────────────────────────────────────────────────────────

    private fun normalizeSubtitle(s: String): String =
        s.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    private fun clearSubtitlesForTransition(
        enteringBand: Int,
        targetFmKhz: Int = 0,
        rememberPrevFmRt: Boolean = false,
        rememberPrevDabDls: Boolean = false,
    ) {
        if (rememberPrevFmRt && currentFmRadioText.isNotBlank()) {
            prevFmRtNorm = normalizeSubtitle(currentFmRadioText)
        } else if (enteringBand != RadioBands.FM) {
            prevFmRtNorm = ""
        }
        if (rememberPrevDabDls && currentDabDls.isNotBlank()) {
            prevDabDlsNorm = normalizeSubtitle(currentDabDls)
        } else if (enteringBand != RadioBands.DAB) {
            prevDabDlsNorm = ""
        }
        currentDabDls = ""
        currentFmRadioText = ""
        val now = SystemClock.elapsedRealtime()
        if (enteringBand == RadioBands.FM) {
            fmTuneAtMs = now
            fmRdsConfirmedForFreq = false
            pendingFmFreqKhz = targetFmKhz
        } else {
            pendingFmFreqKhz = 0
            fmRdsConfirmedForFreq = false
        }
        if (enteringBand == RadioBands.DAB) {
            dabTuneAtMs = now
            dabConfirmedForSid = false
        } else {
            dabConfirmedForSid = false
        }
    }

    private fun reloadLists() {
        val fmFavList = store.getFavorites(RadioBands.FM).map { st ->
            val n = store.fmName(st.channelNumber)
            if (n.isNotEmpty() && n != st.programService) st.copy(programService = n) else st
        }
        val amFavList = store.getFavorites(RadioBands.AM).map { st ->
            val n = store.amName(st.channelNumber)
            if (n.isNotEmpty() && n != st.programService) st.copy(programService = n) else st
        }
        val fmFavKeys = fmFavList.map { it.channelNumber }.toSet()
        val amFavKeys = amFavList.map { it.channelNumber }.toSet()
        val fmHidden = store.hiddenChannels(RadioBands.FM)
        val amHidden = store.hiddenChannels(RadioBands.AM)

        fmStations = store.getPreScanned(RadioBands.FM)
            .filter { it.channelNumber !in fmHidden || it.channelNumber in fmFavKeys }
            .map { st ->
                val n = store.fmName(st.channelNumber)
                if (n.isNotEmpty() && n != st.programService) st.copy(programService = n) else st
            }
        amStations = store.getPreScanned(RadioBands.AM)
            .filter { it.channelNumber !in amHidden || it.channelNumber in amFavKeys }
            .map { st ->
                val n = store.amName(st.channelNumber)
                if (n.isNotEmpty() && n != st.programService) st.copy(programService = n) else st
            }
        dabStations = store.getDabStations().sortedBy { it.serviceName.lowercase(Locale.ROOT) }
        fmFavorites = applyOrder(fmFavList, store.favoriteOrder(RadioBands.FM)) { it.channelNumber.toLong() }
        amFavorites = applyOrder(amFavList, store.favoriteOrder(RadioBands.AM)) { it.channelNumber.toLong() }
        dabFavorites = applyOrder(
            store.getDabFavorites(),
            store.favoriteOrder(RadioBands.DAB),
            fallbackKeyOf = { it.serviceId },
            keyOf = { dabOrderKey(it) },
        )
    }

    private fun <T> applyOrder(
        items: List<T>,
        order: List<Long>,
        fallbackKeyOf: ((T) -> Long)? = null,
        keyOf: (T) -> Long,
    ): List<T> {
        if (order.isEmpty() || items.size <= 1) return items
        val rank = HashMap<Long, Int>(order.size)
        order.forEachIndexed { idx, k -> rank[k] = idx }
        return items.sortedBy { item ->
            rank[keyOf(item)] ?: fallbackKeyOf?.let { rank[it(item)] } ?: Int.MAX_VALUE
        }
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
            RadioBands.DAB -> dabFavorites.any { dabMatches(it, currentDab) }
            RadioBands.AM -> amFavorites.any { it.channelNumber == currentAmKhz }
            else -> fmFavorites.any { it.channelNumber == currentFmKhz }
        }
        val sig = if (band == RadioBands.DAB) Signal.now(SystemClock.elapsedRealtime()) else intArrayOf(Signal.UNKNOWN, 0)
        val artPair = currentArt()
        val scanProgress = when {
            scanning && band == RadioBands.FM ->
                (((maxOf(currentFmKhz, scanHighestKhz) - RadioBands.FM_MIN_KHZ) * 100f) /
                    (RadioBands.FM_MAX_KHZ - RadioBands.FM_MIN_KHZ)).toInt().coerceIn(0, 100)
            scanning && band == RadioBands.AM ->
                (((currentAmKhz - RadioBands.AM_MIN_KHZ) * 100f) /
                    (RadioBands.AM_MAX_KHZ - RadioBands.AM_MIN_KHZ)).toInt().coerceIn(0, 100)
            else -> 0
        }

        val activeDabDls = if (band == RadioBands.DAB) currentDabDls else ""
        val activeFmRt = if (band == RadioBands.FM) currentFmRadioText else ""
        val activeSubtitle = when (band) {
            RadioBands.DAB -> activeDabDls
            RadioBands.FM -> activeFmRt
            else -> ""
        }

        _state.value = RadioSnapshot(
            band = band,
            playing = playing,
            hasFocus = if (started) backend.hasAudioFocus else false,
            frequencyKhz = freq,
            stationName = rawName,
            displayName = display,
            radioText = activeSubtitle,
            dabDls = activeDabDls,
            fmRadioText = activeFmRt,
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
            scanDoneCount = scanDoneCount,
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
            bridgeReady = tunerActive || BuildConfig.MOCK,
            bridgeInstalling = app.mg4dash.radio.bridge.BridgeInstall.isInstalling(),
        )
        ClusterOverlay.onSnapshot(_state.value)
    }

    private fun currentArt(): Pair<Bitmap, Boolean>? {
        if (!started) return null
        return if (band == RadioBands.DAB) {
            val d = currentDab ?: return null
            val slide = dabSlides.get(d.serviceId)
            val slideBmp = slide?.first?.takeUnless { it.isRecycled }
            val recentSlide = slide?.takeIf { SystemClock.elapsedRealtime() - it.second < SLIDESHOW_MAX_AGE_MS }?.first?.takeUnless { it.isRecycled }
            val fmLogo = logos.forDab(d.serviceId, d.serviceName)
            val spi = lookupDabSpiLogoAsync(d.serviceId)
            // MG4Radio priority: 1) SLS < 5 min (COVER) -> 2) Station logo (LOGO) -> 3) Last SLS even if older -> 4) initials
            when {
                recentSlide != null -> recentSlide to false
                fmLogo != null -> fmLogo to true
                spi != null -> spi to true
                slideBmp != null -> slideBmp to false
                else -> null
            }
        } else if (band == RadioBands.FM) {
            logos.forChannel(currentFmKhz)?.let { it to true }
        } else null
    }
}
