package app.mg4dash.car

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import app.mg4dash.BuildConfig
import app.mg4dash.system.Log

/**
 * The four power windows (WinClose, then MG4Control): one property each, written as a float, area 0x1000000.
 * Values: 0 stop, 1 up, 2 down, 3 auto up, 4 auto down. Every window gets "up" or "down" again every [REPEAT_MS]
 * for its own course time ([courseFor]: 5 s or the user's, no learning of the stops); the driver's until its sensor reads the stop. The
 * auto moves are not used: "stop" does not end them (28/11).
 *
 * Positions (0 = closed, 1 = open): the driver's window is read (0 to 100 %); the three others are estimated from
 * how long MG4Dash moved them ([WindowEstimate]), back to 0 or 1 after a whole course.
 *
 * #253 (SWI69 R21: one or two windows closed, the others never started): the four windows were commanded within a few
 * ms of each other, always in the same rhythm, so a car keeping only some of a burst left the same windows still for the
 * whole course. They now start one after the other ([START_GAP_MS]) and no two are ever commanded together.
 *
 * Every move is in MG4Dash's own log, which the user exports (#253): who asked, then for each window how long it was
 * held and the commands sent and refused.
 */
object CarWindows {
    private const val TAG = "Windows"
    enum class Win(val prop: Int, val auto: Boolean) {
        FRONT_LEFT(0x11603801, true), FRONT_RIGHT(0x11603802, false), REAR_LEFT(0x11603803, false), REAR_RIGHT(0x11603804, false)
    }
    private const val AREA = 0x1000000
    const val STOP = 0; const val UP = 1; const val DOWN = 2; const val AUTO_UP = 3; const val AUTO_DOWN = 4
    const val REPEAT_MS = 120L
    /**
     * Between the starts of two windows moved together (#253): two whole repeats and a quarter of one, so that each
     * window's commands also fall a quarter of a repeat (30 ms) from the others' for the whole move.
     */
    const val START_GAP_MS = 2 * REPEAT_MS + REPEAT_MS / 4
    /** The driver's window: the longest it is held, its sensor ending the move at its stop. */
    private const val AUTO_TRAVEL_MS = 6_000L
    /** A window's time each way until calibrated or set by hand (30/11: no common setting any more). */
    const val COURSE_DEFAULT_MS = 5_000L
    /** The common time of the versions before 30/11: copied once into the windows not calibrated, then removed. */
    private const val KEY_COURSE = "win_course_ms"
    /** A window's own times (calibration or the arrows in Settings › Windows): "down,up" in ms, the margin included. */
    private const val KEY_CAL = "win_cal_"
    const val CAL_MIN_MS = 1_500L
    const val CAL_MAX_MS = 15_000L
    /** Added to each measured time: the window surely reaches its stop. */
    const val CAL_MARGIN_MS = 500L
    /** The arrows' step for a window's times. */
    const val CAL_STEP_MS = 100L

    private var appContext: Context? = null
    private val realWorker: Handler by lazy { Handler(HandlerThread("MG4Windows").apply { start() }.looper) }
    /** Tests: the windows' work on the test's looper, the commands to a fake car, the driver's window read from it. */
    @androidx.annotation.VisibleForTesting internal var testWorker: Handler? = null
    @androidx.annotation.VisibleForTesting internal var testSend: ((Win, Int) -> Boolean)? = null
    @androidx.annotation.VisibleForTesting internal var testDriver: (() -> Float?)? = null
    private val worker: Handler get() = testWorker ?: realWorker

    /** Tests: positions back to closed ([position], null: unknown), no move running. */
    @androidx.annotation.VisibleForTesting internal fun reset(position: Float? = 0f) {
        repeats.clear(); timers.clear(); waiting.clear(); dones.clear(); courses.clear(); estimates.values.forEach { it.set(position) }
    }
    private val estimates = Win.entries.associateWith { WindowEstimate() }
    /** Moves running: the next repeat, by window. Only on [worker]. */
    private val repeats = HashMap<Win, Runnable>()
    @Volatile private var driverRead: Float? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        migrateCommonCourse(context)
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

