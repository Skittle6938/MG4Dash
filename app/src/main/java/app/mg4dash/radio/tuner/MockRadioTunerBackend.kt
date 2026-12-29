package app.mg4dash.radio.tuner

import android.os.Handler
import android.os.Looper
import app.mg4dash.radio.model.DabStation
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RadioStation

/**
 * Realistic in-memory tuner backend for `emulator` flavor and Robolectric unit tests.
 */
class MockRadioTunerBackend : RadioTunerBackend {
    private val main = Handler(Looper.getMainLooper())
    private var listener: RadioTunerBackend.Listener? = null
    private var band = RadioBands.DAB
    private var fmKhz = 99300
    private var amKhz = 864
    private var muted = false
    private var focusHeld = true
    private var focusTransientLost = false

    override val isMock: Boolean = true
    override val hasDabModule: Boolean = true
    override val isMuted: Boolean get() = muted
    override val hasAudioFocus: Boolean get() = focusHeld && !focusTransientLost

    val mockDabStations: List<DabStation> = listOf(
        DabStation(10, "FRANCE INTER", 0xF201L, "M1", 0xF001, 12, 0, 195936),
        DabStation(10, "FRANCE INFO", 0xF206L, "M1", 0xF001, 12, 0, 195936),
        DabStation(10, "NRJ", 0xF220L, "M2", 0xF002, 25, 0, 216928),
        DabStation(10, "RTL", 0xF211L, "M2", 0xF002, 25, 0, 216928),
        DabStation(10, "EUROPE 1", 0xF213L, "M2", 0xF002, 25, 0, 216928),
        DabStation(10, "RMC", 0xF216L, "M2", 0xF002, 25, 0, 216928),
    )

    val mockFmStations: List<RadioStation> = listOf(
        RadioStation(87800, 0, RadioBands.FM, "INTER", "Le 7/10 - Nicolas Demorand", "", "", 0xF201),
        RadioStation(91400, 0, RadioBands.FM, "CULTURE", "La Grande Table", "", "", 0xF202),
        RadioStation(99300, 0, RadioBands.FM, "NRJ", "Hit Music Only!", "", "", 0xF220),
        RadioStation(102700, 0, RadioBands.FM, "RTL", "Les Grosses Têtes", "", "", 0xF211),
        RadioStation(104700, 0, RadioBands.FM, "EUROPE 1", "Hondelatte raconte", "", "", 0xF213),
        RadioStation(107700, 0, RadioBands.FM, "107.7", "Info Trafic Autoroute", "", "", 0xF222),
    )

    val mockAmStations: List<RadioStation> = listOf(
        RadioStation(585, 0, RadioBands.AM, "AM 585", "", "", "", 0),
        RadioStation(864, 0, RadioBands.AM, "AM 864", "", "", "", 0),
        RadioStation(1206, 0, RadioBands.AM, "AM 1206", "", "", "", 0),
    )

    private var dabIndex = 0
    private var scanRunnable: Runnable? = null
    private var startRunnable: Runnable? = null

    override fun start(listener: RadioTunerBackend.Listener) {
        this.listener = listener
        startRunnable?.let { main.removeCallbacks(it) }
        val r = Runnable {
            val l = this.listener ?: return@Runnable
            l.onDabStationList(mockDabStations)
            val d = mockDabStations[dabIndex]
            l.onDabMainInfo(d.frequencyKhz, d.serviceId, d.ensembleId, d.pty)
            l.onDabDlsText("Mock DAB+ · Morning Show")
        }
        startRunnable = r
        main.post(r)
    }

    override fun stop() {
        startRunnable?.let { main.removeCallbacks(it) }
        startRunnable = null
        cancelAnalog()
        listener = null
    }

    override fun openBand(band: Int): Boolean {
        this.band = band
        return true
    }

