package app.mg4dash.home

import android.content.ComponentName
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.mg4dash.MainActivity
import app.mg4dash.R
import app.mg4dash.map.LocationRepo
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.Log
import app.mg4dash.ui.CardMenu
import app.mg4dash.ui.CardsEditor
import app.mg4dash.ui.Dock
import app.mg4dash.ui.EmbeddedApp
import app.mg4dash.ui.FloatWindow
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Card

/** Hosts full-screen expansion and floating windows for the web app and map cards. */
internal class HomeFloatHost(private val host: MainActivity) {

    /** Views hidden by the full screen map, with their previous visibility (null: map as a widget). */
    var hiddenForMap: List<Pair<View, Int>>? = null
        private set
    val isFullscreen: Boolean get() = hiddenForMap != null
    /** Gaps above the map's place, taken off in full screen. */
    private var fullMargins: List<Pair<ViewGroup.MarginLayoutParams, Int>> = emptyList()
    /** Gaps before a place along its row (the bands, #38), taken away in full screen. */
    private val leftMargins = mutableListOf<Pair<ViewGroup.MarginLayoutParams, Int>>()
    /** Screen margins and bar margins before full screen (top, bottom), put back after. */
    private var barAlign: IntArray? = null
    /** The card's place changed with the bar's alignment, for the embedded page's layer. */
    private var barMoved = false

    /** The web app's panel itself, and its placeholder in a card while it lives over home ("Detached window" chosen). */
    var webPanel: View? = null
    val webHole by lazy { FrameLayout(host) }
    val webDetached: Boolean get() = host.floatWeb?.floating == true

    /** Its placeholder in a card while the map card lives over home ("Detached window" chosen for it). */
    val mapHole by lazy { FrameLayout(host) }
    val mapDetached: Boolean get() = host.floatMap?.floating == true

    /** The web app's window was the last touched of the two (it is in front). */
    var webInFront = true

    private var pendingDetachWeb = false
    private var pendingDetachMap = false

    /**
     * Full screen with the vertical bar (#98): the card takes the bar's height, same top and same bottom
     * (on the left, the bar rises a little higher, under MG's fog light button). The screen margin shrinks
     * by the difference and the bar's margin grows as much, so the bar stays where it is.
     */
    private fun alignToBar() {
        val bar = host.findViewById<View>(R.id.dock) ?: return
        val root = host.b.root
        if (!Dock.vertical(host) || bar.height == 0 || host.columnsRow.height == 0) return
        val blp = bar.layoutParams as? LinearLayout.LayoutParams ?: return
        val a = IntArray(2).also { bar.getLocationInWindow(it) }[1]
        val r = IntArray(2).also { host.columnsRow.getLocationInWindow(it) }[1]
        val up = (r - a).coerceIn(0, root.paddingTop)
        val down = ((a + bar.height) - (r + host.columnsRow.height)).coerceIn(0, root.paddingBottom)
        Log.i("FullScreen", "bar $a..${a + bar.height}, cards $r..${r + host.columnsRow.height}: up $up, down $down")
        if (up == 0 && down == 0) return
        barMoved = true
        barAlign = intArrayOf(root.paddingTop, root.paddingBottom, blp.topMargin, blp.bottomMargin)
        root.setPadding(root.paddingLeft, root.paddingTop - up, root.paddingRight, root.paddingBottom - down)
        blp.topMargin += up
        blp.bottomMargin += down
        bar.layoutParams = blp
    }

    private fun unalignFromBar() {
        val m = barAlign ?: return
        barAlign = null
        barMoved = true
        val root = host.b.root
        root.setPadding(root.paddingLeft, m[0], root.paddingRight, m[1])
        val bar = host.findViewById<View>(R.id.dock) ?: return
        (bar.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.topMargin = m[2]
            it.bottomMargin = m[3]
            bar.layoutParams = it
        }
    }

