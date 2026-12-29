package app.mg4dash.radio.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.mg4dash.system.Maintenance

/** Checks and keeps the unified radio bridge (A9 or _P) in place at boot and after updates. */
class BridgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (Maintenance.on(context)) return
        if (action == Intent.ACTION_BOOT_COMPLETED) {
            BridgeInstall.booted(context)
        }
        BridgeInstall.check(context, action)
    }
}
