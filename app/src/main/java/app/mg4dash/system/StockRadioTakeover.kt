package app.mg4dash.system

import android.content.Context
import android.content.pm.PackageManager

/**
 * Trial (MG4Radio, 14/12): on the older firmwares (LEGACY family), Radio Dash takes the radio back from the stock radio's
 * service (com.saicmotor.service.radio) when it tries to steer the tuner. MG4Dash only holds the switch: the Global
 * [KEY] says "1" when on, "0" when off (absent: off); Radio Dash reads it at each event, nothing restarts.
 * Written "0" in maintenance mode (the car keeps its own radio there) and the choice again on leaving it, like
 * [StockRadioSwitch].
 */
object StockRadioTakeover {
    private const val TAG = "StockRadio"
    /** The option (a setting of the car, the same for every profile). */
    const val PREF = "stock_radio_takeover"
    /** Global setting read by Radio Dash. */
    const val KEY = "radiodash_stock_takeover"
    /** The stock radio's service (not its screen). */
    const val SERVICE = "com.saicmotor.service.radio"

    /** Where the option is offered: LEGACY, Radio Dash installed, the stock radio's service there. */
    fun offered(legacy: Boolean, radioDash: Boolean, service: Boolean) = legacy && radioDash && service

    /** The value Radio Dash reads: on only with the option on and out of maintenance mode. */
    internal fun value(option: Boolean, maintenance: Boolean): String = if (option && !maintenance) "1" else "0"

    /** What the Global [KEY] says: absent or anything but "1" is off. */
    internal fun on(global: String?): Boolean = global == "1"

    private fun installed(pm: PackageManager, pkg: String): Boolean =
        try { pm.getPackageInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS); true } catch (_: Exception) { false }

    fun offered(c: Context): Boolean {
        val pm = c.packageManager
        return offered(Firmware.family == Firmware.Family.LEGACY, installed(pm, StockRadioSwitch.RADIO_DASH), installed(pm, SERVICE))
    }

    fun option(c: Context): Boolean = Prefs(c).raw.getBoolean(PREF, false)

    fun setOption(c: Context, on: Boolean) {
        Prefs(c).raw.edit().putBoolean(PREF, on).apply()
        Log.i(TAG, "takeover option ${if (on) "on" else "off"}")
        apply(c, "option")
    }

    /** Writes what Radio Dash should read now ([why]: what asked, for the log); only when it changes. */
    fun apply(c: Context, why: String) {
        val want = value(option(c), Maintenance.on(c))
        val now = read(c)
        // Never written where it was never on and nothing is wanted (the key stays absent)
        if (now == want || (now == null && want == "0")) return
        try {
            android.provider.Settings.Global.putString(c.contentResolver, KEY, want)
            Log.i(TAG, "$why: takeover $now → $want")
        } catch (e: Exception) { Log.w(TAG, "$why: takeover not written: ${e.message}") }
    }

    /** Off now, whatever the option (MG4Dash about to go). */
    fun restore(c: Context, why: String) {
        if (!on(read(c))) return
        try { android.provider.Settings.Global.putString(c.contentResolver, KEY, "0"); Log.i(TAG, "$why: takeover off") }
        catch (e: Exception) { Log.w(TAG, "$why: takeover not written: ${e.message}") }
    }

    private fun read(c: Context): String? = try { android.provider.Settings.Global.getString(c.contentResolver, KEY) } catch (_: Exception) { null }
}
