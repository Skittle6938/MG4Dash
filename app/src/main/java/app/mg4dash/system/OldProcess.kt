package app.mg4dash.system

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * The process of an app MG4Dash just updated (20/12). Both installs keep it running (INSTALL_DONT_KILL_APP): Android 9
 * lets the app run again while it still compiles its new code, and a process of the system uid started then compiles the
 * same file at the same time, which left it unusable (ClassNotFoundException at every start, seen on MG4Link and Radio
 * Dash). Once the install is over, the old process still runs the old code: it ends here, or by itself where it knows how.
 */
internal object OldProcess {
    private const val TAG = "OldProcess"
    private const val RUI = "com.allgo.rui"
    /** MG4Link back first: rui links to it as soon as it starts again. */
    private const val RUI_AFTER_MS = 3_000L
    private const val STOCK_LAUNCHER = "com.saicmotor.launcher"
    private const val LAUNCHER_ACTION = "com.saicmotor.ILauncherService"
    /** Radio Dash back first: the stock launcher's service binds to it again when restarted. */
    private const val LAUNCHER_AFTER_MS = 2_500L
    private const val GONE_STEP_MS = 100L
    private const val GONE_TRIES = 20

    /** Tests: the processes running, by name, and what ends one. Same system uid as ours: no permission needed. */
    internal var running: (Context) -> List<Pair<String, Int>> = { c ->
        (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).runningAppProcesses.orEmpty().map { it.processName to it.pid }
    }
    internal var kill: (Int) -> Unit = { android.os.Process.killProcess(it) }
    internal var pause: (Long) -> Unit = { Thread.sleep(it) }

    /** Ends [pkg]'s processes, "pkg:name" ones included (not a force stop: that unbinds the car's services for good). Their pids. */
    fun end(context: Context, pkg: String): Set<Int> {
        val found = try { running(context).filter { (name, _) -> name == pkg || name.startsWith("$pkg:") } }
            catch (e: Exception) { Log.w(TAG, "$pkg: ${e.message}"); return emptySet() }
        found.forEach { (name, pid) -> Log.i(TAG, "$name ($pid) ended after its update"); kill(pid) }
        return found.map { it.second }.toSet()
    }

    /** Until Android has seen [pids] end, 2 s at most: what is asked before could still go to the process ending. */
    private fun waitGone(context: Context, pids: Set<Int>) {
        repeat(GONE_TRIES) {
            if (running(context).none { it.second in pids }) return
            pause(GONE_STEP_MS)
        }
        Log.w(TAG, "still there: $pids")
    }

    /**
     * MG4Link's old process ended, its service started on the new code as MG4Link does after its own updates, then rui
     * restarted: it loses its link with that process and never binds again by itself, so Android Auto would be gone from
     * the sources. Off the main thread.
     */
    fun restartMg4Link(context: Context) {
        waitGone(context, end(context, AirlinkUpdater.PKG))
        try { context.startForegroundService(Intent().setComponent(ComponentName(AirlinkUpdater.PKG, "com.andrerinas.openheadunit.aap.AapService"))) }
        catch (e: Exception) { Log.w(TAG, "MG4Link's service: ${e.message}") }
        pause(RUI_AFTER_MS)
        end(context, RUI)
    }

    /**
     * MG4Play's old process ended, its CarPlay service started on the new code, then rui restarted
     * so the car's projection host binds cleanly to the updated package. Off the main thread.
     */
    fun restartMg4Play(context: Context) {
        waitGone(context, end(context, Mg4PlayUpdater.PKG))
        try {
            context.startForegroundService(
                Intent().setComponent(ComponentName(Mg4PlayUpdater.PKG, "com.allgo.carplay.service.CarPlayService"))
                    .putExtra("mg4play_foreground", true),
            )
        } catch (e: Exception) { Log.w(TAG, "MG4Play's service: ${e.message}") }
        pause(RUI_AFTER_MS)
        end(context, RUI)
    }

    /**
     * Radio Dash's old process ended (when requested), [onRadioReady] called so MG4Dash links to its session again,
     * then on A9 firmwares (SWI69/131/132/173) the stock launcher service restarted in the background: it drops its
     * binding to RadioMBService after a Radio Dash update and stops forwarding steering wheel keys until restarted.
     * Off the main thread.
     */
    fun restartRadio(context: Context, killRadio: Boolean, onRadioReady: () -> Unit = {}) {
        if (killRadio) waitGone(context, end(context, "com.saicmotor.radio"))
        onRadioReady()
        if (Firmware.family != Firmware.Family.A9) return
        pause(LAUNCHER_AFTER_MS)
        val killed = end(context, STOCK_LAUNCHER)
        if (killed.isNotEmpty()) waitGone(context, killed)
        try { context.startService(Intent(LAUNCHER_ACTION).setPackage(STOCK_LAUNCHER)) }
        catch (e: Exception) { Log.w(TAG, "stock launcher service: ${e.message}") }
    }
}
