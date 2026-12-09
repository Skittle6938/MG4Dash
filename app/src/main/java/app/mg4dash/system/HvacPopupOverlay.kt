package app.mg4dash.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.IBinder
import app.mg4dash.BuildConfig
import java.io.File

/**
 * The steering wheel's climate popup (SystemUI's HvacLargeDialogImplEH32, opened when a "*" puts the wheel on the
 * climate) on a black background, its bottom line telling what MG4Dash adds to the centre button (pressed again in
 * AUTO: manual; held: off, [app.mg4dash.climate.WheelCentre]); 30/11, owner. A resource overlay of SystemUI
 * (app.mg4dash.overlay.hvacpopup, embedded in the car version's assets, platform signed, overlay/hvacpopup).
 *
 * It replaces resources by their names only (the panel's background image, the stars_exit text), no layout: their
 * numbers do not matter, unlike the fog light overlay's layouts (#113). It is enabled on A9 firmwares whose SystemUI
 * has the background, disabled elsewhere. SWI131's popup is the same panel without the bottom line (no stars_exit, #192):
 * the overlay's empty stars_exit then targets nothing and is ignored, its own line drawn in the background still shows.
 */
object HvacPopupOverlay {
    private const val TAG = "HvacPopup"
    const val PKG = "app.mg4dash.overlay.hvacpopup"
    private const val BUNDLED_VERSION = 4L
    private const val ASSET = "overlay_hvacpopup.apk"
    private const val USER = 0
    private const val SYSTEMUI = "com.android.systemui"
    /** The resources the overlay replaces. */
    private const val BACKGROUND = "icon_bg_eh32_dialog_not_tai"
    private const val BOTTOM_LINE = "stars_exit"

    /** The overlay is for this SystemUI: an A9 firmware with the popup's background, with or without its bottom line (#192). */
    internal fun fits(family: Firmware.Family, hasBackground: Boolean) = family == Firmware.Family.A9 && hasBackground

    @Volatile private var fits: Boolean? = null

    fun fits(context: Context): Boolean {
        if (BuildConfig.MOCK) return true
        fits?.let { return it }
        val r = try {
            val res = context.packageManager.getResourcesForApplication(SYSTEMUI)
            val bg = res.getIdentifier(BACKGROUND, "mipmap", SYSTEMUI) != 0
            val line = res.getIdentifier(BOTTOM_LINE, "string", SYSTEMUI) != 0
            fits(Firmware.family, bg).also {
                Log.i(TAG, "SystemUI climate popup: background ${if (bg) "yes" else "no"}, bottom line ${if (line) "yes" else "no"} → overlay ${if (it) "fits" else "not for this SystemUI"}")
            }
        } catch (e: Exception) { Log.w(TAG, "SystemUI unreadable: ${e.message}"); false }
        fits = r
        return r
    }

    /** At launch (off the main thread): installs the overlay if needed, then enables it where it fits. */
    fun start(context: Context) {
        if (BuildConfig.MOCK) return
        // In maintenance mode: only switched off, never installed
        Thread { try { if (!wanted(context) || ensureInstalled(context)) apply(context) } catch (e: Exception) { Log.w(TAG, "start: ${e.message}") } }.start()
    }

    /**
     * Enabled where it fits, never in maintenance mode, nor with the wheel shortcuts' joystick setting off (the car's own
     * popup then, 06/12, owner).
     */
    internal fun wanted(fits: Boolean, maintenance: Boolean, setting: Boolean = true) = fits && !maintenance && setting
    private fun wanted(context: Context) = wanted(fits(context), Maintenance.on(context), Prefs(context).wheelClimateLong)

    /** [apply] off the main thread (the joystick setting changed). */
    fun applyAsync(context: Context) {
        if (BuildConfig.MOCK) return
        val app = context.applicationContext
        Thread { try { if (!wanted(app) || ensureInstalled(app)) apply(app) } catch (e: Exception) { Log.w(TAG, "apply: ${e.message}") } }.start()
    }

    /** Enabled or disabled as [wanted] says (maintenance mode entered or left). Off the main thread. */
    fun apply(context: Context) {
        val on = wanted(context)
        val om = manager() ?: return
        try {
            val cur = enabled(om)
            if (cur == on || (cur == null && !on)) return
            om.javaClass.getMethod("setEnabled", String::class.java, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(om, PKG, on, USER)
            Log.i(TAG, "overlay ${if (on) "enabled" else "disabled"} (was $cur)")
        } catch (e: Exception) { Log.w(TAG, "setEnabled: ${(e.cause ?: e).message}") }
    }

    private fun enabled(om: Any): Boolean? = try {
        val info = om.javaClass.getMethod("getOverlayInfo", String::class.java, Int::class.javaPrimitiveType).invoke(om, PKG, USER) ?: return null
        info.javaClass.getMethod("isEnabled").invoke(info) as? Boolean
    } catch (_: Exception) { null }

    private fun manager(): Any? = try {
        val b = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "overlay") as? IBinder
        b?.let { Class.forName("android.content.om.IOverlayManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, it) }
    } catch (e: Exception) { Log.w(TAG, "overlay manager: ${e.message}"); null }

    /** True if the overlay is already installed at the embedded version; otherwise starts its installation. */
    private fun ensureInstalled(context: Context): Boolean {
        val installed = try { context.packageManager.getPackageInfo(PKG, 0).longVersionCode } catch (_: Exception) { -1L }
        if (installed >= BUNDLED_VERSION) return true
        val apk = File(context.cacheDir, ASSET)
        context.assets.open(ASSET).use { i -> apk.outputStream().use { o -> i.copyTo(o) } }
        val pi = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(PKG)
            setInstallLocation(android.content.pm.PackageInfo.INSTALL_LOCATION_INTERNAL_ONLY)
            // The car refuses apps on internal storage without it ("pm install -f"), as for the fog light overlay
            try {
                val f = javaClass.getField("installFlags")
                f.setInt(this, f.getInt(this) or 0x00000010)   // INSTALL_INTERNAL
            } catch (e: Exception) { Log.w(TAG, "INSTALL_INTERNAL flag: ${e.message}") }
        }
        val id = pi.createSession(params)
        InstallSession.fill(pi, id) { s ->
            apk.inputStream().use { input -> s.openWrite("base.apk", 0, apk.length()).use { o -> input.copyTo(o); s.fsync(o) } }
            val sender = android.app.PendingIntent.getBroadcast(context, id, Intent(context, Result::class.java),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT)
            s.commit(sender.intentSender)
        }
        Log.i(TAG, "installing overlay $BUNDLED_VERSION (installed: $installed)")
        return false
    }

    class Result : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
            Log.i(TAG, "overlay install result: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            if (status == PackageInstaller.STATUS_SUCCESS) Thread { apply(context) }.start()
        }
    }
}
