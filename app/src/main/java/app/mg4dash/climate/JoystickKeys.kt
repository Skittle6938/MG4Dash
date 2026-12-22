package app.mg4dash.climate

import android.os.Handler
import android.os.SystemClock

/**
 * The wheel's joystick while MG4Dash's climate pop-up is open ([ClimatePopup]). A key is taken whole, its press, its
 * repeats and its release, even if the pop-up closes meanwhile: the car acts on the release (the volume did, #255). One
 * pressed before the pop-up opened stays the car's until it is released.
 *
 * Android repeats nothing for a key taken from it: the long press is counted here. The short one acts at the release, so
 * a held key never makes a step first.
 */
internal class JoystickKeys(
    private val handler: () -> Handler, private val taken: () -> Unit, private val act: (code: Int, held: Boolean) -> Unit
) {
    private class Press(var at: Long) { var fired = false; var long: Runnable? = null }
    private val mine = HashMap<Int, Press>()
    private val cars = HashMap<Int, Long>()

    /** A key as it comes in; [taking]: a press now is the pop-up's. True when it is taken: the car never hears of it. */
    @Synchronized fun event(code: Int, down: Boolean, taking: Boolean): Boolean {
        val now = SystemClock.uptimeMillis()
        if (!down) {
            if (cars.remove(code) != null) return false
            val p = mine.remove(code) ?: return false
            p.long?.let { handler().removeCallbacks(it) }
            if (!p.fired) act(code, false)
            return true
        }
        // The same key again: repeated by the wheel while held, or a new press whose last release was lost
        mine[code]?.let { p ->
            if (now - p.at < LOST_MS) { p.at = now; return true }
            p.long?.let { handler().removeCallbacks(it) }
            mine.remove(code)
        }
        cars[code]?.let { at ->
            if (now - at < LOST_MS) { cars[code] = now; return false }
            cars.remove(code)
        }
        if (!taking) { cars[code] = now; return false }
        val p = Press(now)
        val long = Runnable { if (longPress(code, p)) act(code, true) }
        p.long = long
        mine[code] = p
        handler().postDelayed(long, HELD_MS)
        taken()
        return true
    }

    @Synchronized private fun longPress(code: Int, p: Press): Boolean {
        if (mine[code] !== p || p.fired) return false
        p.fired = true
        return true
    }

    /** Pressed before the pop-up opened and still down: the car's. */
    @Synchronized fun isCars(code: Int): Boolean = code in cars

    @Synchronized internal fun resetForTest() { mine.clear(); cars.clear() }

    companion object {
        /** As the stars' long press. */
        const val HELD_MS = 500L
        /** A press this long after the last sign of the same key: its release was lost. */
        const val LOST_MS = 1_500L
    }
}
