package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import app.mg4dash.BuildConfig
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.ClimatePopup
import app.mg4dash.climate.JoystickKeys
import app.mg4dash.climate.WheelCentre
import app.mg4dash.system.Apps
import app.mg4dash.system.HvacPopupOverlay
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Firmware
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.WheelPress
import app.mg4dash.system.WheelShortcuts
import app.mg4dash.system.WheelSide
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/**
 * The window of the steering wheel's climate pop-up.
 *
 * MG4Dash's own pop-up (22/12, #255, [ClimatePopup]): the whole panel in the middle of the screen, with no pop-up of the
 * car's under it ([showOwn], [hideOwn]); its buttons work by touch too, a touch beside it closes it.
 *
 * Over the car's pop-up otherwise (opened by a "*" that keeps its function in the car): MG4Dash's drawing over it, in a
 * window that takes no touch nor focus, shown only while the pop-up is (wheel function 2).
 *
 * With MG4Dash's joystick actions on (the default): the whole panel in MG4Dash's style ([PopupPanel], 18/12), the
 * pop-up's own images emptied by the overlay. Off: the car's own pop-up, only the calibrated set point drawn over it.
 *
 * The pop-up's panel (1257 × 490) is centred in SystemUI's window, whose frame depends on what is in front and on
 * the top bar: it is read from the window list, not assumed, and followed while the pop-up shows.
 *
 * The set point (04/12): SystemUI writes the car's whole degrees; with a calibration ([VehicleState.tempOffset])
 * the same number as MG4Dash's ([VehicleState.tempLabel]) is drawn over SystemUI's, in its style, the "°C" image left
 * as SystemUI draws it. LO, HI and "- -" are SystemUI's own; without a calibration nothing is drawn.
 */
@SuppressLint("StaticFieldLeak")
object PopupLeds {
    private const val TAG = "PopupLeds"
    /** TYPE_BOOT_PROGRESS, as the shortcuts menu: above SystemUI's pop-up (TYPE_PHONE). */
    private const val TYPE = 2021
    /** SystemUI's pop-up window, by its title in the window list. */
    private const val POPUP_WINDOW = "HvacLargeDialogImplEH32"
    private const val PANEL_W = 1257
    private const val PANEL_H = 490
    /** Synchronised backdrop drawn behind [PopupPanel] while SystemUI's own dimmed backdrop is emptied by the overlay. */
    internal const val PANEL_SCRIM = 0x99000000.toInt()
    private const val WATCH_MS = 500L
    /** How often the wheel's function is read after a "*", and for how long. */
    private const val FAST_MS = 50L
    private const val FAST_FOR_MS = 1_500L

    /*
     * The set point in the panel (SystemUI's dialog_hvac_large_eh32_not_tai): tv_ac_large_temp (74 sp, default font,
     * #FAFAFA, no font padding) then the "°C" image (60 px) in a row centred in a 260-wide column right of the cross
     * image (x 980.5 to the panel's right); below them the fan row, 20 below, 90 high (its icon). The column is centred
     * in the panel's height. The panel's background is black there.
     */
    internal const val TEMP_SP = 74f
    internal const val TEMP_COLOUR = 0xFFFAFAFA.toInt()
    private const val TEMP_COVER = 0xFF000000.toInt()
    internal const val COLUMN_CENTRE_X = 980.5f + (1257f - 980.5f) / 2f
    internal const val DEGREE_W = 60f
    private const val FAN_ROW_GAP = 20f
    private const val FAN_ROW_H = 90f

    /** The held directions' functions, lit on the panel while on. */
    enum class Lamp { DEFROST_FRONT, DEFROST_REAR, RECIRC, AC }

    /** Drawn while the pop-up is, the wheel on the climate. */
    fun shownFor(function: Int?): Boolean = function == WheelCentre.CLIMATE

    /**
     * The drawing to take away now: the wheel no longer on the climate (SystemUI closed its pop-up: its timeout, the
     * climate key) once a fast drawing had its time for the pop-up to come ([FAST_GRACE_MS]: the wheel's function
     * follows the press a little later). Unknown (a failed read): kept, the window list tells ([check]).
     */
    fun closeNow(function: Int?, sinceShownMs: Long): Boolean = function != null && !shownFor(function) && sinceShownMs >= FAST_GRACE_MS

    /** While drawn, how often the wheel's function is read (a property, cheap) to take the drawing away at once. */
    internal const val CLOSE_WATCH_MS = 40L
    private val closeReader = java.util.concurrent.Executors.newSingleThreadExecutor()

    /**
     * 06/12: away "as fast as possible" when the pop-up goes. The window list ([check], every [WATCH_MS], a
     * dumpsys of 100 ms or more) left the drawing up to 0.6 s after the pop-up had gone; the wheel's function, read
     * every [CLOSE_WATCH_MS] while drawn, says it within one read.
     */
    private val closeWatch = object : Runnable {
        override fun run() {
            if (phase !is PopupPhase.OverCarPopup) return
            closeReader.execute {
                val fn = CarProps.getInt(CarProps.SWC_FUNCTION)
                main.post {
                    val over = phase as? PopupPhase.OverCarPopup ?: return@post
                    if (closeNow(fn, android.os.SystemClock.uptimeMillis() - over.fastShownAt)) {
                        checkHiddenAt = android.os.SystemClock.uptimeMillis()
                        hide()
                        Log.i(TAG, "wheel off the climate ($fn): drawing removed at once")
                    } else main.postDelayed(this, CLOSE_WATCH_MS)
                }
            }
        }
    }

