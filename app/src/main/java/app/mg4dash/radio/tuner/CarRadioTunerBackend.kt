package app.mg4dash.radio.tuner

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.radio.DabTuner
import android.hardware.radio.ProgramList
import android.hardware.radio.ProgramSelector
import android.hardware.radio.RadioDabInfo
import android.hardware.radio.RadioManager
import android.hardware.radio.RadioMetadata
import android.hardware.radio.RadioRdsInfo
import android.hardware.radio.RadioSignal
import android.hardware.radio.RadioTuner
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.mg4dash.radio.bridge.BridgeInstall
import app.mg4dash.radio.model.DabAnnouncementFlags
import app.mg4dash.radio.model.DabStation
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RadioStation
import app.mg4dash.radio.model.RdsFlags
import app.mg4dash.system.Log
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Hardware BroadcastRadio backend for MG4 head units (both A9 and _P families).
 * Only instantiated when `!BuildConfig.MOCK`, so `emulator` never loads `android.hardware.radio.*`.
 */
class CarRadioTunerBackend(private val context: Context) : RadioTunerBackend, AudioManager.OnAudioFocusChangeListener {
    private val appContext = context.applicationContext ?: context
    private val main = Handler(Looper.getMainLooper())
    private var listener: RadioTunerBackend.Listener? = null

    private var radioManager: RadioManager? = null
    private var modules: List<RadioManager.ModuleProperties> = emptyList()
    private var fmDesc: RadioManager.FmBandDescriptor? = null
    private var amDesc: RadioManager.AmBandDescriptor? = null
    private var fmConfig: RadioManager.FmBandConfig? = null
    private var amConfig: RadioManager.AmBandConfig? = null

    @Volatile private var radioTuner: RadioTuner? = null
    @Volatile private var dabTuner: DabTuner? = null
    @Volatile private var activeBand: Int = RadioBands.DAB
    @Volatile private var dabLeftAtMs: Long = 0L
    @Volatile private var muted: Boolean = false
    @Volatile private var focusHeld: Boolean = false
    @Volatile private var focusTransientLost: Boolean = false
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    @Volatile private var dspTuner: Boolean = false
    @Volatile private var dabAvailable: Boolean = true
    @Volatile private var dabExpected: Boolean = false
    @Volatile private var fmUses10Khz: Boolean = false
    private var dspProgramList: ProgramList? = null
    private var dspScanGen = 0
    private var dabOpenRetries = 0
    private var dabReopenBackoffMs = 500L
    private var dabRetryScheduled = false

    override val isMock: Boolean = false
    override val isDsp: Boolean get() = dspTuner
    override val hasDabModule: Boolean get() = !dspTuner && dabAvailable
    override val isMuted: Boolean
        get() = try { radioTuner?.mute ?: muted } catch (_: Throwable) { muted }
    override val hasAudioFocus: Boolean get() = focusHeld && !focusTransientLost

    private val tunerCallback = object : RadioTuner.Callback() {
        override fun onError(status: Int) {
            Log.w(TAG, "RadioTuner onError=$status")
            listener?.onError(status)
            if (status == 0 || status == 1) scheduleReopen()
        }

        override fun onProgramInfoChanged(info: RadioManager.ProgramInfo?) {
            if (info == null || activeBand == RadioBands.DAB) return
            val rawChannel = try {
                val ch = info.channel
                if (ch > 0) ch else info.selector?.primaryId?.value?.toInt() ?: 0
            } catch (_: Throwable) { info.channel }
            val band = classifyAnalogBand(rawChannel, activeBand, try { info.selector?.programType } catch (_: Throwable) { null })
            if (band != activeBand) return
            val khz = if (band == RadioBands.FM) normalizeFmKhz(rawChannel) else rawChannel
            val ps = try {
                info.metadata?.getString(RadioMetadata.METADATA_KEY_RDS_PS)?.substringBefore('\u0000').orEmpty().trim()
            } catch (_: Throwable) { "" }
            val pi = extractPiCode(info)
            listener?.onProgramChanged(band, khz, ps, pi, info.isTuned)
        }

        override fun onRdsMainInfoChanged(mainInfo: RadioRdsInfo.MainInfo?) {
            if (mainInfo == null || activeBand != RadioBands.FM) return
            val khz = normalizeFmKhz(mainInfo.frequency)
            val ps = cleanChars(mainInfo.psName)
            val pi = try { mainInfo.piCode } catch (_: Throwable) { 0 }
            listener?.onRdsMainInfo(khz, ps, pi)
        }

        override fun onRdsRTTextChanged(rtText: String?) {
            if (activeBand != RadioBands.FM) return
            listener?.onRdsText(rtText?.substringBefore('\u0000').orEmpty())
        }

        override fun onRdsTAInfoChanged(taInfo: RadioRdsInfo.TAInfo?) {
            if (taInfo == null) return
            val ps = cleanChars(taInfo.psName)
            listener?.onRdsTaInfo(normalizeFmKhz(taInfo.frequency), ps, taInfo.taAssertStatus)
        }

        override fun onSignalInfoChanged(signal: RadioSignal?) {
            if (signal != null) listener?.onSignalInfo(signal.toString())
        }

        override fun onTuneFailed(result: Int, selector: ProgramSelector?) {
            Log.w(TAG, "onTuneFailed result=$result")
            listener?.onTuneFailed(result)
        }
    }

