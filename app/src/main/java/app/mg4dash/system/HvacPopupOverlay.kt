package app.mg4dash.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import app.mg4dash.BuildConfig

/**
 * The steering wheel's climate popup (SystemUI's HvacLargeDialogImplEH32, opened when a "*" puts the wheel on the
 * climate) emptied of its drawings, MG4Dash drawing its own panel over it ([app.mg4dash.ui.PopupPanel], 18/12, the
 * owner). A resource overlay of SystemUI (app.mg4dash.overlay.hvacpopup, embedded in the car version's assets,
 * platform signed, overlay/hvacpopup).
 *
 * It replaces images by their names only (the dimmed backdrop, the panel, the cross, the AUTO key and its symbol:
 * transparent ones of the same sizes) and the stars_exit text, no layout: their numbers do not matter, unlike the fog
 * light overlay's layouts (#113). MG4Dash draws its own synchronized dim behind [app.mg4dash.ui.PopupPanel] so backdrop
 * and panel appear and disappear together on the same frame. It is enabled on A9 firmwares whose SystemUI has the
 * panel's image, only while a "*" opens the popup from MG4Dash, which then draws it; disabled elsewhere. SWI131's popup
 * is the same panel without the bottom line (no stars_exit, #192): the overlay's empty stars_exit then targets nothing
 * and is ignored.
 */
object HvacPopupOverlay {
    private const val TAG = "HvacPopup"
    const val PKG = "app.mg4dash.overlay.hvacpopup"
    internal const val BUNDLED_VERSION = 6L
    private const val ASSET = "overlay_hvacpopup.apk"
    private const val SYSTEMUI = "com.android.systemui"
    /** The resources the overlay replaces. */
    private const val BACKGROUND = "icon_bg_eh32_dialog_not_tai"
    private const val BOTTOM_LINE = "stars_exit"

    /** The overlay is for this SystemUI: an A9 firmware with the popup's background, with or without its bottom line (#192). */
    internal fun fits(family: Firmware.Family, hasBackground: Boolean) = family == Firmware.Family.A9 && hasBackground