    /** Until a window has its own times; and the least the driver's window (its sensor ends the move) is held. */
    fun courseMs(): Long = COURSE_DEFAULT_MS

    /**
     * The common time of the versions before 30/11: a value other than 5 s becomes the time of each window without
     * its own, so nothing moves differently; then it is gone.
     */
    internal fun migrateCommonCourse(context: Context) {
        val sp = app.mg4dash.system.Prefs(context).raw
        if (!sp.contains(KEY_COURSE)) return
        val common = sp.getLong(KEY_COURSE, COURSE_DEFAULT_MS).coerceIn(CAL_MIN_MS, CAL_MAX_MS)
        val e = sp.edit()
        if (common != COURSE_DEFAULT_MS) Win.entries.filter { it != Win.FRONT_LEFT && calibration(it, context) == null }
            .forEach { e.putString(KEY_CAL + it.name, "$common,$common") }
        e.remove(KEY_COURSE).apply()
        Log.i(TAG, "common course $common ms: moved to the windows without their own")
    }

    /** [w]'s time one way ([open]: down) set by hand with the arrows, the other way kept (5 s if it had none). */
    fun setTime(context: Context, w: Win, open: Boolean, ms: Long) {
        val (down, up) = calibration(w, context) ?: (COURSE_DEFAULT_MS to COURSE_DEFAULT_MS)
        val v = ms.coerceIn(CAL_MIN_MS, CAL_MAX_MS)
        val pair = if (open) v to up else down to v
        app.mg4dash.system.Prefs(context).raw.edit().putString(KEY_CAL + w.name, "${pair.first},${pair.second}").apply()
    }

    /** [w]'s calibrated times (down, up) in ms, margin included; null when it uses the common course time. */
    fun calibration(w: Win, context: Context? = appContext): Pair<Long, Long>? {
        val raw = context?.let { app.mg4dash.system.Prefs(it).raw.getString(KEY_CAL + w.name, null) } ?: return null
        val (down, up) = raw.split(',').mapNotNull { it.trim().toLongOrNull() }.takeIf { it.size == 2 } ?: return null
        return (down to up).takeIf { down in CAL_MIN_MS..CAL_MAX_MS && up in CAL_MIN_MS..CAL_MAX_MS }
    }

    /** Stores [w]'s measured times; [CAL_MARGIN_MS] added to each, rounded to 0.1 s. */
    fun setCalibration(context: Context, w: Win, measuredDownMs: Long, measuredUpMs: Long) {
        // To the nearest 0.1 s: exactly what the arrows show
        fun tenth(ms: Long) = (Math.round(ms / CAL_STEP_MS.toDouble()) * CAL_STEP_MS).coerceIn(CAL_MIN_MS, CAL_MAX_MS)
        val down = tenth(measuredDownMs + CAL_MARGIN_MS)
        val up = tenth(measuredUpMs + CAL_MARGIN_MS)
        app.mg4dash.system.Prefs(context).raw.edit().putString(KEY_CAL + w.name, "$down,$up").apply()
        Log.i(TAG, "${w.name}: calibrated, down $down ms, up $up ms")
    }

    /** Default: every window back on 5 s each way. */
    fun clearCalibrations(context: Context) {
        app.mg4dash.system.Prefs(context).raw.edit().apply { Win.entries.forEach { remove(KEY_CAL + it.name) } }.apply()
    }

