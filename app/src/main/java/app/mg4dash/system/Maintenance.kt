package app.mg4dash.system

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import app.mg4dash.ui.LyricsOverlay

/**
 * Maintenance mode (service mode, SAIC home back), 19/11: MG4Dash then does nothing at all but wait for the
 * three-finger gesture and its "Back to MG4Dash" banner (#123: in maintenance mode, the stock launcher's radio arrow
 * brought MG4Dash back). Started light (the gesture, what the banner needs, its rescue app kept up to date), every
 * screen of it closes at once and silently, and leaving maintenance restarts it in full.
 */
object Maintenance {
    private const val TAG = "Maintenance"
    private val MOCK = app.mg4dash.BuildConfig.MOCK

    fun on(context: Context): Boolean = Prefs(context).valetMode

    /**
     * The one guard of each automatic action (06/12): in maintenance mode MG4Dash acts on nothing (car, system,
     * SAIC settings) and records nothing (trips, charges, data, map, its own log); only its rescue app and the way out
     * stay. True when [what] must not start; leaving maintenance restarts MG4Dash in full, which starts it again.
     */
    fun blocks(context: Context, what: String): Boolean = try { on(context) } catch (_: Exception) { false }

    /** The floating lyrics pill closed as maintenance mode starts: nothing of MG4Dash stays on screen. */
    fun hideLyricsOverlay() {
        val main = Handler(Looper.getMainLooper())
        if (Looper.myLooper() == main.looper) LyricsOverlay.stop() else main.post { LyricsOverlay.stop() }
    }

    /**
     * For a MG4Dash screen opened in maintenance mode (a Radio Dash shortcut, the stock radio's arrow, MG4Link's "Open
     * MG4Dash"): closed at once and silently, nothing offered (21/11, #123: in maintenance nothing of MG4Dash
     * reacts; the way back is the three-finger gesture or MG4Dash chosen again as the home in Android's settings;
     * opened from an app list, it leaves maintenance as an app, the SAIC home kept).
     * True when it closed (its onCreate then stops there).
     */
    fun closeIfOn(activity: Activity): Boolean {
        if (!on(activity)) return false
        // The driver chose MG4Dash as the home again in Android's settings: maintenance left, MG4Dash the home again.
        // The other apps' shortcuts open its pages, never this.
        if (activity is app.mg4dash.MainActivity && chosenAsHome(activity)) {
            if (Rescue.ready(activity)) {
                Log.i(TAG, "MG4Dash chosen as the home: leaving maintenance mode")
                activity.finish()
                backToDash(activity, ready = true)
                return true
            }
            // #193: not without the rescue ready; maintenance kept meanwhile, and the choice undone (else HOME still
            // opens MG4Dash, refused again: a loop)
            refuseChosenHome(activity)
            activity.finish()
            activity.overridePendingTransition(0, 0)
            return true
        }
        // Opened from an app list (another launcher, MG4Swipe): maintenance left, the SAIC home kept, MG4Dash opened
        // as a normal app (Discussion #111: used as an app, not as the home). Back as the home: the three-finger
        // gesture, or Settings › System › Replace SAIC home.
        if (activity is app.mg4dash.MainActivity && openedFromAppList(activity.intent)) {
            Log.i(TAG, "MG4Dash opened from an app list: leaving maintenance mode, SAIC home kept")
            activity.finish()
            openAsApp(activity)
            return true
        }
        Log.i(TAG, "${activity.javaClass.simpleName} opened in maintenance mode: closed silently")
        activity.finish()
        activity.overridePendingTransition(0, 0)
        return true
    }

    @Volatile private var refusedAt = 0L

    /**
     * MG4Dash chosen as the home while the rescue is not ready: SAIC home the preferred HOME again, the rescue
     * prepared, the driver told once (not again within a minute) to choose MG4Dash again shortly.
     */
    internal fun refuseChosenHome(context: Context, now: Long = android.os.SystemClock.elapsedRealtime()) {
        Log.w(TAG, "MG4Dash chosen as the home, MG4Dash Rescue ${Rescue.installedVersion(context)} not ready: choice undone")
        HomeSwitcher.undoHomeChoice(context)
        Rescue.prepare(context)
        if (refusedAt != 0L && now - refusedAt < 60_000) return
        refusedAt = now
        app.mg4dash.ui.Toasts.show(context, context.getString(app.mg4dash.R.string.st_home_choice_wait_rescue), long = true)
    }

