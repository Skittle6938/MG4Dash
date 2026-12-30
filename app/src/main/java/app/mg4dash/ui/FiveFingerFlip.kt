package app.mg4dash.ui

import android.os.SystemClock
import android.view.MotionEvent

/**
 * Five-finger touch on a 16:9 home layout (#273): flips the 16:9 main card between left and right
 * placement without restarting the embedded app.
 */
class FiveFingerFlip(
    private val enabled: () -> Boolean,
    private val onFlip: () -> Unit,
    private val clock: () -> Long = { SystemClock.uptimeMillis() },
) {
    private var done = false
    private var lastFlipAt = -COOLDOWN_MS

    fun reset() { done = false }

    /** True: the event belongs to the gesture. [cancel] then takes the touch back from the widgets. */
    fun onTouch(ev: MotionEvent, cancel: (MotionEvent) -> Unit): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> done = false
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!done && ev.pointerCount >= 5 && enabled()) {
                    done = true
                    MotionEvent.obtain(ev).also {
                        it.action = MotionEvent.ACTION_CANCEL
                        cancel(it)
                        it.recycle()
                    }
                    val now = clock()
                    if (now - lastFlipAt >= COOLDOWN_MS) {
                        lastFlipAt = now
                        onFlip()
                    }
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val consumed = done
                done = false
                return consumed
            }
        }
        return done
    }

    companion object {
        const val COOLDOWN_MS = 600L
    }
}