    /**
     * Full screen map (issue #4): the other widgets disappear, the bar (vertical or bottom)
     * stays. HOME, a bar button or the same button bring the map back to its widget size.
     */
    fun setMapFullscreen(on: Boolean, web: Boolean = false) {
        if (host.simpleMode || on == (hiddenForMap != null)) return
        // The web page (#98), otherwise the map (or its app)
        val from: View = if (web) host.panels[Card.WEB] ?: return else host.panels[Card.MAP] ?: host.b.mapCard
        if (on && !host.isShown(if (web) Card.WEB else Card.MAP)) return
        if (on) {
            // Walk up from the card to the column row, hiding everything around it
            val hidden = mutableListOf<Pair<View, Int>>()
            val margins = mutableListOf<Pair<ViewGroup.MarginLayoutParams, Int>>()
            var child: View = from
            while (child !== host.columnsRow) {
                val parent = child.parent as? ViewGroup ?: break
                for (i in 0 until parent.childCount) {
                    val v = parent.getChildAt(i)
                    if (v !== child && v.visibility != View.GONE) {
                        hidden += v to v.visibility
                        v.visibility = View.GONE
                    }
                }
                // A place lower down its column (or further along its row): no gap before it in full screen
                val lp = child.layoutParams as? ViewGroup.MarginLayoutParams
                if (lp != null && lp.topMargin != 0) {
                    margins += lp to lp.topMargin
                    lp.topMargin = 0
                    child.layoutParams = lp
                }
                if (lp != null && host.slotLayout.rows && lp.leftMargin != 0 && parent !== host.columnsRow) {
                    leftMargins += lp to lp.leftMargin
                    lp.leftMargin = 0
                    child.layoutParams = lp
                }
                child = parent
            }
            hiddenForMap = hidden
            fullMargins = margins
            host.syncAspect169()
            alignToBar()
        } else {
            hiddenForMap?.forEach { (v, vis) -> v.visibility = vis }
            hiddenForMap = null
            fullMargins.forEach { (lp, m) -> lp.topMargin = m }
            fullMargins = emptyList()
            leftMargins.forEach { (lp, m) -> lp.leftMargin = m }
            leftMargins.clear()
            unalignFromBar()
            host.syncAspect169()
            host.columnsRow.requestLayout()
        }
        host.touchCoordinator.syncMapPan()
        // The card's top moves with the bar's (#98): an embedded page or app gets its layer again at the new place,
        // once the new size's surface is made (on the car, the layer stayed lower than the bar's top)
        if (barMoved) {
            barMoved = false
            host.b.root.postDelayed({
                if (web) host.webCard?.moved() else host.mapAppController.view?.let { EmbeddedApp.moved(it) }
            }, 600)
        }
        // App that sets its size at launch (wireless CarPlay MG4CPlay / DiPlay: the video stayed at
        // the map's size in full screen, #52): relaunch it at the new size
        if (host.mapAppController.component?.let { host.mapAppController.relaunchOnResize(it.packageName) } == true) {
            host.b.mapCard.post { host.mapAppController.rebuildMapApp() }
        }
    }

    /** The cards' area, in the content's coordinates: where the window may go, the bar left free. */
    private fun cardsArea(): Rect {
        val content = host.findViewById<View>(android.R.id.content)
        val a = IntArray(2).also { host.columnsRow.getLocationInWindow(it) }
        val c = IntArray(2).also { content.getLocationInWindow(it) }
        val l = a[0] - c[0]
        val t = a[1] - c[1]
        return Rect(l, t, l + host.columnsRow.width, t + host.columnsRow.height)
    }

    /**
     * The web app's panel where the edit mode's choice wants it: in its card (fixed full screen, as before), or over home
     * ([FloatWindow]) with a placeholder in its card, so that detaching it and putting it back never
     * takes the page off the window (it went on loading again, ~10 s of black on the car). The page starts again
     * only when the choice changes.
     */
    fun hostWeb() {
        val panel = webPanel ?: return
        val w = host.webCard ?: return
        val want = host.prefs.webFloat && !host.simpleMode
        if (want && host.floatWeb == null) {
            w.reset()
            host.floatWeb = FloatWindow(
                host, panel, webHole,
                bounds = { cardsArea() },
                onAttach = { attachWeb() },
                onMenu = { w.menu(onMove = { host.floatWeb?.startMoving() }) },
                onMoved = { w.moved() },
                keepAwake = { w.typing },
                cards = { host.frames.values.map { it.box } + listOfNotNull(host.dockView(), host.floatMap?.takeIf { it.floating }?.frameView) },
                onTouched = { host.floatMap?.front(false); host.floatWeb?.front(true); webInFront = true },
            ).also { it.open() }
            host.panels[Card.WEB] = webHole
        } else if (!want && host.floatWeb != null) {
            w.reset()
            host.floatWeb?.close()
            host.floatWeb = null
            host.prefs.webFloating = false
            (webHole.parent as? ViewGroup)?.removeView(webHole)
            host.panels[Card.WEB] = panel
        }
    }

