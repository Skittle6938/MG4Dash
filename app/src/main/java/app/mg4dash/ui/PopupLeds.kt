package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.WheelCentre
import app.mg4dash.system.HvacPopupOverlay
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.WheelPress
import app.mg4dash.system.WheelShortcuts
import app.mg4dash.system.WheelSide
import app.mg4dash.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The live indicators of the steering wheel's climate pop-up (30/11, owner's style A): the overlay's cross image
 * holds four symbols (windscreen defrost, rear defrost, recirculation, A/C) each with an unlit bar under it; MG4Dash
 * lights the bar of each function that is on, in a window that takes no touch nor focus, shown only while the
 * pop-up is (wheel function 2).
 *
 * The pop-up's panel (1257 × 490) is centred in SystemUI's window, whose frame depends on what is in front and on
 * the top bar: it is read from the window list, not assumed, and followed while the pop-up shows.
 *
 * The set point (04/12, owner): SystemUI writes the car's whole degrees; with a calibration ([VehicleState.tempOffset])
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
    private const val WATCH_MS = 500L
    /** The bars' top left corners in the panel (overlay/hvacpopup, from the cross image's unlit bars). */
    internal val BARS = mapOf(
        Lamp.DEFROST_FRONT to (816.5f to 145f),
        Lamp.AC to (896.5f to 348f),
        Lamp.DEFROST_REAR to (624.5f to 403f),
        Lamp.RECIRC to (544.5f to 198f),
    )
    private const val BAR_W = 16f
    private const val BAR_H = 4f
    private const val LIT = 0xFF4EF4FF.toInt()
    private const val HALO = 0xAA4EF4FF.toInt()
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

    enum class Lamp { DEFROST_FRONT, DEFROST_REAR, RECIRC, AC }

    /** The lamps are shown while the pop-up is, the wheel on the climate. */
    fun shownFor(function: Int?): Boolean = function == WheelCentre.CLIMATE

    /** The lamps lit for a climate state. */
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
     * (04/12, owner saw MG4Dash's number there): nothing drawn.
     */
    fun drawnOver(s: VehicleState, offset: Int = VehicleState.tempOffset): Pair<String, String>? {
        if (s.hvacOn != true) return null
        val t = s.driverTemp ?: return null
        val ours = calibrated(t, offset, VehicleState.tempLo, VehicleState.tempHi) ?: return null
        return systemUiNumber(t) to ours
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
    fun frameIn(dump: List<String>): IntArray? {
        var inPopup = false
        var frame: IntArray? = null
        var surface: Boolean? = null
        fun result() = frame?.takeIf { surface != false && it[2] > it[0] && it[3] > it[1] }
        for (l in dump) {
            val t = l.trim()
            if (t.startsWith("Window #")) {
                if (inPopup) return result()
                inPopup = t.contains(POPUP_WINDOW)
            } else if (inPopup && t.startsWith("mFrame=")) {
                val n = Regex("-?\\d+").findAll(t.substringBefore(" last")).map { it.value.toInt() }.toList()
                if (n.size >= 4) frame = intArrayOf(n[0], n[1], n[2], n[3])
            } else if (inPopup && t.contains("mHasSurface=")) surface = t.contains("mHasSurface=true")
        }
        return if (inPopup) result() else null
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var app: Context? = null
    private var view: LampsView? = null
    private var viewFrame: IntArray? = null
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
            Thread {
                val on = shownFor(CarProps.getInt(CarProps.SWC_FUNCTION))
                val f = if (on) frame() else null
                main.post {
                    val fast = android.os.SystemClock.uptimeMillis() < fastUntil
                    if (f == null) {
                        hide()
                        if (on || fast) { main.removeCallbacks(this); main.postDelayed(this, if (fast) FAST_MS else WATCH_MS) }
                        return@post
                    }
                    val v = view
                    if (v == null) show(c, f)
                    else if (!f.contentEquals(viewFrame)) {
                        val (x, y) = panelOrigin(f[0], f[1], f[2], f[3])
                        v.moveTo(x, y); viewFrame = f
                        Log.i(TAG, "pop-up frame now [${f.joinToString()}]: panel at ($x, $y)")
                    }
                    main.removeCallbacks(this); main.postDelayed(this, WATCH_MS)
                }
            }.start()
        }
    }

    /** A "*" was pressed: the pop-up may come or go; the wheel's function is read often for a moment. */
    fun starPressed(context: Context) {
        if (listening) {
            burst()
            // Safety net (04/12): whatever the fast path did, the pop-up open and nothing drawn yet: drawn now
            main.removeCallbacks(safetyNet); main.postDelayed(safetyNet, SAFETY_MS)
            return
        }
        if (!HvacPopupOverlay.fits(context)) return
        app = context.applicationContext
        main.post {
            fastUntil = android.os.SystemClock.uptimeMillis() + FAST_FOR_MS
            main.removeCallbacks(check)
            check.run()
        }
    }

    private fun frame(): IntArray? = try {
        val p = Runtime.getRuntime().exec(arrayOf("dumpsys", "window", "windows"))
        val lines = p.inputStream.bufferedReader().readLines(); p.waitFor()
        frameIn(lines)
    } catch (e: Throwable) { Log.w(TAG, "pop-up frame: ${e.message}"); null }

    private fun show(c: Context, f: IntArray) {
        val (x, y) = panelOrigin(f[0], f[1], f[2], f[3])
        val v = LampsView(c, x, y)
        val lp = params(0)
        try {
            (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(v, lp)
            view = v
            viewFrame = f
            v.update(CarBridge.state.value)
            stateJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                CarBridge.state.collect { s -> v.update(s) }
            }
            Log.i(TAG, "climate pop-up at [${f.joinToString()}]: lamps shown, panel at ($x, $y)")
        } catch (e: Throwable) { Log.w(TAG, "lamps: ${e.message}") }
    }

    private fun hide() {
        val v = view ?: return
        view = null; viewFrame = null
        stateJob?.cancel(); stateJob = null
        try { (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(v) } catch (_: Throwable) {}
        Log.i(TAG, "climate pop-up gone: lamps hidden")
    }

    // ---- Armed (04/12, owner): a "*" set to the pop-up in MG4Dash, the drawing comes and goes with it ----

    /** After the wheel turns to the climate, SystemUI shows its pop-up about this much later (its log, 04/12). */
    internal const val SHOW_DELAY_MS = 70L
    private const val VERIFY_EVERY_MS = 100L
    private const val VERIFY_FOR_MS = 1_500L
    /** The pop-up's last frame (car-wide, "l,t,r,b"): the drawing is shown there at once. */
    internal const val FRAME_PREF = "popup_frame"

    /**
     * A "*" (left or right, the same) set to SystemUI's climate pop-up in MG4Dash. Only then does MG4Dash listen to
     * the wheel's function and keep its window ready; otherwise the pop-up (opened by the car's own "*" setting) is
     * followed as before, from the "*" presses, with nothing running meanwhile.
     */
    fun armed(c: Context): Boolean = WheelSide.values().any {
        WheelShortcuts.action(c, it, WheelPress.SHORT) == WheelShortcuts.HVAC_POPUP
    }

    /** Armed now: listening to the wheel's function, the window ready. */
    @Volatile internal var listening = false
        private set
    private var callback: Any? = null
    private var ready: LampsView? = null
    private var readyJob: Job? = null
    private var eventAt = 0L
    private var verifyUntil = 0L

    /** At MG4Dash's start. */
    fun start(c: Context) { app = c.applicationContext; sync(c) }

    /** A "*" setting changed (either side): armed or not, at once. */
    fun sync(c: Context) {
        app = c.applicationContext
        val want = armed(c) && (BuildConfig.MOCK || HvacPopupOverlay.fits(c))
        if (want == listening) return
        listening = want
        main.post {
            if (want) { hide(); attach(c.applicationContext); listen(c.applicationContext, 0) }
            else { unlisten(); detach() }
            Log.i(TAG, if (want) "a \"*\" opens the climate pop-up: drawing kept ready" else "no \"*\" on the climate pop-up: nothing kept ready")
        }
    }

    private val propCallbackClass by lazy {
        try { Class.forName("android.car.hardware.property.CarPropertyManager\$CarPropertyEventCallback") } catch (_: Throwable) { null }
    }

    /** The wheel's function, as the car reports its changes (retried while the car service is not connected). */
    private fun listen(c: Context, tries: Int) {
        if (!listening || callback != null) return
        val m = CarProps.manager()
        val cls = propCallbackClass
        if (m == null || cls == null) {
            if (tries < 30 && !BuildConfig.MOCK) main.postDelayed({ listen(c, tries + 1) }, 2_000)
            return
        }
        try {
            val cb = java.lang.reflect.Proxy.newProxyInstance(cls.classLoader, arrayOf(cls)) { proxy, method, args ->
                when (method.name) {
                    "onChangeEvent" -> {
                        val v = args?.getOrNull(0)?.let { e -> e.javaClass.getMethod("getValue").invoke(e) } as? Int
                        main.post { onFunction(v) }; null
                    }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.getOrNull(0)
                    "toString" -> "MG4Dash pop-up watch"
                    else -> null
                }
            }
            val ok = m.javaClass.getMethod("registerCallback", cls, Int::class.javaPrimitiveType, Float::class.javaPrimitiveType)
                .invoke(m, cb, CarProps.SWC_FUNCTION, 0f)
            callback = cb
            Log.i(TAG, "wheel function watch: registered ($ok)")
        } catch (e: Throwable) { Log.w(TAG, "wheel function watch: ${(e.cause ?: e).message}") }
    }

    private fun unlisten() {
        val cb = callback ?: return
        callback = null
        try {
            val m = CarProps.manager() ?: return
            m.javaClass.getMethod("unregisterCallback", propCallbackClass).invoke(m, cb)
        } catch (e: Throwable) { Log.w(TAG, "wheel function watch off: ${(e.cause ?: e).message}") }
    }

    private fun savedFrame(c: Context): IntArray? = Prefs(c).raw.getString(FRAME_PREF, null)
        ?.split(',')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 4 }?.toIntArray()

    /** The window, added once, empty and hidden (no surface) outside the pop-up; it takes no touch nor focus. */
    private fun attach(c: Context) {
        if (ready != null) return
        val f = savedFrame(c) ?: c.resources.displayMetrics.let { intArrayOf(0, 0, it.widthPixels, it.heightPixels) }
        val (x, y) = panelOrigin(f[0], f[1], f[2], f[3])
        val v = LampsView(c, x, y).apply { visibility = View.GONE }
        try {
            // No fade (04/12, owner: the dialog's fade made it leave slowly): it comes and goes at once
            (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(v, params(0))
            ready = v; viewFrame = f
        } catch (e: Throwable) { Log.w(TAG, "ready window: ${e.message}") }
    }

    private fun detach() {
        val v = ready ?: return
        ready = null
        readyJob?.cancel(); readyJob = null
        try { (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(v) } catch (_: Throwable) {}
    }

    /*
     * The car may not report the wheel's function as events (seen 04/12: registered, no event): after each "*", the
     * function is also read every [BURST_EVERY_MS] for [BURST_MS], then every [SHOWN_EVERY_MS] while the drawing shows.
     */
    private const val BURST_MS = 1_500L
    private const val BURST_EVERY_MS = 25L
    private const val SHOWN_EVERY_MS = 25L
    internal const val SAFETY_MS = 600L
    @Volatile private var burstUntil = 0L
    /** The drawing is on the screen now (armed). */
    @Volatile internal var drawingShown = false
        private set

    private val safetyNet = Runnable {
        if (!listening || drawingShown || showPending) return@Runnable
        Thread {
            val v = CarProps.getInt(CarProps.SWC_FUNCTION)
            main.post {
                if (shownFor(v) && !drawingShown && !showPending) {
                    Log.i(TAG, "climate pop-up: fast path missed it, drawing shown by the safety net")
                    lastFunction = v; eventAt = android.os.SystemClock.uptimeMillis() - SAFETY_MS
                    showReady.run()
                }
            }
        }.start()
    }
    @Volatile private var lastFunction: Int? = null
    private var showPending = false

    private fun burst() {
        val now = android.os.SystemClock.uptimeMillis()
        val running = now < burstUntil
        burstUntil = now + BURST_MS
        if (running) return
        Thread({
            while (listening && (android.os.SystemClock.uptimeMillis() < burstUntil || drawingShown)) {
                val v = CarProps.getInt(CarProps.SWC_FUNCTION)
                if (v != lastFunction) { lastFunction = v; main.post { onFunction(v) } }
                try { Thread.sleep(if (android.os.SystemClock.uptimeMillis() < burstUntil) BURST_EVERY_MS else SHOWN_EVERY_MS) } catch (_: InterruptedException) { break }
            }
        }, "popup-burst").start()
    }

    /** The wheel's function changed: to the climate, the drawing comes with SystemUI's pop-up; away, it goes first. */
    private fun onFunction(v: Int?) {
        val r = ready ?: return
        lastFunction = v
        if (shownFor(v) && (drawingShown || showPending)) return
        main.removeCallbacks(showReady); showPending = false
        if (shownFor(v)) {
            showPending = true
            eventAt = android.os.SystemClock.uptimeMillis(); main.postDelayed(showReady, SHOW_DELAY_MS)
        }
        else if (r.visibility == View.VISIBLE) {
            r.visibility = View.GONE; drawingShown = false
            readyJob?.cancel(); readyJob = null
            verifyUntil = 0L
            Log.i(TAG, "wheel off the climate: drawing hidden at once")
        }
    }

    private val showReady = Runnable {
        showPending = false
        val r = ready ?: return@Runnable
        r.update(CarBridge.state.value)
        r.visibility = View.VISIBLE; drawingShown = true
        readyJob?.cancel()
        readyJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch { CarBridge.state.collect { s -> r.update(s) } }
        Log.i(TAG, "climate pop-up: drawing shown ${android.os.SystemClock.uptimeMillis() - eventAt} ms after the wheel's event")
        verifyUntil = android.os.SystemClock.uptimeMillis() + VERIFY_FOR_MS
        verify()
    }

    /** The pop-up's real frame, read once it is laid out: the drawing moves there if it differs, and it is kept. */
    private fun verify() {
        val c = app ?: return
        Thread {
            val f = frame()
            main.post {
                val r = ready ?: return@post
                if (r.visibility != View.VISIBLE) return@post
                if (f == null) {
                    if (android.os.SystemClock.uptimeMillis() < verifyUntil) main.postDelayed({ verify() }, VERIFY_EVERY_MS)
                    return@post
                }
                if (!f.contentEquals(viewFrame)) {
                    val (x, y) = panelOrigin(f[0], f[1], f[2], f[3])
                    r.moveTo(x, y); viewFrame = f
                    Prefs(c).raw.edit().putString(FRAME_PREF, f.joinToString(",")).apply()
                    Log.i(TAG, "pop-up frame now [${f.joinToString()}]: panel at ($x, $y), kept")
                }
            }
        }.start()
    }

    private fun params(animation: Int) = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT, TYPE,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.START
        windowAnimations = animation
        title = "MG4Dash pop-up lamps"
    }

    private class LampsView(c: Context, var panelX: Float, var panelY: Float) : View(c) {
        var lamps: Set<Lamp> = emptySet()
            set(v) { if (v != field) { field = v; invalidate() } }
        /** SystemUI's number and ours (null: nothing drawn over the set point). */
        private var temp: Pair<String, String>? = null
        private val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEMP_COLOUR; typeface = android.graphics.Typeface.DEFAULT
            textSize = TEMP_SP * c.resources.displayMetrics.scaledDensity
        }
        private val cover = Paint().apply { color = TEMP_COVER }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LIT }
        private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = HALO; maskFilter = BlurMaskFilter(7f, BlurMaskFilter.Blur.NORMAL) }
        private val r = RectF()
        private val loc = IntArray(2)

        init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

        fun moveTo(x: Float, y: Float) { panelX = x; panelY = y; invalidate() }

        fun update(s: VehicleState) {
            lamps = lit(s)
            val next = drawnOver(s)
            if (next != temp) { temp = next; invalidate() }
        }

        override fun onDraw(canvas: Canvas) {
            getLocationOnScreen(loc)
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
            for (l in lamps) {
                val (bx, by) = BARS[l] ?: continue
                val x = panelX + bx - loc[0]; val y = panelY + by - loc[1]
                r.set(x, y, x + BAR_W, y + BAR_H)
                canvas.drawRoundRect(r, 2f, 2f, halo)
                canvas.drawRoundRect(r, 2f, 2f, fill)
            }
        }
    }
}