    /** How long [w] is held to open ([open]) or close fully: its calibration, or the common course time. */
    fun courseFor(w: Win, open: Boolean, context: Context? = appContext): Long =
        calibration(w, context)?.let { if (open) it.first else it.second } ?: courseMs()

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
            Win.entries.forEachIndexed { i, w -> move(w, open, i * START_GAP_MS) { full -> finished(w, full) } }
        }
    }

    /**
     * How [w]'s window reaches [target] (0 closed to 1 open) from [from] (null: unknown), the course each way
     * ([downMs] to open, [upMs] to close) without the calibration's margin.
     */
    sealed class Plan {
        /** Already there. */
        data object None : Plan()
        /** The whole way: open or closed. */
        data class Full(val open: Boolean) : Plan()
        /** Moved [open] or closed for [ms]. */
        data class Part(val open: Boolean, val ms: Long) : Plan()
        /** Position unknown: closed fully first, then opened for [ms]. */
        data class CloseThenOpen(val ms: Long) : Plan()
    }

    /** Below this, "closed"; above 1 − this, "open"; a gap this small is no move. */
    const val SNAP = .02f

    internal fun plan(target: Float, from: Float?, downMs: Long, upMs: Long): Plan = when {
        target < SNAP -> Plan.Full(false)
        target > 1f - SNAP -> Plan.Full(true)
        from == null -> Plan.CloseThenOpen((target * downMs).toLong())
        kotlin.math.abs(target - from) < SNAP -> Plan.None
        target > from -> Plan.Part(true, ((target - from) * downMs).toLong())
        else -> Plan.Part(false, ((from - target) * upMs).toLong())
    }

    /** [w]'s real travel one way: its calibrated time without the margin, or the common course time. */
    private fun travel(w: Win, open: Boolean): Long =
        calibration(w)?.let { (if (open) it.first else it.second) - CAL_MARGIN_MS } ?: courseMs()

    /**
     * The four windows to their [targets] (FL FR RL RR, 0 closed to 1 open): the home card's stored position (C,
     * 04/12). The driver's window is read again and stopped by its sensor at the target; the others go by time.
     */
    fun moveTo(targets: List<Float>, origin: String) {
        Log.i(TAG, "to ${targets.joinToString { "%.2f".format(it) }} ($origin)")
        worker.post {
            val now = SystemClock.elapsedRealtime()
            val driver = readDriver()
            // Only the windows that move take their turn
            var turn = 0
            Win.entries.forEachIndexed { i, w ->
                val target = targets.getOrNull(i)?.coerceIn(0f, 1f) ?: return@forEachIndexed
                val from = if (w == Win.FRONT_LEFT) driver ?: estimates.getValue(w).current(now, courseMs())
                    else estimates.getValue(w).let { e -> e.current(now, courses[w] ?: courseFor(w, e.direction > 0)) }
                when (val p = plan(target, from, travel(w, true), travel(w, false))) {
                    Plan.None -> {}
                    is Plan.Full -> move(w, p.open, turn++ * START_GAP_MS) {}
                    is Plan.Part -> { stop(w, "replaced"); begin(w, turn++ * START_GAP_MS) { at -> hold(w, p.open, p.ms, courseFor(w, p.open), target, at) } }
                    is Plan.CloseThenOpen -> move(w, false, turn++ * START_GAP_MS) { full -> if (full) hold(w, true, p.ms, courseFor(w, true), target) }
                }
            }
        }
    }

    /** Delayed steps of a move (its start, once its turn has come), by window. Only on [worker]. */
    private val timers = HashMap<Win, MutableList<Runnable>>()
    /** The windows whose turn to start has not come yet. */
    private val waiting: MutableSet<Win> = java.util.concurrent.ConcurrentHashMap.newKeySet()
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
        waiting -= w
        estimates.getValue(w).stop(SystemClock.elapsedRealtime(), rateMs, fullCourse = full)
        courses.remove(w)
        dones.remove(w)?.invoke(full)
    }

    /** A window moving now, or about to in its turn (the Stop button in the accent colour). */
    val moving: Boolean get() = waiting.isNotEmpty() || estimates.values.any { it.moving }

    /**
     * Stop button: every move ends at once where it is, "stop" sent to all four windows; then sent again to each in its
     * turn, for a car keeping only some of the commands sent together (#253), unless the window was moved again meanwhile.
     */
    fun stopAll(origin: String) {
        Log.i(TAG, "stop all ($origin)")
        worker.post {
            Win.entries.forEach { w -> if (!stop(w, origin)) send(w, STOP, quiet = true) }
            Win.entries.forEachIndexed { i, w ->
                worker.postDelayed({ if (w !in repeats && w !in waiting) send(w, STOP, quiet = true) }, REPEAT_MS + i * REPEAT_MS / 4)
            }
        }
    }

    /**
     * On [worker]. One window, the whole way, [after] ms from now (its running move ends at once). Every window is held
     * (no auto move): the auto move cannot be stopped by "stop" on the driver's window (28/11), and SWI133 ignores it for
     * the others (WinClose 1.3).
     */
    private fun move(w: Win, open: Boolean, after: Long, done: (Boolean) -> Unit) {
        stop(w, "replaced")
        dones[w] = done
        // The driver's window has a sensor: held until it reads its stop, at most a little longer than the others
        begin(w, after) { at -> hold(w, open, if (w == Win.FRONT_LEFT) maxOf(courseMs(), AUTO_TRAVEL_MS) else courseFor(w, open), at = at) }
    }

    /** On [worker]. [w]'s move [start]s [after] ms from now (told when that was), unless the window is stopped before. */
    private fun begin(w: Win, after: Long, start: (Long) -> Unit) {
        val at = SystemClock.elapsedRealtime() + after
        if (after <= 0L) { start(at); return }
        waiting += w
        later(w, after) { waiting -= w; start(at) }
    }

    /** The driver's window read past its [target] the way it moves. */
    internal fun reached(position: Float, target: Float, open: Boolean) = if (open) position >= target else position <= target

    /** The driver's window read at its stop: closed below 1 %, open above 99 %. */
    internal fun atStop(position: Float?, open: Boolean): Boolean =
        position != null && (if (open) position >= .99f else position <= .01f)

    /**
     * On [worker]: "up" or "down" again every [REPEAT_MS] for [course], or until the sensor reads the stop (or, for a
     * move to a [target], the driver's window reaches it). [rate]: the whole course's time, for the estimate.
     * The repeats keep the rhythm of the start it was given ([at], when a command of another window made it late)
     * whatever each command takes, so that two windows never drift together.
     */
    private fun hold(w: Win, open: Boolean, course: Long, rate: Long = course, target: Float? = null, at: Long = SystemClock.elapsedRealtime()) {
        val now = SystemClock.elapsedRealtime()
        val est = estimates.getValue(w)
        est.start(if (open) 1 else -1, now, rate)
        courses[w] = rate
        val value = if (open) DOWN else UP
        var sent = 0; var failed = 0
        var due = at
        val r = object : Runnable {
            override fun run() {
                val elapsed = SystemClock.elapsedRealtime() - now
                val read = if (w == Win.FRONT_LEFT) readDriver() else null
                val sensorStop = w == Win.FRONT_LEFT && (atStop(read, open) || (target != null && read != null && reached(read, target, open)))
                if (elapsed >= course || sensorStop) {
                    repeats.remove(w); send(w, STOP, quiet = true)
                    Log.i(TAG, "${w.name}: ${if (open) "down" else "up"} ${elapsed} ms${if (sensorStop) " (at its stop)" else ""}, $sent sent, $failed refused")
                    // A move to a target is not a whole course: the estimate keeps where it went
                    finish(w, failed == 0 && target == null, rate)
                    if (w == Win.FRONT_LEFT && read != null) est.set(read)
                    return
                }
                if (send(w, value, quiet = true)) sent++ else failed++
                val late = (SystemClock.elapsedRealtime() - due).coerceAtLeast(0L)
                due += (late / REPEAT_MS + 1) * REPEAT_MS
                worker.postDelayed(this, due - SystemClock.elapsedRealtime())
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