    fun detachWhenLaidOut(n: Int, detach: () -> Unit) {
        host.columnsRow.postDelayed({
            if (host.currentPage != Dock.Page.HOME) {
                detach()
                return@postDelayed
            }
            if (host.columnsRow.width > 0 && host.columnsRow.height > 0) detach()
            else if (n < 20) detachWhenLaidOut(n + 1, detach)
        }, if (n == 0) 0L else 250L)
    }

    /**
     * The media card touched while MG4Dash's web app plays (#36: Radio Dash opened): its page. Its window over home when
     * it is detached, else its card brought to the front of its place as a swipe would; nothing if it is nowhere.
     */
    fun showWebPage() {
        val fw = host.floatWeb
        if (fw != null && fw.floating) {
            host.floatMap?.front(false)
            fw.front(true)
            webInFront = true
            return
        }
        val f = host.frames.values.firstOrNull { Card.WEB in it.cards }
        if (f == null) {
            Log.i("Media", "media card touched, web app playing: no web card on home")
            return
        }
        if (f.shown == Card.WEB) return
        f.current = Card.WEB
        HomeSlots.setCurrent(host.prefs, host.slotLayout, f.slot.id, Card.WEB)
        host.showFrame(f)
    }

    /** Double tap on the web app: it leaves its card for a window over home; its place shows its other cards meanwhile. */
    fun detachWeb() {
        if (host.currentPage != Dock.Page.HOME) {
            pendingDetachWeb = true
            return
        }
        pendingDetachWeb = false
        val fw = host.floatWeb ?: return
        if (fw.floating || CardsEditor.isOpen(host)) return
        setMapFullscreen(false)
        host.touchCoordinator.setAwake(null)
        host.prefs.webFloating = true
        fw.setFloating(true)
        // Just detached: in front of the other window, for its touches too
        host.floatMap?.front(false)
        fw.front(true)
        webInFront = true
        host.applySlots()
        host.webCard?.let {
            it.visibility = View.VISIBLE
            it.show()
        }
    }

    /** Back in its card (double tap on the window, the edit mode), shown there; its window's place is kept. */
    fun attachWeb() {
        val fw = host.floatWeb ?: return
        if (!fw.floating) return
        host.prefs.webFloating = false
        fw.setFloating(false)
        HomeSlots.load(host.prefs, host.slotLayout, host.unavailable()).slotOf(Card.WEB)?.let {
            HomeSlots.setCurrent(host.prefs, host.slotLayout, it, Card.WEB)
        }
        host.applySlots()
    }

    /** The map card (the map or the app shown in it) where the edit mode's choice wants it, as [hostWeb]. */
    fun hostMap() {
        val want = host.prefs.mapFloat && !host.simpleMode
        if (want && host.floatMap == null) {
            host.mapAppController.dropMapApp()
            host.floatMap = FloatWindow(
                host, host.b.mapCard, mapHole,
                bounds = { cardsArea() },
                onAttach = { attachMap() },
                onMenu = { mapMenu { host.floatMap?.startMoving() } },
                onMoved = { host.mapAppController.view?.let { EmbeddedApp.moved(it) } },
                keepAwake = { false },
                cards = { host.frames.values.map { it.box } + listOfNotNull(host.dockView(), host.floatWeb?.takeIf { it.floating }?.frameView) },
                savedRect = { host.prefs.mapFloatRect },
                keepRect = { host.prefs.mapFloatRect = it },
                onTouched = { host.floatWeb?.front(false); host.floatMap?.front(true); webInFront = false },
            ).also { it.open() }
            host.panels[Card.MAP] = mapHole
        } else if (!want && host.floatMap != null) {
            host.mapAppController.dropMapApp()
            host.floatMap?.close()
            host.floatMap = null
            host.prefs.mapFloating = false
            (mapHole.parent as? ViewGroup)?.removeView(mapHole)
            host.panels[Card.MAP] = host.b.mapCard
        }
    }

