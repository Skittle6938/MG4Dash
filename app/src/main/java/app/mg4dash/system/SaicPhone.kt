package app.mg4dash.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.saicmotor.common.CommandParcelable

/**
 * The SAIC phone's call window (#93), on the A9 phone app (com.saicmotor.btphone: SWI69, SWI131, SWI132, SWI86…).
 * As the stock launcher does each time it comes back in front (Home), MG4Dash sends its PhoneService the command
 * MODE_COMMAND_LAUNCHER_RESUME (16416, type 1): a call in progress then shrinks to its floating card. Only on Home:
 * shrinking it 0.15 s after each call start made the bars flash (tested on SWI69, 12 Nov 2026), so an incoming call is
 * left alone. For a call placed by MG4Dash, or any call that is not ringing, the commands are there as the window is
 * drawn ([shrinkBurst], started by [CallScreenGuard] at the call's first event).
 * SWI68 / SWI133 / SWI165 (hmi.btcall) have no floating card, nothing is sent there.
 */
object SaicPhone {
    private const val TAG = "Phone"
    private const val PKG = "com.saicmotor.btphone"
    private val SERVICE = ComponentName(PKG, "$PKG.service.PhoneService")
    /** ModeConstants.MODE_COMMAND_LAUNCHER_RESUME of the stock launcher (its onResume), type 1. */
    const val LAUNCHER_RESUME = 16416

    @Volatile private var present: Boolean? = null

    /** The A9 phone app and its PhoneService are on this car. */
    fun applies(context: Context): Boolean = present ?: try {
        context.packageManager.getServiceInfo(SERVICE, 0); true
    } catch (_: Exception) { false }.also { present = it }

    /**
     * One of MG4Dash's screens back in front (Home pressed, back from the 360° view or Android Auto): as the stock
     * launcher, a call shrinks to its card. During a call, a burst: SAIC's phone opens its large window again 0.5 s
     * after the 360° view closes (its MSG_360_DISMISS_RESTORE).
     */
    fun onHome(context: Context) {
        if (!applies(context)) return
        if (inCall(context)) shrinkBurst(context, "back on MG4Dash") else shrink(context)
    }

    /** One command every [STEP_MS], at once and until [BURST_MS] after Telecom has the call; given up after [WAIT_MS]. */
    internal const val STEP_MS = 20L
    internal const val BURST_MS = 1_500L
    internal const val WAIT_MS = 4_000L

    /**
     * A call was just placed by MG4Dash: its own page stays in front. The phone opens its full-screen window when its
     * service hears of the call; the same service handles our commands on the same thread, does nothing while that window
     * is not there, and once shrunk the call stays a small card (PhonePresenter.shrinkBTCallingWindow), until it ends or
     * the 360° view closes ([pageBack]). It opens the window while the call is still connecting, before Telecom counts it
     * as a call: the commands start at once.
     */
    fun keepBehind(context: Context) = shrinkBurst(context, "call placed here")

    /** One burst at a time; a later reason waits for none (the running one covers it). */
    @Volatile private var bursting = false

    /** SAIC's large call window asked to shrink to its small card, one command every [STEP_MS] while the call starts. */
    fun shrinkBurst(context: Context, why: String) {
        if (!applies(context) || bursting) return
        bursting = true
        val app = context.applicationContext
        Thread({
            try {
                val sent = burst({ inCall(app) }, { shrink(app) })
                Log.i(TAG, "$why: SAIC's window asked to shrink ($sent commands)")
            } finally { bursting = false }
        }, "call-behind").start()
    }

    /** The number of commands sent, one every [STEP_MS]; stopped with the call. */
    internal fun burst(calling: () -> Boolean, shrink: () -> Unit, now: () -> Long = android.os.SystemClock::elapsedRealtime, sleep: (Long) -> Unit = Thread::sleep): Int {
        val from = now()
        var seen = -1L
        var sent = 0
        while (true) {
            val on = calling()
            if (on && seen < 0) seen = now()
            if (seen < 0 && now() - from > WAIT_MS) return sent
            if (seen >= 0 && (!on || now() - seen > BURST_MS)) return sent
            shrink(); sent++
            sleep(STEP_MS)
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    fun inCall(c: Context) = try { (c.getSystemService(Context.TELECOM_SERVICE) as android.telecom.TelecomManager).isInCall } catch (_: Exception) { false }

    private fun shrink(context: Context) {
        val cmd = CommandParcelable().setEvent(LAUNCHER_RESUME).setTargetPackage(PKG).setTargetType(1).setTargetState(0)
        try { context.startService(Intent().setComponent(SERVICE).setPackage(PKG).putExtra("command", cmd)) }
        catch (e: Exception) { Log.w(TAG, "$cmd: ${e.message}") }
    }
}
