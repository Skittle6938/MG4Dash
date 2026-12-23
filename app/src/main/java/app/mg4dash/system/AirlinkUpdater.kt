package app.mg4dash.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Update of MG4-AA-Airlink (wireless Android Auto for the MG4, formerly DiAuto MG4+) from MG4Dash.
 * It carries AllGo's package com.allgo.app.androidauto, signed with the car's platform key: Android
 * checks the signature against the installed app. Only an Airlink already installed is updated, never
 * the car's stock AllGo (versionCode 1). Its own releases are on GitHub, like MG4Dash's.
 * The download goes through MG4Dash's network, the Wi-Fi first ([WifiFirst]).
 */
object AirlinkUpdater {
    private const val TAG = "AirlinkUpdate"
    const val PKG = "com.allgo.app.androidauto"
    const val NAME = "MG4Link"
    // GitHub redirects this address if the repository is renamed
    private const val API = "https://api.github.com/repos/Skittle6938/MG4Link/releases?per_page=20"
    /** Above AllGo's (1) and the former relay's (1008): the app is Airlink, not the stock AllGo. */
    private const val MIN_AIRLINK_CODE = 2000L
    /** 2.3.1-beta19: from this one, MG4Link's process ends itself after an update and starts again on the new code (beta18 is 2271). */
    private const val RESTARTS_ITSELF_CODE = 2272L
    private const val EXTRA_RESTART = "restart"

    /** The old process, still on the code it was started from, is left to restart itself: it depends on the version replaced. */
    internal fun restartsItself(replaced: Long): Boolean = replaced >= RESTARTS_ITSELF_CODE

    /**
     * One check or update at a time: a double press, or a check while the download runs, would
     * download into the same file and start two installations.
     */
    private val busy = AtomicBoolean(false)
    fun begin(): Boolean = busy.compareAndSet(false, true).also { if (!it) Log.i(TAG, "already running, ignored") }
    fun end() = busy.set(false)
    val running: Boolean get() = busy.get()

    /** Installed version ("2.2.5-beta9"), null when Airlink is not installed (stock AllGo or nothing). */
    fun installedVersion(context: Context): String? = try {
        val p = context.packageManager.getPackageInfo(PKG, 0)
        if (p.longVersionCode < MIN_AIRLINK_CODE) null
        else p.versionName?.removeSuffix("-debug")?.removeSuffix("-phone")
    } catch (_: Exception) { null }

    /** Latest Airlink release; pre-releases included if MG4Dash's "beta versions" option is ticked. Network: off the main thread. */
    fun latest(beta: Boolean, maxAgeMs: Long = Updater.CACHE_MS): Updater.Release? = Updater.latest(beta, api = API, maxAgeMs = maxAgeMs)

    fun download(context: Context, r: Updater.Release, progress: (Int) -> Unit): File =
        Updater.download(context, r, "airlink.apk", progress = progress)

    /** As "adb shell pm install -r -f --dont-kill": the old process stays up until the new code is compiled ([OldProcess]), then restarts. */
    fun install(context: Context, apk: File, version: String) {
        val replaced = try { context.packageManager.getPackageInfo(PKG, 0).longVersionCode } catch (_: Exception) { 0L }
        val id = InstallSession.install(context, PKG, apk, InstallSession.INTERNAL or InstallSession.DONT_KILL) {
            InstallSession.broadcast(context, it, Intent(context, Result::class.java).putExtra(EXTRA_RESTART, !restartsItself(replaced)))
        }
        Log.i(TAG, "$NAME $version install started (session $id)")
    }

    /** Installation result: the lock is released and the Settings screen told. */
    class Result : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
            val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            Log.i(TAG, "install result: $status $msg")
            val ok = status == PackageInstaller.STATUS_SUCCESS
            if (!ok || !intent.getBooleanExtra(EXTRA_RESTART, true)) { done(ok); return }
            val pending: PendingResult? = goAsync()
            val app = context.applicationContext
            background {
                try { OldProcess.restartMg4Link(app) } catch (e: Exception) { Log.w(TAG, "restart after the update: ${e.message}") }
                finally { done(true); pending?.finish() }
            }
        }
    }

    private fun done(ok: Boolean) { end(); listener?.invoke(ok) }
    /** Tests: run at once. */
    internal var background: (() -> Unit) -> Unit = { Thread(it, "mg4link-restart").start() }

    /** Settings screen open: notified of the result. */
    @Volatile var listener: ((Boolean) -> Unit)? = null
}
