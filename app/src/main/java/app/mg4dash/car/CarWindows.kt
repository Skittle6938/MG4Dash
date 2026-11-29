package app.mg4dash.car

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import app.mg4dash.BuildConfig

/**
 * The four power windows (WinClose, then MG4Control): one property each, written as a float, area 0x1000000.
 * Values: 0 stop, 1 up, 2 down, 3 auto up, 4 auto down. Every window gets "up" or "down" again every [REPEAT_MS]
 * for one fixed course time ([courseMs], no learning of the stops); the driver's until its sensor reads the stop. The
 * auto moves are not used: "stop" does not end them (28/11).
 *
 * Positions (0 = closed, 1 = open): the driver's window is read (0 to 100 %); the three others are estimated from
 * how long MG4Dash moved them ([WindowEstimate]), back to 0 or 1 after a whole course.
 */
object CarWindows {
    private const val TAG = "Windows"
    enum class Win(val prop: Int, val auto: Boolean) {
        FRONT_LEFT(0x11603801, true), FRONT_RIGHT(0x11603802, false), REAR_LEFT(0x11603803, false), REAR_RIGHT(0x11603804, false)
    }
    private const val AREA = 0x1000000
    const val STOP = 0; const val UP = 1; const val DOWN = 2; const val AUTO_UP = 3; const val AUTO_DOWN = 4
    const val REPEAT_MS = 120L
    /** The driver's window: the longest it is held, its sensor ending the move at its stop. */
    private const val AUTO_TRAVEL_MS = 6_000L
    const val COURSE_DEFAULT_MS = 5_000L
    const val COURSE_MIN_MS = 2_000L
    const val COURSE_MAX_MS = 10_000L
    private const val KEY_COURSE = "win_course_ms"
    /** A window's own times (29/11, calibration in Settings › Windows): "down,up" in ms, the user's margin included. */
    private const val KEY_CAL = "win_cal_"
    const val CAL_MIN_MS = 1_500L
    const val CAL_MAX_MS = 15_000L
    /** Added to each measured time: the window surely reaches its stop. */
    const val CAL_MARGIN_MS = 500L

    private var appContext: Context? = null
    private val realWorker: Handler by lazy { Handler(HandlerThread("MG4Windows").apply { start() }.looper) }
    /** Tests: the windows' work on the test's looper, the commands to a fake car, the driver's window read from it. */
    @androidx.annotation.VisibleForTesting internal var testWorker: Handler? = null
    @androidx.annotation.VisibleForTesting internal var testSend: ((Win, Int) -> Boolean)? = null
    @androidx.annotation.VisibleForTesting internal var testDriver: (() -> Float?)? = null
    private val worker: Handler get() = testWorker ?: realWorker

