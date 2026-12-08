package app.mg4dash.system

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * #193 review: when MG4Dash's main thread is blocked for more than [STALL_MS], its stack is written once to the log
 * (an error), so the next freeze tells its cause. Nothing is written otherwise: a tick on the main thread every
 * [TICK_MS], checked from a thread of its own.
 *
 * 08/12: blocked for more than [ALERT_MS] while MG4Dash is the home (not in maintenance) and the screen is on, MG4Dash
 * Rescue is asked to check at once (once per stall), instead of at its next 5 min watch. The rescue decides with its own
 * two pings: nothing is put back on MG4Dash's word alone.
 */
object MainWatch {
    private const val TAG = "MainWatch"
    const val TICK_MS = 5_000L
    const val STALL_MS = 10_000L
    /** Longer than any legitimate stall (start, a picture decoded): only a freeze. */
    const val ALERT_MS = 20_000L
    const val ACTION_CHECK = "app.mg4dash.rescue.CHECK"

    @Volatile private var lastTick = 0L
    @Volatile private var started = false

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        lastTick = SystemClock.uptimeMillis()
        val tick = object : Runnable {
            override fun run() { lastTick = SystemClock.uptimeMillis(); main.postDelayed(this, TICK_MS) }
        }
        main.post(tick)
        Thread({
            var reported = false
            val alarm = Alarm()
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
                if (alarm.step(stalled, { home(app) }, { screenOn(app) })) tellRescue(app, stalled)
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

    /** The rescue told once per stall longer than [ALERT_MS], as the home with the screen on; again only after it ended. */
    internal class Alarm {
        private var told = false
        fun step(stalledMs: Long, home: () -> Boolean, screenOn: () -> Boolean): Boolean {
            if (stalledMs <= TICK_MS * 2) { told = false; return false }
            if (told || stalledMs <= ALERT_MS) return false
            if (!home() || !screenOn()) return false
            told = true
            return true
        }
    }

    /** MG4Dash is the home, not in maintenance: the word it told the rescue. */
    private fun home(c: Context): Boolean = try {
        android.provider.Settings.Global.getString(c.contentResolver, HomeSwitcher.KEY_HOME) == "1" && !Prefs(c).valetMode
    } catch (_: Exception) { false }

    private fun screenOn(c: Context): Boolean = try {
        c.getSystemService(android.os.PowerManager::class.java).isInteractive
    } catch (_: Exception) { false }

    /** An explicit broadcast: an older rescue runs its usual check on demand (the same two pings). */
    internal fun alert(): Intent = Intent(ACTION_CHECK).setPackage(Rescue.PKG)
        .putExtra("mode", "watch").putExtra("delay_ms", 0L).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)

    private fun tellRescue(c: Context, stalled: Long) {
        Log.w(TAG, "main thread blocked for ${stalled / 1000} s as the home: the rescue asked to check now")
        try { c.sendBroadcast(alert()) } catch (e: Exception) { Log.w(TAG, "rescue: ${e.message}") }
    }

    internal fun stack(frames: Array<StackTraceElement>): String = frames.take(40).joinToString("\n") { "  at $it" }
}
