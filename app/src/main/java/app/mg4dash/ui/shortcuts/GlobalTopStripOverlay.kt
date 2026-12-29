package app.mg4dash.ui.shortcuts

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.os.Handler
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Firmware
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.Senders
import app.mg4dash.ui.LinkContract
import app.mg4dash.ui.StripGesture
import app.mg4dash.ui.Themes
import app.mg4dash.ui.ValetBanner
import app.mg4dash.ui.ValetGesture
import app.mg4dash.ui.stripAction
import app.mg4dash.ui.stripMode
import app.mg4dash.ui.stripState

/**
 * Full screen with the shortcuts menu (13/11): a strip a few pixels high, invisible, at the very top of the
 * screen above every app (Android Auto, CarPlay, radio, camera, calls, MG4Dash itself), from which a slide down
 * pulls the same menu, shown in a system window over the app in front. A touch on the strip without a slide does
 * nothing. Added once the user is unlocked, kept while the setting and the full screen are on.
 */
@SuppressLint("StaticFieldLeak")
internal object GlobalTopStripOverlay {
    /** Handle to the open shortcuts panel, decoupled from ShortcutsPanel.Panel. */
    interface PanelHandle {
        val editMode: Boolean
        val dialogShown: Boolean
        val progress: Float
        fun inSheet(x: Float, y: Float): Boolean
        fun scrollsAt(x: Float, y: Float): Boolean
        fun sheetHeight(): Float
        fun setProgress(p: Float)
        fun animateTo(target: Float, done: () -> Unit)
    }

    /** Host bridge provided by ShortcutsPanel. */
    interface Host {
        val main: Handler
        val tag: String
        val edgePx: Int
        fun currentPanel(): PanelHandle?
        fun setCurrentPanel(p: PanelHandle?)
        fun createPanel(themed: Context, decor: ViewGroup, onRemoved: () -> Unit): PanelHandle
        fun close(now: Boolean)
    }

    /** TYPE_BOOT_PROGRESS: the highest layer an app can use here (35 on this firmware), added last so above. */
    private const val TYPE = 2021
    private var app: Context? = null
    private var strip: View? = null
    private var host: Host? = null

    /** A one finger touch handed back to the car (maintenance mode): the strip lets touches through meanwhile. */
    @Volatile private var relaying = false

    /** Published for MG4Link (Settings.Global): 1 while the strip is there, so it pulls the menu itself over its projection. */
    private const val STRIP_SETTING = "mg4dash_shortcuts_strip"
    /** Sent by MG4Link (explicit, to MG4Dash): "phase" begin / move / end / cancel, "dy" = slide in px since the touch down. */
    const val ACTION_PULL = "app.mg4dash.SHORTCUTS_PULL"
    /** From MG4Link (#113): Android Auto full screen or not, extra [EXTRA_IMMERSIVE]. */
    const val ACTION_LINK_IMMERSIVE = "app.mg4dash.LINK_IMMERSIVE"
    const val EXTRA_IMMERSIVE = "immersive"
    private var receiver: BroadcastReceiver? = null

    /**
     * Maintenance mode included (14/11, Discussion #111): there the strip pulls no menu, a one finger slide is
     * given back to the car's own pull-down, and a three finger slide brings [ValetBanner] to put MG4Dash back as home.
     */
    fun wanted(context: Context): Boolean = Prefs(context).let { it.valetMode || (it.shortcutsMenu && it.fullscreen) }

    /** At start (unlocked) and when the menu or full screen setting changes. */
    fun update(context: Context, host: Host) {
        this.host = host
        host.main.post {
            val c = context.applicationContext
            app = c
            listen(c, host)
            if (wanted(c)) add(c, host) else remove(host)
            try { Settings.Global.putInt(c.contentResolver, STRIP_SETTING, if (strip != null) 1 else 0) }
            catch (e: Exception) { Log.w(host.tag, "strip setting: ${e.message}") }
        }
    }

