package app.mg4dash.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log

/**
 * The installer's answer to an install MG4Dash started (code scanning #812, #813). The receivers listening for it are
 * registered at run time, so another app on the head unit could send the same action. Two checks:
 * - the answer carries the random token put in this install's own PendingIntent, never known to another app;
 * - a confirmation window asked by the answer is opened only when it is the system's package installer, rebuilt from
 *   its component and extras (never the received Intent itself, nor its URI grants).
 * The platform key of these cars is AOSP's public test key, so a signature permission alone would not be enough.
 */
object InstallAnswer {
    private const val TAG = "InstallAnswer"
    const val EXTRA_TOKEN = "app.mg4dash.extra.INSTALL_TOKEN"

    /** A new token for one install. */
    fun newToken(): String = java.util.UUID.randomUUID().toString()

    /** [intent] for the installer's answer, with [token]. */
    fun tagged(intent: Intent, token: String): Intent = intent.putExtra(EXTRA_TOKEN, token)

    /** The answer comes from the install that holds [token]. */
    fun ours(answer: Intent, token: String): Boolean = answer.getStringExtra(EXTRA_TOKEN) == token

    /** The package of the system's installer: the system app that installs an APK. */
    internal fun systemInstaller(pm: PackageManager): String? {
        @Suppress("DEPRECATION")
        val install = Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(Uri.parse("content://x/a.apk"), "application/vnd.android.package-archive")
        val ai = pm.resolveActivity(install, PackageManager.MATCH_SYSTEM_ONLY)?.activityInfo ?: return null
        return ai.packageName.takeIf { ai.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
    }

    /**
     * The confirmation window [asked] resolves to, when it is the system installer's; null otherwise. [installer]:
     * the system installer's package ([systemInstaller]).
     */
    internal fun installerWindow(pm: PackageManager, asked: Intent, installer: String?): ComponentName? {
        if (installer == null) return null
        val ai = pm.resolveActivity(asked, 0)?.activityInfo ?: return null
        if (ai.packageName != installer) return null
        if (ai.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0) return null
        return ComponentName(ai.packageName, ai.name)
    }

    /**
     * Opens the confirmation the installer asks for in [answer] (STATUS_PENDING_USER_ACTION). True when opened; false
     * when it is not the system installer's window (nothing opened) or it failed.
     */
    fun confirm(context: Context, answer: Intent): Boolean {
        @Suppress("DEPRECATION")
        val asked = answer.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return false
        val pm = context.packageManager
        val window = installerWindow(pm, asked, systemInstaller(pm))
        if (window == null) {
            Log.w(TAG, "confirmation not opened: not the system installer's window")
            return false
        }
        // A new Intent for that window only: its action, data and extras (the session), no flags or URI grants carried over
        val open = Intent(asked.action).setDataAndType(asked.data, asked.type).setComponent(window).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        asked.extras?.let { open.putExtras(it) }
        return try {
            context.startActivity(open)  // mobsf-ignore: android_kotlin_intent_redirection (only the system installer's window, rebuilt; the answer's token checked first)
            true
        } catch (e: Exception) { Log.w(TAG, "confirmation: ${e.message}"); false }
    }
}
