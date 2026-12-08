package app.mg4dash.system

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import app.mg4dash.BuildConfig
import app.mg4dash.R
import java.lang.ref.WeakReference

/**
 * #196: after "Replace SAIC home", MG4Dash must be confirmed as the home by a touch within [WINDOW_MS]. MG4Dash Rescue,
 * a separate process, keeps the time: without the touch (a frozen screen, a touch screen that no longer answers, the
 * car switched off meanwhile), it puts SAIC home back on its own. Only when the driver replaces SAIC home, never at
 * each start, nothing in maintenance mode.
 *
 * The deadline lives in the global setting [KEY], "boot:elapsedRealtime of the deadline"; the touch erases it.
 */
object HomeConfirm {
    private const val TAG = "HomeConfirm"
    /** Read by MG4Dash Rescue (RescueService.KEY_CONFIRM). */
    const val KEY = "mg4dash_confirm"
    const val WINDOW_MS = 30_000L
    /** Tells MG4Dash Rescue to keep the time (BootReceiver.ACTION_CONFIRM). */
    const val ACTION = "${Rescue.PKG}.CONFIRM"

    /** The confirmation's value for a deadline [WINDOW_MS] after [nowElapsed] in boot [boot]. */
    internal fun value(boot: Int, nowElapsed: Long) = "$boot:${nowElapsed + WINDOW_MS}"

    /** Time left to confirm in [value], or null: none, another boot's, past or unreadable. */
    internal fun remainingMs(value: String?, boot: Int, nowElapsed: Long): Long? {
        val p = value?.split(':') ?: return null
        if (p.size != 2) return null
        val b = p[0].toIntOrNull() ?: return null
        val deadline = p[1].toLongOrNull() ?: return null
        if (b != boot) return null
        return (deadline - nowElapsed).takeIf { it > 0 }
    }

    private fun boot(context: Context) = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    /** SAIC home just replaced by the driver: the deadline set and MG4Dash Rescue told to keep it. */
    fun start(context: Context) {
        if (BuildConfig.MOCK) return
        try {
            Settings.Global.putString(context.contentResolver, KEY, value(boot(context), SystemClock.elapsedRealtime()))
            context.sendBroadcast(Intent(ACTION).setPackage(Rescue.PKG)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND))
            Log.i(TAG, "MG4Dash to confirm as the home within ${WINDOW_MS / 1000} s")
        } catch (e: Exception) { Log.w(TAG, "start: ${e.message}") }
    }

    /** Time left to confirm, or null when nothing is waiting. */
    fun pending(context: Context): Long? = testPending ?: if (BuildConfig.MOCK) null else try {
        remainingMs(Settings.Global.getString(context.contentResolver, KEY), boot(context), SystemClock.elapsedRealtime())
    } catch (_: Exception) { null }

    /** Tests: the time left as given (the emulator build keeps none). */
    @Volatile internal var testPending: Long? = null

    /** The driver's touch: MG4Dash kept as the home. */
    fun confirm(context: Context) {
        try {
            Settings.Global.putString(context.contentResolver, KEY, null)
            Log.i(TAG, "MG4Dash confirmed as the home")
        } catch (e: Exception) { Log.w(TAG, "confirm: ${e.message}") }
    }

    private var shown: WeakReference<Pair<Activity, AlertDialog>>? = null

    /** The window with its countdown over [a], when a confirmation is waiting and none is shown yet. */
    fun show(a: Activity) {
        val left = pending(a) ?: return
        shown?.get()?.let { (act, d) -> if (d.isShowing && !act.isFinishing && !act.isDestroyed) return }
        val text = app.mg4dash.ui.Windows.message(a, "")
        lateinit var d: AlertDialog
        val handler = Handler(Looper.getMainLooper())
        val end = SystemClock.elapsedRealtime() + left
        val tick = object : Runnable {
            override fun run() {
                val s = ((end - SystemClock.elapsedRealtime() + 999) / 1000).coerceAtLeast(0)
                text.text = a.getString(R.string.home_confirm_msg, s)
                // Past the deadline: the rescue puts SAIC home back, the window has nothing left to offer
                if (s <= 0 || pending(a) == null) { try { d.dismiss() } catch (_: Exception) {} ; return }
                handler.postDelayed(this, 1_000)
            }
        }
        val yes = app.mg4dash.ui.Rows.actionButton(a, a.getString(R.string.home_confirm_yes), false) {
            confirm(a); d.dismiss()
        }
        d = app.mg4dash.ui.Windows.show(a, a.getString(R.string.home_confirm_title), text, widthDp = 680, buttons = listOf(yes),
            onDismiss = {
                handler.removeCallbacks(tick)
                // Closed by its cross while still waiting: shown again, the only way to keep MG4Dash is the button
                if (!a.isFinishing && !a.isDestroyed && pending(a) != null) handler.post { show(a) }
            })
        // Only the button answers: a touch beside the window is no confirmation, nor a reason to close it
        d.setCanceledOnTouchOutside(false)
        d.setCancelable(false)
        shown = WeakReference(a to d)
        tick.run()
    }
}
