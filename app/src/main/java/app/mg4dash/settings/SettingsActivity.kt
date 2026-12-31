package app.mg4dash.settings

import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.system.DataUsage
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Fullscreen
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Soft
import app.mg4dash.ui.windowTextSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Launcher settings, opened by a 3 s long press on the time.
 * Contains Valet / Service mode: the SAIC launcher becomes the default home again.
 */
class SettingsActivity : AppCompatActivity() {
    /** MG4Dash's language and its own text size, whatever the car's font size (#170); never enlarged by Grand affichage. */
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(app.mg4dash.system.AppLanguage.wrap(newBase))
    /** Closed at once in maintenance mode (its onCreate went no further). */
    private var closedForMaintenance = false
    private val edgeSwipe by lazy { app.mg4dash.ui.EdgeSwipe(this) }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean =
        edgeSwipe.onTouch(ev, window.decorView.width) { super.dispatchTouchEvent(it) } || super.dispatchTouchEvent(ev)

    internal lateinit var prefs: Prefs
    private lateinit var homeState: TextView

    // Only the settings page uses larger type. Dialogs are still built from this activity.
    internal val pageContext: Context by lazy { app.mg4dash.ui.Themes.themed(this, big = false, fontScale = 1.3f) }

    private val homeReplacement by lazy {
        HomeReplacementController(
            activity = this,
            homeStateView = { if (::homeState.isInitialized) homeState else null },
            builtSimple = { builtSimple },
        )
    }

    /** One tab: its button, its page in two columns, and what it shows in Advanced only. */
    internal class Tab(val chip: TextView, val page: View, val body: LinearLayout, val left: LinearLayout, val right: LinearLayout) {
        var built = false
        /** Views shown in Advanced only, with the number of settings they hold. */
        val advanced = mutableListOf<Pair<View, Int>>()
        /** Shown in Advanced only: the last row added to [group]. */
        fun advancedLast(group: LinearLayout) { advanced += group.getChildAt(group.childCount - 1) to 1 }
    }
    private val tabs = mutableListOf<Tab>()
    private var shownTab = 0
    private lateinit var hiddenCount: TextView
    internal var activeDataDialog: AlertDialog? = null
    private var activeRadarPopup: app.mg4dash.ui.OptionsPopup? = null
    private var pendingOpen: String? = null
    private var recreateQueued = false
    private val pendingOpenRetry = Runnable { consumePendingOpen() }

    /** The summaries of the rows that open a window, written again once a window closed. */
    private val summaries = mutableListOf<() -> Unit>()
    internal fun addSummary(block: () -> Unit) { summaries += block }
    internal fun refreshSummaries() = summaries.forEach { it() }

    private fun ensureBuilt(i: Int) {
        if (i !in tabs.indices || tabs[i].built) return
        val tab = tabs[i]
        when (i) {
            TAB_HOME -> homeTab(tab)
            TAB_LOOK -> lookTab(tab)
            TAB_CAR -> carTab(tab)
            TAB_SYSTEM -> systemTab(tab)
        }
        tab.built = true
        applyAdvanced(tab)
        app.mg4dash.ui.FadeOutline.applyToSubtree(tab.page)
        if (i == shownTab) showHiddenCount()
    }

