package app.mg4dash.ui

import android.app.Activity
import android.view.View
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs

/**
 * Full screen: hides the SAIC side bar and banner (standard SystemUI windows
 * TYPE_NAVIGATION_BAR / TYPE_STATUS_BAR) through Android's immersive mode.
 * "Sticky" mode: a swipe from the left edge or the top brings them back for
 * a few seconds, which always keeps access to the stock controls.
 */
object Fullscreen {
    @Suppress("DEPRECATION")
    private val HIDDEN = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_FULLSCREEN

    /** Apply the same SAIC immersive flags to secondary windows such as the karaoke dialog. */
    @Suppress("DEPRECATION")
    fun applyDecor(decor: View, enabled: Boolean) {
        decor.systemUiVisibility = if (enabled) HIDDEN else View.SYSTEM_UI_FLAG_VISIBLE
    }

    /** Bars shown again by the system: hidden again after this delay, the stock controls stay usable meanwhile. */
    private const val REHIDE_MS = 3_000L

    @Suppress("DEPRECATION")
    fun apply(activity: Activity) {
        val decor = activity.window.decorView
        watch(activity)
        decor.systemUiVisibility = if (Prefs(activity).fullscreen) HIDDEN else View.SYSTEM_UI_FLAG_VISIBLE
    }

    /**
     * The car's call window brings the bars back, which then stayed over home:
     * rewriting the same settings has no effect, so leave them for a moment. Nothing to do if the bars are already hidden.
     */
    @Suppress("DEPRECATION")
    fun restore(activity: Activity) {
        if (!Prefs(activity).fullscreen) return
        val decor = activity.window.decorView
        if (!barsShown(decor)) return
        restores++
        selfChange = true
        decor.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        decor.post { selfChange = false; apply(activity) }
    }

    /**
     * Home has the focus again (17/11: after the SAIC call window, the top bar stayed over home). Writing the same
     * flags again changes nothing and no visibility change reached home, so the bars are checked a moment later and
     * hidden once, as [restore] does. During a call the SAIC call window keeps the bar on screen whatever home does
     * (two tries in a row left it there, each one making home's side bar blink): nothing is tried until the call
     * ends, then once.
     */
    fun focusBack(activity: Activity) {
        active = java.lang.ref.WeakReference(activity)
        apply(activity)
        val decor = activity.window.decorView
        decor.removeCallbacks(decor.getTag(app.mg4dash.R.id.fullscreen_focus) as? Runnable ?: Runnable {})
        val check = object : Runnable {
            var waited = 0L
            override fun run() {
                if (activity.isFinishing || activity.isDestroyed || !activity.hasWindowFocus() || !Prefs(activity).fullscreen) return
                if (inCall(activity)) {
                    // The call's bar: wait for the end of the call, then one try
                    if (waited < CALL_WAIT_MS) { waited += CALL_POLL_MS; decor.postDelayed(this, CALL_POLL_MS) }
                    return
                }
                if (barsShown(decor)) { Log.i("Bars", "SAIC bars still shown with the focus back (${activity.javaClass.simpleName}): hidden again"); restore(activity) }
            }
        }
        decor.setTag(app.mg4dash.R.id.fullscreen_focus, check)
        decor.postDelayed(check, 400L)
    }

    /** A call in progress or ringing (the Bluetooth phone's calls go through Android's telecom). */
    internal var inCall: (android.content.Context) -> Boolean = { c ->
        val m = (c.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager)?.mode
        m == android.media.AudioManager.MODE_IN_CALL || m == android.media.AudioManager.MODE_IN_COMMUNICATION || m == android.media.AudioManager.MODE_RINGTONE
    }
    private const val CALL_POLL_MS = 2_000L
    private const val CALL_WAIT_MS = 4 * 3600_000L

    @Volatile private var selfChange = false

    /**
     * Whether the top bar is really on screen for [View]'s window: the system's own state of the bars, not the insets
     * (with LAYOUT_STABLE they always give the bars' room, hidden or not: the check said "shown" at every return of
     * the focus and hid them again each time, making home's side bar blink, 17/11).
     */
    @Suppress("DEPRECATION")
    internal var barsShown: (View) -> Boolean = { decor -> decor.windowSystemUiVisibility and View.SYSTEM_UI_FLAG_FULLSCREEN == 0 }

