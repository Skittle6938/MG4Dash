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
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import app.mg4dash.system.SystemUiRace
import app.mg4dash.system.VolumeOverlay
import app.mg4dash.system.VolumeOverlay.Variant
import app.mg4dash.ui.VolumePanel.Kind
import app.mg4dash.ui.VolumePanel.Shown

/**
 * MG4Dash's volume bar (18/12, the owner), half as high as the car's, which opens empty meanwhile ([VolumeOverlay], 19/12:
 * on every firmware whose SystemUI is known).
 *
 * The volume changes come from the car's audio service, the same callback as SystemUI's; a finger on the bar sets the
 * volume as SystemUI's slider does. It opens when the car's would: not over the 360° camera, nor on the older firmwares
 * over the screens their SystemUI leaves alone ([NOT_OVER]).
 */
@SuppressLint("StaticFieldLeak")
object VolumeBar {
    private const val TAG = "VolumeBar"
    /** TYPE_BOOT_PROGRESS, as the climate pop-up's: above SystemUI's bars. */
    private const val TYPE = 2021
    private const val WINDOW = "VolumeDialogImpl"
    private const val SYSTEMUI = "com.android.systemui"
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

    /** The older firmwares' SystemUI opens no bar over these (CommonUtils.needShowDialog): the 360° camera, the voice assistant, the emergency call... */
    private val NOT_OVER = setOf("com.saicmotor.hmi.aroundview", "com.saicmotor.hmi.engmode", "com.saicmotor.voicevui", "com.saicvehicleservice", "com.saicmotor.hmi.setupwizard")
    internal fun leftAlone(pkg: String?, activity: String?) = pkg in NOT_OVER || activity == "com.saicmotor.hmi.btcall.ECallActivity"
    @Suppress("DEPRECATION")
    private fun leftAlone(c: Context): Boolean = VolumeOverlay.variant(c) != Variant.A9 && try {
        (c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getRunningTasks(1).firstOrNull()?.topActivity.let { leftAlone(it?.packageName, it?.className) }
    } catch (_: Exception) { false }

    // ---- Where it applies ----
    @Volatile internal var fitsForTest: Boolean? = null
    fun fits(c: Context): Boolean = fitsForTest ?: (VolumeOverlay.variant(c) != null)

    /** MG4Dash opened as an app, the SAIC home kept: the car's bar stays, nothing would give it back if Android closed MG4Dash. */
    private fun home(c: Context) = homeNow(c) == true
    /** Null: not known for now (a start). */
    private fun homeNow(c: Context): Boolean? = try { HomeSwitcher.currentHome(c)?.let { it.packageName == c.packageName } } catch (_: Exception) { null }
    /** MG4Dash being removed. */
    @Volatile private var leaving = false

    /** The volume changes cannot be followed on this car. */
    @Volatile private var deaf = false

    private fun able(c: Context) = !deaf && !Maintenance.on(c) && fits(c)
    private fun allowed(c: Context) = !leaving && able(c) && home(c)
    private fun wanted(c: Context) = Prefs(c).volumeBar && allowed(c)

    // ---- A9's SystemUI builds its bar once: which one its running process has, found at an opening of ours ----
    /** SystemUI's process whose bar is still the car's: both would show. */
    private var carsIn: Int? = null
    /** SystemUI's process whose bar is empty: switched off, ours goes on until its next start, or there would be none. */
    private var emptyIn: Int? = null
    private fun runs(pid: Int?) = pid != null && SystemUiRace.isSysui(pid)
    private fun draws(c: Context) = draws(able(c), wanted(c), VolumeOverlay.active, runs(emptyIn))

    /**
     * Ours opens when the car's is emptied ([active]) and the driver wants it; and whatever the home and the setting
     * while SystemUI's process still has its bar empty ([empty]). Never on top of the car's.
     */
    internal fun draws(able: Boolean, wanted: Boolean, active: Boolean, empty: Boolean) = able && (empty || wanted && active)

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

    /** At MG4Dash's start, or maintenance left: the window made ahead, the car's volume changes asked for. */
    fun start(c: Context) {
        if (BuildConfig.MOCK) return
        val a = c.applicationContext
        if (Maintenance.blocks(c, "VolumeBar")) { VolumeOverlay.apply(a, false, "maintenance"); return }
        main.post { if (app == null) begin(a, 0) else settingChanged(a) }
    }

    private fun begin(a: Context, again: Int) {
        if (app != null || Maintenance.on(a)) return
        if (!VolumeOverlay.readable(a)) { if (again < 60) main.postDelayed({ begin(a, again + 1) }, 10_000); return }
        // Another SystemUI since: nothing of ours left in it
        if (!fits(a)) { VolumeOverlay.apply(a, false, "not for this SystemUI"); return }
        app = a
        if (VolumeOverlay.variant(a) == Variant.A9) {
            // What SystemUI itself listens to for its volume bar: the car's reversing and 360° cameras
            a.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) { camera = i.action == CAMERA_SHOW; main.post { if (camera) hide("360° camera") } }
            }, IntentFilter(CAMERA_SHOW).apply { addAction(CAMERA_CLOSE) })
            signalTakenBack(a)
        }
        register()
    }
    private const val CAMERA_SHOW = "com.saicmotor.360camera.show"
    private const val CAMERA_CLOSE = "com.saicmotor.360camera.close"

    /** 2.3.1-beta18 kept the car's bar shut by telling SystemUI the camera was shown: taken back, once. */
    private fun signalTakenBack(c: Context) {
        val p = Prefs(c).raw
        if (p.getBoolean("volume_signal_taken_back", false)) return
        try { c.sendBroadcast(Intent(CAMERA_CLOSE).setPackage(SYSTEMUI)); p.edit().putBoolean("volume_signal_taken_back", true).apply() }
        catch (e: Throwable) { Log.w(TAG, "signal: ${e.message}") }
    }

    /** MG4Dash about to be removed: the car's own bar from now on; [undone]: not removed in the end. */
    fun giveBack(c: Context, undone: Boolean = false) {
        if (BuildConfig.MOCK || !fits(c)) return
        leaving = !undone
        settingChanged(c.applicationContext)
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
            if (++tries >= 30) { Log.w(TAG, "volume changes not followed, bar left to the car: ${(e.cause ?: e).message}"); deaf = true; app?.let { settingChanged(it) }; return }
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
        // Another launcher chosen as the home meanwhile (#222): the car's bar given back, or there would be none
        if (!wanted(c)) settingChanged(c)
        if (!draws(c) || runs(carsIn) || what == Do.OPEN && leftAlone(c)) return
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
    private var changedAt = 0L

    /** The setting or the home changed, or maintenance mode: the window made ready or removed, the car's bar emptied or given back. */
    fun settingChanged(c: Context) {
        if (BuildConfig.MOCK) return
        main.post {
            val a = app ?: return@post
            // An unknown home changes nothing: SystemUI would be restarted for it
            if (!wanted(a) && homeNow(a) != null) VolumeOverlay.apply(a, false, "bar not wanted")
            if (!wanted(a) && !draws(a)) { hide("switched off"); remove(); return@post }
            if (audio == null) return@post
            park(a)
            // Emptied only once ours can open
            if (wanted(a) && view != null) VolumeOverlay.apply(a, true, "bar ready")
        }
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
            main.removeCallbacks(check); main.removeCallbacks(alive)
            main.postDelayed(alive, ALIVE_MS)
            if (VolumeOverlay.variant(c) == Variant.A9 && !runs(emptyIn)) main.postDelayed(check, CHECK_MS)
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

    /** Once at each opening on A9: the car's bar, if this SystemUI started before the overlay; it keeps it until its next start. */
    private val check = Runnable {
        reader.execute {
            val there = try {
                val p = Runtime.getRuntime().exec(arrayOf("dumpsys", "window", "windows"))
                val lines = p.inputStream.bufferedReader().readLines(); p.waitFor()
                PopupLeds.frameIn(lines, WINDOW) != null
            } catch (e: Throwable) { Log.w(TAG, "window list: ${e.message}"); return@execute }
            val pid = SystemUiRace.sysuiPid()
            main.post {
                if (!there) { emptyIn = pid; return@post }
                carsIn = pid; emptyIn = null
                Log.i(TAG, "the car's bar opened too: kept until SystemUI's next start ($pid)")
                hide("the car's bar is there")
            }
        }
    }

    /** SystemUI still the same process after an opening, or it went down on it (the older ones build their bar each time); a restart by MG4Dash is none. */
    private var lastPid: Int? = null
    private var lastAsked = 0
    private var downs = 0
    private const val ALIVE_MS = 2_000L
    private val alive = Runnable {
        reader.execute {
            val pid = SystemUiRace.sysuiPid() ?: return@execute
            main.post {
                val asked = SystemUiRace.asked
                if (lastPid != null && pid != lastPid && asked == lastAsked) downs++ else downs = 0
                lastPid = pid; lastAsked = asked
                if (downs >= 2) app?.let { VolumeOverlay.refuse(it) }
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
