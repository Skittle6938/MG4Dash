package app.mg4dash.system

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Uninstalling MG4Dash, MG4Radio or MG4Link from MG4Dash's settings (19/11, discussion #111). MG4Radio and MG4Link
 * are updates of the car's own radio and Android Auto: removing the update brings the car's own app back. MG4Dash
 * removes itself in an order that never leaves the car without a home: SAIC home back first (checked), then what it
 * added, then its rescue app (it would react to MG4Dash going), then itself; a step that fails stops it all.
 */
object Uninstaller {
    private const val TAG = "Uninstall"

    /** What the uninstall does on the car (replaced in the tests). */
    interface Ops {
        /** SAIC home enabled and preferred again; true when HOME resolves to it. */
        fun stockHomeBack(): Boolean
        fun installed(pkg: String): Boolean
        /** Removes [pkg] (an update: the car's own version comes back); true on success. */
        fun remove(pkg: String): Boolean
        /** MG4Dash's global settings removed. */
        fun clearSettings()
    }

    enum class Step { HOME, BRIDGE, OVERLAY, WEB, SETTINGS, RESCUE, DASH }

    /**
     * What removing a package does: an update of a system app (MG4Radio on SWI69, MG4Link) is removed and the car's own
     * version comes back; a plain app (MG4Radio on SWI68 and the older firmwares, beside the car's own hmi.radio) is
     * uninstalled; a system app without an update has nothing to remove.
     */
    enum class Removal { REVERT_UPDATE, UNINSTALL, NOTHING }

    fun removalOf(flags: Int): Removal = when {
        flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0 -> Removal.REVERT_UPDATE
        flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 -> Removal.NOTHING
        else -> Removal.UNINSTALL
    }

    /**
     * Whether the app's data (favourites, settings) survives its removal. Android 9 (deleteSystemPackageLIF) keeps an
     * update's data when the car's own version is not older, and wipes it for a downgrade; a plain uninstall wipes it.
     * On SWI69 (19/11): MG4Radio and the car's radio are both versionCode 2, kept; MG4Link 2211 over the car's 1, wiped.
     */
    fun keepsData(removal: Removal, factoryCode: Long?, installedCode: Long): Boolean =
        removal == Removal.REVERT_UPDATE && factoryCode != null && factoryCode >= installedCode

    /** [keepsData] for [pkg] on this car; false when unknown (the warning then says the data goes). */
    fun keepsData(context: Context, pkg: String): Boolean = try {
        val pm = context.packageManager
        val p = pm.getPackageInfo(pkg, 0)
        // MATCH_FACTORY_ONLY: the car's own version under the update
        val factory = try { pm.getPackageInfo(pkg, 0x00200000).longVersionCode } catch (_: Exception) { null }
        keepsData(removalOf(p.applicationInfo.flags), factory, p.longVersionCode)
    } catch (_: Exception) { false }

    /** What MG4Dash remembers of a removed app, forgotten. */
    fun forget(context: Context, pkg: String) {
        when (pkg) {
            "com.saicmotor.radio" -> Prefs(context).raw.edit().remove("radio_dash_version").remove("radio_dash_pending").apply()
            AirlinkUpdater.PKG -> Prefs(context).raw.edit().remove("upd_new_aa").apply()
            Mg4PlayUpdater.PKG -> Prefs(context).raw.edit().remove("upd_new_play").apply()
        }
    }

    /** How MG4Dash's own uninstall went: the steps done, and the one that failed (null: all done). */
    data class Result(val done: List<Step>, val failed: Step?)

    /** The global settings MG4Dash and its rescue app keep. */
    val SETTINGS_KEYS = listOf("mg4dash_alive", "mg4dash_home", "mg4dash_rescued", "mg4dash_rescue_ok", "mg4dash_rescue_busy",
        "mg4dash_rescue_disabled", "mg4dash_rescue_recompiled", RadioBridge.OFF_KEY, app.mg4dash.ui.PopupLeds.DELAY_KEY,
        // Its policy_control claims (emptied just before), the rescue's colours, the shortcuts strip, Radio Dash off for
        // maintenance. Kept: mg4dash_theme (MG4Radio's colours and AM band), mg4dash_updates_wifi_only (MG4Link's
        // updates), immersive_managed (shared with MG4Control), radiodash_stock_takeover (Radio Dash's own)
        ImmersivePolicy.OWNER_KEYS.getValue(ImmersivePolicy.MG4DASH), "mg4dash_rescue_colors", "mg4dash_shortcuts_strip",
        RadioDashGuard.KEY, app.mg4dash.energy.TrueSoc.KEY, "mg4dash_radio_integrated")

    /** The resource overlays MG4Dash installs. */
    val OVERLAYS = listOf(FogOverlay.PKG, HvacPopupOverlay.PKG) + VolumeOverlay.PKGS + CallOverlay.PKGS + HvacDrawerOverlay.PKGS

