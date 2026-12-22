package app.mg4dash.car

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import app.mg4dash.system.Log

/**
 * SWI133 and SWI68 R71 (WinClose 1.3): the windows through `com.saicmotor.service.vehicle`'s VehicleService, whose hub
 * gives an IVehicleControlService with one call per window (float: 0 stop, 1 up, 2 down, 3 auto up, 4 auto down)
 * and its getters (position 0 to 100, 0 = closed; only the driver's is a real reading). Its IVehicleConditionService
 * gives the ignition (0 off, 1 acc, 2 run, 3 crank), and IVehiclePropertyService the driver's door.
 */
object VehicleServiceWindows {
    private const val TAG = "Windows"
    private const val PACKAGE = "com.saicmotor.service.vehicle"
    private const val ACTION = "com.saicmotor.service.vehicle.VehicleService"
    private const val HUB_DESC = "com.saicmotor.sdk.vehiclesettings.IHubService"
    private const val CTRL_DESC = "com.saicmotor.sdk.vehiclesettings.IVehicleControlService"
    private const val COND_DESC = "com.saicmotor.sdk.vehiclesettings.IVehicleConditionService"
    private const val PROP_DESC = "com.saicmotor.sdk.vehiclesettings.IVehiclePropertyService"
    private const val TX_HUB_GET_SERVICE = 1
    /** get / set by window: FL, FR, RL, RR. */
    private val TX_GET = intArrayOf(5, 7, 9, 11)
    private val TX_SET = intArrayOf(6, 8, 10, 12)
    private const val TX_GET_IGNITION = 4
    private const val TX_PROP_GET_INT = 6
    /** Driver's door: 0 closed, 1 open, 2 ajar, 3 wide open. */
    private const val SIGNAL_DRIVER_DOOR = 100859990
    const val IGNITION_CRANK = 3

    @Volatile private var ctrl: IBinder? = null
    @Volatile private var cond: IBinder? = null
    @Volatile private var prop: IBinder? = null
    @Volatile private var asked = false

    val ready get() = ctrl != null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            service ?: return
            ctrl = hubGet(service, "vehiclecontrol"); cond = hubGet(service, "vehiclecondition"); prop = hubGet(service, "vehicleproperty")
            Log.i(TAG, "vehicle service: control ${ctrl != null}, condition ${cond != null}, property ${prop != null}")
        }
        override fun onServiceDisconnected(name: ComponentName?) { ctrl = null; cond = null; prop = null }
    }

    /** Binds once (a few tries); nothing on firmwares without the package. */
    fun bind(context: Context, attempt: Int = 0) {
        if (ctrl != null || (asked && attempt == 0)) return
        asked = true
        if (attempt >= 6) { Log.i(TAG, "vehicle service: not available"); return }
        val ok = try { context.applicationContext.bindService(Intent(ACTION).setPackage(PACKAGE), connection, Context.BIND_AUTO_CREATE) } catch (_: Exception) { false }
        if (!ok) Handler(Looper.getMainLooper()).postDelayed({ bind(context, attempt + 1) }, 5_000)
    }

    private fun hubGet(hub: IBinder, key: String): IBinder? = try {
        val d = Parcel.obtain(); val r = Parcel.obtain()
        try { d.writeInterfaceToken(HUB_DESC); d.writeString(key); hub.transact(TX_HUB_GET_SERVICE, d, r, 0); r.readException(); r.readStrongBinder() }
        finally { d.recycle(); r.recycle() }
    } catch (e: Exception) { Log.w(TAG, "vehicle service $key: ${e.message}"); null }

    fun set(index: Int, cmd: Int): Boolean {
        val b = ctrl ?: return false
        return try {
            val d = Parcel.obtain()
            try { d.writeInterfaceToken(CTRL_DESC); d.writeFloat(cmd.toFloat()); b.transact(TX_SET[index], d, null, IBinder.FLAG_ONEWAY) } finally { d.recycle() }
            true
        } catch (_: Exception) { false }
    }

    /** Position 0 (closed) to 100, or null. */
    fun position(index: Int): Float? = call(ctrl, CTRL_DESC, TX_GET[index]) { it.readFloat() }?.takeIf { it in 0f..100f }

    fun ignition(): Int? = call(cond, COND_DESC, TX_GET_IGNITION) { it.readInt() }?.takeIf { it >= 0 }

    /** Driver's door open (1, 2, 3) or closed (0); null if unreadable. */
    fun driverDoorOpen(): Boolean? {
        val b = prop ?: return null
        return try {
            val d = Parcel.obtain(); val r = Parcel.obtain()
            try { d.writeInterfaceToken(PROP_DESC); d.writeInt(SIGNAL_DRIVER_DOOR); b.transact(TX_PROP_GET_INT, d, r, 0); r.readException(); r.readInt() }
            finally { d.recycle(); r.recycle() }
        } catch (_: Exception) { -1 }.takeIf { it >= 0 }?.let { it != 0 }
    }

    private fun <T> call(b: IBinder?, desc: String, tx: Int, read: (Parcel) -> T): T? {
        b ?: return null
        return try {
            val d = Parcel.obtain(); val r = Parcel.obtain()
            try { d.writeInterfaceToken(desc); b.transact(tx, d, r, 0); r.readException(); read(r) } finally { d.recycle(); r.recycle() }
        } catch (_: Exception) { null }
    }
}
