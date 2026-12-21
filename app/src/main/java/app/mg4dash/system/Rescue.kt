package app.mg4dash.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.provider.Settings
import app.mg4dash.BuildConfig
import java.io.File

/**
 * Link with MG4Dash Rescue (rescue/ module), the separate safety net: if it does not see MG4Dash start,
 * it recompiles and relaunches it, then restores SAIC home if that is not enough.
 *  - sign of life once home's screen is drawn (global setting mg4dash_alive): the code really loads (19/11: written at
 *    the very start, it came before the crash and the rescue thought all was well);
 *  - installation of the embedded rescue app (assets of the car version) if missing or older, then checked;
 *  - after MG4Dash's own update, the hand-over to it (a clean recompilation and a watched relaunch);
 *  - message at the next launch when it had to step in.
 */
object Rescue {
    private const val TAG = "Rescue"
    const val PKG = "app.mg4dash.rescue"
    /** Version of the embedded rescue app (versionCode of rescue/build.gradle.kts). */
    const val BUNDLED_VERSION = 24L
    /** The first rescue that takes over after MG4Dash's update (UPDATED). */
    const val HANDS_OVER_FROM = 4L
    private const val ASSET = "rescue.apk"
    const val ACTION_UPDATED = "$PKG.UPDATED"
    const val ACTION_INIT = "$PKG.INIT"
    const val KEY_OK = "mg4dash_rescue_ok"
    /** Waited for the rescue's answer to INIT. */
    private const val ACK_WAIT_MS = 30_000L

    /** 08/12: a rescue just installed may bring the watch service an older one lacked: bound now, not at the next start. */
    internal fun answeredAfterInstall(context: Context) {
        val word = try { Settings.Global.getString(context.contentResolver, HomeSwitcher.KEY_HOME) } catch (_: Exception) { null }
        RescueLink.sync(context, word)
    }

    /** Test seam: how many signs of life were asked in this process (counted before anything else). */
    @Volatile internal var aliveAsked = 0

    /** MG4Dash's sign of life during this head unit boot: home's first frame drawn. */
    fun alive(context: Context) {
        aliveAsked++
        if (BuildConfig.MOCK) return
        try {
            val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
            Settings.Global.putString(context.contentResolver, "mg4dash_alive", "$boot:${android.os.SystemClock.elapsedRealtime()}")
        } catch (e: Exception) { Log.w(TAG, "alive: ${e.message}") }
    }

    /** Home's first frame drawn in this process: the sign of life already given. */
    @Volatile var firstFrameDrawn = false
        private set

    /** The sign of life given once [activity]'s first frame is drawn (not before: the code has to load first). */
    fun aliveAtFirstFrame(activity: android.app.Activity) {
        val decor = activity.window.decorView
        val listener = object : android.view.ViewTreeObserver.OnDrawListener {
            var done = false
            override fun onDraw() {
                if (done) return
                done = true
                firstFrameDrawn = true
                StartTimes.mark("home: first frame")
                alive(activity.applicationContext)
                // (removing a draw listener while drawing is refused: done after)
                decor.post { try { decor.viewTreeObserver.removeOnDrawListener(this) } catch (_: Exception) {} }
            }
        }
        decor.viewTreeObserver.addOnDrawListener(listener)
    }

    /** Wait before a start hidden behind another app gives its sign of life (#193). */
    internal const val HIDDEN_START_WAIT_MS = 20_000L