    /** Double tap on the map card: a window over home, as the web app; its place shows its other cards meanwhile. */
    fun detachMap() {
        if (host.currentPage != Dock.Page.HOME) {
            pendingDetachMap = true
            return
        }
        pendingDetachMap = false
        val fw = host.floatMap ?: return
        if (fw.floating || CardsEditor.isOpen(host)) return
        setMapFullscreen(false)
        host.touchCoordinator.setAwake(null)
        host.prefs.mapFloating = true
        fw.setFloating(true)
        host.floatWeb?.front(false)
        fw.front(true)
        webInFront = false
        host.applySlots()
        host.touchCoordinator.syncMapPan()
        host.cardShown(Card.MAP, true)
    }

    /** Back in its card; its window's place is kept. */
    fun attachMap() {
        val fw = host.floatMap ?: return
        if (!fw.floating) return
        host.prefs.mapFloating = false
        fw.setFloating(false)
        fw.front(false)
        host.touchCoordinator.syncMapPan()
        HomeSlots.load(host.prefs, host.slotLayout, host.unavailable()).slotOf(Card.MAP)?.let {
            HomeSlots.setCurrent(host.prefs, host.slotLayout, it, Card.MAP)
        }
        host.applySlots()
    }

    /**
     * Long press on the map card (#98), as on the web app: Back (to the app shown), Move / resize when detached
     * ([onMove]), then what it shows: the OpenStreetMap map or one of the last 3 apps chosen, the one shown ticked
     * (touched again: it starts again), and Other app…, the edit mode's app picker.
     */
    fun mapMenu(onMove: (() -> Unit)?) {
        val cn = host.prefs.mapApp?.let { ComponentName.unflattenFromString(it) }
        fun changed() {
            if (mapDetached) host.mapAppController.applyMapApp(true) else host.mapAppController.refreshMap()
        }
        fun use(target: ComponentName?) {
            Log.i("MapApp", "menu: ${target?.packageName ?: "OpenStreetMap"}")
            host.prefs.mapApp = target?.flattenToString()
            changed()
        }
        val rows = mutableListOf<CardMenu.Row>()
        val view = host.mapAppController.view
        if (cn != null && view != null) rows += CardMenu.Row("←", host.getString(R.string.wc_web_back), null, false) {
            EmbeddedApp.back(view)
        }
        if (onMove != null) rows += CardMenu.Row("✥", host.getString(R.string.wc_web_move), null, false) { onMove() }
        rows += CardMenu.Row(if (cn == null) "◉" else "○", host.getString(R.string.map_app_osm), null, cn == null, settings = { host.mapOptions() }) {
            if (cn == null) host.mapCard.recenter(LocationRepo.location.value) else use(null)
        }
        host.prefs.mapAppsRecent.mapNotNull { ComponentName.unflattenFromString(it) }.filter { host.mapAppController.mapAppInstalled(it) }.forEach { c ->
            val on = c == cn
            rows += CardMenu.Row(if (on) "◉" else "○", Shortcuts.appLabel(host, c), null, on) {
                if (on) {
                    Log.i("MapApp", "menu: ${c.packageName} again")
                    host.mapAppController.rebuildMapApp()
                } else use(c)
            }
        }
        rows += CardMenu.Row("＋", host.getString(R.string.wc_other_app), null, false) {
            Shortcuts.pickApp(host, host.getString(R.string.map_app_pick), host.getString(R.string.map_app_osm)) { picked -> use(picked) }
        }
        CardMenu.show(host, rows, host.getString(Card.MAP.label))
    }

    fun onLeaveHome() {
        setMapFullscreen(false)
        host.floatWeb?.setHostVisible(false)
        host.floatMap?.setHostVisible(false)
    }

    fun onRestoreHomeOverlays() {
        host.floatWeb?.setHostVisible(true)
        host.floatMap?.setHostVisible(true)
        if (pendingDetachWeb && host.currentPage == Dock.Page.HOME) detachWhenLaidOut(0) { detachWeb() }
        if (pendingDetachMap && host.currentPage == Dock.Page.HOME) detachWhenLaidOut(0) { detachMap() }
    }
}
