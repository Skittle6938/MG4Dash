package app.mg4dash.media

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single source of truth for the car's active audio source code and media-session playback state.
 * Fed by `MediaHub` (via SAIC `registerAudioSourceChange` + `MediaSessionManager`), and consumed by
 * `ClusterOverlay` so it no longer polls `getCurrentSource()` / `getActiveSessions()` every 500 ms.
 */
object CarAudioSourceCoordinator {
    data class ActiveSourceState(
        val carSourceCode: Int? = null,
        val activePackage: String = "",
        val otherSessionPlaying: Boolean = false,
        val projecting: Boolean = false,
        val carSourceUpdatedAtMs: Long = 0L,
        val sessionUpdatedAtMs: Long = 0L,
    )

    private val _state = MutableStateFlow(ActiveSourceState())
    val state: StateFlow<ActiveSourceState> = _state.asStateFlow()

    fun updateCarSource(code: Int?, nowMs: Long = android.os.SystemClock.elapsedRealtime()) {
        val cur = _state.value
        if (cur.carSourceCode == code && cur.carSourceUpdatedAtMs > 0L) return
        _state.value = cur.copy(carSourceCode = code, carSourceUpdatedAtMs = nowMs)
    }

    fun updateSession(
        activePackage: String,
        otherSessionPlaying: Boolean,
        projecting: Boolean,
        nowMs: Long = android.os.SystemClock.elapsedRealtime(),
    ) {
        val cur = _state.value
        if (cur.sessionUpdatedAtMs > 0L &&
            cur.activePackage == activePackage &&
            cur.otherSessionPlaying == otherSessionPlaying &&
            cur.projecting == projecting
        ) return
        _state.value = cur.copy(
            activePackage = activePackage,
            otherSessionPlaying = otherSessionPlaying,
            projecting = projecting,
            sessionUpdatedAtMs = nowMs,
        )
    }

    fun resetForTest() {
        _state.value = ActiveSourceState()
    }
}
