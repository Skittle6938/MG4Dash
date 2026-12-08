package app.mg4dash.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import app.mg4dash.BuildConfig

/**
 * 08/12: while MG4Dash is the home (not in maintenance), MG4Dash Rescue holds a token of its process: its death (a
 * crash, or Android killing it for not answering, Android then forgetting the home and showing its chooser) is checked
 * at once instead of at the next 5 min watch. An older rescue without the service: the binding fails, nothing else.
 * Every stop on purpose lets go of the watch first ([beforeStop]); the rescue's own death or update: bound again.
 */
object RescueLink {
    private const val TAG = "RescueLink"
    private const val DESCRIPTOR = "app.mg4dash.rescue.Watch"
    internal const val WATCH = IBinder.FIRST_CALL_TRANSACTION
    internal const val RELEASE = IBinder.FIRST_CALL_TRANSACTION + 1
    val SERVICE = ComponentName(Rescue.PKG, "app.mg4dash.rescue.WatchService")
    /** Binding again after the rescue's binding died (its update): this long apart, this many times in a row at most. */
    internal const val REBIND_MS = 5_000L
    internal const val REBINDS = 5

    /** This process's token: Rescue links to its death. */
    private val token = Binder()
    @Volatile private var app: Context? = null
    @Volatile private var bound = false
    @Volatile private var remote: IBinder? = null
    @Volatile private var rebinds = 0
    @Volatile private var connectedAt = 0L
    private const val STEADY_MS = 60_000L
    /** Off in the emulator build (no rescue there); the tests turn it on. */
    @Volatile internal var enabled = !BuildConfig.MOCK
    private val main by lazy { Handler(Looper.getMainLooper()) }

    internal val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            remote = service
            connectedAt = android.os.SystemClock.elapsedRealtime()
            // Also when Android binds again after the rescue's process died
            if (send(service, WATCH)) Log.i(TAG, "watched by the rescue")
        }
        // The rescue's process died: Android binds again by itself when it restarts (onServiceConnected)
        override fun onServiceDisconnected(name: ComponentName?) { remote = null; Log.w(TAG, "rescue gone: waiting for it") }
        // Its package updated or removed: this binding is over, a new one asked
        override fun onBindingDied(name: ComponentName?) {
            Log.w(TAG, "rescue's binding died (updated?): binding again")
            // A binding that held a while: a new series of tries
            if (android.os.SystemClock.elapsedRealtime() - connectedAt > STEADY_MS) rebinds = 0
            synchronized(this@RescueLink) {
                app?.let { try { it.unbindService(this) } catch (_: Exception) { } }
                bound = false; remote = null
            }
            rebindLater()
        }
    }

    /** Follows the home word told to the rescue: "1" watched, anything else not. */
    @Synchronized fun sync(context: Context, word: String?) {
        if (!enabled || word == null) return
        app = context.applicationContext
        if (wanted(word)) bind(context.applicationContext) else unbind(context.applicationContext)
    }

    /** Watched only as the home: "1"; maintenance ("0", "auto") never. */
    internal fun wanted(word: String?) = word == "1"

    /** MG4Dash about to stop its own process (a restart, maintenance, an update): not a death for the rescue to check. */
    fun beforeStop() {
        if (send(remote, RELEASE)) Log.i(TAG, "stopping on purpose: the rescue let go")
    }

    private fun rebindLater() {
        if (++rebinds > REBINDS) { Log.w(TAG, "rescue not bound again after $REBINDS tries"); return }
        main.postDelayed({
            synchronized(this) {
                val c = app ?: return@postDelayed
                val word = try { android.provider.Settings.Global.getString(c.contentResolver, HomeSwitcher.KEY_HOME) } catch (_: Exception) { null }
                if (wanted(word)) bind(c)
            }
        }, REBIND_MS)
    }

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

    internal fun resetForTests() { bound = false; remote = null; rebinds = 0; connectedAt = 0L; app = null; enabled = !BuildConfig.MOCK }
}
