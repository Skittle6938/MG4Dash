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
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import app.mg4dash.car.CarProps
import app.mg4dash.media.CarAudioSourceCoordinator
import app.mg4dash.media.MediaHub
import app.mg4dash.radio.RadioSnapshot
import app.mg4dash.radio.bridge.BridgeInstall
import app.mg4dash.system.Log

/**
 * Optional artwork/logo overlay on the instrument cluster's media page (SWI68/SWI133).
 * Dormant when the head unit has no secondary physical display (e.g. SWI69).
 * Respects `CLUSTER_YIELD` broadcasts, screen power state, cluster tab (media only),
 * reverse gear, and audio focus via [ClusterPolicy.visible].
 */
object ClusterOverlay {
    private const val TAG = "RadioCluster"
    private const val TICK_MS = 500L

    private val main = Handler(Looper.getMainLooper())
    private var ioThread: HandlerThread? = null
    private var io: Handler? = null
    @Volatile private var appContext: Context? = null
    @Volatile private var clusterDisplay: Display? = null
    private var windowManager: WindowManager? = null
    private var card: ClusterCard? = null

    @Volatile private var lastTitle = ""
    @Volatile private var lastSubtitle = ""
    @Volatile private var lastArt: Bitmap? = null
    @Volatile private var lastIsLogo = true
    @Volatile private var lastHasFocus = false
    @Volatile private var lastPlaying = false
    @Volatile private var lastScreenOn = true
    @Volatile private var lastTab: Int? = null
    @Volatile private var lastTabAtMs = 0L
    @Volatile private var lastGear: Int? = null
    @Volatile private var lastCarSource: Int? = null
    @Volatile private var lastOtherSessionPlaying = false
    private var lastVisible = false
    private var registered = false

    private val yieldExpireTask = Runnable {
        Log.i(TAG, "CLUSTER_YIELD 60s watchdog expired -> re-evaluating cluster overlay")
        updateVisibility()
    }