    /**
     * MG4Link's projection in front: the strip lets touches through, so its own two and three finger gestures from the
     * top stay whole; MG4Link sees a one finger slide down from the top itself and drives the menu by [ACTION_PULL].
     */
    private val watch = object : Runnable {
        override fun run() {
            val v = strip ?: return
            val h = host ?: return
            if (!relaying) {
                val link = linkInFront(v.context, h)
                // MG4Link's projection under the car's status bar: the strip is the bar, no more (see [stripState])
                val st = stripState(link, linkImmersive, Firmware.gen, link && LinkContract.carPulldown(v.context), barHeight(v.context))
                place(st.height, h)
                touchable(st.catches, h)
            }
            h.main.postDelayed(this, 400)
        }
    }

    /**
     * Height of the strip: the 12 px band at the top, and over MG4Link's projection under the car's status bar
     * ([underBar], MG4Link said immersive = false) exactly the bar (80 px on SWI173), so that a slide from the very
     * top opens the menu wherever it lands on the bar while everything that starts below the bar, in Android Auto's
     * window, stays MG4Link's: its two and three finger gestures start just under the bar (#113 regression, 17/11).
     */
    fun stripHeight(underBar: Boolean, barPx: Int, edgePx: Int): Int = if (underBar && barPx > 0) maxOf(barPx, edgePx) else edgePx

