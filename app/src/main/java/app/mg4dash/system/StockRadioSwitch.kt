package app.mg4dash.system

import android.content.Context
import android.content.pm.PackageManager

/**
 * Trial (MG4Radio #6, 04/12, the owner "Oui essayons ça"): on the older firmwares (LEGACY family) Radio Dash runs beside the
 * car's own radio app, and a press of the wheel's right joystick reaches both (Radio Dash through MG4Dash's relay, the
 * stock radio through the SAIC launcher): two radios steering one tuner, the DAB restarting. With this option on, the
 * stock radio app (com.saicmotor.hmi.radio) is switched off (Android's "disabled" state, nothing uninstalled), so the
 * wheel's keys only reach Radio Dash. Its service (com.saicmotor.service.radio) is switched off with it (MG4Radio #215,
 * SWI68 R46): it listens to the wheel's hard keys by itself (HardKeyEventReceiver, next/previous/seek on the DAB tuner
 * while the radio is the audio source) and holds its own tuner sessions, so it kept changing the station beside Radio
 * Dash. MG4Dash only reads the radio through that service without Radio Dash ([app.mg4dash.media.MediaHub]'s legacy
 * radio), and the option needs Radio Dash, so nothing of MG4Dash's is lost.
 *
 * Both switched on again by themselves as soon as the option is off, Radio Dash is gone or switched off, maintenance mode starts
 * (the car keeps its own radio there) or the firmware is not LEGACY; switched off again on leaving maintenance mode if
 * the option is still on. The Global [KEY] tells MG4Dash Rescue to put it back if MG4Dash goes meanwhile.
 */
object StockRadioSwitch {
    private const val TAG = "StockRadio"
    const val STOCK_RADIO = RadioDashGuard.STOCK_RADIO
    const val RADIO_DASH = RadioDashGuard.RADIO_DASH
    /** The stock radio's service, switched off and on with its app. */
    const val SERVICE = StockRadioTakeover.SERVICE
    /** The option (a setting of the car, the same for every profile). */
    const val PREF = "stock_radio_off"
    /** Global setting read by MG4Dash Rescue: "1" while MG4Dash keeps the stock radio switched off. */
    const val KEY = "mg4dash_stock_radio_off"

    enum class Action { SWITCH_OFF, SWITCH_ON, NONE }

    /** Where the option is offered: LEGACY, Radio Dash installed, the stock radio there. */
    fun offered(legacy: Boolean, radioDash: Boolean, stockRadio: Boolean) = legacy && radioDash && stockRadio

    /**
     * What to do now. [stockOff]: the stock radio is switched off now; [marked]: MG4Dash switched it off. It is switched
     * on again only when MG4Dash switched it off ([marked]), never when someone else did.
     */
    internal fun decide(option: Boolean, legacy: Boolean, radioDash: Boolean, radioDashEnabled: Boolean, stockRadio: Boolean,
                        maintenance: Boolean, stockOff: Boolean, marked: Boolean): Action {
        val wanted = option && legacy && radioDash && radioDashEnabled && stockRadio && !maintenance
        return when {
            wanted && !stockOff -> Action.SWITCH_OFF
            wanted && stockOff && !marked -> Action.NONE
            !wanted && marked -> Action.SWITCH_ON
            else -> Action.NONE
        }
    }

    /**
     * The service follows the app: off while MG4Dash keeps the stock radio off ([markedAfter]), on again otherwise when it
     * is off ([serviceOff]) and MG4Dash had it off ([markedBefore]). Also catches up the service of a car where only the
     * app was switched off (versions before #215).
     */
    internal fun decideService(markedBefore: Boolean, markedAfter: Boolean, serviceOff: Boolean): Action = when {
        markedAfter && !serviceOff -> Action.SWITCH_OFF
        !markedAfter && markedBefore && serviceOff -> Action.SWITCH_ON
        else -> Action.NONE
    }

