package app.mg4dash.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.util.TypedValue
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.system.Apps
import app.mg4dash.system.Log
import app.mg4dash.system.Projection

/** Secondary-map tile service endpoint (Android Auto via MG4Link, or CarPlay via MG4Play). */
enum class ProjectionTileEndpoint(
    val packageName: String,
    val action: String,
    val descriptor: String,
    val clientDescriptor: String,
    val logName: String,
) {
    ANDROID_AUTO(
        packageName = ProjectionTileCard.PACKAGE,
        action = ProjectionTileCard.ACTION,
        descriptor = ProjectionTileCard.DESCRIPTOR,
        clientDescriptor = ProjectionTileCard.CLIENT_DESCRIPTOR,
        logName = "MG4Link",
    ),
    CARPLAY(
        packageName = ProjectionTileCard.CARPLAY_PACKAGE,
        action = ProjectionTileCard.CARPLAY_ACTION,
        descriptor = ProjectionTileCard.CARPLAY_DESCRIPTOR,
        clientDescriptor = ProjectionTileCard.CARPLAY_CLIENT_DESCRIPTOR,
        logName = "MG4Play",
    ),
}

/** Pure selector choosing between MG4Link (Android Auto) and MG4Play (CarPlay) tile endpoints. */
object ProjectionTileEndpointPolicy {
    fun select(
        active: Projection.Kind,
        carPlayTileAvailable: Boolean,
        androidAutoTileAvailable: Boolean,
    ): ProjectionTileEndpoint = when {
        active == Projection.Kind.CARPLAY && carPlayTileAvailable -> ProjectionTileEndpoint.CARPLAY
        active == Projection.Kind.ANDROID_AUTO -> ProjectionTileEndpoint.ANDROID_AUTO
        active == Projection.Kind.NONE && carPlayTileAvailable && !androidAutoTileAvailable -> ProjectionTileEndpoint.CARPLAY
        else -> ProjectionTileEndpoint.ANDROID_AUTO
    }
}

/**
 * The projection map tile card (MG4Link #82, MG4Play CarPlay): the phone's secondary Android Auto or CarPlay map,
 * drawn by MG4Link or MG4Play on this card's surface while its own projection screen is not in front. A manual card,
 * in any place. No touch on the picture: a touch opens the active projection full screen, as the bar's projection
 * button does.
 *
 * Contract with MG4Link / MG4Play (checked by ProjectionTileContractTest & ProjectionTileCarPlayTest), raw binder, no AIDL:
 * - Services: [ACTION] in [PACKAGE] (MG4Link) and [CARPLAY_ACTION] in [CARPLAY_PACKAGE] (MG4Play), exact same wire format.
 * - ATTACH ([ATTACH], synchronous, endpoint descriptor): the int 1 then the surface (0 without one), our [client] binder,
 *   then the card's surface width and height in px, exactly, nothing else. Answer: an int, 1 when a picture is drawn
 *   at once, 0 when none yet.
 * - DETACH ([DETACH], synchronous): before the surface goes (surfaceDestroyed) or before switching endpoints, so nothing
 *   draws on it any more.
 * - Callback ([CLIENT_STATE], one-way, endpoint client descriptor): showing, width, height. Showing 1: the picture is
 *   there; 0: lost for good. Its size is only logged: it never resizes nor re-attaches. Ignored while not attached or
 *   when coming from a stale endpoint.
 * - Why there is no picture (#164, 03/12): an int more, at the very end, read only when present (older MG4Link: 0).
 *   The 4th int of the callback, the 2nd of ATTACH's answer. [REASON_NONE], [REASON_CLUSTER], [REASON_OFF],
 *   [REASON_NO_MAP]; any other value counts as none. With no picture, the face's line says it.
 * - Nothing is resized here: the surface fills the card (MATCH_PARENT), no fixed buffer size, no transform.
 * - Attached again: a surface created again (moved to another place) attaches by itself; a surface resized in place
 *   attaches again once after [RESIZE_MS]; the binding dead (service updated or force-stopped) binds again after [REBIND_MS].
 * - One tile at a time; the service takes its surface back by itself if MG4Dash dies.
 *
 * Three looks (29/11): PICTURE, nothing over the surface but the alerter's bubble when asked for (21/12); WAIT, an
 * opaque cover over it (the tile service does not clear the surface: a frozen frame or black would show); FACE, the
 * cover with Android Auto's or CarPlay's icon, name and a line. The service's last word ([linkShowing], kept across
 * the home screen's rebuilds) chooses them: the card's own DETACH never shows the face, so it does not flash at every
 * return to the home screen.
 */
