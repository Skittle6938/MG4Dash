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
import app.mg4dash.ui.FiveFingerFlip
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.PinchToEdit
import app.mg4dash.ui.ShortcutsPanel

/** Coordinates wake/rest gestures, long-press menus, floating window routing, edge swipe and pinch-to-edit. */
internal class HomeTouchCoordinator(private val host: MainActivity) {

    internal sealed interface TouchPhase {
        data object Idle : TouchPhase
        /** Gesture started on a floating window (`onPanel = false`) or a window-level panel (`onPanel = true`). */
        data class WindowTouch(val onPanel: Boolean) : TouchPhase
        /** Touch outside an awake card/window put it at rest: swallow the rest of that gesture (#98). */
        data object RestingTouch : TouchPhase
        /** Gesture started at rest on a covering card; may also have long-press armed for WEB/MAP. */
        data class RestingCandidate(
            val frame: MainActivity.SlotFrame,
            val x: Float,
            val y: Float,
            val multi: Boolean = false,
            val longPressArmed: Boolean = false,
        ) : TouchPhase
        /** Long-press armed on an awake/direct-touch WEB/MAP card, or menu opened (`taken = true`). */
        data class LongPressArmed(
            val frame: MainActivity.SlotFrame,
            val x: Float,
            val y: Float,
            val taken: Boolean = false,
        ) : TouchPhase
    }

    private var phase: TouchPhase = TouchPhase.Idle

    private val sleep = Runnable {
        if (host.awake?.shown == Card.WEB && host.webCard?.typing == true) host.awake?.let { setAwake(it) }
        else setAwake(null)
    }
    /** First touch of a possible double tap, and the wake it delays. */
    private var tapFrame: MainActivity.SlotFrame? = null
    private var tapAt = 0L
    private val wakeTapped = Runnable {
        tapFrame?.let { if (covering(it)) setAwake(it) }
        tapFrame = null
    }

