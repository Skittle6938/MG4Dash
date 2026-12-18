package app.mg4dash.system

/**
 * Who may send MG4Dash's own broadcasts: the system's uid (MG4Dash, its rescue, MG4Radio, MG4Link, the package installer)
 * and adb. Without a permission on the receiving side, Android 9 writes a system_server "wtf" to its records at each one
 * sent by the system's uid (18/12, car's dropbox), and any app could send them.
 */
object Senders { const val PERMISSION = "android.permission.WRITE_SECURE_SETTINGS" }
