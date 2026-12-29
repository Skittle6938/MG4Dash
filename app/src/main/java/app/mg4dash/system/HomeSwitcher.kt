package app.mg4dash.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager

/**
 * Home screen (HOME).
 *
 * The SAIC launcher declares priority 2 on HOME; an installed app is capped at 0,
 * and Android then ignores the "default" choice. For MG4Dash to be home (owner's choice
 * B), ONLY the SAIC home activity is DISABLED; its service (camera, audio sources,
 * SystemUI commands) stays active. Service mode and the crash safeguard
 * re-enable it. Requires the system uid.
 *
 * Warning: "adb shell pm enable …" is refused on the car (the shell has no right);
 * only MG4Dash (system uid) can re-enable SAIC home. If MG4Dash no longer starts:
 *   adb shell cmd package compile -m speed -f app.mg4dash
 *   adb shell cmd package set-home-activity --user 0 app.mg4dash/.MainActivity
 */
object HomeSwitcher {
    private const val TAG = "Home"
    private val homeLock = Any()
    private val rescueNotify: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "home-rescue").apply { isDaemon = true }
    }
    private val DEFAULT_STOCK = ComponentName("com.saicmotor.launcher", "com.saicmotor.launcher.view.MainActivity")

    /**
     * SAIC home of this firmware: com.saicmotor.launcher on SWI69, com.saicmotor.hmi.launcher
     * on the old SDK. Found among HOME activities (disabled included) of a SAIC package,
     * then remembered: once disabled, it no longer appears in ordinary resolutions.
     */
    @Volatile var STOCK: ComponentName = DEFAULT_STOCK
        private set

    fun init(context: Context) {
        val sp = Prefs(context).raw
        val saved = sp.getString("stock_home", null)?.let { ComponentName.unflattenFromString(it) }
        if (saved != null && !isWizard(saved)) { STOCK = saved; return }
        // Versions ≤ 1.5.0 could keep the first boot wizard (SWI165, #50): look for
        // the real home. The wizard stays as it is (re-enabling it could restart it)
        val wizardWasReplaced = saved != null && try {
            context.packageManager.getComponentEnabledSetting(saved) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } catch (_: Exception) { false }
        val found = try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DISABLED_COMPONENTS)
                .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
                .filter { it.packageName.startsWith("com.saicmotor") && !isWizard(it) }
                .sortedBy { when { it == DEFAULT_STOCK -> 0; it.packageName == "com.saicmotor.hmi.launcher" -> 1; else -> 2 } }
                .firstOrNull()
        } catch (_: Exception) { null }
        STOCK = found ?: DEFAULT_STOCK
        if (found != null) sp.edit().putString("stock_home", found.flattenToString()).apply()
        Log.i(TAG, "SAIC home: ${STOCK.flattenToShortString()}")
        // The user had asked to replace home: do it on the right component
        if (wizardWasReplaced && found != null) replaceStock(context)
    }

    /** The first boot wizard (com.saicmotor.hmi.setupwizard) also declares HOME: it is not home. */
    private fun isWizard(c: ComponentName) = c.packageName.contains("setupwizard")

    fun ours(context: Context) = ComponentName(context.packageName, "app.mg4dash.MainActivity")

    /** Currently resolved HOME component, or null. */
    fun currentHome(context: Context): ComponentName? {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val ri = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return ri?.activityInfo?.let { ComponentName(it.packageName, it.name) }
    }

    internal fun stockEnabledOrNull(context: Context): Boolean? = try {
        context.packageManager.getComponentEnabledSetting(STOCK) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    } catch (_: Exception) { null }

    fun isStockEnabled(context: Context): Boolean = stockEnabledOrNull(context) ?: true

    /** MG4Dash becomes home: preference set, then SAIC home disabled. */
    fun replaceStock(context: Context): Boolean {
        ownHomesBack(context)
        val ok = synchronized(homeLock) {
            Prefs(context).valetMode = false
            Prefs(context).valetAuto = false
            setPreferred(context, ours(context))
            try {
                context.packageManager.setComponentEnabledSetting(
                    STOCK, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP,
                )
                // Re-register preferred HOME against the final candidate list so multi-launcher setups do not reset to ResolverActivity
                setPreferred(context, ours(context))
                val now = currentHome(context)
                Log.i(TAG, "SAIC home disabled; HOME resolves to: ${now?.flattenToShortString()}")
                tellRescue(context, "1")
                true
            } catch (e: SecurityException) {
                Log.e(TAG, "disabling SAIC home refused (system uid required)", e)
                false
            }
        }
        // Out of maintenance mode, whatever the way: Radio Dash back if it was switched off for it (#193 review: the
        // package changes off the main thread, the button's own)
        radiosBack(context)
        Overlays.maintenanceLeft(context, "maintenance left, MG4Dash home")
        // Off the main thread: setprop waits for its process (06/12 review)
        SaicLog.maintenanceAsync(context, false)
        if (!ok) return false
        app.mg4dash.ui.VolumeBar.settingChanged(context)
        app.mg4dash.ui.GlobalCallBanner.settingChanged(context)
        HvacDrawerOverlay.applyAsync(context, "MG4Dash home enabled")
        return true
    }

    /** MG4Dash's activities that declare HOME (MG4Dash Rescue's last resort disables them, #196). */
    internal val OWN_HOMES = listOf("app.mg4dash.MainActivity", "app.mg4dash.ui.BootSplashActivity")

    /**
     * #196: MG4Dash's home screens enabled again, as the driver brings MG4Dash back. MG4Dash Rescue disables them only
     * when, after putting SAIC home back, HOME still opened MG4Dash.
     */
    internal fun ownHomesBack(context: Context) {
        val pm = context.packageManager
        for (cls in OWN_HOMES - BootScreenGuard.SPLASH) try {
            val c = ComponentName(context.packageName, cls)
            if (pm.getComponentEnabledSetting(c) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                pm.setComponentEnabledSetting(c, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP)
                Log.i(TAG, "${c.shortClassName} enabled again (disabled by the rescue)")
            }
        } catch (e: Exception) { Log.w(TAG, "enabling $cls: ${e.message}") }
        // The startup screen only when no other launcher's can tie with it (#222)
        BootScreenGuard.apply(context, "own homes back")
    }

    /** Radio Dash as outside maintenance mode: a package change only, on its own thread. */
    private fun radiosBack(context: Context) {
        val appCtx = context.applicationContext
        radios.execute {
            // #193 review: maintenance entered again meanwhile: its own radio steps come after this, nothing undone here
            if (Prefs(appCtx).valetMode) { Log.i(TAG, "radios: maintenance again, Radio Dash left off"); return@execute }
            try { app.mg4dash.radio.bridge.BridgeInstall.resumeFromMaintenance(appCtx) } catch (e: Exception) { Log.w(TAG, "Radio bridge resume: ${e.message}") }
            try { RadioDashGuard.maintenanceOff(appCtx) } catch (e: Exception) { Log.w(TAG, "Radio Dash back: ${e.message}") }
        }
    }

    /**
     * #193 review: the radios' package changes, leaving and entering maintenance mode, one after the other in the
     * order asked (a quick back-and-forth never leaves Radio Dash on in maintenance mode).
     */
    internal val radios: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "radios").apply { isDaemon = true }
    }

    /** Waits until every radio change asked so far is done, [maxMs] at most (before the process is stopped). */
    fun awaitRadios(maxMs: Long): Boolean = try {
        radios.submit { }.get(maxMs, java.util.concurrent.TimeUnit.MILLISECONDS); true
    } catch (e: Exception) { Log.w(TAG, "radios not done in $maxMs ms: ${e.javaClass.simpleName}"); false }

    /** [step] after every radio change asked before it, off the caller's thread (never a wait on the main thread). */
    private fun inRadioOrder(step: () -> Unit) {
        radios.execute { try { step() } catch (e: Throwable) { Log.w(TAG, "radios: ${e.message}") } }
    }

    /**
     * Out of maintenance mode with the SAIC home kept as the home (Discussion #111: MG4Dash used as an app, opened from
     * MG4Swipe): nothing disabled, Radio Dash back if it was switched off for maintenance, the rescue told.
     */
    fun leaveMaintenanceKeepStock(context: Context) {
        ownHomesBack(context)
        synchronized(homeLock) {
            Prefs(context).valetMode = false
            Prefs(context).valetAuto = false
        }
        radiosBack(context)
        Overlays.maintenanceLeft(context, "maintenance left, SAIC home kept")
        // Off the main thread: setprop waits for its process (06/12 review)
        SaicLog.maintenanceAsync(context, false)
        noteHome(context)
        Log.i(TAG, "maintenance mode left, SAIC home kept: MG4Dash used as an app")
    }

    /**
     * Should MG4Dash set itself as home again? Only when the driver chose it ([stockDisabled]: SAIC home replaced),
     * not in maintenance mode, and Android lost that choice ([current]: its chooser, Settings' FallbackHome, or nothing).
     * Another launcher the user picked since (#222) stays the home: MG4Dash does not take its place back.
     */
    internal fun needsHomeBack(valet: Boolean, stockDisabled: Boolean, current: ComponentName?, ours: ComponentName): Boolean =
        !valet && stockDisabled && current != ours && choiceLost(current)

    /** HOME resolved to no launcher: nothing, Android's chooser, or Settings' FallbackHome (no home left). */
    internal fun choiceLost(current: ComponentName?): Boolean =
        current == null || current.packageName == "android" || current.className.contains("Resolver") ||
            current.packageName.contains("lenspicker") || current.className.endsWith(".FallbackHome")

    /**
     * MG4Dash's default home kept (15/11): during an update its HOME activities are gone for a moment, and Android
     * drops the home preference if HOME is resolved then (its set of candidates changed). The car then shows
     * Android's home chooser. Checked at each start, after an update and again a few seconds later.
     */
    fun ensureHome(context: Context, why: String) {
        val restored = synchronized(homeLock) {
            try {
                val cur = currentHome(context)
                if (!needsHomeBack(Prefs(context).valetMode, !isStockEnabled(context), cur, ours(context))) { noteHomeLocked(context); return@synchronized false }
                setPreferred(context, ours(context))
                Log.i(TAG, "MG4Dash set as home again ($why): HOME was ${cur?.flattenToShortString()}, now ${currentHome(context)?.flattenToShortString()}")
                noteHomeLocked(context)
                true
            } catch (e: Exception) { Log.w(TAG, "home check ($why): ${e.message}"); false }
        }
        if (restored) {
            app.mg4dash.ui.VolumeBar.settingChanged(context)
            app.mg4dash.ui.GlobalCallBanner.settingChanged(context)
            HvacDrawerOverlay.applyAsync(context, "MG4Dash home restored")
        }
    }

    /** Global setting read by MG4Dash Rescue: "1" MG4Dash is the home chosen, "0" it is not. */
    const val KEY_HOME = "mg4dash_home"

    /**
     * What to tell MG4Dash Rescue about the home (19/11: with SAIC home enabled, the rescue did not know MG4Dash was the
     * home and left it crashing): "auto" in the service mode MG4Dash's crash guard put (the rescue may bring it back
     * after a repair), "0" in the driver's maintenance mode or with another home in use, "1" with SAIC home replaced or
     * MG4Dash the HOME resolved; null with Android's chooser (after a crash loop Android forgets the preference: the
     * last word stays).
     */
    internal fun homeWord(valet: Boolean, stockDisabled: Boolean, current: ComponentName?, ours: ComponentName, valetAuto: Boolean = false): String? = when {
        valet && valetAuto -> "auto"
        valet -> "0"
        stockDisabled || current == ours -> "1"
        current == null || current.packageName == "android" || current.className.contains("Resolver") || current.packageName.contains("lenspicker") -> null
        else -> "0"
    }

    /** Tells MG4Dash Rescue whether MG4Dash is the home now. */
    fun noteHome(context: Context) = synchronized(homeLock) { noteHomeLocked(context) }

    private fun noteHomeLocked(context: Context) = Prefs(context).let { p ->
        tellRescue(context, homeWord(p.valetMode, !isStockEnabled(context), currentHome(context), ours(context), p.valetAuto))
    }

    /**
     * Back as the home after MG4Dash Rescue repaired it (19/11): a service mode MG4Dash's own crash guard had put is left,
     * as [replaceStock] leaves it (SAIC home itself as the driver had it); the driver's own service mode stays.
     */
    fun backAfterRescue(context: Context) {
        val left = synchronized(homeLock) {
            val p = Prefs(context)
            if (!p.valetMode || !p.valetAuto) return@synchronized false
            if (currentHome(context) != ours(context)) return@synchronized false
            p.valetMode = false; p.valetAuto = false
            tellRescue(context, "1")
            true
        }
        if (!left) return
        Log.i(TAG, "service mode left: MG4Dash is the home again after its repair")
        Overlays.maintenanceLeft(context, "service mode left after the rescue")
    }

    /** Queues the Rescue notification in strict [homeLock] FIFO order without blocking [homeLock] on cross-process IPC. */
    private fun tellRescue(context: Context, word: String?): java.util.concurrent.Future<*>? {
        if (word == null || app.mg4dash.BuildConfig.MOCK) return null
        val app = context.applicationContext
        return rescueNotify.submit {
            RescueLink.sync(app, word)
            try {
                if (android.provider.Settings.Global.getString(app.contentResolver, KEY_HOME) != word) {
                    android.provider.Settings.Global.putString(app.contentResolver, KEY_HOME, word)
                    Log.i(TAG, "rescue told: home $word")
                }
            } catch (e: Exception) { Log.w(TAG, "home word: ${e.message}") }
        }
    }

    /**
     * Service mode: re-enables SAIC home, makes it preferred, then opens it. [auto]: put by MG4Dash's crash guard, not by
     * the driver (MG4Dash Rescue then brings MG4Dash back once its code is repaired).
     */
    fun switchToStock(context: Context, auto: Boolean = false, steps: List<Pair<String, () -> Unit>>? = null): Boolean {
        val ok = synchronized(homeLock) {
            Prefs(context).valetMode = true
            Prefs(context).valetAuto = auto
            // SAIC home first: the crash guard comes here when MG4Dash keeps crashing at start, maybe in the profile code
            // below, which must then never keep the car without a home
            val enabled = try {
                context.packageManager.setComponentEnabledSetting(
                    STOCK, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP,
                )
                setPreferred(context, STOCK)
                true
            } catch (e: SecurityException) {
                Log.e(TAG, "re-enabling SAIC home refused", e)
                false
            }
            enabled
        }
        Log.i(TAG, "SAIC home re-enabled → $ok")
        // Opened at once, before anything that could block or fail (06/12 review: from the crash guard too)
        if (ok) {
            try {
                context.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setComponent(STOCK).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                Log.w(TAG, "opening SAIC launcher: ${e.message}")
            }
        }
        val (stillValet, rescueFuture) = synchronized(homeLock) {
            val p = Prefs(context)
            if (p.valetMode) {
                val f = try { tellRescue(context, if (p.valetAuto) "auto" else "0") } catch (e: Exception) { Log.w(TAG, "rescue: ${e.message}"); null }
                true to f
            } else {
                false to null
            }
        }
        if (!stillValet) return ok
        try { rescueFuture?.get(1_000L, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (e: Exception) { Log.w(TAG, "rescue wait: ${e.javaClass.simpleName}") }
        if (!synchronized(homeLock) { Prefs(context).valetMode }) return ok
        if (steps == null) afterStockHome(context, auto) else afterStockHome(context, auto, steps)
        return ok
    }

    /**
     * What maintenance mode undoes once SAIC home is back, each step on its own: one failing (a damaged profile, a car
     * service missing) never stops the others.
     */
    internal fun afterStockHome(context: Context, auto: Boolean, steps: List<Pair<String, () -> Unit>> = maintenanceSteps(context, auto)) {
        for ((name, step) in steps) try { step() } catch (e: Throwable) { Log.w(TAG, "maintenance, $name: ${e.message}") }
    }

    internal fun maintenanceSteps(context: Context, auto: Boolean): List<Pair<String, () -> Unit>> = listOf(
        "profile vehicle" to { ProfileVehicle.cancel() },
        "profiles" to { Profiles.resume(context) },
        // A "*" on MG4Dash's climate pop-up opens the car's own again, the key filter is off (#255)
        "wheel stars" to { app.mg4dash.climate.ClimatePopup.giveBack(context) },
        "lyrics" to { Maintenance.hideLyricsOverlay() },
        // The driver's maintenance mode: suspend our radio bridges so the car's stock SAIC radio works at the dealer,
        // and switch legacy standalone Radio Dash off where the car has its own radio (not for the crash guard's).
        "radio dash" to { if (!auto) inRadioOrder { if (Prefs(context).valetMode) RadioDashGuard.maintenanceOn(context) } },
        // SAIC's debug log is SAIC's again while in maintenance mode (for a visit to the dealer, #111)
        "saic log" to { SaicLog.maintenanceAsync(context, true) },
        // The car's own climate popup, bars and brightness back (06/12: in maintenance MG4Dash acts on nothing)
        "climate popup overlay" to { Thread { try { HvacPopupOverlay.apply(context) } catch (e: Exception) { Log.w(TAG, "popup overlay: ${e.message}") } }.start() },
        "hvac drawer overlay" to { HvacDrawerOverlay.applyAsync(context, "maintenance") },
        "volume bar" to { app.mg4dash.ui.VolumeBar.settingChanged(context) },
        "call banner" to { app.mg4dash.ui.GlobalCallBanner.settingChanged(context) },
        "abrp" to { app.mg4dash.energy.AbrpUploader.stop() },
        "bars" to { app.mg4dash.ui.EmbeddedApp.refreshImmersive(context) },
        "brightness" to { app.mg4dash.brightness.SmartBrightness.releaseForMaintenance(context) },
    )

    /**
     * Before MG4Dash uninstalls itself: SAIC home enabled again and the preferred HOME, without opening it nor any
     * maintenance mode; true only when HOME really resolves to it.
     */
    fun stockHomeBack(context: Context): Boolean = try {
        app.mg4dash.energy.AbrpUploader.stop()
        runCatching { app.mg4dash.radio.bridge.BridgeInstall.suspendForMaintenance(context) }
        RadioDashGuard.maintenanceOff(context)
        RadioBridge.stockRadioBack(context, "before MG4Dash's uninstall")
        try { SaicLog.restoreForUninstall() } catch (e: Exception) { Log.w(TAG, "SAIC log: ${e.message}") }
        // The SAIC bars as the car has them: MG4Dash's entries out of policy_control (MG4Control's kept)
        try { app.mg4dash.ui.EmbeddedApp.releaseAll(context) } catch (e: Exception) { Log.w(TAG, "bars: ${e.message}") }
        synchronized(homeLock) {
            context.packageManager.setComponentEnabledSetting(STOCK, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP)
            setPreferred(context, STOCK)
            (currentHome(context) == STOCK).also { Log.i(TAG, "SAIC home back before the uninstall → $it") }
        }
    } catch (e: Exception) { Log.e(TAG, "SAIC home back: ${e.message}"); false }

    /**
     * #193 review: MG4Dash chosen as the home in Android's settings while maintenance cannot be left yet (the rescue not
     * ready): that choice undone, SAIC home the preferred HOME again, so Android does not open MG4Dash over and over.
     */
    fun undoHomeChoice(context: Context): Boolean = synchronized(homeLock) {
        try {
            setPreferred(context, STOCK)
            (currentHome(context) == STOCK).also { Log.i(TAG, "MG4Dash's choice as the home undone, SAIC home back → $it") }
        } catch (e: Exception) { Log.w(TAG, "undo home choice: ${e.message}"); false }
    }

    @Suppress("DEPRECATION")
    private fun setPreferred(context: Context, target: ComponentName) {
        val pm = context.packageManager
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val candidates = (pm.queryIntentActivities(homeIntent, 0)
            .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) } + target).distinct()
        try {
            candidates.map { it.packageName }.distinct().forEach { pm.clearPackagePreferredActivities(it) }
            val filter = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT)
            }
            pm.addPreferredActivity(filter, IntentFilter.MATCH_CATEGORY_EMPTY, candidates.toTypedArray(), target)
        } catch (e: SecurityException) {
            Log.w(TAG, "HOME preference refused: ${e.message}")
        }
    }
}
