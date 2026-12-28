package app.mg4dash.car

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import app.mg4dash.system.Log

/**
 * SAIC climate page of old firmwares (#62): "hvac page" window of the system UI, opened by
 * the climate key under the screen (288) or when the climate is turned on. No setting disables it; it is
 * closed as SystemUI itself does, through its exported StartActivityService (transaction 2 =
 * stopHVAC). Found in the SWI68, SWI133 and XPower SystemUI; absent on SWI69. SWI68 R59, R63, R69 and R73
 * (#112) answer as com.saicmotor.sdk.external.IPageService, whose transaction 2 is closeHvac, the same close.
 */
object SaicHvacPage {
    private const val TAG = "HvacPage"
    private const val ACTION = "com.android.systemui.saicmotor.action.StartActivity"
    private const val DESCRIPTOR = "com.android.systemui.IStartActivityService"
    /** SWI68 R59 to R73 (#112): openHvac = 1, closeHvac = 2, no arguments, checked in their SystemUI. */
    private const val PAGE_SERVICE = "com.saicmotor.sdk.external.IPageService"
    private const val TX_STOP_HVAC = 2
    private const val BIND_STALL_MS = 5_000L
    private const val PENDING_CLOSE_MS = 3_000L

    @Volatile private var binder: IBinder? = null
    /** The service's own name, asked once connected: not the same on every SWI68 (#112, R69 refused ours). */
    @Volatile private var descriptor: String? = DESCRIPTOR
    @Volatile private var binding = false
    @Volatile private var bindingSince = 0L
    @Volatile private var pendingCloseAt = 0L
    private var activeConn: ServiceConnection? = null

    /**
     * Name to send for [actual], the service's own: it, when it is a StartActivityService under another package or
     * the IPageService of SWI68 R59 to R73 (transaction 2 = closeHvac);
     * null when it is another interface, so that transaction 2 calls nothing else. Unknown: the usual name.
     */
    internal fun descriptorFor(actual: String?): String? = when {
        actual == null || actual.isEmpty() -> DESCRIPTOR
        actual == DESCRIPTOR || actual == PAGE_SERVICE || actual.substringAfterLast('.') == "IStartActivityService" -> actual
        else -> null
    }

    private fun releaseConn(app: Context, conn: ServiceConnection) {
        synchronized(this) {
            if (activeConn !== conn) return
            activeConn = null
            binder = null
            binding = false
            bindingSince = 0L
        }
        try { app.unbindService(conn) } catch (_: Exception) {}
    }

    private fun bind(ctx: Context) {
        val app = ctx.applicationContext
        val stale: ServiceConnection?
        val conn: ServiceConnection
        synchronized(this) {
            val now = SystemClock.elapsedRealtime()
            if (binder?.isBinderAlive == true) return
            if (binding && now - bindingSince <= BIND_STALL_MS) return
            stale = activeConn
            binding = true
            bindingSince = now
            conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    val actual = try { service?.interfaceDescriptor } catch (e: Exception) { null }
                    val resolved = descriptorFor(actual)
                    val shouldClose: Boolean
                    synchronized(this@SaicHvacPage) {
                        if (activeConn !== this) return
                        descriptor = resolved
                        binder = service
                        binding = false
                        bindingSince = 0L
                        val pending = pendingCloseAt
                        shouldClose = resolved != null && pending != 0L && SystemClock.elapsedRealtime() - pending <= PENDING_CLOSE_MS
                        pendingCloseAt = 0L
                    }
                    Log.i(TAG, "SystemUI StartActivityService connected (interface ${actual ?: "?"}${if (resolved == null) ", not closable" else ""})")
                    if (shouldClose) Thread({ close(app) }, "hvac-close").start()
                }
                override fun onServiceDisconnected(name: ComponentName?) {
                    synchronized(this@SaicHvacPage) {
                        if (activeConn !== this) return
                        binder = null; binding = false; bindingSince = 0L
                    }
                }
                override fun onBindingDied(name: ComponentName?) { releaseConn(app, this) }
                override fun onNullBinding(name: ComponentName?) { releaseConn(app, this) }
            }
            activeConn = conn
        }
        if (stale != null) try { app.unbindService(stale) } catch (_: Exception) {}
        val explicit = Intent(ACTION).setPackage("com.android.systemui")
            .setComponent(ComponentName("com.android.systemui", "com.android.systemui.StartActivityService"))
        val ok = try {
            app.bindService(explicit, conn, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) { Log.w(TAG, "bind: ${e.message}"); false }
            || try {
                app.bindService(Intent(ACTION).setPackage("com.android.systemui"), conn, Context.BIND_AUTO_CREATE)
            } catch (e: Exception) { Log.w(TAG, "bind fallback: ${e.message}"); false }
        if (!ok) {
            releaseConn(app, conn)
            Log.i(TAG, "SystemUI StartActivityService not available on this firmware")
        }
    }

    /** Prepares the connection (old firmwares only), to be able to close the page without waiting. */
    fun prepare(ctx: Context) { if (app.mg4dash.system.Firmware.family != app.mg4dash.system.Firmware.Family.A9) bind(ctx) }

    /** Closes the SAIC climate page; false if the service cannot be reached. */
    fun close(ctx: Context, quiet: Boolean = false): Boolean {
        val b = binder?.takeIf { it.isBinderAlive } ?: run {
            pendingCloseAt = SystemClock.elapsedRealtime()
            bind(ctx)
            return false
        }
        pendingCloseAt = 0L
        val token = descriptor ?: run { Log.w(TAG, "stopHVAC not sent: another interface on this firmware"); return false }
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(token)
            b.transact(TX_STOP_HVAC, data, reply, 0)
            reply.readException()
            if (!quiet) Log.i(TAG, "SAIC climate page closed (stopHVAC)")
            true
        } catch (e: Exception) { Log.w(TAG, "stopHVAC: ${e.message}"); false }
        finally { data.recycle(); reply.recycle() }
    }
}
