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
    @Volatile private var muted: Boolean = true
    @Volatile private var focusHeld: Boolean = false
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    private var dabAvailable: Boolean = true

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
            if (info == null) return
            val band = try {
                if (info.selector?.programType == ProgramSelector.PROGRAM_TYPE_AM) RadioBands.AM else RadioBands.FM
            } catch (_: Throwable) { activeBand }
            val khz = if (band == RadioBands.FM) normalizeFmKhz(info.channel) else info.channel
            val ps = try {
                info.metadata?.getString(RadioMetadata.METADATA_KEY_RDS_PS).orEmpty().trim()
            } catch (_: Throwable) { "" }
            val pi = try {
                info.metadata?.getInt(RadioMetadata.METADATA_KEY_RDS_PI) ?: 0
            } catch (_: Throwable) { 0 }
            listener?.onProgramChanged(band, khz, ps, pi, info.isTuned)
        }

        override fun onRdsMainInfoChanged(mainInfo: RadioRdsInfo.MainInfo?) {
            if (mainInfo == null) return
            val khz = normalizeFmKhz(mainInfo.frequency)
            val ps = mainInfo.psName?.let { String(it).trim() }.orEmpty()
            val pi = try { mainInfo.piCode } catch (_: Throwable) { 0 }
            listener?.onRdsMainInfo(khz, ps, pi)
        }

        override fun onRdsRTTextChanged(rtText: String?) {
            listener?.onRdsText(rtText.orEmpty())
        }

        override fun onRdsTAInfoChanged(taInfo: RadioRdsInfo.TAInfo?) {
            if (taInfo == null) return
            val ps = taInfo.psName?.let { String(it).trim() }.orEmpty()
            listener?.onRdsTaInfo(taInfo.frequency, ps, taInfo.taAssertStatus)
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
            if (mainInfo == null) return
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
                        serviceName = s.serviceName?.let { String(it).trim() }.orEmpty(),
                        serviceId = s.serviceId,
                        ensembleName = s.ensembleName?.let { String(it).trim() }.orEmpty(),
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
            if (dlsText != null) listener?.onRdsText(String(dlsText).trim())
        }

        override fun onDabAnnouncementsStatusChanged(statusInfo: RadioDabInfo.AnnouncementStatusInfo?) {
            if (statusInfo == null) return
            val active = statusInfo.alarm || statusInfo.areaWeatherFlash || statusInfo.eventAnnouncement ||
                statusInfo.financialReport || statusInfo.newsFlash || statusInfo.programmeInfomation ||
                statusInfo.roadTrafficFlash || statusInfo.specialEvent || statusInfo.sportReport ||
                statusInfo.transportFlash || statusInfo.warning
            val label = statusInfo.serviceLabel?.let { String(it).trim() }.orEmpty()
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
            ensureAnalogTuner()
            ensureDabTuner()
            Log.i(TAG, "CarRadioTunerBackend initialized (modules=${modules.size}, dab=${dabTuner != null})")
        } catch (t: Throwable) {
            Log.w(TAG, "start failed: ${t.message}")
        }
    }

    private fun ensureAnalogTuner(): RadioTuner? {
        radioTuner?.let { return it }
        val rm = radioManager ?: return null
        val mod = modules.firstOrNull() ?: return null
        return try {
            val t = rm.openTuner(mod.id, fmConfig, true, tunerCallback, main)
            radioTuner = t
            if (muted) try { t.setMute(true) } catch (_: Throwable) {}
            t
        } catch (t: Throwable) {
            Log.w(TAG, "openTuner failed: ${t.message}")
            null
        }
    }

    private fun ensureDabTuner(): DabTuner? {
        dabTuner?.let { return it }
        val rm = radioManager ?: return null
        return try {
            val t = rm.openDab(dabCallback, main)
            dabTuner = t
            dabAvailable = t != null
            t
        } catch (t: Throwable) {
            Log.w(TAG, "openDab failed: ${t.message}")
            dabAvailable = false
            null
        }
    }

    override fun stop() {
        main.removeCallbacks(reopenTask)
        reopenBackoffMs = 2_000L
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
        ensureAnalogTuner()
        ensureDabTuner()
        openBand(activeBand)
    }

    private fun scheduleReopen() {
        main.removeCallbacks(reopenTask)
        main.postDelayed(reopenTask, reopenBackoffMs)
        reopenBackoffMs = (reopenBackoffMs * 2L).coerceAtMost(30_000L)
    }

    override fun openBand(band: Int): Boolean {
        activeBand = band
        return when (band) {
            RadioBands.DAB -> {
                val dt = ensureDabTuner()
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
        val rt = ensureAnalogTuner() ?: return
        val selectorBand = if (band == RadioBands.AM) RadioManager.BAND_AM else RadioManager.BAND_FM
        try {
            rt.tune(ProgramSelector.createAmFmSelector(selectorBand, frequencyKhz))
        } catch (t: Throwable) {
            Log.w(TAG, "tuneAnalog($band,$frequencyKhz): ${t.message}")
        }
    }

    override fun tuneDab(station: DabStation) {
        val dt = ensureDabTuner() ?: return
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
            return focusHeld
        } catch (t: Throwable) {
            Log.w(TAG, "requestAudioFocus: ${t.message}")
            return false
        }
    }

    override fun abandonAudioFocus() {
        val am = audioManager ?: return
        val req = focusRequest ?: return
        try { am.abandonAudioFocusRequest(req) } catch (_: Throwable) {}
        focusHeld = false
    }

    override fun onAudioFocusChange(focusChange: Int) {
        val hadFocus = focusHeld
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
            focusHeld = false
            abandonAudioFocus()
        } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
            focusHeld = true
        }
        listener?.onAudioFocusChanged(focusChange, hadFocus)
    }

    companion object {
        private const val TAG = "CarRadioTuner"

        /** Normalizes FM frequencies reported in 10 kHz steps (SWI69: 10350 -> 103500) or Hz (>= 64e6). */
        internal fun normalizeFmKhz(raw: Int): Int = when {
            raw in 6_400..20_000 -> raw * 10
            raw >= 64_000_000 -> raw / 1_000
            else -> raw
        }
    }
}