    // Long press on the web app or map, at rest or awake (#98): a small menu with Back and the addresses of the edit mode.
    private val longPressed = Runnable {
        val (f, x, y) = when (val p = phase) {
            is TouchPhase.RestingCandidate -> if (p.longPressArmed) Triple(p.frame, p.x, p.y) else return@Runnable
            is TouchPhase.LongPressArmed -> if (!p.taken) Triple(p.frame, p.x, p.y) else return@Runnable
            else -> return@Runnable
        }
        if (f.shown != Card.WEB && f.shown != Card.MAP || CardsEditor.isOpen(host)) {
            if (phase is TouchPhase.LongPressArmed) phase = TouchPhase.Idle
            return@Runnable
        }
        phase = TouchPhase.LongPressArmed(f, x, y, taken = true)
        // At rest no tap must follow; awake, the page lets go of the touch it had
        tapFrame = null
        host.handler.removeCallbacks(wakeTapped)
        val now = SystemClock.uptimeMillis()
        MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, x, y, 0).also {
            superDispatchRef?.invoke(it)
            it.recycle()
        }
        Log.i("Rest", "${f.shown} menu")
        if (f.shown == Card.WEB) host.webCard?.menu() else host.mapMenu(null)
    }

    private var superDispatchRef: ((MotionEvent) -> Boolean)? = null

    /** Clears all in-flight touch state and pending gesture timers (called on pause / leaving home). */
    fun resetGestures() {
        cancelCardGestures()
        fiveFingerFlip.reset()
    }

    private fun cancelCardGestures() {
        host.handler.removeCallbacks(longPressed)
        host.handler.removeCallbacks(wakeTapped)
        phase = TouchPhase.Idle
        tapFrame = null
        tapAt = 0L
    }

    /** One finger in from the left or right edge: the phone's projection (MG4Link). */
    private val edgeSwipe by lazy { EdgeSwipe(host) }

    /** Five fingers on a 16:9 home layout (#273): swaps the 16:9 card between left and right sides. */
    private val fiveFingerFlip by lazy {
        FiveFingerFlip(
            enabled = { !host.simpleMode && !CardsEditor.isOpen(host) && !host.floatHost.isFullscreen && host.slotLayout.aspect169 },
            onFlip = { cancelCardGestures(); host.flipWide169() },
        )
    }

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

    /**
     * Handles long-press menu arming/consumption and resting-card gestures (swipe, tap-to-wake, double-tap).
     * Returns true when this coordinator consumed the event (never forwarded to the underlying WebView/Map).
     */
    private fun handleCardTouch(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                host.handler.removeCallbacks(longPressed)
                // Awake: each touch keeps it awake
                host.awake?.let { if (inBox(it, ev)) setAwake(it) }
                val rest = host.frames.values
                    .firstOrNull { covering(it) && it !== host.awake && inBox(it, ev) }
                    ?.takeUnless { it.shown == Card.MAP && onMapButton(ev) }
                if (rest != null) {
                    val canLongPress = rest.shown == Card.WEB || rest.shown == Card.MAP
                    phase = TouchPhase.RestingCandidate(rest, ev.rawX, ev.rawY, multi = false, longPressArmed = canLongPress)
                    if (canLongPress) host.handler.postDelayed(longPressed, ViewConfiguration.getLongPressTimeout().toLong())
                    return true
                }
                val press = host.frames.values.firstOrNull { (it.shown == Card.WEB || it.shown == Card.MAP) && inBox(it, ev) }
                if (press != null) {
                    phase = TouchPhase.LongPressArmed(press, ev.rawX, ev.rawY, taken = false)
                    host.handler.postDelayed(longPressed, ViewConfiguration.getLongPressTimeout().toLong())
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                val slop = host.dp(16)
                when (val p = phase) {
                    is TouchPhase.LongPressArmed -> {
                        if (p.taken) return true
                        if (Math.abs(ev.rawX - p.x) > slop || Math.abs(ev.rawY - p.y) > slop) {
                            phase = TouchPhase.Idle
                            host.handler.removeCallbacks(longPressed)
                        }
                        return false
                    }
                    is TouchPhase.RestingCandidate -> {
                        if (p.longPressArmed && (Math.abs(ev.rawX - p.x) > slop || Math.abs(ev.rawY - p.y) > slop)) {
                            phase = p.copy(longPressArmed = false)
                            host.handler.removeCallbacks(longPressed)
                        }
                        return true
                    }
                    else -> return false
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                host.handler.removeCallbacks(longPressed)
                return when (val p = phase) {
                    is TouchPhase.LongPressArmed -> {
                        if (p.taken) true
                        else { phase = TouchPhase.Idle; false }
                    }
                    is TouchPhase.RestingCandidate -> {
                        phase = p.copy(multi = true, longPressArmed = false)
                        true
                    }
                    else -> false
                }
            }
            MotionEvent.ACTION_UP -> {
                host.handler.removeCallbacks(longPressed)
                when (val p = phase) {
                    is TouchPhase.LongPressArmed -> {
                        phase = TouchPhase.Idle
                        return p.taken
                    }
                    is TouchPhase.RestingCandidate -> {
                        phase = TouchPhase.Idle
                        if (p.multi) return true
                        val f = p.frame
                        val dx = ev.rawX - p.x
                        val dy = ev.rawY - p.y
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
                        return true
                    }
                    else -> return false
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                host.handler.removeCallbacks(longPressed)
                return when (val p = phase) {
                    is TouchPhase.LongPressArmed -> {
                        phase = TouchPhase.Idle
                        p.taken
                    }
                    is TouchPhase.RestingCandidate -> {
                        phase = TouchPhase.Idle
                        true
                    }
                    else -> false
                }
            }
            else -> return when (val p = phase) {
                is TouchPhase.LongPressArmed -> p.taken
                is TouchPhase.RestingCandidate -> true
                else -> false
            }
        }
    }

    /**
     * One finger moves the map while it is awake, in full screen or in its window over home; at rest its
     * touches are taken by [handleCardTouch] (swipe between cards, a touch wakes it).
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

    /**
     * A touch anywhere outside the web page or the app awake (in its card, or its window over home) puts it at rest at
     * once (#98), instead of waiting for the time set. That touch does nothing else: what is under it is not pressed,
     * as a first tap outside a menu closes it. Not while typing in the page (its keyboard is outside it).
     */
    private fun outsideRest(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            if (host.webCard?.typing == true) return false
            val awakeWindows = listOfNotNull(host.floatWeb, host.floatMap).filter { it.floating && it.awake && !it.moving }
            val windows = awakeWindows.filterNot { it.holds(ev) }
            val docked = host.awake?.takeIf { !inBox(it, ev) }
            if (windows.isEmpty() && docked == null) return false
            windows.forEach { it.rest() }
            if (docked != null) setAwake(null)
            Log.i("Rest", "touch outside: at rest")
            // On the other page or app awake: that touch is its own, it goes on to it
            if (awakeWindows.none { it.holds(ev) } && host.awake?.let { inBox(it, ev) } != true) {
                phase = TouchPhase.RestingTouch
                return true
            }
            return false
        }
        if (phase != TouchPhase.RestingTouch) return false
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) phase = TouchPhase.Idle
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
        val ended = ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            host.handler.removeCallbacks(longPressed)
            phase = if (windowPanelAt(ev)) TouchPhase.WindowTouch(onPanel = true) else TouchPhase.Idle
        }
        if (phase == TouchPhase.WindowTouch(onPanel = true) || panelOver() || ShortcutsPanel.covers(host)) {
            if (ended && phase == TouchPhase.WindowTouch(onPanel = true)) phase = TouchPhase.Idle
            return superDispatch(ev)
        }
        if (!CardsEditor.isOpen(host) && outsideRest(ev)) return true
        if (ev.actionMasked == MotionEvent.ACTION_DOWN &&
            listOfNotNull(host.floatWeb, host.floatMap).any { it.floating && (it.moving || it.holds(ev)) }
        ) {
            phase = TouchPhase.WindowTouch(onPanel = false)
        }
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
        if (fiveFingerFlip.onTouch(ev) { superDispatch(it) }) return true
        if (!host.simpleMode && !CardsEditor.isOpen(host) && pinchToEdit.onTouch(ev) { superDispatch(it) }) return true
        // A window over home moved (its OK) or touched: the card at rest under it takes none of that gesture
        if (phase == TouchPhase.WindowTouch(onPanel = false)) {
            if (ended) phase = TouchPhase.Idle
            return superDispatch(ev)
        }
        if (!CardsEditor.isOpen(host) && handleCardTouch(ev)) return true
        return superDispatch(ev)
    }
}
