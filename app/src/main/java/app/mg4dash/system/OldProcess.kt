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

    /** Tests: the processes running, by name, and what ends one. Same system uid as ours: no permission needed. */
    internal var running: (Context) -> List<Pair<String, Int>> = { c ->
        (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).runningAppProcesses.orEmpty().map { it.processName to it.pid }
    }
    internal var kill: (Int) -> Unit = { android.os.Process.killProcess(it) }
    internal var pause: (Long) -> Unit = { Thread.sleep(it) }

    /** Ends [pkg]'s processes, "pkg:name" ones included (not a force stop: that unbinds the car's services for good). */
    fun end(context: Context, pkg: String) {
        val found = try { running(context).filter { (name, _) -> name == pkg || name.startsWith("$pkg:") } }
            catch (e: Exception) { Log.w(TAG, "$pkg: ${e.message}"); return }
        found.forEach { (name, pid) -> Log.i(TAG, "$name ($pid) ended after its update"); kill(pid) }
    }

    /**
     * MG4Link's old process ended, MG4Link started again by the car's ACC-on signal, then rui restarted: it loses its
     * link with that process and never binds again by itself, so Android Auto would be gone from the sources. Off the main thread.
     */
    fun restartMg4Link(context: Context) {
        end(context, AirlinkUpdater.PKG)
        context.sendBroadcast(Intent("com.fyt.boot.ACCON").addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            .setComponent(ComponentName(AirlinkUpdater.PKG, "com.andrerinas.openheadunit.app.BootCompleteReceiver")))
        pause(RUI_AFTER_MS)
        end(context, RUI)
    }
}
