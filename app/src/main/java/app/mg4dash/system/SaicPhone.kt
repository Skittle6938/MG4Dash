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
 * left alone. For a call placed by MG4Dash the command is there before the window is drawn ([keepBehind]).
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

    /** MG4Dash back in front as the home screen (Home pressed): as the stock launcher, a call shrinks to its card. */
    fun onHome(context: Context) {
        if (applies(context)) shrink(context)
    }

    /** One command every [STEP_MS], from the moment Telecom has the call and for [BURST_MS]; gives up after [WAIT_MS]. */
    internal const val STEP_MS = 20L
    internal const val BURST_MS = 1_500L
    internal const val WAIT_MS = 8_000L

    /**
     * A call was just placed by MG4Dash: its own page stays in front. The phone opens its full-screen window when its
     * service hears of the call; the same service handles our commands on the same thread, does nothing while that window
     * is not there, and once shrunk the call stays a small card until it ends (PhonePresenter.shrinkBTCallingWindow).
     */
    fun keepBehind(context: Context) {
        if (!applies(context)) return
        val app = context.applicationContext
        Thread({
            val sent = burst({ inCall(app) }, { shrink(app) })
            Log.i(TAG, if (sent > 0) "call placed here: SAIC's window shrunk ($sent commands)" else "call placed here: no call seen")
        }, "call-behind").start()
    }

    /** The commands sent: none until [calling], then every [STEP_MS]; stopped with the call. */
    internal fun burst(calling: () -> Boolean, shrink: () -> Unit, now: () -> Long = android.os.SystemClock::elapsedRealtime, sleep: (Long) -> Unit = Thread::sleep): Int {
        val from = now()
        while (!calling()) { if (now() - from > WAIT_MS) return 0; sleep(STEP_MS) }
        val seen = now()
        var sent = 0
        while (now() - seen <= BURST_MS && (sent % 10 != 0 || calling())) { shrink(); sent++; sleep(STEP_MS) }
        return sent
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun inCall(c: Context) = try { (c.getSystemService(Context.TELECOM_SERVICE) as android.telecom.TelecomManager).isInCall } catch (_: Exception) { false }

    private fun shrink(context: Context) {
        val cmd = CommandParcelable().setEvent(LAUNCHER_RESUME).setTargetPackage(PKG).setTargetType(1).setTargetState(0)
        try { context.startService(Intent().setComponent(SERVICE).setPackage(PKG).putExtra("command", cmd)) }
        catch (e: Exception) { Log.w(TAG, "$cmd: ${e.message}") }
    }
}