    /** Times the bars were hidden again (tests). */
    @Volatile internal var restores = 0

    /**
     * Bars brought back by another window (SAIC window, another app's floating window that takes
     * the focus…): drawn over home, half transparent, and they stayed there because our own
     * settings had not changed (#108). Each return is logged, then the bars are hidden again.
     */
    @Suppress("DEPRECATION")
    private fun watch(activity: Activity) {
        val decor = activity.window.decorView
        if (decor.getTag(app.mg4dash.R.id.fullscreen_watch) != null) return
        val rehide = object : Runnable {
            var tries = 0
            override fun run() {
                if (activity.isFinishing || activity.isDestroyed || !Prefs(activity).fullscreen) return
                // Another window has the focus (our menus included): wait until home has it back
                if (!activity.hasWindowFocus()) { if (++tries < 20) decor.postDelayed(this, REHIDE_MS); return }
                // During a call the SAIC call window keeps the bar: no try (it only made home blink), the focus check after the call does it
                if (inCall(activity)) return
                restore(activity)
            }
        }
        decor.setTag(app.mg4dash.R.id.fullscreen_watch, rehide)
        decor.setOnSystemUiVisibilityChangeListener { vis ->
            if (selfChange || !Prefs(activity).fullscreen) return@setOnSystemUiVisibilityChangeListener
            decor.removeCallbacks(rehide)
            if (vis and View.SYSTEM_UI_FLAG_FULLSCREEN != 0) return@setOnSystemUiVisibilityChangeListener
            Log.i("Bars", "SAIC bars shown (${activity.javaClass.simpleName}, focus ${activity.hasWindowFocus()}, flags 0x${Integer.toHexString(vis)}): hidden again in ${REHIDE_MS / 1000} s")
            rehide.tries = 0
            decor.postDelayed(rehide, REHIDE_MS)
        }
    }

    /**
     * Apps able to draw over the others, and accessibility services: one of their windows that
     * takes the focus brings the SAIC bars back (#108). Third-party apps only.
     */
    fun overlayApps(context: android.content.Context): String = try {
        val pm = context.packageManager
        val ops = context.getSystemService(android.content.Context.APP_OPS_SERVICE) as android.app.AppOpsManager
        @Suppress("DEPRECATION")
        val list = pm.getInstalledPackages(android.content.pm.PackageManager.GET_PERMISSIONS).filter { p ->
            val ai = p.applicationInfo ?: return@filter false
            ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 && p.packageName != context.packageName &&
                p.requestedPermissions?.contains(android.Manifest.permission.SYSTEM_ALERT_WINDOW) == true &&
                ops.checkOpNoThrow(android.app.AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, ai.uid, p.packageName) == android.app.AppOpsManager.MODE_ALLOWED
        }.map { it.packageName }.sorted()
        val a11y = android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.filter { it.isNotBlank() }?.map { it.substringBefore('/') }?.distinct().orEmpty()
        "overlay=" + (list.joinToString(" ").ifEmpty { "—" }) + "; accessibility=" + (a11y.joinToString(" ").ifEmpty { "—" })
    } catch (e: Throwable) { "? (${e.javaClass.simpleName})" }

    // ── Old firmwares: SAIC's dock left over home (#215) ──

    /**
     * #215 (SWI68 R46): SAIC's left dock and top bar were on screen over home at start and after SAIC's climate page,
     * and Android never told home (no "SAIC bars shown" in 7 days of log), so they stayed until the Home key. There,
     * home hides them again itself, at those two moments: only on the older firmwares (where that dock is), never in
     * maintenance mode, only with full screen on. A9 firmwares: nothing changes.
     */
    internal fun redoWanted(legacy: Boolean, maintenance: Boolean, fullscreen: Boolean) = legacy && !maintenance && fullscreen

    private fun redoWanted(c: android.content.Context): Boolean = try {
        redoWanted(app.mg4dash.system.Firmware.family == app.mg4dash.system.Firmware.Family.LEGACY,
            app.mg4dash.system.Maintenance.on(c), Prefs(c).fullscreen)
    } catch (_: Exception) { false }

    /** The home activity that last had the focus (weak: never kept alive by this). */
    @Volatile private var home: java.lang.ref.WeakReference<Activity>? = null
    /** Any MG4Dash activity (home, pages, settings, apps) that last gained window focus (#264). */
    @Volatile private var active: java.lang.ref.WeakReference<Activity>? = null
    @Volatile private var startDone = false
    internal const val AFTER_PAGE_MS = 600L

