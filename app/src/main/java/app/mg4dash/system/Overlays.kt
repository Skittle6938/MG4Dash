package app.mg4dash.system

import android.content.Context
import android.content.Intent
import android.os.IBinder
import java.io.File

/**
 * SystemUI's resource overlays embedded in the car version's assets (fog light, climate popup, volume bar): installed from there,
 * enabled or disabled through the system's overlay manager (platform signature).
 */
internal object Overlays {
    private const val TAG = "Overlays"
    private const val USER = 0

    /**
     * Maintenance left, whatever the way (MG4Dash home back, SAIC home kept, the crash guard's maintenance left after the
     * rescue): the overlays follow their settings again at once. 09/12: only the fog light's was put back, so after an
     * automatic maintenance the car's own climate popup stayed one start longer.
     */
    fun maintenanceLeft(context: Context, why: String) = afterMaintenance(context, why)

    @androidx.annotation.VisibleForTesting
    internal var afterMaintenance: (Context, String) -> Unit = { c, why ->
        FogOverlay.maintenanceLeft(c, why)
        HvacPopupOverlay.applyAsync(c)
        HvacDrawerOverlay.applyAsync(c, "maintenance left")
        app.mg4dash.climate.ClimatePopup.refresh(c)
        app.mg4dash.ui.VolumeBar.start(c)
        app.mg4dash.ui.GlobalCallBanner.start(c)
    }

    /** Tests: the overlay manager. */
    @Volatile internal var managerForTest: Any? = null

    fun manager(): Any? = managerForTest ?: try {
        val b = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "overlay") as? IBinder
        b?.let { Class.forName("android.content.om.IOverlayManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, it) }
    } catch (e: Exception) { Log.w(TAG, "overlay manager: ${e.message}"); null }

    /** Whether [pkg] is enabled; null when the manager does not know it. */
    fun enabled(om: Any, pkg: String): Boolean? = try {
        val info = om.javaClass.getMethod("getOverlayInfo", String::class.java, Int::class.javaPrimitiveType).invoke(om, pkg, USER) ?: return null
        info.javaClass.getMethod("isEnabled").invoke(info) as? Boolean
    } catch (_: Exception) { null }

    fun setEnabled(om: Any, pkg: String, on: Boolean) {
        om.javaClass.getMethod("setEnabled", String::class.java, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(om, pkg, on, USER)
    }

    /** Installs started (package to uptimeMillis): one at a time per overlay, never the same cache file twice at once. */
    private val installing = HashMap<String, Long>()
    internal const val INSTALL_WAIT_MS = 120_000L

    /** Whether an install of [pkg] started at [startedAt] still runs at [now]. */
    internal fun stillInstalling(startedAt: Long?, now: Long) = startedAt != null && now - startedAt in 0 until INSTALL_WAIT_MS

    /**
     * True if [pkg] is installed at [version] or newer; otherwise starts installing [asset], the answer going to [result].
     * Serialised (review 12/12): two threads asking together start one install only.
     */
    @Synchronized
    fun ensureInstalled(context: Context, pkg: String, asset: String, version: Long, result: Class<*>, tag: String): Boolean {
        val installed = try { context.packageManager.getPackageInfo(pkg, 0).longVersionCode } catch (_: Exception) { -1L }
        if (installed >= version) { installing.remove(pkg); return true }
        val now = android.os.SystemClock.uptimeMillis()
        if (stillInstalling(installing[pkg], now)) { Log.i(tag, "overlay $version already being installed"); return false }
        installing[pkg] = now
        val apk = File(context.cacheDir, asset)
        context.assets.open(asset).use { i -> apk.outputStream().use { o -> i.copyTo(o) } }
        InstallSession.install(context, pkg, apk) { InstallSession.broadcast(context, it, Intent(context, result)) }
        Log.i(tag, "installing overlay $version (installed: $installed)")
        return false
    }
}
