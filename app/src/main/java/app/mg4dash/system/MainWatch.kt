package app.mg4dash.system

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * #193 review: when MG4Dash's main thread is blocked for more than [STALL_MS], its stack is written once to the log
 * (an error), so the next freeze tells its cause. Nothing is written otherwise: a tick on the main thread every
 * [TICK_MS], checked from a thread of its own.
 */
object MainWatch {
    private const val TAG = "MainWatch"
    const val TICK_MS = 5_000L
    const val STALL_MS = 10_000L

    @Volatile private var lastTick = 0L
    @Volatile private var started = false

    fun start() {
        if (started) return
        started = true
        val main = Handler(Looper.getMainLooper())
        lastTick = SystemClock.uptimeMillis()
        val tick = object : Runnable {
            override fun run() { lastTick = SystemClock.uptimeMillis(); main.postDelayed(this, TICK_MS) }
        }
        main.post(tick)
        Thread({
            var reported = false
            while (true) {
                try { Thread.sleep(TICK_MS) } catch (_: InterruptedException) { return@Thread }
                val stalled = SystemClock.uptimeMillis() - lastTick
                when (report(stalled, reported)) {
                    Report.WRITE -> {
                        reported = true
                        Log.e(TAG, "main thread blocked for ${stalled / 1000} s, at:\n" + stack(Looper.getMainLooper().thread.stackTrace))
                    }
                    Report.RESET -> { reported = false; Log.w(TAG, "main thread free again") }
                    Report.NONE -> {}
                }
            }
        }, "main-watch").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    enum class Report { NONE, WRITE, RESET }

    /** Written once per stall, longer than [STALL_MS]; said again once it ends (only after a stall was written). */
    internal fun report(stalledMs: Long, reported: Boolean): Report = when {
        stalledMs > STALL_MS && !reported -> Report.WRITE
        stalledMs <= TICK_MS * 2 && reported -> Report.RESET
        else -> Report.NONE
    }

    internal fun stack(frames: Array<StackTraceElement>): String = frames.take(40).joinToString("\n") { "  at $it" }
}