    /**
     * #215 (15/12 log, R46): at start the bars were hidden again before SystemUI had put its dock up (no SystemUI
     * window 2 s later), so it may come afterwards and stay. Looked for at these times after start, and hidden again
     * only when SAIC's dock is really on screen: never forced blind (where the dock is already hidden, forcing the
     * flags could show it for an instant).
     */
    internal val START_CHECK_MS = longArrayOf(5_000L, 15_000L, 30_000L, 60_000L, 120_000L)

    /** A window on screen in a window dump. */
    internal data class Win(val title: String, val pkg: String, val type: String, val size: String) {
        override fun toString() = "$title $type $size"
        val sysui get() = pkg == "com.android.systemui"
    }

    /** SAIC's dock (SystemUI's NavigationBar window) among the windows on screen. */
    internal fun dockShown(windows: List<Win>) = windows.any { it.sysui && it.title == "NavigationBar" }

    /** Either SAIC bar (SystemUI's NavigationBar or StatusBar window) among the windows on screen (#264). */
    internal fun saicBarsShown(windows: List<Win>) = windows.any { it.sysui && (it.title == "NavigationBar" || it.title == "StatusBar") }

    /** Visibility of SAIC bars from a window dump, or null if the dump was empty (keeps #215 fallback). */
    internal fun barsState(windows: List<Win>): Boolean? = windows.takeIf { it.isNotEmpty() }?.let(::saicBarsShown)

    /** After SAIC's page: force immersive flags only if a SAIC bar is visible or unreadable (null keeps #215 fallback). */
    internal fun pageRedo(wanted: Boolean, focused: Boolean, saicBars: Boolean?) = wanted && focused && saicBars != false

    /** #215: the windows on screen that are not MG4Dash's, "title package type size" (what a left-over bar really is). */
    internal fun othersLine(windows: List<Win>): String =
        windows.filter { it.pkg != "app.mg4dash" }.joinToString(" | ") { "${it.title} ${it.pkg} ${it.type} ${it.size}" }.ifEmpty { "none" }

    /** At a start check: hide again only when wanted, the dock is on screen and home has the focus. */
    internal fun startRedo(wanted: Boolean, dock: Boolean, focused: Boolean) = wanted && dock && focused

    /** The windows on screen (tests: replaced). */
    @androidx.annotation.VisibleForTesting
    internal var windowsReader: () -> List<Win> = {
        val p = Runtime.getRuntime().exec(arrayOf("dumpsys", "window", "windows"))
        val lines = p.inputStream.bufferedReader().readLines()
        val exit = p.waitFor()
        if (exit != 0) throw IllegalStateException("dumpsys exit $exit")
        parseWindows(lines)
    }

