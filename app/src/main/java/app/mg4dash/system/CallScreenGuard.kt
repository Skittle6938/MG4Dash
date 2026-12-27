package app.mg4dash.system

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle

/**
 * The car's own phone screen never opens by itself (21/12): during a call only MG4Dash's Phone page, the call's small
 * card or banner (SAIC's small card on the A9 phone, MG4Dash's red banner on SWI68 / SWI133 / SWI165), or Android
 * Auto's phone screen when it is the one in front. The car's phone screen opened on purpose from MG4Dash (its SAIC
 * button, the bar's long press, the app list) stays until it leaves the screen.
 *
 * A9 phone (com.saicmotor.btphone, its PhonePresenter): a call dialled (on the phone or here), a call already there when
 * the phone connects, a second call dialled, the 360° view closing and Android Auto switching off open its large
 * window; the stock launcher's command shrinks it to its small card ([SaicPhone.burst]): at the call's first event, at
 * the return of one of MG4Dash's screens, and when the window list shows it during the call. A ringing call is left
 * alone: its banner is already small (and shrinking it made the bars flash, 12 Nov).
 *
 * A new call leaves the screen in front as it is, the home and its map first (22/12). The car draws its call screen as
 * soon as Telecom has the call, and the call's event comes after for a call placed on the car: [placedHere] and the
 * time since Telecom counts a call tell a new call without waiting for it.
 *
 * Old phone (com.saicmotor.hmi.btcall): its call service opens BtCallActivity for each call it sees dialling, and the
 * steering wheel's phone key or SystemUI's call banner open it too: the screen that was in front before the call is
 * brought back once per call (Android Auto or CarPlay included: that service knows only AllGo's sessions); otherwise
 * MG4Dash's Phone page replaces it. A9 phone: its window is left alone over Android Auto or CarPlay.
 *
 * Never: in maintenance mode, when MG4Dash is not the chosen home, over the 360° view or the reversing camera, an
 * emergency call, the engineering, setup and update screens, Android Auto or CarPlay.
 */
object CallScreenGuard : Application.ActivityLifecycleCallbacks {
    private const val TAG = "CallScreen"
    const val ACTION = "android.bluetooth.headsetclient.profile.action.AG_CALL_CHANGED"
    const val EXTRA_CALL = "android.bluetooth.headsetclient.extra.CALL"

    /** BluetoothHeadsetClientCall's states. */
    internal const val ACTIVE = 0
    internal const val DIALING = 2
    internal const val ALERTING = 3
    internal const val INCOMING = 4
    internal const val WAITING = 5
    internal const val TERMINATED = 7

    /** How long a new call's screen is watched for (old phone), and how often. */
    internal const val CALL_WATCH_MS = 6_000L
    internal const val STEP_MS = 50L
    /** After one of MG4Dash's screens is covered, how long the phone screen is looked for. */
    internal const val PAUSE_WATCH_MS = 1_000L
    /** The light check of what is in front, and the A9 window list during a call. */
    internal const val TICK_MS = 1_000L
    internal const val WINDOWS_MS = 1_500L
    /** A screen of ours back this recently: the large window is the 360° view's or Android Auto's, not a tap. */
    internal const val BACK_MS = 3_000L
    /** The last screen seen in front by the check, used for a call's event come late, for this long. */
    internal const val SEEN_MS = 10_000L
    /** Against a loop on a firmware never tried: this many replacements within [LOOP_MS] leave the car alone [REST_MS]. */
    internal const val LOOP_COUNT = 3
    internal const val LOOP_MS = 20_000L
    internal const val REST_MS = 60_000L

    /** Names of what is left alone: never covered, replaced nor brought back. */
    private val NEVER = listOf("aroundview", "avm", "camera", "reverse", "ecall", "emergency", "engmode", "setupwizard", "abupdate")
    /** Android Auto and CarPlay: never covered nor replaced, but brought back over the old phone's call screen. */
    private val PROJECTION = listOf("allgo", "carplay", "androidauto", "projection")

    // ── What the car shows (tests replace these) ─────────────────────────────

    data class Front(val task: Int, val component: ComponentName)

    private val frontCached = ThreadLocal<Boolean>()

