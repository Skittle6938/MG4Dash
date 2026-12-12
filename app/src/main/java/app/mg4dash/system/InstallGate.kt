package app.mg4dash.system

import android.content.Context

/**
 * An install (MG4Dash, MG4Link, Radio Dash) is refused only in maintenance mode, whatever the speed (12/12: an
 * update installs while driving).
 */
object InstallGate {
    fun allowed(context: Context): Boolean = !Maintenance.blocks(context, "install")
}
