/*
 * MG4Dash — standalone 7" instrument cluster overlay & background render controller.
 * Renders custom live gauges (including the Drive-Mode Drift Power Gauge) directly onto the MG4's
 * secondary Android display (Display #1, 800×480, 260×260 center cutout) in the background whenever
 * Navigation takeover is enabled, even when the head unit is on Simple Home or in another app.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.mg4dash.cluster

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import app.mg4dash.BuildConfig
import app.mg4dash.car.CarBridge
import app.mg4dash.car.ReadyState
import app.mg4dash.system.Firmware
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/** Live state observed by [app.mg4dash.settings.ClusterWindow] for status display & live preview. */
data class ClusterLiveState(
    val attached: Boolean = false,
    val backgroundActive: Boolean = false,
    val displayId: Int? = null,
    val displayWidth: Int = 0,
    val displayHeight: Int = 0,
    val hostApp: String? = null,
    val supported: Boolean = false,
    val currentTab: ClusterTab? = null,
    val visibleGauge: ClusterGaugeKind? = null,
    val snapshot: ClusterSnapshot = ClusterSnapshot(),
)

@SuppressLint("StaticFieldLeak")
object ClusterOverlayController {
    private const val TAG = "ClusterGauges"
    private const val READY_DELAY_MS = 2_500L
    private const val YIELD_REFRESH_MS = 30_000L
    private val RETRY_DELAYS_MS = longArrayOf(1_500L, 4_000L, 9_000L)

    private val main = Handler(Looper.getMainLooper())
    private val workerThread by lazy { HandlerThread("mg4-cluster").apply { start() } }
    private val io by lazy { Handler(workerThread.looper) }

    private val _live = MutableStateFlow(ClusterLiveState())
    val live: StateFlow<ClusterLiveState> = _live

    @Volatile private var appContext: Context? = null
    @Volatile private var running = false
    @Volatile private var currentlyVisible: ClusterGaugeKind? = null
    @Volatile private var currentlyChargingOverride = false

    // Main-thread window state
    private var wm: WindowManager? = null
    private var view: ClusterGaugeView? = null
    private var attachedDisplayId: Int? = null
    private var displayListenerRegistered = false