    private val yieldReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val hidden = intent.getBooleanExtra(ClusterPolicy.EXTRA_HIDDEN, true)
            val page = intent.getStringExtra(ClusterPolicy.EXTRA_PAGE)
            val now = SystemClock.elapsedRealtime()
            val affects = ClusterPolicy.affectsMedia(page)
            val changed = ClusterPolicy.requestYield(hidden, page, now)
            Log.i(TAG, "CLUSTER_YIELD hidden=$hidden page=$page affects=$affects changed=$changed yielded=${ClusterPolicy.yielded(now)}")
            if (affects) {
                main.removeCallbacks(yieldExpireTask)
                if (hidden) {
                    main.postDelayed(yieldExpireTask, ClusterPolicy.YIELD_HOLD_MS + 100L)
                }
                if (changed) main.post { updateVisibility() }
            }
        }
    }

    fun isYieldedNow(): Boolean = ClusterPolicy.yielded(SystemClock.elapsedRealtime())

    /** Registers CLUSTER_YIELD receiver process-wide (including on cars without secondary display). */
    fun registerYieldReceiver(context: Context) {
        val app = context.applicationContext ?: context
        if (appContext == null) appContext = app
        if (registered) return
        val f = IntentFilter().apply {
            addAction(ClusterPolicy.ACTION_YIELD_LINK)
            addAction(ClusterPolicy.ACTION_YIELD_RADIO)
            addAction(ClusterPolicy.ACTION_YIELD_SAIC_RADIO)
        }
        try {
            app.registerReceiver(yieldReceiver, f)
            registered = true
        } catch (t: Throwable) {
            Log.w(TAG, "registerReceiver: ${t.message}")
        }
    }

    private val pollCarTask = object : Runnable {
        override fun run() {
            val app = appContext ?: return
            if (!lastHasFocus || !isOn(app)) return
            readCarState(app)
            io?.postDelayed(this, TICK_MS)
        }
    }

    fun hasClusterDisplay(context: Context): Boolean = findDisplay(context) != null

    fun isOn(context: Context): Boolean = try {
        ClusterPolicy.enabled(Settings.Global.getString(context.contentResolver, ClusterPolicy.PREF_KEY))
    } catch (_: Throwable) { false }

    fun setOn(context: Context, on: Boolean) {
        try {
            Settings.Global.putString(context.contentResolver, ClusterPolicy.PREF_KEY, if (on) "1" else "0")
        } catch (_: Throwable) {}
        main.post {
            schedulePollIfNeeded()
            updateVisibility()
        }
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
        registerYieldReceiver(app)
        val d = findDisplay(app) ?: return
        if (lastVisible) hide()
        runCatching { card?.release() }
        card = null
        clusterDisplay = d
        if (ioThread == null) {
            val ht = HandlerThread("mg4-cluster-io").apply { start() }
            ioThread = ht
            io = Handler(ht.looper)
        }
        try {
            val ctx = app.createDisplayContext(d)
            windowManager = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            val pt = Point()
            @Suppress("DEPRECATION")
            d.getRealSize(pt)
            val bounds = ClusterPolicy.bounds(pt.x, pt.y)
            if (bounds[2] > 0) card = ClusterCard(ctx, bounds[2])
        } catch (t: Throwable) {
            Log.w(TAG, "createDisplayContext: ${t.message}")
        }
    }

    fun onSnapshot(snap: RadioSnapshot) {
        if (clusterDisplay == null) return
        main.post {
            lastTitle = snap.displayName
            lastSubtitle = snap.radioText
            lastArt = snap.art
            lastIsLogo = snap.artIsLogo
            lastHasFocus = snap.hasFocus
            lastPlaying = snap.playing
            schedulePollIfNeeded()
            updateVisibility()
        }
    }

    private fun schedulePollIfNeeded() {
        val h = io ?: return
        val app = appContext ?: return
        h.removeCallbacks(pollCarTask)
        if (lastHasFocus && isOn(app)) {
            h.post(pollCarTask)
        }
    }

    private fun readCarState(app: Context) {
        val pm = app.getSystemService(PowerManager::class.java)
        val screenOn = pm == null || pm.isInteractive
        val tab = readIntProperty(app, ClusterPolicy.TAB_PROPERTY)
        val gear = readIntProperty(app, ClusterPolicy.GEAR_PROPERTY)
        val carSrc = readCarSource(app)
        val otherPlaying = isOtherMediaSessionPlaying(app)
        val now = SystemClock.elapsedRealtime()
        val changed = screenOn != lastScreenOn || tab != lastTab || gear != lastGear ||
            carSrc != lastCarSource || otherPlaying != lastOtherSessionPlaying
        lastScreenOn = screenOn
        lastTab = tab
        if (tab != null) lastTabAtMs = now
        lastGear = gear
        lastCarSource = carSrc
        lastOtherSessionPlaying = otherPlaying
        if (changed || (!lastVisible && tab == ClusterPolicy.TAB_MEDIA)) main.post { updateVisibility() }
    }

    private fun readCarSource(app: Context): Int? {
        val coord = CarAudioSourceCoordinator.state.value
        if (coord.carSourceUpdatedAtMs > 0L && coord.carSourceCode != null) return coord.carSourceCode
        return try {
            val am = app.getSystemService(Context.AUDIO_SERVICE) ?: return null
            val cur = extractCarSourceCode(runCatching { am.javaClass.getMethod("getCurrentSource").invoke(am) }.getOrNull())
            if (cur != null && cur >= 0) cur
            else extractCarSourceCode(runCatching { am.javaClass.getMethod("getLastSource").invoke(am) }.getOrNull())
        } catch (_: Throwable) { null }
    }

    /** Extracts SAIC's integer audio source code from either an `AudioAttributes` (`key_car_source_type` bundle) or a `Number`. */
    internal fun extractCarSourceCode(obj: Any?): Int? {
        if (obj == null) return null
        if (obj is Number) return obj.toInt()
        val bundle = runCatching { obj.javaClass.getMethod("getBundle").invoke(obj) as? android.os.Bundle }.getOrNull()
        if (bundle != null && bundle.containsKey("key_car_source_type")) {
            return bundle.getInt("key_car_source_type", -1).takeIf { it >= 0 }
        }
        return null
    }

    private fun readIntProperty(app: Context, propId: Int): Int? = try {
        if (propId == ClusterPolicy.TAB_PROPERTY) {
            CarProps.readVendorClusterGlobalInt(propId)?.let { return it }
            CarProps.readIntArea(propId, 0x1000000)?.let { return it }
        }
        CarProps.readIntArea(propId, 0)
    } catch (_: Throwable) { null }

    private fun isOtherMediaSessionPlaying(app: Context): Boolean {
        val coord = CarAudioSourceCoordinator.state.value
        if (coord.sessionUpdatedAtMs > 0L) return coord.otherSessionPlaying
        val fromSessions = runCatching {
            val msm = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as? android.media.session.MediaSessionManager
                ?: return@runCatching null
            val active = msm.getActiveSessions(null)
            active.any { ctrl ->
                val pkg = ctrl.packageName
                val playing = ctrl.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING
                pkg != app.packageName && ClusterPolicy.isOtherPlayingSession(pkg, playing, BridgeInstall.A9_PKG)
            }
        }.getOrNull()
        if (fromSessions != null) return fromSessions
        val mediaNow = runCatching { MediaHub.now.value }.getOrNull()
        return mediaNow != null &&
            mediaNow.packageName != app.packageName &&
            ClusterPolicy.isOtherPlayingSession(mediaNow.packageName, mediaNow.playing, BridgeInstall.A9_PKG)
    }

    private fun updateVisibility() {
        val app = appContext ?: return
        val wm = windowManager ?: return
        val c = card ?: return
        val d = clusterDisplay ?: return
        if (!d.isValid) { hide(); return }
        val pt = Point()
        @Suppress("DEPRECATION")
        d.getRealSize(pt)
        val bounds = ClusterPolicy.bounds(pt.x, pt.y)
        if (bounds[2] <= 0) { hide(); return }

        val now = SystemClock.elapsedRealtime()
        val pbState = if (lastPlaying) ClusterPolicy.STATE_PLAYING else ClusterPolicy.STATE_PAUSED
        val otherSessionPlaying = lastOtherSessionPlaying
        val radioFocus = ClusterPolicy.hasRadioFocus(lastHasFocus, pbState, otherSessionPlaying, lastCarSource)
        val hasContent = !lastTitle.isNullOrBlank() || lastArt != null
        val tabAgeMs = if (lastTabAtMs > 0L) (now - lastTabAtMs).coerceAtLeast(0L) else Long.MAX_VALUE
        val shouldShow = ClusterPolicy.visible(
            isOn(app),
            radioFocus,
            hasContent,
            ClusterPolicy.yielded(now),
            lastTab,
            tabAgeMs,
            lastGear,
            lastScreenOn,
        )

        if (shouldShow) {
            val lp = WindowManager.LayoutParams().apply {
                type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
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
            hide()
        }
    }

    private fun hide() {
        val wm = windowManager
        val c = card
        if (wm != null && c != null && lastVisible) {
            try { wm.removeView(c.view) } catch (_: Throwable) {}
        }
        runCatching { c?.release() }
        lastVisible = false
    }

    private fun findDisplay(context: Context): Display? = try {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val displays = dm?.displays?.filter { d ->
            if (!d.isValid || d.displayId == Display.DEFAULT_DISPLAY) return@filter false
            val type = try { d.javaClass.getMethod("getType").invoke(d) as? Int ?: 0 } catch (_: Throwable) { 1 }
            type == 1 || type == 2 // TYPE_BUILT_IN or TYPE_HDMI (ignore virtual/cast displays)
        }.orEmpty()
        displays.firstOrNull { it.displayId == 1 } ?: displays.firstOrNull()
    } catch (_: Throwable) { null }
}
