package app.mg4dash.car

import android.app.Activity
import android.app.ActivityManager
import android.app.Dialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.mg4dash.BuildConfig
import app.mg4dash.system.Apps
import app.mg4dash.system.Firmware
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * Legacy `_P` (SWI68/SWI133/SWI165) SAIC climate screen & `"hvac page"` window watcher/dismisser (#48, #62, #112, #215, #264).
 * Extracted from `CarBridge` while preserving all focus-loss, mid-slide `stopHVAC` pulse, and fullscreen-recovery invariants.
 */
internal class SaicHvacWindowGuard(
    private val scope: CoroutineScope,
    private val appContext: () -> Context?,
    private val stateFlow: StateFlow<VehicleState>,
    private val ownCommandAt: () -> Long,
) {
    internal sealed interface ClosePhase {
        data object Idle : ClosePhase
        data class BurstClosing(val startedAt: Long) : ClosePhase
        data class FocusClosing(val startedAt: Long, val focusLostPending: Boolean = false) : ClosePhase
        data class MidSlidePulsing(val startedAt: Long, val focusLostPending: Boolean = false) : ClosePhase
    }

    private val pageWatchLock = Any()
    private var lastTopSeen: String? = null

    /** Until when the SAIC climate page is looked for (elapsedRealtime), 0 = not looked for. */
    @Volatile private var pageWatchUntil = 0L
    @Volatile private var pageWatchStartedAt = 0L
    @Volatile private var pageWatchAllowFallback = false
    @Volatile private var lastBurstAt = -1L
    @Volatile private var lastPageClosedAt = -1L
    @Volatile private var pageWatch: Job? = null
    private var focusedWindow: WeakReference<Any>? = null
    private var closePhase: ClosePhase = ClosePhase.Idle

    var windowDumpForTest: (() -> List<String>?)? = null
    var hvacCloseForTest: ((Context, Boolean) -> Boolean)? = null
    var midSlideStepMs: Long = MID_SLIDE_STEP_MS

    /** MG4Dash task in the foreground before a command, or null. */
    fun ourFrontTask(): Int? = try {
        val ctx = appContext()
        val am = ctx?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        @Suppress("DEPRECATION")
        am?.getRunningTasks(1)?.firstOrNull()?.takeIf { it.topActivity?.packageName == ctx.packageName }?.id
    } catch (_: Throwable) { null }

    /**
     * Old SDK: turning the climate on opens the SAIC launcher's climate screen over MG4Dash
     * (#48). If an MG4Dash page was in front, bring it back in front (setting, on by default).
     */
    fun keepFront(task: Int?) {
        val ctx = appContext() ?: return
        if (task == null || !Prefs(ctx).hideSaicClimate) return
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            @Suppress("DEPRECATION")
            val top = am.getRunningTasks(1).firstOrNull() ?: return
            val pkg = top.topActivity?.packageName ?: return
            if (top.id != task && pkg.startsWith("com.saicmotor")) {
                am.moveTaskToFront(task, 0)
                Log.i(TAG, "SAIC climate screen ${top.topActivity?.flattenToShortString()} came in front: MG4Dash brought back")
            }
        } catch (e: Throwable) { Log.w(TAG, "SAIC climate: ${e.message}") }
    }

    /**
     * How long to look for the SAIC climate page after the climate state [prev] → [on], or null. #112: after a long
     * stop the car starts with the climate already on (left on when leaving): MG4Dash then sees no turning on, only
     * its first reading, and the page comes during the start. A turning on asked by MG4Dash itself opens nothing.
     */
    fun climatePageWatch(prev: Boolean?, on: Boolean?, now: Long, ownCmdAt: Long): Long? = when {
        on != true -> null
        prev == null -> START_WATCH_MS
        prev == false && now - ownCmdAt > 4_000 -> TURN_ON_WATCH_MS
        else -> null
    }

    /** Collects climate state transitions to trigger the `"hvac page"` watcher on legacy firmwares. */
    fun watchClimateState(ctx: Context) {
        if (Firmware.family == Firmware.Family.A9) return
        scope.launch {
            var prev: Boolean? = null
            stateFlow.collect { s ->
                val on = s.hvacOn
                climatePageWatch(prev, on, SystemClock.elapsedRealtime(), ownCommandAt())?.let { ms ->
                    if (prev == null) watchPageFor(ms, "climate already on at start")
                    else dismissSaicClimateSoon(ctx, "climate turned on by the car", ms, immediate = true)
                }
                if (on != null) prev = on
            }
        }
    }

    /** Physical climate key under the screen (288) on old SDK firmwares (#62, #264). */
    fun onPhysicalClimateKey(ctx: Context, long: Boolean) {
        dismissSaicClimateSoon(ctx.applicationContext, if (long) "climate key long-pressed" else "climate key pressed", KEY_WATCH_MS)
    }

    /**
     * Dismisses the SAIC "hvac page" quickly without waiting on dumpsys (which can miss an unfocused window or fail),
     * then keeps watching for [watchMs] in case SystemUI opens or reopens it later (#62, #112, #264).
     * If the burst closed the page before watchPageFor's first dumpsys, checks once whether SAIC's dock stayed visible
     * and triggers Fullscreen.afterSaicPage only then (#215).
     */
    fun dismissSaicClimateSoon(ctx: Context?, why: String, watchMs: Long, fastBurst: Boolean = true, immediate: Boolean = false) {
        if (Firmware.family == Firmware.Family.A9) return
        val appCtx = ctx ?: return
        if (!Prefs(appCtx).hideSaicClimate) return
        if (fastBurst) {
            val burstStartedAt = synchronized(pageWatchLock) {
                val now = SystemClock.elapsedRealtime()
                if (lastBurstAt < 0L || now - lastBurstAt >= 200L) { lastBurstAt = now; now } else -1L
            }
            if (burstStartedAt >= 0L) {
                scope.launch {
                    var closed = false
                    if (immediate && SaicHvacPage.close(appCtx)) closed = true
                    delay(150)
                    if (SaicHvacPage.close(appCtx)) closed = true
                    delay(300)
                    if (SaicHvacPage.close(appCtx)) closed = true
                    val rec = CarBridge.fullscreenRecovery
                    if (closed && rec != null && rec.redoWanted(
                            Firmware.family == Firmware.Family.LEGACY,
                            Maintenance.on(appCtx),
                            Prefs(appCtx).fullscreen)) {
                        delay(rec.afterPageMs)
                        fun alreadyHandled() = synchronized(pageWatchLock) {
                            closePhase is ClosePhase.MidSlidePulsing ||
                                (lastPageClosedAt >= 0L && lastPageClosedAt >= burstStartedAt)
                        }
                        if (!alreadyHandled()) {
                            val lines = windowDump()
                            if (lines != null && rec.saicBarsShown(lines)) {
                                Handler(Looper.getMainLooper()).post {
                                    if (!alreadyHandled()) {
                                        rec.afterSaicPage("SAIC climate page closed", delayMs = 0L, precheckedBars = true)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        watchPageFor(watchMs, why, ctx = appCtx)
    }

    /**
     * Looks for the SAIC climate page for [ms] and closes it each time it is seen (#112). The page can come
     * well after the climate came on, the system UI service may not answer at once, and the car can open it again
     * after a first close (lopezjm2001, SWI165): looked for until the end of the time, not only until the first close.
     */
    fun watchPageFor(ms: Long, why: String, ctx: Context? = appContext()) {
        val shouldStart: Boolean
        synchronized(pageWatchLock) {
            val started = SystemClock.elapsedRealtime()
            val until = started + ms
            if (ms >= START_WATCH_MS) pageWatchAllowFallback = false
            else if (until > pageWatchUntil) pageWatchAllowFallback = true
            if (until <= pageWatchUntil && pageWatch?.isActive == true) return
            if (until > pageWatchUntil) {
                pageWatchUntil = until
                pageWatchStartedAt = started
                Log.i(TAG, "climate page looked for ${ms / 1000} s ($why)")
            }
            shouldStart = pageWatch?.isActive != true
            if (shouldStart) {
                pageWatch = scope.launch {
                    delay(450)
                    while (SystemClock.elapsedRealtime() < pageWatchUntil) {
                        val closed = closeClimateWindow(quiet = true, allowFallbackClose = pageWatchAllowFallback, ctx = ctx ?: appContext())
                        if (closed == null) break
                        val fast = SystemClock.elapsedRealtime() - pageWatchStartedAt < 3_000L
                        delay(if (closed) PAGE_CLOSED_PAUSE_MS else if (fast) 800L else 1_500L)
                    }
                }
            }
        }
    }

    /**
     * #62: who owns the climate page and whether it stays shown: package, uid, window type and
     * visibility, read from the window state. Used to know if it can be prevented from appearing.
     */
    private fun logHvacWindow(moment: String, lines: List<String>) {
        try {
            var inHvac = false
            val keys = listOf("mSession", "package=", "ty=", "mHasSurface", "mViewVisibility", "isOnScreen", "isVisible")
            val found = mutableListOf<String>()
            for (l in lines) {
                val t = l.trim()
                if (t.startsWith("Window #")) inHvac = t.contains("hvac", ignoreCase = true)
                else if (inHvac && keys.any { t.contains(it) }) found += t.take(160)
            }
            Log.i(TAG, "climate window owner ($moment): ${if (found.isEmpty()) "no hvac window listed" else found.joinToString(" | ")}")
        } catch (e: Throwable) { Log.w(TAG, "climate window owner: ${e.message}") }
    }

    /** Raw lines from "dumpsys window windows", or null if unreadable or empty. */
    private fun windowDump(): List<String>? = windowDumpForTest?.invoke() ?: try {
        val p = Runtime.getRuntime().exec(arrayOf("dumpsys", "window", "windows"))
        val lines = p.inputStream.bufferedReader().readLines()
        p.waitFor()
        lines.takeIf { it.isNotEmpty() }
    } catch (e: Throwable) { Log.w(TAG, "climate window: ${e.message}"); null }

    private fun closeSaicHvac(c: Context, quiet: Boolean = false): Boolean =
        hvacCloseForTest?.invoke(c, quiet) ?: SaicHvacPage.close(c, quiet = quiet)

    /** Top Y coordinate of the visible SAIC SystemUI "hvac page" window in a window dump, or null if none. */
    fun saicHvacTopY(lines: List<String>): Int? = SaicHvacWindowParser.findVisibleSaicHvac(lines)?.topY

    /** True when the SAIC "hvac page" is still sliding down and hasn't landed at [HVAC_LANDED_Y] yet. */
    fun needsMidSlidePulses(topY: Int?): Boolean = topY != null && topY < HVAC_LANDED_Y

    /**
     * True when the SAIC SystemUI "hvac page" window is focused OR visible in a "dumpsys window windows" output (#264).
     */
    fun isSaicHvacShown(lines: List<String>): Boolean = SaicHvacWindowParser.isSaicHvacShown(lines)

    /** Tracks the currently focused MG4Dash window (Activity or Dialog) to stop mid-slide stopHVAC pulses early (#264). */
    fun onAppFocusChanged(activity: Activity, focused: Boolean) = onWindowFocusChanged(activity, focused)

    fun onWindowFocusChanged(token: Any, focused: Boolean) {
        synchronized(pageWatchLock) {
            if (focused) {
                focusedWindow = WeakReference(token)
            } else if (focusedWindow?.get() === token) {
                focusedWindow = null
            }
        }
    }

    fun appWindowFocused(): Boolean = synchronized(pageWatchLock) {
        val w = focusedWindow?.get() ?: return@synchronized false
        when (w) {
            is Activity -> !w.isFinishing && !w.isDestroyed
            is Dialog -> w.isShowing
            else -> true
        }
    }

    /**
     * Fast path for legacy _P (#264): whenever any resumed MG4Dash screen loses window focus,
     * check immediately whether SystemUI's "hvac page" stole focus instead of waiting for the 800 ms poll,
     * even after the boot/command watch window has expired (physical AC button, front defrost).
     */
    fun onAppFocusLost(ctx: Context) {
        if (BuildConfig.MOCK) return
        onAppFocusLostCheck(ctx, Firmware.family)
    }

    fun onAppFocusLostCheck(ctx: Context, family: Firmware.Family): Job? {
        if (family != Firmware.Family.LEGACY) return null
        val appCtx = ctx.applicationContext
        if (Maintenance.on(appCtx) || !Prefs(appCtx).hideSaicClimate) return null
        val acquired = synchronized(pageWatchLock) {
            when (val phase = closePhase) {
                ClosePhase.Idle -> {
                    closePhase = ClosePhase.FocusClosing(SystemClock.elapsedRealtime(), focusLostPending = false)
                    true
                }
                is ClosePhase.BurstClosing -> {
                    closePhase = ClosePhase.FocusClosing(phase.startedAt, focusLostPending = true)
                    false
                }
                is ClosePhase.FocusClosing -> {
                    closePhase = phase.copy(focusLostPending = true)
                    false
                }
                is ClosePhase.MidSlidePulsing -> {
                    closePhase = phase.copy(focusLostPending = true)
                    false
                }
            }
        }
        if (!acquired) return null
        return scope.launch {
            try { closeOnFocusLost(appCtx) }
            catch (e: Throwable) {
                Log.w(TAG, "climate focus close: ${e.message}")
                synchronized(pageWatchLock) { closePhase = ClosePhase.Idle }
            }
        }
    }

    fun resetFocusWatchForTest() {
        synchronized(pageWatchLock) {
            focusedWindow = null
            closePhase = ClosePhase.Idle
            pageWatchUntil = 0L
            lastPageClosedAt = -1L
            lastBurstAt = -1L
        }
        windowDumpForTest = null
        hvacCloseForTest = null
        midSlideStepMs = MID_SLIDE_STEP_MS
    }

    private suspend fun runWithHvacLock(appCtx: Context, body: suspend () -> Boolean?): Boolean? {
        var result: Boolean? = null
        try {
            result = body()
            var extra = 0
            while (extra++ < 3) {
                val retryFocus = synchronized(pageWatchLock) {
                    val alreadyClosed = result == true || result == null
                    val pending = (closePhase as? ClosePhase.FocusClosing)?.focusLostPending == true
                    if (!alreadyClosed && pending && !Maintenance.on(appCtx) && Prefs(appCtx).hideSaicClimate) {
                        closePhase = ClosePhase.FocusClosing(SystemClock.elapsedRealtime(), focusLostPending = false)
                        true
                    } else {
                        closePhase = ClosePhase.Idle
                        false
                    }
                }
                if (!retryFocus) return result
                val closed = closeOnFocusLostHoldingLock(appCtx)
                if (closed) result = true
            }
            return result
        } finally {
            synchronized(pageWatchLock) {
                closePhase = ClosePhase.Idle
            }
        }
    }

    private suspend fun closeOnFocusLost(appCtx: Context) {
        if (Maintenance.on(appCtx) || !Prefs(appCtx).hideSaicClimate) {
            synchronized(pageWatchLock) { closePhase = ClosePhase.Idle }
            return
        }
        runWithHvacLock(appCtx) { closeOnFocusLostHoldingLock(appCtx) }
    }

    private suspend fun closeOnFocusLostHoldingLock(appCtx: Context): Boolean {
        if (Maintenance.on(appCtx) || !Prefs(appCtx).hideSaicClimate) return false
        val lines = windowDump() ?: return false
        if (!isSaicHvacShown(lines)) return false
        val focus = lines.firstOrNull { it.contains("mCurrentFocus") }?.trim()
        Log.i(TAG, "climate window: ${focus ?: "hvac page visible"}")
        val closed = closeShownHvacPage(appCtx, lines, fromFocusLoss = true)
        logHvacWindow("shown", lines)
        return closed
    }

    private suspend fun closeShownHvacPage(c: Context, lines: List<String>, fromFocusLoss: Boolean): Boolean {
        val topY = saicHvacTopY(lines)
        val started = SystemClock.elapsedRealtime()
        val prevPhase = synchronized(pageWatchLock) {
            val prev = closePhase
            check(prev is ClosePhase.BurstClosing || prev is ClosePhase.FocusClosing) {
                "Unexpected ClosePhase transition $prev -> MidSlidePulsing"
            }
            closePhase = ClosePhase.MidSlidePulsing(started)
            prev
        }
        return try {
            if (!closeSaicHvac(c)) return false
            if (needsMidSlidePulses(topY)) {
                for (i in 0 until MID_SLIDE_PULSES) {
                    delay(midSlideStepMs)
                    if (fromFocusLoss && appWindowFocused()) break
                    if (Maintenance.on(c) || !Prefs(c).hideSaicClimate) break
                    if (!closeSaicHvac(c, quiet = true)) break
                }
                Log.i(TAG, "SAIC climate page closed after slide (initial y=$topY)")
            }
            synchronized(pageWatchLock) { lastPageClosedAt = SystemClock.elapsedRealtime() }
            Handler(Looper.getMainLooper()).post { CarBridge.fullscreenRecovery?.afterSaicPage("SAIC climate page closed") }
            true
        } finally {
            synchronized(pageWatchLock) {
                val cur = closePhase
                if (cur is ClosePhase.MidSlidePulsing) {
                    closePhase = if (cur.focusLostPending) {
                        val prevStartedAt = when (prevPhase) {
                            is ClosePhase.BurstClosing -> prevPhase.startedAt
                            is ClosePhase.FocusClosing -> prevPhase.startedAt
                            else -> cur.startedAt
                        }
                        ClosePhase.FocusClosing(prevStartedAt, focusLostPending = true)
                    } else {
                        prevPhase
                    }
                }
            }
        }
    }

    /**
     * #62: on these firmwares, the SAIC climate page is a system "hvac page" window over
     * MG4Dash (lopezjm2001's log, SWI165). A "back" does not close it; it is closed through
     * SystemUI's service ([SaicHvacPage]): the previous screen stays shown (setting #48).
     * Returns true if closed (or left shown by setting), false if not shown (or retry needed), null if dumpsys was unreadable and fallback close succeeded.
     */
    private suspend fun closeClimateWindow(quiet: Boolean = false, allowFallbackClose: Boolean = false, ctx: Context? = appContext()): Boolean? {
        val c = ctx ?: return true
        if (Maintenance.on(c) || !Prefs(c).hideSaicClimate) return true
        val sinceClosed = synchronized(pageWatchLock) {
            if (lastPageClosedAt >= 0L) SystemClock.elapsedRealtime() - lastPageClosedAt else Long.MAX_VALUE
        }
        if (sinceClosed < 1_000L) return false
        val acquired = synchronized(pageWatchLock) {
            if (closePhase != ClosePhase.Idle) false
            else {
                closePhase = ClosePhase.BurstClosing(SystemClock.elapsedRealtime())
                true
            }
        }
        if (!acquired) return false
        return runWithHvacLock(c) {
            val lines = windowDump()
            if (lines == null) {
                if (!quiet) Log.i(TAG, "climate window: dumpsys unavailable")
                if (allowFallbackClose && SaicHvacPage.close(c)) {
                    synchronized(pageWatchLock) { lastPageClosedAt = SystemClock.elapsedRealtime() }
                    Handler(Looper.getMainLooper()).post { CarBridge.fullscreenRecovery?.afterSaicPage("SAIC climate page closed") }
                    return@runWithHvacLock null
                }
                return@runWithHvacLock false
            }
            val focus = lines.firstOrNull { it.contains("mCurrentFocus") }?.trim()
            if (!quiet) Log.i(TAG, "climate window: ${focus ?: "focus unknown"}")
            if (!isSaicHvacShown(lines)) return@runWithHvacLock false
            if (quiet) Log.i(TAG, "climate window: ${focus ?: "hvac page visible"}")
            // Back to the previous screen, as asked by lopezjm2001 (#62); SAIC's dock it brought back hidden again (#215)
            closeShownHvacPage(c, lines, fromFocusLoss = false).also {
                logHvacWindow("shown", lines)
            }
        }
    }

    /**
     * Old SDK, physical climate button under the screen (#62): the car also opens its climate screen over
     * MG4Dash. Every second, note whether MG4Dash is in front; if a SAIC climate screen replaces it within
     * 3 s, bring MG4Dash back in front (same setting as #48). Not when MG4Dash opened an app itself.
     */
    fun watchSaicClimate(ctx: Context) {
        if (Firmware.family == Firmware.Family.A9) return
        scope.launch {
            var lastFront: Int? = null
            var lastFrontAt = 0L
            while (isActive) {
                delay(1000)
                if (!Prefs(ctx).hideSaicClimate) continue
                val now = SystemClock.elapsedRealtime()
                val ours = ourFrontTask()
                if (ours != null) { lastFront = ours; lastFrontAt = now; continue }
                val task = lastFront ?: continue
                if (now - lastFrontAt > 3_000 || now - Apps.openedAt < 5_000) continue
                try {
                    val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                    @Suppress("DEPRECATION")
                    val top = am.getRunningTasks(1).firstOrNull()?.topActivity ?: continue
                    val name = top.flattenToShortString().lowercase()
                    // Diagnostic (#62): what comes in front of MG4Dash, to recognise each firmware's climate screen
                    if (top.flattenToShortString() != lastTopSeen) { lastTopSeen = top.flattenToShortString(); Log.i(TAG, "front after MG4Dash: $lastTopSeen") }
                    if (top.packageName.startsWith("com.saicmotor") &&
                        listOf("hvac", "aircondition", "climate").any { it in name }) {
                        am.moveTaskToFront(task, 0)
                        lastFrontAt = 0L
                        Log.i(TAG, "SAIC climate screen ${top.flattenToShortString()} opened by the car: MG4Dash brought back")
                    }
                } catch (e: Throwable) { Log.w(TAG, "SAIC climate watch: ${e.message}") }
            }
        }
    }

    companion object {
        private const val TAG = "Car"
        /** How long the SAIC climate page is looked for: climate already on at start (#112, cold start), turned on by the car, screen lit again. */
        const val START_WATCH_MS = 90_000L
        const val TURN_ON_WATCH_MS = 20_000L
        const val SCREEN_ON_WATCH_MS = 45_000L
        const val OWN_COMMAND_WATCH_MS = 10_000L
        const val KEY_WATCH_MS = 6_000L
        /** After a close, the page is given time to go before it is looked for again (no second close of the same page). */
        private const val PAGE_CLOSED_PAUSE_MS = 3_000L
        const val HVAC_LANDED_Y = 80
        private const val MID_SLIDE_PULSES = 15
        private const val MID_SLIDE_STEP_MS = 100L
    }
}