    /** Tests: positions back to closed, no move running. */
    @androidx.annotation.VisibleForTesting internal fun reset() {
        repeats.clear(); timers.clear(); dones.clear(); courses.clear(); estimates.values.forEach { it.set(0f) }
    }
    private val estimates = Win.entries.associateWith { WindowEstimate() }
    /** Moves running: the next repeat, by window. Only on [worker]. */
    private val repeats = HashMap<Win, Runnable>()
    @Volatile private var driverRead: Float? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        // SWI133 and SWI68 R71: the windows through the vehicle service (WinClose 1.3)
        val g = app.mg4dash.system.Firmware.gen
        if (g == app.mg4dash.system.Firmware.Gen.SWI133 || g == app.mg4dash.system.Firmware.Gen.SWI68) VehicleServiceWindows.bind(context)
    }

    /**
     * Whether this car can move its windows from MG4Dash: SWI68 R46 has no windows API (WinClose 1.3), its commands
     * are hidden there. Everywhere else true (the vehicle service on SWI133 / SWI68 R71, the car's properties else).
     */
    val available: Boolean get() = !noWindowsApi(app.mg4dash.system.Firmware.gen, app.mg4dash.system.Firmware.version, VehicleServiceWindows.ready)

    internal fun noWindowsApi(gen: app.mg4dash.system.Firmware.Gen, version: String, vehicleService: Boolean): Boolean {
        if (gen != app.mg4dash.system.Firmware.Gen.SWI68 || vehicleService) return false
        val rev = Regex("""R(\d+)\s*$""").find(version)?.groupValues?.get(1)?.toIntOrNull() ?: return false
        return rev < 71
    }

    fun courseMs(context: Context? = appContext): Long =
        (context?.let { app.mg4dash.system.Prefs(it).raw.getLong(KEY_COURSE, COURSE_DEFAULT_MS) } ?: COURSE_DEFAULT_MS)
            .coerceIn(COURSE_MIN_MS, COURSE_MAX_MS)

    fun setCourseMs(context: Context, ms: Long) {
        app.mg4dash.system.Prefs(context).raw.edit().putLong(KEY_COURSE, ms.coerceIn(COURSE_MIN_MS, COURSE_MAX_MS)).apply()
    }

    /** [w]'s calibrated times (down, up) in ms, margin included; null when it uses the common course time. */
    fun calibration(w: Win, context: Context? = appContext): Pair<Long, Long>? {
        val raw = context?.let { app.mg4dash.system.Prefs(it).raw.getString(KEY_CAL + w.name, null) } ?: return null
        val (down, up) = raw.split(',').mapNotNull { it.trim().toLongOrNull() }.takeIf { it.size == 2 } ?: return null
        return (down to up).takeIf { down in CAL_MIN_MS..CAL_MAX_MS && up in CAL_MIN_MS..CAL_MAX_MS }
    }

    /** Stores [w]'s measured times; [CAL_MARGIN_MS] added to each. */
    fun setCalibration(context: Context, w: Win, measuredDownMs: Long, measuredUpMs: Long) {
        val down = (measuredDownMs + CAL_MARGIN_MS).coerceIn(CAL_MIN_MS, CAL_MAX_MS)
        val up = (measuredUpMs + CAL_MARGIN_MS).coerceIn(CAL_MIN_MS, CAL_MAX_MS)
        app.mg4dash.system.Prefs(context).raw.edit().putString(KEY_CAL + w.name, "$down,$up").apply()
        Log.i(TAG, "${w.name}: calibrated, down $down ms, up $up ms")
    }

    /** Default: every window back on the common course time. */
    fun clearCalibrations(context: Context) {
        app.mg4dash.system.Prefs(context).raw.edit().apply { Win.entries.forEach { remove(KEY_CAL + it.name) } }.apply()
    }

    /** How long [w] is held to open ([open]) or close fully: its calibration, or the common course time. */
    fun courseFor(w: Win, open: Boolean, context: Context? = appContext): Long =
        calibration(w, context)?.let { if (open) it.first else it.second } ?: courseMs(context)

    /** Positions now, FL FR RL RR (0 closed, 1 open, null unknown). Reads the driver's window: off the main thread. */
    fun positions(): List<Float?> {
        val now = SystemClock.elapsedRealtime()
        val measured = readDriver()
        if (measured != null && !estimates.getValue(Win.FRONT_LEFT).moving) estimates.getValue(Win.FRONT_LEFT).set(measured)
        return Win.entries.map { w ->
            if (w == Win.FRONT_LEFT && measured != null) measured
            else estimates.getValue(w).let { e -> e.current(now, courses[w] ?: courseFor(w, e.direction > 0)) }
        }
    }

    /**
     * Calibration (29/11): [w] held up ([open] false) or down for at most [maxMs], until [stopOne]. Its position is
     * unknown meanwhile; [settled] sets it once the user said where it is.
     */
    fun calibrationMove(w: Win, open: Boolean, maxMs: Long) {
        Log.i(TAG, "${w.name}: calibration ${if (open) "down" else "up"}")
        worker.post { stop(w, "replaced"); hold(w, open, maxMs) }
    }

    /** Ends [w]'s move where it is. */
    fun stopOne(w: Win, origin: String) { worker.post { if (!stop(w, origin)) send(w, STOP, quiet = true) } }

    /** The user says [w] is at its stop: closed ([open] false) or open. */
    fun settled(w: Win, open: Boolean) { worker.post { estimates.getValue(w).set(if (open) 1f else 0f) } }

    /** The driver's window, read (0 closed to 1 open), null if unreadable. Off the main thread. */
    fun readDriver(): Float? {
        testDriver?.let { return it() }
        if (BuildConfig.MOCK) return null
        val v = if (VehicleServiceWindows.ready) VehicleServiceWindows.position(0)
            else CarProps.readFloatArea(Win.FRONT_LEFT.prop, AREA) ?: CarProps.readFloatArea(Win.FRONT_LEFT.prop, 0)
        return v?.takeIf { it in 0f..100f }?.let { it / 100f }.also { driverRead = it }
    }

    /** Opens ([open]) or closes all four; [onDone] on the main thread once every move has ended (true: all went fully). */
    fun all(open: Boolean, origin: String, onDone: ((Boolean) -> Unit)? = null) {
        Log.i(TAG, "${if (open) "open" else "close"} all ($origin)")
        worker.post {
            val pending = HashSet<Win>(); var ok = true
            fun finished(w: Win, full: Boolean) {
                if (!pending.remove(w)) return
                if (!full) ok = false
                if (pending.isEmpty()) onDone?.let { cb -> android.os.Handler(android.os.Looper.getMainLooper()).post { cb(ok) } }
            }
            Win.entries.forEach { w -> pending += w }
            Win.entries.forEach { w -> move(w, open) { full -> finished(w, full) } }
        }
    }

    /** Delayed steps of a running move (auto check and end), by window. Only on [worker]. */
    private val timers = HashMap<Win, MutableList<Runnable>>()
    /** The running move's end callback and the course time its estimate runs on, by window. Only on [worker]. */
    private val dones = HashMap<Win, (Boolean) -> Unit>()
    private val courses = java.util.concurrent.ConcurrentHashMap<Win, Long>()

    private fun later(w: Win, ms: Long, block: () -> Unit) {
        lateinit var r: Runnable
        r = Runnable { timers[w]?.remove(r); block() }
        timers.getOrPut(w) { mutableListOf() } += r
        worker.postDelayed(r, ms)
    }

    /** On [worker]: the move of [w] is over ([full]: it went the whole way). */
    private fun finish(w: Win, full: Boolean, rateMs: Long) {
        timers.remove(w)?.forEach { worker.removeCallbacks(it) }
        estimates.getValue(w).stop(SystemClock.elapsedRealtime(), rateMs, fullCourse = full)
        courses.remove(w)
        dones.remove(w)?.invoke(full)
    }

    /** A window moving now (the Stop button in the accent colour). */
    val moving: Boolean get() = estimates.values.any { it.moving }

    /** Stop button: every move ends at once where it is, "stop" sent to all four windows. */
    fun stopAll(origin: String) {
        Log.i(TAG, "stop all ($origin)")
        worker.post { Win.entries.forEach { w -> if (!stop(w, origin)) send(w, STOP, quiet = true) } }
    }

    /**
     * On [worker]. One window, the whole way. Every window is held (no auto move): the auto move cannot be stopped
     * by "stop" on the driver's window (28/11, owner), and SWI133 ignores it for the others (WinClose 1.3).
     */
    private fun move(w: Win, open: Boolean, done: (Boolean) -> Unit) {
        stop(w, "replaced")
        dones[w] = done
        // The driver's window has a sensor: held until it reads its stop, at most a little longer than the others
        hold(w, open, if (w == Win.FRONT_LEFT) maxOf(courseMs(), AUTO_TRAVEL_MS) else courseFor(w, open))
    }

    /** The driver's window read at its stop: closed below 1 %, open above 99 %. */
    internal fun atStop(position: Float?, open: Boolean): Boolean =
        position != null && (if (open) position >= .99f else position <= .01f)

    /** On [worker]: "up" or "down" again every [REPEAT_MS] for [course], or until the sensor reads the stop. */
    private fun hold(w: Win, open: Boolean, course: Long) {
        val now = SystemClock.elapsedRealtime()
        val est = estimates.getValue(w)
        est.start(if (open) 1 else -1, now, course)
        courses[w] = course
        val value = if (open) DOWN else UP
        var sent = 0; var failed = 0
        val r = object : Runnable {
            override fun run() {
                val elapsed = SystemClock.elapsedRealtime() - now
                val sensorStop = w == Win.FRONT_LEFT && atStop(readDriver(), open)
                if (elapsed >= course || sensorStop) {
                    repeats.remove(w); send(w, STOP, quiet = true)
                    Log.i(TAG, "${w.name}: ${if (open) "down" else "up"} ${elapsed} ms${if (sensorStop) " (at its stop)" else ""}, $sent sent, $failed refused")
                    finish(w, failed == 0, course); return
                }
                if (send(w, value, quiet = true)) sent++ else failed++
                worker.postDelayed(this, REPEAT_MS)
            }
        }
        repeats[w] = r
        r.run()
    }

    /** On [worker]. Ends a running move of [w] where it is; false if none was running. */
    private fun stop(w: Win, why: String): Boolean {
        val r = repeats.remove(w)
        if (r != null) worker.removeCallbacks(r)
        val running = r != null || timers[w]?.isNotEmpty() == true || estimates.getValue(w).moving
        if (!running) return false
        send(w, STOP, quiet = true)
        finish(w, false, courses[w] ?: courseFor(w, estimates.getValue(w).direction > 0))
        Log.i(TAG, "${w.name}: stopped ($why)")
        return true
    }

    private fun send(w: Win, value: Int, quiet: Boolean): Boolean =
        testSend?.invoke(w, value) ?: if (VehicleServiceWindows.ready) VehicleServiceWindows.set(w.ordinal, value)
        else CarProps.setFloatArea(w.prop, AREA, value.toFloat(), "window ${w.name}", quiet)
}
