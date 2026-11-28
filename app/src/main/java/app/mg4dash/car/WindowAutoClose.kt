package app.mg4dash.car

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log

/**
 * "Close the windows when leaving the car" (Settings › Windows): [WindowAutoCloseTrigger] fed every second with READY,
 * the lever and the speed, then [CarWindows.all] closes them, with a beep each second of the delay. The doors may be
 * locked afterwards. A wake lock keeps the head unit awake while the windows move as the car switches off.
 */
object WindowAutoClose {
    private const val TAG = "Windows"
    private const val TICK_MS = 1_000L
    private const val BEEP_MS = 150
    private const val WAKE_MS = CarWindows.COURSE_MAX_MS + 20_000L

    const val KEY_ENABLED = "win_autoclose"
    private const val KEY_SPEED_ON = "win_autoclose_speed_on"
    private const val KEY_SPEED = "win_autoclose_speed_kmh"
    private const val KEY_TIME_ON = "win_autoclose_time_on"
    private const val KEY_TIME = "win_autoclose_time_min"
    private const val KEY_BOTH = "win_autoclose_both"
    private const val KEY_DELAY = "win_autoclose_delay_s"
    private const val KEY_BEEP = "win_autoclose_beep"
    private const val KEY_BEEP_VOLUME = "win_autoclose_beep_volume"
    const val VOLUME_MIN = 10
    const val VOLUME_MAX = 100
    const val VOLUME_STEP = 5
    const val VOLUME_DEFAULT = 80
    private const val KEY_LOCK = "win_autoclose_lock"
    private const val KEY_LAST = "win_autoclose_last"
    private const val KEY_LAST_AT = "win_autoclose_last_at"

    enum class Result { DONE, PARTIAL, CANCELLED }

    data class Settings(val enabled: Boolean, val speedOn: Boolean, val speedKmh: Int, val timeOn: Boolean, val timeMin: Int,
                        val both: Boolean, val delayS: Int, val beep: Boolean, val lock: Boolean, val beepVolume: Int = VOLUME_DEFAULT) {
        fun arming() = WindowAutoCloseTrigger.Arming(speedKmh = speedKmh.toFloat().takeIf { speedOn }, afterMs = (timeMin * 60_000L).takeIf { timeOn }, requireBoth = both)
    }

    private var appContext: Context? = null
    private val worker: Handler by lazy { Handler(HandlerThread("MG4WinClose").apply { start() }.looper) }
    private val trigger = WindowAutoCloseTrigger()
    private val gear = WindowAutoCloseTrigger.GearFilter()
    /** While a close is pending: the driver's window and door as they were when it was set. */
    private var windowAtPending: Float? = null
    private var doorAtPending: Boolean? = null
    private var lastReady: Boolean? = null
    private var running = false
    private var tone: ToneGenerator? = null
    private var wake: PowerManager.WakeLock? = null

    private fun prefs(c: Context) = app.mg4dash.system.Prefs(c).raw

    fun settings(c: Context): Settings = prefs(c).let { p ->
        Settings(
            enabled = p.getBoolean(KEY_ENABLED, false),
            speedOn = p.getBoolean(KEY_SPEED_ON, true), speedKmh = p.getInt(KEY_SPEED, 20).coerceIn(WindowAutoCloseTrigger.SPEED_MIN_KMH, WindowAutoCloseTrigger.SPEED_MAX_KMH),
            timeOn = p.getBoolean(KEY_TIME_ON, true), timeMin = p.getInt(KEY_TIME, 5).coerceIn(WindowAutoCloseTrigger.TIME_MIN_MIN, WindowAutoCloseTrigger.TIME_MAX_MIN),
            both = p.getBoolean(KEY_BOTH, false),
            delayS = p.getInt(KEY_DELAY, WindowAutoCloseTrigger.DELAY_DEFAULT_S).coerceIn(WindowAutoCloseTrigger.DELAY_MIN_S, WindowAutoCloseTrigger.DELAY_MAX_S),
            beep = p.getBoolean(KEY_BEEP, true), lock = p.getBoolean(KEY_LOCK, false),
            beepVolume = p.getInt(KEY_BEEP_VOLUME, VOLUME_DEFAULT).coerceIn(VOLUME_MIN, VOLUME_MAX),
        )
    }

    fun save(c: Context, s: Settings) {
        prefs(c).edit().putBoolean(KEY_ENABLED, s.enabled).putBoolean(KEY_SPEED_ON, s.speedOn).putInt(KEY_SPEED, s.speedKmh)
            .putBoolean(KEY_TIME_ON, s.timeOn).putInt(KEY_TIME, s.timeMin).putBoolean(KEY_BOTH, s.both).putInt(KEY_DELAY, s.delayS)
            .putBoolean(KEY_BEEP, s.beep).putBoolean(KEY_LOCK, s.lock).putInt(KEY_BEEP_VOLUME, s.beepVolume.coerceIn(VOLUME_MIN, VOLUME_MAX)).apply()
        // A new volume: the next beep uses it
        worker.post { try { tone?.release() } catch (_: Exception) { }; tone = null }
        apply(c)
    }

