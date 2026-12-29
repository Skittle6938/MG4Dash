package app.mg4dash.system

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/** Shortcuts to SAIC apps (components found on the car on 2026-10-13). */
object Apps {
    private const val TAG = "Apps"

    val VEHICLE = ComponentName("com.saicmotor.vehiclesetting", "com.saicmotor.vehiclesetting.ui.VehicleSettingActivity")
    val HVAC = ComponentName("com.saicmotor.hvac", "com.saicmotor.hvac.ui.activity.MainActivity")
    /** Old SDK firmwares (SWI68, #116): the car's own screens, as named in the SWI68 R73 launcher. */
    val VEHICLE_HMI = ComponentName("com.saicmotor.hmi.vehiclesettings", "com.saicmotor.hmi.vehiclesettings.vehicleconfig.ui.VehicleSettingsActivity")
    val HVAC_HMI = ComponentName("com.saicmotor.hmi.hvac", "com.saicmotor.hmi.hvac.hvaccontrol.ui.HvacActivity")
    val SETTINGS_HMI = ComponentName("com.saicmotor.hmi.systemsettings", "com.saicmotor.hmi.systemsettings.SettingsActivity")
    val ENERGY = ComponentName("com.saicmotor.saicev", "com.saicmotor.saicev.activity.MainActivity")
    /** SWI165: no Energy app, charging is in the vehicle settings (#60). */
    val ENERGY_SWI165 = ComponentName("com.saicmotor.hmi.vehiclesettings", "com.saicmotor.hmi.vehiclesettings.chargemanagement.ui.ChargeManagementActivity")
    val ANDROID_AUTO = ComponentName("com.allgo.app.androidauto", "com.allgo.app.androidauto.ProjectionActivity")
    /** CarPlay of the allgo stack (found on SWI68 by adammcdonagh; fallback on the package's launcher). */
    val CARPLAY = ComponentName("com.allgo.carplay.service", "com.allgo.carplay.service.CarPlayActivity")
    val SETTINGS = ComponentName("com.saicmotor.settings", "com.saicmotor.settings.ui.MainActivity")
    val RADIO = ComponentName("com.saicmotor.radio", "com.saicmotor.radio.view.RadioMainActivity")
    val MEDIA = ComponentName("com.saicmotor.media", "com.saicmotor.media.ui.activity.MainActivity")
    val MG4_CONTROL = ComponentName("com.mg4.control", "com.mg4.control.MainActivity")
    val BT_PHONE = ComponentName("com.saicmotor.btphone", "com.saicmotor.btphone.view.activity.BTPhoneMainActivity")
    /** Stock phone app of old SDK firmwares (found on SWI68 and SWI133, #88). */
    val BT_CALL = ComponentName("com.saicmotor.hmi.btcall", "com.saicmotor.hmi.btcall.BtCallActivity")

    /** Last app opening by MG4Dash (elapsedRealtime): the SAIC climate screen opened on purpose stays in front. */
    @Volatile var openedAt = 0L

    fun open(context: Context, component: ComponentName, label: String): Boolean {
        openedAt = android.os.SystemClock.elapsedRealtime()
        CallScreenGuard.openedOnPurpose(component.packageName)
        val intent = Intent(Intent.ACTION_MAIN)
            .setComponent(component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            context.startActivity(intent)
            Log.i(TAG, "opening $label (${component.flattenToShortString()})")
            true
        } catch (e: ActivityNotFoundException) {
            fallback(context, component.packageName, label)
        } catch (e: SecurityException) {
            fallback(context, component.packageName, label)
        }
    }

    /** Opens the factory SAIC radio app: `_P` (`com.saicmotor.hmi.radio`) when installed, else A9 (`com.saicmotor.radio`). */
    fun openStockRadio(context: Context): Boolean {
        val hmi = context.packageManager.getLaunchIntentForPackage("com.saicmotor.hmi.radio")
        if (hmi != null) {
            openedAt = android.os.SystemClock.elapsedRealtime()
            CallScreenGuard.openedOnPurpose("com.saicmotor.hmi.radio")
            return try {
                context.startActivity(hmi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
                Log.i(TAG, "opening stock _P radio (com.saicmotor.hmi.radio)")
                true
            } catch (_: Throwable) {
                open(context, RADIO, "Radio")
            }
        }
        return open(context, RADIO, "Radio")
    }

    /** The app exists on this firmware (known activity, package launcher or similar name): otherwise its button is hidden. */
    /** The first of [components] installed on this car (A9 or old SDK names, #116), else the first one. */
    fun stock(context: Context, vararg components: ComponentName): ComponentName =
        components.firstOrNull { available(context, it) } ?: components.first()

    fun available(context: Context, component: ComponentName): Boolean {
        val pm = context.packageManager
        return pm.resolveActivity(Intent(Intent.ACTION_MAIN).setComponent(component), 0) != null ||
            pm.getLaunchIntentForPackage(component.packageName) != null || searchLauncher(context, component.packageName) != null
    }

    /** Other known names by firmware: keywords searched in launcher packages (issue #13). */
    private val ALIASES = mapOf(
        "com.saicmotor.vehiclesetting" to listOf("vehiclesetting", "vehicle.setting", "carsetting", "vehicle"),
        "com.mg4.control" to listOf("mg4control", "mg4.control", "mg4"),
        "com.saicmotor.saicev" to listOf("saicev", "hmi.ev", "hmi.chargesettings", "chargesettings", "energy", "charging"),
        // Old firmwares (SWI68/165/133): stock climate in com.saicmotor.hmi.hvac (issue #30)
        "com.saicmotor.hvac" to listOf("hmi.hvac", "hvac", "climate", "aircondition"),
        "com.saicmotor.settings" to listOf("hmi.settings", "systemsetting", "settings"),
        "com.saicmotor.radio" to listOf("com.saicmotor.hmi.radio", "hmi.radio"),
    )

    private fun searchLauncher(context: Context, pkg: String): Intent? {
        val keys = ALIASES[pkg] ?: return null
        val pm = context.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val hit = keys.firstNotNullOfOrNull { k ->
            apps.firstOrNull { ri ->
                val p = ri.activityInfo.packageName.lowercase()
                val l = ri.loadLabel(pm).toString().lowercase().replace(" ", "")
                p != context.packageName && (p.contains(k) || l.contains(k.replace(".", "")))
            }
        } ?: return null
        return Intent(Intent.ACTION_MAIN).setClassName(hit.activityInfo.packageName, hit.activityInfo.name)
    }

    private fun fallback(context: Context, pkg: String, label: String): Boolean {
        openedAt = android.os.SystemClock.elapsedRealtime()
        CallScreenGuard.openedOnPurpose(pkg)
        val launch = context.packageManager.getLaunchIntentForPackage(pkg) ?: searchLauncher(context, pkg)
        return if (launch != null) {
            context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Log.i(TAG, "opening $label via launch intent")
            true
        } else {
            Log.w(TAG, "$label not found ($pkg)")
            app.mg4dash.ui.Toasts.show(context, context.getString(app.mg4dash.R.string.app_unavailable, label))
            false
        }
    }
}
