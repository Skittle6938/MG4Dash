package app.mg4dash.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * #193: MG4Dash Rescue asks whether MG4Dash's main thread still answers (a frozen home froze the whole car screen
 * while its sign of life said all was well). Run on the main thread, so a frozen one never answers. Does nothing else.
 */
class PingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION) resultCode = ANSWER
    }

    companion object {
        const val ACTION = "app.mg4dash.PING"
        const val ANSWER = 1
    }
}
