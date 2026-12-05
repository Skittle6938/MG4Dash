package app.mg4dash.system

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import app.mg4dash.BuildConfig

/**
 * The profile at READY (#176, #177, owner 5/12: only after a real stop).
 * - #176: back in the car within a few minutes the head unit did not restart, so no "car start" and no profile.
 *   After a real stop (doors locked meanwhile, or more than [REAL_STOP_MS] out of READY), going READY again applies
 *   the start profile as at a car start; after a short stop nothing is touched.
 * - #177: the car takes the lane aids only in READY and puts its own values back when it gets there. At the first
 *   READY since MG4Dash started, the current profile's car settings are sent again: only those the car does not
 *   have, read back, sent once more if they did not take (ProfileVehicle).
 * A profile chosen by hand during the stop stays.
 */
object ProfileAtReady {
    private const val TAG = "Profiles"
    const val REAL_STOP_MS = 3 * 60_000L
    const val WHY = "ready"
    private const val POLL_MS = 2_000L

    enum class Decision { NONE, FIRST_READY, SHORT_STOP, REAL_STOP }

    /** READY's transitions, by themselves (tests). */
    class Watch {
        private var was: Boolean? = null
        private var readySeen = false
        var offAt = 0L; private set
        private var lockedDuringStop = false
        /** Length of the last stop, for the log. */
        var lastStopMs = 0L; private set
        var lastStopLocked = false; private set

        fun step(ready: Boolean?, locked: Boolean?, now: Long): Decision {
            if (ready == null) return Decision.NONE
            val before = was
            was = ready
            if (!ready) {
                if (before != false) { offAt = now; lockedDuringStop = false }
                if (locked == true) lockedDuringStop = true
                return Decision.NONE
            }
            if (before != false) {
                // Already READY when MG4Dash started (restarted while driving): nothing to catch up
                if (before == null) readySeen = true
                return Decision.NONE
            }
            if (!readySeen) { readySeen = true; return Decision.FIRST_READY }
            lastStopMs = now - offAt
            lastStopLocked = lockedDuringStop
            return if (lockedDuringStop || lastStopMs >= REAL_STOP_MS) Decision.REAL_STOP else Decision.SHORT_STOP
        }
    }

    /** When a profile was last chosen by hand (Settings, the tile, a star), elapsed realtime. */
    @Volatile var manualAt = 0L

    private var thread: HandlerThread? = null

    fun start(context: Context) {
        if (BuildConfig.MOCK || thread != null) return
        val c = context.applicationContext
        val t = HandlerThread("profile-ready").apply { start() }
        thread = t
        val h = Handler(t.looper)
        val watch = Watch()
        val main = Handler(Looper.getMainLooper())
        h.post(object : Runnable {
            override fun run() {
                try {
                    val ready = app.mg4dash.car.ReadyState.ready()
                    val locked = if (ready == false) app.mg4dash.car.CarBridge.doorsLocked() else null
                    val d = watch.step(ready, locked, android.os.SystemClock.elapsedRealtime())
                    if (d != Decision.NONE) main.post { act(c, d, watch) }
                } catch (e: Exception) { Log.w(TAG, "ready watch: ${e.message}") }
                h.postDelayed(this, POLL_MS)
            }
        })
    }

    internal fun act(c: Context, d: Decision, w: Watch) {
        val cur = Profiles.current(c)
        when (d) {
            Decision.FIRST_READY -> {
                Log.i(TAG, "READY (first since start): profile ${cur.name} sent again for what the car takes only in READY")
                ProfileVehicle.apply(c, cur.id, null)
            }
            Decision.SHORT_STOP ->
                Log.i(TAG, "READY after a short stop (${w.lastStopMs / 1000} s, not locked): profile ${cur.name} kept as it is")
            Decision.REAL_STOP -> {
                val why = if (w.lastStopLocked) "locked" else "${w.lastStopMs / 60_000} min"
                if (manualAt > w.offAt) {
                    Log.i(TAG, "READY after a stop ($why): profile ${cur.name} chosen by hand meanwhile, kept and sent again")
                    ProfileVehicle.apply(c, cur.id, null)
                    return
                }
                val id = Profiles.startTarget(Profiles.startChoice(c), Profiles.list(c), cur.id)
                if (id == null) { Log.i(TAG, "READY after a stop ($why): no profile applied (option)"); return }
                Log.i(TAG, "READY after a stop ($why): start profile applied")
                Profiles.manualThisStart = false
                Profiles.switchTo(c, id, Profiles.START)
                PhoneProfile.afterStart(c, id)
            }
            Decision.NONE -> {}
        }
    }
}
