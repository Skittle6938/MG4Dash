package app.mg4dash.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Installation and update of MG4Play (experimental Apple CarPlay replacement for the MG4,
 * built in the MG4Link repository under `carplay-v*` tags) from MG4Dash.
 * It carries AllGo's package `com.allgo.carplay.service`, signed with the car's platform key.
 * Unlike stock AllGo CarPlay (`versionCode = 104`), MG4Play starts at `versionCode = 2000`.
 */
object Mg4PlayUpdater {
    private const val TAG = "Mg4PlayUpdate"
    const val PKG = "com.allgo.carplay.service"
    const val NAME = "MG4Play"
    internal const val TAG_PREFIX = "carplay-v"
    private const val API = "https://api.github.com/repos/Skittle6938/MG4Link/releases?per_page=40"
    /** Above stock AllGo CarPlay (104): the installed package is MG4Play, not stock AllGo. */
    private const val MIN_MG4PLAY_CODE = 2000L

    private val busy = AtomicBoolean(false)
    fun begin(): Boolean = busy.compareAndSet(false, true).also { if (!it) Log.i(TAG, "already running, ignored") }
    fun end() = busy.set(false)
    val running: Boolean get() = busy.get()

    /** Installed MG4Play version (e.g. "0.1.0-beta1"), null when not installed (stock AllGo or absent). */
    fun installedVersion(context: Context): String? = try {
        val p = context.packageManager.getPackageInfo(PKG, 0)
        if (p.longVersionCode < MIN_MG4PLAY_CODE) null
        else p.versionName?.removeSuffix("-debug")?.removeSuffix("-phone")
    } catch (_: Exception) { null }

    /**
     * Latest MG4Play release (`carplay-v*` tag). Because MG4Play is currently in pre-release,
     * falls back to pre-releases in a single pass when no stable `carplay-v*` release exists yet
     * even if MG4Dash's global beta toggle is off. Network: off the main thread.
     */
    fun latest(beta: Boolean, maxAgeMs: Long = Updater.CACHE_MS): Updater.Release? =
        Updater.latest(beta, api = API, maxAgeMs = maxAgeMs, tagPrefix = TAG_PREFIX, fallbackToPre = true)

    fun download(context: Context, r: Updater.Release, progress: (Int) -> Unit): File =
        Updater.download(context, r, "mg4play.apk", progress = progress)

    /** As "adb shell pm install -r -f --dont-kill": keeps the old process alive until dexopt finishes, then restarts cleanly. */
    fun install(context: Context, apk: File, version: String) {
        val id = InstallSession.install(context, PKG, apk, InstallSession.INTERNAL or InstallSession.DONT_KILL) {
            InstallSession.broadcast(context, it, Intent(context, Result::class.java))
        }
        Log.i(TAG, "$NAME $version install started (session $id)")
    }

    /** Installation result: releases the lock, restarts MG4Play + rui off the main thread, and notifies Settings. */
    class Result : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
            val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            Log.i(TAG, "install result: $status $msg")
            val ok = status == PackageInstaller.STATUS_SUCCESS
            if (!ok) { done(false); return }
            val pending: PendingResult? = goAsync()
            val app = context.applicationContext
            background {
                try { OldProcess.restartMg4Play(app) } catch (e: Exception) { Log.w(TAG, "restart after the update: ${e.message}") }
                finally { done(true); pending?.finish() }
            }
        }
    }

    private fun done(ok: Boolean) { end(); listener?.invoke(ok) }
    /** Tests: run synchronously. */
    internal var background: (() -> Unit) -> Unit = { Thread(it, "mg4play-restart").start() }

    /** Settings screen open: notified of the result. */
    @Volatile var listener: ((Boolean) -> Unit)? = null
}
