package app.mg4dash.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Handler
import android.os.Looper
import app.mg4dash.BuildConfig
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private val HVAC_DRAWER_IDS = listOf("container", "av_hvac", "iv_pick_up")

/**
 * Legacy _P firmwares' SystemUI HVAC drawer (`layout_hvac_page.xml`) hidden by a resource overlay so it never flashes
 * on screen when key 288 or AC power-on triggers it (#264).
 *
 * Mirrors [CallOverlay]: an overlay is enabled ONLY on the exact SystemUI version whose 3 view IDs match
 * ([Variant], same table as overlay/hvacdrawer/gen.py, verified by HvacDrawerOverlayTest). `SaicHvacPage.close()`
 * remains active as a safety net (e.g. before the first SystemUI restart or when the version is unknown).
 */
object HvacDrawerOverlay {
    private const val TAG = "HvacDrawer"
    const val SYSTEMUI = "com.android.systemui"
    const val LAYOUT = "layout_hvac_page"
    internal const val BUNDLED_VERSION = 1L
    private const val REFUSED = "hvac_drawer_refused"
    private const val RETRIES = 6
    private const val WATCH_S = 60

    data class Known(val name: String, val numbers: List<Int>)

    enum class Variant(
        val pkg: String,
        val asset: String,
        val hvacClass: String,
        val ids: List<String>,
        val known: List<Known>,
    ) {
        SWI68R46(
            "app.mg4dash.overlay.hvacdrawer.swi68r46", "overlay_hvacdrawer_swi68r46.apk",
            "com.saicmotor.hmi.hvac.view.HvacView",
            HVAC_DRAWER_IDS,
            listOf(Known("SystemUI.45091", listOf(0x7f070078, 0x7f070047, 0x7f0700b5))),
        ),
        SWI68(
            "app.mg4dash.overlay.hvacdrawer.swi68", "overlay_hvacdrawer_swi68.apk",
            "com.saicmotor.hmi.hvac.view.HvacView",
            HVAC_DRAWER_IDS,
            listOf(
                "SystemUI.4C131",
                "1.0.0_EH32_SOP_2407251339",
                "1.0.0_EH32_SOP_2502201113",
                "1.0.0_EH32_SOP_TUR_20241128_2501131435",
            ).map { Known(it, listOf(0x7f08007a, 0x7f080047, 0x7f0800b9)) },
        ),
        SWI165(
            "app.mg4dash.overlay.hvacdrawer.swi165", "overlay_hvacdrawer_swi165.apk",
            "com.saicmotor.hmi.hvac.view.HvacView",
            HVAC_DRAWER_IDS,
            listOf(Known("SystemUI.48101", listOf(0x7f08007a, 0x7f080047, 0x7f0800b8))),
        ),
        SWI133R22(
            "app.mg4dash.overlay.hvacdrawer.swi133r22", "overlay_hvacdrawer_swi133r22.apk",
            "com.saicmotor.hmi.weiget.HvacView",
            HVAC_DRAWER_IDS,
            listOf(Known("0.9.0", listOf(0x7f0a00a2, 0x7f0a0059, 0x7f0a0117))),
        ),
        SWI133(
            "app.mg4dash.overlay.hvacdrawer.swi133", "overlay_hvacdrawer_swi133.apk",
            "com.saicmotor.hmi.weiget.HvacView",
            HVAC_DRAWER_IDS,
            listOf(
                "1.0.0", // SWI133 R30 (#264)
                "1.0.0_EH32_MCE24_SOP_20240227_2406281056",
                "1.0.0_EH32_MCE24_SOP_20240227_2502201117",
            ).map { Known(it, listOf(0x7f0a00a2, 0x7f0a0059, 0x7f0a0118)) },
        ),
        ;
    }

    val PKGS = Variant.values().map { it.pkg }

    internal fun match(name: String?, id: (String, String) -> Int): Variant? =
        if (name == null || id("layout", LAYOUT) == 0) null
        else Variant.values().firstOrNull { v -> Known(name, v.ids.map { id("id", it) }) in v.known }

    private class Read(val name: String?, val variant: Variant?, val idsHex: String)
    @Volatile private var read: Read? = null
    @Volatile internal var active = false
        private set
    @Volatile internal var leaving = false
    @Volatile internal var retryMs = 10_000L
    private val watching = AtomicInteger(0)
    private val retryLock = Any()
    private var retryCount = 0
    internal fun retryCountForTest(): Int = synchronized(retryLock) { retryCount }
    private var retryGen = 0
    private var retryScheduled = false
    private var retryTask: Runnable? = null
    private val opLock = Any()