    private val dabCallback = object : DabTuner.Callback() {
        override fun onDabMainInfoChanged(mainInfo: RadioDabInfo.MainInfo?) {
            if (mainInfo == null || activeBand != RadioBands.DAB) return
            listener?.onDabMainInfo(mainInfo.frequency, mainInfo.serviceId, mainInfo.ensembleId, mainInfo.pty)
        }

        override fun onDabStationListInfoChanged(stationListInfo: RadioDabInfo.StationListInfo?) {
            if (stationListInfo == null) return
            val arr = try { stationListInfo.stationListInfo } catch (_: Throwable) { null } ?: return
            val out = ArrayList<DabStation>(arr.size)
            for (s in arr) {
                if (s == null) continue
                out.add(
                    DabStation(
                        pty = s.pty,
                        serviceName = cleanChars(s.serviceName),
                        serviceId = s.serviceId,
                        ensembleName = cleanChars(s.ensembleName),
                        ensembleId = s.ensembleId,
                        frequencyIndex = s.frequencyIndex,
                        type = 0,
                        frequencyChannel = 0,
                    )
                )
            }
            listener?.onDabStationList(out)
        }

        override fun onDabServiceLogoChanged(serviceLogoInfo: RadioDabInfo.ServiceLogoInfo?) {
            val buf = serviceLogoInfo?.buffer ?: return
            if (buf.isNotEmpty()) listener?.onDabLogo(buf)
        }

        override fun onDabSlideShowChanged(bitmap: Bitmap?) {
            if (bitmap != null && !bitmap.isRecycled) listener?.onDabSlideshow(bitmap)
        }

        override fun onDabDLSChanged(dlsText: CharArray?) {
            if (dlsText == null) return
            if (activeBand != RadioBands.DAB &&
                (dabLeftAtMs <= 0L || SystemClock.elapsedRealtime() - dabLeftAtMs >= 2_000L)) return
            listener?.onDabDlsText(cleanChars(dlsText))
        }

        override fun onDabAnnouncementsStatusChanged(statusInfo: RadioDabInfo.AnnouncementStatusInfo?) {
            if (statusInfo == null) return
            val active = statusInfo.alarm || statusInfo.areaWeatherFlash || statusInfo.eventAnnouncement ||
                statusInfo.financialReport || statusInfo.newsFlash || statusInfo.programmeInfomation ||
                statusInfo.roadTrafficFlash || statusInfo.specialEvent || statusInfo.sportReport ||
                statusInfo.transportFlash || statusInfo.warning
            val label = cleanChars(statusInfo.serviceLabel)
            listener?.onDabAnnouncement(active, label)
        }
    }

    override fun start(listener: RadioTunerBackend.Listener) {
        this.listener = listener
        audioManager = resolveAudioManager()
        try {
            if (!initRadioManagerAndModules()) {
                scheduleReopen()
                return
            }
            val rt = ensureAnalogTuner()
            val dt = if (dspTuner) null else ensureDabTuner(allowRetry = true)
            if (rt == null) scheduleReopen()
            Log.i(TAG, "CarRadioTunerBackend initialized (modules=${modules.size}, analog=${rt != null}, dab=${dt != null}, dsp=$dspTuner, fm10k=$fmUses10Khz)")
        } catch (t: Throwable) {
            Log.w(TAG, "start failed: ${t.message}")
            scheduleReopen()
        }
    }

