package app.mg4dash.home

import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import app.mg4dash.MainActivity
import app.mg4dash.R
import app.mg4dash.system.Log
import app.mg4dash.system.StartPage
import app.mg4dash.ui.CardsEditor
import app.mg4dash.ui.Dock
import app.mg4dash.ui.EdgeSwipe
import app.mg4dash.ui.FadeOutline
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.PinchToEdit
import app.mg4dash.ui.ShortcutsPanel

/** Coordinates wake/rest gestures, long-press menus, floating window routing, edge swipe and pinch-to-edit. */
internal class HomeTouchCoordinator(private val host: MainActivity) {

    private val sleep = Runnable {
        if (host.awake?.shown == Card.WEB && host.webCard?.typing == true) host.awake?.let { setAwake(it) }
        else setAwake(null)
    }
    /** Gesture started at rest on this card, followed up to its end. */
    private var restFrame: MainActivity.SlotFrame? = null
    private var restX = 0f
    private var restY = 0f
    private var restMulti = false
    /** First touch of a possible double tap, and the wake it delays. */
    private var tapFrame: MainActivity.SlotFrame? = null
    private var tapAt = 0L
    private val wakeTapped = Runnable {
        tapFrame?.let { if (covering(it)) setAwake(it) }
        tapFrame = null
    }

