package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import app.mg4dash.BuildConfig
import app.mg4dash.car.CarProps
import app.mg4dash.system.Firmware
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import app.mg4dash.ui.VolumePanel.Kind
import app.mg4dash.ui.VolumePanel.Shown

/**
 * MG4Dash's volume bar (18/12, the owner), half as high as the car's (SystemUI's VolumeDialogImpl), which does not open
 * meanwhile: SystemUI alone is told the 360° camera is shown ([CAMERA_SHOW]), the one state in which it opens none.
 * Nothing of SystemUI is replaced. It also keeps its quick panel at the top shut then, and closes the climate pop-up if
 * it is there at that moment. The real camera's closing undoes it: told again at once. The bar left to the car
 * (setting, maintenance, Rescue): [CAMERA_CLOSE].
 *
 * The volume changes come from the car's audio service, the same callback as SystemUI's; a finger on the bar sets the
 * volume as SystemUI's slider does.
 */
@SuppressLint("StaticFieldLeak")
object VolumeBar {
    private const val TAG = "VolumeBar"
    /** TYPE_BOOT_PROGRESS, as the climate pop-up's: above SystemUI's bars. */
    private const val TYPE = 2021
    private const val WINDOW = "VolumeDialogImpl"
    private const val SYSTEMUI = "com.android.systemui"
    /** The SystemUI whose code was read and tried (SWI69 R45). */
    private const val MEASURED = "A9_Systemui_V1.0.0.222"
    private const val PARKED_X = 10_000

    /** SystemUI opens its bar for these flags (a key), follows the level without opening for [FLAG_FOLLOW] (its own slider), ignores the others. */
    private val FLAGS_OPEN = setOf(1024, 4097)
    private const val FLAG_FOLLOW = 100

    /** Shown this long after the last change or touch, as the car's. */
    internal const val STAYS_MS = 3_000L
    /** By then the car's bar would be listed, had it opened. */
    private const val CHECK_MS = 350L

    enum class Do { OPEN, FOLLOW, NOTHING }

    /** What a volume change does, the bar [drawn] or not. */
    internal fun onChange(flags: Int, drawn: Boolean, camera: Boolean): Do = when {
        flags in FLAGS_OPEN && !camera -> Do.OPEN
        flags == FLAG_FOLLOW && drawn -> Do.FOLLOW
        else -> Do.NOTHING
    }

    /** The bar's title for a volume [type] (SystemUI's: 0 media, 1 phone, 2 voice, 3 ringtone), the voices told apart by their usage. */
    internal fun kind(type: Int, usage: Int, before: Kind?): Kind? = when (type) {
        0 -> Kind.MEDIA
        1 -> Kind.PHONE
        2 -> when (usage) { 12 -> Kind.GUIDANCE; 11, 16 -> Kind.VOICE; else -> before?.takeIf { it == Kind.GUIDANCE } ?: Kind.VOICE }
        3 -> Kind.RINGTONE
        else -> null
    }

    /** The car's bar opened all the same ([times] in a row): SystemUI restarted, told again; still there, the bar is left to the car. */
    internal fun leftToCar(times: Int): Boolean = times >= 3

    // ---- Where it applies ----
    @Volatile private var fits: Boolean? = null
    @Volatile internal var fitsForTest: Boolean? = null

    internal fun fits(family: Firmware.Family, version: String?) = family == Firmware.Family.A9 && version == MEASURED

