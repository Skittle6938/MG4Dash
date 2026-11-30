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
 * the top bar: it is read from the window list each time the pop-up shows, not assumed.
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

    /** "mFrame=[l,t][r,b]" of the pop-up's window in `dumpsys window windows`, null if not shown. */
    fun frameIn(dump: List<String>): IntArray? {
        var inPopup = false
        for (l in dump) {
            val t = l.trim()
            if (t.startsWith("Window #")) inPopup = t.contains(POPUP_WINDOW)
            else if (inPopup && t.startsWith("mFrame=")) {
                val n = Regex("-?\\d+").findAll(t.substringBefore(" last")).map { it.value.toInt() }.toList()
                if (n.size >= 4) return intArrayOf(n[0], n[1], n[2], n[3])
            }
        }
        return null
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var app: Context? = null
    private var view: LampsView? = null
    private var stateJob: Job? = null

    private val check = object : Runnable {
        override fun run() {
            val c = app ?: return
            Thread {
                val on = shownFor(CarProps.getInt(CarProps.SWC_FUNCTION))
                val frame = if (on && view == null) frame() else null
                main.post {
                    if (!on) { hide(); return@post }
                    if (view == null) frame?.let { show(c, it) }
                    main.removeCallbacks(this); main.postDelayed(this, WATCH_MS)
                }
            }.start()
        }
    }

    /** A "*" was pressed: the pop-up may come or go. */
    fun starPressed(context: Context) {
        if (!HvacPopupOverlay.fits(context)) return
        app = context.applicationContext
        main.post {
            main.removeCallbacks(check)
            main.postDelayed(check, 400)
            main.postDelayed({ check.run() }, 1_000)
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
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, TYPE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; windowAnimations = 0; title = "MG4Dash pop-up lamps" }
        try {
            (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(v, lp)
            view = v
            v.lamps = lit(CarBridge.state.value)
            stateJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                CarBridge.state.collect { s -> v.lamps = lit(s) }
            }
            Log.i(TAG, "climate pop-up at [${f.joinToString()}]: lamps shown, panel at ($x, $y)")
        } catch (e: Throwable) { Log.w(TAG, "lamps: ${e.message}") }
    }

    private fun hide() {
        val v = view ?: return
        view = null
        stateJob?.cancel(); stateJob = null
        try { (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(v) } catch (_: Throwable) {}
        Log.i(TAG, "climate pop-up gone: lamps hidden")
    }

    private class LampsView(c: Context, val panelX: Float, val panelY: Float) : View(c) {
        var lamps: Set<Lamp> = emptySet()
            set(v) { if (v != field) { field = v; invalidate() } }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LIT }
        private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = HALO; maskFilter = BlurMaskFilter(7f, BlurMaskFilter.Blur.NORMAL) }
        private val r = RectF()
        private val loc = IntArray(2)

        init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

        override fun onDraw(canvas: Canvas) {
            getLocationOnScreen(loc)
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