class ProjectionTileCard(context: Context) : FrameLayout(context), app.mg4dash.cards.HomeCard {
    override val card = HomeSlots.Card.AA
    override val view: View get() = this

    companion object {
        private const val TAG = "AaTile"
        const val PACKAGE = "com.allgo.app.androidauto"
        const val ACTION = "com.allgo.app.androidauto.PROJECTION_TILE"
        const val DESCRIPTOR = "com.allgo.app.androidauto.IProjectionTile"
        const val CLIENT_DESCRIPTOR = "com.allgo.app.androidauto.IProjectionTileClient"
        const val CARPLAY_PACKAGE = "com.allgo.carplay.service"
        const val CARPLAY_ACTION = "com.allgo.carplay.service.PROJECTION_TILE"
        const val CARPLAY_DESCRIPTOR = "com.allgo.carplay.service.IProjectionTile"
        const val CARPLAY_CLIENT_DESCRIPTOR = "com.allgo.carplay.service.IProjectionTileClient"
        const val ATTACH = 1
        const val DETACH = 2
        const val CLIENT_STATE = 1
        /** No reason given: the usual line. */
        const val REASON_NONE = 0
        /** The extra map is on but goes to the cluster. */
        const val REASON_CLUSTER = 1
        /** The extra map is off. */
        const val REASON_OFF = 2
        /** The extra map goes to another app, but the phone sent none 8 s after it was declared. */
        const val REASON_NO_MAP = 3

        /**
         * The int after the others when there is one (MG4Link / MG4Play with reasons; unknown values count as none),
         * else null: an older MG4Link, without reasons.
         */
        internal fun readReason(p: Parcel): Int? = if (p.dataAvail() >= 4) p.readInt().takeIf { it in REASON_CLUSTER..REASON_NO_MAP } ?: REASON_NONE else null

        /** The face's line for a reason (Android Auto default overload kept for existing contract tests). */
        internal fun reasonText(reason: Int?): Int = reasonText(reason, ProjectionTileEndpoint.ANDROID_AUTO)

        /** The face's line for a reason and tile endpoint. */
        internal fun reasonText(reason: Int?, endpoint: ProjectionTileEndpoint): Int =
            if (endpoint == ProjectionTileEndpoint.CARPLAY) when (reason) {
                REASON_CLUSTER -> R.string.cp_tile_cluster
                REASON_OFF -> R.string.cp_tile_off
                REASON_NO_MAP -> R.string.cp_tile_no_map
                else -> R.string.cp_tile_waiting
            } else when (reason) {
                REASON_CLUSTER -> R.string.aa_tile_cluster
                REASON_OFF -> R.string.aa_tile_off
                REASON_NO_MAP -> R.string.aa_tile_no_map
                else -> R.string.aa_tile_waiting
            }

        internal fun needsText(endpoint: ProjectionTileEndpoint): Int =
            if (endpoint == ProjectionTileEndpoint.CARPLAY) R.string.cp_tile_needs else R.string.aa_tile_needs

        internal fun endpointTitle(endpoint: ProjectionTileEndpoint): Int =
            if (endpoint == ProjectionTileEndpoint.CARPLAY) R.string.dock_cp else R.string.wc_aa

        internal fun endpointIcon(endpoint: ProjectionTileEndpoint): Int =
            if (endpoint == ProjectionTileEndpoint.CARPLAY) R.drawable.ic_projection else R.drawable.ic_sc_aa

        /** Wait before attaching again at a new size, the card resized in place. */
        const val RESIZE_MS = 300L
        /** Wait before binding again after the tile service was stopped for good (its update, a force stop). */
        const val REBIND_MS = 1_500L
        /** Longest the cover waits for the tile service's word after the card shows again; then the face. */
        const val WAIT_MS = 1_500L

        /** Endpoint that reported [linkShowing] = true (null when set directly by tests or when false). */
        @Volatile private var linkShowingEndpoint: ProjectionTileEndpoint? = null

        /**
         * The tile service's last word: it has a picture (true) or not. Kept here, the home screen builds a new card
         * each time it is built again. Changed only by the service's answers and callbacks, and by its service lost.
         * Main thread.
         */
        @Volatile internal var linkShowing = false
            set(value) {
                field = value
                if (!value) linkShowingEndpoint = null
            }

        /** The frames Android Auto's main picture comes in (MG4Link's video codec), landscape or portrait. */
        private val MAIN_FRAMES = listOf(800 to 480, 1280 to 720, 1920 to 1080, 2560 to 1440, 3840 to 2160)

        /**
         * An older MG4Link sends Android Auto's whole main picture instead of the extra map (#164): it reports one of the
         * main picture's codec frames, not the card's size. The extra map has the card's size (or the previous card's
         * while the phone reconnects), never a codec frame. Shown as it is, the main picture is cut to the card: the
         * face instead, with [REASON_NO_MAP]'s line. Only without a reason: a MG4Link with reasons never sends it, and
         * while the phone reconnects at a new size its map of the previous size (1280 × 720 when none was known yet)
         * stays shown.
         */
        internal fun mainPicture(w: Int, h: Int, sentW: Int, sentH: Int): Boolean =
            w > 0 && h > 0 && (w != sentW || h != sentH) && MAIN_FRAMES.any { (a, b) -> (w == a && h == b) || (w == b && h == a) }

        /**
         * ATTACH's arguments: the surface (1 then the surface, or 0), our binder, then the tile's size in px
         * (MG4Link 070b1829: it draws the reduced map and guidance at the tile's shape, from the next connection).
         */
        internal fun attachParcel(data: Parcel, s: android.view.Surface?, client: IBinder, width: Int, height: Int) =
            attachParcel(data, s, client, width, height, DESCRIPTOR)

        /** ATTACH's arguments for a specific endpoint [descriptor] (MG4Link or MG4Play). */
        internal fun attachParcel(
            data: Parcel,
            s: android.view.Surface?,
            client: IBinder,
            width: Int,
            height: Int,
            descriptor: String,
        ) {
            data.writeInterfaceToken(descriptor)
            if (s != null) { data.writeInt(1); s.writeToParcel(data, 0) } else data.writeInt(0)
            data.writeStrongBinder(client)
            data.writeInt(width); data.writeInt(height)
        }
    }

