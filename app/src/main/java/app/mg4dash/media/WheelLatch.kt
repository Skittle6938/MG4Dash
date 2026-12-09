package app.mg4dash.media

import java.util.concurrent.atomic.AtomicReference

/**
 * The last steering wheel key pressed on another app's player, published whole on the main thread and taken back
 * whole on the car's binder thread (C4): the source callback never mixes two presses, and a press is acted on once,
 * by the radio's passage or by the play / pause fallback, never both.
 */
internal class WheelLatch {
    /** [forward]: next / previous, null for volume; [playing]: the app played at the press. */
    data class Press(val app: String, val at: Long, val forward: Boolean?, val playPause: Boolean, val playing: Boolean)

    private val ref = AtomicReference<Press?>(null)

    fun press(p: Press) = ref.set(p)
    fun clear() = ref.set(null)
    /** The app of a press less than [ms] old. */
    fun recent(now: Long, ms: Long): String? = ref.get()?.takeIf { now - it.at < ms }?.app

    /** The car's source back to the radio within 2 s of a press: that press, taken (null when none, or already taken). */
    fun takeBack(srcIsRadio: Boolean, now: Long): Press? =
        ref.get()?.takeIf { srcIsRadio && now - it.at < BACK_MS }?.takeIf { ref.compareAndSet(it, null) }

    /** The play / pause fallback of [p]: true when [p] is still the last press and not taken by the radio's passage. */
    fun takeFallback(p: Press): Boolean = ref.compareAndSet(p, null)

    companion object { const val BACK_MS = 2_000L }
}