    /** The panel shows MG4Dash's joystick actions: drawn only with their setting on, else the car's own pop-up stays. */
    internal fun panelWanted(c: Context) = Prefs(c).wheelClimateLong

    /** What is on for a climate state. */
    fun lit(s: VehicleState): Set<Lamp> = buildSet {
        if (s.hvacOn == true) {
            if (s.defrostFront == true) add(Lamp.DEFROST_FRONT)
            if (s.defrostRear == true) add(Lamp.DEFROST_REAR)
            if (s.recirc == 0) add(Lamp.RECIRC)
            if (s.acOn == true) add(Lamp.AC)
        } else if (s.defrostRear == true) add(Lamp.DEFROST_REAR)
    }

    /** The panel's top left corner on the screen, from the pop-up window's frame. */
    fun panelOrigin(left: Int, top: Int, right: Int, bottom: Int): Pair<Float, Float> =
        (left + (right - left - PANEL_W) / 2f) to (top + (bottom - top - PANEL_H) / 2f)

    /**
     * The number to draw over SystemUI's for the car's set point [t] (°C), the calibration [offset] and the car's LO
     * and HI set points ([lo], [hi]); null: leave SystemUI's. SystemUI shows a number strictly between LO and HI.
     */
    fun calibrated(t: Float?, offset: Int, lo: Float, hi: Float): String? {
        if (offset == 0 || t == null || t.isNaN() || t <= 0f || t <= lo || t >= hi) return null
        // As VehicleState.tempLabel, whose offset is this one
        return Math.round(t + offset).toString()
    }

    /**
     * SystemUI's number and MG4Dash's to draw over it for [s], null: nothing. Climate off, SystemUI shows "- -"
     * (updateTemperature(0)); MG4Dash's state keeps the last set point, so its number was drawn there (04/12, the owner
     * saw 22): nothing drawn unless the climate is on.
     */
    fun drawnOver(s: VehicleState, offset: Int = VehicleState.tempOffset, on: Boolean? = s.hvacOn): Pair<String, String>? {
        if (on != true) return null
        val t = s.driverTemp ?: return null
        val ours = calibrated(t, offset, VehicleState.tempLo, VehicleState.tempHi) ?: return null
        return systemUiNumber(t) to ours
    }

    /**
     * Why MG4Dash's number is not drawn over SystemUI's for [s] (null: it is), for the log (06/12: the calibrated set
     * point missing now and then, back later, cause not seen).
     */
    fun notDrawnWhy(s: VehicleState, offset: Int = VehicleState.tempOffset, on: Boolean? = s.hvacOn): String? {
        val t = s.driverTemp
        return when {
            offset == 0 -> "no calibration"
            on != true -> "climate ${if (s.hvacOn == true) "just switched off" else "on = ${s.hvacOn}"}"
            t == null || t.isNaN() || t <= 0f -> "set point unknown ($t)"
            t <= VehicleState.tempLo || t >= VehicleState.tempHi -> "set point $t at LO / HI (${VehicleState.tempLo}..${VehicleState.tempHi})"
            else -> null
        }
    }

    /** SystemUI's number for [t]: the whole degrees, cut. */
    fun systemUiNumber(t: Float): String = t.toInt().toString()

    /**
     * Where SystemUI's number sits in the panel for its text [saic] with [p] (its size and font): the left of the
     * "°C" image (the number's right) and the baseline.
     */
    internal fun tempPlace(saic: String, p: Paint): Pair<Float, Float> {
        val w = p.measureText(saic)
        val fm = p.fontMetrics
        val textH = fm.descent - fm.ascent
        val rowH = maxOf(textH, 62f)
        val top = (PANEL_H - (rowH + FAN_ROW_GAP + FAN_ROW_H)) / 2f
        val right = COLUMN_CENTRE_X - (w + DEGREE_W) / 2f + w
        val baseline = top + (rowH - textH) / 2f - fm.ascent
        return right to baseline
    }

    /**
     * "mFrame=[l,t][r,b]" of the pop-up's window in `dumpsys window windows`, null if not shown: absent, without a
     * surface yet, or not laid out yet (an empty frame, [0,0][0,0], for a moment after SystemUI adds it: taken for the
     * real one, it moved MG4Dash's drawing off the screen from the second pop-up on, 04/12).
     */
    fun frameIn(dump: List<String>, window: String = POPUP_WINDOW): IntArray? {
        var inPopup = false
        var frame: IntArray? = null
        var surface: Boolean? = null
        fun result() = frame?.takeIf { surface != false && it[2] > it[0] && it[3] > it[1] }
        for (l in dump) {
            val t = l.trim()
            if (t.startsWith("Window #")) {
                if (inPopup) return result()
                inPopup = t.contains(window)
            } else if (inPopup && t.startsWith("mFrame=")) {
                val n = Regex("-?\\d+").findAll(t.substringBefore(" last")).map { it.value.toInt() }.toList()
                if (n.size >= 4) frame = intArrayOf(n[0], n[1], n[2], n[3])
            } else if (inPopup && t.contains("mHasSurface=")) surface = t.contains("mHasSurface=true")
        }
        return if (inPopup) result() else null
    }