    // Long press on the web app, at rest or awake (#98): a small menu with Back and the addresses of the edit mode.
    private var pressFrame: MainActivity.SlotFrame? = null
    private var pressX = 0f
    private var pressY = 0f
    /** The menu opened: the rest of the gesture goes nowhere. */
    private var pressTaken = false
    private val longPressed = Runnable {
        val f = pressFrame ?: return@Runnable
        pressFrame = null
        if (f.shown != Card.WEB && f.shown != Card.MAP || CardsEditor.isOpen(host)) return@Runnable
        pressTaken = true
        // At rest no tap must follow; awake, the page lets go of the touch it had
        tapFrame = null
        host.handler.removeCallbacks(wakeTapped)
        restFrame = null
        val now = SystemClock.uptimeMillis()
        MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, pressX, pressY, 0).also {
            superDispatchRef?.invoke(it)
            it.recycle()
        }
        Log.i("Rest", "${f.shown} menu")
        if (f.shown == Card.WEB) host.webCard?.menu() else host.mapMenu(null)
    }

    private var superDispatchRef: ((MotionEvent) -> Boolean)? = null

    /** A touch outside the page or app awake put it at rest: the rest of that gesture goes nowhere (#98). */
    private var restingTouch = false
    /** The gesture started on a window over home, or while one is moved: not for the cards under it. */
    private var onWindow = false
    /** The gesture started on a panel laid on the window itself, over home's layout: that panel's until its end. */
    private var onWindowPanel = false

    /** One finger in from the left or right edge: the phone's projection (MG4Link). */
    private val edgeSwipe by lazy { EdgeSwipe(host) }

    /**
     * Pinch on the home screen: edit mode of the cards (#97), except where the pinch zooms: the map,
     * and an app or a web page, wherever they are.
     */
    private val pinchToEdit by lazy {
        PinchToEdit(host, excluded = { x, y ->
            host.frames.values.any { f ->
                val zooms = f.shown == Card.MAP || f.shown == Card.WEB
                val at = IntArray(2).also { f.box.getLocationInWindow(it) }
                zooms && x >= at[0] && x < at[0] + f.box.width && y >= at[1] && y < at[1] + f.box.height
            }
        }) { host.editCards() }
    }

    /** Card alone in its place with direct touches on (#259): touches go straight to the app or map without waking it first. */
    fun directTouch(f: MainActivity.SlotFrame): Boolean = f.cards.size == 1 && when (f.shown) {
        Card.MAP -> host.prefs.mapDirectTouch
        Card.WEB -> host.prefs.webDirectTouch
        else -> false
    }

    /**
     * A web page, an app or the map fills the card and takes its touches once woken (#41, #97, #98): at rest a
     * one-finger swipe changes card, a touch wakes it. The map too (14/11), as the web app and the apps:
     * no more two fingers to move it.
     */
    fun covering(f: MainActivity.SlotFrame): Boolean = MainActivity.restsUntilTouched(f.shown, directTouch(f))

    /** The page or the app of [f] gone (another card shown): it is at rest again. */
    fun updateToggle(f: MainActivity.SlotFrame) {
        if (host.awake === f && !covering(f)) setAwake(null)
    }

    fun setAwake(f: MainActivity.SlotFrame?) {
        host.handler.removeCallbacks(sleep)
        if (host.awake !== f) {
            host.awake?.box?.foreground = null
            f?.box?.foreground = FadeOutline.Awake(
                host.resources.displayMetrics.density,
                host.color(R.color.accent_action),
                host.dp(3).toFloat(),
                radius = FadeOutline.radius(host),
            )
            host.awake = f
            host.floatWeb?.dockOutline(f?.shown == Card.WEB)
            // The App card's window in its card (#98): its outline lit as the web app's, and the map moved with one finger while awake
            host.floatMap?.takeIf { !it.floating }?.dockOutline(f?.shown == Card.MAP)
            syncMapPan()
            Log.i("Rest", if (f == null) "page or app at rest" else "${f.shown} awake")
        }
        if (f != null) host.handler.postDelayed(sleep, host.prefs.webWakeSeconds * 1000L)
    }

    private fun inBox(f: MainActivity.SlotFrame, ev: MotionEvent): Boolean {
        val r = Rect()
        f.box.getGlobalVisibleRect(r)
        return r.contains(ev.rawX.toInt(), ev.rawY.toInt())
    }

    /** True while a long press opened the menu, up to the end of its gesture. */
    private fun longPress(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressTaken = false
                host.handler.removeCallbacks(longPressed)
                pressFrame = host.frames.values.firstOrNull { (it.shown == Card.WEB || it.shown == Card.MAP) && inBox(it, ev) }
                pressX = ev.rawX
                pressY = ev.rawY
                if (pressFrame != null) host.handler.postDelayed(longPressed, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (pressFrame != null) {
                val slop = host.dp(16)
                if (Math.abs(ev.rawX - pressX) > slop || Math.abs(ev.rawY - pressY) > slop) {
                    pressFrame = null
                    host.handler.removeCallbacks(longPressed)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressFrame = null
                host.handler.removeCallbacks(longPressed)
            }
        }
        return pressTaken.also {
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) pressTaken = false
        }
    }

    /**
     * One finger moves the map while it is awake, in full screen or in its window over home; at rest its
     * touches are taken by [restTouch] (swipe between cards, a touch wakes it).
     */
    fun syncMapPan() {
        host.mapCard.oneFingerPan = host.frameOf(Card.MAP)?.let(::directTouch) == true ||
            host.awake?.shown == Card.MAP ||
            host.floatHost.isFullscreen ||
            host.floatMap?.floating == true
    }

    /** The map's recentre button, which works at rest too. */
    private fun onMapButton(ev: MotionEvent): Boolean {
        if (host.b.mapButtons.visibility != View.VISIBLE || !host.b.mapButtons.isShown) return false
        val r = Rect()
        host.b.mapButtons.getGlobalVisibleRect(r)
        return r.contains(ev.rawX.toInt(), ev.rawY.toInt())
    }

    /** Touches on a page, an app or the map at rest: true when taken here, the page seeing none of them. */
    private fun restTouch(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            restFrame = host.frames.values
                .firstOrNull { covering(it) && it !== host.awake && inBox(it, ev) }
                ?.takeUnless { it.shown == Card.MAP && onMapButton(ev) }
            restX = ev.rawX
            restY = ev.rawY
            restMulti = false
            // Awake: each touch keeps it awake
            host.awake?.let { if (inBox(it, ev)) setAwake(it) }
        }
        val f = restFrame ?: return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> restMulti = true
            MotionEvent.ACTION_UP -> {
                restFrame = null
                if (restMulti) return true
                val dx = ev.rawX - restX
                val dy = ev.rawY - restY
                val slop = host.dp(24)
                // As on the other cards: left or up = next card, right or down = previous
                if (Math.abs(dx) > slop || Math.abs(dy) > slop) {
                    tapFrame = null
                    host.handler.removeCallbacks(wakeTapped)
                    val dir = if (Math.abs(dx) > Math.abs(dy)) (if (dx < 0) 1 else -1) else (if (dy < 0) 1 else -1)
                    if (f.cards.size >= 2 && !host.floatHost.isFullscreen) host.swipeSlot(f, dir)
                } else if (Math.abs(dx) < slop && Math.abs(dy) < slop) {
                    if (tapFrame === f && ev.eventTime - tapAt < ViewConfiguration.getDoubleTapTimeout()) {
                        tapFrame = null
                        host.handler.removeCallbacks(wakeTapped)
                        // Web app: detached over home instead, if chosen in the edit mode
                        if (f.shown == Card.WEB && host.floatWeb != null) host.detachWeb()
                        else if (f.shown == Card.MAP && host.floatMap != null) host.detachMap()
                        else host.setMapFullscreen(!host.floatHost.isFullscreen, web = f.shown == Card.WEB)
                    } else {
                        tapFrame = f
                        tapAt = ev.eventTime
                        host.handler.removeCallbacks(wakeTapped)
                        host.handler.postDelayed(wakeTapped, ViewConfiguration.getDoubleTapTimeout().toLong())
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> restFrame = null
        }
        return true
    }

    /**
     * A touch anywhere outside the web page or the app awake (in its card, or its window over home) puts it at rest at
     * once (#98), instead of waiting for the time set. That touch does nothing else: what is under it is not pressed,
     * as a first tap outside a menu closes it. Not while typing in the page (its keyboard is outside it).
     */
    private fun outsideRest(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            restingTouch = false
            if (host.webCard?.typing == true) return false
            val awakeWindows = listOfNotNull(host.floatWeb, host.floatMap).filter { it.floating && it.awake && !it.moving }
            val windows = awakeWindows.filterNot { it.holds(ev) }
            val docked = host.awake?.takeIf { !inBox(it, ev) }
            if (windows.isEmpty() && docked == null) return false
            windows.forEach { it.rest() }
            if (docked != null) setAwake(null)
            Log.i("Rest", "touch outside: at rest")
            // On the other page or app awake: that touch is its own, it goes on to it
            restingTouch = awakeWindows.none { it.holds(ev) } && host.awake?.let { inBox(it, ev) } != true
        }
        if (!restingTouch) return false
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) restingTouch = false
        return true
    }

    /**
     * A panel over the whole of home (Keep the climate on, an alert, the update prompt): its touches are its own (#26:
     * home took the taps on its buttons over the map and web app cards as touches on those cards, by position, before
     * the panel had them). The views marked [R.id.home_panel] over home's layout (not the map's and web app's windows).
     */
    fun panelOver(): Boolean {
        val content = host.findViewById<ViewGroup>(android.R.id.content) ?: return false
        // The Simple home has no card binding (25/11: every touch with a menu open crashed it)
        val home: View? = if (host.simpleMode) host.simpleRoot else host.b.root
        for (i in content.childCount - 1 downTo 0) {
            val v = content.getChildAt(i)
            if (v === home) return false
            if (v.visibility == View.VISIBLE && v.getTag(R.id.home_panel) == true) return true
        }
        return false
    }

    /**
     * A visible panel laid on the window itself (the call banner, the chrono's full screen) under this touch: over the
     * map and web app cards, home took its first tap as a touch on the card. Marked [R.id.home_panel] as the others.
     */
    private fun windowPanelAt(ev: MotionEvent): Boolean {
        val decor = host.window.decorView as? ViewGroup ?: return false
        for (i in 0 until decor.childCount) {
            val v = decor.getChildAt(i)
            if (v.visibility == View.VISIBLE && v.getTag(R.id.home_panel) == true &&
                ev.x >= v.x && ev.x < v.x + v.width && ev.y >= v.y && ev.y < v.y + v.height
            ) return true
        }
        return false
    }

    fun dispatchTouchEvent(ev: MotionEvent, superDispatch: (MotionEvent) -> Boolean): Boolean {
        superDispatchRef = superDispatch
        StartPage.homeTouched()
        if (host.currentPage != Dock.Page.HOME) {
            if (edgeSwipe.onTouch(ev, host.window.decorView.width) { superDispatch(it) }) return true
            return superDispatch(ev)
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) onWindowPanel = windowPanelAt(ev)
        if (onWindowPanel || panelOver() || ShortcutsPanel.covers(host)) {
            // The card gestures under it end there
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                pressFrame = null
                host.handler.removeCallbacks(longPressed)
                restFrame = null
            }
            return superDispatch(ev)
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            onWindow = listOfNotNull(host.floatWeb, host.floatMap).any { it.floating && (it.moving || it.holds(ev)) }
        }
        if (!CardsEditor.isOpen(host) && outsideRest(ev)) return true
        // The windows over home (web app, map): at rest their gestures, awake straight to their page; the front one first
        if (!CardsEditor.isOpen(host)) {
            val ordered = if (host.floatHost.webInFront) listOfNotNull(host.floatWeb, host.floatMap)
                else listOfNotNull(host.floatMap, host.floatWeb)
            for (fw in ordered) {
                if (fw.onTouch(ev)) return true
                if (fw.through) return superDispatch(ev)
            }
        }
        if (edgeSwipe.onTouch(ev, host.window.decorView.width) { superDispatch(it) }) return true
        if (!host.simpleMode && !CardsEditor.isOpen(host) && pinchToEdit.onTouch(ev) { superDispatch(it) }) return true
        // A window over home moved (its OK) or touched: the card at rest under it takes none of that gesture
        if (onWindow) return superDispatch(ev)
        if (!CardsEditor.isOpen(host) && longPress(ev)) return true
        if (!CardsEditor.isOpen(host) && restTouch(ev)) return true
        return superDispatch(ev)
    }
}
