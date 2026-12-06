package app.mg4dash.system

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import app.mg4dash.BuildConfig

/**
 * The profile at READY (#176, #177, request of 5/12: only after a real stop).
 * - #176: back in the car within a few minutes the head unit did not restart, so no "car start" and no profile.
 *   After a real stop (doors locked meanwhile, or more than [REAL_STOP_MS] out of READY), going READY again applies
 *   the start profile as at a car start; after a short stop nothing is touched.
 * - #177: the car takes the lane aids only in READY and puts its own values back when it gets there. At the first
 *   READY since MG4Dash started, the current profile's car settings are sent again: only those the car does not
 *   have, read back, sent once more if they did not take (ProfileVehicle).
 * A profile chosen by hand during the stop stays.
 * #179: the same moments put the climate back as it was left ([ClimateAtStop]), plus READY already on when MG4Dash
 * starts after the head unit started; the climate while READY is saved when READY ends.
 */
object ProfileAtReady {
    private const val TAG = "Profiles"
    const val REAL_STOP_MS = 3 * 60_000L
    const val WHY = "ready"
    private const val POLL_MS = 2_000L

    enum class Decision { NONE, FIRST_READY, SHORT_STOP, REAL_STOP, READY_AT_START }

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
                // Already READY when MG4Dash started: no profile to catch up (the start applies it), only the climate
                // at the first one after the head unit started (#179)
                if (before == null) { readySeen = true; return Decision.READY_AT_START }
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
        if (app.mg4dash.system.Maintenance.blocks(context, "ProfileAtReady")) return
        if (BuildConfig.MOCK || thread != null) return
        val c = context.applicationContext
        val t = HandlerThread("profile-ready").apply { start() }
        thread = t
        val h = Handler(t.looper)
        val watch = Watch()
        val main = Handler(Looper.getMainLooper())
        var wasReady: Boolean? = null
        var climate: Map<PresetField, Int>? = null
        h.post(object : Runnable {
            override fun run() {
                try {
                    val ready = app.mg4dash.car.ReadyState.ready()
                    val locked = if (ready == false) app.mg4dash.car.CarBridge.doorsLocked() else null
                    val d = watch.step(ready, locked, android.os.SystemClock.elapsedRealtime())
                    // #179: the climate while READY, saved when READY ends
                    if (ready == true) ClimateAtStop.snapshot(app.mg4dash.car.CarBridge.state.value)?.let { climate = it }
                    if (ready == false && wasReady == true) climate?.let { last -> main.post { ClimateAtStop.remember(c, last) } }
                    if (ready != null) wasReady = ready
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
                if (newBoot(c)) ClimateAtStop.arm(c, cur.id, "first READY since the head unit started")
                Log.i(TAG, "READY (first since start): profile ${cur.name} sent again for what the car takes only in READY")
                ProfileVehicle.apply(c, cur.id, null)
                recheckClimate(c)
            }
            Decision.READY_AT_START -> {
                if (!newBoot(c)) return
                if (ClimateAtStop.arm(c, cur.id, "READY when MG4Dash started").isEmpty()) return
                ProfileVehicle.apply(c, cur.id, null)
                recheckClimate(c)
            }
            Decision.SHORT_STOP -> {
                // The car left READY while the profile was being sent: sent again now
                if (ProfileVehicle.resendAtReady == cur.id) {
                    Log.i(TAG, "READY after a short stop: profile ${cur.name} sent again (the car left READY while it was sent)")
                    ProfileVehicle.resendAtReady = null
                    ProfileVehicle.apply(c, cur.id, null)
                    return
                }
                Log.i(TAG, "READY after a short stop (${w.lastStopMs / 1000} s, not locked): profile ${cur.name} kept as it is")
            }
            Decision.REAL_STOP -> {
                val why = if (w.lastStopLocked) "locked" else "${w.lastStopMs / 60_000} min"
                if (manualAt > w.offAt) {
                    Log.i(TAG, "READY after a stop ($why): profile ${cur.name} chosen by hand meanwhile, kept and sent again")
                    ClimateAtStop.arm(c, cur.id, "after a stop, $why")
                    ProfileVehicle.apply(c, cur.id, null)
                    recheckClimate(c)
                    return
                }
                val id = Profiles.startTarget(Profiles.startChoice(c), Profiles.list(c), cur.id)
                ClimateAtStop.arm(c, id ?: cur.id, "after a stop, $why")
                if (id == null) {
                    Log.i(TAG, "READY after a stop ($why): no profile applied (option)")
                    if (ClimateAtStop.pending(c, cur.id).isNotEmpty()) { ProfileVehicle.apply(c, cur.id, null); recheckClimate(c) }
                    return
                }
                Log.i(TAG, "READY after a stop ($why): start profile applied")
                Profiles.manualThisStart = false
                Profiles.switchTo(c, id, Profiles.START)
                PhoneProfile.afterStart(c, id)
                recheckClimate(c)
            }
            Decision.NONE -> {}
        }
    }

    /** The climate put back once per head unit start at most (BOOT_COUNT; MG4Dash restarting while driving: no). */
    private fun newBoot(c: Context): Boolean {
        val boot = try { android.provider.Settings.Global.getInt(c.contentResolver, android.provider.Settings.Global.BOOT_COUNT) } catch (_: Exception) { return true }
        val f = DataFiles.live(c)
        if (f.getInt(BOOT_KEY, -1) == boot) return false
        f.edit().putInt(BOOT_KEY, boot).apply()
        return true
    }

    private const val BOOT_KEY = "clim_at_stop_boot"

    /** #179: the car may turn the climate on after MG4Dash put it back: looked at again, put back once more each time. */
    private fun recheckClimate(c: Context) {
        val main = Handler(Looper.getMainLooper())
        ClimateAtStop.RECHECK_MS.forEach { at ->
            main.postDelayed({
                if (ClimateAtStop.drifted(app.mg4dash.car.CarBridge.state.value)) {
                    Log.i(TAG, "climate changed by the car ${at / 1000} s after READY: put back again")
                    ProfileVehicle.apply(c, Profiles.current(c).id, null)
                }
            }, at)
        }
    }
}
