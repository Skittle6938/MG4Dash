package app.mg4dash.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * The car's 360 camera app, opened and closed as the car itself does it, whose way depends on the firmware (#33, #238):
 * - The service of com.saicmotor.avm or com.saicmotor.hmi.aroundview (START_ENTER / STOP), as the SAIC launcher.
 * - SWI165 and SWI68: aroundview's screen, closed by a broadcast, as their SystemUI (CustomKeyHandler, read in both).
 * startService gives null, without a word, when the service does not exist: the app's own screen then.
 */
object Camera360 {
    private const val TAG = "Camera360"
    private const val AVM = "com.saicmotor.avm"
    private const val AROUND = "com.saicmotor.hmi.aroundview"
    private const val SCREEN = "com.saicmotor.hmi.aroundview.AVMActivity"
    private val SERVICES = mapOf(AVM to "com.saicmotor.avm.service.SaicMotorAvmService", AROUND to "com.saicmotor.hmi.aroundview.AvmService")
    /** The car's star key opens the screen up to this speed only. */
    private const val STAR_MAX_KMH = 15f

    fun its(pkg: String?) = pkg in SERVICES
    fun installed(c: Context): String? = SERVICES.keys.firstOrNull { Firmware.installed(c, it) }

    /** The way the camera was last opened by MG4Dash, whatever the firmware's usual one; null: not by MG4Dash. */
    internal enum class Way { SERVICE, SCREEN }
    @Volatile internal var openedBy: Way? = null

    /** The camera is the top task: not so on every firmware (#33). */
    internal var onTop: (Context, String) -> Boolean = { c, pkg -> WheelShortcuts.topPackage(c) == pkg }

    /** The camera shows as a screen: seen as the top task, no need to remember it was opened. */
    internal fun shownAsScreen(pkg: String, gen: Firmware.Gen) = openedBy?.let { it == Way.SCREEN } ?: asScreen(pkg, gen)

    /** Opened as a screen, which is then the top task. */
    internal fun asScreen(pkg: String, gen: Firmware.Gen) = pkg == AROUND && (gen == Firmware.Gen.SWI165 || gen == Firmware.Gen.SWI68)

    /** [kmh]: read only where the limit exists; null: never known since the start. */
    internal fun starAllowed(pkg: String, gen: Firmware.Gen, kmh: () -> Float?) = !asScreen(pkg, gen) || (kmh() ?: 0f) <= STAR_MAX_KMH

    /** False when nothing could be opened. */
    fun open(c: Context, pkg: String, gen: Firmware.Gen = Firmware.gen): Boolean {
        openedBy = null
        if (asScreen(pkg, gen) && screen(c, Intent().setComponent(ComponentName(pkg, SCREEN)))) return true
        if (service(c, pkg, "com.saicmotor.avm.START_ENTER")) { openedBy = Way.SERVICE; return true }
        val app = c.packageManager.getLaunchIntentForPackage(pkg)
        if (app == null) { Log.w(TAG, "$pkg: no service, no screen"); return false }
        return screen(c, app)
    }

    fun close(c: Context, pkg: String, gen: Firmware.Gen = Firmware.gen): Boolean {
        val by = openedBy; openedBy = null
        if (!asScreen(pkg, gen) || by == Way.SERVICE) return service(c, pkg, "com.saicmotor.avm.STOP") || leave(c, pkg)
        c.sendBroadcast(Intent("com.android.systemui.ACTION_HARD_KEY_APP_CLOSE").putExtra("PACKAGE_NAME", pkg))
        Log.i(TAG, "$pkg asked to close")
        return true
    }

    /** No service to close it: the screen is left for MG4Dash's home, only when the camera is the one in front. */
    private fun leave(c: Context, pkg: String): Boolean {
        if (!onTop(c, pkg)) return false
        return try {
            c.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(HomeSwitcher.ours(c))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            Log.i(TAG, "$pkg has no service to close it: back home"); true
        } catch (e: Exception) { Log.w(TAG, "back home: ${e.message}"); false }
    }

    private fun service(c: Context, pkg: String, action: String): Boolean {
        val svc = SERVICES[pkg] ?: return false
        return try {
            (c.startService(Intent(action).setComponent(ComponentName(pkg, svc))) != null)
                .also { if (it) Log.i(TAG, "$action -> $svc") else Log.w(TAG, "$svc does not exist") }
        } catch (e: Exception) { Log.w(TAG, "$svc: ${e.message}"); false }
    }

    private fun screen(c: Context, i: Intent): Boolean = try {
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); openedBy = Way.SCREEN; Log.i(TAG, "screen ${i.component?.className} opened"); true
    } catch (e: Exception) { Log.w(TAG, "screen ${i.component?.className}: ${e.message}"); false }
}
