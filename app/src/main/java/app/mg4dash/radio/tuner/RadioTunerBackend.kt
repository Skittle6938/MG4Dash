package app.mg4dash.radio.tuner

import android.graphics.Bitmap
import app.mg4dash.radio.model.DabStation
import app.mg4dash.radio.model.RadioStation

/**
 * Hardware/mock tuner abstraction for the integrated MG4Dash radio engine.
 * Car implementation drives SAIC/MTK BroadcastRadio APIs (`:radio-stubs`);
 * emulator implementation provides realistic mock DAB+/FM/AM stations.
 */
interface RadioTunerBackend {
    interface Listener {
        fun onProgramChanged(band: Int, frequencyKhz: Int, psName: String, piCode: Int, isTuned: Boolean) {}
        fun onRdsMainInfo(frequencyKhz: Int, psName: String, piCode: Int) {}
        fun onRdsText(text: String) {}
        fun onDabDlsText(text: String) {}
        fun onRdsTaInfo(frequencyKhz: Int, psName: String, active: Boolean) {}
        fun onSignalInfo(signalLogLine: String) {}
        fun onDabMainInfo(frequencyKhz: Int, serviceId: Long, ensembleId: Int, pty: Int) {}
        fun onDabStationList(stations: List<DabStation>) {}
        fun onAnalogScanList(band: Int, stations: List<RadioStation>) {}
        fun onDabLogo(buffer: ByteArray) {}
        fun onDabSlideshow(bitmap: Bitmap) {}
        fun onDabAnnouncement(active: Boolean, label: String) {}
        fun onAudioFocusChanged(focusChange: Int, hadFocus: Boolean = false) {}
        fun onTuneFailed(reason: Int) {}
        fun onError(code: Int) {}
        fun onTunerReopened() {}
        fun onDabAvailabilityChanged() {}
    }

    val isMock: Boolean
    val isDsp: Boolean get() = false
    val hasDabModule: Boolean
    val isMuted: Boolean
    val hasAudioFocus: Boolean

    fun start(listener: Listener)
    fun stop()

    /** Opens the hardware band (AM=0, FM=1, DAB=4). */
    fun openBand(band: Int): Boolean

    fun tuneAnalog(band: Int, frequencyKhz: Int)
    fun tuneDab(station: DabStation)

    /** Direction: true = up/forward, false = down/backward. */
    fun stepAnalog(forward: Boolean)
    fun seekAnalog(forward: Boolean)
    fun scanAnalog(forward: Boolean)
    fun cancelAnalog()

    fun stepDab(forward: Boolean)
    /** Starts (`start = true`) or stops (`start = false`) a hardware DAB+ band scan. */
    fun scanDab(start: Boolean)
    fun queryDabStationList()
    fun setDabServiceFollow(enabled: Boolean)
    fun setDabAnnouncements(flags: Int)
    fun stopDabAnnouncement()

    fun setRdsConfig(flags: Int)
    fun setMute(muted: Boolean)
    fun requestAudioFocus(band: Int): Boolean
    fun abandonAudioFocus()
    /** Synchronizes focus ownership after `Focus.skip()` accepts a focus change. */
    fun setFocusState(held: Boolean, transientLost: Boolean) {}
}
