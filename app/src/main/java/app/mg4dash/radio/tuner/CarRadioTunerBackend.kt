package app.mg4dash.radio.tuner

import android.content.Context
import android.graphics.Bitmap
import android.hardware.radio.DabTuner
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
import app.mg4dash.radio.model.DabAnnouncementFlags
import app.mg4dash.radio.model.DabStation
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RdsFlags
import app.mg4dash.system.Log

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
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    @Volatile private var dabAvailable: Boolean = true
    @Volatile private var dabExpected: Boolean = false
    @Volatile private var fmUses10Khz: Boolean = false
    private var dabOpenRetries = 0
    private var dabReopenBackoffMs = 500L
    private var dabRetryScheduled = false

    override val isMock: Boolean = false
    override val hasDabModule: Boolean get() = dabAvailable
    override val isMuted: Boolean
        get() = try { radioTuner?.mute ?: muted } catch (_: Throwable) { muted }
    override val hasAudioFocus: Boolean get() = focusHeld

    private val tunerCallback = object : RadioTuner.Callback() {
        override fun onError(status: Int) {
            Log.w(TAG, "RadioTuner onError=$status")
            listener?.onError(status)
            if (status == 0 || status == 1) scheduleReopen()
        }

        override fun onProgramInfoChanged(info: RadioManager.ProgramInfo?) {
            if (info == null || activeBand == RadioBands.DAB) return
            val rawChannel = info.channel
            val band = when {
                rawChannel in 6_400..20_000 -> RadioBands.FM
                activeBand == RadioBands.FM && rawChannel > 2_000 -> RadioBands.FM
                else -> try {
                    if (info.selector?.programType == ProgramSelector.PROGRAM_TYPE_AM) RadioBands.AM else RadioBands.FM
                } catch (_: Throwable) { activeBand }
            }
            if (band != activeBand) return
            val khz = if (band == RadioBands.FM) normalizeFmKhz(rawChannel) else rawChannel
            val ps = try {
                info.metadata?.getString(RadioMetadata.METADATA_KEY_RDS_PS)?.substringBefore('\u0000').orEmpty().trim()
            } catch (_: Throwable) { "" }
            val pi = try {
                info.metadata?.getInt(RadioMetadata.METADATA_KEY_RDS_PI) ?: 0
            } catch (_: Throwable) { 0 }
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
        audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        try {
            @Suppress("WrongConstant")
            val rm = appContext.getSystemService("broadcastradio") as? RadioManager
            radioManager = rm
            if (rm == null) {
                Log.w(TAG, "RadioManager unavailable")
                return
            }
            val list = ArrayList<RadioManager.ModuleProperties>()
            rm.listModules(list)
            modules = list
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
            // On SAIC A9 dual/DAB tuners (SWI69: mDabConfig != 1), FM HAL takes 10 kHz units (10350 = 103.5 MHz).
            dabExpected = tunerType != null && tunerType != 1
            fmUses10Khz = (fmLower in 6_400..20_000) || dabExpected
            dabAvailable = true
            dabOpenRetries = 0
            dabReopenBackoffMs = 500L
            dabRetryScheduled = false
            val rt = ensureAnalogTuner()
            val dt = ensureDabTuner(allowRetry = true)
            if (rt == null) scheduleReopen()
            Log.i(TAG, "CarRadioTunerBackend initialized (modules=${modules.size}, analog=${rt != null}, dab=${dt != null}, tunerType=$tunerType, fmLower=$fmLower, fm10k=$fmUses10Khz)")
        } catch (t: Throwable) {
            Log.w(TAG, "start failed: ${t.message}")
        }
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
            val t = rm.openTuner(mod.id, fmConfig, true, tunerCallback, main)
            radioTuner = t
            t
        } catch (t: Throwable) {
            Log.w(TAG, "openTuner failed: ${t.message}")
            null
        }
    }

    private fun ensureDabTuner(allowRetry: Boolean = false): DabTuner? {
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
        listener = null
    }

    private var reopenBackoffMs = 2_000L
    private val reopenTask = Runnable {
        if (listener == null || radioManager == null) return@Runnable
        Log.i(TAG, "Reopening BroadcastRadio tuner after HAL error")
        try { radioTuner?.close() } catch (_: Throwable) {}
        radioTuner = null
        try { dabTuner?.close() } catch (_: Throwable) {}
        dabTuner = null
        dabOpenRetries = 0
        dabReopenBackoffMs = 500L
        val rt = ensureAnalogTuner()
        val dt = ensureDabTuner(allowRetry = true)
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
            // Stock SAIC RadioStationManager passes BAND_INVALID (-1) so 10 kHz FM steps are accepted.
            val sel = try {
                ProgramSelector.createAmFmSelector(RadioManager.BAND_INVALID, halFreq)
            } catch (_: IllegalArgumentException) {
                ProgramSelector.createAmFmSelector(selectorBand, frequencyKhz)
            }
            rt.tune(sel)
        } catch (t: Throwable) {
            Log.w(TAG, "tuneAnalog($band,$frequencyKhz): ${t.message}")
        }
    }

    override fun tuneDab(station: DabStation) {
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
        try { ensureAnalogTuner()?.seek(if (forward) RadioTuner.DIRECTION_UP else RadioTuner.DIRECTION_DOWN, false) }
        catch (t: Throwable) { Log.w(TAG, "seekAnalog: ${t.message}") }
    }

    override fun scanAnalog(forward: Boolean) {
        val rt = ensureAnalogTuner() ?: return
        try {
            if (activeBand == RadioBands.AM) {
                amConfig?.let { try { rt.setConfiguration(it) } catch (_: Throwable) {} }
            }
            try { rt.stop() } catch (_: Throwable) {}
            rt.scan(if (forward) RadioTuner.DIRECTION_UP else RadioTuner.DIRECTION_DOWN, false)
        } catch (t: Throwable) { Log.w(TAG, "scanAnalog: ${t.message}") }
    }

    override fun cancelAnalog() {
        try { radioTuner?.stop() } catch (_: Throwable) {}
    }

    override fun stepDab(forward: Boolean) {
        try { ensureDabTuner()?.step(if (forward) 0 else 1) }
        catch (t: Throwable) { Log.w(TAG, "stepDab: ${t.message}") }
    }

    override fun scanDab(forward: Boolean) {
        try { ensureDabTuner()?.scan(if (forward) 0 else 1) }
        catch (t: Throwable) { Log.w(TAG, "scanDab: ${t.message}") }
    }

    override fun queryDabStationList() {
        try { ensureDabTuner()?.queryDabStationList() }
        catch (t: Throwable) { Log.w(TAG, "queryDabStationList: ${t.message}") }
    }

    override fun setDabServiceFollow(enabled: Boolean) {
        try { ensureDabTuner()?.serviceFollow(enabled) }
        catch (t: Throwable) { Log.w(TAG, "setDabServiceFollow: ${t.message}") }
    }

    override fun setDabAnnouncements(flags: Int) {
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
            focusHeld = res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            Log.i(TAG, "requestAudioFocus(band=$band, src=$carSourceType) -> $res (held=$focusHeld)")
            return focusHeld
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
        if (am != null && req != null) {
            try { am.abandonAudioFocusRequest(req) } catch (_: Throwable) {}
        }
    }

    override fun onAudioFocusChange(focusChange: Int) {
        val hadFocus = focusHeld
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
            focusHeld = false
        } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
            focusHeld = true
        }
        listener?.onAudioFocusChanged(focusChange, hadFocus)
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
            abandonAudioFocus()
        }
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
    }
}