    /**
     * The window's own thread (04/12): on MG4Dash's main thread, busy drawing the home screen, a drawing due 160 ms after
     * the press came 260 to 330 ms after it. Here it comes when asked. (Tests: the main looper.)
     */
    internal val main by lazy {
        if (BuildConfig.MOCK) Handler(Looper.getMainLooper())
        else Handler(android.os.HandlerThread("popup-ui", android.os.Process.THREAD_PRIORITY_DISPLAY).apply { start() }.looper)
    }
    /** Explicit lifecycle of the pop-up window: at most one phase is active at any time. */
    internal sealed interface PopupPhase {
        data object Hidden : PopupPhase
        class Parked(val view: LampsView, val lp: WindowManager.LayoutParams) : PopupPhase
        class OverCarPopup(
            val view: LampsView,
            var frame: IntArray,
            var fastShownAt: Long = 0L,
            val parkedLp: WindowManager.LayoutParams? = null
        ) : PopupPhase
        class OwnPopup(
            val view: LampsView,
            val parkedLp: WindowManager.LayoutParams? = null
        ) : PopupPhase
    }

    private var app: Context? = null
    @Volatile private var phase: PopupPhase = PopupPhase.Hidden
    private val activeView: LampsView?
        get() = when (val p = phase) {
            is PopupPhase.OverCarPopup -> p.view
            is PopupPhase.OwnPopup -> p.view
            PopupPhase.Hidden, is PopupPhase.Parked -> null
        }
    private val isOwn: Boolean
        get() = phase is PopupPhase.OwnPopup
    private var stateJob: Job? = null
    @Volatile private var fastUntil = 0L

    /**
     * Shown while the wheel is on the climate and SystemUI's pop-up is really on the screen (laid out, with a
     * surface): never before it (MG4Dash's number alone over the home screen), moved if its frame changes. Read
     * often for a moment after a "*", then every [WATCH_MS].
     */
    private val check = object : Runnable {
        override fun run() {
            val c = app ?: return
            closeReader.execute {
                // Unknown (a failed read): the window list alone tells
                val fn = CarProps.getInt(CarProps.SWC_FUNCTION)
                val on = fn == null || shownFor(fn)
                val f = if (on) frame() else null
                main.post {
                    // MG4Dash's own pop-up: nothing of the car's to follow
                    if (isOwn) return@post
                    val fast = android.os.SystemClock.uptimeMillis() < fastUntil
                    noPopup = noPopupAfter(noPopup, fn, f != null, sinceStar())
                    val over = phase as? PopupPhase.OverCarPopup
                    if (f == null) {
                        // A drawing put by the fast path keeps while the wheel is on the climate: the pop-up is
                        // listed a little later; the wheel not on it, the pop-up did not open: removed
                        // Put by the fast path: left alone until the pop-up has had time to come (04/12: removed at
                        // +142 ms, the wheel not yet on the climate, then put back at +462 ms, SystemUI's number seen)
                        if (over != null && android.os.SystemClock.uptimeMillis() - over.fastShownAt < FAST_GRACE_MS) {
                            main.removeCallbacks(this); main.postDelayed(this, FAST_MS); return@post
                        }
                        if (over != null) checkHiddenAt = android.os.SystemClock.uptimeMillis()
                        val was = over != null
                        hide()
                        if (shownFor(fn) || fast || was) { main.removeCallbacks(this); main.postDelayed(this, if (fast) FAST_MS else WATCH_MS) }
                        return@post
                    }
                    if (!f.contentEquals(lastFrame)) {
                        lastFrame = f
                        Prefs(c).raw.edit().putString(FRAME_PREF, f.joinToString(",")).apply()
                    }
                    // Just closed at the press: the pop-up is still listed for a moment, not shown again
                    if (over == null && android.os.SystemClock.uptimeMillis() - closedAt < CLOSED_FOR_MS) {
                        main.removeCallbacks(this); main.postDelayed(this, FAST_MS); return@post
                    }
                    if (over == null) show(c, f)
                    else if (!f.contentEquals(over.frame)) {
                        val (x, y) = panelOrigin(f[0], f[1], f[2], f[3])
                        over.view.moveTo(x, y); over.frame = f
                        Log.i(TAG, "pop-up frame now [${f.joinToString()}]: panel at ($x, $y)")
                    }
                    main.removeCallbacks(this); main.postDelayed(this, WATCH_MS)
                }
            }
        }
    }

    /**
     * A "*" (left or right, the same) set to SystemUI's climate pop-up in MG4Dash (04/12): only then does MG4Dash
     * draw over the pop-up.
     */
    fun armed(c: Context): Boolean = WheelSide.values().any {
        WheelShortcuts.action(c, it, WheelPress.SHORT) == WheelShortcuts.HVAC_POPUP
    }