    private fun initRadioManagerAndModules(): Boolean {
        @Suppress("WrongConstant")
        val rm = appContext.getSystemService("broadcastradio") as? RadioManager
        radioManager = rm
        if (rm == null) {
            Log.w(TAG, "RadioManager unavailable (will retry)")
            return false
        }
        val list = ArrayList<RadioManager.ModuleProperties>()
        rm.listModules(list)
        modules = list
        if (list.isEmpty()) {
            Log.w(TAG, "RadioManager listModules empty (will retry)")
            return false
        }
        fmDesc = null
        amDesc = null
        fmConfig = null
        amConfig = null
        for (m in list) {
            val bands = m.bands ?: continue
            for (b in bands) {
                if (b == null) continue
                if (fmDesc == null && b.type == RadioBands.FM && b is RadioManager.FmBandDescriptor) {
                    fmDesc = b
                } else if (amDesc == null && b.type == RadioBands.AM && b is RadioManager.AmBandDescriptor) {
                    amDesc = b
                }
            }
        }
        fmDesc?.let {
            fmConfig = RadioManager.FmBandConfig.Builder(it).setStereo(true).setRds(true).build()
        }
        amDesc?.let {
            amConfig = RadioManager.AmBandConfig.Builder(it).setStereo(true).build()
        }
        val fmLower = try { fmDesc?.lowerLimit ?: 0 } catch (_: Throwable) { 0 }
        val tunerType = readCarConfigTunerType()
        // On SAIC A9: tunerType == 1 is the single-chip HAL 2.0 "DSP" FM/AM-only tuner (e.g. SWI173).
        // Never open DAB+ on tunerType == 1. Dual/DAB tuners (SWI69: tunerType != 1) take 10 kHz FM steps.
        dspTuner = (tunerType == 1)
        dabExpected = tunerType != null && tunerType != 1
        fmUses10Khz = (fmLower in 6_400..20_000) || dabExpected
        dabAvailable = !dspTuner
        dabOpenRetries = 0
        dabReopenBackoffMs = 500L
        dabRetryScheduled = false
        return true
    }

