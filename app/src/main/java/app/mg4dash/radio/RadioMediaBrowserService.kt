package app.mg4dash.radio

import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.service.media.MediaBrowserService
import app.mg4dash.radio.core.Names
import app.mg4dash.radio.model.RadioBands
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Standard Android MediaBrowserService exposing MG4Dash's integrated RadioEngine
 * via a MediaSession (used by Android, SystemUI, and bridge services).
 */
class RadioMediaBrowserService : MediaBrowserService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var session: MediaSession

    override fun onCreate() {
        super.onCreate()
        if (app.mg4dash.system.Maintenance.on(this)) {
            app.mg4dash.system.Log.i("RadioMBS", "skipped in maintenance mode")
            return
        }
        RadioEngine.start(this)
        session = MediaSession(this, "MG4DashRadio").apply {
            setExtras(Bundle().apply { putBoolean("radiodash.set_band", true) })
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { RadioEngine.play() }
                override fun onPause() { RadioEngine.pause() }
                override fun onSkipToNext() { RadioEngine.nextStation() }
                override fun onSkipToPrevious() { RadioEngine.previousStation() }
                override fun onFastForward() { RadioEngine.seek(true) }
                override fun onRewind() { RadioEngine.seek(false) }
                override fun onCustomAction(action: String, extras: Bundle?) {
                    when (action) {
                        "__ACTION_NEXT_SOURCE__" -> RadioEngine.nextBand()
                        "__ACTION_PREV_SOURCE__" -> RadioEngine.prevBand()
                        "__ACTION_SET_BAND__" -> {
                            val b = when (extras?.getString("band")?.uppercase()) {
                                "DAB" -> RadioBands.DAB
                                "AM" -> RadioBands.AM
                                else -> RadioBands.FM
                            }
                            RadioEngine.setBand(b)
                        }
                    }
                }
            })
            isActive = true
        }
        sessionToken = session.sessionToken
        scope.launch {
            RadioEngine.state.collect { publishState(it) }
        }
    }

    private fun publishState(s: RadioSnapshot) {
        session.isActive = s.playing || s.hasFocus
        val pb = PlaybackState.Builder()
            .setState(if (s.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, 0L, 1f)
            .setActions(
                PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_FAST_FORWARD or
                    PlaybackState.ACTION_REWIND
            )
            .build()
        session.setPlaybackState(pb)
        val freq = if (s.isAnalog && s.frequencyKhz > 0) {
            "${Names.frequency(s.frequencyKhz, s.band == RadioBands.AM)} ${Names.unit(s.band == RadioBands.AM)}"
        } else s.channelLabel
        val md = MediaMetadata.Builder()
            .apply {
                if (s.band == RadioBands.DAB) {
                    putString(MediaMetadata.METADATA_KEY_AUTHOR, "DAB")
                    putString(MediaMetadata.METADATA_KEY_TITLE, s.displayName.ifBlank { freq })
                    putString(MediaMetadata.METADATA_KEY_ARTIST, s.dabDls)
                } else if (s.band == RadioBands.FM) {
                    val isA9 = app.mg4dash.system.Firmware.family == app.mg4dash.system.Firmware.Family.A9
                    val freqTitle = if (s.frequencyKhz > 0) "FM ${Names.frequency(s.frequencyKhz, false)}" else s.displayName
                    val stationLabel = if (s.stationName.isNotBlank()) s.displayName else ""
                    putString(MediaMetadata.METADATA_KEY_TITLE, freqTitle)
                    putString(MediaMetadata.METADATA_KEY_ARTIST, stationLabel.ifBlank { s.fmRadioText }.ifBlank { if (isA9) freq else "" })
                    putString(MediaMetadata.METADATA_KEY_ALBUM, s.fmRadioText)
                } else {
                    val isA9 = app.mg4dash.system.Firmware.family == app.mg4dash.system.Firmware.Family.A9
                    val freqTitle = if (s.frequencyKhz > 0) "AM ${Names.frequency(s.frequencyKhz, true)}" else s.displayName
                    val stationLabel = if (s.stationName.isNotBlank()) s.displayName else ""
                    putString(MediaMetadata.METADATA_KEY_TITLE, freqTitle)
                    putString(MediaMetadata.METADATA_KEY_ARTIST, stationLabel.ifBlank { if (isA9) freq else "" })
                    putString(MediaMetadata.METADATA_KEY_ALBUM, "")
                }
            }
            .putString("radiodash.art_kind", if (s.artIsLogo) "logo" else "slide")
            .apply {
                if (s.art != null && !s.art.isRecycled) putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, s.art)
            }
            .build()
        session.setMetadata(md)
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot? =
        if (app.mg4dash.system.Maintenance.on(this)) null else BrowserRoot("mg4dash_radio_root", null)

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowser.MediaItem>>) {
        result.sendResult(mutableListOf())
    }

    override fun onDestroy() {
        scope.cancel()
        if (::session.isInitialized) session.release()
        super.onDestroy()
    }
}