    private const val HVAC_EVERY_MS = 250L
    /** How long a climate switched off by MG4Dash counts before the car's state says so. */
    private const val OFF_FOR_MS = 6_000L

    /** MG4Dash switched the climate off (the wheel's centre held): its number goes at once, before the car reports it. */
    fun climateOffNow() { main.post { activeView?.offNow() } }

    /** What the driver has just chosen in MG4Dash's own pop-up ([s]), shown at once: [LampsView.chosen]. */
    internal fun chosen(s: VehicleState) { main.post { (phase as? PopupPhase.OwnPopup)?.view?.chosen(s) } }

    /** The look changed (dark or light, style, colours, language): the panel made again, shown or parked. */
    fun themeChanged() {
        main.post {
            when (val p = phase) {
                PopupPhase.Hidden -> {}
                is PopupPhase.Parked -> p.view.retheme()
                is PopupPhase.OverCarPopup -> p.view.retheme()
                is PopupPhase.OwnPopup -> p.view.retheme()
            }
        }
    }

    /** A "*" was pressed: the pop-up may come or go; the wheel's function is read often for a moment. */
    fun starPressed(context: Context, code: Int = 0, down: Boolean = false, long: Boolean = false) {
        if (!armed(context)) { main.post { hide(); unpark() }; return }
        val side = WheelShortcuts.side(code, Firmware.gen)
        val sideArmed = side != null && WheelShortcuts.action(context, side, WheelPress.SHORT) == WheelShortcuts.HVAC_POPUP
        // MG4Dash's own pop-up: opened by the press itself, nothing of the car's to draw over
        if (sideArmed && ClimatePopup.own(context)) return
        if (down && !long) ClimatePopup.otherStar()
        if (!HvacPopupOverlay.fits(context)) return
        app = context.applicationContext
        measure(code, down, long)
        val c = context.applicationContext
        main.post {
            if (lastFrame == null) lastFrame = savedFrame(c)
            if (phase is PopupPhase.Hidden) park(c)
            val st = CarBridge.state.value
            val drawn = activeView != null
            // SystemUI often closes before MG4Dash hears the press: the checks may have removed the drawing just before
            val justHidden = android.os.SystemClock.uptimeMillis() - checkHiddenAt < JUST_HIDDEN_MS
            val decision = fastOnPress(down, long, sideArmed, drawn || justHidden, fastPending, lastFrame != null, st, panelWanted(c),
                // SystemUI shows no pop-up over the car's own climate page
                noPopup || WheelShortcuts.topPackage(c) == Apps.HVAC.packageName)
            if (down && !long) Log.i(TAG, "fast: press → $decision (armed side $sideArmed, drawn $drawn, pending $fastPending, " +
                "frame ${lastFrame != null}, climate ${st.hvacOn}, set ${st.driverTemp}) +${sinceStar()} ms")
            when (decision) {
                Fast.OPEN -> {
                    fastPending = true
                    val delay = delayMs(c)
                    if (delay <= 0) fastShow.run() else main.postDelayed(fastShow, delay)
                }
                Fast.CLOSE -> { fastPending = false; main.removeCallbacks(fastShow); closedAt = android.os.SystemClock.uptimeMillis(); hide(); Log.i(TAG, "fast: drawing removed at the press, +${sinceStar()} ms") }
                Fast.CANCEL -> { fastPending = false; main.removeCallbacks(fastShow); Log.i(TAG, "fast: second press, drawing not put") }
                Fast.NONE -> {}
            }
        }
        main.post { checkOften() }
    }

    private fun checkOften() {
        fastUntil = android.os.SystemClock.uptimeMillis() + FAST_FOR_MS
        main.removeCallbacks(check)
        check.run()
    }

    // ---- MG4Dash's own pop-up ([ClimatePopup]), on the window's thread ----

    /** Shown in the middle of the screen; false when Android refuses its window. */
    internal fun showOwn(context: Context): Boolean {
        val c = context.applicationContext
        app = c
        if (isOwn) return true
        fastPending = false; main.removeCallbacks(fastShow); main.removeCallbacks(check)
        hide()
        starDownAt = ClimatePopup.openedAt
        if (phase is PopupPhase.Hidden) park(c)
        val f = screen(c)
        if (show(c, f, mine = true)) return true
        // The window made ahead no longer takes: a new one
        unpark()
        return show(c, f, mine = true)
    }

    internal fun hideOwn() { if (isOwn) hide() }

    /** The car opened its own pop-up too: the panel stays as the drawing over it, the touches and the joystick are the car's. */
    internal fun handOver() {
        main.post {
            val p = phase as? PopupPhase.OwnPopup
            if (p != null) {
                phase = PopupPhase.OverCarPopup(
                    view = p.view,
                    frame = screen(p.view.context),
                    fastShownAt = android.os.SystemClock.uptimeMillis(),
                    parkedLp = p.parkedLp
                )
                try { touchable(p.view, false) } catch (e: Throwable) { Log.w(TAG, "handed over: ${e.message}"); hide() }
                main.removeCallbacks(closeWatch); main.postDelayed(closeWatch, CLOSE_WATCH_MS)
            }
            checkOften()
        }
    }

