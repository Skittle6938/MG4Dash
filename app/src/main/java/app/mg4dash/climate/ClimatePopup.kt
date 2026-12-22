package app.mg4dash.climate

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.mg4dash.BuildConfig
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.ReadyState
import app.mg4dash.cards.CarCard
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.system.Firmware
import app.mg4dash.system.HvacPopupOverlay
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import app.mg4dash.system.WheelKeyFilter
import app.mg4dash.system.WheelNative
import app.mg4dash.system.WheelSide
import app.mg4dash.ui.PopupLeds
import java.util.concurrent.Callable
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * The steering wheel's climate pop-up, MG4Dash's own from the press to the end (#255, 22/12).
 *
 * Before, the "*" kept the car's Climate function: the car opened its pop-up at the press itself, whatever that press
 * became (held to close the windows, it opened too), MG4Dash only drawing over it. Now the "*" does nothing in the car
 * ([WheelNative]): MG4Dash opens its panel ([PopupLeds]) on the short press alone, and while it is open the joystick is the
 * panel's. Its keys are taken before the car broadcasts them to its apps ([WheelKeyFilter]), so neither the volume nor the
 * station moves. The same way on every firmware: the wheel's keys come in by the same path on all those read.
 *
 * Only where it holds ([own]): until the filter has seen this car's joystick once, and on a car where its keys get past it or
 * where the "*" cannot be silenced, the car opens its own pop-up as before, MG4Dash drawing over it.
 */
@SuppressLint("StaticFieldLeak")
object ClimatePopup {
    private const val TAG = "ClimatePopup"
    /** Closed by itself this long after the last key. */
    internal const val OPEN_MS = 8_000L
    /** A key this soon after it closed by itself was still meant for it: the joystick's brings it back, the star's leaves it closed. */
    internal const val EDGE_MS = 400L
    /** How often the gear and the car's own pop-up are looked at while it is open. */
    private const val WATCH_MS = 300L
    /** The gear's answer is waited for this long before the pop-up comes. */
    private const val GEAR_MS = 50L
    /** The car's own pop-up this soon after the press: the "*" still has its function in the car. */
    internal const val SAME_PRESS_MS = 1_500L
    /** A press before the key filter runs (MG4Dash just started) opens the pop-up as soon as it does, this long at most. */
    internal const val WAIT_MS = 2_000L
    /**
     * The key filter still not running: switched off and on, twice, then given up until it comes ([lost]). Once Rescue has
     * compiled a new version, Android 9 no longer starts it although it is in its list (22/12: 30 s, up to the first try).
     */
    internal val AGAIN_MS = longArrayOf(5_000L, 30_000L)
    internal const val LOST_MS = 60_000L
    /** After the joystick's first key seen, before the "*" changes hands: never under a pop-up of the car's still open. */
    internal const val HANDS_MS = 2_000L
    /** A joystick key heard from the car this soon after the opening was pressed before it: the car's, nothing wrong. */
    internal const val SETTLE_MS = 500L
    /** Openings gone wrong in a row before the car gets its pop-up back; starts gone wrong in a row before it is for good. */
    internal const val FAILURES = 2

    private val main = Handler(Looper.getMainLooper())
    /** The window's thread. */
    private val ui: Handler get() = PopupLeds.main
    /** Car reads and system settings, never on the main thread. (Tests: at once.) */
    private val io: Executor = if (BuildConfig.MOCK) Executor { it.run() }
        else Executors.newSingleThreadExecutor { r -> Thread(r, "climate-popup").apply { isDaemon = true } }
    private val lock = Any()
    private fun now() = SystemClock.uptimeMillis()

    // ---- Whose pop-up ----

    /** A "*" opens the climate pop-up from MG4Dash, with the wheel shortcuts' setting on, out of maintenance mode. */
    fun wanted(c: Context): Boolean = Prefs(c).wheelClimateLong && PopupLeds.armed(c) && !Maintenance.on(c)

    /** The key filter is to run: MG4Dash opens the pop-up itself, or has still to see whether it can. */
    internal fun filterNeeded(c: Context): Boolean = wanted(c) && !failed(c) && WheelNative.noFunction(Firmware.gen) != null

    /** MG4Dash opens the pop-up itself; else the car does, as before. */
    fun own(c: Context): Boolean = !lost && filterNeeded(c) && WheelKeyFilter.proven(c)

    /** The key filter does not run although it should: the car's own pop-up until it does. */
    @Volatile private var lost = false
    /** It did not hold since MG4Dash's start. */
    @Volatile private var failedNow = false

    private const val FAILED = "own_popup_failed"
    private fun prefs(c: Context) = c.getSharedPreferences("mg4_wheel_hardware", Context.MODE_PRIVATE)
    /** The starts in a row in which it did not hold, on this car with this firmware ("firmware/count"). */
    private fun failures(c: Context): Int = prefs(c).getString(FAILED, null)
        ?.takeIf { it.substringBeforeLast('/') == Firmware.version }?.substringAfterLast('/')?.toIntOrNull() ?: 0
    private fun failed(c: Context) = failedNow || failures(c) >= FAILURES

    /**
     * It did not hold: the car's own pop-up until MG4Dash's next start, which tries again (the car not ready, MG4Dash held up
     * for a moment). At the second start in a row, for good: until the driver switches the setting off and on ([tryAgain]) or
     * the firmware changes.
     */
    internal fun fail(context: Context, why: String) {
        val c = context.applicationContext
        if (failedNow) return
        failedNow = true
        val starts = failures(c) + 1
        prefs(c).edit().putString(FAILED, "${Firmware.version}/$starts").apply()
        Log.w(TAG, "${Firmware.version}: $why, the car opens its own pop-up again${if (starts < FAILURES) " until the next start" else ""}")
        main.post { refresh(c) }
    }

    /** The setting switched on again by the driver: a new try where it did not hold. */
    fun tryAgain(context: Context) {
        prefs(context).edit().remove(FAILED).apply()
        failedNow = false; lost = false; escapes = 0; doubled = 0
        refresh(context)
    }

    /** At MG4Dash's start. */
    fun start(context: Context) {
        if (Maintenance.blocks(context, "ClimatePopup")) return
        val c = context.applicationContext
        io.execute { WheelKeyFilter.ensure(c) }
        if (!wanted(c)) return
        Log.i(TAG, "${Firmware.version}: the pop-up is ${if (own(c)) "MG4Dash's own" else "the car's"} (joystick seen ${WheelKeyFilter.proven(c)}, starts gone wrong ${failures(c)})")
        follow(c)
    }

    /** A "*", the setting or maintenance mode changed: the key filter, the window and the overlay follow. */
    fun changed(context: Context) {
        val c = context.applicationContext
        if (!own(c)) close("no longer MG4Dash's")
        io.execute { WheelKeyFilter.ensure(c) }
        follow(c)
        PopupLeds.prepare(c)
        HvacPopupOverlay.applyAsync(c)
    }

    /** [changed], and the function of each "*" in the car. */
    fun refresh(context: Context) {
        changed(context)
        WheelSide.values().forEach { WheelNative.sync(context, it) }
    }

    /** Maintenance mode, or MG4Dash's uninstall: the "*" on the pop-up opens the car's own again, the key filter is off. */
    fun giveBack(context: Context) {
        val c = context.applicationContext
        close("given back to the car")
        WheelNative.giveBack(c)
        WheelKeyFilter.switchOff(c)
    }

    /** The joystick's first key seen by the filter on this car: MG4Dash's own from now on, once no pop-up of the car's is open. */
    internal fun keysSeen(context: Context) {
        val c = context.applicationContext
        main.postDelayed(object : Runnable {
            override fun run() {
                if (CarProps.getInt(CarProps.SWC_FUNCTION) == WheelCentre.CLIMATE) { main.postDelayed(this, HANDS_MS); return }
                WheelKeyFilter.prove(c)
                Log.i(TAG, "${Firmware.version}: the joystick comes through the filter, the pop-up is ${if (own(c)) "MG4Dash's own" else "still the car's"}")
                refresh(c)
            }
        }, HANDS_MS)
    }

    /** The key filter runs (called on its own thread). */
    internal fun filterRuns(context: Context) {
        val c = context.applicationContext
        main.post {
            if (lost) { lost = false; Log.i(TAG, "the wheel's keys are followed again"); refresh(c) }
            if (now() < waiting) { waiting = 0L; if (own(c)) open(c) }
        }
    }

    /** The key filter stopped: the joystick is the car's again, at once. */
    internal fun filterGone(context: Context) {
        close("the wheel's keys are no longer followed")
        follow(context.applicationContext)
    }

    private val following = Any()
    /** The key filter expected: switched off and on if it does not come, then the car's own pop-up until it does. */
    private fun follow(c: Context) {
        fun missing() = !lost && filterNeeded(c) && !WheelKeyFilter.connected
        main.removeCallbacksAndMessages(following)
        if (!missing()) return
        for (after in AGAIN_MS) main.postAtTime({ if (missing()) again(c) }, following, now() + after)
        main.postAtTime({
            if (missing()) { lost = true; Log.w(TAG, "the key filter does not run: the car's own pop-up until it does"); refresh(c) }
        }, following, now() + LOST_MS)
    }

    private var againAt = 0L
    /** The key filter switched off and on: it takes about half a second, not asked again meanwhile. On the main thread. */
    private fun again(c: Context) {
        if (againAt != 0L && now() - againAt < WAIT_MS) return
        againAt = now()
        Log.w(TAG, "the key filter does not run: switched off and on")
        io.execute { WheelKeyFilter.again(c) }
    }

    // ---- Open and closed ----

    /** On the screen, or about to be: the window follows it ([window]), whatever the thread that changed it. */
    @Volatile private var opened = false
    /** Uptime until which it stays without a key; 0: closed by the driver, or never opened. */
    @Volatile private var until = 0L
    /** When the star opened it. */
    @Volatile internal var openedAt = 0L
        private set
    @Volatile private var waiting = 0L
    @Volatile private var app: Context? = null

    val shown: Boolean get() = opened && now() < until
    /** Open, or closed by itself just before ([EDGE_MS]): the joystick is the pop-up's. */
    private val live: Boolean get() = until != 0L && now() < until + EDGE_MS

    /** The "*" pressed: opens it, or closes it. On the main thread. */
    fun toggle(context: Context) {
        val c = context.applicationContext
        when {
            live -> close("the star")
            // The car's own pop-up is open under MG4Dash's drawing: the press is the car's
            PopupLeds.overCars() -> Log.i(TAG, "the car's own pop-up is open: left to the car")
            WheelKeyFilter.connected -> open(c)
            else -> {
                // Never without the joystick: it would change the volume
                waiting = now() + WAIT_MS
                Log.w(TAG, "the wheel's keys are not followed yet: opened as soon as they are")
                again(c)
            }
        }
    }

    private fun open(c: Context) {
        synchronized(lock) { app = c; openedAt = now(); until = openedAt + OPEN_MS; opened = true }
        Log.i(TAG, "opened")
        window()
    }

    fun close(why: String) {
        val was = synchronized(lock) { waiting = 0L; until = 0L; opened.also { opened = false } }
        if (was) Log.i(TAG, "closed: $why")
        window()
    }

    /** The window as [opened] says when its thread comes to it: two threads never leave it on the screen, nor the joystick taken without it. */
    private fun window() {
        val c = app ?: return
        ui.post {
            if (!opened) { PopupLeds.hideOwn(); return@post }
            if (reversing()) { close("reverse"); return@post }
            if (!PopupLeds.showOwn(c)) { close("its window could not be shown"); fail(c, "MG4Dash's window is refused"); return@post }
            function = null
            ui.removeCallbacks(end); ui.postDelayed(end, (until - now()).coerceAtLeast(0L))
            ui.removeCallbacks(watch); watch.run()
        }
    }

    /** Never over the reversing camera, not even for a moment; an answer too slow is left to [watch]. */
    private fun reversing(): Boolean = try {
        val read = FutureTask(Callable { gear() == CarCard.GEAR_R })
        io.execute(read); read.get(GEAR_MS, TimeUnit.MILLISECONDS)
    } catch (_: Exception) { false }

    /** Closed by itself, [OPEN_MS] after the last key. [until] is kept: see [EDGE_MS]. */
    private val end = object : Runnable {
        override fun run() {
            val left = synchronized(lock) {
                if (!opened) return
                (until - now()).also { if (it <= 0) opened = false }
            }
            if (left > 0) { ui.postDelayed(this, left); return }
            Log.i(TAG, "closed: nothing pressed for ${OPEN_MS / 1000} s")
            window()
        }
    }

    /** While it is open: never over the reversing camera, nor with the car's own pop-up. */
    private val watch = object : Runnable {
        override fun run() {
            if (!shown) return
            io.execute {
                val fn = CarProps.getInt(CarProps.SWC_FUNCTION)
                // For the log: what the car made of the press of a star without a function, on a firmware never tried
                if (fn != function) { function = fn; Log.i(TAG, "wheel function $fn") }
                when {
                    gear() == CarCard.GEAR_R -> close("reverse")
                    fn == WheelCentre.CLIMATE -> carsToo()
                    else -> {
                        if (now() - openedAt >= SAME_PRESS_MS) doubled = 0
                        ui.removeCallbacks(this); ui.postDelayed(this, WATCH_MS)
                    }
                }
            }
        }
    }

    /** The wheel's function as last read since the opening. */
    @Volatile private var function: Int? = null
    private fun gear(): Int? = if (BuildConfig.MOCK) VehicleActivity.MOCK_GEAR else try { ReadyState.gearRaw() } catch (_: Exception) { null }

    /** Openings in a row where the car opened its own pop-up at the same press. */
    @Volatile private var doubled = 0
    @Volatile private var otherStarAt = 0L

    /** The other "*" pressed, not MG4Dash's ([PopupLeds.starPressed]): it may open the car's own pop-up. */
    internal fun otherStar() { otherStarAt = now() }

    /**
     * The car opened its own pop-up too: it takes the joystick itself. MG4Dash's panel goes on as the drawing over it, or
     * leaves it the place where MG4Dash draws nothing over the car's. By the same press, the "*" still has its function in
     * the car: asked again, and given up at the second time.
     */
    private fun carsToo() {
        val c = app ?: return
        synchronized(lock) { opened = false; until = 0L }
        if (HvacPopupOverlay.fits(c)) PopupLeds.handOver() else window()
        val same = now() - openedAt < SAME_PRESS_MS && otherStarAt < openedAt
        Log.w(TAG, "the car opened its own pop-up${if (same) " at the same press" else ""}: left to the car")
        if (!same) return
        if (++doubled >= FAILURES) fail(c, "the star without a function still opens the car's pop-up")
        else main.post { WheelSide.values().forEach { WheelNative.sync(c, it) } }
    }

    // ---- The joystick ----

    private val joystick = JoystickKeys({ ui }, { keyTaken() }) { code, held -> main.post { act(code, held) } }

    /** A joystick key from the filter: true when it is the pop-up's, the car then never hears of it. On the filter's thread. */
    fun key(code: Int, down: Boolean): Boolean = joystick.event(code, down, taking = live)

    @Volatile private var takenAt = 0L
    @Volatile private var escapedAt = 0L
    /** Openings in a row in which a key got past the filter, and the last one counted (its [openedAt]). */
    @Volatile private var escapes = 0
    @Volatile private var escapedIn = 0L

    /** A key pressed for the pop-up: it stays, or comes back if it had just closed by itself. */
    private fun keyTaken() {
        // Nothing heard from the car since the last one taken: that one was really taken, it holds on this car
        if (escapedAt < takenAt) { escapes = 0; app?.let { if (failures(it) > 0) prefs(it).edit().remove(FAILED).apply() } }
        takenAt = now()
        stay()
    }

    private fun stay() {
        val was = synchronized(lock) { until = now() + OPEN_MS; opened.also { opened = true } }
        if (!was) window()
    }

    /** A button of the panel touched ([app.mg4dash.ui.PopupPanel.Key]): as the joystick's key [code], short or [held]. */
    internal fun touched(code: Int, held: Boolean) {
        if (!shown) return
        stay()
        main.post { act(code, held, "touch") }
    }

    /**
     * A joystick key broadcast by the car ([app.mg4dash.system.StarKey]) although the pop-up is open: it got past the
     * filter and the car acted on it. In two openings in a row, the method does not hold on this car (one alone may be
     * MG4Dash held up for a moment: Android waits half a second for its answer). True: not a media key for MG4Dash either.
     */
    fun escaped(context: Context, code: Int, down: Boolean, long: Boolean): Boolean {
        if (!shown || joystick.isCars(code) || now() - openedAt < SETTLE_MS) return false
        if (!down || long) return true
        escapedAt = now()
        Log.w(TAG, "joystick key $code got past the filter")
        if (escapedIn != openedAt) { escapedIn = openedAt; if (++escapes >= FAILURES) fail(context, "the joystick's keys get past the filter") }
        return true
    }

    private fun act(code: Int, held: Boolean, by: String = "joystick") {
        Log.i(TAG, "$by $code${if (held) " held" else ""}")
        if (held) commands.held(code) else commands.short(code)
        PopupLeds.chosen(CarBridge.state.value)
    }

    /** What the panel shows for each key ([app.mg4dash.ui.PopupPanel]), on the main thread (replaced in the tests). */
    internal interface Commands { fun short(code: Int); fun held(code: Int) }

    internal object Car : Commands {
        override fun short(code: Int) {
            val on = CarBridge.state.value.hvacOn == true
            when (code) {
                // Climate off, the panel shows no set point on most cars: never changed unseen
                WheelCentre.KEY_UP -> if (on || HvacPopupOverlay.keepsLast()) CarBridge.stepTemp(1)
                WheelCentre.KEY_DOWN -> if (on || HvacPopupOverlay.keepsLast()) CarBridge.stepTemp(-1)
                WheelCentre.KEY_LEFT -> CarBridge.stepFan(-1)
                WheelCentre.KEY_RIGHT -> CarBridge.stepFan(1)
                WheelCentre.KEY_CENTRE -> if (on) CarBridge.toggleAuto() else CarBridge.startInAuto()
            }
        }

        /** As with the car's pop-up ([WheelCentre]): only with the climate on. */
        override fun held(code: Int) {
            val s = CarBridge.state.value
            if (s.hvacOn != true) return
            when (WheelCentre.held(code)) {
                WheelCentre.Held.DEFROST_FRONT -> CarBridge.toggleDefrostFront()
                WheelCentre.Held.DEFROST_REAR -> CarBridge.toggleDefrostRear()
                WheelCentre.Held.RECIRC -> CarBridge.setRecirc(WheelCentre.recircHeld(s.recirc))
                WheelCentre.Held.AC -> CarBridge.toggleAc()
                null -> if (code == WheelCentre.KEY_CENTRE) { PopupLeds.climateOffNow(); CarBridge.setHvac(false) }
            }
        }
    }
    @Volatile internal var commands: Commands = Car

    internal fun resetForTest() {
        ui.removeCallbacks(end); ui.removeCallbacks(watch); main.removeCallbacksAndMessages(following)
        opened = false; until = 0L; openedAt = 0L; waiting = 0L; lost = false; failedNow = false; function = null
        doubled = 0; otherStarAt = 0L; takenAt = 0L; escapedAt = 0L; escapes = 0; escapedIn = 0L; againAt = 0L
        joystick.resetForTest(); commands = Car; app = null
    }
}