    /** MG4Dash's own entry of an app list (a launcher's app drawer): MAIN with the LAUNCHER category. */
    internal fun openedFromAppList(intent: Intent?): Boolean =
        intent?.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)

    /** HOME resolves to MG4Dash although maintenance mode made SAIC's the home: the driver chose it again. */
    internal fun chosenAsHome(context: Context): Boolean = !MOCK && try {
        HomeSwitcher.currentHome(context) == HomeSwitcher.ours(context)
    } catch (_: Exception) { false }

    /** Until when (elapsedRealtime) a tap goes back to MG4Dash without its rescue, the driver warned on the tap before. */
    @Volatile private var withoutRescueUntil = 0L
    private const val WITHOUT_RESCUE_TAP_MS = 30_000L

    /**
     * Back to MG4Dash (the banner, the offer): it becomes the home again and restarts in full, as only its light part
     * runs in maintenance mode: the process stopped, home opened again a moment later.
     */
    fun backToDash(context: Context, ready: Boolean = Rescue.ready(context)): Boolean {
        // #193: never the home again without its safety net, as Settings' Replace (the rescue of this version installed
        // and answering first)
        val now = android.os.SystemClock.elapsedRealtime()
        if (!ready && now < withoutRescueUntil) {
            // Warned on the tap before: back without the rescue
            Log.w(TAG, "back to MG4Dash without MG4Dash Rescue, the driver warned")
            withoutRescueUntil = 0L
        } else if (!ready) {
            Log.w(TAG, "back to MG4Dash refused: MG4Dash Rescue ${Rescue.installedVersion(context)} not ready (${Rescue.installError(context)})")
            Rescue.prepare(context)
            // 1.9.1 review: why the install failed, and after a while the way on without it: a second tap, warned
            val allowed = Rescue.refused(context)
            if (allowed) withoutRescueUntil = now + WITHOUT_RESCUE_TAP_MS
            val text = Rescue.refusalText(context) +
                (if (allowed) "\n\n" + context.getString(app.mg4dash.R.string.st_back_no_rescue) else "")
            app.mg4dash.ui.Toasts.show(context, text, long = true)
            return false
        } else Rescue.refusalsDone(context)
        val app = context.applicationContext
        val ok = HomeSwitcher.replaceStock(app)
        Log.i(TAG, "back to MG4Dash → $ok: restarting in full")
        if (!ok) return false
        // #196: confirmed by a touch on the restarted home within 30 s, or the rescue puts SAIC home back
        HomeConfirm.start(app)
        try {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(HomeSwitcher.ours(app))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val pi = PendingIntent.getActivity(app, 7, home, PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).set(AlarmManager.RTC, System.currentTimeMillis() + 800, pi)
            stopProcess()
        } catch (e: Exception) { Log.w(TAG, "restart: ${e.message}") }
        return true
    }

    /**
     * Out of maintenance mode as an app, the SAIC home kept: restarted in full (only its light part runs in
     * maintenance mode), its home screen opened a moment later as from an app list.
     */
    fun openAsApp(context: Context) {
        val app = context.applicationContext
        HomeSwitcher.leaveMaintenanceKeepStock(app)
        try {
            val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(HomeSwitcher.ours(app))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            val pi = PendingIntent.getActivity(app, 9, main, PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).set(AlarmManager.RTC, System.currentTimeMillis() + 800, pi)
            stopProcess()
        } catch (e: Exception) { Log.w(TAG, "restart as an app: ${e.message}") }
    }

    @Volatile private var pendingBeforeKill: (() -> Unit)? = null

    /**
     * Into maintenance mode while MG4Dash runs in full: it restarts in its light form (the gesture only), a moment
     * later, woken by its own WakeReceiver; nothing of it is opened.
     * Releases the radio tuner before awaiting bridge suspension, and schedules the WakeReceiver alarm AFTER
     * [HomeSwitcher.awaitRadios] right before [kill] so it never fires inside the still-dying process.
     */
    fun restartLight(context: Context) {
        hideLyricsOverlay()
        runCatching { app.mg4dash.radio.RadioEngine.releaseTuner() }
        val app = context.applicationContext
        Log.i(TAG, "maintenance mode: restarting with the gesture only")
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            pendingBeforeKill = {
                try {
                    val wake = Intent(WakeReceiver.ACTION).setClass(app, WakeReceiver::class.java)
                    val pi = PendingIntent.getBroadcast(app, 8, wake, PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).set(AlarmManager.RTC, System.currentTimeMillis() + 1500, pi)
                } catch (e: Exception) { Log.w(TAG, "restart: ${e.message}") }
            }
            stopProcess()
        }, 600)
    }

    /** Stops MG4Dash's process; replaced in the tests. */
    @Volatile internal var kill: () -> Unit = { if (!MOCK) android.os.Process.killProcess(android.os.Process.myPid()) }

    /**
     * #193 review: the process stopped on purpose (restarted in full or light), the radios' package changes asked just
     * before done first (10 s at most), or Radio Dash could stay off out of maintenance mode. The stars given back too (#255).
     */
    internal fun stopProcess() {
        HomeSwitcher.awaitRadios(10_000)
        WheelNative.awaitWrites(1_500)
        pendingBeforeKill?.also { pendingBeforeKill = null }?.invoke()
        // 08/12: a stop on purpose, never a death for the rescue to check (nor a second relaunch)
        RescueLink.beforeStop()
        kill()
    }
}