    private fun buildNextTab() {
        if (isFinishing || isDestroyed || app.mg4dash.ui.Themes.changing || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        val next = tabs.indexOfFirst { !it.built }
        if (next < 0) return
        ensureBuilt(next)
        if (tabs.any { !it.built }) window.decorView.post { buildNextTab() }
    }

    /** How many settings tab [i] hides now: the banner's counter. */
    internal fun hiddenIn(i: Int): Int {
        ensureBuilt(i)
        return if (prefs.settingsAdvanced) 0 else tabs[i].advanced.sumOf { it.second }
    }

    private fun showTab(i: Int) {
        ensureBuilt(i)
        shownTab = i
        tabs.forEachIndexed { k, t ->
            val vis = if (k == i) View.VISIBLE else View.GONE
            if (t.page.visibility != vis) t.page.visibility = vis
            val sel = k == i
            if (t.chip.isSelected != sel) t.chip.isSelected = sel
            val face = if (k == i) app.mg4dash.ui.Fonts.medium else app.mg4dash.ui.Fonts.regular
            if (t.chip.typeface != face) t.chip.typeface = face
        }
        if (prefs.raw.getInt("settings_tab", -1) != i) prefs.raw.edit().putInt("settings_tab", i).apply()
        showHiddenCount()
    }

    private fun showHiddenCount() {
        val n = hiddenIn(shownTab)
        hiddenCount.text = if (n == 0) "" else getString(R.string.st_hidden_here, n)
    }

    private fun applyAdvanced(t: Tab) {
        val all = prefs.settingsAdvanced
        t.advanced.forEach { (v, _) -> v.visibility = if (all) View.VISIBLE else View.GONE }
        t.advanced.mapNotNull { it.first.parent as? LinearLayout }.distinct().forEach { Rows.tidyDividers(it) }
    }

    private fun applyAdvanced() {
        for (t in tabs) if (t.built) applyAdvanced(t)
        showHiddenCount()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (app.mg4dash.system.Maintenance.closeIfOn(this)) { closedForMaintenance = true; return }
        prefs = Prefs(this)
        builtSimple = prefs.homeStyle == 1
        app.mg4dash.ui.Themes.apply(this)
        themeSig = app.mg4dash.ui.Themes.signature(this)
        builtVertical = app.mg4dash.ui.Dock.vertical(this)
        builtRight = builtVertical && app.mg4dash.ui.Dock.rightSide(this)
        builtLocale = app.mg4dash.system.AppLanguage.chosen(this)
        builtShortcuts = prefs.shortcutsMenu
        builtDockAa = prefs.dockAaTarget
        builtDockSlot = prefs.dockSlot
        builtDockLongPress = prefs.dockLongPress
        builtConnections = prefs.connectionIcons
        val bd = app.mg4dash.ui.Dock.sized(this).resources.displayMetrics.density
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((16 * bd).toInt(), (12 * bd).toInt(), (16 * bd).toInt(), (12 * bd).toInt()) }
        val vertical = app.mg4dash.ui.Dock.vertical(this)
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(84) }
        top.addView(
            TextView(pageContext).apply {
                text = getString(R.string.st_settings)
                setTextColor(color(R.color.text_value))
                maxLines = 1
                windowTextSize(Rows.WINDOW_TITLE_SP)
                typeface = app.mg4dash.ui.Fonts.medium
            },
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = if (vertical) dp(12) else dp(app.mg4dash.ui.Kit.fogSafeDp(this@SettingsActivity) - 8); rightMargin = dp(28) },
        )
        val tabBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(tabBar, LinearLayout.LayoutParams(-2, -2))
        hiddenCount = TextView(pageContext).apply { setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, NOTE_SP); gravity = Gravity.END; maxLines = 2 }
        top.addView(hiddenCount, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(16) })
        val advancedSwitch = app.mg4dash.ui.SwitchView(this).apply { on = prefs.settingsAdvanced }
        top.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(TAB_HEIGHT_DP); tag = TAG_ADVANCED
                setPadding(dp(12), 0, dp(12), 0)
                addView(TextView(pageContext).apply { text = getString(R.string.st_advanced); setTextColor(color(R.color.text_value)); windowTextSize(Rows.TITLE_SP); maxLines = 1 }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(14) })
                addView(advancedSwitch)
                Rows.touchable(this)
                setOnClickListener { prefs.settingsAdvanced = !prefs.settingsAdvanced; advancedSwitch.on = prefs.settingsAdvanced; applyAdvanced() }
            },
            LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(12) },
        )
        top.addView(ProfileWindow.button(this, pageContext) { recreate() }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(16) })
        top.addView(Rows.closeButton(this, Soft.idleOnPage(this)) { onBackPressed() })
        root.addView(top, LinearLayout.LayoutParams(-1, -2))
        root.addView(Rows.divider(this), LinearLayout.LayoutParams(-1, maxOf(1, dp(1))).apply { bottomMargin = dp(12) })
        val pages = android.widget.FrameLayout(this)
        root.addView(pages, LinearLayout.LayoutParams(-1, 0, 1f))
        fun tab(label: Int): Tab {
            val i = tabs.size
            val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            cols.addView(l, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
            cols.addView(r, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
            val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(cols, LinearLayout.LayoutParams(-1, -2)) }
            val sv = ScrollView(this).apply {
                isVerticalScrollBarEnabled = true; isVerticalFadingEdgeEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
                addView(body); setPadding(0, 0, 0, dp(24)); clipToPadding = false
            }
            pages.addView(sv, android.widget.FrameLayout.LayoutParams(-1, -1))
            val chip = tabButton(getString(label)).apply { setOnClickListener { showTab(i) } }
            tabBar.addView(chip, LinearLayout.LayoutParams(-2, dp(TAB_HEIGHT_DP)).apply { if (i > 0) leftMargin = dp(12) })
            return Tab(chip, sv, body, l, r).also { tabs += it }
        }
        tab(R.string.st_tab_home); tab(R.string.st_tab_look)
        tab(R.string.st_tab_car); tab(R.string.st_tab_system)
        val dock = LinearLayout(this)
        root.addView(dock, LinearLayout.LayoutParams(-1, dp(84)).apply { topMargin = dp(12) })
        app.mg4dash.ui.Dock.mount(this, root, dock, app.mg4dash.ui.Dock.Page.SETTINGS)
        setContentView(root)
        app.mg4dash.ui.FadeOutline.applyTo(root)

        val appCtx = applicationContext
        lifecycleScope.launch(Dispatchers.IO) { app.mg4dash.energy.BatteryCapacity.apply(appCtx) }
        migrateTab()
        val initialTab = if (savedInstanceState == null) {
            when (intent.getStringExtra(EXTRA_OPEN)) {
                OPEN_DATA -> TAB_SYSTEM
                OPEN_RADAR -> TAB_CAR
                else -> intent.getIntExtra(EXTRA_TAB, -1).takeIf { it in tabs.indices }
                    ?: prefs.raw.getInt("settings_tab", 0).coerceIn(0, tabs.size - 1)
            }
        } else prefs.raw.getInt("settings_tab", 0).coerceIn(0, tabs.size - 1)
        showTab(initialTab)
        if (savedInstanceState == null) open(intent)
        else pendingOpen = savedInstanceState.getString("pending_open")
        app.mg4dash.ui.GaugePopup.attach(this)
        window.decorView.post { buildNextTab() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pending_open", pendingOpen)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent); setIntent(intent)
        if (!closedForMaintenance) open(intent)
    }

    private fun open(i: android.content.Intent) {
        val what = i.getStringExtra(EXTRA_OPEN)
        pendingOpen = what
        when (what) {
            OPEN_DATA -> showTab(TAB_SYSTEM)
            OPEN_RADAR -> showTab(TAB_CAR)
            else -> i.getIntExtra(EXTRA_TAB, -1).takeIf { it in tabs.indices }?.let { showTab(it) }
        }
        if (pendingOpen != null && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) && !isFinishing && !isDestroyed) {
            themeHandler.removeCallbacks(pendingOpenRetry)
            themeHandler.post(pendingOpenRetry)
        }
    }

    private fun needsRecreate(): Boolean {
        val vertical = app.mg4dash.ui.Dock.vertical(this)
        val right = vertical && app.mg4dash.ui.Dock.rightSide(this)
        return app.mg4dash.ui.Themes.signature(this) != themeSig || (prefs.homeStyle == 1) != builtSimple ||
            vertical != builtVertical || right != builtRight ||
            app.mg4dash.system.AppLanguage.chosen(this) != builtLocale ||
            prefs.shortcutsMenu != builtShortcuts || prefs.dockAaTarget != builtDockAa ||
            prefs.dockSlot != builtDockSlot || prefs.dockLongPress != builtDockLongPress ||
            prefs.connectionIcons != builtConnections
    }

    private fun consumePendingOpen() {
        themeHandler.removeCallbacks(pendingOpenRetry)
        if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        if (recreateQueued) return
        if (needsRecreate()) {
            if (app.mg4dash.ui.Themes.changing) {
                if (pendingOpen != null) themeHandler.postDelayed(pendingOpenRetry, 120L)
            } else {
                recreateQueued = true
                app.mg4dash.ui.Themes.recreateSmooth(this)
            }
            return
        }
        if (app.mg4dash.ui.Themes.changing) {
            if (pendingOpen != null) themeHandler.postDelayed(pendingOpenRetry, 120L)
            return
        }
        val what = pendingOpen ?: return
        pendingOpen = null
        when (what) {
            OPEN_DATA -> dataWindow()
            OPEN_RADAR -> showRadarPopup()
        }
    }

    internal fun showRadarPopup() {
        activeRadarPopup?.dismiss()
        var popup: app.mg4dash.ui.OptionsPopup? = null
        popup = app.mg4dash.radar.RadarPage.show(this) {
            if (activeRadarPopup === popup) activeRadarPopup = null
            if (!isFinishing && !isDestroyed) refreshSummaries()
        }
        activeRadarPopup = popup
    }

    private fun migrateTab() {
        fun step(key: String, to: (Int) -> Int) {
            if (prefs.raw.contains(key)) return
            prefs.raw.edit().putBoolean(key, true).putInt("settings_tab", to(prefs.raw.getInt("settings_tab", 0))).apply()
        }
        step("settings_tabs_v2") { if (it >= 4) it + 1 else it }
        step("settings_tabs_v3") { if (it > 3) it - 1 else if (it == 3) 0 else it }
        step("settings_tabs_v4") { if (it == 2) 3 else it }
        step("settings_tabs_v5") { if (it > 2) it - 1 else if (it == 2) 0 else it }
        step("settings_tabs_v6") { when (it) { 2, 3 -> TAB_SYSTEM; 4 -> TAB_CAR; else -> it } }
    }

    // ════ System: language & data, original home, updates, backup, diagnostics ════
    private fun systemTab(tab: Tab) {
        note(tab, getString(R.string.st_shared_all), first = true)
        val low = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundResource(R.drawable.bg_panel); setPadding(dp(20), 0, dp(20), 0); tag = TAG_STORAGE_LOW
            elevation = 6f * resources.displayMetrics.density; visibility = View.GONE
        }
        tab.body.addView(low, 1, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        var storeText: TextView? = null
        fun applyStorage(free: Long, total: Long) {
            fun mb(b: Long) = android.text.format.Formatter.formatShortFileSize(this, b)
            storeText?.text = getString(R.string.st_storage, mb(free), mb(total))
            low.visibility = if (total > 0 && free < app.mg4dash.system.StorageCleaner.LOW_BYTES) View.VISIBLE else View.GONE
        }
        fun showStorage() {
            if (BuildConfig.MOCK) {
                val (free, total) = app.mg4dash.system.StorageCleaner.space()
                applyStorage(free, total); return
            }
            lifecycleScope.launch {
                val (free, total) = withContext(Dispatchers.IO) { app.mg4dash.system.StorageCleaner.space() }
                if (!isFinishing && !isDestroyed) applyStorage(free, total)
            }
        }
        fun cleanButton() = Rows.actionButton(pageContext, getString(R.string.st_storage_clean)) {
            Thread { app.mg4dash.system.StorageCleaner.run(this, "settings"); runOnUiThread { showStorage() } }.start()
        }
        Rows.add(low, Rows.row(pageContext, getString(R.string.st_storage_low), null, cleanButton(), null).also { firstText(it)?.setTextColor(color(R.color.accent_heat)) })

        val data = panel(tab.left, getString(R.string.st_lang_data))
        door(data, R.drawable.ic_web, getString(R.string.st_lang_formats), { formatsSummary() }) { languageAndFormats { refreshSummaries() } }
        door(data, R.drawable.ic_wifi, getString(R.string.du_tab), {
            getString(R.string.sm_data, DataUsage.last?.let { DataUsage.format(this, it.total) } ?: "—", DataUsage.formatRound(this, DataUsage.MG_LIMIT))
        }) { dataWindow() }
        toggle(data, R.string.st_own_keyboard, R.string.st_own_keyboard_desc, { prefs.ownKeyboard }) { prefs.ownKeyboard = it }
        tab.advancedLast(data)

        val valet = panel(tab.left, getString(R.string.st_home_replace))
        homeState = text(valet, "", R.color.text_sub)
        val demoOthers = app.mg4dash.system.BootScreenGuard.demo
        if (demoOthers != null) {
            if (demoOthers.isNotEmpty()) text(valet, getString(R.string.st_boot_screen_conflict, demoOthers.joinToString()), R.color.accent_danger)
        } else if (!BuildConfig.MOCK) {
            val appCtx = applicationContext
            lifecycleScope.launch {
                val others = withContext(Dispatchers.IO) {
                    app.mg4dash.system.BootScreenGuard.conflicting(appCtx).map { p ->
                        try { appCtx.packageManager.getApplicationLabel(appCtx.packageManager.getApplicationInfo(p, 0)).toString() } catch (_: Exception) { p }
                    }
                }
                if (others.isNotEmpty() && !isFinishing && !isDestroyed) {
                    val idx = (valet.indexOfChild(homeState) + 1).coerceIn(0, valet.childCount)
                    valet.addView(TextView(pageContext).apply {
                        text = getString(R.string.st_boot_screen_conflict, others.joinToString())
                        setTextColor(color(R.color.accent_danger)); windowTextSize(Rows.SUB_SP); setPadding(0, dp(6), 0, dp(2))
                    }, idx)
                }
            }
        }
        explain(valet, R.string.st_home_replace, getString(R.string.st_home_desc) + "\n\n" + getString(R.string.st_rescue_note))
        row(valet, button(getString(R.string.st_replace)) { confirmReplace() }, button(getString(R.string.st_valet)) { confirmValet() })

        val upd = panel(tab.right, getString(R.string.st_update))
        var coordinator: UpdateAllCoordinator? = null
        val dashEntry = dashUpdate(upd) { coordinator?.refresh() }
        val linkEntry = airlinkUpdate(upd) { coordinator?.refresh() }
        val playEntry = mg4playUpdate(upd) { coordinator?.refresh() }
        val entries = listOfNotNull(dashEntry, linkEntry, playEntry)
        val engineShown = webEngine(upd)
        if (engineShown) tab.advancedLast(upd)
        explain(upd, R.string.st_update, getString(R.string.st_upd_note) + (if (engineShown) "\n\n" + getString(R.string.st_web_engine_note) else ""))
        val allState = text(upd, "", R.color.text_title).apply { visibility = View.GONE }
        coordinator = UpdateAllCoordinator(this, entries, upd, allState).also { it.attach() }
        toggle(upd, R.string.st_update_auto, R.string.st_update_auto_desc, { prefs.updateAuto }) { prefs.updateAuto = it }
        toggle(upd, R.string.st_update_beta, null, { prefs.updateBeta }) { prefs.updateBeta = it }
        tab.advancedLast(upd)
        row(upd, button(getString(R.string.un_button)) { app.mg4dash.ui.UninstallWindow.show(this) { if (!isFinishing && !isDestroyed) recreate() } }.apply { setTextColor(color(R.color.accent_danger)) })
        tab.advancedLast(upd)

        backup(tab)

        val diag = panel(tab.left, getString(R.string.st_diag))
        Rows.add(diag, Rows.row(pageContext, getString(R.string.st_compat_fw, app.mg4dash.system.Firmware.version, app.mg4dash.system.Firmware.gen.name),
            getString(if (app.mg4dash.system.Firmware.tested) R.string.st_compat_tested else R.string.st_compat_beta), null, null)
            .apply { setOnLongClickListener { sprChrgTest(); true } })
        Rows.add(diag, Rows.row(pageContext, getString(R.string.st_compat_report), null,
            Rows.actionButton(pageContext, getString(R.string.st_compat_run)) { Thread { app.mg4dash.car.CarProps.dumpAll() }.start(); Compat.show(this) }, null))
        Rows.add(diag, Rows.row(pageContext, getString(R.string.st_log), null, Rows.chevron(pageContext)) { showLogDialog() })
        toggle(diag, R.string.st_log_full, R.string.st_log_full_desc, { prefs.logFull }) {
            prefs.logFull = it; Log.diskErrorsOnly = !it
            Log.i("Settings", "whole log on disk ${if (it) "on" else "off"}")
        }
        Rows.add(diag, Rows.row(pageContext, "", null, cleanButton(), null).also { storeText = firstText(it) })
        showStorage()
        toggle(diag, R.string.st_car_logs, R.string.st_car_logs_desc, { prefs.raw.getBoolean("clean_car_logs", true) }) {
            prefs.raw.edit().putBoolean("clean_car_logs", it).apply()
        }
        if (app.mg4dash.system.SaicLog.available())
            toggle(diag, R.string.st_saic_log, R.string.st_saic_log_desc, { prefs.saicLogOff }) {
                prefs.saicLogOff = it
                Thread { app.mg4dash.system.SaicLog.setOff(this, it, "settings") }.start()
            }
        toggle(diag, R.string.st_adb_start, R.string.st_adb_start_desc, { prefs.adbAtStart }) {
            prefs.adbAtStart = it
            if (it) app.mg4dash.system.AdbSwitch.enable(this, "setting turned on")
            else app.mg4dash.system.AdbSwitch.disable(this, "setting turned off")
        }
        if (!app.mg4dash.ui.Dock.isMg4Link(this))
            toggle(diag, R.string.st_usb_kick, R.string.st_usb_kick_desc, { prefs.usbPhoneKick }) {
                prefs.usbPhoneKick = it
            }
        if (prefs.raw.getBoolean("diag_mode", false) || prefs.energyLog)
            toggle(diag, R.string.st_energy_log, R.string.st_energy_log_desc, { prefs.energyLog }) { prefs.energyLog = it }
        tab.advanced += diag to (0 until diag.childCount).count { diag.getChildAt(it).tag == Rows.TAG_ROW }
        refreshHome()
    }

    /** Five touches within 3 s on MG4Dash's line: the diagnostic mode on or off (the energy recorder). */
    internal fun diagTouches(line: View) {
        var touches = 0; var firstTouch = 0L
        line.setOnClickListener {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - firstTouch > 3_000) { firstTouch = now; touches = 0 }
            if (++touches == 5) {
                val on = !prefs.raw.getBoolean("diag_mode", false)
                prefs.raw.edit().putBoolean("diag_mode", on).apply()
                app.mg4dash.ui.Toasts.show(this, if (on) R.string.st_diag_on else R.string.st_diag_off)
                recreate()
            }
        }
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_HOME = 0
        const val TAB_LOOK = 1
        const val TAB_CAR = 2
        const val TAB_SYSTEM = 3
        const val EXTRA_OPEN = "open"
        const val EXTRA_FINISH_ONLY = "finish_only"
        const val OPEN_DATA = "data"
        const val OPEN_RADAR = "radar"

        private const val TAB_HEIGHT_DP = 64
        internal const val NOTE_SP = 24f / Rows.PAGE_SCALE
        internal const val TAB_SP = 28f / Rows.PAGE_SCALE
        internal const val ALWAYS = "always"
        internal const val TAG_ADVANCED = "settings_advanced"
        internal const val TAG_STORAGE_LOW = "storage_low"

        fun openHa(context: Context) { (context as? android.app.Activity)?.let { HaWindow.show(it) } }
    }

    internal var currentPanel: LinearLayout? = null
    internal var dataListener: ((DataUsage.Snapshot) -> Unit)? = null
    internal var logDialog: AlertDialog? = null
    internal var builtSimple = false
    @Volatile internal var airlinkListener: ((Boolean) -> Unit)? = null
    @Volatile internal var playListener: ((Boolean) -> Unit)? = null

    override fun onDestroy() {
        if (closedForMaintenance) { super.onDestroy(); return }
        themeHandler.removeCallbacks(themeWatch)
        themeHandler.removeCallbacks(pendingOpenRetry)
        themeHandler.removeCallbacks(recreateRetry)
        activeDataDialog?.dismiss(); activeDataDialog = null
        activeRadarPopup?.dismiss(); activeRadarPopup = null
        dataListener?.let { DataUsage.unlisten(it) }
        airlinkListener?.let { if (app.mg4dash.system.AirlinkUpdater.listener === it) app.mg4dash.system.AirlinkUpdater.listener = null }
        airlinkListener = null
        playListener?.let { if (app.mg4dash.system.Mg4PlayUpdater.listener === it) app.mg4dash.system.Mg4PlayUpdater.listener = null }
        playListener = null
        super.onDestroy()
    }

    private var themeSig = 0
    private var builtVertical = false
    private var builtRight = false
    private var builtLocale = ""
    private var builtShortcuts = false
    private var builtDockAa: String? = null
    private var builtDockSlot = 0
    private var builtDockLongPress = true
    private var builtConnections = false
    private val themeHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val themeWatch = object : Runnable {
        override fun run() {
            if (needsRecreate() && !app.mg4dash.ui.Themes.popupOpen(this@SettingsActivity)) {
                app.mg4dash.ui.Themes.publish(this@SettingsActivity)
                if (!app.mg4dash.ui.Themes.changing && !recreateQueued) {
                    recreateQueued = true
                    app.mg4dash.ui.Themes.recreateSmooth(this@SettingsActivity)
                    return
                }
            }
            themeHandler.postDelayed(this, 5000)
        }
    }

    private val recreateRetry: Runnable = object : Runnable {
        override fun run() {
            themeHandler.removeCallbacks(this)
            if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
            if (recreateQueued) return
            if (needsRecreate()) {
                if (app.mg4dash.ui.Themes.changing) themeHandler.postDelayed(this, 120L)
                else { recreateQueued = true; app.mg4dash.ui.Themes.recreateSmooth(this@SettingsActivity) }
            } else {
                refreshHome(); refreshSummaries(); Fullscreen.apply(this@SettingsActivity)
                app.mg4dash.system.HomeConfirm.show(this@SettingsActivity)
                consumePendingOpen()
                if (tabs.any { !it.built }) window.decorView.post { buildNextTab() }
            }
        }
    }

    override fun onResume() {
        if (closedForMaintenance) { super.onResume(); return }
        super.onResume()
        if (needsRecreate()) {
            themeHandler.removeCallbacks(pendingOpenRetry); themeHandler.removeCallbacks(recreateRetry)
            if (!app.mg4dash.ui.Themes.changing) {
                recreateQueued = true; app.mg4dash.ui.Themes.recreateSmooth(this); return
            }
            themeHandler.postDelayed(recreateRetry, 120L); themeHandler.postDelayed(themeWatch, 5000)
            return
        }
        refreshHome(); refreshSummaries(); Fullscreen.apply(this)
        themeHandler.postDelayed(themeWatch, 5000)
        app.mg4dash.system.HomeConfirm.show(this)
        consumePendingOpen()
        if (tabs.any { !it.built }) window.decorView.post { buildNextTab() }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (onBackPressedDispatcher.hasEnabledCallbacks()) { onBackPressedDispatcher.onBackPressed(); return }
        if (closedForMaintenance || intent?.getBooleanExtra(EXTRA_FINISH_ONLY, false) == true) {
            if (closedForMaintenance) {
                @Suppress("DEPRECATION")
                super.onBackPressed()
            } else {
                finish()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
            return
        }
        startActivity(
            android.content.Intent(this, app.mg4dash.MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(app.mg4dash.MainActivity.EXTRA_PAGE, app.mg4dash.ui.Dock.Page.HOME.name),
        )
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (closedForMaintenance) { super.onWindowFocusChanged(hasFocus); return }
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            app.mg4dash.car.CarBridge.onAppFocusChanged(this, true)
            Fullscreen.focusBack(this)
        } else {
            app.mg4dash.car.CarBridge.onAppFocusChanged(this, false)
            if (!isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                app.mg4dash.car.CarBridge.onAppFocusLost(this)
            }
        }
    }

    override fun onPause() {
        if (closedForMaintenance) { super.onPause(); return }
        super.onPause()
        themeHandler.removeCallbacks(themeWatch)
        themeHandler.removeCallbacks(pendingOpenRetry)
        themeHandler.removeCallbacks(recreateRetry)
    }

    internal fun refreshHome() = homeReplacement.refreshHome()
    internal fun followHome() = homeReplacement.followHome()

    // ── Reflected forwarding methods (preserved for tests & mockups) ──
    private fun updateAvailable(current: String, newer: String): CharSequence = updateAvailableText(current, newer)
    private fun confirmReplace() = homeReplacement.confirmReplace()
    private fun confirmValet() = homeReplacement.confirmValet()
    private fun showLogDialog() = showLogDialogUi()
    private fun colorGrid(colors: IntArray, selected: Int, title: String, onPick: (Int) -> Unit) = colorGridUi(colors, selected, title, onPick)
    private fun cardsOffered() = cardsOfferedUi()

    internal fun onThemeChanged() {
        app.mg4dash.ui.Themes.publish(this)
        recreate()
    }

    private fun ask(title: String, initial: String, secret: Boolean, number: Boolean = false, onOk: (String) -> Unit) =
        app.mg4dash.ui.Ask.show(this, title, initial, secret, number, onOk = onOk)

    internal fun color(res: Int) = app.mg4dash.ui.Themes.color(this, res)
    internal fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
