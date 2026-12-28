package app.mg4dash.radio.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import app.mg4dash.radio.RadioSnapshot
import app.mg4dash.system.Log

/**
 * Optional artwork/logo overlay on the instrument cluster's media page (SWI68/SWI133).
 * Dormant when the head unit has no secondary display (e.g. SWI69).
 * Respects `CLUSTER_YIELD` broadcasts from MG4Link / MG4 Control.
 */
object ClusterOverlay {
    private const val TAG = "RadioCluster"
    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var clusterDisplay: Display? = null
    private var windowManager: WindowManager? = null
    private var card: ClusterCard? = null
    private var lastTitle = ""
    private var lastSubtitle = ""
    private var lastArt: Bitmap? = null
    private var lastIsLogo = true
    private var lastHasFocus = false
    private var lastVisible = false
    private var registered = false

    private val yieldReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val hidden = intent.getBooleanExtra(ClusterPolicy.EXTRA_HIDDEN, true)
            val page = intent.getStringExtra(ClusterPolicy.EXTRA_PAGE)
            if (ClusterPolicy.requestYield(hidden, page, SystemClock.elapsedRealtime())) {
                Log.i(TAG, "CLUSTER_YIELD hidden=$hidden page=$page")
                main.post { updateVisibility() }
            }
        }
    }

    fun hasClusterDisplay(context: Context): Boolean = findDisplay(context) != null

    fun isOn(context: Context): Boolean = try {
        ClusterPolicy.enabled(Settings.Global.getString(context.contentResolver, ClusterPolicy.PREF_KEY))
    } catch (_: Throwable) { true }

    fun setOn(context: Context, on: Boolean) {
        try {
            Settings.Global.putString(context.contentResolver, ClusterPolicy.PREF_KEY, if (on) "1" else "0")
        } catch (_: Throwable) {}
        main.post { updateVisibility() }
    }

    fun isFadeOn(context: Context): Boolean = try {
        ClusterPolicy.fadeEnabled(Settings.Global.getString(context.contentResolver, ClusterPolicy.FADE_KEY))
    } catch (_: Throwable) { false }

    fun setFadeOn(context: Context, on: Boolean) {
        try {
            Settings.Global.putString(context.contentResolver, ClusterPolicy.FADE_KEY, if (on) "1" else "0")
        } catch (_: Throwable) {}
        main.post { updateVisibility() }
    }

    fun attach(context: Context) {
        val app = context.applicationContext ?: context
        appContext = app
        val d = findDisplay(app) ?: return
        clusterDisplay = d
        if (!registered) {
            val f = IntentFilter().apply {
                addAction(ClusterPolicy.ACTION_YIELD_LINK)
                addAction(ClusterPolicy.ACTION_YIELD_RADIO)
            }
            try {
                app.registerReceiver(yieldReceiver, f)
                registered = true
            } catch (t: Throwable) {
                Log.w(TAG, "registerReceiver: ${t.message}")
            }
        }
        try {
            val ctx = app.createDisplayContext(d)
            windowManager = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            val pt = Point()
            @Suppress("DEPRECATION")
            d.getRealSize(pt)
            val bounds = ClusterPolicy.bounds(pt.x, pt.y)
            card = ClusterCard(ctx, bounds[2])
        } catch (t: Throwable) {
            Log.w(TAG, "createDisplayContext: ${t.message}")
        }
    }

    fun onSnapshot(snap: RadioSnapshot) {
        if (clusterDisplay == null) return
        lastTitle = snap.displayName
        lastSubtitle = snap.radioText
        lastArt = snap.art
        lastIsLogo = snap.artIsLogo
        lastHasFocus = snap.hasFocus
        main.post { updateVisibility() }
    }

    private fun updateVisibility() {
        val app = appContext ?: return
        val wm = windowManager ?: return
        val c = card ?: return
        val d = clusterDisplay ?: return
        val yielded = ClusterPolicy.yielded(SystemClock.elapsedRealtime())
        val shouldShow = isOn(app) && lastHasFocus && lastArt != null && !yielded
        if (shouldShow) {
            val pt = Point()
            @Suppress("DEPRECATION")
            d.getRealSize(pt)
            val bounds = ClusterPolicy.bounds(pt.x, pt.y)
            val lp = WindowManager.LayoutParams().apply {
                type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                format = PixelFormat.TRANSLUCENT
                x = bounds[0]
                y = bounds[1]
                width = bounds[2]
                height = bounds[2]
                gravity = Gravity.TOP or Gravity.START
            }
            try {
                c.bind(lastTitle, lastSubtitle, lastArt, lastIsLogo, isFadeOn(app))
                if (!lastVisible) {
                    wm.addView(c.view, lp)
                    lastVisible = true
                } else {
                    wm.updateViewLayout(c.view, lp)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "overlay show: ${t.message}")
            }
        } else if (lastVisible) {
            try {
                wm.removeView(c.view)
            } catch (_: Throwable) {}
            lastVisible = false
        }
    }

    private fun findDisplay(context: Context): Display? = try {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        dm?.displays?.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
    } catch (_: Throwable) { null }
}
