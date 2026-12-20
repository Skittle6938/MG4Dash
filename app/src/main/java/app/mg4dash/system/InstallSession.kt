package app.mg4dash.system

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.util.Log
import java.io.File

/** An install session filled then committed, or abandoned: never left open holding its copy of the APK. */
object InstallSession {
    /** INSTALL_INTERNAL, like "pm install -f": the car refuses non-system apps on internal storage without it. */
    const val INTERNAL = 0x00000010
    /** INSTALL_DONT_KILL_APP: the app stays up until its new code is compiled, then it is restarted ([Updater], [OldProcess]). */
    const val DONT_KILL = 0x00001000

    /** Tests: each session's parameters (Robolectric's installer does not keep the flags). */
    internal var asked: ((PackageInstaller.SessionParams) -> Unit)? = null

    /** [apk] installed as [pkg] with the installer's [flags]; its answer sent to [sender] (given the session id). The id. */
    fun install(context: Context, pkg: String, apk: File, flags: Int = INTERNAL, sender: (Int) -> IntentSender): Int {
        val pi = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(pkg)
            setInstallLocation(PackageInfo.INSTALL_LOCATION_INTERNAL_ONLY)
            try {
                val f = javaClass.getField("installFlags")
                f.setInt(this, f.getInt(this) or flags)
            } catch (e: Exception) { Log.w("InstallSession", "install flags: ${e.message}") }
        }
        asked?.invoke(params)
        val id = pi.createSession(params)
        fill(pi, id) { s ->
            apk.inputStream().use { input -> s.openWrite("base.apk", 0, apk.length()).use { o -> input.copyTo(o, 1 shl 16); s.fsync(o) } }
            s.commit(sender(id))
        }
        return id
    }

    /** The installer's answer for session [id] as a broadcast of [intent] (explicit; the installer fills the status extras in). */
    fun broadcast(context: Context, id: Int, intent: Intent): IntentSender =
        PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT).intentSender  // mobsf-ignore: android_kotlin_pending_intent_not_immutable (the installer fills the status extras in; explicit intent)

    inline fun fill(pi: PackageInstaller, id: Int, block: (PackageInstaller.Session) -> Unit) {
        var ok = false
        try {
            pi.openSession(id).use { block(it) }
            ok = true
        } finally {
            if (!ok) try { pi.abandonSession(id) } catch (e: Exception) { Log.w("InstallSession", "abandon $id: ${e.message}") }
        }
    }
}
