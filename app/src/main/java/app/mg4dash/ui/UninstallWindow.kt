package app.mg4dash.ui

import android.app.Activity
import android.app.AlertDialog
import app.mg4dash.R
import app.mg4dash.system.AirlinkUpdater
import app.mg4dash.system.Log
import app.mg4dash.system.Mg4PlayUpdater
import app.mg4dash.system.Uninstaller

/**
 * Settings › System › Updates: uninstalling MG4Dash, MG4Radio or MG4Link (19/11, discussion #111): one line per
 * installed app, what its uninstall does, its button; each one confirmed, MG4Dash's with a long press.
 */
object UninstallWindow {
    private const val TAG = "Uninstall"

    /**
     * An app the window offers: its name, its package, whether it is installed, its version, what removing it does,
     * and whether its data stays (null: MG4Dash, its own text says it).
     */
    internal class App(val name: String, val pkg: String, val installed: Boolean, val version: String?, val what: Int, val keepsData: Boolean? = null)

    /** What removing [app] does, with what becomes of its data. */
    internal fun whatOf(a: Activity, app: App): String = listOfNotNull(a.getString(app.what),
        app.keepsData?.let { a.getString(if (it) R.string.un_data_kept else R.string.un_data_lost) }).joinToString(" ")

    internal fun apps(a: Activity): List<App> = listOf(
        App("MG4Dash", a.packageName, true, app.mg4dash.BuildConfig.VERSION_NAME, R.string.un_dash_what),
        App("MG4Link", AirlinkUpdater.PKG, AirlinkUpdater.installedVersion(a) != null, AirlinkUpdater.installedVersion(a), R.string.un_link_what,
            Uninstaller.keepsData(a, AirlinkUpdater.PKG)),
        App("MG4Play", Mg4PlayUpdater.PKG, Mg4PlayUpdater.installedVersion(a) != null, Mg4PlayUpdater.installedVersion(a), R.string.un_play_what,
            Uninstaller.keepsData(a, Mg4PlayUpdater.PKG)),
    )

    /** [removed]: called on the main thread once an app is gone (the settings refresh their update lines). */
    fun show(a: Activity, removed: () -> Unit = {}) {
        lateinit var dialog: AlertDialog
        val group = Rows.group(a)
        for (app in apps(a).filter { it.installed }) {
            val go = Rows.actionButton(a, a.getString(R.string.un_do), danger = true) {
                dialog.dismiss()
                if (app.pkg == a.packageName) confirmDash(a) else confirmApp(a, app, removed)
            }
            Rows.add(group, Rows.row(a, listOfNotNull(app.name, app.version).joinToString(" · "), whatOf(a, app), go, null))
        }
        dialog = Windows.show(a, a.getString(R.string.un_title), group, widthDp = 980)
    }

    private fun confirmApp(a: Activity, app: App, removed: () -> Unit) {
        Windows.confirm(a, a.getString(R.string.un_confirm_title, app.name), whatOf(a, app), a.getString(R.string.un_do)) {
            run(a, app.name, removed) { Uninstaller.removeApp(a.applicationContext, app.pkg) }
        }
    }

    /** MG4Dash's own: its consequences, and a long press to go ahead. */
    private fun confirmDash(a: Activity) {
        val kit = Kit(a)
        val box = kit.column()
        box.addView(Windows.message(a, a.getString(R.string.un_dash_body)).apply { setTextColor(Themes.color(a, R.color.text_value)) })
        box.addView(Windows.message(a, a.getString(R.string.un_dash_note)), kit.lp(-1, -2, t = 10))
        lateinit var d: AlertDialog
        val cancel = Rows.ghostButton(a, a.getString(R.string.cancel)) { d.dismiss() }
        val hold = Rows.actionButton(a, a.getString(R.string.un_hold), danger = true) { Toasts.show(a, R.string.un_hold) }.apply {
            setOnLongClickListener { d.dismiss(); run(a, "MG4Dash") { (Uninstaller.uninstallDash(Uninstaller.CarOps(a.applicationContext), a.packageName) { app.mg4dash.radio.bridge.BridgeInstall.installedPackages(a.applicationContext) }.failed == null).also { if (!it) { VolumeBar.giveBack(a, undone = true); GlobalCallBanner.giveBack(a, undone = true); app.mg4dash.system.HvacDrawerOverlay.giveBack(a, undone = true); app.mg4dash.climate.ClimatePopup.refresh(a); runCatching { app.mg4dash.radio.RadioEngine.syncBridgeState(a.applicationContext) } } } }; true }
        }
        d = Windows.show(a, a.getString(R.string.un_confirm_title, "MG4Dash"), box, buttons = listOf(cancel, hold))
    }

    /** Runs [work] off the main thread, then tells how it went (for MG4Dash itself, its process goes before). */
    private fun run(a: Activity, name: String, removed: () -> Unit = {}, work: () -> Boolean) {
        Toasts.show(a, a.getString(R.string.un_working))
        val app = a.applicationContext
        Thread {
            val ok = try { work() } catch (e: Exception) { Log.w(TAG, "$name: ${e.message}"); false }
            Log.i(TAG, "$name uninstall → $ok")
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toasts.show(app, if (ok) app.getString(R.string.un_done, name) else app.getString(R.string.un_failed, name), long = true)
                if (ok) removed()
            }
        }.start()
    }

}