    @Volatile internal var familyForTest: Firmware.Family? = null
    @Volatile internal var idsForTest: ((String, String) -> Int)? = null
    @Volatile internal var versionNameForTest: String? = null
    @Volatile internal var homeForTest: ((Context) -> Boolean?)? = null

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "hvac-drawer-overlay").apply { isDaemon = true } }
    private val main by lazy { Handler(Looper.getMainLooper()) }

    private fun family(): Firmware.Family = familyForTest ?: Firmware.family
    internal fun homeState(current: ComponentName?, ourPkg: String, stockDisabled: Boolean): Boolean? = when {
        current == null -> null
        current.packageName == ourPkg -> true
        stockDisabled && HomeSwitcher.choiceLost(current) -> null
        else -> false
    }

    private fun homeNow(c: Context): Boolean? {
        homeForTest?.let { return it(c) }
        return try {
            val cur = HomeSwitcher.currentHome(c)
            if (cur?.packageName == c.packageName) return true
            if (cur == null) return null
            if (!HomeSwitcher.choiceLost(cur)) return false
            val stockDisabled = HomeSwitcher.stockEnabledOrNull(c)?.not() ?: return null
            homeState(cur, c.packageName, stockDisabled)
        } catch (_: Exception) { null }
    }

    private fun read(c: Context): Read? {
        read?.let { return it }
        return try {
            val id = idsForTest ?: c.packageManager.getResourcesForApplication(SYSTEMUI).let { r ->
                { type: String, name: String -> r.getIdentifier(name, type, SYSTEMUI) }
            }
            val name = versionNameForTest ?: c.packageManager.getPackageInfo(SYSTEMUI, 0).versionName
            val variant = match(name, id)
            val hex = if (id("layout", LAYOUT) == 0) "no $LAYOUT"
                else HVAC_DRAWER_IDS.joinToString(" ") { "0x${Integer.toHexString(id("id", it))}" }
            Read(name, variant, hex).also {
                read = it
                Log.i(TAG, "SystemUI HVAC drawer: $name, $hex -> ${variant ?: "left to the car"}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "SystemUI unreadable for now: ${e.message}")
            null
        }
    }

    internal fun readable(c: Context): Boolean = read(c) != null
    fun variant(c: Context): Variant? = read(c)?.variant

    private fun refused(c: Context): String? = Prefs(c).raw.getString(REFUSED, null)

    /** Disables every HVAC drawer overlay after a crash loop and persists the refusal synchronously. */
    fun refuse(c: Context) {
        val v = variant(c) ?: return
        Prefs(c).raw.edit().putString(REFUSED, read(c)?.name ?: v.pkg).commit()
        watching.incrementAndGet()
        Log.w(TAG, "${v.pkg} refused after SystemUI crash loop: car's HVAC drawer kept")
        applyAsync(c, "refused after crash loop")
    }

    /** True when the overlay should be on; null when SystemUI or home state is temporarily unreadable. */
    internal fun wanted(c: Context): Boolean? {
        if (family() == Firmware.Family.A9) return false
        if (leaving || Maintenance.on(c) || !Prefs(c).hideSaicClimate) return false
        val r = read(c) ?: return null
        if (r.variant == null) return false
        if (refused(c) == r.name) return false
        return homeNow(c)
    }

    private fun cancelRetry() {
        synchronized(retryLock) {
            retryGen++
            retryCount = 0
            retryScheduled = false
            retryTask?.let { main.removeCallbacks(it) }
            retryTask = null
        }
    }

    fun start(c: Context) {
        if (BuildConfig.MOCK) return
        val app = c.applicationContext
        worker.execute {
            try { startNow(app, "start") } catch (e: Exception) { Log.w(TAG, "start: ${e.message}") }
        }
    }

    fun applyAsync(c: Context, why: String = "setting changed") {
        if (BuildConfig.MOCK) return
        val app = c.applicationContext
        worker.execute {
            try { startNow(app, why) } catch (e: Exception) { Log.w(TAG, "apply: ${e.message}") }
        }
    }

    /** Marks the overlay as leaving (or restores it when [undone] is true) asynchronously. */
    fun giveBack(c: Context, undone: Boolean = false) {
        if (BuildConfig.MOCK) return
        leaving = !undone
        if (leaving) {
            watching.incrementAndGet()
            cancelRetry()
        }
        applyAsync(c, if (undone) "uninstall undone" else "giving back to the car")
    }

    /** Synchronously marks leaving and disables any enabled HVAC drawer overlay (called on uninstall thread). */
    fun giveBackNow(c: Context) {
        leaving = true
        watching.incrementAndGet()
        cancelRetry()
        now(c.applicationContext, false, "uninstalling")
    }

    private fun scheduleRetry(c: Context, why: String, startGen: Int) {
        val app = c.applicationContext
        val attempt = synchronized(retryLock) {
            when {
                leaving || startGen != retryGen -> 0
                retryScheduled -> 0
                retryCount >= RETRIES -> {
                    retryCount = 0
                    -1
                }
                else -> {
                    val gen = retryGen
                    val task = Runnable {
                        val active = synchronized(retryLock) {
                            if (gen != retryGen) return@synchronized false
                            retryScheduled = false
                            retryTask = null
                            true
                        }
                        if (!active) return@Runnable
                        worker.execute {
                            if (synchronized(retryLock) { gen != retryGen }) return@execute
                            try { startNow(app, why) } catch (e: Exception) { Log.w(TAG, "retry: ${e.message}") }
                        }
                    }
                    retryScheduled = true
                    retryTask = task
                    retryCount++
                    main.postDelayed(task, retryMs)
                    retryCount
                }
            }
        }
        when {
            attempt < 0 -> Log.w(TAG, "SystemUI/home unreadable: overlay left as it is")
            attempt > 0 -> Log.i(TAG, "SystemUI/home unreadable for now ($why): retry $attempt/$RETRIES in ${retryMs / 1000} s")
        }
    }

    internal fun startNow(c: Context, why: String) {
        val startGen = synchronized(retryLock) { retryGen }
        val w = wanted(c)
        if (w == null) {
            scheduleRetry(c, why, startGen)
            return
        }
        if (applyInternal(c, w, why)) cancelRetry()
        else scheduleRetry(c, why, startGen)
    }

    internal fun now(c: Context, on: Boolean, why: String) { applyInternal(c, on, why) }

    /** Returns false only when [on] is true and [wanted] transiently became null (caller may schedule retry). */
    private fun applyInternal(c: Context, on: Boolean, why: String): Boolean = synchronized(opLock) {
        val w = if (on) wanted(c) else false
        if (w == null) {
            Log.i(TAG, "SystemUI/home unreadable during apply ($why): overlay left as it is")
            return@synchronized false
        }
        val v = if (w) variant(c) else null
        val om = Overlays.manager() ?: return@synchronized true
        try {
            for (p in PKGS) if (p != v?.pkg && Overlays.enabled(om, p) == true) {
                Overlays.setEnabled(om, p, false)
                active = false
                watching.incrementAndGet()
                Log.i(TAG, "$p disabled ($why)")
            }
            if (v == null) {
                active = false
                watching.incrementAndGet()
                return@synchronized true
            }
            val midW = wanted(c)
            if (midW != true) {
                if (midW == false) {
                    if (Overlays.enabled(om, v.pkg) == true) {
                        Overlays.setEnabled(om, v.pkg, false)
                        Log.i(TAG, "${v.pkg} disabled ($why, no longer wanted)")
                    }
                    active = false
                    watching.incrementAndGet()
                }
                return@synchronized midW != null
            }
            if (!Overlays.ensureInstalled(c, v.pkg, v.asset, BUNDLED_VERSION, Result::class.java, TAG)) return@synchronized true
            val alreadyOn = Overlays.enabled(om, v.pkg) == true
            if (alreadyOn) {
                active = true
                if (!BuildConfig.MOCK) watchSystemUi(c)
                return@synchronized true
            }
            val finalW = wanted(c)
            if (finalW != true) {
                if (finalW == false) active = false
                return@synchronized finalW != null
            }
            Overlays.setEnabled(om, v.pkg, true)
            val ok = Overlays.enabled(om, v.pkg) == true
            active = ok
            Log.i(TAG, if (ok) "${v.pkg} enabled ($why)" else "${v.pkg} not enabled by the system ($why)")
            if (ok && !BuildConfig.MOCK) watchSystemUi(c)
        } catch (e: Exception) {
            Log.w(TAG, "apply: ${(e.cause ?: e).message}")
        }
        true
    }

    private fun watchSystemUi(c: Context) {
        val mine = watching.incrementAndGet()
        val app = c.applicationContext
        Thread({
            val starts = VolumeOverlay.Starts()
            for (i in 0 until WATCH_S) {
                if (mine != watching.get()) return@Thread
                if (starts.goesDown(SystemUiRace.sysuiPid(), SystemUiRace.asked)) {
                    if (!watching.compareAndSet(mine, mine + 1)) return@Thread
                    refuse(app)
                    return@Thread
                }
                try { Thread.sleep(1_000L) } catch (_: InterruptedException) { return@Thread }
            }
        }, "hvac-drawer-watch").apply { isDaemon = true }.start()
    }

    /** Compact diagnostics line for Compat.kt (fits cleanly in the QR report). */
    fun report(c: Context): String {
        if (family() == Firmware.Family.A9) return "A9 (unused)"
        val r = read(c) ?: return "unreadable"
        val v = r.variant
        val om = Overlays.manager()
        val enabled = v != null && om != null && Overlays.enabled(om, v.pkg) == true
        return if (v != null) "${r.name} -> ${v.name}${if (enabled) " (on)" else " (off)"}${if (refused(c) == r.name) " [refused]" else ""}"
        else "${r.name} (${r.idsHex}) -> car's drawer kept"
    }

    internal fun drainWorkerForTest() {
        val latch = CountDownLatch(1)
        worker.execute { latch.countDown() }
        latch.await(2, TimeUnit.SECONDS)
    }

    internal fun resetForTests() {
        drainWorkerForTest()
        cancelRetry()
        read = null
        active = false
        leaving = false
        watching.incrementAndGet()
        retryMs = 10_000L
        familyForTest = null
        idsForTest = null
        versionNameForTest = null
        homeForTest = null
    }

    class Result : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
            Log.i(TAG, "overlay install result: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            if (status == PackageInstaller.STATUS_SUCCESS) applyAsync(context, "installed")
        }
    }
}