    /**
     * On SAIC A9, ModeManager / SystemUI / LastModeManager strictly compare the AudioFocus caller's
     * package name against `"com.saicmotor.radio"`. Because MG4Dash shares `android.uid.system` with
     * `com.saicmotor.radio` on A9, construct an `AudioManager` bound to a `com.saicmotor.radio` context
     * so steering wheel keys, SystemUI media indicator, and source switching behave identically to stock.
     */
    private fun resolveAudioManager(): AudioManager? {
        try {
            val pm = appContext.packageManager
            val a9 = pm.getApplicationInfo(BridgeInstall.A9_PKG, 0)
            val isSystemA9 = (a9.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                pm.checkSignatures(appContext.packageName, BridgeInstall.A9_PKG) == PackageManager.SIGNATURE_MATCH
            if (isSystemA9) {
                val pkgCtx = appContext.createPackageContext(BridgeInstall.A9_PKG, Context.CONTEXT_IGNORE_SECURITY)
                val radioCtx = RadioAudioContext(pkgCtx)
                val am = try {
                    AudioManager::class.java.getDeclaredConstructor(Context::class.java)
                        .apply { isAccessible = true }
                        .newInstance(radioCtx)
                } catch (_: Throwable) {
                    pkgCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                }
                if (am != null) {
                    Log.i(TAG, "AudioManager bound with A9 radio package identity (${BridgeInstall.A9_PKG})")
                    return am
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "A9 AudioManager package identity fallback: ${t.message}")
        }
        return appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    private class RadioAudioContext(base: Context) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getPackageName(): String = BridgeInstall.A9_PKG
        override fun getOpPackageName(): String = BridgeInstall.A9_PKG
    }

    private fun readCarConfigTunerType(): Int? = try {
        @Suppress("WrongConstant")
        val svc = appContext.getSystemService("CarConfigService") ?: return null
        svc.javaClass.getMethod("getTunerTypeValue").invoke(svc) as? Int
    } catch (_: Throwable) { null }

    private fun ensureAnalogTuner(): RadioTuner? {
        radioTuner?.let { return it }
        val rm = radioManager ?: return null
        val mod = modules.firstOrNull() ?: return null
        return try {
            // Pass null config at open time so opening the tuner never forces FM configuration while on DAB+/AM;
            // openBand() applies fmConfig / amConfig explicitly when switching to FM or AM.
            val t = rm.openTuner(mod.id, null, true, tunerCallback, main)
            radioTuner = t
            t
        } catch (t: Throwable) {
            Log.w(TAG, "openTuner failed: ${t.message}")
            null
        }
    }

    private fun ensureDabTuner(allowRetry: Boolean = false): DabTuner? {
        if (dspTuner) return null
        dabTuner?.let { return it }
        val rm = radioManager ?: return null
        return try {
            val t = rm.openDab(dabCallback, main)
            if (t != null) {
                dabTuner = t
                dabAvailable = true
                dabOpenRetries = 0
                dabReopenBackoffMs = 500L
                dabRetryScheduled = false
                main.removeCallbacks(dabReopenTask)
                t
            } else {
                handleDabOpenFailure("null tuner", allowRetry)
                null
            }
        } catch (t: Throwable) {
            handleDabOpenFailure(t.message ?: t.javaClass.simpleName, allowRetry)
            null
        }
    }

    private fun handleDabOpenFailure(reason: String, allowRetry: Boolean) {
        if (dabRetryScheduled) return
        Log.w(TAG, "openDab failed ($reason, retry=$dabOpenRetries/$MAX_DAB_OPEN_RETRIES, dabExpected=$dabExpected)")
        if (allowRetry && dabOpenRetries < MAX_DAB_OPEN_RETRIES && listener != null && radioManager != null) {
            dabOpenRetries++
            dabRetryScheduled = true
            main.removeCallbacks(dabReopenTask)
            main.postDelayed(dabReopenTask, dabReopenBackoffMs)
            dabReopenBackoffMs = (dabReopenBackoffMs * 2L).coerceAtMost(4_000L)
        } else if (dabOpenRetries >= MAX_DAB_OPEN_RETRIES && !dabExpected) {
            if (dabAvailable) {
                dabAvailable = false
                listener?.onDabAvailabilityChanged()
            }
        }
    }

    private val dabReopenTask = Runnable {
        dabRetryScheduled = false
        if (listener == null || radioManager == null || dabTuner != null) return@Runnable
        Log.i(TAG, "Retrying openDab (attempt $dabOpenRetries/$MAX_DAB_OPEN_RETRIES)")
        val dt = ensureDabTuner(allowRetry = true)
        if (dt != null) {
            Log.i(TAG, "openDab succeeded on retry")
            listener?.onTunerReopened()
        }
    }

    override fun stop() {
        main.removeCallbacks(reopenTask)
        main.removeCallbacks(dabReopenTask)
        closeDspProgramList()
        reopenBackoffMs = 2_000L
        dabOpenRetries = 0
        dabReopenBackoffMs = 500L
        dabRetryScheduled = false
        if (muted) {
            try { radioTuner?.setMute(false) } catch (_: Throwable) {}
            muted = false
        }
        abandonAudioFocus()
        try { radioTuner?.close() } catch (_: Throwable) {}
        radioTuner = null
        try { dabTuner?.close() } catch (_: Throwable) {}
        dabTuner = null
        radioManager = null
        modules = emptyList()
        audioManager = null
        focusRequest = null
        focusHeld = false
        focusTransientLost = false
        listener = null
    }

    private var reopenBackoffMs = 2_000L
    private val reopenTask = Runnable {
        if (listener == null) return@Runnable
        Log.i(TAG, "Reopening BroadcastRadio tuner after HAL error / cold boot")
        try { radioTuner?.close() } catch (_: Throwable) {}
        radioTuner = null
        try { dabTuner?.close() } catch (_: Throwable) {}
        dabTuner = null
        if (radioManager == null || modules.isEmpty()) {
            val ok = try { initRadioManagerAndModules() } catch (t: Throwable) {
                Log.w(TAG, "reopen initRadioManager failed: ${t.message}"); false
            }
            if (!ok) {
                scheduleReopen()
                return@Runnable
            }
        }
        dabOpenRetries = 0
        dabReopenBackoffMs = 500L
        val rt = ensureAnalogTuner()
        val dt = if (dspTuner) null else ensureDabTuner(allowRetry = true)
        if (rt == null && dt == null) {
            scheduleReopen()
            return@Runnable
        }
        reopenBackoffMs = 2_000L
        openBand(activeBand)
        listener?.onTunerReopened()
    }

    private fun scheduleReopen() {
        main.removeCallbacks(reopenTask)
        main.postDelayed(reopenTask, reopenBackoffMs)
        reopenBackoffMs = (reopenBackoffMs * 2L).coerceAtMost(30_000L)
    }

    override fun openBand(band: Int): Boolean {
        if (band == RadioBands.DAB && dspTuner) return false
        if (activeBand == RadioBands.DAB && band != RadioBands.DAB) {
            dabLeftAtMs = SystemClock.elapsedRealtime()
        }
        activeBand = band
        return when (band) {
            RadioBands.DAB -> {
                // On SAIC A9, RadioTuner.setMute() controls audio mute for DAB+ as well as FM/AM.
                ensureAnalogTuner()
                val dt = ensureDabTuner(allowRetry = true)
                if (dt != null) {
                    try { dt.switchSource(RadioBands.DAB) } catch (_: Throwable) {}
                    true
                } else false
            }
            RadioBands.AM -> {
                val rt = ensureAnalogTuner() ?: return false
                amConfig?.let { try { rt.setConfiguration(it) } catch (t: Throwable) { Log.w(TAG, "set AM cfg: ${t.message}") } }
                true
            }
            else -> {
                val rt = ensureAnalogTuner() ?: return false
                fmConfig?.let { try { rt.setConfiguration(it) } catch (t: Throwable) { Log.w(TAG, "set FM cfg: ${t.message}") } }
                true
            }
        }
    }

    override fun tuneAnalog(band: Int, frequencyKhz: Int) {
        activeBand = if (band == RadioBands.AM) RadioBands.AM else RadioBands.FM
        val rt = ensureAnalogTuner() ?: return
        val selectorBand = if (band == RadioBands.AM) RadioManager.BAND_AM else RadioManager.BAND_FM
        val halFreq = if (band == RadioBands.FM && fmUses10Khz && frequencyKhz >= 64_000) frequencyKhz / 10 else frequencyKhz
        Log.i(TAG, "tuneAnalog(band=$band, khz=$frequencyKhz, halFreq=$halFreq)")
        try {
            // Explicitly set PROGRAM_TYPE_FM (2) for FM so 10 kHz FM values (< 50_000, e.g. 8750..10800 on
            // SWI69 / _P) are never misclassified as PROGRAM_TYPE_AM by ProgramSelector.createAmFmSelector(BAND_INVALID).
            val sel = try {
                if (band == RadioBands.FM) {
                    ProgramSelector(
                        ProgramSelector.PROGRAM_TYPE_FM,
                        ProgramSelector.Identifier(ProgramSelector.IDENTIFIER_TYPE_AMFM_FREQUENCY, halFreq.toLong()),
                        null,
                        null,
                    )
                } else {
                    ProgramSelector.createAmFmSelector(RadioManager.BAND_AM, halFreq)
                }
            } catch (_: Throwable) {
                try {
                    ProgramSelector.createAmFmSelector(RadioManager.BAND_INVALID, halFreq)
                } catch (_: IllegalArgumentException) {
                    ProgramSelector.createAmFmSelector(selectorBand, frequencyKhz)
                }
            }
            rt.tune(sel)
        } catch (t: Throwable) {
            Log.w(TAG, "tuneAnalog($band,$frequencyKhz): ${t.message}")
        }
    }

    override fun tuneDab(station: DabStation) {
        if (dspTuner) return
        activeBand = RadioBands.DAB
        ensureAnalogTuner()
        val dt = ensureDabTuner(allowRetry = true) ?: return
        Log.i(TAG, "tuneDab(name=${station.serviceName}, sid=0x${java.lang.Long.toHexString(station.serviceId)}, eid=0x${Integer.toHexString(station.ensembleId)}, idx=${station.frequencyIndex})")
        try {
            dt.switchSource(RadioBands.DAB)
            dt.tune(station.frequencyIndex, station.serviceId, station.ensembleId, 0)
        } catch (t: Throwable) {
            Log.w(TAG, "tuneDab(${station.serviceId}): ${t.message}")
        }
    }

    override fun stepAnalog(forward: Boolean) {
        try { ensureAnalogTuner()?.step(if (forward) RadioTuner.DIRECTION_UP else RadioTuner.DIRECTION_DOWN, false) }
        catch (t: Throwable) { Log.w(TAG, "stepAnalog: ${t.message}") }
    }

    override fun seekAnalog(forward: Boolean) {
        val rt = ensureAnalogTuner() ?: return
        try {
            if (dspTuner) {
                // HAL 2.0 DSP (SWI173, tunerType == 1): RadioTuner.seek() is a NO-OP; use vendor parameters.
                rt.setParameters(mapOf("function" to "seek", "direction" to if (forward) "0" else "1"))
            } else {
                val ret = rt.seek(if (forward) RadioTuner.DIRECTION_UP else RadioTuner.DIRECTION_DOWN, false)
                if (ret != 0) Log.w(TAG, "seekAnalog(forward=$forward) -> $ret")
            }
        } catch (t: Throwable) { Log.w(TAG, "seekAnalog: ${t.message}") }
    }

    override fun scanAnalog(forward: Boolean) {
        val rt = ensureAnalogTuner() ?: return
        if (dspTuner) {
            startDspAutoStore(rt)
            return
        }
        try {
            if (activeBand == RadioBands.AM) {
                amConfig?.let { try { rt.setConfiguration(it) } catch (_: Throwable) {} }
            }
            try { rt.cancel() } catch (_: Throwable) {}
            rt.scan(if (forward) RadioTuner.DIRECTION_UP else RadioTuner.DIRECTION_DOWN, false)
        } catch (t: Throwable) { Log.w(TAG, "scanAnalog: ${t.message}") }
    }

    override fun cancelAnalog() {
        closeDspProgramList()
        try { radioTuner?.cancel() } catch (_: Throwable) {}
    }

    private fun closeDspProgramList() {
        dspScanGen++
        try { dspProgramList?.close() } catch (_: Throwable) {}
        dspProgramList = null
    }

    private fun startDspAutoStore(rt: RadioTuner) {
        val scanBand = if (activeBand == RadioBands.AM) RadioBands.AM else RadioBands.FM
        closeDspProgramList()
        val gen = dspScanGen
        val autoStoreIssued = AtomicBoolean(false)
        val autoStoreStartedAt = AtomicLong(0L)
        try {
            val pl = rt.getDynamicProgramList(null)
            dspProgramList = pl
            pl?.addOnCompleteListener {
                main.post {
                    if (gen != dspScanGen) return@post
                    if (!autoStoreIssued.get()) return@post
                    val raw = try { pl.toList() } catch (_: Throwable) { emptyList() }
                    val stations = extractDspScanStations(scanBand, raw)
                    val elapsed = SystemClock.elapsedRealtime() - autoStoreStartedAt.get()
                    if (stations.isEmpty() && elapsed < 500L) {
                        Log.i(TAG, "Ignoring initial empty DSP ProgramList onComplete (${elapsed}ms after auto_store)")
                        return@post
                    }
                    closeDspProgramList()
                    Log.i(TAG, "DSP HAL 2.0 auto_store complete (band=$scanBand, count=${stations.size})")
                    listener?.onAnalogScanList(scanBand, stations)
                }
            }
            autoStoreStartedAt.set(SystemClock.elapsedRealtime())
            autoStoreIssued.set(true)
            rt.setParameters(mapOf("function" to "auto_store"))
            Log.i(TAG, "DSP HAL 2.0 auto_store started (band=$scanBand, programList=${pl != null})")
        } catch (t: Throwable) {
            Log.w(TAG, "startDspAutoStore($scanBand): ${t.message}")
            closeDspProgramList()
        }
    }

    override fun stepDab(forward: Boolean) {
        if (dspTuner) return
        try { ensureDabTuner()?.step(if (forward) 0 else 1) }
        catch (t: Throwable) { Log.w(TAG, "stepDab: ${t.message}") }
    }

    override fun scanDab(start: Boolean) {
        if (dspTuner) return
        try {
            if (start) {
                val dt = ensureDabTuner(allowRetry = true) ?: return
                dt.switchSource(RadioBands.DAB)
                dt.scan(1)
            } else {
                dabTuner?.scan(0)
            }
        } catch (t: Throwable) { Log.w(TAG, "scanDab($start): ${t.message}") }
    }

    override fun queryDabStationList() {
        if (dspTuner) return
        try { ensureDabTuner()?.queryDabStationList() }
        catch (t: Throwable) { Log.w(TAG, "queryDabStationList: ${t.message}") }
    }

    override fun setDabServiceFollow(enabled: Boolean) {
        if (dspTuner) return
        try { ensureDabTuner()?.serviceFollow(enabled) }
        catch (t: Throwable) { Log.w(TAG, "setDabServiceFollow: ${t.message}") }
    }

    override fun setDabAnnouncements(flags: Int) {
        if (dspTuner) return
        val dt = ensureDabTuner() ?: return
        try {
            val info = RadioDabInfo.AnnouncementInfo(
                (flags and DabAnnouncementFlags.SPECIAL_EVENT) != 0,
                (flags and DabAnnouncementFlags.EVENT) != 0,
                (flags and DabAnnouncementFlags.WEATHER) != 0,
                (flags and DabAnnouncementFlags.NEWS) != 0,
                (flags and DabAnnouncementFlags.WARNING) != 0,
                (flags and DabAnnouncementFlags.TRANSPORT) != 0,
                (flags and DabAnnouncementFlags.ROAD_TRAFFIC) != 0,
                (flags and DabAnnouncementFlags.ALARM) != 0,
                (flags and DabAnnouncementFlags.PROGRAMME_INFO) != 0,
                (flags and DabAnnouncementFlags.SPORT) != 0,
                (flags and DabAnnouncementFlags.FINANCIAL) != 0,
            )
            dt.setAnnouncement(info)
        } catch (t: Throwable) { Log.w(TAG, "setDabAnnouncements: ${t.message}") }
    }

    override fun stopDabAnnouncement() {
        if (dspTuner) return
        try { dabTuner?.stopAnnouncement() } catch (_: Throwable) {}
    }

    override fun setRdsConfig(flags: Int) {
        val rt = ensureAnalogTuner() ?: return
        try {
            val cfg = RadioManager.RdsConfig(
                true,
                (flags and RdsFlags.SERVICE_FOLLOW) != 0,
                (flags and RdsFlags.DISTANT) != 0,
                (flags and RdsFlags.REGION) != 0,
                (flags and RdsFlags.TA) != 0,
                (flags and RdsFlags.AF) != 0,
            )
            rt.setRdsConfig(cfg)
        } catch (t: Throwable) { Log.w(TAG, "setRdsConfig: ${t.message}") }
    }

    override fun setMute(muted: Boolean) {
        this.muted = muted
        try { radioTuner?.setMute(muted) } catch (t: Throwable) { Log.w(TAG, "setMute($muted): ${t.message}") }
    }

    override fun requestAudioFocus(band: Int): Boolean {
        val am = audioManager ?: return false
        try {
            val lastSrc = try {
                am.javaClass.getMethod("getLastSource").invoke(am) as? Int ?: -1
            } catch (_: Throwable) { -1 }
            if (lastSrc in 1..3 && focusRequest != null) {
                try { am.abandonAudioFocusRequest(focusRequest!!) } catch (_: Throwable) {}
            }
            val carSourceType = when (band) {
                RadioBands.AM -> 2
                RadioBands.DAB -> 3
                else -> 1
            }
            val bundle = Bundle().apply { putInt("key_car_source_type", carSourceType) }
            val ab = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            try {
                ab.javaClass.getMethod("addBundle", Bundle::class.java).invoke(ab, bundle)
            } catch (t: Throwable) { Log.w(TAG, "addBundle unavailable: ${t.message}") }
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(ab.build())
                .setOnAudioFocusChangeListener(this, main)
                .build()
            focusRequest = req
            val res = am.requestAudioFocus(req)
            if (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                focusHeld = true
                focusTransientLost = false
            } else {
                focusHeld = false
                focusTransientLost = false
            }
            Log.i(TAG, "requestAudioFocus(band=$band, src=$carSourceType) -> $res (held=$focusHeld)")
            return hasAudioFocus
        } catch (t: Throwable) {
            Log.w(TAG, "requestAudioFocus: ${t.message}")
            return false
        }
    }

    override fun abandonAudioFocus() {
        val am = audioManager
        val req = focusRequest
        focusRequest = null
        focusHeld = false
        focusTransientLost = false
        if (am != null && req != null) {
            try { am.abandonAudioFocusRequest(req) } catch (_: Throwable) {}
        }
    }

    override fun setFocusState(held: Boolean, transientLost: Boolean) {
        focusHeld = held
        focusTransientLost = transientLost
    }

    override fun onAudioFocusChange(focusChange: Int) {
        // Pass pre-change focusHeld to RadioEngine so Focus.skip() runs BEFORE focusHeld/transientLost
        // are updated (prevents stray _P AUDIOFOCUS_GAIN from corrupting focusHeld to true).
        val hadFocus = focusHeld
        listener?.onAudioFocusChanged(focusChange, hadFocus)
    }

    companion object {
        private const val TAG = "CarRadioTuner"
        private const val MAX_DAB_OPEN_RETRIES = 4

        internal fun cleanChars(arr: CharArray?): String =
            arr?.let { String(it).substringBefore('\u0000').trim() }.orEmpty()

        /** Normalizes FM frequencies reported in 10 kHz steps (SWI69: 10350 -> 103500) or Hz (>= 64e6). */
        internal fun normalizeFmKhz(raw: Int): Int = when {
            raw in 6_400..20_000 -> raw * 10
            raw >= 64_000_000 -> raw / 1_000
            else -> raw
        }

        /** Classifies an analog callback into AM vs FM even when `selector == null` (SAIC AM callbacks). */
        internal fun classifyAnalogBand(rawChannel: Int, activeBand: Int, selectorProgramType: Int?): Int = when {
            rawChannel in 6_400..20_000 -> RadioBands.FM
            rawChannel in 500..2_000 -> RadioBands.AM
            activeBand == RadioBands.FM && rawChannel > 2_000 -> RadioBands.FM
            activeBand == RadioBands.AM && selectorProgramType == null -> RadioBands.AM
            selectorProgramType == ProgramSelector.PROGRAM_TYPE_AM -> RadioBands.AM
            selectorProgramType == ProgramSelector.PROGRAM_TYPE_FM -> RadioBands.FM
            else -> activeBand
        }

        /** Extracts RDS PI from metadata or HAL 2.0 ProgramSelector fallback (`IDENTIFIER_TYPE_RDS_PI = 2`). */
        internal fun extractPiCode(info: RadioManager.ProgramInfo): Int {
            val fromMeta = try { info.metadata?.getInt(RadioMetadata.METADATA_KEY_RDS_PI) ?: 0 } catch (_: Throwable) { 0 }
            if (fromMeta > 0) return fromMeta
            return try {
                info.selector?.getFirstId(ProgramSelector.IDENTIFIER_TYPE_RDS_PI)?.toInt()?.takeIf { it > 0 } ?: 0
            } catch (_: Throwable) { 0 }
        }

        /** Converts a HAL 2.0 DSP `ProgramList.toList()` snapshot into sorted stations for [band]. */
        internal fun extractDspScanStations(band: Int, infos: List<RadioManager.ProgramInfo>?): List<RadioStation> {
            if (infos.isNullOrEmpty()) return emptyList()
            val byKhz = LinkedHashMap<Int, RadioStation>()
            for (info in infos) {
                val raw = try {
                    info.selector?.primaryId?.value?.toInt()?.takeIf { it > 0 } ?: info.channel
                } catch (_: Throwable) { info.channel }
                val khz = if (band == RadioBands.FM) normalizeFmKhz(raw) else raw
                val inRange = if (band == RadioBands.AM) khz in RadioBands.AM_MIN_KHZ..RadioBands.AM_MAX_KHZ
                else khz in 64_000..RadioBands.FM_MAX_KHZ
                if (!inRange) continue
                val ps = try {
                    info.metadata?.getString(RadioMetadata.METADATA_KEY_RDS_PS)?.substringBefore('\u0000').orEmpty().trim()
                } catch (_: Throwable) { "" }
                val pi = if (band == RadioBands.FM) extractPiCode(info) else 0
                byKhz[khz] = RadioStation(khz, 0, band, ps, piCode = pi)
            }
            return byKhz.values.sortedBy { it.channelNumber }
        }
    }
}