    /** The car's own pop-up is open under MG4Dash's drawing, or has just closed at this very press. */
    internal fun overCars(): Boolean = phase is PopupPhase.OverCarPopup ||
        checkHiddenAt > 0L && android.os.SystemClock.uptimeMillis() - checkHiddenAt < JUST_HIDDEN_MS

    /** Tests: MG4Dash's own pop-up on the screen (true), a drawing over the car's (false), nothing (null). */
    internal fun shownForTest(): Boolean? = when (phase) {
        is PopupPhase.OwnPopup -> true
        is PopupPhase.OverCarPopup -> false
        PopupPhase.Hidden, is PopupPhase.Parked -> null
    }

    internal fun resetForTest() {
        main.removeCallbacksAndMessages(null)
        hide(); unpark()
        checkHiddenAt = 0L; closedAt = 0L; fastUntil = 0L; fastPending = false; noPopup = false; app = null
    }

    private fun screen(c: Context): IntArray {
        val p = android.graphics.Point()
        @Suppress("DEPRECATION")
        (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealSize(p)
        return intArrayOf(0, 0, p.x, p.y)
    }

    /** The touches: MG4Dash's own pop-up takes them all, as the car's; a drawing over the car's none. */
    private fun flagsFor(flags: Int, touches: Boolean) =
        if (touches) flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() else flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE

    private fun touchable(v: View, touches: Boolean) {
        val lp = v.layoutParams as WindowManager.LayoutParams
        lp.flags = flagsFor(lp.flags, touches)
        (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).updateViewLayout(v, lp)
    }

    // ---- Timing (04/12): the star's raw events against the wheel's function and the pop-up, in the log ----
    @Volatile private var starDownAt = 0L
    @Volatile private var measuring = false

    /** Since the last "*" press (its raw "down"), in ms; -1 if none in the last 5 s. */
    internal fun sinceStar(): Long = android.os.SystemClock.uptimeMillis().minus(starDownAt).takeIf { starDownAt > 0 && it < 5_000 } ?: -1

    private fun measure(code: Int, down: Boolean, long: Boolean) {
        val now = android.os.SystemClock.uptimeMillis()
        if (down && !long) starDownAt = now
        Log.i(TAG, "timing: star $code ${if (down) "down" else "up"}${if (long) " (long)" else ""} at +${sinceStar()} ms")
        if (!down || long || measuring) return
        measuring = true
        Thread({
            try {
                var last = CarProps.getInt(CarProps.SWC_FUNCTION)
                Log.i(TAG, "timing: wheel function $last at the press")
                val end = now + 1_500
                while (android.os.SystemClock.uptimeMillis() < end) {
                    val v = CarProps.getInt(CarProps.SWC_FUNCTION)
                    if (v != last) { Log.i(TAG, "timing: wheel function $last → $v at +${sinceStar()} ms"); last = v }
                    Thread.sleep(10)
                }
            } catch (_: Throwable) {} finally { measuring = false }
        }, "popup-timing").start()
    }

    // ---- Fast path (04/12), on top of the checks above which stay as the safety ----
    /*
     * Measured on the car (20:45, 7 openings, 7 closings): SystemUI reacts to the star's press, not its release. Press →
     * SystemUI's mDialog.show(): 28 to 145 ms (median 98); press → its dismiss: −55 to +83 ms (it often comes before
     * MG4Dash even hears the press). The wheel's function read at the press is already the new one or not yet, either
     * way: not used. Open or not is what MG4Dash knows: its drawing shown, or about to be.
     */
    /** After the press: 200 ms (06/12, tried on the car: at once, then 100 ms, still came before SystemUI's pop-up). */
    internal const val FAST_DELAY_MS = 200L
    /** The whole panel may come before SystemUI's pop-up, it stands alone: at once, so that SystemUI's is never seen. */
    internal const val PANEL_DELAY_MS = 0L
    /** How long a fast drawing waits for the pop-up to be listed before the checks may take it away. */
    internal const val FAST_GRACE_MS = 1_000L
    /** A press this soon after the checks removed the drawing (SystemUI closed the pop-up first): a close, not an opening. */
    internal const val JUST_HIDDEN_MS = 200L
    @Volatile private var checkHiddenAt = 0L
    /** The pop-up's last frame ("l,t,r,b", car-wide). */
    internal const val FRAME_PREF = "popup_frame"

    enum class Fast { OPEN, CLOSE, CANCEL, NONE }

    /**
     * The wheel is on the climate but SystemUI shows no pop-up (closed by a touch outside it, or the car's climate page
     * in front): the next press only takes the wheel off the climate, nothing to draw (18/12 review: an empty panel
     * stayed about 1 s).
     */
    private var noPopup = false

    /** [noPopup] after a check: the wheel's [function], the pop-up [listed] or not, [sinceStarMs] since the last press (-1: long ago). */
    internal fun noPopupAfter(before: Boolean, function: Int?, listed: Boolean, sinceStarMs: Long): Boolean = when {
        listed || function != null && !shownFor(function) -> false
        shownFor(function) && sinceStarMs !in 0 until FAST_GRACE_MS -> true
        else -> before
    }

    /**
     * What a raw star event does at once. [sideArmed]: this star's short press opens the pop-up from MG4Dash; [drawn]:
     * MG4Dash's drawing is shown; [pending]: about to be. Opened only with a known frame (else the checks alone) and, for
     * the number alone (no [panel]), with the climate on and a number set point.
     */
    fun fastOnPress(down: Boolean, long: Boolean, sideArmed: Boolean, drawn: Boolean, pending: Boolean, frameKnown: Boolean,
                    s: VehicleState, panel: Boolean = false, noPopup: Boolean = false): Fast = when {
        !down || long || !sideArmed -> Fast.NONE
        drawn -> Fast.CLOSE
        pending -> Fast.CANCEL
        !frameKnown || noPopup -> Fast.NONE
        panel -> Fast.OPEN
        s.hvacOn != true -> Fast.NONE
        s.driverTemp.let { t -> t == null || t <= VehicleState.tempLo || t >= VehicleState.tempHi } -> Fast.NONE
        else -> Fast.OPEN
    }

    /** The opening's delay, set by adb while trying (`settings put global mg4dash_popup_delay_ms N`), read at each press. */
    internal const val DELAY_KEY = "mg4dash_popup_delay_ms"

    internal fun delayMs(c: Context): Long {
        val usual = if (panelWanted(c)) PANEL_DELAY_MS else FAST_DELAY_MS
        return try {
            android.provider.Settings.Global.getInt(c.contentResolver, DELAY_KEY, usual.toInt()).coerceIn(0, 1_000).toLong()
        } catch (_: Throwable) { usual }
    }

    private var lastFrame: IntArray? = null
    private var fastPending = false
    private var closedAt = 0L
    /** After a close at the press, how long the pop-up still listed is not drawn over again. */
    private const val CLOSED_FOR_MS = 700L

    private val fastShow = Runnable {
        fastPending = false
        val c = app ?: return@Runnable
        val f = lastFrame ?: return@Runnable
        if (activeView != null) return@Runnable
        if (show(c, f)) {
            (phase as? PopupPhase.OverCarPopup)?.fastShownAt = android.os.SystemClock.uptimeMillis()
        }
        Log.i(TAG, "fast: drawing put at the last frame, +${sinceStar()} ms after the press")
    }

    private fun savedFrame(c: Context): IntArray? = Prefs(c).raw.getString(FRAME_PREF, null)
        ?.split(',')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 4 }?.toIntArray()

