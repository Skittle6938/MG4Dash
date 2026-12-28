package app.mg4dash.radio.core

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import app.mg4dash.system.Log
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Reads SAIC/YFVE `radio_hw_resp` frames from logcat off the UI thread (car only, never on emulator)
 * to feed DAB+ signal quality bars ([Signal]) and Auto FM fallback ([DabFallback]).
 * Runs only while the Radio page is visible on DAB+ OR Auto FM is enabled.
 */
class DabReceptionMonitor(
    private val onFallbackAction: (action: Int) -> Unit,
    private val onSignalChanged: () -> Unit,
    private val isPlaying: () -> Boolean,
) {
    private val machine = DabFallback.Machine()
    private var thread: HandlerThread? = null
    private var worker: Handler? = null
    @Volatile private var running = false
    @Volatile private var proc: Process? = null
    @Volatile private var lastQuality = -1
    @Volatile private var lastStatus = -1

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val act = machine.tick(SystemClock.elapsedRealtime(), isPlaying())
            if (act != DabFallback.NONE) onFallbackAction(act)
            worker?.postDelayed(this, 2_000L)
        }
    }

    fun onTuned() {
        val now = SystemClock.elapsedRealtime()
        machine.tuned(now)
        Signal.reset(now)
    }

    fun onFellBackToFm() = machine.fellBack(SystemClock.elapsedRealtime())
    fun onNoFmAvailable() = machine.noFmAt(SystemClock.elapsedRealtime())
    fun onUserTook() = machine.userTook()

    @Synchronized fun setActive(active: Boolean) {
        if (active == running) return
        if (active) start() else stop()
    }

    private fun start() {
        running = true
        Signal.reset(SystemClock.elapsedRealtime())
        val ht = HandlerThread("mg4-dab-reception").apply { start() }
        thread = ht
        val h = Handler(ht.looper)
        worker = h
        h.postDelayed(tickRunnable, 2_000L)
        h.post { readLoop() }
        Log.i(TAG, "DAB reception monitor started")
    }

    private fun stop() {
        running = false
        worker?.removeCallbacksAndMessages(null)
        try { proc?.destroy() } catch (_: Throwable) {}
        proc = null
        thread?.quitSafely()
        thread = null
        worker = null
        Log.i(TAG, "DAB reception monitor stopped")
    }

    private fun readLoop() {
        var restarts = 0
        while (running && restarts < 5) {
            try {
                val p = ProcessBuilder("logcat", "-v", "time", "-s", "radio_hw_resp", "-T", "1")
                    .redirectErrorStream(true)
                    .start()
                proc = p
                BufferedReader(InputStreamReader(p.inputStream)).use { br ->
                    while (running) {
                        val line = br.readLine() ?: break
                        val f = Reception.frame(line) ?: continue
                        val now = SystemClock.elapsedRealtime()
                        Signal.frame(f, now)
                        if (f[0] == 0x0c) {
                            val q = if (f.size > 1) f[1] else 0
                            val st = if (f.size > 2) f[2] else 0
                            if (q != lastQuality || st != lastStatus) {
                                lastQuality = q
                                lastStatus = st
                                onSignalChanged()
                            }
                            val act = machine.frame(q, st, now, isPlaying())
                            if (act != DabFallback.NONE) onFallbackAction(act)
                        }
                    }
                }
            } catch (t: Throwable) {
                if (running) Log.w(TAG, "readLoop: ${t.message}")
            } finally {
                try { proc?.destroy() } catch (_: Throwable) {}
                proc = null
            }
            if (running) {
                restarts++
                try { Thread.sleep(3_000L) } catch (_: InterruptedException) { break }
            }
        }
    }

    companion object {
        private const val TAG = "DabReception"
    }
}