    fun fits(c: Context): Boolean {
        fitsForTest?.let { return it }
        fits?.let { return it }
        val v = try { c.packageManager.getPackageInfo(SYSTEMUI, 0).versionName } catch (e: Exception) { Log.w(TAG, "SystemUI unreadable for now: ${e.message}"); return false }
        return fits(Firmware.family, v).also { fits = it; Log.i(TAG, "SystemUI $v: volume bar ${if (it) "MG4Dash's" else "left to the car"}") }
    }

    /** MG4Dash opened as an app, the SAIC home kept: the car's bar stays, nothing would give it back if Android closed MG4Dash. */
    private fun home(c: Context) = try { HomeSwitcher.currentHome(c)?.packageName == c.packageName } catch (_: Exception) { false }
    /** MG4Dash being removed. */
    @Volatile private var leaving = false

    private fun wanted(c: Context) = !leaving && Prefs(c).volumeBar && !Maintenance.on(c) && fits(c) && home(c)

    // ---- The car's volume changes ----
    private val main by lazy { Handler(HandlerThread("volume-ui", android.os.Process.THREAD_PRIORITY_DISPLAY).apply { start() }.looper) }
    private val reader by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }
    private var app: Context? = null
    private var audio: Any? = null
    private var tries = 0
    @Volatile private var camera = false

    /** android.car.media.ICarVolumeCallback, whose class an app does not have: its first call is onGroupVolumeChanged(group, flags, usage). */
    private val callback = object : Binder() {
        private val name = "android.car.media.ICarVolumeCallback"
        init { attachInterface(null, name) }
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == 1) {
                data.enforceInterface(name)
                val group = data.readInt(); val f = data.readInt(); val usage = data.readInt()
                main.post { changed(group, f, usage) }
                return true
            }
            if (code == 2 || code == 3) return true
            return super.onTransact(code, data, reply, flags)
        }
    }

    /** At MG4Dash's start: the window made ahead, the car's volume changes asked for. */
    fun start(c: Context) {
        if (BuildConfig.MOCK) return
        val a = c.applicationContext
        // Maintenance: a signal left by the MG4Dash before this one taken back
        if (Maintenance.blocks(c, "VolumeBar")) { main.post { if (fits(a)) carBar(a, true) }; return }
        main.post {
            if (app != null || !fits(a)) return@post
            app = a
            a.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    camera = i.action == CAMERA_SHOW
                    // Its closing gives the car its bar back: told again
                    main.post { if (camera) hide("360° camera") else if (ready(a)) carBar(a, false) }
                }
            }, IntentFilter(CAMERA_SHOW).apply { addAction(CAMERA_CLOSE) })
            register()
        }
    }
    private const val CAMERA_SHOW = "com.saicmotor.360camera.show"
    private const val CAMERA_CLOSE = "com.saicmotor.360camera.close"

    /** To SystemUI only: the car's volume bar opens ([own]) or not. Never while the real camera is shown: its closing decides. */
    private fun carBar(c: Context, own: Boolean) {
        told = !own
        if (camera) return
        try {
            c.sendBroadcast(Intent(if (own) CAMERA_CLOSE else CAMERA_SHOW).setPackage(SYSTEMUI).addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
            Log.i(TAG, if (own) "the car's volume bar given back" else "the car's volume bar kept shut")
        } catch (e: Throwable) { Log.w(TAG, "signal: ${e.message}") }
    }

    /** The car's bar is kept shut. */
    private var told = false
    /** Kept shut only once ours can open: the volume changes followed, the window there. */
    private fun ready(c: Context) = wanted(c) && audio != null && view != null

    /** MG4Dash about to be removed: the car's own bar from now on; [undone]: not removed in the end. */
    fun giveBack(c: Context, undone: Boolean = false) {
        if (BuildConfig.MOCK || !fits(c)) return
        leaving = !undone
        val a = c.applicationContext
        if (undone) settingChanged(a) else main.post { hide("MG4Dash removed"); carBar(a, true) }
    }

    private fun register() {
        val m = CarProps.carAudioManager()
        try {
            if (m == null) throw IllegalStateException("no car audio manager yet")
            m.javaClass.getMethod("registerVolumeCallback", IBinder::class.java).invoke(m, callback)
            audio = m
            Log.i(TAG, "volume changes followed")
            app?.let { settingChanged(it) }
        } catch (e: Throwable) {
            if (++tries >= 30) { Log.w(TAG, "volume changes not followed, bar left to the car: ${(e.cause ?: e).message}"); fits = false; app?.let { carBar(it, true) }; return }
            main.postDelayed({ register() }, 2_000)
        }
    }

    private fun call(method: String, arg: Int): Int? = try {
        audio?.let { (it.javaClass.getMethod(method, Int::class.javaPrimitiveType).invoke(it, arg) as Number).toInt() }
    } catch (e: Throwable) { Log.w(TAG, "$method($arg): ${(e.cause ?: e).message}"); null }

    /** SystemUI's order and usages: media 1, phone 2, voice 11, ringtone 6. */
    private fun type(group: Int): Int = listOf(1 to 0, 2 to 1, 11 to 2, 6 to 3).firstOrNull { call("getVolumeGroupIdForUsage", it.first) == group }?.second ?: -1

    private fun changed(group: Int, flags: Int, usage: Int) {
        val c = app ?: return
        val what = onChange(flags, drawn, camera)
        if (what == Do.NOTHING) return
        if (!wanted(c)) { if (told) settingChanged(c); return }
        val k = kind(type(group), usage, shown?.kind) ?: return
        // Under the finger, the bar follows the finger
        if (finger) return
        val level = call("getGroupVolume", group) ?: return
        val max = call("getGroupMaxVolume", group)?.takeIf { it > 0 } ?: return
        if (group != shownGroup) { shownGroup = group; min = call("getGroupMinVolume", group) ?: 0 }
        show(c, Shown(k, level, max))
    }

    /** As SystemUI's slider: each step set at once, with its flag. */
    private fun touched(action: Int, x: Float) {
        val s = shown ?: return
        if (!drawn) return
        if (action == MotionEvent.ACTION_DOWN) { finger = true; held = VolumePanel.onTrack(x) }
        val end = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
        if (end) finger = false
        stay()
        if (held && action != MotionEvent.ACTION_CANCEL) set(s, x)
        // A key pressed meanwhile: what the car has now
        if (end) call("getGroupVolume", shownGroup)?.let { l -> shown = shown?.copy(level = l)?.also { view?.show(it) } }
    }

    private fun set(s: Shown, x: Float) {
        val level = VolumePanel.levelAt(x, min, s.max)
        if (level == s.level) return
        val i = Int::class.javaPrimitiveType
        val m = audio ?: return
        try { m.javaClass.getMethod("setGroupVolume", i, i, i).invoke(m, shownGroup, level, FLAG_FOLLOW) }
        catch (e: Throwable) { Log.w(TAG, "volume: ${(e.cause ?: e).message}"); return }
        shown = s.copy(level = level).also { view?.show(it) }
    }

    // ---- The window: made once, parked off the screen, moved on to show (as the climate pop-up's) ----
    private var view: BarView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var shown: Shown? = null
    private var drawn = false
    private var finger = false
    /** The finger was put down on the track: it sets the volume. */
    private var held = false
    private var shownGroup = -1
    private var min = 0
    /** Times in a row the car's bar opened under ours. */
    private var carShown = 0
    private var changedAt = 0L

    /** The setting or the look changed, or maintenance mode: the window made ready, or removed. */
    fun settingChanged(c: Context) {
        if (BuildConfig.MOCK) return
        main.post { if (app != null) { if (wanted(c)) { if (audio != null) { park(c.applicationContext); carBar(app!!, view == null) } } else { hide("switched off"); remove(); carBar(app!!, true) } } }
    }

    fun themeChanged() { if (!BuildConfig.MOCK) main.post { view?.retheme() } }

    private fun wm(c: Context) = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private fun park(c: Context) {
        if (view != null) return
        val p = WindowManager.LayoutParams(VolumePanel.W, VolumePanel.H, TYPE,
            // A touch elsewhere goes where it is and closes the bar, as the car's
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.OPAQUE).apply { gravity = Gravity.TOP or Gravity.START; windowAnimations = 0; title = "MG4Dash volume bar"; x = PARKED_X }
        val v = BarView(c, ::touched) { hide("a touch elsewhere") }
        try { wm(c).addView(v, p); view = v; lp = p; Log.i(TAG, "volume bar ready, off the screen") }
        catch (e: Throwable) { Log.w(TAG, "window: ${e.message}") }
    }

    private fun remove() {
        val v = view ?: return
        view = null; lp = null
        try { wm(v.context).removeViewImmediate(v) } catch (_: Throwable) {}
    }

    private fun show(c: Context, s: Shown) {
        park(c)
        val v = view ?: return; val p = lp ?: return
        shown = s; v.show(s)
        changedAt = SystemClock.uptimeMillis()
        stay()
        if (!drawn) {
            drawn = true
            p.x = 0
            try { wm(c).updateViewLayout(v, p) } catch (e: Throwable) { Log.w(TAG, "show: ${e.message}") }
            v.invalidate()
            Log.i(TAG, "shown: $s")
            main.removeCallbacks(check); main.postDelayed(check, CHECK_MS)
        }
    }

    private val leave = Runnable { if (!finger) hide("time") }
    private fun stay() { main.removeCallbacks(leave); main.postDelayed(leave, STAYS_MS) }

    private fun hide(why: String) {
        main.removeCallbacks(leave)
        if (!drawn) return
        drawn = false; finger = false
        val v = view ?: return; val p = lp ?: return
        p.x = PARKED_X
        try { wm(v.context).updateViewLayout(v, p) } catch (_: Throwable) {}
        Log.i(TAG, "hidden: $why, ${SystemClock.uptimeMillis() - changedAt} ms after the last change")
    }

    /** Once at each opening: the car's bar must not be there (SystemUI restarted since the signal). */
    private val check = Runnable {
        reader.execute {
            val there = try {
                val p = Runtime.getRuntime().exec(arrayOf("dumpsys", "window", "windows"))
                val lines = p.inputStream.bufferedReader().readLines(); p.waitFor()
                PopupLeds.frameIn(lines, WINDOW) != null
            } catch (e: Throwable) { Log.w(TAG, "window list: ${e.message}"); return@execute }
            main.post {
                val c = app ?: return@post
                if (!there) { carShown = 0; return@post }
                if (camera || !wanted(c)) return@post
                carShown++
                Log.w(TAG, "the car's bar opened too ($carShown)")
                if (leftToCar(carShown)) { fits = false; hide("left to the car"); remove(); carBar(c, true) } else carBar(c, false)
            }
        }
    }

    internal class BarView(c: Context, private val touched: (Int, Float) -> Unit, private val outside: () -> Unit) : View(c) {
        private var panel = VolumePanel(c)
        private var s: Shown? = null
        fun show(n: Shown) { if (n != s) { s = n; invalidate() } }
        fun retheme() { panel = VolumePanel(context); invalidate() }
        override fun onConfigurationChanged(n: android.content.res.Configuration?) { super.onConfigurationChanged(n); retheme() }
        override fun onDraw(canvas: Canvas) { s?.let { panel.draw(canvas, it) } ?: canvas.drawColor(panel.panel) }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) outside() else touched(e.actionMasked, e.x); return true }
    }
}