    /** The last close (or cancel) and its wall-clock time, null if none yet. */
    fun last(c: Context): Pair<Result, Long>? {
        val p = prefs(c)
        val r = p.getString(KEY_LAST, null)?.let { runCatching { Result.valueOf(it) }.getOrNull() } ?: return null
        return r to p.getLong(KEY_LAST_AT, 0L)
    }

    /** At start and after each change of the settings: watches or stops watching. */
    fun apply(c: Context) {
        appContext = c.applicationContext
        val s = settings(c)
        worker.post {
            trigger.arming = s.arming(); trigger.delayMs = s.delayS * 1000L
            if (s.enabled && !running) { running = true; lastReady = null; Log.i(TAG, "auto close: watching"); worker.post(tick) }
            else if (!s.enabled && running) { running = false; worker.removeCallbacks(tick); if (trigger.cancelPending()) record(Result.CANCELLED); Log.i(TAG, "auto close: off") }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val c = appContext ?: return
            val now = SystemClock.elapsedRealtime()
            val ready = try { ReadyState.ready() } catch (_: Exception) { null }
            val park = gear.feed(try { ReadyState.gearRaw() } catch (_: Exception) { null })
            if (ready != null && ready != lastReady) {
                val o = if (ready) trigger.onReady(now) else trigger.onReadyLost(now, park)
                if (lastReady != null || !ready) Log.i(TAG, "auto close: READY ${if (ready) "on" else "off"} (P $park) → $o")
                if (o == WindowAutoCloseTrigger.Outcome.PENDING) {
                    holdAwake(c); Log.i(TAG, "auto close in ${trigger.delayMs / 1000} s")
                    windowAtPending = CarWindows.readDriver(); doorAtPending = VehicleServiceWindows.driverDoorOpen()
                }
                if (o == WindowAutoCloseTrigger.Outcome.CANCELLED) { record(Result.CANCELLED); release() }
                lastReady = ready
            }
            val pending = trigger.dueAt != null
            // The driver back during the delay (WinClose 1.3): starting the car, a window switch, the door opened again
            if (pending) {
                val why = when {
                    VehicleServiceWindows.ignition() == VehicleServiceWindows.IGNITION_CRANK -> "car starting"
                    trigger.windowMovedByHand(windowAtPending, CarWindows.readDriver()) -> "a window switch pressed"
                    doorAtPending == false && VehicleServiceWindows.driverDoorOpen() == true -> "the door opened again"
                    else -> null
                }
                if (why != null) {
                    trigger.cancelPending(); Log.i(TAG, "auto close: cancelled ($why)"); record(Result.CANCELLED); release()
                    worker.postDelayed(this, TICK_MS); return
                }
                // The door closing after being open: from now on a new opening cancels
                if (doorAtPending == null || doorAtPending == true) doorAtPending = VehicleServiceWindows.driverDoorOpen()?.takeIf { !it } ?: doorAtPending
            }
            val o = trigger.onTick(now, CarBridge.state.value.speedKmh, if (pending) park else null)
            when (o) {
                WindowAutoCloseTrigger.Outcome.ARMED -> Log.i(TAG, "auto close: armed")
                WindowAutoCloseTrigger.Outcome.CANCELLED -> { Log.i(TAG, "auto close: cancelled (lever out of P)"); record(Result.CANCELLED); release() }
                WindowAutoCloseTrigger.Outcome.CLOSE -> close(c)
                // Countdown and beep only while the option is on (this loop only runs then)
                else -> if (trigger.dueAt != null && settings(c).enabled && settings(c).beep) beep(settings(c).beepVolume)
            }
            worker.postDelayed(this, TICK_MS)
        }
    }

    /** Tests: what locks the doors after the close. */
    @androidx.annotation.VisibleForTesting internal var locker: () -> Unit = { CarBridge.lockDoors() }

    @androidx.annotation.VisibleForTesting internal fun close(c: Context) {
        Log.i(TAG, "auto close: closing the windows")
        val lock = settings(c).lock
        CarWindows.all(open = false, origin = "auto close") { ok ->
            if (lock) locker()
            record(if (ok) Result.DONE else Result.PARTIAL)
            release()
        }
    }

    private fun record(r: Result) {
        val c = appContext ?: return
        prefs(c).edit().putString(KEY_LAST, r.name).putLong(KEY_LAST_AT, System.currentTimeMillis()).apply()
    }

    /** One beep at [volume] % (also the settings' try, the beep heard as it will be). */
    fun beep(volume: Int) {
        try {
            val t = tone ?: ToneGenerator(AudioManager.STREAM_NOTIFICATION, volume.coerceIn(VOLUME_MIN, VOLUME_MAX)).also { tone = it }
            t.startTone(ToneGenerator.TONE_PROP_BEEP, BEEP_MS)
        } catch (e: Exception) { Log.w(TAG, "beep: ${e.message}") }
    }

    @Suppress("WakelockTimeout")
    private fun holdAwake(c: Context) {
        try {
            val w = wake ?: (c.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MG4Dash:windows").also { wake = it }
            if (!w.isHeld) w.acquire(trigger.delayMs + WAKE_MS)
        } catch (e: Exception) { Log.w(TAG, "wake lock: ${e.message}") }
    }

    private fun release() {
        try { wake?.takeIf { it.isHeld }?.release() } catch (_: Exception) { }
        try { tone?.release() } catch (_: Exception) { }
        tone = null
    }
}
