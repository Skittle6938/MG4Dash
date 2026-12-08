package app.mg4dash.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import app.mg4dash.BuildConfig

/**
 * 08/12: while MG4Dash is the home (not in maintenance), MG4Dash Rescue holds a token of its process: its death (a
 * crash, or Android killing it for not answering, Android then forgetting the home and showing its chooser) is checked
 * at once instead of at the next 5 min watch. An older rescue without the service: the binding fails, nothing else.
 */
object RescueLink {
    private const val TAG = "RescueLink"
    private const val DESCRIPTOR = "app.mg4dash.rescue.Watch"
    private const val WATCH = IBinder.FIRST_CALL_TRANSACTION
    private const val RELEASE = IBinder.FIRST_CALL_TRANSACTION + 1
    val SERVICE = ComponentName(Rescue.PKG, "app.mg4dash.rescue.WatchService")

    /** This process's token: Rescue links to its death. */
    private val token = Binder()
    @Volatile private var bound = false
    @Volatile private var remote: IBinder? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            remote = service
            // Also after the rescue's own update (Android binds again)
            if (send(service, WATCH)) Log.i(TAG, "watched by the rescue")
        }
        override fun onServiceDisconnected(name: ComponentName?) { remote = null }
    }

    /** Follows the home word told to the rescue: "1" watched, anything else not. */
    @Synchronized fun sync(context: Context, word: String?) {
        if (BuildConfig.MOCK || word == null) return
        if (wanted(word)) bind(context.applicationContext) else unbind(context.applicationContext)
    }

    /** Watched only as the home: "1"; maintenance ("0", "auto") never. */
    internal fun wanted(word: String?) = word == "1"

    private fun bind(context: Context) {
        if (bound) return
        bound = try {
            context.bindService(Intent().setComponent(SERVICE), connection, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) { Log.w(TAG, "bind: ${e.message}"); false }
        if (!bound) {
            Log.i(TAG, "no watch service in this rescue")
            try { context.unbindService(connection) } catch (_: Exception) { }
        }
    }

    private fun unbind(context: Context) {
        if (!bound) return
        send(remote, RELEASE)
        try { context.unbindService(connection) } catch (_: Exception) { }
        bound = false; remote = null
        Log.i(TAG, "no longer watched by the rescue")
    }

    private fun send(service: IBinder?, code: Int): Boolean {
        service ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeStrongBinder(token)
            service.transact(code, data, reply, 0)
        } catch (e: Exception) { Log.w(TAG, "rescue: ${e.message}"); false }
        finally { data.recycle(); reply.recycle() }
    }

    internal fun boundForTests() = bound
}