    private fun installed(pm: PackageManager, pkg: String): Boolean =
        try { pm.getPackageInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS); true } catch (_: Exception) { false }

    private fun state(pm: PackageManager, pkg: String): Int? = try { pm.getApplicationEnabledSetting(pkg) } catch (_: Exception) { null }

    private fun enabled(s: Int?) = s == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT || s == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    private fun stateName(s: Int?) = when (s) {
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> "default"
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> "enabled"
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> "disabled"
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER -> "disabled (user)"
        null -> "absent"
        else -> "state $s"
    }

    /** Offered on this car now. */
    fun offered(c: Context): Boolean {
        val pm = c.packageManager
        return offered(Firmware.family == Firmware.Family.LEGACY, installed(pm, RADIO_DASH), installed(pm, STOCK_RADIO))
    }

    fun option(c: Context): Boolean = Prefs(c).raw.getBoolean(PREF, false)

    fun setOption(c: Context, on: Boolean) {
        Prefs(c).raw.edit().putBoolean(PREF, on).apply()
        Log.i(TAG, "option ${if (on) "on" else "off"}")
        apply(c, "option")
    }

    /** Puts the stock radio where it should be now ([why]: what asked, for the log). Off the main thread or not: quick. */
    fun apply(c: Context, why: String) {
        if (app.mg4dash.BuildConfig.MOCK) return
        val pm = c.packageManager
        val stock = state(pm, STOCK_RADIO).takeIf { installed(pm, STOCK_RADIO) }
        val service = state(pm, SERVICE).takeIf { installed(pm, SERVICE) }
        val rd = state(pm, RADIO_DASH).takeIf { installed(pm, RADIO_DASH) }
        val marked = marked(c)
        val action = decide(option(c), Firmware.family == Firmware.Family.LEGACY, rd != null, enabled(rd), stock != null,
            Maintenance.on(c), stock != null && !enabled(stock), marked)
        var markedAfter = marked
        if (action != Action.NONE) {
            try {
                pm.setApplicationEnabledSetting(STOCK_RADIO, target(action), 0)
                markedAfter = action == Action.SWITCH_OFF
                mark(c, markedAfter)
            } catch (e: Exception) {
                Log.w(TAG, "$why: stock radio ${stateName(stock)}, switching it ${word(action)} refused: $e")
            }
        }
        val serviceAction = if (service == null) Action.NONE else decideService(marked, markedAfter, !enabled(service))
        if (serviceAction != Action.NONE) {
            try { pm.setApplicationEnabledSetting(SERVICE, target(serviceAction), 0) }
            catch (e: Exception) { Log.w(TAG, "$why: stock radio service ${stateName(service)}, switching it ${word(serviceAction)} refused: $e") }
        }
        Log.i(TAG, "$why: app ${stateName(stock)} → ${stateName(state(pm, STOCK_RADIO).takeIf { stock != null })}, " +
            "service ${stateName(service)} → ${stateName(state(pm, SERVICE).takeIf { service != null })} (option ${option(c)}, " +
            "Radio Dash ${stateName(rd)}, family ${Firmware.family}, maintenance ${Maintenance.on(c)})")
    }

    private fun target(a: Action) =
        if (a == Action.SWITCH_OFF) PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT

    private fun word(a: Action) = if (a == Action.SWITCH_OFF) "off" else "on"

    /** The stock radio and its service back now if MG4Dash switched them off, whatever the option (MG4Dash about to go). */
    fun restore(c: Context, why: String) {
        if (app.mg4dash.BuildConfig.MOCK || !marked(c)) return
        val pm = c.packageManager
        try {
            pm.setApplicationEnabledSetting(STOCK_RADIO, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, 0)
            if (installed(pm, SERVICE)) pm.setApplicationEnabledSetting(SERVICE, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, 0)
            mark(c, false)
            Log.i(TAG, "$why: stock radio and its service switched on again")
        } catch (e: Exception) { Log.w(TAG, "$why: switching the stock radio on refused: $e") }
    }

    private fun marked(c: Context): Boolean = try {
        android.provider.Settings.Global.getString(c.contentResolver, KEY) == "1"
    } catch (_: Exception) { false }

    private fun mark(c: Context, off: Boolean) {
        try { android.provider.Settings.Global.putString(c.contentResolver, KEY, if (off) "1" else "0") }
        catch (e: Exception) { Log.w(TAG, "mark: ${e.message}") }
    }
}
