package app.mg4dash.system

import android.os.SystemClock

/**
 * Phase 4a (09/12): where the start spends the main thread, in the log on each start. [mark] logs the time since the
 * previous mark when it is long enough to drop frames, and its time since the process started, so the next start on
 * the car says which step holds the home's first frame back. Nothing else: no file, no setting.
 */
object StartTimes {
    private const val TAG = "StartTimes"
    /** A step this long or more is logged (one frame at 60 Hz). */
    internal const val SLOW_MS = 16L
    @Volatile private var last = 0L

    fun mark(step: String) {
        val now = SystemClock.uptimeMillis()
        val prev = last.takeIf { it > 0 } ?: android.os.Process.getStartUptimeMillis()
        last = now
        val took = now - prev
        if (took >= SLOW_MS) Log.i(TAG, "$step: $took ms (${now - android.os.Process.getStartUptimeMillis()} ms since the process started)")
    }
}
