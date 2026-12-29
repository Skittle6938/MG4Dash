package app.mg4dash.radio.bridge

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import app.mg4dash.BuildConfig
import app.mg4dash.system.Log
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Unified installer/manager for MG4Dash's lightweight radio bridges:
 * - **A9 family** (SWI69, SWI131, SWI132, SWI86, SWI173): `com.saicmotor.radio` (`versionCode = 2`),
 *   asset `bridge/mg4dash-radio-a9.apk`, versionName `mg4dash-radio-bridge-N`.
 * - **_P family** (SWI68, SWI133, SWI165 R11): `com.saicmotor.service.radio` + `com.saicmotor.hmi.radio`
 *   (`versionCode = 1`), assets `bridge/radiodash-bridge-swi68.apk` / `swi133.apk` + `radiodash-shortcut.apk`.
 *
 * Uses exact `versionCode` parity with factory apps so reverting the update always preserves factory data.
 */
object BridgeInstall {
    private const val TAG = "RadioBridgeInstall"

    const val A9_PKG = "com.saicmotor.radio"
    const val P_SERVICE = "com.saicmotor.service.radio"
    const val P_SCREEN = "com.saicmotor.hmi.radio"

    const val A9_ASSET = "bridge/mg4dash-radio-a9.apk"
    const val SWI68_ASSET = "bridge/radiodash-bridge-swi68.apk"
    const val SWI133_ASSET = "bridge/radiodash-bridge-swi133.apk"
    const val SHORTCUT_ASSET = "bridge/radiodash-shortcut.apk"

    const val A9_PREFIX = "mg4dash-radio-bridge-"
    const val P_BRIDGE_PREFIX = "radiodash-bridge-"
    const val P_SHORTCUT_PREFIX = "radiodash-shortcut-"

    const val BUNDLED_A9_VERSION = 4
    const val BUNDLED_P_VERSION = 4

    private const val LEGACY_INTEGRATED_KEY = "mg4dash_radio_integrated"

    private const val MATCH_FACTORY_ONLY = 0x00200000
    private const val STATUS_ACTION = "app.mg4dash.radio.BRIDGE_STATUS"
    private const val PREFS_NAME = "mg4dash_radio_bridge"
    private const val KEY_ON = "on"
    private const val KEY_NEUTRAL = "neutral"
    private const val KEY_FAILURES = "failures"
    private const val KEY_REBOOT = "reboot_pending"
    private const val KEY_INSTALLED = "installed_version"
    private const val KEY_MAINT_SUSPENDED = "maint_suspended"
    private const val MAX_FAILURES = 3

    const val CAR_NONE = 0
    const val CAR_A9 = 1
    const val CAR_SWI68 = 2
    const val CAR_SWI133 = 3
    const val CAR_UNKNOWN = 4
    const val CAR_UNREADABLE = 5

    const val DO_NOTHING = 0
    const val DO_INSTALL = 1
    const val DO_REMOVE = 2
    const val DO_FORGET = 3

    private val random = SecureRandom()
    private val opLock = Any()
    private var worker: Handler? = null
    private var resultHandler: Handler? = null
    @Volatile private var installing = false

    fun isInstalling(): Boolean = installing

    /** Clears the obsolete `mg4dash_radio_integrated` Global setting left by older builds. */
    fun clearLegacyIntegratedSetting(c: Context) {
        if (BuildConfig.MOCK) return
        try {
            val cr = c.contentResolver
            val cur = android.provider.Settings.Global.getString(cr, LEGACY_INTEGRATED_KEY)
            if (cur != null) {
                android.provider.Settings.Global.putString(cr, LEGACY_INTEGRATED_KEY, null)
                Log.i(TAG, "cleared legacy $LEGACY_INTEGRATED_KEY (was $cur)")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "clear $LEGACY_INTEGRATED_KEY: ${t.message}")
        }
    }