    // Worker-thread telemetry state
    private val stepper = ClusterPolicy.JoystickStepper()
    private var lastTabRaw: Int? = null
    private var lastTabAtMs = 0L
    private var prevTab: ClusterTab? = null
    private var prevVisible: ClusterGaugeKind? = null
    private var smoothedKw: Float? = null
    private var lastKwAtMs = 0L
    private var lastYieldNavMs = 0L
    private var lastYieldMediaMs = 0L
    private var yieldedNav = false
    private var yieldedMedia = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            if (view == null) main.post { sync("display $displayId added") }
        }

        override fun onDisplayRemoved(displayId: Int) {
            if (displayId == attachedDisplayId) main.post { detach("display $displayId removed") }
        }

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == attachedDisplayId) main.post { verifyAttached("display $displayId changed") }
        }
    }

    /** Called once from [app.mg4dash.LauncherApp.onCreate]. */
    fun start(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (Maintenance.blocks(app, TAG)) {
            refreshStatusSnapshot(app)
            return
        }
        sync("start")
    }

    /** Master toggle for replacing the 7" instrument cluster's default Navigation display tile. */
    fun setNavTakeover(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        appContext = app
        Prefs(app).clusterNavTakeover = enabled
        sync(if (enabled) "nav takeover enabled" else "nav takeover disabled")
        if (enabled) {
            io.post {
                val tab = ClusterPolicy.effectiveTab(ClusterHardware.readClusterTab(), lastTabRaw, SystemClock.elapsedRealtime() - lastTabAtMs)
                ClusterHardware.sendReadySignal(tab ?: ClusterTab.NAVIGATION, "toggle on")
            }
        }
    }

    /** Re-evaluates prefs, maintenance mode, and cluster display attachment. */
    fun sync(reason: String = "settings") {
        val app = appContext ?: return
        main.post {
            val prefs = Prefs(app)
            val wanted = !Maintenance.on(app) && (prefs.clusterNavTakeover || prefs.clusterMediaGauge != ClusterGaugeKind.NONE)
            if (wanted) {
                registerDisplays(app)
                attachIfPresent(app, reason)
                if (view == null && !BuildConfig.MOCK) {
                    RETRY_DELAYS_MS.forEach { delay ->
                        main.postDelayed({ if (view == null) attachIfPresent(app, "$reason (+${delay}ms)") }, delay)
                    }
                }
                startPolling(app)
            } else {
                unregisterDisplays(app)
                stopPolling(app)
                detach(reason)
                refreshStatusSnapshot(app)
            }
        }
    }

    /** Cycles the active cluster gauge (+1 next, -1 previous) from UI or steering wheel. */
    fun cycleGauge(context: Context, step: Int): ClusterGaugeKind {
        val app = context.applicationContext
        appContext = app
        val prefs = Prefs(app)
        val tab = _live.value.currentTab
        val onMedia = tab == ClusterTab.MEDIA && prefs.clusterMediaGauge != ClusterGaugeKind.NONE
        val current = if (onMedia) {
            ClusterGaugeKind.fromId(prefs.clusterMediaGauge)
        } else {
            ClusterGaugeKind.fromId(prefs.clusterNavGauge)
        }
        val next = ClusterGaugeKind.next(current, step)
        if (onMedia) prefs.clusterMediaGauge = next.id else prefs.clusterNavGauge = next.id
        Log.i(TAG, "cycled gauge (${if (onMedia) "media" else "nav"}): ${current.id} -> ${next.id}")
        nudge()
        return next
    }

    /** Triggers an immediate telemetry refresh & redraw (e.g., after a setting or drive mode change). */
    fun nudge() {
        val app = appContext ?: return
        if (running) {
            io.post {
                io.removeCallbacks(tick)
                io.post(tick)
            }
        } else {
            refreshStatusSnapshot(app)
        }
    }

    /** Manually re-sends SAIC's cluster "image ready" handshake (useful if the cluster stayed on stock UI). */
    fun resendReadyNow(context: Context, onDone: (Boolean) -> Unit = {}) {
        val app = context.applicationContext
        io.post {
            val tab = ClusterPolicy.effectiveTab(ClusterHardware.readClusterTab(), lastTabRaw, SystemClock.elapsedRealtime() - lastTabAtMs)
                ?: ClusterTab.NAVIGATION
            val target = if (ClusterPolicy.readySignalsFor(tab) != null) tab else ClusterTab.NAVIGATION
            val ok = ClusterHardware.sendReadySignal(target, "manual")
            main.post { onDone(ok) }
        }
    }

    /** Returns true while a custom gauge is actively shown on the instrument cluster. */
    fun isGaugeVisible(): Boolean = currentlyVisible != null

    /**
     * Called from [app.mg4dash.system.StarKey] on right-joystick Up (297) / Down (298) broadcasts
     * when `SWC_FUNCTION == 1` (driver's display focus).
     */
    fun onSteeringWheelKey(context: Context, keyCode: Int, down: Boolean, longPress: Boolean, swcFunction: Int?) {
        val app = context.applicationContext
        appContext = app
        val step = stepper.onKey(keyCode, down, longPress, SystemClock.elapsedRealtime()) ?: return
        io.post {
            val prefs = Prefs(app)
            val mode = swcFunction ?: ClusterHardware.readSwcFocus()
            val canMove = ClusterPolicy.JoystickStepper.canStep(
                swcMode = mode,
                gaugeVisible = currentlyVisible != null,
                wheelCycleEnabled = prefs.clusterWheelCycle,
                chargingOverride = currentlyChargingOverride,
            )
            if (!canMove) return@post
            cycleGauge(app, step)
        }
    }

    /** Refreshes diagnostic + preview snapshot even when cluster takeover is currently off. */
    fun refreshStatusSnapshot(context: Context) {
        val app = context.applicationContext
        appContext = app
        io.post {
            val display = ClusterHardware.findClusterDisplay(app)
            val size = Point().also { display?.getRealSize(it) }
            val host = ClusterHardware.clusterHostApp(app)
            val tab = ClusterTab.fromValue(ClusterHardware.readClusterTab())
            val prefs = Prefs(app)
            val maxKw = ClusterPolicy.effectiveMaxKw(prefs.clusterPowerMax, prefs.clusterPowerLearned)
            val snap = if (CarBridge.state.value.connected && !BuildConfig.MOCK) {
                ClusterHardware.readTelemetry(app, maxKw)
            } else {
                animatedDemoSnapshot(app, maxKw, SystemClock.elapsedRealtime())
            }
            _live.value = ClusterLiveState(
                attached = view != null,
                backgroundActive = running,
                displayId = display?.displayId,
                displayWidth = size.x,
                displayHeight = size.y,
                hostApp = host,
                supported = ClusterPolicy.isHardwareSupported(Firmware.gen, host != null, display != null),
                currentTab = tab,
                visibleGauge = currentlyVisible,
                snapshot = snap,
            )
        }
    }

    private fun animatedDemoSnapshot(app: Context, maxKw: Int, nowMs: Long): ClusterSnapshot {
        val t = nowMs / 1000.0
        val waveKw = (kotlin.math.sin(t * 0.55) * 46.0 + kotlin.math.sin(t * 1.35) * 22.0 + 24.0).toFloat().coerceIn(-45f, 150f)
        val waveSpd = (68.0 + kotlin.math.sin(t * 0.35) * 34.0).toFloat().coerceIn(0f, 130f)
        val volts = 358f - waveKw * 0.14f
        return ClusterHardware.demoSnapshot(app, maxKw).copy(
            powerKw = waveKw,
            speedKmh = waveSpd,
            packVolts = volts,
            packAmps = waveKw * 1000f / volts,
        )
    }

    // ── Display & overlay window management (main thread) ──

    private fun registerDisplays(app: Context) {
        if (displayListenerRegistered) return
        displayListenerRegistered = true
        runCatching {
            (app.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
                ?.registerDisplayListener(displayListener, main)
        }
    }

    private fun unregisterDisplays(app: Context) {
        if (!displayListenerRegistered) return
        displayListenerRegistered = false
        runCatching {
            (app.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
                ?.unregisterDisplayListener(displayListener)
        }
    }

    private fun verifyAttached(reason: String) {
        val app = appContext ?: return
        val prefs = Prefs(app)
        if (Maintenance.on(app) || (!prefs.clusterNavTakeover && prefs.clusterMediaGauge == ClusterGaugeKind.NONE)) return
        val display = ClusterHardware.findClusterDisplay(app) ?: return
        val v = view
        if (v == null || !v.isAttachedToWindow || attachedDisplayId != display.displayId) {
            detach("$reason (re-attach)")
            attachIfPresent(app, reason)
        }
    }

    private fun attachIfPresent(app: Context, reason: String) {
        if (view != null || Maintenance.on(app)) return
        val display = ClusterHardware.findClusterDisplay(app)
        if (display == null) {
            if (!BuildConfig.MOCK) Log.i(TAG, "$reason: no physical cluster display found yet")
            return
        }
        val size = Point().also { display.getRealSize(it) }
        val place = ClusterPolicy.placement(size.x, size.y)
        if (place.side <= 0) return

        try {
            val displayContext = app.createDisplayContext(display)
            val displayWm = displayContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val gaugeView = ClusterGaugeView(displayContext).apply { visibility = View.INVISIBLE }
            val params = WindowManager.LayoutParams(
                place.side,
                place.side,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = place.x
                y = place.y
                title = "MG4Dash cluster"
            }
            displayWm.addView(gaugeView, params)
            wm = displayWm
            view = gaugeView
            attachedDisplayId = display.displayId
            Log.i(TAG, "$reason: attached ${place.side}x${place.side} at (${place.x},${place.y}) on display ${display.displayId} (${size.x}x${size.y})")

            // Follow up with SAIC's cluster ready signal so the cluster MCU shows Display #1 after cold boots.
            io.removeCallbacks(delayedReady)
            io.postDelayed(delayedReady, READY_DELAY_MS)
        } catch (e: Throwable) {
            Log.w(TAG, "$reason: attach failed on display ${display.displayId}: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun detach(reason: String) {
        val v = view ?: return
        runCatching { wm?.removeViewImmediate(v) }
            .onFailure { Log.w(TAG, "$reason: detach failed: ${it.message}") }
        view = null
        wm = null
        attachedDisplayId = null
        currentlyVisible = null
        currentlyChargingOverride = false
        Log.i(TAG, "$reason: cluster overlay detached")
    }

    // ── Background polling & render loop (worker thread) ──

    private fun startPolling(app: Context) {
        io.post {
            if (running) {
                io.removeCallbacks(tick)
                io.post(tick)
                return@post
            }
            running = true
            prevTab = null
            prevVisible = null
            smoothedKw = null
            lastKwAtMs = 0L
            io.removeCallbacks(tick)
            io.post(tick)
        }
    }

    private fun stopPolling(app: Context) {
        io.post {
            running = false
            io.removeCallbacks(tick)
            io.removeCallbacks(delayedReady)
            releaseYields(app)
        }
    }

    private val delayedReady = Runnable {
        if (!running) return@Runnable
        val tab = ClusterPolicy.effectiveTab(ClusterHardware.readClusterTab(), lastTabRaw, SystemClock.elapsedRealtime() - lastTabAtMs)
        if (tab != null && ClusterPolicy.readySignalsFor(tab) != null) {
            ClusterHardware.sendReadySignal(tab, "post-attach")
        }
    }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (!running) return
            val app = appContext ?: return
            val now = SystemClock.elapsedRealtime()
            val prefs = Prefs(app)
            val refreshMs = prefs.clusterRefreshMs.coerceIn(250, 1000).toLong()

            if (Maintenance.on(app)) {
                releaseYields(app)
                main.post { detach("maintenance") }
                return
            }

            val rawTab = ClusterHardware.readClusterTab()
            if (rawTab != null) {
                lastTabRaw = rawTab
                lastTabAtMs = now
            }
            val tab = ClusterPolicy.effectiveTab(rawTab, lastTabRaw, now - lastTabAtMs)
            val gearRaw = if (BuildConfig.MOCK) 4 else ReadyState.gearRaw()
            val power = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val screenOn = power?.isInteractive != false

            val baseMaxKw = ClusterPolicy.effectiveMaxKw(prefs.clusterPowerMax, prefs.clusterPowerLearned)
            val rawSnap = if (CarBridge.state.value.connected && !BuildConfig.MOCK) {
                ClusterHardware.readTelemetry(app, baseMaxKw)
            } else {
                animatedDemoSnapshot(app, baseMaxKw, now)
            }

            // Smooth power for crisp readable arcs and learn vehicle peak kW when set to Auto
            val kw = rawSnap.powerKw
            if (kw != null && kw.isFinite()) {
                smoothedKw = ClusterPolicy.smooth(smoothedKw, kw, now - lastKwAtMs)
                lastKwAtMs = now
                if (prefs.clusterPowerMax == 0 && kw > prefs.clusterPowerLearned) {
                    val nextCap = ClusterPolicy.effectiveMaxKw(0, prefs.clusterPowerLearned, kw)
                    if (nextCap > prefs.clusterPowerLearned) {
                        prefs.clusterPowerLearned = nextCap
                        Log.i(TAG, "learned peak power ceiling: $nextCap kW (peak ${kw.roundToInt()} kW)")
                    }
                }
            } else if (now - lastKwAtMs > 3_000L) {
                smoothedKw = null
            }

            val finalMaxKw = ClusterPolicy.effectiveMaxKw(prefs.clusterPowerMax, prefs.clusterPowerLearned)
            val snap = rawSnap.copy(powerKw = smoothedKw, maxKw = finalMaxKw)

            val navGauge = ClusterGaugeKind.fromId(prefs.clusterNavGauge)
            val mediaGauge = ClusterGaugeKind.fromIdOrNull(prefs.clusterMediaGauge)
            val visibleKind = ClusterPolicy.resolveVisibleGauge(
                navTakeover = prefs.clusterNavTakeover,
                navGauge = navGauge,
                mediaGauge = mediaGauge,
                alwaysShow = prefs.clusterAlwaysShow,
                chargeAuto = prefs.clusterChargeAuto,
                charging = snap.charging,
                tab = tab,
                gearRaw = gearRaw,
                screenOn = screenOn,
                maintenance = false,
            )
            val chargeOverride = visibleKind == ClusterGaugeKind.CHARGING && snap.charging && prefs.clusterChargeAuto

            // Maintain harmless MG4Link yield broadcasts while taking over Navigation or Media
            syncYields(app, prefs.clusterNavTakeover, mediaGauge != null, now)

            if (tab != prevTab || visibleKind != prevVisible) {
                Log.i(TAG, "tab=${tab?.name ?: "?"} -> gauge=${visibleKind?.id ?: "stock"}")
                if (tab != null && visibleKind != null && ClusterPolicy.readySignalsFor(tab) != null) {
                    ClusterHardware.sendReadySignal(tab, "tab ${tab.name}")
                }
                prevTab = tab
                prevVisible = visibleKind
            }

            currentlyVisible = visibleKind
            currentlyChargingOverride = chargeOverride

            val display = ClusterHardware.findClusterDisplay(app)
            val size = Point().also { display?.getRealSize(it) }
            val host = ClusterHardware.clusterHostApp(app)
            _live.value = ClusterLiveState(
                attached = view != null,
                backgroundActive = running,
                displayId = display?.displayId,
                displayWidth = size.x,
                displayHeight = size.y,
                hostApp = host,
                supported = ClusterPolicy.isHardwareSupported(Firmware.gen, host != null, display != null),
                currentTab = tab,
                visibleGauge = visibleKind,
                snapshot = snap,
            )

            val animMs = (refreshMs * 0.75).toLong().coerceIn(180L, 650L)
            main.post {
                val v = view ?: return@post
                if (visibleKind == null) {
                    v.visibility = View.INVISIBLE
                } else {
                    v.visibility = View.VISIBLE
                    v.bind(visibleKind, snap, animMs)
                }
            }

            io.postDelayed(this, refreshMs)
        }
    }

    private fun syncYields(app: Context, wantNav: Boolean, wantMedia: Boolean, now: Long) {
        if (wantNav) {
            if (!yieldedNav || now - lastYieldNavMs >= YIELD_REFRESH_MS) {
                ClusterHardware.sendMg4LinkYield(app, hidden = true, page = "navigation")
                yieldedNav = true
                lastYieldNavMs = now
            }
        } else if (yieldedNav) {
            ClusterHardware.sendMg4LinkYield(app, hidden = false, page = "navigation")
            yieldedNav = false
        }

        if (wantMedia) {
            if (!yieldedMedia || now - lastYieldMediaMs >= YIELD_REFRESH_MS) {
                ClusterHardware.sendMg4LinkYield(app, hidden = true, page = "media")
                yieldedMedia = true
                lastYieldMediaMs = now
            }
        } else if (yieldedMedia) {
            ClusterHardware.sendMg4LinkYield(app, hidden = false, page = "media")
            yieldedMedia = false
        }
    }

    private fun releaseYields(app: Context) {
        if (yieldedNav) {
            ClusterHardware.sendMg4LinkYield(app, hidden = false, page = "navigation")
            yieldedNav = false
        }
        if (yieldedMedia) {
            ClusterHardware.sendMg4LinkYield(app, hidden = false, page = "media")
            yieldedMedia = false
        }
    }
}
