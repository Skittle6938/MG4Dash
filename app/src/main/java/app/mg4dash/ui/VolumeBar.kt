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
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import app.mg4dash.ui.VolumePanel.Kind
import app.mg4dash.ui.VolumePanel.Shown

/**
 * MG4Dash's volume bar drawn over the car's (SystemUI's VolumeDialogImpl, 18/12, the owner), which stays as it is
 * under it: it opens, closes (3 s, a touch outside) and takes the finger, MG4Dash's window taking no touch. Nothing of
 * SystemUI is replaced: its texts' colour, its background and its thumb are shared with its other windows.
 *
 * The volume changes come from the car's audio service, the same callback as SystemUI's. The window list then says
 * whether the car's bar is there: without it (the 360° camera), nothing stays drawn; once it is gone, ours goes.
 */
@SuppressLint("StaticFieldLeak")
object VolumeBar {
    private const val TAG = "VolumeBar"
    /** TYPE_BOOT_PROGRESS, as the climate pop-up's: above SystemUI's bar (TYPE_NAVIGATION_BAR_PANEL). */
    private const val TYPE = 2021
    private const val WINDOW = "VolumeDialogImpl"
    private const val SYSTEMUI = "com.android.systemui"
    /** The SystemUI whose bar was measured (SWI69 R45). */
    private const val MEASURED = "A9_Systemui_V1.0.0.222"
    /** Its frame on the screen: 180 drawn, then 20 of shadow. */
    private val FRAME = intArrayOf(0, 0, 1920, 200)
    private const val PARKED_X = 10_000

    /** SystemUI opens its bar for these flags (a key), follows the level without opening for [FLAG_FOLLOW] (its own slider), ignores the others. */
    private val FLAGS_OPEN = setOf(1024, 4097)
    private const val FLAG_FOLLOW = 100

    /** The car's bar stays this long after the last change. */
    internal const val STAYS_MS = 3_000L
    private const val FIRST_LOOK_MS = 350L
    /** Not listed by then: the car shows no bar. */
    private const val NO_BAR_MS = 700L
    private const val LOOK_MS = 1_000L
    private const val END_LOOK_MS = 120L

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

    /** After a look at the window list, [since] the last change: gone or never came, take ours away. */
    internal fun over(listed: Boolean, seen: Boolean, since: Long): Boolean = !listed && (seen || since >= NO_BAR_MS)

    /** When to look again: often once the car's bar is about to go, or has not been seen yet. */
    internal fun nextLook(seen: Boolean, since: Long, closing: Boolean): Long =
        if (!seen || closing || since >= STAYS_MS - END_LOOK_MS) END_LOOK_MS else minOf(LOOK_MS, STAYS_MS - END_LOOK_MS - since).coerceAtLeast(END_LOOK_MS)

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

