package app.mg4dash.home

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.mg4dash.MainActivity
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.ui.ConnectionRow
import app.mg4dash.ui.Dock
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Card

/** Manages the connection icon bar, fog-light inset padding and map info/banner placement. */
internal class HomeConnectionsHost(private val host: MainActivity) {

    /** The frame whose cards make room at their top for the connection bar (a place other than the weather's). */
    var connFrame: MainActivity.SlotFrame? = null
    /** Height of the bar's line (its icons and their frame). */
    val connBarDp = 34
    /** Each card's own top padding, before the bar's room is added. */
    private val baseTopPad = HashMap<View, Int>()
    private val basePad = HashMap<View, Int>()

    /** Connection icons (#86): at the top right of the weather, to the right of the city; they follow the weather card shown. */
    fun setupConnections() {
        HomeSlots.migrateConnections(host.prefs)
        if (!host.prefs.connectionIcons) return
        host.connections = ConnectionRow(host)
        placeConnections()
    }

    fun clearBeforeApplySlots() {
        connFrame?.let { reserveConnections(it, false); connFrame = null }
    }

    /**
     * Connection icons (#86): in the weather by default (to the right of the city, following the weather card shown),
     * or at the top of the place chosen in the edit mode (17/11): centred, at the height of the weather's line.
     * The bar belongs to the place: every card shown there in turn makes room for it inside, its frame unchanged.
     * Hidden when chosen so.
     */
    fun placeConnections() {
        val row = host.connections ?: return
        val choice = if (host.simpleMode) null else HomeSlots.connectionsChoice(host.prefs, host.slotLayout)
        val slotId = choice?.let { HomeSlots.connectionsSlot(it, HomeSlots.load(host.prefs, host.slotLayout, host.unavailable())) }
        val f = slotId?.let { host.frames[it] }
        // In the weather (default, or the place chosen showing the weather now): to the right of the city
        val inWeather = choice == null || (f != null && (f.shown == Card.HOURLY || f.shown == Card.DAILY))
        val strip = if (inWeather || choice == HomeSlots.CONN_NONE) null else f
        if (connFrame != null && connFrame !== strip) {
            reserveConnections(connFrame!!, false)
            connFrame = null
        }
        when {
            choice == HomeSlots.CONN_NONE || (choice != null && f == null) -> (row.parent as? ViewGroup)?.removeView(row)
            // On the weather shown: at the top of its place as on the other cards, over the weather, which keeps its
            // whole height (19/11: its layout leaves that room); no weather shown, no bar
            inWeather -> {
                val card = listOf(Card.HOURLY, Card.DAILY).firstOrNull { host.isShown(it) }
                val wf = card?.let { host.frameOf(it) }
                if (wf == null) (row.parent as? ViewGroup)?.removeView(row) else attachConnections(row, wf)
            }
            strip != null -> {
                attachConnections(row, strip)
                reserveConnections(strip, true)
                connFrame = strip
            }
        }
        // A station logo on the right of the media card starts below the bar there (#230)
        host.mediaStyle?.bar = if (connFrame?.fill == HomeSlots.Fill.Media && row.parent != null) row else null
        // The energy card's charge line follows the bar (#29)
        host.energyPresenter.placeChargeOnBar(VehicleState.isPlugged(CarBridge.state.value.chargeStatus))
    }

    /** The bar at the top of [f]'s place, centred: the same place, size and margin on every card. */
    private fun attachConnections(row: View, f: MainActivity.SlotFrame) {
        if (row.parent !== f.box) {
            (row.parent as? ViewGroup)?.removeView(row)
            f.box.addView(
                row,
                FrameLayout.LayoutParams(-2, host.dp(connBarDp), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                    .apply { topMargin = host.resources.getDimensionPixelSize(R.dimen.panel_pad) },
            )
        }
        row.bringToFront()
    }

    /**
     * The content of [f]'s cards starts below the bar ([on]) or where it was: a top padding inside each card, so the
     * cards keep their frame (17/11: the places do not move).
     */
    fun reserveConnections(f: MainActivity.SlotFrame, on: Boolean) {
        val room = host.resources.getDimensionPixelSize(R.dimen.panel_pad) + host.dp(connBarDp + 6)
        // The media keeps its whole frame: the bar sits over the top of its cover, in the middle, clear of its title on the left
        val views = f.cards.mapNotNull { host.panels[it] }
        views.forEach { v ->
            val base = baseTopPad.getOrPut(v) { v.paddingTop }
            val top = if (on) maxOf(base, room) else base
            if (v.paddingTop != top) v.setPadding(v.paddingLeft, top, v.paddingRight, v.paddingBottom)
        }
    }

    private fun topLeftFrame(): MainActivity.SlotFrame? =
        host.slotLayout.lines.firstOrNull()?.slots?.firstOrNull()?.let { host.frames[it.id] }

    /**
     * MG's fog light button covers the top left corner (#38): what the top left place shows leaves room
     * for it, unless the vertical bar is there.
     */
    fun applyFog() {
        val tl = topLeftFrame()
        // The vertical bar takes the button's place only on the left; on the right (right-hand drive, #108) the button
        // still sits in the top left corner, over the top left place
        // The shortcuts menu hides the button: no room to keep
        val fog = if (!Dock.fogShown(host) || Dock.fogOnBar(Dock.vertical(host), Dock.rightSide(host))) 0 else host.dp(64)
        (host.b.climHeader.getChildAt(0).layoutParams as LinearLayout.LayoutParams).leftMargin =
            if (tl != null && Card.CLIMATE in tl.cards) fog else 0
        host.weathers.forEach { (c, w) -> w.setLeftInset(if (tl != null && c in tl.cards) fog else 0) }
        fun pad(v: View, on: Boolean) {
            val base = basePad.getOrPut(v) { v.paddingLeft }
            v.setPadding(if (on) maxOf(base, fog) else base, v.paddingTop, v.paddingRight, v.paddingBottom)
        }
        listOf(
            Card.ENERGY, Card.TRIP, Card.POWER, Card.PHONE, Card.CONSUMPTION,
            Card.SHORTCUTS, Card.WEB, Card.TRIPS, Card.DRIVING, Card.RADAR, Card.NAV,
        ).forEach { c ->
            host.panels[c]?.let { pad(it, tl != null && c in tl.cards) }
        }
        // The media card keeps its full width (15/11, #118): its cover goes to the edge, under the button if any
        pad(host.b.mediaCard, false)
    }

    /** Speed and guidance banner of the map: at the top left on the tall map of the Map layout (#6), otherwise at the bottom left. */
    fun placeMapInfo() {
        val f = host.frameOf(Card.MAP)
        val top = host.mapLayout && f?.slot?.size?.form.let { it == HomeSlots.Size.TALL || it == HomeSlots.Size.LARGE }
        val pill = host.b.mapSpeed.parent as View
        (pill.layoutParams as FrameLayout.LayoutParams).gravity =
            if (top) Gravity.TOP or Gravity.START else Gravity.BOTTOM or Gravity.LEFT
        pill.requestLayout()
        host.navBanner?.let { nb ->
            (nb.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                val fog = Dock.fogShown(host) && !Dock.fogOnBar(Dock.vertical(host), Dock.rightSide(host))
                lp.topMargin = host.dp(if (top) 76 else 12)
                lp.leftMargin = if (f != null && f === topLeftFrame() && fog) host.dp(64) else host.dp(12)
                nb.layoutParams = lp
            }
        }
    }
}
