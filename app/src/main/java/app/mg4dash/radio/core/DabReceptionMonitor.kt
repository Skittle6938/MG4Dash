package app.mg4dash.radio.core

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import app.mg4dash.system.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicInteger

/**
 * Reads SAIC/YFVE `radio_hw_resp` frames from logcat on a dedicated daemon thread
 * (car only, never on emulator) while a separate HandlerThread drives periodic
 * [DabFallback.Machine.tick] probes so `br.readLine()` never blocks the tick loop.
 */
class DabReceptionMonitor(
    private val onFallbackAction: (action: Int) -> Unit,
    private val onSignalChanged: () -> Unit,
    private val isPlaying: () -> Boolean,
) {
    private val lock = Any()
    private val machine = DabFallback.Machine()
    private val generation = AtomicInteger(0)
    private var tickThread: HandlerThread? = null
    private var tickHandler: Handler? = null
    private var readerThread: Thread? = null
    @Volatile private var running = false
    @Volatile private var proc: Process? = null
    @Volatile private var lastQuality = -1
    @Volatile private var lastStatus = -1

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val act = synchronized(lock) { machine.tick(SystemClock.elapsedRealtime(), isPlaying()) }
            if (act != DabFallback.NONE) onFallbackAction(act)
            tickHandler?.postDelayed(this, 2_000L)
        }
    }

    fun onTuned() {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) { machine.tuned(now) }
        Signal.reset(now)
    }

    fun onFellBackToFm() = synchronized(lock) { machine.fellBack(SystemClock.elapsedRealtime()) }
    fun onNoFmAvailable() = synchronized(lock) { machine.noFmAt(SystemClock.elapsedRealtime()) }
    fun onUserTook() = synchronized(lock) { machine.userTook() }

    @Synchronized fun setActive(active: Boolean) {
        if (active == running) return
        if (active) start() else stop()
    }

    private fun start() {
        val gen = generation.incrementAndGet()
        running = true
        Signal.reset(SystemClock.elapsedRealtime())
        val ht = HandlerThread("mg4-dab-tick").apply { start() }
        tickThread = ht
        val h = Handler(ht.looper)
        tickHandler = h
        h.postDelayed(tickRunnable, 2_000L)

        val rt = Thread({ readLoop(gen) }, "mg4-dab-logcat").apply {
            isDaemon = true
            start()
        }
        readerThread = rt
        Log.i(TAG, "DAB reception monitor started")
    }

    private fun stop() {
        generation.incrementAndGet()
        running = false
        tickHandler?.removeCallbacksAndMessages(null)
        tickThread?.quitSafely()
        tickThread = null
        tickHandler = null
        try { proc?.destroy() } catch (_: Throwable) {}
        proc = null
        readerThread?.interrupt()
        readerThread = null
        Log.i(TAG, "DAB reception monitor stopped")
    }

    private fun readLoop(gen: Int) {
        var backoffMs = 10_000L
        while (running && generation.get() == gen) {
            try {
                val p = ProcessBuilder("logcat", "-b", "main", "-v", "time", "-T", "1", "radio_hw_resp:I", "*:S")
                    .redirectErrorStream(true)
                    .start()
                proc = p
                var skipFirst = true
                BufferedReader(InputStreamReader(p.inputStream)).use { br ->
                    while (running && generation.get() == gen) {
                        val line = br.readLine() ?: break
                        val f = Reception.frame(line) ?: continue
                        if (skipFirst) {
                            // Ignore the potentially stale frame replayed by `logcat -T 1`.
                            skipFirst = false
                            continue
                        }
                        backoffMs = 10_000L
                        val now = SystemClock.elapsedRealtime()
                        Signal.frame(f, now)
                        if (f[0] == 0x01) {
                            synchronized(lock) { machine.tuned(now) }
                        } else if (f[0] == 0x0c) {
                            val q = if (f.size > 1) f[1] else 0
                            val st = if (f.size > 2) f[2] else 0
                            if (q != lastQuality || st != lastStatus) {
                                lastQuality = q
                                lastStatus = st
                                onSignalChanged()
                            }
                            val act = synchronized(lock) { machine.frame(q, st, now, isPlaying()) }
                            if (act != DabFallback.NONE) onFallbackAction(act)
                        }
                    }
                }
            } catch (t: Throwable) {
                if (running && generation.get() == gen) Log.w(TAG, "readLoop: ${t.message}")
            } finally {
                try { proc?.destroy() } catch (_: Throwable) {}
                proc = null
            }
            if (running && generation.get() == gen) {
                try {
                    Thread.sleep(backoffMs)
                } catch (_: InterruptedException) {
                    break
                }
                backoffMs = (backoffMs * 2L).coerceAtMost(MAX_BACKOFF_MS)
            }
        }
    }

    companion object {
        private const val TAG = "DabReception"
        private const val MAX_BACKOFF_MS = 5L * 60L * 1000L
    }
}
