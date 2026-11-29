package app.mg4dash.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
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

/**
 * The Android Auto card (MG4Link #82): the phone's Android Auto picture, drawn by MG4Link on this card's surface while
 * its own projection screen is not in front. A manual card, in any place. No touch on the picture: a touch opens the
 * projection full screen, as the bar's Android Auto button does.
 *
 * Contract with MG4Link (final, 29/11; checked by ProjectionTileContractTest), raw binder, no AIDL:
 * - Service: action [ACTION] in [PACKAGE], signature permission com.allgo.app.androidauto.permission.PROJECTION_TILE.
 * - ATTACH ([ATTACH], synchronous, [DESCRIPTOR]): the int 1 then the surface (0 without one), our [client] binder, then
 *   the card's surface width and height in px, exactly, nothing else. MG4Link has the phone draw a picture of exactly
 *   that size and copies it pixel for pixel. Answer: an int, 1 when the picture is on the tile now.
 * - DETACH ([DETACH], synchronous): before the surface goes (surfaceDestroyed), so nothing draws on it any more.
 * - MG4Link's callback ([CLIENT_STATE], one-way, [CLIENT_DESCRIPTOR]): showing, width, height. Showing 1 hides the card's
 *   own face (Android Auto's icon and a line), 0 shows it. Its size is only logged: it never resizes nor re-attaches.
 * - Nothing is resized here: the surface fills the card (MATCH_PARENT), no fixed buffer size, no transform.
 * - Attached again: a surface created again (moved to another place) attaches by itself; a surface resized in place
 *   attaches again once after [RESIZE_MS]; the binding dead (MG4Link updated or force-stopped) binds again after [REBIND_MS].
 * - One tile at a time; MG4Link takes its surface back by itself if MG4Dash dies.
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
        const val ATTACH = 1
        const val DETACH = 2
        const val CLIENT_STATE = 1
        /** Wait before attaching again at a new size, the card resized in place. */
        const val RESIZE_MS = 300L
        /** Wait before binding again after MG4Link's service was stopped for good (its update, a force stop). */
        const val REBIND_MS = 1_500L


        /**
         * ATTACH's arguments: the surface (1 then the surface, or 0), our binder, then the tile's size in px
         * (MG4Link 070b1829: it draws the reduced map and guidance at the tile's shape, from the next connection).
         */
        internal fun attachParcel(data: Parcel, s: android.view.Surface?, client: IBinder, width: Int, height: Int) {
            data.writeInterfaceToken(DESCRIPTOR)
            if (s != null) { data.writeInt(1); s.writeToParcel(data, 0) } else data.writeInt(0)
            data.writeStrongBinder(client)
            data.writeInt(width); data.writeInt(height)
        }
    }

    /** The picture's size, as MG4Link says (the whole Android Auto screen, often 1920 × 720). */
    /** The size sent with the last ATTACH. */
    private var sentW = 0
    private var sentH = 0
    private var showing = false

    /** A SurfaceView: a TextureView stays black on SWI68. */
    private val surface = SurfaceView(context)
    private val placeholder = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        setPadding(dp(16), dp(12), dp(16), dp(12))
    }
    private val message = TextView(context).apply {
        setTextColor(Themes.color(context, R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); gravity = Gravity.CENTER
        text = context.getString(R.string.aa_tile_waiting)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    init {
        // MG4Link draws at the tile's own shape: the picture fills the card
        clipChildren = true
        addView(surface, LayoutParams(-1, -1, Gravity.CENTER))
        placeholder.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_sc_aa); setColorFilter(Themes.color(context, R.color.text_value))
        }, LinearLayout.LayoutParams(dp(64), dp(64)))
        placeholder.addView(TextView(context).apply {
            text = context.getString(R.string.wc_aa); setTextColor(Themes.color(context, R.color.text_value))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f); gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        placeholder.addView(message, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        addView(placeholder, LayoutParams(-1, -1))
        // No touch on the picture: the projection full screen
        setOnClickListener { (context as? Activity)?.let { Dock.openProjection(it) } }
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) { ready = true; attach() }
            // Resized in place (29/11, contract with MG4Link): attached again with the new size after a short wait,
            // never because of MG4Link's callback
            override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hgt: Int) = resized(w, hgt)
            override fun surfaceDestroyed(h: SurfaceHolder) { ready = false; resizeHandler.removeCallbacks(reattachRun); detach() }
        })
    }

    /** MG4Link's word: the picture is on the tile (showing) or not, and its size. One-way, on a binder thread. */
    private val client = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != CLIENT_STATE) return super.onTransact(code, data, reply, flags)
            // Another descriptor: not MG4Link's tile client call, ignored
            try { data.enforceInterface(CLIENT_DESCRIPTOR) } catch (e: SecurityException) { Log.w(TAG, "client call ignored: ${e.message}"); return true }
            val on = data.readInt() != 0; val w = data.readInt(); val h = data.readInt()
            Log.i(TAG, "MG4Link: showing $on, ${w}x$h")
            resizeHandler.post { state(on, w, h) }
            return true
        }
    }

    /** The main thread's handler: works also before the card is in a window. */
    private val resizeHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private var service: IBinder? = null
    private var bound = false
    private var ready = false
    private var attached = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, b: IBinder?) { service = b; attach() }
        override fun onServiceDisconnected(name: ComponentName?) { service = null; attached = false; state(false, 0, 0) }
        // MG4Link updated or force-stopped (29/11): the binding is gone for good, bound again a moment later
        override fun onBindingDied(name: ComponentName?) { Log.i(TAG, "binding died: bound again"); rebind() }
        override fun onNullBinding(name: ComponentName?) { Log.i(TAG, "null binding: bound again"); rebind() }
    }

    private val rebindRun = Runnable {
        if (!wanted) return@Runnable
        try { context.unbindService(connection) } catch (_: Exception) {}
        bound = false; service = null; attached = false
        bind()
    }

    /** Unbound, then bound again after [REBIND_MS]: the new connection attaches the surface again with its exact size. */
    private fun rebind() {
        service = null; attached = false; state(false, 0, 0)
        resizeHandler.removeCallbacks(rebindRun); resizeHandler.postDelayed(rebindRun, REBIND_MS)
    }

    /** Shown on screen: the tile service is wanted. */
    private var wanted = false

    private fun bind() {
        if (bound) return
        bound = try {
            context.bindService(Intent(ACTION).setPackage(PACKAGE), connection, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) { Log.w(TAG, "bind refused: ${e.message}"); false }
        // No tile service: MG4Link missing or too old
        if (!bound) message.text = context.getString(R.string.aa_tile_needs)
    }

    override fun shown(on: Boolean) {
        wanted = on
        if (on && !bound) bind()
        else if (!on) resizeHandler.removeCallbacks(rebindRun)
        if (!on && bound) {
            detach()
            try { context.unbindService(connection) } catch (_: Exception) {}
            bound = false; service = null
        }
    }

    /** The surface given to MG4Link, once both are there. */
    private fun attach() {
        val s = service ?: return
        if (!ready || attached) return
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        try {
            // As in 1.8.1-beta3: the surface's frame, else the view's size
            val frame = surface.holder.surfaceFrame
            sentW = frame?.width()?.takeIf { it > 0 } ?: surface.width
            sentH = frame?.height()?.takeIf { it > 0 } ?: surface.height
            attachParcel(data, surface.holder.surface, client, sentW, sentH)
            s.transact(ATTACH, data, reply, 0)
            // A raw answer (no exception header): 1 when the picture is there already
            attached = true
            if (reply.readInt() == 1) state(true, 0, 0)
            Log.i(TAG, "attached at ${sentW}x$sentH")
        } catch (e: Exception) {
            Log.w(TAG, "attach failed: ${e.message}")
        } finally { data.recycle(); reply.recycle() }
    }

    /** The surface taken back before it goes (MG4Link must stop drawing on it first). */
    private fun detach() {
        val s = service ?: return
        if (!attached) return
        attached = false
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            s.transact(DETACH, data, reply, 0)
            reply.readInt()
        } catch (e: Exception) {
            Log.w(TAG, "detach failed: ${e.message}")
        } finally { data.recycle(); reply.recycle() }
        state(false, 0, 0)
    }

    /** The picture shown or the card's own face (Android Auto's icon and a short line). */
    internal fun state(on: Boolean, w: Int, h: Int) {
        showing = on
        // Shown as it comes (owner, 29/11): MG4Dash asks for exactly its card's size, MG4Link sends a picture of exactly
        // that size; nothing resized here
        if (on && w > 0 && h > 0 && (w != sentW || h != sentH)) Log.w(TAG, "MG4Link draws ${w}x$h, the card asked ${sentW}x$sentH")
        placeholder.visibility = if (on) View.GONE else View.VISIBLE
        if (on) message.text = context.getString(R.string.aa_tile_waiting)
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
        resizeHandler.removeCallbacks(reattachRun)
        if (!attached || w <= 0 || h <= 0 || (w == sentW && h == sentH)) return
        resizeHandler.postDelayed(reattachRun, RESIZE_MS)
    }
}