    /** One start check on [activity]: SystemUI's windows read off the main thread, the decision on it. */
    internal fun startCheck(activity: Activity, at: Long) {
        if (activity.isFinishing || activity.isDestroyed || !redoWanted(activity)) return
        Thread({
            val wins = try { windowsReader() } catch (e: Throwable) { emptyList() }
            val dock = dockShown(wins)
            // Always one line (#215): what is on screen besides MG4Dash, the dock or not
            Log.i("Bars", "start +${at / 1000} s: on screen besides MG4Dash: ${othersLine(wins)}")
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (startRedo(redoWanted(activity), dock, activity.hasWindowFocus())) {
                    Log.i("Bars", "start +${at / 1000} s: SAIC dock on screen, hidden again"); force(activity)
                } else if (dock) Log.i("Bars", "start +${at / 1000} s: SAIC dock on screen, home without the focus, left")
            }
        }, "bars-start").start()
    }

    /** #215: after SAIC's climate page, home may get the focus back late (the dock's panel still on): waited for up to this. */
    internal const val FOCUS_WAIT_MS = 4_000L
    internal const val FOCUS_POLL_MS = 250L
    /** #215: one more "Bars" line this long after SAIC's climate page closed, read only. */
    internal const val AFTER_PAGE_LOOK_MS = 5_000L

    internal enum class PageStep { REDO, WAIT, GIVE_UP }

    /** After SAIC's page, [waited] ms past [AFTER_PAGE_MS]: hide again once home has the focus, else wait, then give up. */
    internal fun pageStep(focused: Boolean, waited: Long): PageStep =
        if (focused) PageStep.REDO else if (waited + FOCUS_POLL_MS <= FOCUS_WAIT_MS) PageStep.WAIT else PageStep.GIVE_UP

    /** Home has the focus: remembered; the first time in this process, the bars hidden again at once where wanted. */
    fun homeFocused(activity: Activity) {
        home = java.lang.ref.WeakReference(activity)
        active = java.lang.ref.WeakReference(activity)
        if (startDone) return
        startDone = true
        logBars(activity, "start", delayMs = 2_000L)
        if (!redoWanted(activity)) return
        Log.i("Bars", "start on an older firmware: SAIC bars hidden again"); force(activity)
        val decor = activity.window.decorView
        START_CHECK_MS.forEach { at -> decor.postDelayed({ startCheck(activity, at) }, at) }
    }

    /** A climate command of MG4Dash's sent (older firmwares): one "Bars" line once SAIC's windows have had time to show. */
    fun afterClimateAction(why: String) {
        val a = home?.get() ?: return
        if (a.isFinishing || a.isDestroyed) return
        logBars(a, why, delayMs = 1_500L)
    }

    private val pageHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private var pendingPageCheck: Runnable? = null
    private var pageSeq = 0L

    private class RedoRequest(val seq: Long, val actRef: java.lang.ref.WeakReference<Activity>, val why: String, val waited: Long, val total: Long)
    private val barsChecking = java.util.concurrent.atomic.AtomicBoolean(false)
    private val pendingRedo = java.util.concurrent.atomic.AtomicReference<RedoRequest?>(null)

    private fun drainPendingRedo() {
        if (pendingRedo.get() == null || !barsChecking.compareAndSet(false, true)) return
        Thread({
            try {
                while (true) {
                    val req = pendingRedo.getAndSet(null) ?: break
                    val bars: Boolean? = try { barsState(windowsReader()) } catch (_: Throwable) { null }
                    pageHandler.post {
                        if (pageSeq != req.seq) return@post
                        val current = req.actRef.get()
                        if (current == null || current.isFinishing || current.isDestroyed || !current.window.decorView.isAttachedToWindow) return@post
                        if (!inCall(current) && pageRedo(redoWanted(current), current.hasWindowFocus(), bars)) {
                            Log.i("Bars", "${req.why}: SAIC bars hidden again${if (req.waited > 0) " (focus back after ${req.total} ms)" else ""}")
                            force(current)
                        } else if (bars == false) {
                            Log.i("Bars", "${req.why}: no SAIC bar on screen, nothing forced")
                        }
                    }
                    if (pendingRedo.get() == null) break
                }
            } finally {
                barsChecking.set(false)
                if (pendingRedo.get() != null) pageHandler.post { drainPendingRedo() }
            }
        }, "bars-after-page").apply { isDaemon = true }.start()
    }

    /** SAIC's climate page just closed by MG4Dash: once it is gone and the front MG4Dash screen has the focus back, the bars hidden again. */
    fun afterSaicPage(why: String, delayMs: Long = AFTER_PAGE_MS, precheckedBars: Boolean? = null) {
        val a = active?.get()?.takeIf { !it.isFinishing && !it.isDestroyed && it.window.decorView.isAttachedToWindow }
            ?: home?.get()
            ?: return
        val decor = a.window.decorView
        val seq = ++pageSeq
        pendingPageCheck?.let { pageHandler.removeCallbacks(it) }
        pendingPageCheck = null
        if (a.isFinishing || a.isDestroyed || !decor.isAttachedToWindow) return
        val actRef = java.lang.ref.WeakReference(a)
        fun clear() { if (pageSeq == seq) pendingPageCheck = null }
        fun check(waited: Long) {
            if (pageSeq != seq) return
            val act = actRef.get()
            if (act == null || act.isFinishing || act.isDestroyed) { clear(); return }
            val d = act.window.decorView
            if (!d.isAttachedToWindow) { clear(); return }
            if (waited == 0L) {
                logBars(act, why)
                // Read only (#215): is SAIC's dock still there a while after the page?
                logBars(act, "$why +${AFTER_PAGE_LOOK_MS / 1000} s", delayMs = AFTER_PAGE_LOOK_MS)
            }
            if (!redoWanted(act)) { clear(); return }
            when (pageStep(act.hasWindowFocus(), waited)) {
                PageStep.REDO -> {
                    clear()
                    val total = waited + if (delayMs > 0L) delayMs else AFTER_PAGE_MS
                    if (precheckedBars != null && waited == 0L) {
                        if (!inCall(act) && pageRedo(redoWanted(act), act.hasWindowFocus(), precheckedBars)) {
                            Log.i("Bars", "$why: SAIC bars hidden again")
                            force(act)
                        } else if (precheckedBars == false) {
                            Log.i("Bars", "$why: no SAIC bar on screen, nothing forced")
                        }
                    } else {
                        pendingRedo.set(RedoRequest(seq, actRef, why, waited, total))
                        drainPendingRedo()
                    }
                }
                PageStep.WAIT -> {
                    val next = Runnable { check(waited + FOCUS_POLL_MS) }
                    pendingPageCheck = next
                    pageHandler.postDelayed(next, FOCUS_POLL_MS)
                }
                PageStep.GIVE_UP -> { clear(); Log.i("Bars", "$why: home without the focus, bars left") }
            }
        }
        val first = Runnable { check(0L) }
        pendingPageCheck = first
        if (delayMs <= 0L) first.run() else pageHandler.postDelayed(first, delayMs)
    }

    /** As [restore], without asking Android whether the bars are shown (on these firmwares it does not say). */
    @Suppress("DEPRECATION")
    private fun force(activity: Activity) {
        val decor = activity.window.decorView
        restores++
        selfChange = true
        decor.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        decor.post { selfChange = false; apply(activity) }
    }

    /**
     * One "Bars" line for [moment]: home's own state of the bars, then SystemUI's visible windows (title, type, size),
     * from the window state, off the main thread (#215: which SAIC window stays over home).
     */
    @Suppress("DEPRECATION")
    fun logBars(activity: Activity, moment: String, delayMs: Long = 0L) {
        // Only for that line: no window dump where the log keeps errors alone (an official version)
        if (Log.diskErrorsOnly) return
        val decor = activity.window.decorView
        decor.postDelayed({
            val vis = decor.windowSystemUiVisibility
            Thread({
                val wins = try { systemUiWindows() } catch (e: Throwable) { "unreadable: ${e.message}" }
                Log.i("Bars", "$moment: home flags 0x${Integer.toHexString(vis)} (bars ${if (vis and View.SYSTEM_UI_FLAG_FULLSCREEN == 0) "shown" else "hidden"}), SystemUI windows: $wins")
            }, "bars-log").start()
        }, delayMs)
    }

    /** "title type WxH" of each visible SystemUI window in "dumpsys window windows". */
    private fun systemUiWindows(): String {
        return windowsReader().filter { it.sysui }.map { it.toString() }.ifEmpty { listOf("none") }.joinToString(" | ")
    }

    private val WINDOW = Regex("""Window #\d+ Window\{\w+ u\d+ (.+)\}:""")
    private val PKG = Regex("""\bpackage=([\w.]+)""")
    private val TYPE = Regex("""\bty=(\w+)""")
    private val FRAME = Regex("""mFrame=\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""")

    /** The visible windows of com.android.systemui in a window dump: title, type and size. */
    internal fun parseSystemUiWindows(lines: List<String>): List<String> = parseWindows(lines).filter { it.sysui }.map { it.toString() }

    /** Every window on screen in a window dump: title, package, type and size. */
    internal fun parseWindows(lines: List<String>): List<Win> {
        val out = mutableListOf<Win>()
        var title: String? = null; var pkg = "?"; var type = "?"; var size = "?"; var visible = false
        fun flush() { title?.let { if (visible) out += Win(it, pkg, type, size) }; title = null; pkg = "?"; type = "?"; size = "?"; visible = false }
        for (raw in lines) {
            val l = raw.trim()
            WINDOW.find(l)?.let { flush(); title = it.groupValues[1]; return@let }
            if (title == null) continue
            PKG.find(l)?.let { pkg = it.groupValues[1] }
            TYPE.find(l)?.let { type = it.groupValues[1] }
            FRAME.find(l)?.let { m ->
                val (x1, y1, x2, y2) = m.destructured.toList().map(String::toInt)
                size = "${x2 - x1}x${y2 - y1}@$x1,$y1"
            }
            if ("isOnScreen=true" in l) visible = true
        }
        flush()
        return out
    }
}
