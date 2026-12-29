package app.mg4dash.settings

import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.system.ConnectionToggle
import app.mg4dash.system.HomeConfirm
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Rescue
import app.mg4dash.ui.ShortcutsPanel
import app.mg4dash.ui.Soft
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Toasts
import app.mg4dash.ui.Windows

/**
 * Controls home-launcher replacement, Valet / Service mode, home status label,
 * and automatic style sync when the user switches home layout style.
 */
internal class HomeReplacementController(
    private val activity: SettingsActivity,
    private val homeStateView: () -> TextView?,
    private val builtSimple: () -> Boolean,
) {
    fun confirmReplace() {
        // #193: never the home without its safety net: the rescue of this version installed and answering first
        if (!Rescue.ready(activity)) {
            Log.w("Valet", "replacing SAIC home refused: MG4Dash Rescue ${Rescue.installedVersion(activity)} not ready (${Rescue.installError(activity)})")
            Rescue.prepare(activity)
            // 1.9.1 review: a rescue that cannot be installed must not keep MG4Dash off for good: after a while the
            // driver may go on without it, warned of what is lost
            if (Rescue.refused(activity)) {
                Windows.confirm(
                    activity,
                    activity.getString(R.string.st_replace_no_rescue_title),
                    Rescue.refusalText(activity) + "\n\n" + activity.getString(R.string.st_replace_no_rescue_msg),
                    activity.getString(R.string.st_replace_anyway),
                    danger = true,
                ) {
                    Log.w("Valet", "replacing SAIC home without MG4Dash Rescue, the driver warned")
                    replaceNow()
                }
            } else {
                Toasts.show(activity, Rescue.refusalText(activity), long = true)
            }
            return
        }
        Rescue.refusalsDone(activity)
        Windows.confirm(
            activity,
            activity.getString(R.string.st_replace),
            activity.getString(R.string.st_replace_msg),
            activity.getString(R.string.st_replace_btn),
            danger = false,
        ) { replaceNow() }
    }

    private fun replaceNow() {
        val ok = HomeSwitcher.replaceStock(activity)
        Log.i("Valet", "replacing SAIC home → $ok")
        // #196: confirmed by a touch within 30 s, or the rescue puts SAIC home back
        if (ok) {
            HomeConfirm.start(activity)
            HomeConfirm.show(activity)
        }
        ShortcutsPanel.GlobalStrip.update(activity)
        refreshHome()
        toastState(ok)
    }

    fun confirmValet() {
        Windows.confirm(
            activity,
            activity.getString(R.string.st_valet),
            activity.getString(R.string.st_valet_msg),
            activity.getString(R.string.activate),
            danger = false,
        ) {
            val ok = HomeSwitcher.switchToStock(activity)
            // Phone connection cut by a long press: restored for the dealership
            ConnectionToggle.restore(activity)
            Log.i("Valet", "Maintenance mode → $ok")
            ShortcutsPanel.GlobalStrip.update(activity)
            refreshHome()
            toastState(ok)
            // From now on nothing but the three-finger gesture (19/11): restarted in its light form
            if (ok) Maintenance.restartLight(activity)
        }
    }

    private fun toastState(ok: Boolean) {
        Toasts.show(activity, activity.getString(if (ok) R.string.st_home_changed else R.string.st_failed))
    }

    fun refreshHome() {
        val homeState = homeStateView() ?: return
        val cur = HomeSwitcher.currentHome(activity)
        homeState.text = activity.getString(
            R.string.st_current_home,
            when (cur) {
                HomeSwitcher.STOCK -> activity.getString(R.string.st_home_stock)
                HomeSwitcher.ours(activity) -> "MG4Dash"
                null -> activity.getString(R.string.st_home_none)
                else -> cur.flattenToShortString()
            },
        )
    }

    /** Until a style is chosen it follows the home (Soft on Simple): drawn again at once. */
    fun followHome() {
        if (activity.prefs.softStyle != Soft.on(activity) || (activity.prefs.homeStyle == 1) != builtSimple()) {
            activity.onThemeChanged()
        } else {
            Themes.publish(activity)
        }
    }
}