    @Suppress("DEPRECATION")
    internal var front: (Context) -> Front? = { c ->
        try {
            val maxAge = if (frontCached.get() == true) 800L else 0L
            RunningTasks.snapshot(c, maxAgeMs = maxAge).firstOrNull()
                ?.let { t -> t.topActivity?.let { Front(t.id, it) } }
        } catch (_: Throwable) { null }
    }
    internal var moveToFront: (Context, Int) -> Unit = { c, task ->
        try { (c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).moveTaskToFront(task, 0) }
        catch (e: Throwable) { Log.w(TAG, "back to the front: ${e.message}") }
    }
    internal var openPhonePage: (Context) -> Unit = { c ->
        // Single top: the Phone page already in front is not stacked again
        try { c.startActivity(Intent(c, app.mg4dash.pages.PhoneActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
        catch (e: Throwable) { Log.w(TAG, "phone page: ${e.message}") }
    }
    /** MG4Dash is the chosen home, out of maintenance mode. */
    internal var allowed: (Context) -> Boolean = { c -> !Maintenance.on(c) && Maintenance.chosenAsHome(c) }
    internal var a9: (Context) -> Boolean = { c -> SaicPhone.applies(c) }
    internal var oldPhone: (Context) -> Boolean = { c -> app.mg4dash.ui.CallBanner.applies(c) }
    internal var shrink: (Context, String) -> Unit = { c, why -> SaicPhone.shrinkBurst(c, why) }
    internal var inCall: (Context) -> Boolean = { c -> SaicPhone.inCall(c) }
    /** The apps shown inside MG4Dash (the map card's app, MG4Dash Web): their task lives on the card's own display. */
    internal var embedded: (Context) -> Set<String> = { c ->
        val m = Prefs(c).mapApp?.let { ComponentName.unflattenFromString(it)?.packageName ?: it }
        setOfNotNull(m, WebViewer.PKG)
    }
    /** SAIC's large call window on screen (A9), from the window list shared with [app.mg4dash.ui.CallBarRoom]. */
    internal var largeWindow: () -> Boolean = { app.mg4dash.ui.CallBarRoom.largeCallWindow() }
    internal var now: () -> Long = android.os.SystemClock::elapsedRealtime
    internal var sleep: (Long) -> Unit = Thread::sleep
    /** Where the watches run: their own thread on the car, at once in tests. */
    internal var run: (String, () -> Unit) -> Unit = { name, block -> Thread(block, name).start() }

    // ── State ────────────────────────────────────────────────────────────────

    /** The car's phone screen MG4Dash opened on purpose, until it has left the screen. */
    @Volatile private var onPurpose: String? = null
    @Volatile private var onPurposeSeen = false
    @Volatile private var onPurposeAt = 0L
    /** The calls already handled (their id), so each call's screen is dealt with once. */
    private val handled = ArrayDeque<Any>()
    @Volatile internal var lastCallAt = -CALL_WATCH_MS
    @Volatile private var watching = false
    /** When one of MG4Dash's screens came back, and whether one is in front now. */
    @Volatile internal var backAt = -BACK_MS
    @Volatile private var ourResumed: Activity? = null
    @Volatile private var started = false
    /** The last screen the check saw in front (neither the car's phone nor one left alone), and when. */
    @Volatile private var lastSeen: Front? = null
    @Volatile private var lastSeenAt = 0L
    /** When [replace] acted lately, and until when it rests. */
    private val replaced = ArrayDeque<Long>()
    @Volatile private var restUntil = 0L
    /** MG4Dash's task, from its last screen shown. */
    @Volatile internal var ourTask: Front? = null
    /**
     * MG4Dash's screens visible: an app in the map card only pauses MG4Dash, an app full screen stops it. The screens
     * themselves, not a count: the boot screen and the home can open before the guard is registered (the boot screen
     * waits for the unlock), so a stop may come without its start. Touched on the main thread only.
     */
    private val ourScreens: MutableSet<Activity> = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Activity, Boolean>())
    @Volatile private var ourStarted = 0
    private fun shown(a: Activity) { ourScreens.add(a); ourStarted = ourScreens.size }
    private fun gone(a: Activity) { ourScreens.remove(a); ourStarted = ourScreens.size }
    /** How many window checks in a row saw SAIC's large window during the call. */
    @Volatile private var largeRun = 0
    /** Since when the window checks see Telecom in a call without a break; -1 without one. */
    @Volatile private var callSince = -1L

    internal fun reset() {
        onPurpose = null; onPurposeSeen = false; onPurposeAt = 0L
        synchronized(handled) { handled.clear() }
        lastCallAt = -CALL_WATCH_MS; watching = false; backAt = -BACK_MS; ourResumed = null
        lastSeen = null; lastSeenAt = 0L; synchronized(replaced) { replaced.clear() }; restUntil = 0L
        ourTask = null; largeRun = 0; callSince = -1L; ourScreens.clear(); ourStarted = 0
    }

    /** The phone apps' packages. */
    private val PHONES = setOf(Apps.BT_PHONE.packageName, Apps.BT_CALL.packageName)

    /** The car's phone screen (A9 or old phone), not its floating windows, nor its emergency call (ECallActivity). */
    internal fun phoneScreen(c: ComponentName?): Boolean = c != null && c.packageName in PHONES && !never(c)

    /** What is left alone. */
    internal fun never(c: ComponentName?): Boolean {
        val n = c?.flattenToShortString()?.lowercase() ?: return false
        return NEVER.any { it in n }
    }

    /** Android Auto or CarPlay's screen. */
    internal fun projection(c: ComponentName?): Boolean {
        val n = c?.flattenToShortString()?.lowercase() ?: return false
        return PROJECTION.any { it in n }
    }

    /** MG4Dash opens the car's phone screen on purpose (its SAIC button, the bar, the app list): left alone. */
    fun openedOnPurpose(pkg: String?) {
        if (pkg == null || pkg !in PHONES) return
        onPurpose = pkg; onPurposeSeen = false; onPurposeAt = now()
        Log.i(TAG, "$pkg opened on purpose")
    }

    /** Whether [f] is the phone screen asked for from MG4Dash; forgotten once it has left the screen. */
    internal fun onPurpose(f: Front?): Boolean {
        val p = onPurpose ?: return false
        if (f?.component?.packageName == p) { onPurposeSeen = true; return true }
        // The 360° view or the camera over it for a while: the phone screen comes back after, still asked for
        if (never(f?.component)) return false
        // Gone from the screen, or never shown within 5 s
        if (onPurposeSeen || now() - onPurposeAt > 5_000) { onPurpose = null; Log.i(TAG, "$p left the screen") }
        return false
    }

    // ── Start ────────────────────────────────────────────────────────────────

    fun start(app: Application) {
        if (started) return
        started = true
        app.registerActivityLifecycleCallbacks(this)
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { onCallChanged(c.applicationContext, i) }
        }, IntentFilter(ACTION))
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "call-screen").apply { isDaemon = true } }
        var windowsAt = 0L
        main.postDelayed(object : Runnable {
            override fun run() {
                worker.execute {
                    try {
                        tick(app)
                        if (now() - windowsAt >= WINDOWS_MS) { windowsAt = now(); windows(app) }
                    } catch (e: Throwable) { Log.w(TAG, "tick: ${e.message}") }
                }
                main.postDelayed(this, TICK_MS)
            }
        }, TICK_MS)
    }

    // ── A call's event ───────────────────────────────────────────────────────

    /**
     * MG4Dash is about to place a call (just before Telecom gets it): a new call from now, its event comes too late to
     * tell it from a tap on the small card. A9 phone: [SaicPhone.keepBehind] shrinks its window. Old phone: the screen
     * in front now is the one brought back.
     */
    fun placedHere(context: Context) {
        val c = context.applicationContext
        if (!allowed(c)) return
        lastCallAt = now()
        app.mg4dash.ui.GlobalCallBanner.poke()
        if (a9(c) || !oldPhone(c)) return
        val f = real(c, front(c)) ?: return
        if (!phoneScreen(f.component) && !never(f.component)) watchCall(c, f)
    }

    /** The hands-free profile's call changed: a new call that does not ring has its screen dealt with once. */
    internal fun onCallChanged(c: Context, i: Intent) {
        app.mg4dash.ui.CallBanner.poke()
        app.mg4dash.ui.GlobalCallBanner.poke()
        val call: Any? = try { i.getParcelableExtra<android.os.Parcelable>(EXTRA_CALL) } catch (_: Throwable) { null }
        val state = call?.let { field(it, "getState") as? Int } ?: return
        val id = call.let { field(it, "getUUID") } ?: field(call, "getNumber") ?: return
        onCall(c, state, id)
    }

    private fun field(o: Any, getter: String): Any? = try { o.javaClass.getMethod(getter).invoke(o) } catch (_: Throwable) { null }

    /** [state] of the call [id]. Ringing, waiting or ended: nothing (the banner is the small one). */
    internal fun onCall(c: Context, state: Int, id: Any) {
        // Ended: forgotten, so another call with the same id (the number, where the call has no UUID) is new
        if (state == TERMINATED) { synchronized(handled) { handled.remove(id) }; return }
        if (state == INCOMING || state == WAITING) return
        synchronized(handled) {
            if (id in handled) return
            handled.addLast(id); while (handled.size > 8) handled.removeFirst()
        }
        if (!allowed(c)) return
        lastCallAt = now()
        val f = real(c, front(c))
        if (never(f?.component)) { Log.i(TAG, "new call under ${f?.component?.flattenToShortString()}: left alone"); return }
        if (onPurpose(f)) return
        when {
            // A9 over Android Auto or CarPlay: their own phone screen
            a9(c) -> if (!projection(f?.component)) shrink(c, "new call")
            oldPhone(c) -> {
                // The screen in front before the call's screen comes: brought back if the car covers it. Already
                // covered (the event came late): the last one the check saw.
                val before = f?.takeIf { !phoneScreen(it.component) }
                    ?: lastSeen?.takeIf { f != null && phoneScreen(f.component) && now() - lastSeenAt <= SEEN_MS } ?: return
                watchCall(c, before)
            }
        }
    }

    /**
     * An app shown inside MG4Dash's card reads as in front: MG4Dash's own task is the one to bring back. Only while a
     * screen of MG4Dash is visible under it: the same app opened full screen is itself what was in front.
     */
    internal fun real(c: Context, f: Front?): Front? =
        if (f != null && ourStarted > 0 && f.component.packageName in embedded(c)) ourTask ?: f else f

    /** Old phone: every [STEP_MS] for [CALL_WATCH_MS], its call screen in front puts [before] back, once. */
    private fun watchCall(c: Context, before: Front) {
        watching = true
        run("call-screen-watch") watch@{
            try {
                val from = now()
                while (now() - from <= CALL_WATCH_MS) {
                    val f = front(c)
                    if (f != null && phoneScreen(f.component) && !onPurpose(f)) {
                        moveToFront(c, before.task)
                        Log.i(TAG, "${f.component.flattenToShortString()} opened by the car for a call: ${before.component.flattenToShortString()} brought back")
                        return@watch
                    }
                    sleep(STEP_MS)
                }
            } finally { watching = false }
        }
    }

    // ── Our screens ──────────────────────────────────────────────────────────

    private fun ours(a: Activity) = a.packageName == a.applicationContext.packageName

    override fun onActivityResumed(activity: Activity) {
        if (!ours(activity)) return
        shown(activity)
        ourResumed = activity
        backAt = now()
        ourTask = Front(activity.taskId, activity.componentName)
    }

    /** One of MG4Dash's screens is covered: the car's phone screen, if that is what came, is replaced at once. */
    override fun onActivityPaused(activity: Activity) {
        if (!ours(activity)) return
        // Seen for the first time here when it opened before the guard was registered
        shown(activity)
        ourTask = Front(activity.taskId, activity.componentName)
        if (ourResumed === activity) ourResumed = null
        if (activity.isChangingConfigurations || activity.isFinishing) return
        val c = activity.applicationContext
        run("call-screen-pause") pause@{
            val from = now()
            while (now() - from <= PAUSE_WATCH_MS) {
                if (ourResumed != null) return@pause
                val f = front(c)
                if (f != null && phoneScreen(f.component)) { replace(c, f, "over MG4Dash"); return@pause }
                sleep(STEP_MS)
            }
        }
    }

    /** The car's phone screen in front, not asked for: MG4Dash's Phone page instead (a new call's own watch first). */
    internal fun replace(c: Context, f: Front, why: String) {
        if (!allowed(c) || onPurpose(f)) return
        if (watching || now() - lastCallAt <= CALL_WATCH_MS && oldPhone(c)) return
        if (now() < restUntil) return
        val t = now()
        val loop = synchronized(replaced) {
            while (replaced.isNotEmpty() && t - replaced.first() > LOOP_MS) replaced.removeFirst()
            (replaced.size >= LOOP_COUNT).also { if (!it) replaced.addLast(t) }
        }
        if (loop) {
            restUntil = t + REST_MS; synchronized(replaced) { replaced.clear() }
            Log.w(TAG, "the car's phone screen replaced $LOOP_COUNT times in ${LOOP_MS / 1000} s: left alone for ${REST_MS / 1000} s")
            return
        }
        Log.i(TAG, "${f.component.flattenToShortString()} came in front ($why): MG4Dash's Phone page instead")
        // A9: only during a call (the steering wheel's phone key without one: nothing to shrink)
        if (a9(c) && inCall(c)) shrink(c, "phone page")
        openPhonePage(c)
    }

    /** Every second: the car's phone screen in front without being asked for (steering wheel key, SystemUI). */
    internal fun tick(c: Context) {
        frontCached.set(true)
        val f = try { front(c) } finally { frontCached.remove() }
        real(c, f)?.let { s -> if (s.component.packageName !in PHONES && !never(s.component)) { lastSeen = s; lastSeenAt = now() } }
        val callingNow = inCall(c)
        if (CallOverlay.pendingRestart && !callingNow) {
            if (Maintenance.on(c) || !app.mg4dash.ui.GlobalCallBanner.isStarted()) {
                CallOverlay.apply(c, false, "deferred btphone restart")
            } else {
                app.mg4dash.ui.GlobalCallBanner.settingChanged(c)
            }
        }
        if (!app.mg4dash.ui.GlobalCallBanner.drawn && app.mg4dash.ui.GlobalCallBanner.isTakingOver() && callingNow) {
            app.mg4dash.ui.GlobalCallBanner.poke()
        }
        if (onPurpose(f)) return
        if (f != null && phoneScreen(f.component)) replace(c, f, "check")
    }

    /**
     * A9, during a call: SAIC's large call window seen (a tap on its small card, a case the call's event missed):
     * shrunk; with MG4Dash in front, its Phone page opens unless one of its screens just came back (the 360° view or
     * Android Auto closing: the large window is theirs) or a call just started, its event come or not (22/12: the page
     * covered the home's map at two calls placed from the home). Only as the window turns large: shrunk at the first
     * two checks in a row, the page at the first, so a firmware that ignores the command or keeps listing the shrunk
     * window as large does not loop.
     */
    internal fun windows(c: Context) {
        if (!a9(c) || !inCall(c)) { largeRun = 0; callSince = -1L; return }
        if (callSince < 0) callSince = now()
        if (!allowed(c)) return
        // The map card's app in front over a visible MG4Dash: MG4Dash is what is in front
        val f = real(c, front(c))
        if (never(f?.component) || projection(f?.component) || onPurpose(f)) return
        if (!largeWindow()) { largeRun = 0; return }
        val run = ++largeRun
        if (run > 2) return
        shrink(c, "large window seen")
        val ourFront = f?.component?.packageName == c.packageName
        val page = f?.component?.className == app.mg4dash.pages.PhoneActivity::class.java.name ||
            (f?.component?.className == app.mg4dash.MainActivity::class.java.name &&
                app.mg4dash.MainActivity.activeInlinePage == app.mg4dash.ui.Dock.Page.PHONE)
        val newCall = now() - maxOf(lastCallAt, callSince) <= CALL_WATCH_MS
        if (run == 1 && ourFront && !page && now() - backAt > BACK_MS && !newCall) {
            Log.i(TAG, "SAIC's call window enlarged over MG4Dash: its Phone page instead")
            openPhonePage(c)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityStarted(activity: Activity) { if (ours(activity)) shown(activity) }
    override fun onActivityStopped(activity: Activity) { if (ours(activity)) gone(activity) }
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) { if (ours(activity)) gone(activity) }
}
