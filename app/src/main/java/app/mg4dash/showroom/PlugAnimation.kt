package app.mg4dash.showroom

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The same cable overlay on the dashboard card and on the Vehicle page. */
internal class PlugAnimation(
    private val car: CarImage,
    private val dashScale: Float,
    private val onFrame: (flowSinceMs: Long?) -> Unit = {},
) {
    private val layer by lazy { PlugLayer(car.context) }
    private val timeline by lazy { PlugData.get(car.context).let { PlugTimeline(it.rest, it.dock, it.frameTimes) } }
    private val scope = MainScope()
    private var loading: Job? = null
    private var requested: Pair<PaintShop.View, PlugMode>? = null
    private var artwork: PlugLayer.Artwork? = null
    private var state: PlugState? = null
    private var flowStartedAt: Long? = null
    private val ticker = Runnable { tick() }

    init {
        car.overlay = { canvas, bitmap, config ->
            val key = requested
            val art = artwork
            if (key?.first == config.view && art != null) {
                val now = SystemClock.uptimeMillis()
                val phase = timeline.phase(now)
                layer.draw(canvas, car.box, bitmap, config.view, config.paint, key.second, art, phase,
                    flowSince(now, phase), dashScale)
            }
        }
    }

    fun update(next: PlugState) {
        if (next.connected == null || next == state) return
        val previous = state
        if (!next.connected) {
            if (previous != null) stop()
            state = next
            timeline.update(false, SystemClock.uptimeMillis())
            return
        }
        val now = SystemClock.uptimeMillis()
        if (!next.flowing) flowStartedAt = null
        else if (previous?.flowing != true || previous.mode != next.mode) {
            // Opening an already plugged-in view shows the current at full brightness.
            flowStartedAt = if (previous == null) now - PlugTimeline.SETTLED_MS else now
        }
        state = next
        timeline.update(true, now)
        pictureChanged()
    }

    /** A view switch loads the same phase in the other perspective. */
    fun pictureChanged() {
        val next = state?.takeIf { it.connected == true } ?: return
        val view = car.shown?.view ?: return
        val key = view to next.mode
        if (requested != key) {
            loading?.cancel()
            requested = key
            artwork = null
            val needsFilm = !timeline.filmDone(SystemClock.uptimeMillis())
            loading = scope.launch {
                artwork = withContext(Dispatchers.Default) { layer.load(view, next.mode, needsFilm) }
                tick()
            }
        }
        tick()
    }

    private fun flowSince(now: Long, phase: PlugTimeline.Phase): Long? =
        if (phase is PlugTimeline.Phase.Docked) flowStartedAt?.let { minOf(now - it, phase.sinceMs) } else null

    private fun tick() {
        car.removeCallbacks(ticker)
        val now = SystemClock.uptimeMillis()
        val art = artwork
        if (timeline.waiting && art != null && car.settled) {
            if (art.hasFilm) timeline.begin(now) else timeline.skip(now)
        }
        val phase = timeline.phase(now)
        val flow = flowSince(now, phase)
        onFrame(flow.takeIf { art != null && car.settled })
        car.invalidate()
        if (art == null) return
        if (timeline.filmDone(now) && (art.film != null || art.rimFilm != null)) {
            artwork = art.copy(film = null, rimFilm = null)
        }
        when {
            !car.settled || phase !is PlugTimeline.Phase.Docked -> car.postDelayed(ticker, 16)
            flow != null -> car.postDelayed(ticker, if (PlugLayer.settling(flow / 1000f)) 16 else 33)
        }
    }

    fun stop() {
        if (state == null) return
        loading?.cancel()
        loading = null
        car.removeCallbacks(ticker)
        requested = null
        artwork = null
        state = null
        flowStartedAt = null
        timeline.reset()
        onFrame(null)
        car.invalidate()
    }
}
