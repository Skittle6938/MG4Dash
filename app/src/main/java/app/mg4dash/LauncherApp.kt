package app.mg4dash

import android.app.Application
import app.mg4dash.car.CarBridge
import app.mg4dash.energy.ConsumptionEstimator
import app.mg4dash.media.MediaHub
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.WheelNative
import app.mg4dash.weather.WeatherRepo

/** Open for the tests only, whose app ends the screens they leave open (TestLauncherApp). */
open class LauncherApp : Application() {

    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        tellRescueWhenCodeDoesNotLoad(base)
    }

    /**
     * First of all: a crash of code that does not load (damaged compiled code, 19/11) is told to MG4Dash Rescue at
     * once, which repairs it; then the crash goes on as usual. Only Android's own classes here: MG4Dash's may not load.
     */
    private fun tellRescueWhenCodeDoesNotLoad(base: android.content.Context) {
        // Once per process (tests make a new app for each test: no chain of handlers, the latest app's context)
        rescueBase = base
        if (rescueInstalled) return
        rescueInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val ctx = rescueBase ?: throw IllegalStateException("no app")
                var e: Throwable? = error
                var load = false
                while (e != null && !load) { load = e is ClassNotFoundException || e is LinkageError; e = e.cause }
                if (load) ctx.sendBroadcast(android.content.Intent("app.mg4dash.rescue.CRASH").setPackage("app.mg4dash.rescue")
                    .addFlags(android.content.Intent.FLAG_INCLUDE_STOPPED_PACKAGES or android.content.Intent.FLAG_RECEIVER_FOREGROUND))
            } catch (_: Throwable) {}
            previous?.uncaughtException(thread, error)
        }
    }

    override fun onCreate() {
        super.onCreate()
        soundRequestedFromHome = false
        // The log kept on disk and the crash record, before anything else (03/12)
        Log.init(this, BuildConfig.VERSION_NAME)
        crashTest()
        Tr.app = this
        // Our startup screen kept the only one of its kind before the unlock (#222): at each process start, before the
        // unlock too (an install or update starts the process), and at each app change (below)
        if (!BuildConfig.MOCK) Thread({ app.mg4dash.system.BootScreenGuard.apply(this, "start") }, "boot-screen").start()
        // Car started before unlock (BootSplash screen): the settings storage
        // is not readable yet; everything else starts at unlock, in the same process.
        val um = getSystemService(USER_SERVICE) as android.os.UserManager
        if (!um.isUserUnlocked) {
            registerReceiver(object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context?, i: android.content.Intent?) {
                    try { unregisterReceiver(this) } catch (_: Throwable) {}
                    startAll()
                }
            }, android.content.IntentFilter(android.content.Intent.ACTION_USER_UNLOCKED))
            return
        }
        startAll()
    }

    /**
     * Maintenance mode (19/11): nothing but the three-finger gesture and its "Back to MG4Dash" banner, what that
     * banner needs (SAIC home known), the fog button's overlay taken off, and the rescue app kept up to date. Neither the
     * car link, the media and radio, the guidance, the location, the speed cameras, the weather, the Wi-Fi first, the
     * star key, the V2L, the brightness, the SAIC launcher link nor the boot's adb.
     */
    internal fun startMaintenance() {
        Log.i("App", "start ${BuildConfig.VERSION_NAME} in maintenance mode: the three-finger gesture only")
        for (step in MAINTENANCE_START) try { maintenanceStep(step) } catch (e: Throwable) { Log.e("App", "maintenance start, $step", e) }
    }

    private fun maintenanceStep(step: String) { when (step) {
        "home" -> { app.mg4dash.system.HomeSwitcher.init(this); app.mg4dash.system.HomeSwitcher.ensureHome(this, "start, maintenance") }
        "fog overlay off" -> app.mg4dash.system.FogOverlay.start(this, "start, maintenance")
        "gesture" -> { app.mg4dash.ui.ShortcutsPanel.init(this); app.mg4dash.ui.ShortcutsPanel.GlobalStrip.update(this) }
        // Audit A1: no sign of life here, no home is drawn (the rescue took it for a repaired home, SAIC home in front)
        "rescue" -> app.mg4dash.system.Rescue.start(this)
        // Radio bridges suspended & legacy Radio Dash kept off for the whole maintenance (car switched off halfway included)
        "radio dash off" -> if (app.mg4dash.system.Maintenance.on(this)) {
            if (!app.mg4dash.system.Prefs(this).valetAuto) {
                Thread({ app.mg4dash.system.RadioDashGuard.maintenanceOn(this) }, "maint-radio-off").start()
            }
        }
        // What MG4Dash changed stays undone (06/12): these only take back MG4Dash's own changes, if any are left.
        // The brightness is given back once, on entering (HomeSwitcher.afterStockHome), not at each start
        "popup overlay off" -> {
            app.mg4dash.system.HvacPopupOverlay.start(this)
            app.mg4dash.system.HvacDrawerOverlay.start(this)
            // The wheel's key filter too, if it is still on (#255)
            Thread({ app.mg4dash.system.WheelKeyFilter.ensure(this) }, "wheel-keys-off").start()
        }
        "bars released" -> { app.mg4dash.ui.EmbeddedApp.refreshImmersive(this); app.mg4dash.ui.VolumeBar.start(this); app.mg4dash.ui.GlobalCallBanner.start(this) }
        "saic log on" -> app.mg4dash.system.SaicLog.maintenanceAsync(this, true)
        // Nothing recorded from here on, its own log included (errors only)
        "log quiet" -> { Log.i("App", "maintenance mode: nothing recorded from now on, errors only"); Log.quiet = true }
        else -> Log.w("App", "maintenance start: unknown step $step")
    } }

    /**
     * Safety net trials (build with -PcrashTest, never published): the crash of code that does not load, as on 19/11;
     * "once" until MG4Dash Rescue has recompiled this install, "always" every time.
     */
    private fun crashTest() {
        val mode = BuildConfig.CRASH_TEST
        if (mode.isEmpty()) return
        // #193 trials: "native" a native crash at each start (SIGSEGV); "freeze" and "freezestart" are home's (MainActivity)
        if (mode == "native") { Log.e("CrashTest", "native crash"); android.os.Process.sendSignal(android.os.Process.myPid(), 11) }
        if (mode == "freeze" || mode == "freezestart" || mode == "freezeboot") return
        if (mode == "once") {
            val updated = try { packageManager.getPackageInfo(packageName, 0).lastUpdateTime } catch (_: Exception) { 0L }
            val done = try { android.provider.Settings.Global.getString(contentResolver, "mg4dash_rescue_recompiled") } catch (_: Exception) { null }
            if (done != null && done.startsWith("$updated:")) return
        }
        throw NoClassDefFoundError("Failed resolution of: Lapp/mg4dash/R\$style; (crash test: $mode)")
    }

    @Volatile private var started = false
    @Volatile private var stage1Done = false
    @Volatile private var stage2Done = false
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val stage1Fallback = Runnable { runStage1("fallback") }
    private val stage2Run = Runnable { runStage2() }

    private val writesLog: Runnable = object : Runnable {
        override fun run() {
            app.mg4dash.system.DataFiles.writesSinceLast().takeIf { it.isNotEmpty() }?.let { Log.i("DataFiles", "writes in the last hour: $it") }
            mainHandler.postDelayed(this, 3_600_000L)
        }
    }

    private fun startAll() {
        if (started) return
        started = true
        appRef = java.lang.ref.WeakReference(this)
        app.mg4dash.system.StartTimes.mark("process to startAll")
        // ── Stage 0: minimal synchronous core before Home's first frame ──
        Log.diskErrorsOnly = !app.mg4dash.system.Prefs(this).logFull
        app.mg4dash.system.AppLanguage.applyToApp(this)
        // Decouple car/ from ui.Fullscreen via interface wiring once at startup.
        app.mg4dash.car.CarBridge.fullscreenRecovery = object : app.mg4dash.car.FullscreenRecovery {
            override val afterPageMs: Long get() = app.mg4dash.ui.Fullscreen.AFTER_PAGE_MS
            override fun afterClimateAction(why: String) = app.mg4dash.ui.Fullscreen.afterClimateAction(why)
            override fun afterSaicPage(why: String, delayMs: Long, precheckedBars: Boolean) =
                app.mg4dash.ui.Fullscreen.afterSaicPage(why, delayMs, precheckedBars)
            override fun redoWanted(legacy: Boolean, maintenance: Boolean, fullscreen: Boolean): Boolean =
                app.mg4dash.ui.Fullscreen.redoWanted(legacy, maintenance, fullscreen)
            override fun saicBarsShown(windowDumpLines: List<String>): Boolean =
                app.mg4dash.ui.Fullscreen.saicBarsShown(app.mg4dash.ui.Fullscreen.parseWindows(windowDumpLines))
        }
        installCrashGuard()
        // The car's own radio switched on again if an older MG4Dash had it off, in maintenance mode too
        Thread({ app.mg4dash.system.RadioBridge.stockRadioBack(this, "start") }, "stock-radio").start()
        // Any phone connection app disabled by the removed Cut Android Auto tile is restored once, in maintenance mode too
        Thread({ app.mg4dash.system.ConnectionToggle.restore(this) }, "connection-restore").start()
        registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) {
                val pkg = i.data?.schemeSpecificPart
                if (pkg == app.mg4dash.system.WebEngine.PKG) app.mg4dash.system.WebEngine.invalidateCache()
                if (!BuildConfig.MOCK && pkg != c.packageName)
                    Thread({ app.mg4dash.system.BootScreenGuard.apply(c, "$pkg ${i.action?.substringAfterLast('.')}") }, "boot-screen").start()
            }
        }, android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_PACKAGE_REMOVED); addAction(android.content.Intent.ACTION_PACKAGE_ADDED)
            addAction(android.content.Intent.ACTION_PACKAGE_CHANGED); addAction(android.content.Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })
        app.mg4dash.system.StartTimes.mark("log, language, crash guard, radio")
        if (!BuildConfig.MOCK && app.mg4dash.system.Maintenance.on(this)) { startMaintenance(); return }
        firstSettings(this)
        switchListener?.let { app.mg4dash.system.Profiles.offSwitch(it) }
        switchListener = { p: app.mg4dash.system.Profiles.Profile -> afterProfileSwitch(p) }.also { app.mg4dash.system.Profiles.onSwitch(it) }
        app.mg4dash.energy.TripLog.profile = { app.mg4dash.system.Profiles.current(this).id.takeIf { it != "p1" } }
        // Lifecycle callbacks and Wi-Fi-first routing must be registered before MainActivity.onStart() and MapCard tile fetches.
        app.mg4dash.ui.ShortcutsPanel.init(this)
        if (!BuildConfig.MOCK) app.mg4dash.system.CallScreenGuard.start(this)
        app.mg4dash.system.WifiFirst.start(this)
        app.mg4dash.car.VehicleState.tempOffset = app.mg4dash.system.Prefs(this).tempOffset
        app.mg4dash.system.DataFiles.migrate(this)
        app.mg4dash.system.MainWatch.start(this)
        app.mg4dash.system.HomeSwitcher.init(this)
        app.mg4dash.system.Rescue.start(this)
        CarBridge.start(this)
        app.mg4dash.car.CarProps.start(this)
        app.mg4dash.system.StartTimes.mark("stage 0 complete")
        if (BuildConfig.MOCK) {
            runStage1("mock")
            runStage2()
        } else {
            // Defer non-UI services until after Home's first frame (with a 450 ms fallback if another screen launched first).
            mainHandler.postDelayed(stage1Fallback, STAGE1_FALLBACK_MS)
        }
    }

    /** Stage 1: runs right after Home's first frame (essential media, energy, wheel keys, overlays). */
    private fun runStage1(why: String) {
        if (stage1Done) return
        stage1Done = true
        mainHandler.removeCallbacks(stage1Fallback)
        if (!BuildConfig.MOCK && app.mg4dash.system.Maintenance.on(this)) return
        app.mg4dash.system.HomeSwitcher.ensureHome(this, "start")
        app.mg4dash.system.FogOverlay.start(this)
        app.mg4dash.system.HvacPopupOverlay.start(this)
        app.mg4dash.system.HvacDrawerOverlay.start(this)
        app.mg4dash.ui.ShortcutsPanel.GlobalStrip.update(this)
        if (!BuildConfig.MOCK) app.mg4dash.system.BrightnessMemory.start(this)
        Thread {
            val word = try { android.provider.Settings.Global.getString(contentResolver, app.mg4dash.system.HomeSwitcher.KEY_HOME) } catch (_: Exception) { null }
            app.mg4dash.system.RescueLink.sync(this, word)
        }.start()
        app.mg4dash.energy.EnergyMonitor.start(this)
        app.mg4dash.climate.AcCycle.resume(this)
        app.mg4dash.energy.ConsumptionCurve.start(this)
        ConsumptionEstimator.start(this)
        app.mg4dash.energy.EnergyLogger.start(this)
        app.mg4dash.energy.ChargeLog.start(this)
        MediaHub.start(this)
        if (soundRequestedFromHome) {
            soundRequestedFromHome = false
            app.mg4dash.sound.SoundTrigger.onBootOrAppStart(this)
        }
        app.mg4dash.map.LocationRepo.start(this)
        app.mg4dash.map.NavRepo.start(this)
        if (!BuildConfig.MOCK) {
            app.mg4dash.system.StarKey.start(this)
            app.mg4dash.ui.PopupLeds.prepare(this)
            app.mg4dash.climate.ClimatePopup.start(this)
            app.mg4dash.ui.VolumeBar.start(this)
            app.mg4dash.ui.GlobalCallBanner.start(this)
            app.mg4dash.system.LauncherLink.start(this)
            app.mg4dash.climate.WheelCentre.start()
        }
        app.mg4dash.ui.Themes.publish(this)
        startThemeWatch()
        app.mg4dash.system.Rescue.aliveIfHidden(this)
        app.mg4dash.system.StartTimes.mark("stage 1 complete ($why)")
        if (!BuildConfig.MOCK) mainHandler.postDelayed(stage2Run, STAGE2_DELAY_MS)
    }

    /** Stage 2: deferred background work (network, weather, data usage, diagnostics, cleanup). */
    private fun runStage2() {
        if (stage2Done) return
        stage2Done = true
        if (!BuildConfig.MOCK && app.mg4dash.system.Maintenance.on(this)) return
        Log.collectDropBox(this)
        mainHandler.postDelayed({ app.mg4dash.system.StorageCleaner.runIfDue(this, "start") }, 120_000)
        app.mg4dash.system.StorageCleaner.watchCarLogs(this)
        app.mg4dash.system.SystemUiRace.start(this)
        app.mg4dash.climate.ClimateHold.publish(this)
        if (!BuildConfig.MOCK) app.mg4dash.brightness.SmartBrightness.start(this)
        if (!BuildConfig.MOCK && app.mg4dash.system.Prefs(this).adbAtStart) app.mg4dash.system.AdbSwitch.enable(this, "setting at start")
        if (!BuildConfig.MOCK) app.mg4dash.system.UsbPhoneKick.startAtBoot(this)
        app.mg4dash.system.SaicLog.start(this)
        Log.i("App", "start ${BuildConfig.VERSION_NAME} (${BuildConfig.FLAVOR})")
        Thread {
            Log.i("DataFiles", "sizes: ${app.mg4dash.system.DataFiles.sizes(this)}")
            app.mg4dash.system.DataFiles.emmcHealth()?.let { Log.i("DataFiles", "memory chip: $it") }
            app.mg4dash.system.DataFiles.ext4Writes()?.let { Log.i("DataFiles", "written since format: $it") }
        }.start()
        writesLog.run()
        Thread { Log.i("Bars", "over other apps: ${app.mg4dash.ui.Fullscreen.overlayApps(this)}") }.start()
        Thread {
            java.io.File(filesDir, "consumption_map.json").takeIf { it.exists() }?.let { it.delete(); Log.i("App", "old consumption map deleted") }
            java.io.File(applicationInfo.dataDir, "shared_prefs/accel_cal.xml").takeIf { it.exists() }?.delete()
        }.start()
        if (!BuildConfig.MOCK) {
            app.mg4dash.system.Profiles.applyAtStart(this)
            app.mg4dash.system.PhoneProfile.start(this)
            app.mg4dash.system.StartPage.start(this)
        }
        app.mg4dash.system.ProfileAtReady.start(this)
        app.mg4dash.phone.PhoneBookAuto.start(this)
        app.mg4dash.car.CarWindows.init(this)
        if (!BuildConfig.MOCK) app.mg4dash.car.WindowAutoClose.apply(this)
        mainHandler.postDelayed({ app.mg4dash.energy.BatteryCapacity.apply(this) }, 15_000)
        if (!BuildConfig.MOCK) {
            app.mg4dash.energy.V2lAuto.start(this)
            app.mg4dash.energy.PlugActions.start(this)
        }
        WeatherRepo.start(this)
        app.mg4dash.radio.bridge.BridgeInstall.clearLegacyIntegratedSetting(this)
        app.mg4dash.radio.RadioEngine.start(this)
        app.mg4dash.radio.bridge.BridgeInstall.check(this, "app_start") {
            app.mg4dash.radio.RadioEngine.syncBridgeState(this)
        }
        app.mg4dash.energy.AbrpUploader.start(this)
        app.mg4dash.system.DataUsage.start(this)
        app.mg4dash.system.DataUsage.publishWifiOnly(this)
        if (!BuildConfig.MOCK) mainHandler.postDelayed({
            if (!app.mg4dash.system.Maintenance.on(this))
                Thread({
                    if (!app.mg4dash.system.Maintenance.on(this))
                        app.mg4dash.system.HomeSwitcher.ensureHome(this, "start, 5 s later")
                }, "home-check").apply { isDaemon = true }.start()
        }, 5_000L)
        app.mg4dash.system.StartTimes.mark("stage 2 complete")
    }

    /**
     * After a profile switch: the theme published again for MG4Radio, the profile's brightness put back, the shortcuts
     * strip and the fog overlay as the profile wants them, and a short message; the open screens rebuild by themselves
     * (the theme's signature includes the profile).
     */
    private fun afterProfileSwitch(p: app.mg4dash.system.Profiles.Profile) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            app.mg4dash.ui.Themes.publish(this)
            // The profile's startup picture named for the next boot (images-fond)
            Thread { app.mg4dash.system.Backgrounds.tidy(this) }.start()
            if (!BuildConfig.MOCK) app.mg4dash.system.BrightnessMemory.restore(this, "profile ${p.name}")
            app.mg4dash.ui.ShortcutsPanel.GlobalStrip.update(this)
            // The profile's own curve (and its mode)
            if (!BuildConfig.MOCK && app.mg4dash.brightness.SmartBrightness.enabled(this)) app.mg4dash.brightness.SmartBrightness.refresh(this)
            app.mg4dash.ui.Toasts.show(this, getString(R.string.pf_switched, p.name))
        }
    }

    private fun startThemeWatch() {
        // Auto theme for Radio Dash: the home screen only republishes the theme while displayed; when
        // the radio was in front, lights coming on were therefore never passed on.
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        // The bar's width and side too (Radio Dash #2): the side may only be known once the car answers
        var lastSig = app.mg4dash.ui.Themes.signature(this) to app.mg4dash.ui.Themes.published(this)
        h.postDelayed(object : Runnable {
            override fun run() {
                val sig = app.mg4dash.ui.Themes.signature(this@LauncherApp) to app.mg4dash.ui.Themes.published(this@LauncherApp)
                if (sig != lastSig) { lastSig = sig; app.mg4dash.ui.Themes.publish(this@LauncherApp) }
                h.postDelayed(this, 5_000)
            }
        }, 5_000)
    }

    /** Car language changed: the weather (labels, place, hours) is recomputed in the new language. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // A language chosen in MG4Dash (29/11) stays
        // and so does MG4Dash's own text size, the car's font size setting changed (#170)
        if (started && (app.mg4dash.system.AppLanguage.chosen(this).isNotEmpty() || newConfig.fontScale != 1f)) app.mg4dash.system.AppLanguage.applyToApp(this)
        WeatherRepo.refreshNow(this)
    }

    /**
     * Safeguard: 3 crashes in under 3 minutes → the SAIC launcher becomes the home screen again,
     * so the car's screen never stays unusable.
     */
    private fun installCrashGuard() {
        // Once per process, on the latest app (see tellRescueWhenCodeDoesNotLoad)
        guardApp = this
        if (guardInstalled) return
        guardInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val app = guardApp ?: throw IllegalStateException("no app")
                val sp = app.getSharedPreferences("crash_guard", MODE_PRIVATE)
                val now = System.currentTimeMillis()
                val recent = (sp.getString("times", "") ?: "")
                    .split(',').mapNotNull { it.toLongOrNull() }
                    .filter { now - it < CRASH_WINDOW_MS } + now
                sp.edit().putString("times", recent.joinToString(",")).commit()
                Log.e("Crash", "crash #${recent.size} in the window", error)
                val prefs = Prefs(app)
                if (fallsBack(recent.size, prefs.valetMode, prefs.valetAuto)) {
                    sp.edit().putString("times", "").putBoolean("fell_back", true).commit()
                    fallBack(app)
                }
            } catch (_: Throwable) {
                // Never hide the original crash.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        /**
         * The crash guard's way out: SAIC home, then the radio changes it asked and the stars given back done before the
         * process dies of its crash (#193 review: 5 s at most).
         */
        internal fun fallBack(app: android.content.Context) {
            HomeSwitcher.switchToStock(app, auto = true)
            HomeSwitcher.awaitRadios(5_000)
            WheelNative.awaitWrites(1_500)
        }

        /**
         * All a start in maintenance mode runs (06/12: MG4Dash acts on nothing and records nothing there): the way
         * out (SAIC home known, the three-finger gesture), the rescue app, and what takes back MG4Dash's own changes.
         */
        internal val MAINTENANCE_START = listOf("home", "fog overlay off", "gesture", "rescue", "radio dash off",
            "popup overlay off", "bars released", "saic log on", "log quiet")

        /**
         * The crash guard falls back to SAIC home after [CRASH_LIMIT] crashes, except in the driver's own maintenance
         * mode (SAIC home already, and the guard's own "auto" maintenance would end it at the next start; 06/12 review).
         */
        internal fun fallsBack(crashes: Int, maintenance: Boolean, auto: Boolean): Boolean =
            crashes >= CRASH_LIMIT && !(maintenance && !auto)

        // The process-wide handlers and listener: installed once, pointing at the latest app
        @Volatile private var rescueBase: android.content.Context? = null
        @Volatile private var rescueInstalled = false
        @Volatile private var guardApp: LauncherApp? = null
        @Volatile private var guardInstalled = false
        @Volatile private var switchListener: ((app.mg4dash.system.Profiles.Profile) -> Unit)? = null
        @Volatile private var appRef: java.lang.ref.WeakReference<LauncherApp>? = null
        @Volatile private var soundRequestedFromHome = false
        private const val STAGE1_FALLBACK_MS = 450L
        private const val STAGE2_DELAY_MS = 1_200L

        /** Called synchronously from MainActivity.onCreate(null) so an early recreate() cannot drop the boot sound request. */
        fun requestBootSound() { soundRequestedFromHome = true }

        /** Called after Home's first frame so Stage 1 services start immediately without blocking boot. */
        fun onHomeFirstFrame() {
            val a = appRef?.get() ?: return
            a.mainHandler.removeCallbacks(a.stage1Fallback)
            a.mainHandler.post {
                if (!a.stage1Done) {
                    a.runStage1("first frame")
                } else if (soundRequestedFromHome) {
                    soundRequestedFromHome = false
                    app.mg4dash.sound.SoundTrigger.onBootOrAppStart(a)
                }
            }
        }

        /**
         * The start's first steps on the settings, in this order: a new install is told by its empty settings file, so its
         * defaults come before anything that writes in it (the battery's "taken over" mark hid every new install).
         */
        internal fun firstSettings(c: android.content.Context, car: Boolean = !BuildConfig.MOCK) {
            // First install: Full layout, full screen and the wide vertical bar on the left by default (wide since 29/11).
            // Existing installs keep their settings (the preferences file is not empty).
            if (car && firstInstallDefaults(app.mg4dash.system.Prefs(c).raw))
                Log.i("App", "first install: Full layout, full screen, wide vertical bar")
            // A profile switch cut by the car switching off: finished before anything reads the settings
            app.mg4dash.system.Profiles.resume(c)
            app.mg4dash.system.StartTimes.mark("profiles resumed")
            // The battery shared with MG4Link: the older hand choice taken over once, then the key followed (10/12)
            if (car) try { app.mg4dash.system.BatteryStore.start(c) } catch (e: Throwable) { Log.e("App", "battery store", e) }
            // True SOC (17/12): the bands learnt read back, the table and the key shared with MG4Link brought up to date
            try { app.mg4dash.system.TrueSocStore.start(c) } catch (e: Throwable) { Log.e("App", "true soc", e) }
        }

        /**
         * The first install's defaults, written once ([defaults_v1] marks it done) and only on an empty preferences file:
         * an existing install keeps its settings, a restore made later wins. True when they were written.
         */
        internal fun firstInstallDefaults(sp: android.content.SharedPreferences): Boolean {
            if (sp.contains("defaults_v1")) return false
            val fresh = sp.all.isEmpty()
            sp.edit().apply {
                if (fresh) putInt("home_style", 0).putBoolean("fullscreen", true).putBoolean("vertical_dock", true).putBoolean("wide_bar", true)
                    .putBoolean("settings_advanced", false).putBoolean("radar_on", false)   // absent: an older version's settings
                    .putBoolean("tutorial_pending", true)   // gesture tutorial on the first home screen
                    .putBoolean(app.mg4dash.ui.HomeChooser.PENDING, true)   // the choice of the home, before it
                putBoolean("defaults_v1", true)
            }.commit()
            return fresh
        }

        private const val CRASH_LIMIT = 3
        private const val CRASH_WINDOW_MS = 3 * 60 * 1000L
    }
}

/** Access to translated texts from code without a Context (vehicle states, weather…). */
object Tr {
    lateinit var app: Application
    fun s(id: Int, vararg args: Any): String = app.getString(id, *args)
}
