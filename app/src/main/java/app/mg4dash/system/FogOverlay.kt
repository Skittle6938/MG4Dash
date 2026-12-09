package app.mg4dash.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.IBinder
import app.mg4dash.BuildConfig
import java.io.File

/**
 * Hides MG's rear fog light button for good while the shortcuts menu is on, instead of covering it: a resource
 * overlay of SystemUI (app.mg4dash.overlay.nofog, embedded in the car version's assets, platform signed) gives the
 * two icons of its window (layout_ball, same ids) a size of 0, so the window shows nothing and takes no touch.
 *
 * The setting switches the overlay on or off (IOverlayManager, allowed for the system uid). SystemUI builds the
 * button once, at its start: the change shows at the head unit's next start.
 *
 * A layout overlay keeps the numeric ids it was compiled with, and SystemUI versions number the two icons differently
 * (img_front_lamp / img_rear_lamp: 0x7f0800b8 / 0x7f0800ba on SWI69's .222, 0x7f0800b6 / 0x7f0800b8 on SWI173's .153).
 * Version 1, built for SWI69 only, left SWI173's FloatBallView without a front lamp: a NullPointerException at each
 * start of SystemUI and the head unit restarting (#113). Version 2 (overlay/nofog/gen.py) holds one 0 x 0 ImageView
 * per id of [ID_FIRST]..[ID_LAST], so both lamps are found whatever their numbers in that range. MG4Dash reads this
 * SystemUI's real ids and only installs and enables the overlay when both fall in the range (and layout_ball exists);
 * elsewhere it is disabled, and the fog light button stays with its corner kept free as before.
 */
object FogOverlay {
    private const val TAG = "FogOverlay"
    const val PKG = "app.mg4dash.overlay.nofog"
    private const val BUNDLED_VERSION = 2L
    private const val ASSET = "overlay_nofog.apk"
    private const val USER = 0
    private const val SYSTEMUI = "com.android.systemui"
    /** The ids the overlay's layouts hold a 0 x 0 ImageView for (overlay/nofog/gen.py: FIRST / LAST). */
    internal const val ID_FIRST = 0x7f080040
    internal const val ID_LAST = 0x7f08017f

    /** The overlay fits a SystemUI with layout_ball whose img_front_lamp and img_rear_lamp are [front] and [rear]; 0: not found. */
    internal fun idsMatch(front: Int, rear: Int, hasLayout: Boolean = true) =
        hasLayout && front != rear && front in ID_FIRST..ID_LAST && rear in ID_FIRST..ID_LAST

    @Volatile private var fits: Boolean? = null

    /** SystemUI's img_front_lamp, img_rear_lamp and whether it has layout_ball; throws when unreadable. Tests replace it. */
    @Volatile internal var readIds: ((Context) -> Triple<Int, Int, Boolean>)? = null

    private fun systemUiIds(context: Context): Triple<Int, Int, Boolean> {
        readIds?.let { return it(context) }
        val res = context.packageManager.getResourcesForApplication(SYSTEMUI)
        return Triple(res.getIdentifier("img_front_lamp", "id", SYSTEMUI), res.getIdentifier("img_rear_lamp", "id", SYSTEMUI),
            res.getIdentifier("layout_ball", "layout", SYSTEMUI) != 0)
    }

