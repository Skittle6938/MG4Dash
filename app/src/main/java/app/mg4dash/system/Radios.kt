package app.mg4dash.system

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.net.wifi.WifiManager
import app.mg4dash.R

/**
 * The head unit's Wi-Fi and Bluetooth switched from the shortcuts menu (#217), as the stock settings pages do
 * (NetworkFragment: WifiManager.setWifiEnabled; Bluetooth page: BluetoothAdapter.enable / disable). The car's 4G goes
 * through the T-box and has no switch of its own on these firmwares: no tile for it.
 */
object Radios {
    private const val TAG = "Radios"

    enum class Kind { WIFI, BLUETOOTH }

    /** Tests: the state read and the writes, in place of the head unit's. */
    @androidx.annotation.VisibleForTesting internal var testState: MutableMap<Kind, Boolean>? = null
    /** Tests: what is connected (phone over Bluetooth, Android Auto or CarPlay). */
    @androidx.annotation.VisibleForTesting internal var testLinks: Links? = null
    /** Tests: Android refusing the switch. */
    @androidx.annotation.VisibleForTesting internal var testRefuse = false

    data class Links(val phone: Boolean, val projection: Boolean)

    private fun wifi(c: Context) = c.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    /** On, off, or null if unreadable. */
    fun on(c: Context, kind: Kind): Boolean? {
        testState?.let { return it[kind] }
        return try {
            when (kind) {
                Kind.WIFI -> wifi(c)?.let { w -> when (w.wifiState) { WifiManager.WIFI_STATE_ENABLED, WifiManager.WIFI_STATE_ENABLING -> true; WifiManager.WIFI_STATE_DISABLED, WifiManager.WIFI_STATE_DISABLING -> false; else -> null } }
                Kind.BLUETOOTH -> BluetoothAdapter.getDefaultAdapter()?.let { a -> when (a.state) { BluetoothAdapter.STATE_ON, BluetoothAdapter.STATE_TURNING_ON -> true; BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> false; else -> null } }
            }
        } catch (e: Exception) { Log.w(TAG, "$kind state: ${e.message}"); null }
    }

    /** Switches [kind] on or off; false if Android refused. */
    @android.annotation.SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun set(c: Context, kind: Kind, on: Boolean): Boolean {
        Log.i(TAG, "$kind ${if (on) "on" else "off"}")
        testState?.let { if (testRefuse) return false; it[kind] = on; return true }
        return try {
            when (kind) {
                Kind.WIFI -> wifi(c)?.setWifiEnabled(on) == true
                Kind.BLUETOOTH -> BluetoothAdapter.getDefaultAdapter()?.let { if (on) it.enable() else it.disable() } == true
            }
        } catch (e: Exception) { Log.w(TAG, "$kind ${if (on) "on" else "off"} refused: ${e.message}"); false }
    }

    private fun links(): Links = testLinks ?: Links(
        phone = BtAudio.phoneConnected(),
        projection = app.mg4dash.media.MediaHub.phoneProjecting,
    )

    /**
     * What switching [kind] off would cut, one line each, or empty when nothing is connected (no confirmation then).
     * Bluetooth: the phone's calls and music, Android Auto or CarPlay. Wi-Fi: nothing, wireless Android Auto and CarPlay
     * go through the car's hotspot, which this switch leaves on.
     */
    fun cuts(c: Context, kind: Kind): List<String> {
        val l = links()
        return when (kind) {
            Kind.BLUETOOTH -> listOfNotNull(
                c.getString(R.string.sc_cut_phone).takeIf { l.phone },
                c.getString(R.string.sc_cut_projection).takeIf { l.projection },
            )
            Kind.WIFI -> emptyList()
        }
    }
}