    /** The car's status bar height, read from the system (status_bar_height), 0 if unknown. */
    fun barHeight(c: Context): Int = try {
        val id = c.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) c.resources.getDimensionPixelSize(id) else 0
    } catch (_: Exception) { 0 }

    /**
     * Height and place of the strip: [height] px from the very top of the screen. Where the window manager put it
     * lower (under a system bar), it is moved up by as much, so that it never reaches below the height asked.
     */
    private fun place(height: Int, h: Host) {
        val v = strip ?: return
        val lp = v.layoutParams as? WindowManager.LayoutParams ?: return
        val at = IntArray(2).also { v.getLocationOnScreen(it) }
        val y = if (v.isAttachedToWindow && v.height > 0 && at[1] != 0) lp.y - at[1] else lp.y
        if (lp.height == height && lp.y == y) return
        lp.height = height
        lp.y = y
        try {
            wm(v.context).updateViewLayout(v, lp)
            Log.i(h.tag, "strip $height px from the top (window moved by $y px, status bar ${barHeight(v.context)} px)")
        } catch (_: Throwable) {}
    }

    /**
     * MG4Link's projection in front, and that MG4Link pulls the menu itself (meta-data mg4dash.shortcuts_pull in its
     * manifest). The stock AllGo app or an older MG4Link (same package) does not: the strip stays as over other apps.
     */
    private fun projectionInFront(c: Context, h: Host): Boolean =
        linkInFront(c, h).let { link -> stripMode(link, linkImmersive, Firmware.gen, link && LinkContract.carPulldown(c)) == StripGesture.Mode.PASS }

    /** Whether the front screen already belongs to MG4Dash. */
    @Suppress("DEPRECATION")
    private fun ownInFront(c: Context): Boolean = try {
        (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getRunningTasks(1).firstOrNull()?.topActivity?.packageName == c.packageName
    } catch (_: Exception) { false }

    /** Two fingers from the strip return from another app to MG4Dash's home. */
    private fun twoFingers(c: Context, h: Host) {
        Log.i(h.tag, "strip: two fingers, back to MG4Dash's home")
        try {
            c.startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setComponent(HomeSwitcher.ours(c)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: Exception) { Log.w(h.tag, "home: ${e.message}") }
    }

    /** Three fingers from the strip, over MG4Link's projection: MG4Link is asked to end its session. */
    private fun threeFingers(c: Context, h: Host) {
        val sent = LinkContract.sendDisconnect(c)
        Log.i(h.tag, "strip: three fingers, ${if (sent) "disconnect request sent to MG4Link" else "MG4Link not installed, nothing sent"}")
    }

    /** MG4Link's projection in front, and an MG4Link that pulls the menu itself. */
    @Suppress("DEPRECATION")
    private fun linkInFront(c: Context, h: Host): Boolean = try {
        (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getRunningTasks(1).firstOrNull()?.topActivity
            ?.let { it.packageName == MG4LINK && MediaHub.isProjectionScreen(it.className) && linkPulls(c, h) } == true
    } catch (_: Exception) { false }

    /**
     * Android Auto in full screen in MG4Link (its [ACTION_LINK_IMMERSIVE] broadcast), null before it says (older
     * MG4Link, or not sent yet).
     */
    @Volatile var linkImmersive: Boolean? = null

    /**
     * MG4Link's window reaches the top of the screen, so it sees a slide from there and pulls the menu itself (#113).
     * Not in full screen, the car's status bar is above Android Auto (80 px on SWI173): a finger from the top lands on
     * the bar and MG4Link never sees it, so the strip takes the slide, without touching MG4Link's two and three
     * finger gestures, which start inside its window, under the bar. Unknown: as before, except on SWI173.
     */
    fun linkTakesTop(immersive: Boolean?, gen: Firmware.Gen): Boolean =
        immersive ?: (gen != Firmware.Gen.SWI173)

    /** Read again when MG4Link is updated (its update time changes). */
    private var linkChecked: Pair<Long, Boolean>? = null
    private fun linkPulls(c: Context, h: Host): Boolean = try {
        val pm = c.packageManager
        val updated = pm.getPackageInfo(MG4LINK, 0).lastUpdateTime
        linkChecked?.takeIf { it.first == updated }?.second ?: (
            pm.getApplicationInfo(MG4LINK, PackageManager.GET_META_DATA)
                .metaData?.getBoolean("mg4dash.shortcuts_pull", false) == true
            ).also { linkChecked = updated to it; Log.i(h.tag, "MG4Link pulls the menu itself: $it") }
    } catch (_: Exception) { false }

    private const val MG4LINK = "com.allgo.app.androidauto"

    private fun touchable(on: Boolean, h: Host) {
        val v = strip ?: return
        val lp = v.layoutParams as? WindowManager.LayoutParams ?: return
        val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val want = if (on) lp.flags and flag.inv() else lp.flags or flag
        if (want == lp.flags) return
        lp.flags = want
        try {
            wm(v.context).updateViewLayout(v, lp)
            Log.i(h.tag, "strip ${if (on) "touchable" else "lets touches through (MG4Link's projection: it pulls the menu itself)"}")
        } catch (_: Throwable) {}
    }

    /** The menu driven by MG4Link's slide over its projection. */
    private fun listen(c: Context, h: Host) {
        if (receiver != null) return
        var dragging: PanelHandle? = null
        var startDy = 0f
        val r = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, i: Intent?) {
                if (i?.action == ACTION_LINK_IMMERSIVE) {
                    val on = i.getBooleanExtra(EXTRA_IMMERSIVE, false)
                    if (linkImmersive != on) Log.i(h.tag, "MG4Link: Android Auto ${if (on) "full screen" else "under the status bar"}")
                    linkImmersive = on
                    return
                }
                if (strip == null || Prefs(c).valetMode) return
                val dy = i?.getFloatExtra("dy", 0f) ?: 0f
                when (i?.getStringExtra("phase")) {
                    "begin" -> if (h.currentPanel() == null) {
                        val p = openPanel(c, h)
                        h.setCurrentPanel(p)
                        dragging = p
                        startDy = dy
                        Log.i(h.tag, "menu pulled from MG4Link")
                    }
                    "move" -> dragging?.let { it.setProgress((dy - startDy) / it.sheetHeight()) }
                    "end" -> { dragging?.let { it.setProgress((dy - startDy) / it.sheetHeight()); settle(it, 0f, h) }; dragging = null }
                    "cancel" -> { if (dragging != null) h.close(now = true); dragging = null }
                }
            }
        }
        val filter = IntentFilter(ACTION_PULL).apply { addAction(ACTION_LINK_IMMERSIVE) }
        try { c.registerReceiver(r, filter, Senders.PERMISSION, null); receiver = r } catch (e: Exception) { Log.w(h.tag, "pull receiver: ${e.message}") }
    }

    private fun wm(c: Context) = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private fun add(c: Context, h: Host) {
        if (strip != null) return
        try {
            val v = StripView(c, h)
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, h.edgePx, TYPE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = 0; windowAnimations = 0; title = "MG4Dash shortcuts strip" }
            wm(c).addView(v, lp)
            strip = v
            Log.i(h.tag, "strip added (${h.edgePx} px, type $TYPE)")
            h.main.post(watch)
        } catch (e: Throwable) { Log.w(h.tag, "strip: ${e.message}") }
    }

    private fun remove(h: Host) {
        val v = strip ?: return
        try { wm(v.context).removeViewImmediate(v) } catch (_: Throwable) {}
        strip = null
        h.main.removeCallbacks(watch)
        Log.i(h.tag, "strip removed")
    }

    /** A system window for the menu, over the app in front; gone with the menu. */
    private fun openPanel(c: Context, h: Host): PanelHandle {
        val themed = Themes.themed(c)
        val windowHost = PanelWindow(themed, h)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, TYPE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; windowAnimations = 0; title = "MG4Dash shortcuts" }
        wm(c).addView(windowHost, lp)
        val p = h.createPanel(themed, windowHost) {
            try { wm(c).removeViewImmediate(windowHost) } catch (_: Throwable) {}
            Log.i(h.tag, "global panel closed")
        }
        windowHost.panel = p
        Log.i(h.tag, "global panel open")
        return p
    }

    /** Settles a drag: open past a third (pulling) or two thirds (sliding up), closed otherwise. */
    private fun settle(p: PanelHandle, started: Float, h: Host) {
        val keep = if (started < 0.5f) p.progress > 0.33f else p.progress > 0.67f
        if (keep) p.animateTo(1f) {} else h.close(now = false)
    }

    /**
     * The strip: one finger down pulls the menu, which follows it; two fingers go back to MG4Dash's home, three ask
     * MG4Link to disconnect ([StripGesture]).
     */
    @SuppressLint("ViewConstructor")
    private class StripView(c: Context, private val h: Host) : View(c) {
        private val slop = ViewConfiguration.get(c).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var dragging: PanelHandle? = null
        private val gesture = StripGesture(c.resources.displayMetrics.density)

        /** Maintenance mode, read at each touch down. */
        private var valet = false

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) valet = Prefs(context).valetMode
            if (valet) return valetTouch(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; dragging = null; gesture.down(e.rawX, e.rawY) }
                // Another finger: a two or three finger gesture, never the menu; a menu already pulled goes back
                MotionEvent.ACTION_POINTER_DOWN -> if (gesture.pointerDown(e.pointerCount)) {
                    dragging?.let { Log.i(h.tag, "strip: second finger, menu given up"); h.close(now = true) }
                    dragging = null
                }
                MotionEvent.ACTION_MOVE -> {
                    val d = dragging
                    if (d != null) { d.setProgress((e.rawY - downY) / d.sheetHeight()); return true }
                    // rawX / rawY: the first finger's position
                    val a = gesture.move(e.rawX, e.rawY, e.pointerCount)
                    // Three fingers only over MG4Link's projection; elsewhere nothing (no session to end there)
                    val act = stripAction(
                        a,
                        linkInFront = a == StripGesture.Action.DISCONNECT && linkInFront(context, h),
                        dashInFront = a == StripGesture.Action.HOME && ownInFront(context),
                    )
                    when (act) {
                        StripGesture.Action.MENU -> if (h.currentPanel() == null) {
                            val p = openPanel(context, h)
                            h.setCurrentPanel(p)
                            dragging = p
                            downY = e.rawY
                        }
                        StripGesture.Action.HOME -> twoFingers(context, h)
                        StripGesture.Action.DISCONNECT -> threeFingers(context, h)
                        StripGesture.Action.NONE -> {}
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (gesture.menu) dragging?.let { settle(it, 0f, h) }
                    dragging = null
                    gesture.up()
                }
            }
            return true
        }

        // ── Maintenance mode: the car's own pull-down kept, three fingers for the way back to MG4Dash ──

        /** Undecided, given back to the car, three fingers down, nothing more for this touch. */
        private var valetState = VALET_WAIT
        private var downTime = 0L
        private var deviceId = 0
        private var source = InputDevice.SOURCE_TOUCHSCREEN
        private val handBack = Runnable { if (valetState == VALET_WAIT) giveBack(null) }

        private fun valetTouch(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    downTime = e.downTime
                    deviceId = e.deviceId
                    source = e.source
                    valetState = VALET_WAIT
                    // A finger alone and still: the car's
                    h.main.postDelayed(handBack, ValetGesture.WAIT_MS)
                }
                MotionEvent.ACTION_POINTER_DOWN -> if (valetState == VALET_WAIT && e.pointerCount >= 3) {
                    valetState = VALET_THREE
                    h.main.removeCallbacks(handBack)
                }
                MotionEvent.ACTION_MOVE -> when (valetState) {
                    VALET_WAIT -> {
                        val dy = e.rawY - downY
                        if (e.pointerCount == 1 && Math.abs(dy) + Math.abs(e.rawX - downX) > slop) giveBack(e)
                        else if (e.pointerCount == 2 && dy > slop * 3) { valetState = VALET_DONE; h.main.removeCallbacks(handBack) }
                    }
                    VALET_THREE -> if (ValetGesture.isThreeFingerPull(e.rawY - downY, e.pointerCount, resources.displayMetrics.density)) {
                        valetState = VALET_DONE
                        Log.i(h.tag, "maintenance mode: three finger slide, banner shown")
                        ValetBanner.show(context)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    h.main.removeCallbacks(handBack)
                    // A quick tap at the very top: the car's too
                    if (valetState == VALET_WAIT && e.actionMasked == MotionEvent.ACTION_UP) giveBack(null, tap = true)
                    valetState = VALET_WAIT
                }
            }
            return true
        }

        /**
         * Gives the touch back to the car: the strip lets touches through, and the same finger is pressed again on the
         * window below (the system bar, its pull-down). Being the same touch device, the rest of the real slide then
         * goes to that window.
         */
        private fun giveBack(now: MotionEvent?, tap: Boolean = false) {
            h.main.removeCallbacks(handBack)
            valetState = VALET_DONE
            relaying = true
            touchable(false, h)
            val x = downX
            val y = downY
            val dev = deviceId
            val src = source
            val atX = now?.rawX
            val atY = now?.rawY
            // The window manager takes the change a moment later
            h.main.postDelayed({
                val t = SystemClock.uptimeMillis()
                ValetGesture.inject(context, ValetGesture.event(t, t, MotionEvent.ACTION_DOWN, x, y, dev, src))
                if (atX != null && atY != null) ValetGesture.inject(context, ValetGesture.event(t, t, MotionEvent.ACTION_MOVE, atX, atY, dev, src))
                if (tap) ValetGesture.inject(context, ValetGesture.event(t, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, dev, src))
            }, 40)
            h.main.postDelayed({ relaying = false; touchable(!projectionInFront(context, h), h) }, 700)
        }
    }

    private const val VALET_WAIT = 0
    private const val VALET_THREE = 1
    private const val VALET_DONE = 2

    /** The menu's window: touches beside the panel close it (the shade), a slide up on the panel closes it too. */
    @SuppressLint("ViewConstructor")
    private class PanelWindow(c: Context, private val h: Host) : FrameLayout(c) {
        var panel: PanelHandle? = null
        private val slop = ViewConfiguration.get(c).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var candidate = false
        private var dragging = false
        private var started = 1f

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            val p = panel ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    dragging = false
                    candidate = !p.editMode && !p.dialogShown && p.inSheet(e.rawX, e.rawY) && !p.scrollsAt(e.rawX, e.rawY)
                }
                MotionEvent.ACTION_MOVE -> if (candidate) {
                    val dy = e.rawY - downY
                    val dx = e.rawX - downX
                    if (dy < -slop * 2 && -dy > Math.abs(dx) * 1.5f) {
                        dragging = true
                        started = p.progress
                        downY = e.rawY
                        return true
                    }
                }
            }
            return false
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val p = panel ?: return false
            if (!dragging) return super.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> p.setProgress(started + (e.rawY - downY) / p.sheetHeight())
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { dragging = false; settle(p, started, h) }
            }
            return true
        }
    }
}