    /** MG4Dash's own uninstall, in its safe order. */
    fun uninstallDash(ops: Ops, self: String, bridge: () -> List<String> = { emptyList() }): Result {
        val done = ArrayList<Step>()
        fun step(s: Step, ok: Boolean): Boolean { if (ok) done += s else Log.w(TAG, "stopped at $s"); return ok }
        if (!step(Step.HOME, ops.stockHomeBack())) return Result(done, Step.HOME)
        // Remove any installed A9 or _P radio bridge updates so the car's own radio comes back cleanly.
        // Stop immediately on failure so MG4Dash + Rescue stay intact and never leave an orphan bridge behind.
        val bridges = bridge()
        if (bridges.isNotEmpty()) runCatching { app.mg4dash.radio.RadioEngine.releaseTuner() }
        for (b in bridges) if (ops.installed(b) && !step(Step.BRIDGE, ops.remove(b))) return Result(done, Step.BRIDGE)
        // Its SystemUI overlays: the fog light one, and the climate popup's (its bottom line tells presses nothing handles any more)
        for (pkg in OVERLAYS) if (ops.installed(pkg) && !step(Step.OVERLAY, ops.remove(pkg))) return Result(done, Step.OVERLAY)
        if (ops.installed(WebViewer.PKG) && !step(Step.WEB, ops.remove(WebViewer.PKG))) return Result(done, Step.WEB)
        ops.clearSettings(); done += Step.SETTINGS
        if (ops.installed(Rescue.PKG) && !step(Step.RESCUE, ops.remove(Rescue.PKG))) return Result(done, Step.RESCUE)
        if (!step(Step.DASH, ops.remove(self))) return Result(done, Step.DASH)
        return Result(done, null)
    }

    /** The car's own Ops: PackageInstaller (system uid), waited for. */
    class CarOps(private val context: Context) : Ops {
        override fun stockHomeBack(): Boolean {
            app.mg4dash.ui.VolumeBar.giveBack(context)
            app.mg4dash.ui.GlobalCallBanner.giveBack(context)
            HvacDrawerOverlay.giveBackNow(context)
            // The "*" on MG4Dash's climate pop-up opens the car's own again (#255)
            app.mg4dash.climate.ClimatePopup.giveBack(context); WheelNative.awaitWrites(2_000)
            return HomeSwitcher.stockHomeBack(context)
        }

        override fun installed(pkg: String): Boolean = try { context.packageManager.getPackageInfo(pkg, 0); true } catch (_: Exception) { false }

        override fun remove(pkg: String): Boolean {
            val flags = try { context.packageManager.getApplicationInfo(pkg, 0).flags } catch (_: Exception) { return false }
            val how = removalOf(flags)
            Log.i(TAG, "$pkg: $how")
            if (how == Removal.NOTHING) return false
            val action = "app.mg4dash.UNINSTALLED.$pkg"
            val latch = CountDownLatch(1)
            var status = -999
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
                    Log.i(TAG, "$pkg: $status ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                    latch.countDown()
                }
            }
            context.registerReceiver(receiver, IntentFilter(action), Senders.PERMISSION, null)
            return try {
                val pi = PendingIntent.getBroadcast(context, pkg.hashCode(), Intent(action).setPackage(context.packageName), PendingIntent.FLAG_UPDATE_CURRENT)  // mobsf-ignore: android_kotlin_pending_intent_not_immutable (the installer fills the status extras in; own package only)
                context.packageManager.packageInstaller.uninstall(pkg, pi.intentSender)
                // Its own uninstall: the process goes before any answer
                latch.await(60, TimeUnit.SECONDS)
                status == PackageInstaller.STATUS_SUCCESS
            } catch (e: Exception) {
                Log.w(TAG, "$pkg: ${e.message}"); false
            } finally {
                try { context.unregisterReceiver(receiver) } catch (_: Exception) {}
            }
        }

        override fun clearSettings() {
            // Its claims key only once policy_control holds nothing of MG4Dash (06/12 review)
            val keep = if (app.mg4dash.ui.EmbeddedApp.releasedAll(context)) emptySet()
                else setOf(ImmersivePolicy.OWNER_KEYS.getValue(ImmersivePolicy.MG4DASH)).also { Log.w(TAG, "policy_control not released: its key kept") }
            for (k in SETTINGS_KEYS - keep) try { android.provider.Settings.Global.putString(context.contentResolver, k, null) } catch (_: Exception) {}
        }
    }

    /** MG4Radio or MG4Link: its update removed, the car's own app back. Off the main thread. */
    fun removeApp(context: Context, pkg: String): Boolean =
        removeApp(CarOps(context), pkg) { RadioBridge.installed(context) }.also { if (it) forget(context, pkg) }

    /**
     * [pkg] removed; Radio Dash's [bridge] (read again each time: it may remove its own) before it, or the car would be left with two radio apps that have no radio
     * behind them. One of them refused: Radio Dash stays, so the car keeps a radio.
     */
    internal fun removeApp(ops: Ops, pkg: String, bridge: () -> List<String>): Boolean {
        if (pkg == "com.saicmotor.radio") for (b in bridge()) if (!ops.remove(b) && b in bridge()) { Log.w(TAG, "$b not removed: $pkg kept"); return false }
        return ops.remove(pkg)
    }
}