    override fun tuneAnalog(band: Int, frequencyKhz: Int) {
        this.band = band
        if (band == RadioBands.AM) {
            amKhz = frequencyKhz
            val hit = mockAmStations.firstOrNull { it.channelNumber == frequencyKhz }
            listener?.onProgramChanged(RadioBands.AM, frequencyKhz, hit?.programService.orEmpty(), 0, true)
        } else {
            fmKhz = frequencyKhz
            val hit = mockFmStations.firstOrNull { it.channelNumber == frequencyKhz }
            val ps = hit?.programService.orEmpty()
            val pi = hit?.piCode ?: 0
            listener?.onProgramChanged(RadioBands.FM, frequencyKhz, ps, pi, true)
            if (ps.isNotEmpty() || pi > 0) {
                listener?.onRdsMainInfo(frequencyKhz, ps, pi)
            }
            listener?.onRdsText(hit?.radioText.orEmpty())
        }
    }

    override fun tuneDab(station: DabStation) {
        band = RadioBands.DAB
        val idx = mockDabStations.indexOfFirst { it.serviceId == station.serviceId }
        if (idx >= 0) dabIndex = idx
        listener?.onDabMainInfo(station.frequencyKhz, station.serviceId, station.ensembleId, station.pty)
        listener?.onDabDlsText("DAB+ · ${station.serviceName}")
    }

    override fun stepAnalog(forward: Boolean) {
        if (band == RadioBands.AM) {
            val next = (amKhz + if (forward) RadioBands.AM_STEP_KHZ else -RadioBands.AM_STEP_KHZ)
                .coerceIn(RadioBands.AM_MIN_KHZ, RadioBands.AM_MAX_KHZ)
            tuneAnalog(RadioBands.AM, next)
        } else {
            val next = (fmKhz + if (forward) RadioBands.FM_STEP_KHZ else -RadioBands.FM_STEP_KHZ)
                .coerceIn(RadioBands.FM_MIN_KHZ, RadioBands.FM_MAX_KHZ)
            tuneAnalog(RadioBands.FM, next)
        }
    }

    override fun seekAnalog(forward: Boolean) {
        val list = if (band == RadioBands.AM) mockAmStations else mockFmStations
        val cur = if (band == RadioBands.AM) amKhz else fmKhz
        val next = if (forward) {
            list.firstOrNull { it.channelNumber > cur } ?: list.first()
        } else {
            list.lastOrNull { it.channelNumber < cur } ?: list.last()
        }
        tuneAnalog(band, next.channelNumber)
    }

    override fun scanAnalog(forward: Boolean) {
        cancelAnalog()
        val list = if (band == RadioBands.AM) mockAmStations else mockFmStations
        var i = 0
        val r = object : Runnable {
            override fun run() {
                if (i < list.size) {
                    tuneAnalog(band, list[i].channelNumber)
                    i++
                    main.postDelayed(this, 400L)
                }
            }
        }
        scanRunnable = r
        main.post(r)
    }

    override fun cancelAnalog() {
        scanRunnable?.let { main.removeCallbacks(it) }
        scanRunnable = null
    }

    override fun stepDab(forward: Boolean) {
        dabIndex = (dabIndex + (if (forward) 1 else -1) + mockDabStations.size) % mockDabStations.size
        tuneDab(mockDabStations[dabIndex])
    }

    override fun scanDab(start: Boolean) {
        if (start) queryDabStationList()
    }

    override fun queryDabStationList() {
        listener?.onDabStationList(mockDabStations)
    }

    override fun setDabServiceFollow(enabled: Boolean) {}
    override fun setDabAnnouncements(flags: Int) {}
    override fun stopDabAnnouncement() {}
    override fun setRdsConfig(flags: Int) {}

    override fun setMute(muted: Boolean) {
        this.muted = muted
    }

    override fun requestAudioFocus(band: Int): Boolean {
        focusHeld = true
        focusTransientLost = false
        return true
    }

    override fun abandonAudioFocus() {
        focusHeld = false
        focusTransientLost = false
    }

    override fun setFocusState(held: Boolean, transientLost: Boolean) {
        focusHeld = held
        focusTransientLost = transientLost
    }
}
