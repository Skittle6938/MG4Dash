package app.mg4dash.car

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import app.mg4dash.BuildConfig

/**
 * The four power windows (WinClose, then MG4Control): one property each, written as a float, area 0x1000000.
 * Values: 0 stop, 1 up, 2 down, 3 auto up, 4 auto down. The auto moves only work on the driver's window; the
 * others get "up" or "down" again every [REPEAT_MS] for one fixed course time ([courseMs], no learning of the stops).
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
    /** The driver's auto move: the time it takes at most, for the estimate when its position cannot be read. */
    private const val AUTO_TRAVEL_MS = 6_000L
    /** When the driver's auto move is checked (it should have moved by then). */
    private const val AUTO_CHECK_MS = 1_500L
    const val COURSE_DEFAULT_MS = 5_000L
    const val COURSE_MIN_MS = 2_000L
    const val COURSE_MAX_MS = 10_000L
    private const val KEY_COURSE = "win_course_ms"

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

    /** Positions now, FL FR RL RR (0 closed, 1 open, null unknown). Reads the driver's window: off the main thread. */
    fun positions(): List<Float?> {
        val now = SystemClock.elapsedRealtime(); val course = courseMs()
        val measured = readDriver()
        if (measured != null && !estimates.getValue(Win.FRONT_LEFT).moving) estimates.getValue(Win.FRONT_LEFT).set(measured)
        return Win.entries.map { w -> if (w == Win.FRONT_LEFT && measured != null) measured else estimates.getValue(w).current(now, course) }
    }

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
    private val courses = HashMap<Win, Long>()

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

    /** On [worker]. One window, the whole way. */
    private fun move(w: Win, open: Boolean, done: (Boolean) -> Unit) {
        stop(w, "replaced")
        val now = SystemClock.elapsedRealtime(); val course = courseMs()
        val est = estimates.getValue(w)
        dones[w] = done
        if (w.auto) {
            courses[w] = AUTO_TRAVEL_MS
            est.start(if (open) 1 else -1, now, AUTO_TRAVEL_MS)
            val before = readDriver()
            val ok = send(w, if (open) AUTO_DOWN else AUTO_UP, quiet = false)
            // Some firmwares ignore the auto move (SWI133 for opening, WinClose 1.3): if the window has not moved
            // after a moment and is not at its stop yet, it gets the held command like the others
            later(w, AUTO_CHECK_MS) {
                val after = readDriver()
                if (autoDidNotMove(before, after, open)) {
                    Log.i(TAG, "${w.name}: auto move ignored (${before} → ${after}), held instead")
                    est.stop(SystemClock.elapsedRealtime(), AUTO_TRAVEL_MS, fullCourse = false)
                    hold(w, open, course)
                } else later(w, AUTO_TRAVEL_MS - AUTO_CHECK_MS) { finish(w, ok, AUTO_TRAVEL_MS) }
            }
            return
        }
        hold(w, open, course)
    }

    /** The auto move did nothing: read before and after, the window not already at the stop it was sent to. */
    internal fun autoDidNotMove(before: Float?, after: Float?, open: Boolean): Boolean {
        if (before == null || after == null) return false
        val atStop = if (open) before >= .97f else before <= .02f
        return !atStop && Math.abs(after - before) < .02f
    }

    /** On [worker]: "up" or "down" again every [REPEAT_MS] for [course]. */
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
                if (elapsed >= course) {
                    repeats.remove(w); send(w, STOP, quiet = true)
                    Log.i(TAG, "${w.name}: ${if (open) "down" else "up"} ${course} ms, $sent sent, $failed refused")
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
        finish(w, false, courses[w] ?: courseMs())
        Log.i(TAG, "${w.name}: stopped ($why)")
        return true
    }

    private fun send(w: Win, value: Int, quiet: Boolean): Boolean =
        testSend?.invoke(w, value) ?: if (VehicleServiceWindows.ready) VehicleServiceWindows.set(w.ordinal, value)
        else CarProps.setFloatArea(w.prop, AREA, value.toFloat(), "window ${w.name}", quiet)
}
