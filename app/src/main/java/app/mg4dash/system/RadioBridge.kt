package app.mg4dash.system

import android.content.Context
import android.content.pm.PackageManager

/**
 * Radio Dash's bridge (MG4Radio, bridge/README.md): on SWI68 and SWI133 it can put two small apps under the names of the
 * car's own radio, its service ([SERVICE]) and its screen ([SCREEN]), as updates whose versionName starts with [PREFIX].
 * Radio Dash installs and removes them by its own setting; MG4Dash never switches these two packages off.
 *
 * Until 1.9.2-beta20 MG4Dash had two trial switches of its own: the car's radio switched off (marked in the Global
 * [OFF_KEY]), and Radio Dash taking the tuner back ("radiodash_stock_takeover", now Radio Dash's alone, never written
 * here). What the first one left switched off is switched on again ([stockRadioBack]), or the bridge would be disabled.
 */
object RadioBridge {
    private const val TAG = "RadioBridge"
    const val SCREEN = "com.saicmotor.hmi.radio"
    const val SERVICE = "com.saicmotor.service.radio"
    /** Both packages' versionName: radiodash-bridge-N, radiodash-shortcut-N. */
    const val PREFIX = "radiodash-"
    /** Global setting also read by MG4Dash Rescue: "1" while the car's own radio is off because of MG4Dash. */
    const val OFF_KEY = "mg4dash_stock_radio_off"

    /** [versionName] is the bridge's or its shortcut's (A9 or _P), not the car's own radio. */
    internal fun ours(versionName: String?): Boolean =
        versionName?.startsWith(PREFIX) == true || versionName?.startsWith(A9_PREFIX) == true

    const val A9_PKG = "com.saicmotor.radio"
    const val A9_PREFIX = "mg4dash-radio-bridge-"

    /** The packages MG4Dash (or a legacy standalone v3 Radio Dash) has replaced with radio bridges on this car. */
    fun installed(c: Context): List<String> = listOf(A9_PKG, SERVICE, SCREEN).filter { ours(versionName(c.packageManager, it)) }

    private fun versionName(pm: PackageManager, pkg: String): String? =
        try { pm.getPackageInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS).versionName } catch (_: Exception) { null }

    private fun there(pm: PackageManager, pkg: String): Boolean =
        try { pm.getPackageInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS); true } catch (_: Exception) { false }

    /**
     * The car's radio and its service switched on again, once, if an older MG4Dash had switched them off; tried again at
     * the next start if Android refuses. Never when someone else did.
     */
    fun stockRadioBack(c: Context, why: String) {
        if (!app.mg4dash.BuildConfig.MOCK) switchOn(c, why)
    }

    internal fun switchOn(c: Context, why: String) {
        val cr = c.contentResolver
        if (try { android.provider.Settings.Global.getString(cr, OFF_KEY) } catch (_: Exception) { null } != "1") return
        val pm = c.packageManager
        var ok = true
        for (pkg in listOf(SERVICE, SCREEN)) if (there(pm, pkg)) try {
            pm.setApplicationEnabledSetting(pkg, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, 0)
            Log.i(TAG, "$why: $pkg switched on again")
        } catch (e: Exception) { ok = false; Log.w(TAG, "$why: switching $pkg on refused: $e") }
        if (ok) try { android.provider.Settings.Global.putString(cr, OFF_KEY, "0") } catch (e: Exception) { Log.w(TAG, "mark: ${e.message}") }
    }
}