    private fun wanted(c: Context) = Prefs(c).volumeBar && !Maintenance.on(c) && fits(c)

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
        if (BuildConfig.MOCK || Maintenance.blocks(c, "VolumeBar")) return
        val a = c.applicationContext
        main.post {
            if (app != null || !fits(a)) return@post
            app = a
            a.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    camera = i.action == CAMERA_SHOW
                    if (camera) main.post { hide("360° camera") }
                }
            }, IntentFilter(CAMERA_SHOW).apply { addAction(CAMERA_CLOSE) })
            register()
            settingChanged(a)
        }
    }
    private const val CAMERA_SHOW = "com.saicmotor.360camera.show"
    private const val CAMERA_CLOSE = "com.saicmotor.360camera.close"

    private fun register() {
        val m = CarProps.carAudioManager()
        try {
            if (m == null) throw IllegalStateException("no car audio manager yet")
            m.javaClass.getMethod("registerVolumeCallback", IBinder::class.java).invoke(m, callback)
            audio = m
            Log.i(TAG, "volume changes followed")
        } catch (e: Throwable) {
            if (++tries >= 30) { Log.w(TAG, "volume changes not followed: ${(e.cause ?: e).message}"); return }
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
        if (what == Do.NOTHING || !wanted(c)) return
        val k = kind(type(group), usage, shown?.kind) ?: return
        val level = call("getGroupVolume", group) ?: return
        val max = call("getGroupMaxVolume", group)?.takeIf { it > 0 } ?: return
        show(c, Shown(k, level, max))
    }

    // ---- The window: made once, parked off the screen, moved on to show (as the climate pop-up's) ----
    private var view: BarView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var shown: Shown? = null
    private var drawn = false
    private var seen = false
    private var closing = false
    private var changedAt = 0L

    /** The setting or the look changed, or maintenance mode: the window made ready, or removed. */
    fun settingChanged(c: Context) {
        if (BuildConfig.MOCK) return
        main.post { if (app != null) { if (wanted(c)) park(c.applicationContext) else { hide("switched off"); remove() } } }
    }

    fun themeChanged() { if (!BuildConfig.MOCK) main.post { view?.retheme() } }

    private fun wm(c: Context) = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private fun park(c: Context) {
        if (view != null) return
        val p = WindowManager.LayoutParams(VolumePanel.W, VolumePanel.H, TYPE,
            // No touch taken: the finger goes to the car's slider under it; a touch elsewhere is heard, the car's bar closes then
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.OPAQUE).apply { gravity = Gravity.TOP or Gravity.START; windowAnimations = 0; title = "MG4Dash volume bar"; x = PARKED_X }
        val v = BarView(c) { y -> if (drawn && y >= VolumePanel.H) { closing = true; look(0) } }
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
        changedAt = SystemClock.uptimeMillis(); closing = false
        if (!drawn) {
            drawn = true; seen = false
            p.x = 0
            try { wm(c).updateViewLayout(v, p) } catch (e: Throwable) { Log.w(TAG, "show: ${e.message}") }
            v.invalidate()
            Log.i(TAG, "shown: $s")
            look(FIRST_LOOK_MS)
        }
    }

    private fun hide(why: String) {
        main.removeCallbacks(looker)
        if (!drawn) return
        drawn = false
        val v = view ?: return; val p = lp ?: return
        p.x = PARKED_X
        try { wm(v.context).updateViewLayout(v, p) } catch (_: Throwable) {}
        Log.i(TAG, "hidden: $why, ${SystemClock.uptimeMillis() - changedAt} ms after the last change")
    }

    private fun look(delay: Long) { main.removeCallbacks(looker); main.postDelayed(looker, delay) }

    private val looker = object : Runnable {
        override fun run() {
            if (!drawn) return
            val asked = changedAt
            reader.execute {
                val f = try {
                    val p = Runtime.getRuntime().exec(arrayOf("dumpsys", "window", "windows"))
                    val lines = p.inputStream.bufferedReader().readLines(); p.waitFor()
                    PopupLeds.frameIn(lines, WINDOW) ?: IntArray(0)
                } catch (e: Throwable) { Log.w(TAG, "window list: ${e.message}"); null }
                main.post {
                    if (!drawn) return@post
                    val since = SystemClock.uptimeMillis() - changedAt
                    if (f != null && f.isNotEmpty() && !f.contentEquals(FRAME)) {
                        // Another bar than the one measured: left to the car from now on
                        Log.w(TAG, "the car's bar is at [${f.joinToString()}]: left to the car"); fits = false
                        hide("another layout"); remove(); return@post
                    }
                    val listed = f != null && f.isNotEmpty()
                    if (listed) seen = true
                    // A change while the list was read: that list is out of date. Unreadable: the car's own time
                    val gone = if (f == null) since >= STAYS_MS + 500 else asked == changedAt && over(listed, seen, since)
                    if (gone) hide(if (seen) "the car's bar is gone" else "the car shows no bar") else look(nextLook(seen, since, closing))
                }
            }
        }
    }

    internal class BarView(c: Context, private val outside: (Float) -> Unit) : View(c) {
        private var panel = VolumePanel(c)
        private var s: Shown? = null
        fun show(n: Shown) { if (n != s) { s = n; invalidate() } }
        fun retheme() { panel = VolumePanel(context); invalidate() }
        override fun onConfigurationChanged(n: android.content.res.Configuration?) { super.onConfigurationChanged(n); retheme() }
        override fun onDraw(canvas: Canvas) { s?.let { panel.draw(canvas, it) } ?: canvas.drawColor(panel.panel) }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { if (e.action == MotionEvent.ACTION_OUTSIDE) outside(e.rawY); return false }
    }
}