    private fun prefs(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized private fun worker(): Handler {
        worker?.let { return it }
        val t = HandlerThread("mg4-radio-bridge")
        t.start()
        return Handler(t.looper).also { worker = it }
    }

    /** Dedicated callback thread for PackageInstaller STATUS_ACTION so Result.await() can never deadlock MainLooper. */
    @Synchronized private fun resultHandler(): Handler {
        resultHandler?.let { return it }
        val t = HandlerThread("mg4-radio-pkg-cb")
        t.start()
        return Handler(t.looper).also { resultHandler = it }
    }

    /** Pure version-number parser for `prefix + integer`. */
    fun number(versionName: String?, prefix: String): Int {
        if (versionName == null || !versionName.startsWith(prefix)) return -1
        return versionName.substring(prefix.length).trim().toIntOrNull()?.takeIf { it > 0 } ?: -1
    }

    /** Pure car-type classifier (tested directly on JVM). */
    fun carOf(
        hasA9Factory: Boolean,
        a9FactoryCode: Long,
        a9SameKey: Boolean,
        hasPScreen: Boolean,
        pFunctions: Int,
        pDiff: String?,
        pSharedUid: String?,
    ): Int {
        if (hasA9Factory) {
            return if (a9FactoryCode == 2L && a9SameKey) CAR_A9 else CAR_UNKNOWN
        }
        if (hasPScreen && pFunctions < 0) return CAR_UNREADABLE
        if (!hasPScreen) return CAR_NONE
        if (pDiff != null) return CAR_UNKNOWN
        if (pFunctions == BridgeTable.SWI68_FUNCTIONS && pSharedUid == null) return CAR_SWI68
        if (pFunctions == BridgeTable.SWI133_FUNCTIONS && pSharedUid == "android.uid.system") return CAR_SWI133
        return CAR_UNKNOWN
    }

    /** Pure decision function for install / remove / idle. */
    fun decide(
        car: Int,
        enabled: Boolean,
        neutral: Boolean,
        installedBridgeVer: Int,
        installedShortcutVer: Int,
        bundledVer: Int,
        failures: Int,
    ): Int {
        if (car == CAR_UNREADABLE) return DO_NOTHING
        val hasBridge = installedBridgeVer >= 0 || installedShortcutVer >= 0
        val supported = car == CAR_A9 || car == CAR_SWI68 || car == CAR_SWI133
        if (!supported || !enabled || neutral) return if (hasBridge) DO_REMOVE else DO_NOTHING
        if (bundledVer <= 0) return DO_NOTHING
        val upToDate = if (car == CAR_A9) installedBridgeVer >= bundledVer
        else installedBridgeVer >= bundledVer && installedShortcutVer >= bundledVer
        if (upToDate) return DO_NOTHING
        if (failures >= MAX_FAILURES) return DO_NOTHING
        return DO_INSTALL
    }

    fun isOn(c: Context): Boolean = prefs(c).getBoolean(KEY_ON, true)

    fun restoreOnPref(c: Context, on: Boolean) {
        val e = prefs(c).edit().putBoolean(KEY_ON, on)
        if (on) e.remove(KEY_FAILURES).remove(KEY_NEUTRAL)
        e.commit()
    }

    fun setOn(c: Context, on: Boolean, done: (() -> Unit)? = null) {
        val e = prefs(c).edit().putBoolean(KEY_ON, on)
        if (on) e.remove(KEY_FAILURES).remove(KEY_NEUTRAL)
        e.apply()
        if (!on) {
            // Release hardware BroadcastRadio tuner BEFORE removing the bridge so stock radio reclaims it cleanly.
            runCatching { app.mg4dash.radio.RadioEngine.releaseTuner() }
        }
        check(c, if (on) "switch_on" else "switch_off", done)
    }

    fun rebootPending(c: Context): Boolean = prefs(c).getBoolean(KEY_REBOOT, false)

    fun booted(c: Context) {
        prefs(c).edit().putBoolean(KEY_REBOOT, false).apply()
    }

    fun onBridgeNeutral(c: Context, reason: String) {
        prefs(c).edit().putString(KEY_NEUTRAL, reason).apply()
        check(c, "neutral")
    }

    fun isAnyBridgeInstalled(c: Context): Boolean = installedPackages(c).isNotEmpty()

    /**
     * True when MG4Dash's integrated radio page should handle Radio card clicks:
     * in emulator/mock mode, or when the integrated tuner is active, or when the bridge is enabled
     * and installed (or currently installing). Returns false when the user disabled the bridge,
     * in maintenance mode, or on unsupported head units (e.g. SWI133 R22 / CAR_UNKNOWN) so the
     * Media card opens the stock SAIC radio instead of a dead RadioPage.
     */
    fun isIntegratedActive(c: Context): Boolean {
        if (BuildConfig.MOCK) return true
        if (app.mg4dash.system.Maintenance.on(c)) return false
        if (app.mg4dash.radio.RadioEngine.isTunerActive()) return true
        return isOn(c) && (isInstalling() || isAnyBridgeInstalled(c))
    }

    /**
     * Temporarily removes MG4Dash's radio bridge update(s) when entering driver maintenance mode
     * (dealer visit) or uninstalling MG4Dash, restoring the factory SAIC radio immediately while
     * preserving [KEY_ON] so leaving maintenance mode cleanly reinstalls the bridge.
     */
    fun suspendForMaintenance(c: Context) {
        if (BuildConfig.MOCK) return
        val appCtx = c.applicationContext ?: c
        runCatching { app.mg4dash.radio.RadioEngine.releaseTuner() }
        synchronized(opLock) {
            val pkgs = anyBridgePackages(appCtx)
            if (pkgs.isEmpty()) return
            prefs(appCtx).edit()
                .putBoolean(KEY_MAINT_SUSPENDED, true)
                .putInt(KEY_INSTALLED, 0)
                .commit()
            for (pkg in pkgs) {
                val err = uninstall(appCtx, pkg)
                if (err != null) Log.w(TAG, "maintenance suspend uninstall($pkg): $err")
                else Log.i(TAG, "maintenance suspend: removed bridge $pkg (stock SAIC radio restored)")
            }
        }
    }

    /** Clears the maintenance suspension marker when leaving maintenance mode. */
    fun resumeFromMaintenance(c: Context) {
        if (BuildConfig.MOCK) return
        val p = prefs(c.applicationContext ?: c)
        if (p.getBoolean(KEY_MAINT_SUSPENDED, false)) {
            p.edit().putBoolean(KEY_MAINT_SUSPENDED, false).commit()
        }
    }

    /**
     * Returns the integrated MG4Dash bridge package names currently installed on this device.
     * On _P, only counts version >= [BUNDLED_P_VERSION] (v4+) so legacy MG4Radio v1..v3 bridges
     * are never mistaken for MG4Dash's active bridge.
     */
    fun installedPackages(c: Context): List<String> {
        val pm = c.packageManager
        val out = ArrayList<String>()
        if (number(versionName(pm, A9_PKG), A9_PREFIX) > 0) out.add(A9_PKG)
        if (number(versionName(pm, P_SERVICE), P_BRIDGE_PREFIX) >= BUNDLED_P_VERSION) out.add(P_SERVICE)
        if (number(versionName(pm, P_SCREEN), P_SHORTCUT_PREFIX) >= BUNDLED_P_VERSION) out.add(P_SCREEN)
        return out
    }

    private fun anyBridgePackages(c: Context): List<String> {
        val pm = c.packageManager
        val out = ArrayList<String>()
        if (number(versionName(pm, A9_PKG), A9_PREFIX) > 0) out.add(A9_PKG)
        if (number(versionName(pm, P_SERVICE), P_BRIDGE_PREFIX) > 0) out.add(P_SERVICE)
        if (number(versionName(pm, P_SCREEN), P_SHORTCUT_PREFIX) > 0) out.add(P_SCREEN)
        return out
    }

    fun isA9Bridge(versionName: String?): Boolean = versionName?.startsWith(A9_PREFIX) == true
    fun isPBridge(versionName: String?): Boolean =
        versionName?.startsWith(P_BRIDGE_PREFIX) == true || versionName?.startsWith(P_SHORTCUT_PREFIX) == true

    fun check(c: Context, why: String, done: (() -> Unit)? = null) {
        if (BuildConfig.MOCK) {
            done?.invoke()
            return
        }
        val app = c.applicationContext
        worker().post {
            try {
                apply(app, why)
            } catch (t: Throwable) {
                Log.w(TAG, "check($why): ${t.message}")
            } finally {
                if (done != null) Handler(Looper.getMainLooper()).post(done)
            }
        }
    }

    private fun failuresFor(p: SharedPreferences, ver: Int): Int {
        val raw = p.getString(KEY_FAILURES, null) ?: return 0
        val parts = raw.split('|')
        if (parts.size != 2 || parts[0].toIntOrNull() != ver) return 0
        return parts[1].toIntOrNull() ?: 0
    }

    private fun apply(c: Context, why: String) {
        synchronized(opLock) {
            clearLegacyIntegratedSetting(c)
            if (app.mg4dash.system.Maintenance.on(c)) return
            val pm = c.packageManager
            val p = prefs(c)
            val car = detectCar(c, pm)
            val neutral = !p.getString(KEY_NEUTRAL, "").isNullOrEmpty()
            val on = p.getBoolean(KEY_ON, true)
            val prevInstalled = p.getInt(KEY_INSTALLED, 0)

            val (bridgeVer, shortcutVer, bundledVer) = when (car) {
                CAR_A9 -> Triple(number(versionName(pm, A9_PKG), A9_PREFIX), -1, BUNDLED_A9_VERSION)
                CAR_SWI68, CAR_SWI133 -> Triple(
                    number(versionName(pm, P_SERVICE), P_BRIDGE_PREFIX),
                    number(versionName(pm, P_SCREEN), P_SHORTCUT_PREFIX),
                    BUNDLED_P_VERSION,
                )
                else -> Triple(-1, -1, 0)
            }
            val failures = failuresFor(p, bundledVer)
            val maintSuspended = p.getBoolean(KEY_MAINT_SUSPENDED, false)
            // If user manually uninstalled the bridge (or either APK of the _P pair) from Android Settings,
            // respect the removal: clean up any remaining sibling APK and turn the switch off instead of re-installing.
            // Never misclassify our own temporary removal during maintenance mode as a manual uninstall.
            val externallyRemoved = when (car) {
                CAR_A9 -> bridgeVer < 0
                CAR_SWI68, CAR_SWI133 -> bridgeVer < 0 || shortcutVer < 0
                else -> false
            }
            if (on && !neutral && !maintSuspended && prevInstalled > 0 && externallyRemoved) {
                Log.i(TAG, "check($why): bridge removed externally (b=$bridgeVer s=$shortcutVer), turning switch off")
                runCatching { app.mg4dash.radio.RadioEngine.releaseTuner() }
                for (pkg in anyBridgePackages(c)) uninstall(c, pkg)
                p.edit().putBoolean(KEY_ON, false).putInt(KEY_INSTALLED, 0).remove(KEY_FAILURES).commit()
                return
            }
            val action = decide(car, on, neutral, bridgeVer, shortcutVer, bundledVer, failures)
            Log.i(TAG, "check($why): car=$car on=$on neutral=$neutral b=$bridgeVer s=$shortcutVer target=$bundledVer -> $action")
            when (action) {
                DO_INSTALL -> {
                    installing = true
                    runCatching { app.mg4dash.radio.RadioEngine.publishBridgeProgress() }
                    var abortedEarly = false
                    val err = try {
                        val store = app.mg4dash.radio.store.RadioStore.get(c)
                        // Import legacy standalone MG4Radio data synchronously BEFORE replacing/removing
                        // com.saicmotor.radio so favorites, last station, RDS flags and logos migrate cleanly.
                        var preInstallErr: String? = null
                        if (car == CAR_A9) {
                            val rep = runCatching {
                                app.mg4dash.radio.store.LegacyRadioImporter.importIfNeeded(c, store)
                            }.getOrNull()
                            if (rep?.imported == true) {
                                runCatching { app.mg4dash.radio.RadioEngine.reloadFromStore() }
                            }
                        } else if (car == CAR_SWI68 || car == CAR_SWI133) {
                            preInstallErr = removeStandaloneRadioOnP(c, pm, store)
                            // For _P cars migrating straight from stock SAIC radio (never had MG4Radio standalone),
                            // import favorites & station lists from stock IRadioAppService BEFORE replacing it with the bridge.
                            if (preInstallErr == null && !store.legacyMigrated && bridgeVer < 0) {
                                val stockRep = runCatching {
                                    app.mg4dash.radio.store.LegacyRadioImporter.importFromStockPService(c, store)
                                }.getOrNull()
                                if (stockRep?.imported == true && !stockRep.hadError) {
                                    runCatching { app.mg4dash.radio.RadioEngine.reloadFromStore() }
                                } else if (failures < MAX_FAILURES - 1) {
                                    Log.w(TAG, "stock _P import failed ($stockRep) — retrying before overwriting stock service")
                                    preInstallErr = "stock_p_import_failed"
                                }
                            }
                        }
                        if (app.mg4dash.system.Maintenance.on(c) || !isOn(c)) {
                            abortedEarly = true
                            null
                        } else {
                            preInstallErr ?: when (car) {
                                CAR_A9 -> installAsset(c, A9_ASSET, A9_PKG)
                                CAR_SWI68 -> {
                                    val e1 = if (bridgeVer != bundledVer) installAsset(c, SWI68_ASSET, P_SERVICE) else null
                                    e1 ?: if (shortcutVer != bundledVer) installAsset(c, SHORTCUT_ASSET, P_SCREEN) else null
                                }
                                CAR_SWI133 -> {
                                    val e1 = if (bridgeVer != bundledVer) installAsset(c, SWI133_ASSET, P_SERVICE) else null
                                    e1 ?: if (shortcutVer != bundledVer) installAsset(c, SHORTCUT_ASSET, P_SCREEN) else null
                                }
                                else -> "unsupported"
                            }
                        }
                    } finally {
                        installing = false
                    }
                    if (abortedEarly || app.mg4dash.system.Maintenance.on(c)) {
                        runCatching { app.mg4dash.radio.RadioEngine.publishBridgeProgress() }
                        return
                    }
                    if (err == null) {
                        p.edit()
                            .putInt(KEY_INSTALLED, bundledVer)
                            .putBoolean(KEY_MAINT_SUSPENDED, false)
                            .remove(KEY_FAILURES)
                            .putBoolean(KEY_REBOOT, true)
                            .commit()
                        Log.i(TAG, "bridge installed (car=$car, ver=$bundledVer); activating integrated tuner")
                        runCatching { app.mg4dash.radio.RadioEngine.syncBridgeState(c) }
                        if (car == CAR_A9) {
                            Thread({
                                runCatching { app.mg4dash.system.OldProcess.restartRadio(c, killRadio = false) }
                            }, "mg4-radio-launcher-rebind").apply { isDaemon = true }.start()
                        }
                    } else {
                        p.edit().putString(KEY_FAILURES, "$bundledVer|${failures + 1}").commit()
                        Log.w(TAG, "bridge install failed ($err)")
                        runCatching { app.mg4dash.radio.RadioEngine.publishBridgeProgress() }
                        if (err == "stock_p_import_failed" && failures + 1 < MAX_FAILURES) {
                            worker().postDelayed({
                                if (!app.mg4dash.system.Maintenance.on(c)) check(c, "stock_p_retry")
                            }, 5_000L)
                        }
                    }
                }
                DO_REMOVE -> {
                    runCatching { app.mg4dash.radio.RadioEngine.releaseTuner() }
                    val removed = anyBridgePackages(c)
                    for (pkg in removed) uninstall(c, pkg)
                    val e = p.edit().putInt(KEY_INSTALLED, 0).putBoolean(KEY_MAINT_SUSPENDED, false).putBoolean(KEY_REBOOT, true)
                    if (neutral) e.putBoolean(KEY_ON, false).remove(KEY_NEUTRAL)
                    e.apply()
                    if (car == CAR_A9 && A9_PKG in removed) {
                        Thread({
                            runCatching { app.mg4dash.system.OldProcess.restartRadio(c, killRadio = false) }
                        }, "mg4-radio-launcher-rebind").apply { isDaemon = true }.start()
                    }
                }
            }
        }
    }

    internal fun removeStandaloneRadioOnP(
        c: Context,
        pm: PackageManager,
        store: app.mg4dash.radio.store.RadioStore = app.mg4dash.radio.store.RadioStore.get(c),
        importer: () -> app.mg4dash.radio.store.LegacyRadioImporter.Report? = {
            runCatching { app.mg4dash.radio.store.LegacyRadioImporter.importIfNeeded(c, store) }.getOrNull()
        },
        uninstaller: (String) -> String? = { pkg -> uninstall(c, pkg) },
    ): String? {
        val ai = try { pm.getApplicationInfo(A9_PKG, 0) } catch (_: Throwable) { return null }
        if ((ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) return null
        Log.i(TAG, "Standalone MG4Radio detected on _P: importing data before replacing with v4 bridge")
        if (!store.legacyMigrated) {
            val rep = importer()
            if (rep == null || !rep.imported || rep.hadError || !store.legacyMigrated) {
                Log.w(TAG, "Standalone MG4Radio import failed ($rep) — refusing to uninstall $A9_PKG to prevent data loss")
                return "legacy_import_failed"
            }
            runCatching { app.mg4dash.radio.RadioEngine.reloadFromStore() }
        }
        val err = uninstaller(A9_PKG)
        if (err != null) Log.w(TAG, "Could not uninstall standalone MG4Radio: $err")
        return null
    }

    @Suppress("DEPRECATION")
    fun detectCar(c: Context, pm: PackageManager = c.packageManager): Int {
        // Query MATCH_FACTORY_ONLY for presence + factory versionCode only.
        // On Android 9, MATCH_FACTORY_ONLY on an UPDATED_SYSTEM_APP reads mDisabledSysPackages whose
        // PackageSignatures is empty ([]), so signature parity MUST be verified against the active package
        // (which Android guarantees shares the factory app's signing certificate).
        val a9 = try { pm.getPackageInfo(A9_PKG, MATCH_FACTORY_ONLY) } catch (_: Throwable) { null }
        if (a9 != null) {
            val sameKey = hasSameKey(pm, c.packageName, A9_PKG)
            return carOf(true, a9.longVersionCode, sameKey, false, 0, null, null)
        }
        val pSvc = try { pm.getPackageInfo(P_SERVICE, MATCH_FACTORY_ONLY) } catch (_: Throwable) { null }
            ?: return CAR_NONE
        val hasScreen = try { pm.getPackageInfo(P_SCREEN, MATCH_FACTORY_ONLY) != null } catch (_: Throwable) { false }
        val apk = pSvc.applicationInfo?.sourceDir ?: return CAR_UNREADABLE
        val tbl = if (hasScreen) BridgeTable.read(apk) else null
        return carOf(false, 0L, false, hasScreen, tbl?.functions ?: 0, tbl?.diff, pSvc.sharedUserId)
    }

    @Suppress("DEPRECATION")
    internal fun hasSameKey(pm: PackageManager, ownPkg: String, otherPkg: String): Boolean {
        val sigMatch = try { pm.checkSignatures(ownPkg, otherPkg) } catch (_: Throwable) { PackageManager.SIGNATURE_UNKNOWN_PACKAGE }
        if (sigMatch == PackageManager.SIGNATURE_MATCH) return true
        val own = try { pm.getPackageInfo(ownPkg, PackageManager.GET_SIGNATURES).signatures } catch (_: Throwable) { null }
        val other = try { pm.getPackageInfo(otherPkg, PackageManager.GET_SIGNATURES).signatures } catch (_: Throwable) { null }
        return !own.isNullOrEmpty() && !other.isNullOrEmpty() &&
            own.map { it.toCharsString() }.toSet() == other.map { it.toCharsString() }.toSet()
    }

    private fun versionName(pm: PackageManager, pkg: String): String? =
        try { pm.getPackageInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS).versionName } catch (_: Throwable) { null }

    private fun installAsset(c: Context, asset: String, pkg: String): String? {
        val pi = c.packageManager.packageInstaller
        var s: PackageInstaller.Session? = null
        return try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(pkg)
                // Mandatory on SAIC mt2712_saic_eh32 (equivalent to `pm install -f` / InstallSession.INTERNAL)
                setInstallLocation(android.content.pm.PackageInfo.INSTALL_LOCATION_INTERNAL_ONLY)
                try {
                    val f = javaClass.getField("installFlags")
                    f.setInt(this, f.getInt(this) or app.mg4dash.system.InstallSession.INTERNAL)
                } catch (e: Throwable) {
                    Log.w(TAG, "installFlags: ${e.message}")
                }
            }
            val id = pi.createSession(params)
            s = pi.openSession(id)
            c.assets.open(asset).use { input ->
                s.openWrite("base.apk", 0, -1).use { out ->
                    input.copyTo(out)
                    s.fsync(out)
                }
            }
            val res = Result(c)
            try {
                s.commit(res.sender())
                res.await()
            } finally {
                res.close()
            }
        } catch (t: Throwable) {
            runCatching { s?.abandon() }
            t.message ?: t.javaClass.simpleName
        } finally {
            runCatching { s?.close() }
        }
    }

    private fun uninstall(c: Context, pkg: String): String? = try {
        val res = Result(c)
        try {
            c.packageManager.packageInstaller.uninstall(pkg, res.sender())
            res.await()
        } finally {
            res.close()
        }
    } catch (t: Throwable) {
        t.message ?: t.javaClass.simpleName
    }

    private class Result(private val c: Context) : BroadcastReceiver() {
        private val token = java.lang.Long.toHexString(random.nextLong())
        private val latch = CountDownLatch(1)
        @Volatile private var status = PackageInstaller.STATUS_FAILURE
        @Volatile private var message: String? = null
        @Volatile private var closed = false

        init {
            c.registerReceiver(this, IntentFilter(STATUS_ACTION), "android.permission.INSTALL_PACKAGES", resultHandler())
        }

        fun sender() = PendingIntent.getBroadcast(
            c, token.hashCode(),
            Intent(STATUS_ACTION).setPackage(c.packageName).putExtra("token", token),
            PendingIntent.FLAG_UPDATE_CURRENT
        ).intentSender

        override fun onReceive(ctx: Context?, i: Intent?) {
            if (i == null || i.getStringExtra("token") != token) return
            status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            message = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            latch.countDown()
        }

        fun await(): String? {
            if (!latch.await(120, TimeUnit.SECONDS)) return "timeout"
            return if (status == PackageInstaller.STATUS_SUCCESS) null else "status $status ${message.orEmpty()}".trim()
        }

        fun close() {
            if (closed) return
            closed = true
            runCatching { c.unregisterReceiver(this) }
        }
    }
}