    /**
     * This head unit's SystemUI has the overlay's ids: read once for good when readable; null when they cannot be read
     * now (08/12: a passing failure, kept as "does not fit", switched the overlay off until the next start, and the fog
     * light button came back at the one after). Never cached, read again next time.
     */
    fun fitsOrNull(context: Context): Boolean? {
        if (BuildConfig.MOCK && readIds == null) return true
        fits?.let { return it }
        val (front, rear, layout) = try { systemUiIds(context) } catch (e: Exception) {
            Log.w(TAG, "SystemUI ids unreadable for now: ${e.message}"); return null
        }
        val ids = "front 0x${Integer.toHexString(front)} rear 0x${Integer.toHexString(rear)} layout_ball ${if (layout) "yes" else "no"}"
        val r = idsMatch(front, rear, layout)
        Log.i(TAG, "SystemUI fog light ids: $ids → overlay ${if (r) "fits" else "does not fit this SystemUI, fog light button left (#113)"}")
        fits = r
        return r
    }

    /** [fitsOrNull] for the layout (the room kept for the button): unknown counts as not hidden. */
    fun fits(context: Context): Boolean = fitsOrNull(context) ?: false

    @Volatile private var button: Boolean? = null

    /**
     * This SystemUI has MG's floating fog light button at all (its layout_ball window, top left corner). SWI165's
     * SystemUI has none, its rear fog light is a switch of the top bar (#118): no room to keep for it then. Unreadable:
     * true, the room is kept as before.
     */
    fun hasButton(context: Context): Boolean {
        if (BuildConfig.MOCK) return true
        button?.let { return it }
        val r = try {
            context.packageManager.getResourcesForApplication(SYSTEMUI).getIdentifier("layout_ball", "layout", SYSTEMUI) != 0
        } catch (e: Exception) { true }
        button = r
        return r
    }

    /** MG's fog light button hidden: the shortcuts menu on and an overlay that fits this SystemUI. */
    fun hides(context: Context): Boolean = Prefs(context).shortcutsMenu && !Prefs(context).valetMode && fits(context)

    /** What the overlay should be: off by the driver's choice (no shortcuts menu, maintenance), or by a real "does not fit"; null: unknown. */
    internal fun wanted(context: Context): Boolean? {
        val p = Prefs(context)
        if (!p.shortcutsMenu || p.valetMode) return false
        return fitsOrNull(context)
    }

    /** At launch (off the main thread): installs the overlay if needed, then follows the setting. */
    fun start(context: Context, why: String = "start") {
        if (BuildConfig.MOCK) return
        // Not fitting this SystemUI: never installed, and disabled if an earlier version enabled it (#113)
        Thread {
            try {
                logState(context, why)
                startNow(context, why)
            } catch (e: Exception) { Log.w(TAG, "start: ${e.message}") }
        }.start()
    }

    /** Installed if it fits, then the setting followed; SystemUI unreadable for now: tried again later, nothing changed. */
    private fun startNow(context: Context, why: String) {
        val f = fitsOrNull(context) ?: run { retryLater(context, why) { startNow(context, it) }; return }
        if (!f || ensureInstalled(context)) apply(context, why)
    }

    /** How often and how many times an unreadable SystemUI is read again. */
    @Volatile internal var retryMs = 10_000L
    internal const val RETRIES = 6
    private val retrying = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var retryThread: Thread? = null

    /** One loop at a time: SystemUI read again every [retryMs], [RETRIES] times at most; the overlay left as it is meanwhile. */
    private fun retryLater(context: Context, why: String, then: (String) -> Unit) {
        if (!retrying.compareAndSet(false, true)) return
        Thread({
            try {
                for (i in 1..RETRIES) {
                    Thread.sleep(retryMs)
                    if (fitsOrNull(context) != null) { Log.i(TAG, "SystemUI ids read (try $i)"); then("$why, try $i"); return@Thread }
                }
                Log.w(TAG, "SystemUI ids still unreadable after $RETRIES tries: overlay left as it is")
            } catch (e: Exception) { Log.w(TAG, "retry: ${e.message}") }
            finally { retrying.set(false) }
        }, "fog-overlay-retry").apply { isDaemon = true; retryThread = this }.start()
    }

    /** Setting changed: the overlay follows it (effective at the next start of the head unit). */
    fun settingChanged(context: Context) {
        if (BuildConfig.MOCK) return
        Thread { apply(context, "shortcuts menu setting") }.start()
    }

    /**
     * Maintenance left, whatever the way (07/12, owner: the fog light button back at the car's start): the overlay
     * follows the setting again at once, instead of waiting for MG4Dash's next start, which comes after SystemUI's.
     */
    fun maintenanceLeft(context: Context, why: String) {
        if (BuildConfig.MOCK) return
        Thread { try { apply(context, why) } catch (e: Exception) { Log.w(TAG, "$why: ${e.message}") } }.start()
    }

    /** What decides the overlay, logged at each start (maintenance included) to explain a fog light button seen again. */
    private fun logState(context: Context, why: String) {
        val p = Prefs(context)
        val installed = try { context.packageManager.getPackageInfo(PKG, 0).longVersionCode.toString() } catch (_: Exception) { "no" }
        val enabled = (overlay ?: OverlayAccess.system())?.enabled()
        Log.i(TAG, "$why: overlay installed $installed, enabled $enabled, fits ${fits(context)}, " +
            "shortcutsMenu ${p.shortcutsMenu}, valetMode ${p.valetMode}, valetAuto ${p.valetAuto}")
    }

    /** Overlay on with the shortcuts menu where it fits this SystemUI, off otherwise; [why]: the caller, logged on a change. */
    fun apply(context: Context, why: String) {
        // Never switched off on an unknown (08/12): SystemUI unreadable for now, the overlay left as it is
        val on = wanted(context) ?: run { Log.w(TAG, "$why: SystemUI ids unreadable, overlay left as it is"); retryLater(context, why) { apply(context, it) }; return }
        val om = overlay ?: OverlayAccess.system() ?: return
        try {
            val cur = om.enabled()
            // Not installed (null) and not wanted: nothing to do
            if (cur == on || (cur == null && !on)) return
            om.setEnabled(on)
            val p = Prefs(context)
            Log.i(TAG, "overlay ${if (on) "enabled" else "disabled"} (was $cur, $why; fits ${fitsOrNull(context)}, shortcutsMenu " +
                "${p.shortcutsMenu}, valetMode ${p.valetMode}): effective at the next start of SystemUI")
        } catch (e: Exception) { Log.w(TAG, "setEnabled ($why): ${(e.cause ?: e).message}") }
    }

    /** The overlay manager's two calls used here; tests replace it. */
    interface OverlayAccess {
        fun enabled(): Boolean?
        fun setEnabled(on: Boolean)

        companion object {
            fun system(): OverlayAccess? {
                val om = manager() ?: return null
                return object : OverlayAccess {
                    override fun enabled() = enabled(om)
                    override fun setEnabled(on: Boolean) {
                        om.javaClass.getMethod("setEnabled", String::class.java, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                            .invoke(om, PKG, on, USER)
                    }
                }
            }
        }
    }

    @Volatile internal var overlay: OverlayAccess? = null

    /** Tests: what was read forgotten. */
    internal fun resetForTests() {
        retryThread?.let { it.interrupt(); it.join(2_000) }; retryThread = null
        fits = null; readIds = null; overlay = null; retryMs = 10_000L
    }

    /** True / false if the overlay is known to the overlay manager, null otherwise. */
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
            // The car refuses apps on internal storage without it ("pm install -f"), as for Rescue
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
            if (status == PackageInstaller.STATUS_SUCCESS) Thread { apply(context, "overlay installed") }.start()
        }
    }
}
