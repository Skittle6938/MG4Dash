package app.mg4dash.system

import android.content.pm.PackageInstaller
import android.util.Log

/** An install session filled then committed, or abandoned: never left open holding its copy of the APK. */
object InstallSession {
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