    private fun frame(): IntArray? = try {
        val p = Runtime.getRuntime().exec(arrayOf("dumpsys", "window", "windows"))
        val lines = p.inputStream.bufferedReader().readLines(); p.waitFor()
        frameIn(lines)
    } catch (e: Throwable) { Log.w(TAG, "pop-up frame: ${e.message}"); null }

    /*
     * The window is made once and parked off the screen (04/12: added at each opening it took 140 to 230 ms, its first
     * frame 350 to 420 ms after the press). Showing moves it onto the screen, hiding moves it off: one frame each. Off
     * the screen it covers nothing, so other apps' touches are never seen as obscured.
     */
    private const val PARKED_X = 10_000
    private var parkedJob: Job? = null

    private fun params(x: Int) = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, TYPE,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.START; windowAnimations = 0; title = "MG4Dash climate pop-up"; this.x = x
        // Drawn by the GPU: a full-screen software layer took 75 to 125 ms to draw after the move (04/12)
        flags = flags or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
    }

    /** The parked window, made ahead (on the window's thread), its contents laid out with the current state. */
    private fun park(c: Context) {
        if (phase !is PopupPhase.Hidden) return
        val f = lastFrame ?: savedFrame(c) ?: c.resources.displayMetrics.let { intArrayOf(0, 0, it.widthPixels, it.heightPixels) }
        val (x, y) = panelOrigin(f[0], f[1], f[2], f[3])
        val v = LampsView(c, x, y)
        val lp = params(PARKED_X)
        try {
            (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(v, lp)
            v.update(CarBridge.state.value)
            phase = PopupPhase.Parked(v, lp)
            // Kept up to date while parked: at the press nothing is left to draw, the window only moves
            parkedJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                CarBridge.state.distinctUntilChangedBy { hvacKey(it) }.collect { s -> main.post { v.update(s) } }
            }
            Log.i(TAG, "pop-up drawing parked off the screen, ready")
        } catch (e: Throwable) { Log.w(TAG, "parked window: ${e.message}") }
    }

    private fun unpark() {
        val hasParked = when (val p = phase) {
            is PopupPhase.Parked -> true
            is PopupPhase.OverCarPopup -> p.parkedLp != null
            is PopupPhase.OwnPopup -> p.parkedLp != null
            PopupPhase.Hidden -> false
        }
        if (!hasParked) return
        if (activeView != null) hide()
        val p = phase as? PopupPhase.Parked ?: return
        phase = PopupPhase.Hidden
        parkedJob?.cancel(); parkedJob = null
        try { (p.view.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(p.view) } catch (_: Throwable) {}
    }

    /** Ready ahead when a star opens the pop-up from MG4Dash (at MG4Dash's start and after a star setting changes). */
    fun prepare(c: Context) {
        if (Maintenance.blocks(c, "PopupLeds")) return
        val app = c.applicationContext
        main.post { if (armed(app) && (ClimatePopup.own(app) || HvacPopupOverlay.fits(app))) park(app) else unpark() }
    }

    /** [mine]: MG4Dash's own pop-up, else the drawing over the car's. */
    private fun show(c: Context, f: IntArray, mine: Boolean = false): Boolean {
        val (x, y) = panelOrigin(f[0], f[1], f[2], f[3])
        val parked = phase as? PopupPhase.Parked
        val v: LampsView
        val plp: WindowManager.LayoutParams?
        try {
            if (parked != null) {
                val p = parked.view
                plp = parked.lp
                p.moveTo(x, y)
                p.update(CarBridge.state.value)
                plp.x = 0
                plp.flags = flagsFor(plp.flags, mine)
                (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).updateViewLayout(p, plp)
                // 13/12: a window moved without a size change is not drawn again; what was drawn while parked (at
                // x 10 000, everything placed off the canvas) stayed on screen, SystemUI's own number
                // showing until a set point change redrew it
                p.invalidate()
                v = p
            } else {
                plp = null
                v = LampsView(c, x, y)
                (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(v, params(0).apply { flags = flagsFor(flags, mine) })
                v.update(CarBridge.state.value)
            }
            phase = if (mine) PopupPhase.OwnPopup(v, plp) else PopupPhase.OverCarPopup(v, f, parkedLp = plp)
            v.firstFrame = true
            v.onScreen = true
            v.logTemp()
            main.removeCallbacks(closeWatch); if (!mine) main.postDelayed(closeWatch, CLOSE_WATCH_MS)
            stateJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                // The climate switched on or off while the pop-up shows (wheel, button, screen): read at once, not at
                // the next regular poll (1 to 5 s)
                // The number also follows what is not in the car's state (10/12: at the first opening after a
                // start the car's own number stayed until the set point changed): the set point range learned from
                // the car and the calibration, both read after the drawing was made
                launch { while (true) { CarBridge.refreshHvacNow(); kotlinx.coroutines.delay(HVAC_EVERY_MS); main.post { v.update(CarBridge.state.value) } } }
                CarBridge.state.distinctUntilChangedBy { hvacKey(it) }.collect { s -> main.post { v.update(s) } }
            }
            Log.i(TAG, if (mine) "MG4Dash's own climate pop-up shown${if (parked != null) " (moved on)" else ""}, panel at ($x, $y), +${sinceStar()} ms after the star"
                else "climate pop-up at [${f.joinToString()}]: drawing shown${if (parked != null) " (moved on)" else ""}, panel at ($x, $y), +${sinceStar()} ms after the star")
            return true
        } catch (e: Throwable) { Log.w(TAG, "drawing: ${e.message}"); if (mine) hide(); return false }
    }

    private fun hvacKey(s: VehicleState) = listOf(s.hvacOn, s.driverTemp, s.fanSpeed, s.autoOn, s.acOn, s.recirc, s.defrostFront, s.defrostRear)

    private fun hide() {
        val (v, mine, plp) = when (val p = phase) {
            is PopupPhase.OwnPopup -> Triple(p.view, true, p.parkedLp)
            is PopupPhase.OverCarPopup -> Triple(p.view, false, p.parkedLp)
            PopupPhase.Hidden, is PopupPhase.Parked -> return
        }
        phase = if (plp != null) PopupPhase.Parked(v, plp) else PopupPhase.Hidden
        v.onScreen = false; v.forgetLog()
        stateJob?.cancel(); stateJob = null
        try {
            if (plp != null) {
                plp.x = PARKED_X
                plp.flags = flagsFor(plp.flags, false)
                (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).updateViewLayout(v, plp)
            } else (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(v)
        } catch (e: Throwable) {
            // Never left on the screen, taking its touches
            Log.w(TAG, "drawing not moved away: ${e.message}"); if (plp != null) unpark()
        }
        if (!mine) Log.i(TAG, "climate pop-up gone: drawing hidden, +${sinceStar()} ms after the star")
    }

    internal class LampsView(c: Context, var panelX: Float, var panelY: Float) : View(c) {
        /** The whole panel (MG4Dash's joystick actions on), else the calibrated number alone. */
        private var panel: PopupPanel? = null
        /** What the panel shows; null: the number alone. */
        internal var shown: PopupPanel.Shown? = null; private set

        fun retheme() { panel = null; refresh(); invalidate() }

        override fun onConfigurationChanged(newConfig: android.content.res.Configuration?) {
            super.onConfigurationChanged(newConfig); retheme()
        }

        /** SystemUI's number and ours (null: nothing drawn over the set point). */
        internal var temp: Pair<String, String>? = null; private set
        /** On the screen (not parked): the changes are logged. */
        var onScreen = false
            set(on) { field = on; answerAt = 0L; press(null) }
        private var loggedWhy: String? = "-"

        fun forgetLog() { loggedWhy = "-" }

        /** The set point drawn or why not, logged when it changes while on the screen. */
        fun logTemp() {
            val s = last ?: return
            if (shown != null) return
            val switchedOff = offAt > 0L && android.os.SystemClock.uptimeMillis() - offAt < OFF_FOR_MS
            val why = notDrawnWhy(s, on = if (switchedOff) false else s.hvacOn)
            if (why == loggedWhy) return
            loggedWhy = why
            Log.i(TAG, if (why == null) "set point ${temp?.second} drawn over SystemUI's ${temp?.first} (calibration ${VehicleState.tempOffset})"
                else "set point not drawn: $why, SystemUI's own number shown")
        }
        private val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEMP_COLOUR; typeface = android.graphics.Typeface.DEFAULT
            textSize = TEMP_SP * c.resources.displayMetrics.scaledDensity
        }
        private val cover = Paint().apply { color = TEMP_COVER }
        private val loc = IntArray(2)


        fun moveTo(x: Float, y: Float) { if (x != panelX || y != panelY) { panelX = x; panelY = y; invalidate() } }

        private var offAt = 0L
        private var last: VehicleState? = null
        /** Until then the panel keeps what the driver has just chosen. */
        private var answerAt = 0L

        fun offNow() { offAt = android.os.SystemClock.uptimeMillis(); refresh() }

        /**
         * What the driver has just chosen is shown at once, then nothing of what the car reads for [CarBridge.ANSWER_MS]:
         * it goes through the old values and others before it settles, and the panel flickered (the owner, 22/12).
         */
        fun chosen(s: VehicleState) {
            last = s; refresh()
            answerAt = android.os.SystemClock.uptimeMillis() + CarBridge.ANSWER_MS
            main.postDelayed({ last?.let { update(it) } }, CarBridge.ANSWER_MS)
        }

        /** The car's state. */
        fun update(s: VehicleState) {
            last = s
            if (android.os.SystemClock.uptimeMillis() >= answerAt) refresh()
        }

        private fun refresh() {
            val s = last ?: return
            if (s.hvacOn == false) offAt = 0L
            val switchedOff = offAt > 0L && android.os.SystemClock.uptimeMillis() - offAt < OFF_FOR_MS
            val on = if (switchedOff) false else s.hvacOn
            // The joystick setting off: the car's own popup, only the calibrated temperature drawn
            val whole = if (panelWanted(context)) PopupPanel.shown(s, on) else null
            val next = if (whole == null) drawnOver(s, on = on) else null
            if (whole != null && panel == null) panel = PopupPanel(context)
            // For the log: a value that would come back, a car slower to answer than those tried
            if (onScreen && whole != null && whole != shown) Log.i(TAG, "panel: ${whole.temp}, fan ${whole.fan}, on ${whole.lit}")
            if (next != temp || whole != shown) { temp = next; shown = whole; invalidate() }
            if (onScreen) logTemp()
        }

        /** The panel's button under the finger. */
        private var finger: PopupPanel.Key? = null
        /** AUTO held: the climate off, as the joystick's centre. The other keys' held functions have their own button. */
        private val hold = Runnable { press(null); ClimatePopup.touched(WheelCentre.KEY_CENTRE, held = true) }

        private fun press(k: PopupPanel.Key?) {
            if (k == finger) return
            finger = k; main.removeCallbacks(hold); invalidate()
            if (k == PopupPanel.Key.AUTO) main.postDelayed(hold, JoystickKeys.HELD_MS)
        }

        /** Only MG4Dash's own pop-up gets touches: its buttons, at the release; one beside the panel closes it, as the car's. */
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            val x = e.rawX - panelX; val y = e.rawY - panelY
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN ->
                    if (x < 0 || x > PANEL_W || y < 0 || y > PANEL_H) ClimatePopup.close("a touch beside it") else press(PopupPanel.keyAt(x, y))
                // Slid off it: nothing
                android.view.MotionEvent.ACTION_MOVE -> if (finger?.under(x, y) == false) press(null)
                android.view.MotionEvent.ACTION_UP -> finger?.let { press(null); ClimatePopup.touched(it.code, it.held) }
                android.view.MotionEvent.ACTION_CANCEL -> press(null)
            }
            return true
        }

        /** Set when shown: the first frame really drawn is logged against the star's press. */
        var firstFrame = true

        override fun onDraw(canvas: Canvas) {
            if (firstFrame) { firstFrame = false; Log.i(TAG, "timing: first frame drawn +${sinceStar()} ms after the press") }
            getLocationOnScreen(loc)
            val whole = shown; val p = panel
            if (whole != null && p != null) {
                canvas.drawColor(PANEL_SCRIM)
                // On whole pixels, as SystemUI places its own (331 of 331.5)
                canvas.save(); canvas.translate(kotlin.math.floor(panelX) - loc[0], kotlin.math.floor(panelY) - loc[1]); p.draw(canvas, whole, finger); canvas.restore()
                return
            }
            temp?.let { (saic, ours) ->
                val (right, base) = tempPlace(saic, tempPaint)
                val x = panelX + right - loc[0]; val y = panelY + base - loc[1]
                val fm = tempPaint.fontMetrics
                // Covers SystemUI's number and leaves room for ours, both ending at the "°C" image
                val left = x - maxOf(tempPaint.measureText(saic), tempPaint.measureText(ours))
                canvas.drawRect(left - 4f, y + fm.ascent, x, y + fm.descent, cover)
                tempPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(ours, x, y, tempPaint)
            }
        }
    }
}