    /**
     * #193: the sign of life for a start hidden behind another app (an app opened at boot in front of home), where home's
     * first frame never comes. Given [HIDDEN_START_WAIT_MS] after the start, from the main thread (a frozen main thread
     * never gives it), only when home has not drawn and another app, not a home screen, is in front. Written at the end
     * of the start before, it told the rescue all was well while home never showed or froze.
     */
    fun aliveIfHidden(context: Context) {
        if (BuildConfig.MOCK) return
        val app = context.applicationContext
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try {
                if (firstFrameDrawn) return@postDelayed
                @Suppress("DEPRECATION")
                val top = (app.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager)
                    .getRunningTasks(1).firstOrNull()?.topActivity
                val homes = app.packageManager.queryIntentActivities(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS,
                ).map { it.activityInfo.packageName }.toSet()
                val home = HomeSwitcher.currentHome(app)
                if (otherHomeChosen(firstFrameDrawn, home, app.packageName)) {
                    Log.i(TAG, "another launcher is the home ($home): sign of life given")
                    alive(app)
                } else if (hiddenStart(firstFrameDrawn, top, app.packageName, homes)) {
                    Log.i(TAG, "start hidden behind $top: sign of life given")
                    alive(app)
                } else Log.w(TAG, "no home frame ${HIDDEN_START_WAIT_MS / 1000} s after the start, in front: $top; no sign of life")
            } catch (e: Exception) { Log.w(TAG, "hidden start: ${e.message}") }
        }, HIDDEN_START_WAIT_MS)
    }

    /**
     * A start hidden behind another app: home not drawn, and in front an activity of another app. Never hidden (#193
     * review), as each of them is what a home that does not show leaves in front: MG4Dash itself (its boot screen
     * BootSplashActivity included, same package), a home screen (SAIC home, Android's waiting FallbackHome), Android's
     * own home chooser (ResolverActivity / ChooserActivity, package "android"), MG4Dash Rescue's updating screen
     * (UpdatingActivity). Unknown front: not hidden.
     */
    internal fun hiddenStart(drawn: Boolean, top: android.content.ComponentName?, own: String, homes: Set<String>): Boolean {
        if (drawn || top == null) return false
        val pkg = top.packageName
        return pkg != own && pkg !in homes && pkg != ANDROID && pkg != PKG
    }

    /**
     * HOME opens another launcher the driver picked (#222): MG4Dash's home is not expected on screen, and without a sign
     * of life the rescue took it for a home that does not start and put it back over that launcher. Never for MG4Dash
     * itself, its rescue, a SAIC home, nor a choice Android lost ([HomeSwitcher.choiceLost]).
     */
    internal fun otherHomeChosen(drawn: Boolean, home: android.content.ComponentName?, own: String): Boolean =
        !drawn && home != null && home.packageName != own && home.packageName != PKG &&
            !home.packageName.startsWith("com.saicmotor") && !HomeSwitcher.choiceLost(home)

    /** Android's own package: its home chooser and other system screens. */
    private const val ANDROID = "android"

    /** Message to show once on home (text already translated), or null. */
    @Volatile var notice: Int? = null

    /** At launch: possible rescue app intervention, its installation. The sign of life comes with the first frame. */
    fun start(context: Context) {
        if (BuildConfig.MOCK) return
        showPendingNotice(context)
        when (takeRescued(context)) {
            // SAIC home put back by the rescue: a service mode of its own (not to be retried at each start)
            "stock" -> { notice = app.mg4dash.R.string.rescue_stock; stockByRescue(context) }
            // #193: put back by the rescue file of a USB key; told once MG4Dash runs in its light form (home closes there)
            "usb" -> { keepNotice(context, "usb"); stockByRescue(context) }
            // #196: MG4Dash not confirmed as the home in time after Replace
            "confirm" -> { keepNotice(context, "confirm"); stockByRescue(context) }
            // #196: both steering wheel stars held 10 s
            "star" -> { keepNotice(context, "star"); stockByRescue(context) }
            "recompiled" -> { notice = app.mg4dash.R.string.rescue_recompiled; HomeSwitcher.backAfterRescue(context) }
        }
        Thread { Thread.sleep(30_000); ensureInstalled(context) }.start()
    }

    /**
     * SAIC home put back by the rescue app, found in the middle of a full start (06/12 review): maintenance mode entered
     * as from the settings (what MG4Dash changed undone), then MG4Dash restarted in its light form, so nothing else of
     * the full start keeps running.
     */
    internal fun stockByRescue(context: Context, steps: List<Pair<String, () -> Unit>>? = null,
                               restart: (Context) -> Unit = { Maintenance.restartLight(it) }) {
        val already = Prefs(context).valetMode
        Prefs(context).valetMode = true
        Prefs(context).valetAuto = false
        // Already light (found by the maintenance start itself): nothing more to restart
        if (already) return
        if (steps == null) HomeSwitcher.afterStockHome(context, false) else HomeSwitcher.afterStockHome(context, false, steps)
        restart(context)
    }

    private const val PREF_NOTICE = "rescue_notice"

    /** A message kept for the next start, the light one after a restart included. */
    internal fun keepNotice(context: Context, what: String) {
        try { Prefs(context).raw.edit().putString(PREF_NOTICE, what).commit() } catch (e: Exception) { Log.w(TAG, "notice: ${e.message}") }
    }

    /** The message of [what], or null. */
    internal fun noticeText(what: String?): Int? = when (what) {
        "usb" -> app.mg4dash.R.string.rescue_usb
        "confirm" -> app.mg4dash.R.string.rescue_confirm
        "star" -> app.mg4dash.R.string.rescue_star
        else -> null
    }

    /** The message kept by an earlier start, shown once (over SAIC home too), then forgotten. */
    private fun showPendingNotice(context: Context) {
        val text = try {
            val raw = Prefs(context).raw
            noticeText(raw.getString(PREF_NOTICE, null)).also { if (raw.contains(PREF_NOTICE)) raw.edit().remove(PREF_NOTICE).apply() }
        } catch (_: Exception) { null } ?: return
        val ctx = context.applicationContext
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try { app.mg4dash.ui.Toasts.show(ctx, text, long = true) } catch (e: Exception) { Log.w(TAG, "notice: ${e.message}") }
        }, 8_000)
    }

    /** Rescue app intervention since the last launch: "recompiled", "stock", "usb", "confirm" or "star", then erased. */
    fun takeRescued(context: Context): String? = try {
        Settings.Global.getString(context.contentResolver, "mg4dash_rescued")?.substringBefore(':')?.also {
            Settings.Global.putString(context.contentResolver, "mg4dash_rescued", null)
            Log.i(TAG, "rescue happened: $it")
        }
    } catch (e: Exception) { null }

    /** Version of the rescue app installed, -1 without one. */
    fun installedVersion(context: Context): Long = try {
        context.packageManager.getPackageInfo(PKG, 0).longVersionCode
    } catch (_: Exception) { -1L }

    /** Whether the rescue installed takes over after MG4Dash's update. */
    fun handsOver(installed: Long) = installed >= HANDS_OVER_FROM

    /**
     * MG4Dash just updated: the rescue (v4 and later) recompiles it cleanly while it is stopped, relaunches and watches
     * it. True when handed over (MG4Dash then does not restart itself), false with an older or no rescue.
     */
    fun handOverUpdate(context: Context): Boolean {
        if (BuildConfig.MOCK || !handsOver(installedVersion(context))) return false
        return try {
            context.sendBroadcast(Intent(ACTION_UPDATED).setPackage(PKG)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND))
            Log.i(TAG, "update handed over to the rescue")
            true
        } catch (e: Exception) { Log.w(TAG, "hand-over: ${e.message}"); false }
    }

    /** The rescue's "busy" mark ("boot:elapsedRealtime" while it checks). */
    const val KEY_BUSY = "mg4dash_rescue_busy"
    /** A busy mark older than this is stale (a check never lasts so long). */
    private const val BUSY_FRESH_MS = 5 * 60_000L

    /** Whether the rescue is in the middle of a check: updating it would kill it (seen on the car, 19/11). */
    internal fun busy(mark: String?, boot: Int, nowElapsed: Long): Boolean {
        val p = mark?.split(':') ?: return false
        if (p.size != 2) return false
        val b = p[0].toIntOrNull() ?: return false
        val at = p[1].toLongOrNull() ?: return false
        return b == boot && nowElapsed - at in 0 until BUSY_FRESH_MS
    }

    private fun rescueBusy(context: Context): Boolean = try {
        busy(Settings.Global.getString(context.contentResolver, KEY_BUSY),
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1), android.os.SystemClock.elapsedRealtime())
    } catch (_: Exception) { false }

    /** Installs the rescue app if needed (off the main thread), then wakes it; never while it is checking. */
    fun ensureInstalled(context: Context, sleep: (Long) -> Unit = { Thread.sleep(it) }) {
        if (BuildConfig.MOCK) return
        val installed = installedVersion(context)
        if (installed >= BUNDLED_VERSION) { wake(context); return }
        var waited = 0
        while (rescueBusy(context) && waited < 10) { Log.i(TAG, "rescue busy: its update waits"); sleep(60_000L); waited++ }
        try {
            val apk = File(context.cacheDir, ASSET)
            context.assets.open(ASSET).use { i -> apk.outputStream().use { o -> i.copyTo(o) } }
            InstallSession.install(context, PKG, apk) { InstallSession.broadcast(context, it, Intent(context, Result::class.java)) }
            Log.i(TAG, "installing rescue app $BUNDLED_VERSION (installed: $installed)")
        } catch (e: Exception) {
            Log.w(TAG, "install failed: ${e.message}")
            noteInstallError(context, e.message)
        }
    }

    /**
     * An installed app stays "stopped" and does not receive the head unit's boot until one of its
     * components has been used: an explicit message gets it out of that state (and it answers in mg4dash_rescue_ok).
     */
    private fun wake(context: Context) {
        try {
            context.sendBroadcast(Intent(ACTION_INIT).setPackage(PKG).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES))
        } catch (e: Exception) { Log.w(TAG, "wake: ${e.message}") }
    }

    /** Recompiles [pkg] (forced, as "cmd package compile -f"): the rescue is never home, so never running meanwhile. */
    internal var recompile: (Context, String) -> Boolean = { _, pkg ->
        try {
            val pm = Class.forName("android.app.ActivityThread").getMethod("getPackageManager").invoke(null)
            val m = pm.javaClass.methods.first { it.name == "performDexOptMode" && it.parameterTypes.size == 6 }
            (m.invoke(pm, pkg, false, "speed", true, true, null) as? Boolean) ?: false
        } catch (e: Throwable) { Log.w(TAG, "recompile $pkg: ${(e.cause ?: e).message}"); false }
    }

    /**
     * #193: the safety net in place before MG4Dash becomes the home: the rescue of this version installed and its code
     * seen running (its answer to INIT, "versionCode:time", from this version or later). Right after a first install it
     * is not yet (installed 30 s after the start): "Replace SAIC home" then waits for it.
     */
    fun ready(context: Context): Boolean {
        testReady?.let { return it }
        if (BuildConfig.MOCK) return true
        val ok = try { Settings.Global.getString(context.contentResolver, KEY_OK) } catch (_: Exception) { null }
        return ready(installedVersion(context), ok, BUNDLED_VERSION)
    }

    /** Tests: the rescue's readiness as given (the emulator build has none). */
    @Volatile internal var testReady: Boolean? = null

    internal fun ready(installed: Long, ok: String?, bundled: Long): Boolean =
        installed >= bundled && (ok?.substringBefore(':')?.toLongOrNull() ?: -1L) >= bundled

    private const val PREF_REFUSED_SINCE = "rescue_refused_since"
    private const val PREF_REFUSED_COUNT = "rescue_refused_count"
    private const val PREF_INSTALL_ERROR = "rescue_install_error"
    /** 1.9.1 review: refused this many times, over at least [REFUSED_FOR_MS], Replace may go on without the rescue. */
    internal const val REFUSED_TIMES = 3
    internal const val REFUSED_FOR_MS = 10 * 60_000L

    /** Whether Replace may go on without the rescue: refused [count] times since [since] (wall clock). */
    internal fun withoutRescueAllowed(count: Int, since: Long, now: Long): Boolean =
        count >= REFUSED_TIMES && since > 0 && now - since >= REFUSED_FOR_MS

    /**
     * Replace (or back to MG4Dash) refused for want of the rescue: counted, and true when it has been refused long enough
     * that the driver may go on without it (a rescue that cannot be installed must not keep MG4Dash off for good).
     */
    fun refused(context: Context, now: Long = System.currentTimeMillis()): Boolean = try {
        val raw = Prefs(context).raw
        val since = raw.getLong(PREF_REFUSED_SINCE, 0L).takeIf { it in 1..now } ?: now
        val count = raw.getInt(PREF_REFUSED_COUNT, 0) + 1
        raw.edit().putLong(PREF_REFUSED_SINCE, since).putInt(PREF_REFUSED_COUNT, count).apply()
        withoutRescueAllowed(count, since, now)
    } catch (_: Exception) { false }

    /** The rescue ready again: the refusals forgotten. */
    fun refusalsDone(context: Context) {
        try {
            val raw = Prefs(context).raw
            if (raw.contains(PREF_REFUSED_COUNT) || raw.contains(PREF_INSTALL_ERROR))
                raw.edit().remove(PREF_REFUSED_SINCE).remove(PREF_REFUSED_COUNT).remove(PREF_INSTALL_ERROR).apply()
        } catch (_: Exception) { }
    }

    /** Why the rescue's last install failed (Android's message), or null. */
    fun installError(context: Context): String? = try { Prefs(context).raw.getString(PREF_INSTALL_ERROR, null) } catch (_: Exception) { null }

    private fun clearInstallError(context: Context) {
        try { Prefs(context).raw.edit().remove(PREF_INSTALL_ERROR).apply() } catch (_: Exception) { }
    }

    private fun noteInstallError(context: Context, why: String?) {
        try { Prefs(context).raw.edit().putString(PREF_INSTALL_ERROR, why?.take(200) ?: "?").apply() } catch (_: Exception) { }
    }

    /** The refusal's message: wait a minute, and why the install failed if it did. */
    fun refusalText(context: Context): String {
        val wait = context.getString(app.mg4dash.R.string.st_replace_wait_rescue)
        val why = installError(context) ?: return wait
        return wait + "\n\n" + context.getString(app.mg4dash.R.string.st_rescue_install_error, why)
    }

    /** The rescue installed or woken now, off the main thread (the driver is waiting for it). */
    fun prepare(context: Context) {
        if (BuildConfig.MOCK) return
        val app = context.applicationContext
        Thread { ensureInstalled(app) }.start()
    }

    /** The rescue's answer to INIT after [since] (wall clock), as "versionCode:time". */
    internal fun answered(context: Context, since: Long): Boolean = try {
        Settings.Global.getString(context.contentResolver, KEY_OK)?.substringAfter(':')?.toLongOrNull()?.let { it >= since } == true
    } catch (_: Exception) { false }

    /**
     * After the rescue's install: its code recompiled cleanly (the install's compilation may not load, as MG4Dash's did),
     * then woken and its answer waited for; no answer, recompiled again and asked again. True when it answered.
     */
    internal fun checkInstalled(context: Context, sleep: (Long) -> Unit = { Thread.sleep(it) }): Boolean {
        for (attempt in 1..2) {
            Log.i(TAG, "rescue recompiled (attempt $attempt): ${recompile(context, PKG)}")
            val since = System.currentTimeMillis()
            wake(context)
            var waited = 0L
            while (waited < ACK_WAIT_MS) {
                if (answered(context, since)) {
                    Log.i(TAG, "rescue answered (attempt $attempt)")
                    answeredAfterInstall(context)
                    return true
                }
                sleep(1_000L); waited += 1_000L
            }
            Log.w(TAG, "rescue gave no answer (attempt $attempt)")
        }
        return false
    }

    class Result : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
            Log.i(TAG, "rescue install result: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            if (status == PackageInstaller.STATUS_SUCCESS) {
                // Installed: an earlier failure no longer explains anything (review 09/12)
                clearInstallError(context)
                val app = context.applicationContext
                Thread { checkInstalled(app) }.start()
            } else if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
                noteInstallError(context, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status")
            }
        }
    }
}