    /** What the card shows over its surface. */
    enum class Look { PICTURE, WAIT, FACE }

    /** Currently targeted tile endpoint (MG4Link or MG4Play). */
    @Volatile internal var endpoint: ProjectionTileEndpoint = resolveEndpoint()
        private set

    /** Incremented on every unbind/switch/disconnect so queued callbacks from an older binding are ignored. */
    @Volatile private var bindGen: Int = 0

    /** The size sent with the last ATTACH. */
    private var sentW = 0
    private var sentH = 0

    /** A SurfaceView: a TextureView stays black on SWI68. */
    private val surface = SurfaceView(context)
    /** The opaque cover over the surface (WAIT and FACE): the panel's colour, opaque, as the windows' ground. */
    private val cover = FrameLayout(context).apply { setBackgroundColor(Themes.color(context, R.color.panel) or 0xFF000000.toInt()) }
    /** The card's own face, on the cover: Android Auto's or CarPlay's icon, its name and a line. */
    private val placeholder = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        setPadding(dp(16), dp(12), dp(16), dp(12))
    }
    private val icon = ImageView(context).apply {
        setColorFilter(Themes.color(context, R.color.text_value))
    }
    private val title = TextView(context).apply {
        setTextColor(Themes.color(context, R.color.text_value))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f); gravity = Gravity.CENTER
    }
    private val message = TextView(context).apply {
        setTextColor(Themes.color(context, R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); gravity = Gravity.CENTER
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** The speed and the camera zone over the picture (the alerter's option), above the cover's place. */
    private val bubble = app.mg4dash.radar.SpeedBubble(context)

    /** The main thread's handler: works also before the card is in a window. */
    private val main = android.os.Handler(Looper.getMainLooper())

    /** Shown on screen: the tile service is wanted. */
    private var wanted = false

    /** The look now. */
    var look = Look.FACE
        private set
    /** Told at each look (the Simple home shows something else while there is no picture). */
    var onLook: ((Look) -> Unit)? = null

    private fun resolveEndpoint(): ProjectionTileEndpoint = ProjectionTileEndpointPolicy.select(
        active = Projection.active,
        carPlayTileAvailable = hasTileService(ProjectionTileEndpoint.CARPLAY),
        androidAutoTileAvailable = hasTileService(ProjectionTileEndpoint.ANDROID_AUTO),
    )

    private fun hasTileService(ep: ProjectionTileEndpoint): Boolean = try {
        context.packageManager.resolveService(Intent(ep.action).setPackage(ep.packageName), 0) != null
    } catch (_: Exception) { false }

    private fun hasRecentPicture(): Boolean =
        linkShowing && (linkShowingEndpoint == null || linkShowingEndpoint == endpoint)

    private fun applyFace(ep: ProjectionTileEndpoint) {
        icon.setImageResource(endpointIcon(ep))
        title.text = context.getString(endpointTitle(ep))
        message.text = context.getString(reasonText(REASON_NONE, ep))
    }

    private fun show(l: Look) {
        look = l
        cover.visibility = if (l == Look.PICTURE) View.GONE else View.VISIBLE
        placeholder.visibility = if (l == Look.FACE) View.VISIBLE else View.INVISIBLE
        bubble.follow(wanted && l == Look.PICTURE)
        onLook?.invoke(l)
    }

    init {
        // The tile service draws at the tile's own shape: the picture fills the card
        clipChildren = true
        addView(surface, LayoutParams(-1, -1, Gravity.CENTER))
        placeholder.addView(icon, LinearLayout.LayoutParams(dp(64), dp(64)))
        placeholder.addView(title, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        placeholder.addView(message, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        applyFace(endpoint)
        cover.addView(placeholder, LayoutParams(-1, -1))
        addView(cover, LayoutParams(-1, -1))
        addView(bubble, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.LEFT).apply {
            leftMargin = dp(app.mg4dash.radar.SpeedBubble.LEFT); bottomMargin = dp(app.mg4dash.radar.SpeedBubble.BOTTOM)
        })
        // Before any answer no picture can show: covered while the tile service last had one, the face otherwise
        show(if (hasRecentPicture()) Look.WAIT else Look.FACE)
        // No touch on the picture: the active projection full screen
        setOnClickListener {
            (context as? Activity)?.let {
                Dock.openProjection(it, preferred = if (endpoint == ProjectionTileEndpoint.CARPLAY) Apps.CARPLAY else null)
            }
        }
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) { ready = true; attach() }
            // Resized in place (29/11, contract with MG4Link / MG4Play): attached again with the new size after a short
            // wait, never because of the service's callback
            override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hgt: Int) = resized(w, hgt)
            override fun surfaceDestroyed(h: SurfaceHolder) { ready = false; main.removeCallbacks(reattachRun); detach() }
        })
    }

    /** Creates a per-attachment callback binder capturing its endpoint and generation immutably. */
    private fun newClient(ep: ProjectionTileEndpoint, gen: Int): Binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != CLIENT_STATE) return super.onTransact(code, data, reply, flags)
            // Another descriptor: not this attachment's tile client call, ignored
            try { data.enforceInterface(ep.clientDescriptor) } catch (e: SecurityException) {
                Log.w(TAG, "client call ignored (${ep.logName}): ${e.message}")
                return true
            }
            val on = data.readInt() != 0; val w = data.readInt(); val h = data.readInt(); val reason = readReason(data)
            Log.i(TAG, "${ep.logName}: showing $on, ${w}x$h, reason $reason")
            main.post {
                // A late one after our DETACH, resize re-attach, or endpoint switch must not change the active state
                if (attached && endpoint == ep && bindGen == gen) state(on, w, h, reason)
                else Log.i(TAG, "${ep.logName}: showing $on ignored, not attached")
            }
            return true
        }
    }

    /** Tile service's word: the picture is on the tile (showing) or not, and its size. One-way, on a binder thread. */
    private var client: Binder = newClient(endpoint, bindGen)

    private var service: IBinder? = null
    private var bound = false
    private var ready = false
    private var attached = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, b: IBinder?) {
            if (!bound) return
            if (name != null && name.packageName != endpoint.packageName) {
                Log.i(TAG, "stale service connected ignored: ${name.packageName} (want ${endpoint.packageName})")
                return
            }
            service = b; attach()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            // After our own unbind (hidden), or before this binding connected: not service lost, its word stays
            if (!bound || service == null) return
            if (name != null && name.packageName != endpoint.packageName) return
            bindGen++
            service = null; attached = false; state(false, 0, 0)
        }
        // Service updated or force-stopped (29/11): the binding is gone for good, bound again a moment later
        override fun onBindingDied(name: ComponentName?) {
            if (!bound) return
            if (name != null && name.packageName != endpoint.packageName) return
            Log.i(TAG, "binding died (${endpoint.logName}): bound again"); rebind()
        }
        override fun onNullBinding(name: ComponentName?) {
            if (!bound) return
            if (name != null && name.packageName != endpoint.packageName) return
            Log.i(TAG, "null binding (${endpoint.logName}): bound again"); rebind()
        }
    }

    private val rebindRun = Runnable {
        if (!wanted) return@Runnable
        bindGen++
        try { context.unbindService(connection) } catch (_: Exception) {}
        bound = false; service = null; attached = false
        val desired = resolveEndpoint()
        if (desired != endpoint) {
            endpoint = desired
            applyFace(desired)
        }
        bind()
    }

    /** Unbound, then bound again after [REBIND_MS]: the new connection attaches the surface again with its exact size. */
    private fun rebind() {
        bindGen++
        service = null; attached = false; state(false, 0, 0)
        main.removeCallbacks(rebindRun); main.postDelayed(rebindRun, REBIND_MS)
    }

    /** No word from the tile service [WAIT_MS] after the card showed again: no picture, the face. */
    private val waitRun = Runnable {
        if (look != Look.WAIT) return@Runnable
        Log.i(TAG, "no word from ${endpoint.logName} after $WAIT_MS ms: the face")
        linkShowing = false
        show(Look.FACE)
    }

    private val syncEndpointRun = Runnable { syncEndpoint() }
    private val projectionListener: (Projection.Kind) -> Unit = {
        if (Looper.myLooper() == Looper.getMainLooper()) syncEndpoint()
        else {
            main.removeCallbacks(syncEndpointRun)
            main.post(syncEndpointRun)
        }
    }

    private fun syncEndpoint() {
        if (!wanted) return
        val desired = resolveEndpoint()
        if (desired == endpoint) return
        switchEndpoint(desired)
    }

    private fun switchEndpoint(desired: ProjectionTileEndpoint) {
        val prev = endpoint
        Log.i(TAG, "switching tile endpoint: ${prev.logName} → ${desired.logName}")
        main.removeCallbacks(rebindRun)
        main.removeCallbacks(reattachRun)
        main.removeCallbacks(waitRun)
        bindGen++
        detach()
        if (bound) {
            try { context.unbindService(connection) } catch (_: Exception) {}
            bound = false
        }
        service = null
        attached = false
        endpoint = desired
        bindGen++
        linkShowing = false
        applyFace(desired)
        show(Look.FACE)
        if (wanted) bind()
    }

    private fun bind() {
        if (bound) return
        val ep = endpoint
        bound = try {
            context.bindService(Intent(ep.action).setPackage(ep.packageName), connection, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) { Log.w(TAG, "bind refused (${ep.logName}): ${e.message}"); false }
        // No tile service: MG4Link / MG4Play missing or too old
        if (!bound) { state(false, 0, 0); message.text = context.getString(needsText(ep)) }
    }

    override fun shown(on: Boolean) {
        wanted = on
        bubble.follow(on && look == Look.PICTURE)
        // The surface itself hidden with the card (30/11): on Android 9 a SurfaceView follows only its own visibility,
        // not its parents', so a hidden card's surface stayed under MG4Dash's window, at the same place as the card shown
        // in its stead (the App card's app came through the Android Auto card's picture). Hidden, its surface goes
        // (surfaceDestroyed detaches); shown, it comes back (surfaceCreated attaches)
        surface.visibility = if (on) View.VISIBLE else View.INVISIBLE
        if (on) {
            Projection.addListener(projectionListener)
            val desired = resolveEndpoint()
            if (desired != endpoint) {
                if (bound) {
                    switchEndpoint(desired)
                    return
                }
                endpoint = desired
                applyFace(desired)
            }
            if (!bound) {
                // Covered while the tile service last had a picture, at most [WAIT_MS] without its word; the face otherwise
                main.removeCallbacks(waitRun)
                if (hasRecentPicture()) { show(Look.WAIT); main.postDelayed(waitRun, WAIT_MS) } else show(Look.FACE)
                bind()
            }
        } else {
            Projection.removeListener(projectionListener)
            main.removeCallbacks(syncEndpointRun)
            main.removeCallbacks(rebindRun)
            main.removeCallbacks(reattachRun)
            // Never while hidden
            main.removeCallbacks(waitRun)
            if (bound) {
                bindGen++
                detach()
                try { context.unbindService(connection) } catch (_: Exception) {}
                bound = false; service = null
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (wanted) {
            Projection.addListener(projectionListener)
            syncEndpoint()
        }
    }

    override fun onDetachedFromWindow() {
        Projection.removeListener(projectionListener)
        main.removeCallbacks(syncEndpointRun)
        super.onDetachedFromWindow()
    }

    /** The surface given to the active tile service, once both are there. */
    private fun attach() {
        val s = service ?: return
        if (!ready || attached) return
        val ep = endpoint
        val gen = ++bindGen
        val attachClient = newClient(ep, gen)
        client = attachClient
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        try {
            // As in 1.8.1-beta3: the surface's frame, else the view's size
            val frame = surface.holder.surfaceFrame
            sentW = frame?.width()?.takeIf { it > 0 } ?: surface.width
            sentH = frame?.height()?.takeIf { it > 0 } ?: surface.height
            attachParcel(data, surface.holder.surface, attachClient, sentW, sentH, ep.descriptor)
            if (!s.transact(ATTACH, data, reply, 0)) {
                Log.w(TAG, "attach rejected (${ep.logName})")
                state(false, 0, 0)
                return
            }
            // A raw answer (no exception header): 1 when the service has a picture and draws it at once
            attached = true
            val answer = reply.readInt(); val reason = readReason(reply)
            Log.i(TAG, "attached (${ep.logName}) at ${sentW}x$sentH, answer $answer, reason $reason")
            state(answer == 1, 0, 0, reason)
        } catch (e: Exception) {
            Log.w(TAG, "attach failed (${ep.logName}): ${e.message}")
        } finally { data.recycle(); reply.recycle() }
    }

    /** The surface taken back before it goes (the tile service must stop drawing on it first). Changes no look. */
    private fun detach() {
        val s = service ?: return
        if (!attached) return
        attached = false
        bindGen++
        val ep = endpoint
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(ep.descriptor)
            s.transact(DETACH, data, reply, 0)
            reply.readInt()
        } catch (e: Exception) {
            Log.w(TAG, "detach failed (${ep.logName}): ${e.message}")
        } finally { data.recycle(); reply.recycle() }
    }

    /**
     * The tile service's word, the single entry for it: its answer to ATTACH, its callback, or its service lost (false).
     * It is kept in [linkShowing] and sets the look at once: the picture, or the face.
     */
    internal fun state(on: Boolean, w: Int, h: Int, reason: Int? = null) {
        val ep = endpoint
        linkShowing = on
        if (on) linkShowingEndpoint = ep
        main.removeCallbacks(waitRun)
        // Shown as it comes (29/11): MG4Dash asks for exactly its card's size, the tile service sends a picture of
        // exactly that size; nothing resized here
        if (on && w > 0 && h > 0 && (w != sentW || h != sentH)) Log.w(TAG, "${ep.logName} draws ${w}x$h, the card asked ${sentW}x$sentH")
        // An older MG4Link's whole main picture instead of the extra map: the face, not a cut picture
        val main = ep == ProjectionTileEndpoint.ANDROID_AUTO && on && reason == null && mainPicture(w, h, sentW, sentH)
        if (main) Log.w(TAG, "MG4Link sends the main picture ${w}x$h, not the extra map: the face")
        val why = if (main) REASON_NO_MAP else if (on) REASON_NONE else reason
        message.text = context.getString(reasonText(why, ep))
        show(if (on && !main) Look.PICTURE else Look.FACE)
    }

    private var pendingW = 0
    private var pendingH = 0
    private val reattachRun = Runnable {
        if (!attached || !ready || (pendingW == sentW && pendingH == sentH)) return@Runnable
        Log.i(TAG, "resized to ${pendingW}x$pendingH: attached again")
        detach(); attach()
    }

    /** The surface at a new size: DETACH then ATTACH after [RESIZE_MS] when it differs from the size last sent. */
    internal fun resized(w: Int, h: Int) {
        pendingW = w; pendingH = h
        main.removeCallbacks(reattachRun)
        if (!attached || w <= 0 || h <= 0 || (w == sentW && h == sentH)) return
        main.postDelayed(reattachRun, RESIZE_MS)
    }
}
