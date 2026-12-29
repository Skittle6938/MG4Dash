package app.mg4dash.ui.navigation

import android.app.Activity
import app.mg4dash.MainActivity
import app.mg4dash.ui.Dock

/**
 * Centralized inline vs standalone page router extracted from `MainActivity.companion`.
 * Decouples `Dock` and `system/` callers from referencing `MainActivity` directly.
 */
object PageRouter {
    var activeInlinePage: Dock.Page?
        get() = MainActivity.activeInlinePage
        set(value) { MainActivity.activeInlinePage = value }

    fun canRouteInline(page: Dock.Page): Boolean = MainActivity.canRouteInline(page)

    fun openPage(activity: Activity, page: Dock.Page) = MainActivity.openPage(activity, page)
}
