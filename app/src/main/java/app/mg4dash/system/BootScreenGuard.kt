package app.mg4dash.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/**
 * MG4Dash's startup screen ([app.mg4dash.ui.BootSplashActivity]) kept the only home of its kind (#222, discussion 221).
 *
 * Before the car's Android session is unlocked, Android opens only "directBootAware" homes. Ours is one, at priority
 * −1. Another launcher with the same kind of startup screen at the same priority (MG4Launcher has one) leaves Android
 * with two equal choices before the unlock: the default home picked by the driver does not count then. On two SWI69
 * R33 cars the start-up then never ended (MG logo for ever), so nothing that waits for it could run (MG4Dash Rescue,
 * the USB stick, the steering wheel stars).
 *
 * The startup screen is off in the manifest and switched on only while no other such home can tie or beat it: a new
 * MG4Dash next to another launcher never brings the tie, even before its first start. Checked at each start and when
 * an app is installed, changed or removed.
 */
object BootScreenGuard {
    private const val TAG = "BootScreen"
    const val SPLASH = "app.mg4dash.ui.BootSplashActivity"
    /** Our startup screen's priority, as in the manifest. */
    const val OWN_PRIORITY = -1
    private val OURS = setOf("app.mg4dash", "app.mg4dash.rescue")

    /** A home Android could open: [directBoot] when it can before the unlock, [system] when part of the car's software. */
    data class Home(val pkg: String, val cls: String, val priority: Int, val directBoot: Boolean, val system: Boolean)

    /** The other homes that would tie with or beat our startup screen before the unlock. */
    internal fun rivals(homes: List<Home>): List<Home> =
        homes.filter { it.directBoot && it.pkg !in OURS && it.priority >= OWN_PRIORITY }

    /** Launchers added by the driver among [rivals]: named in the settings. */
    internal fun addedLaunchers(rivals: List<Home>): List<String> = rivals.filter { !it.system }.map { it.pkg }.distinct()

    /** The homes installed and switched on, from Android. */
    fun homes(context: Context): List<Home> = try {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.queryIntentActivities(home,
            PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE).mapNotNull { ri ->
            val ai = ri.activityInfo ?: return@mapNotNull null
            Home(ai.packageName, ai.name, ri.priority, ai.directBootAware,
                ai.applicationInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0)
        }
    } catch (e: Exception) { Log.w(TAG, "homes: ${e.message}"); emptyList() }

    /** Tests and screenshots: the launcher names the settings show, instead of Android's. */
    @Volatile internal var demo: List<String>? = null

    /** Other launchers' packages that keep our startup screen off, for the settings. */
    fun conflicting(context: Context): List<String> = addedLaunchers(rivals(homes(context)))

    /** For the compatibility report: our startup screen's state and the other homes open before the unlock. */
    fun reportText(context: Context): String {
        val on = try {
            context.packageManager.getComponentEnabledSetting(ComponentName(context.packageName, SPLASH)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } catch (_: Exception) { false }
        val others = homes(context).filter { it.directBoot && it.pkg !in OURS }
        return (if (on) "on" else "off") + "; other homes before unlock: " +
            (others.joinToString { "${it.pkg}/${it.cls.substringAfterLast('.')} (${it.priority})" }.ifEmpty { "none" })
    }

    /** Our startup screen switched on when alone, off otherwise. From any thread. */
    fun apply(context: Context, why: String) {
        val rivals = rivals(homes(context))
        val want = rivals.isEmpty()
        val pm = context.packageManager
        val splash = ComponentName(context.packageName, SPLASH)
        val state = if (want) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        try {
            if (pm.getComponentEnabledSetting(splash) == state) return
            pm.setComponentEnabledSetting(splash, state, PackageManager.DONT_KILL_APP)
            if (want) Log.i(TAG, "startup screen on ($why)")
            else Log.w(TAG, "startup screen off: ${rivals.joinToString { "${it.pkg}/${it.cls.substringAfterLast('.')} (${it.priority})" }} also open before the unlock ($why)")
        } catch (e: Exception) { Log.w(TAG, "startup screen ${if (want) "on" else "off"}: ${e.message}") }
    }
}