    // ---- The car model, as SystemUI finds it (CarModel.getCarModelByGetProperty): its name first, else the configuration ----
    private const val EUROPE = 69
    private const val THAI = 85
    private const val THAI_2 = 86
    /** These keep the last set point with the climate off, the fan "OFF" (isNeedRememberAcLastStatus): the 2024 European car, Taiwan. */
    private val KEEP_LAST = setOf(132, 177)
    internal fun model(name: String, config: Int?): Int? = when {
        "EH32_CR EUUK" in name -> EUROPE
        "EH32_CR TT" in name -> THAI
        "EH32 TT" in name -> THAI_2
        "EH32_CR AUS" in name -> 95
        else -> config
    }
    private val name: String by lazy {
        try { Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "ro.product.carmode") as? String ?: "" }
        catch (_: Exception) { "" }
    }
    @Volatile internal var modelForTest: Int? = null
    private fun model(): Int? = modelForTest ?: model(name, app.mg4dash.car.CarBridge.lanePrefs()?.getInt(app.mg4dash.car.LaneModes.PREF_MODEL, -1)?.takeIf { it >= 0 })
    /** The Thai cars' popup is another one, larger: left as it is, nothing emptied nor drawn over. */
    private fun thai() = model().let { it == THAI || it == THAI_2 }
    /** With the climate off, the popup shows the last set point and the fan "OFF", not "- -". */
    fun keepsLast(): Boolean = model() in KEEP_LAST

    @Volatile private var fits: Boolean? = null
    /** Tests: SystemUI's popup background read (true / false), or a throw for an unreadable SystemUI. */
    @Volatile internal var readForTest: (() -> Boolean)? = null

    /** [fitsOrNull], unknown counting as not fitting (nothing installed then). */
    fun fits(context: Context): Boolean = fitsOrNull(context) ?: false

    /**
     * Whether the overlay is for this SystemUI; null while it cannot be read (a cold start), never kept: read again
     * next time. 13/12: a passing failure kept as "does not fit" switched the overlay off until the next start, and
     * the car's own popup came back at the one after (the fog light's fix of 08/12, not done here).
     */
    fun fitsOrNull(context: Context): Boolean? {
        if (thai()) return false
        readForTest?.let { return try { fits(Firmware.Family.A9, it()) } catch (_: Exception) { null } }
        if (BuildConfig.MOCK) return true
        fits?.let { return it }
        val r = try {
            val res = context.packageManager.getResourcesForApplication(SYSTEMUI)
            val bg = res.getIdentifier(BACKGROUND, "mipmap", SYSTEMUI) != 0
            val line = res.getIdentifier(BOTTOM_LINE, "string", SYSTEMUI) != 0
            fits(Firmware.family, bg).also {
                Log.i(TAG, "SystemUI climate popup: background ${if (bg) "yes" else "no"}, bottom line ${if (line) "yes" else "no"} → overlay ${if (it) "fits" else "not for this SystemUI"}")
            }
        } catch (e: Exception) { Log.w(TAG, "SystemUI unreadable for now: ${e.message}"); return null }
        fits = r
        return r
    }

    /** At launch (off the main thread): installs the overlay if needed, then enables it where it fits. */
    fun start(context: Context) {
        if (BuildConfig.MOCK) return
        // In maintenance mode: only switched off, never installed
        Thread { try { startNow(context, 0) } catch (e: Exception) { Log.w(TAG, "start: ${e.message}") } }.start()
    }

    /**
     * Enabled where it fits, never in maintenance mode, nor with the wheel shortcuts' joystick setting off (the car's own
     * popup then, 06/12), nor when no "*" opens the popup from MG4Dash: it draws nothing over it then ([armed]).
     */
    internal fun wanted(fits: Boolean, maintenance: Boolean, setting: Boolean = true, armed: Boolean = true) = fits && !maintenance && setting && armed
    /** Null while SystemUI cannot be read: the overlay is then left as it is. */
    private fun wanted(context: Context): Boolean? =
        if (Maintenance.on(context) || !Prefs(context).wheelClimateLong || !app.mg4dash.ui.PopupLeds.armed(context)) false
        else fitsOrNull(context)?.let { wanted(it, maintenance = false) }

    /** [apply] off the main thread (the joystick setting or a "*" changed). */
    fun applyAsync(context: Context) {
        if (BuildConfig.MOCK) return
        val app = context.applicationContext
        Thread { try { startNow(app, 0) } catch (e: Exception) { Log.w(TAG, "apply: ${e.message}") } }.start()
    }

    /** Installed if wanted, then [apply]; SystemUI unreadable for now: read again every 10 s, 6 times at most. */
    private fun startNow(context: Context, tries: Int) {
        val w = wanted(context)
        if (w == null) {
            if (tries >= RETRIES) { Log.w(TAG, "SystemUI still unreadable: overlay left as it is"); return }
            Log.w(TAG, "SystemUI unreadable for now: overlay left as it is, read again in ${retryMs / 1000} s")
            Thread.sleep(retryMs); startNow(context, tries + 1); return
        }
        if (!w || ensureInstalled(context)) apply(context)
    }
    @Volatile internal var retryMs = 10_000L
    private const val RETRIES = 6

    /** Enabled or disabled as [wanted] says (maintenance mode entered or left); never switched off on an unknown. Off the main thread. */
    fun apply(context: Context) {
        val on = wanted(context) ?: run { Log.w(TAG, "SystemUI unreadable: overlay left as it is"); return }
        val om = Overlays.manager() ?: return
        try {
            val cur = Overlays.enabled(om, PKG)
            if (cur == on || (cur == null && !on)) return
            Overlays.setEnabled(om, PKG, on)
            Log.i(TAG, "overlay ${if (on) "enabled" else "disabled"} (was $cur)")
        } catch (e: Exception) { Log.w(TAG, "setEnabled: ${(e.cause ?: e).message}") }
    }

    /** True if the overlay is already installed at the embedded version; otherwise starts its installation. */
    private fun ensureInstalled(context: Context) = Overlays.ensureInstalled(context, PKG, ASSET, BUNDLED_VERSION, Result::class.java, TAG)

    class Result : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
            Log.i(TAG, "overlay install result: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            if (status == PackageInstaller.STATUS_SUCCESS) Thread { apply(context) }.start()
        }
    }
}
