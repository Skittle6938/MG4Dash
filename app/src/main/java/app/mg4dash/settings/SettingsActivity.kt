package app.mg4dash.settings

import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.titleSpacing
import app.mg4dash.ui.windowTextSize
import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.system.DataUsage
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Fullscreen
import app.mg4dash.ui.Rows

/**
 * Launcher settings, opened by a 3 s long press on the time.
 * Contains Valet / Service mode: the SAIC launcher becomes the default home again.
 */
class SettingsActivity : AppCompatActivity() {
    /** MG4Dash's language and its own text size, whatever the car's font size (#170); never enlarged by Grand affichage. */
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(app.mg4dash.system.AppLanguage.wrap(newBase))
    /** Closed at once in maintenance mode (its onCreate went no further). */
    private var closedForMaintenance = false
    private val edgeSwipe by lazy { app.mg4dash.ui.EdgeSwipe(this) }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean =
        edgeSwipe.onTouch(ev, window.decorView.width) { super.dispatchTouchEvent(it) } || super.dispatchTouchEvent(ev)


    internal lateinit var prefs: Prefs
    private lateinit var homeState: TextView

    // Only the settings page uses larger type. Dialogs are still built from this activity.
    internal val pageContext: Context by lazy { app.mg4dash.ui.Themes.themed(this, big = false, fontScale = 1.3f) }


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

    /** Every setting, or the everyday ones only ([Prefs.settingsAdvanced], per profile). */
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
        // A fixed banner (title, tabs, Advanced, profile, close) over the chosen tab's two columns of panels.
        // The screen's margins as home's (Grand affichage: enlarged like its bar, which then sits where home's does)
        val bd = app.mg4dash.ui.Dock.sized(this).resources.displayMetrics.density
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((16 * bd).toInt(), (12 * bd).toInt(), (16 * bd).toInt(), (12 * bd).toInt()) }
        val vertical = app.mg4dash.ui.Dock.vertical(this)
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(84) }
        top.addView(TextView(pageContext).apply {
            text = getString(R.string.st_settings); setTextColor(color(R.color.text_value)); maxLines = 1
            windowTextSize(Rows.WINDOW_TITLE_SP); typeface = app.mg4dash.ui.Fonts.medium
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = if (vertical) dp(12) else dp(app.mg4dash.ui.Kit.fogSafeDp(this@SettingsActivity) - 8); rightMargin = dp(28) })
        val tabBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(tabBar, LinearLayout.LayoutParams(-2, -2))
        // What the tab shown hides, then the Advanced switch: on every tab, by profile
        hiddenCount = TextView(pageContext).apply { setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, NOTE_SP); gravity = Gravity.END; maxLines = 2 }
        top.addView(hiddenCount, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(16) })
        val advancedSwitch = app.mg4dash.ui.SwitchView(this).apply { on = prefs.settingsAdvanced }
        top.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(TAB_HEIGHT_DP); tag = TAG_ADVANCED
            setPadding(dp(12), 0, dp(12), 0)
            addView(TextView(pageContext).apply { text = getString(R.string.st_advanced); setTextColor(color(R.color.text_value)); windowTextSize(Rows.TITLE_SP); maxLines = 1 },
                LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(14) })
            addView(advancedSwitch)
            Rows.touchable(this)
            setOnClickListener { prefs.settingsAdvanced = !prefs.settingsAdvanced; advancedSwitch.on = prefs.settingsAdvanced; applyAdvanced() }
        }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(12) })
        // Profiles (study v4, step 10): the current one, its menu on every tab
        top.addView(ProfileWindow.button(this, pageContext) { recreate() }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(16) })
        top.addView(app.mg4dash.ui.Rows.closeButton(this, Soft.idleOnPage(this)) { onBackPressed() })
        root.addView(top, LinearLayout.LayoutParams(-1, -2))
        root.addView(app.mg4dash.ui.Rows.divider(this), LinearLayout.LayoutParams(-1, maxOf(1, dp(1))).apply { bottomMargin = dp(12) })
        val pages = android.widget.FrameLayout(this)
        root.addView(pages, LinearLayout.LayoutParams(-1, 0, 1f))
        /** A tab: two columns of panels in a scrolling area. */
        fun tab(label: Int): Tab {
            val i = tabs.size
            val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            cols.addView(l, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
            cols.addView(r, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
            val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(cols, LinearLayout.LayoutParams(-1, -2)) }
            // Room under the last panel (24/11: its bottom edge was cut), its outline and shadow in sight at the end.
            // No fading edge (29/11): it drew a bar a little above the bottom, white in the day and black at night,
            // over the last lines of text
            val sv = ScrollView(this).apply {
                isVerticalScrollBarEnabled = true; isVerticalFadingEdgeEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
                addView(body); setPadding(0, 0, 0, dp(24)); clipToPadding = false
            }
            pages.addView(sv, android.widget.FrameLayout.LayoutParams(-1, -1))
            val chip = tabButton(getString(label)).apply { setOnClickListener { showTab(i) } }
            tabBar.addView(chip, LinearLayout.LayoutParams(-2, dp(TAB_HEIGHT_DP)).apply { if (i > 0) leftMargin = dp(12) })
            return Tab(chip, sv, body, l, r).also { tabs += it }
        }
        // Four tabs, one rule each: Home = what it shows and how; Look = colours, light, pictures, the start; Car = the
        // car's equipment and the services, each in its card's window; System = the app and its data
        tab(R.string.st_tab_home); tab(R.string.st_tab_look)
        tab(R.string.st_tab_car); tab(R.string.st_tab_system)
        // Same dock (or vertical bar) as the other pages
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
        // Not again when the screen is only built again (a theme, a profile): the tab then on screen stays
        if (savedInstanceState == null) open(intent)
        else pendingOpen = savedInstanceState.getString("pending_open")
        // Open before the screen was built again: still there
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

    /** The tab or the window asked by another screen. */
    private fun open(i: android.content.Intent) {
        val what = i.getStringExtra(EXTRA_OPEN)
        pendingOpen = what
        when (what) {
            OPEN_DATA -> showTab(TAB_SYSTEM)
            OPEN_RADAR -> showTab(TAB_CAR)
            else -> i.getIntExtra(EXTRA_TAB, -1).takeIf { it in tabs.indices }?.let { showTab(it) }
        }
        if (pendingOpen != null && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
            !isFinishing && !isDestroyed) {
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

    private fun showRadarPopup() {
        activeRadarPopup?.dismiss()
        var popup: app.mg4dash.ui.OptionsPopup? = null
        popup = app.mg4dash.radar.RadarPage.show(this) {
            if (activeRadarPopup === popup) activeRadarPopup = null
            if (!isFinishing && !isDestroyed) refreshSummaries()
        }
        activeRadarPopup = popup
    }

    /** A tab saved by an older version opens the same settings. */
    private fun migrateTab() {
        fun step(key: String, to: (Int) -> Int) {
            if (prefs.raw.contains(key)) return
            prefs.raw.edit().putBoolean(key, true).putInt("settings_tab", to(prefs.raw.getInt("settings_tab", 0))).apply()
        }
        // The 4G data tab comes before System (1.7.3)
        step("settings_tabs_v2") { if (it >= 4) it + 1 else it }
        // The Connections tab is gone (24/11): a saved Connections opens Home
        step("settings_tabs_v3") { if (it > 3) it - 1 else if (it == 3) 0 else it }
        step("settings_tabs_v4") { if (it == 2) 3 else it }
        // The Media and sound tab is gone (28/11)
        step("settings_tabs_v5") { if (it > 2) it - 1 else if (it == 2) 0 else it }
        // Four tabs (18/12): Screen, Look, General, System, Windows -> Home, Look, System, System, Car
        step("settings_tabs_v6") { when (it) { 2, 3 -> TAB_SYSTEM; 4 -> TAB_CAR; else -> it } }
    }

    // ════ Home: its style, the bar ════
    private fun homeTab(tab: Tab) {
        builtSimple = prefs.homeStyle == 1
        val style = panel(tab.left, getString(R.string.st_home_style))
        explain(style, R.string.st_home_style, getString(R.string.st_style_desc))
        // Three styles (study v4, step 8): Standard ▾ and Grand affichage ▾ each open their own menu of layouts (with
        // their drawing), Simple stays as it is; each style keeps its layout and cards, the edit mode changes them
        lateinit var paintStyle: () -> Unit
        fun styleMenu(v: View, big: Boolean) = app.mg4dash.ui.LayoutPicker.show(this, v,
            app.mg4dash.ui.HomeSlots.layoutOf(prefs, big).takeIf { (prefs.homeStyle == Prefs.STYLE_BIG) == big && prefs.homeStyle != 1 }, big = big) {
            app.mg4dash.ui.HomeSlots.choose(prefs, it); paintStyle(); followHome()
        }
        val (layoutBtn) = choiceButtons(listOf(getString(R.string.st_style_standard) + "\u00A0▾"), { if (prefs.homeStyle != 1 && prefs.homeStyle != Prefs.STYLE_BIG) 0 else -1 }) {}
        layoutBtn.setOnClickListener { styleMenu(it, big = false) }
        // Grand affichage (accessibility): everything bigger; Settings itself keeps its size
        val (bigBtn) = choiceButtons(listOf(getString(R.string.st_style_big) + "\u00A0▾"), { if (prefs.homeStyle == Prefs.STYLE_BIG) 0 else -1 }) {}
        bigBtn.setOnClickListener { styleMenu(it, big = true) }
        val (simpleBtn) = choiceButtons(listOf(getString(R.string.st_style_simple)), { if (prefs.homeStyle == 1) 0 else -1 }) { prefs.homeStyle = 1; paintStyle(); followHome() }
        row(style, layoutBtn, bigBtn, simpleBtn)
        fun toHome(extra: String) {
            startActivity(android.content.Intent(this, app.mg4dash.MainActivity::class.java).putExtra(extra, true)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        }
        if (builtSimple) simplePane(style)
        val editBtn = button(getString(R.string.ly_edit)) { toHome(app.mg4dash.ui.CardsEditor.EXTRA_EDIT) }
        row(style, editBtn)
        // Cards offered: the cards switched off leave the edit mode and the home screen (with many cards, a shorter list)
        val cardsBtn = button(getString(R.string.st_cards_offered)) { cardsOffered() }
        row(style, cardsBtn)
        tab.advancedLast(style)
        row(style, button(getString(R.string.tu_show)) { toHome(app.mg4dash.ui.Tutorial.EXTRA_SHOW) })
        paintStyle = {
            simpleBtn.isSelected = prefs.homeStyle == 1
            layoutBtn.isSelected = prefs.homeStyle != 1 && prefs.homeStyle != Prefs.STYLE_BIG
            bigBtn.isSelected = prefs.homeStyle == Prefs.STYLE_BIG
            listOf(layoutBtn to false, bigBtn to true).forEach { (btn, big) ->
                btn.setCompoundDrawablesRelativeWithIntrinsicBounds(app.mg4dash.ui.LayoutPicker.glyph(this, app.mg4dash.ui.HomeSlots.layoutOf(prefs, big)), null, null, null)
                btn.setPadding(dp(18), 0, dp(16), 0)
            }
            // No cards to place in Simple
            val cards = prefs.homeStyle != 1
            (editBtn.parent as View).visibility = if (cards) View.VISIBLE else View.GONE
            cardsBtn.isEnabled = cards; cardsBtn.alpha = if (cards) 1f else 0.4f
        }
        paintStyle()

        val pages = panel(tab.left, getString(R.string.simple_page_layouts))
        val layouts = listOf(R.string.simple_follow, R.string.st_style_simple, R.string.st_style_full).map { getString(it) }
        listOf(R.string.dock_climate to prefs::climateLayout, R.string.dock_phone to prefs::phoneLayout,
            R.string.dock_energy to prefs::energyLayout, R.string.dock_vehicle to prefs::vehicleLayout).forEach { (name, choice) ->
            dropdown(pages, getString(name), layouts, { choice.get() }) { choice.set(it) }
        }
        if (app.mg4dash.system.RadioDashUpdater.installed(this))
            dropdown(pages, getString(R.string.st_layout_radio), layouts, { prefs.radioLayout }) {
                prefs.radioLayout = it
                app.mg4dash.ui.Themes.publish(this)
            }

        // Menu bar: at the bottom, or vertical on the driver's side (read from the car), left or right (#75)
        val barP = panel(tab.right, getString(R.string.st_bar_section))
        // Grand affichage (#175) and Simple (18/12): the bar stays on the side, the bottom choice greyed; the saved choice comes back after
        val big = app.mg4dash.ui.BigDisplay.on(this)
        val sideNote = if (big) getString(R.string.st_bar_big) else if (builtSimple) getString(R.string.st_bar_simple) else null
        val barLabels = listOf(R.string.st_bar_bottom, R.string.st_bar_auto, R.string.st_bar_left, R.string.st_bar_right).map { getString(it) }
        fun barShown() = if (!prefs.verticalDock && sideNote == null) 0 else 1 + prefs.barSide.coerceIn(0, 2)
        val barDrop = app.mg4dash.ui.Rows.value(pageContext, barLabels[barShown()])
        app.mg4dash.ui.Rows.add(barP, app.mg4dash.ui.Rows.row(pageContext, getString(R.string.st_bar), sideNote, barDrop) {
            app.mg4dash.ui.SourceMenu.choose(this, barDrop, barLabels, barShown(), disabled = if (sideNote != null) setOf(0) else emptySet(),
                sub = sideNote) {
                // The bottom greyed (Simple, Large display): the bar chosen for the Standard home stays as it was
                if (sideNote == null) prefs.verticalDock = it > 0
                if (it > 0) prefs.barSide = it - 1
                app.mg4dash.ui.Themes.publish(this); recreate()
            }
        })
        // Always wide with Simple
        if (!builtSimple) toggle(barP, R.string.st_wide_bar, R.string.st_wide_bar_desc, { prefs.wideBar }) { prefs.wideBar = it; recreate() }
        // Shortcuts menu pulled down from the top; also hides MG's fog light button (gives its corner back)
        toggle(barP, R.string.st_shortcuts_menu, R.string.st_shortcuts_menu_desc, { prefs.shortcutsMenu }) {
            prefs.shortcutsMenu = it; app.mg4dash.system.FogOverlay.settingChanged(this); app.mg4dash.ui.ShortcutsPanel.GlobalStrip.update(this)
            app.mg4dash.ui.Toasts.show(this, getString(R.string.st_shortcuts_menu_restart), long = true)
            app.mg4dash.ui.Themes.publish(this); recreate()
        }
        tab.advancedLast(barP)
        // Shared by every profile: MG's fog button is hidden by an overlay the car only reads at its start
        ((barP.getChildAt(barP.childCount - 1) as LinearLayout).getChildAt(0) as LinearLayout).addView(TextView(pageContext).apply {
            text = getString(R.string.pf_all); setTextColor(color(R.color.text_sub)); windowTextSize(Rows.SUB_SP)
        })
        toggle(barP, R.string.st_dock_long_press, R.string.st_dock_long_press_desc, { prefs.dockLongPress }) {
            prefs.dockLongPress = it
            recreate()
        }
        tab.advancedLast(barP)

        if (app.mg4dash.ui.GlobalCallBanner.fits(this)) {
            val phoneP = panel(tab.right, getString(R.string.dock_phone))
            toggle(phoneP, R.string.st_call_banner, R.string.st_call_banner_desc, { prefs.callBannerOverlay }) {
                prefs.callBannerOverlay = it
                app.mg4dash.ui.GlobalCallBanner.settingChanged(this)
            }
            ((phoneP.getChildAt(phoneP.childCount - 1) as LinearLayout).getChildAt(0) as LinearLayout).addView(TextView(pageContext).apply {
                text = getString(R.string.pf_all); setTextColor(color(R.color.text_sub)); windowTextSize(Rows.SUB_SP)
            })
        }

        // The page opened at the car's start (#239): few drivers need it, the whole panel in Advanced only
        val startP = panel(tab.right, getString(R.string.st_at_startup))
        val start = app.mg4dash.system.StartPage
        val startDrop = Rows.value(pageContext, getString(start.chosen(prefs).title))
        Rows.add(startP, Rows.row(pageContext, getString(R.string.st_start_page), getString(R.string.st_start_page_desc), startDrop) {
            app.mg4dash.ui.SourceMenu.choose(this, startDrop, start.PAGES.map { getString(it.title) }, start.PAGES.indexOf(start.chosen(prefs))) {
                prefs.startPage = start.PAGES[it].name; startDrop.text = getString(start.PAGES[it].title) + "  ▾"
            }
        })
        tab.advanced += startP to 1
    }

    /** The Simple home's pane on the driver's side (18/12): its pages, and the one at the start. */
    private fun simplePane(panel: LinearLayout) {
        val title = getString(if (app.mg4dash.ui.Dock.rightSide(this)) R.string.sh_pane_right else R.string.sh_pane)
        door(panel, null, title, { app.mg4dash.ui.SimplePages.chosen(prefs).joinToString(" · ") { getString(it.title) } }) {
            val pages = app.mg4dash.ui.SimplePages
            val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val boxes = mutableListOf<Pair<app.mg4dash.ui.SimplePages.Page, app.mg4dash.ui.CheckView>>()
            val start = Rows.value(this, getString(pages.start(prefs).title))
            fun paint() { boxes.forEach { (p, b) -> b.on = p in pages.chosen(prefs) }; start.text = getString(pages.start(prefs).title) }
            for (p in app.mg4dash.ui.SimplePages.Page.entries) {
                val box = app.mg4dash.ui.CheckView(this); boxes += p to box
                val line = Rows.row(this, getString(p.title), getString(p.sub), box) { pages.toggle(prefs, p); paint() }
                line.addView(android.widget.ImageView(this).apply { setImageResource(p.icon); setColorFilter(app.mg4dash.ui.Themes.select(this@SettingsActivity)) }, 0,
                    LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(20) })
                Rows.add(body, line)
            }
            Rows.add(body, Rows.row(this, getString(R.string.sh_start), getString(R.string.sh_start_desc), start) {
                val on = pages.chosen(prefs)
                app.mg4dash.ui.SourceMenu.choose(this, start, on.map { getString(it.title) }, on.indexOf(pages.start(prefs)), title = getString(R.string.sh_start)) {
                    pages.setStart(prefs, on[it]); paint()
                }
            })
            paint()
            app.mg4dash.ui.Windows.show(this, title, body, sub = getString(R.string.sh_pages)) { refreshSummaries() }
        }
    }

    // ════ Look: theme, brightness, pictures, the start ════
    private fun lookTab(tab: Tab) {
        val theme = panel(tab.left, getString(R.string.st_theme))
        dropdown(theme, getString(R.string.st_theme_mode), listOf(R.string.st_mode_auto, R.string.st_mode_dark, R.string.st_mode_light).map { getString(it) }, { prefs.themeMode }) {
            if (prefs.themeMode != it) { prefs.themeMode = it; onThemeChanged() }
        }
        dropdown(theme, getString(R.string.st_look_style), listOf(R.string.st_look_classic, R.string.st_look_soft).map { getString(it) }, { if (prefs.softStyle) 1 else 0 }) {
            val before = prefs.softStyle
            prefs.themeStyle = it + 1
            if (prefs.softStyle != before) onThemeChanged()
        }
        // Background and button colour side by side
        val colors = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bgCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val accentCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        colors.addView(bgCol, LinearLayout.LayoutParams(0, -2, 1f))
        colors.addView(accentCol, LinearLayout.LayoutParams(0, -2, 1f))
        theme.addView(colors, LinearLayout.LayoutParams(-1, -2))
        text(bgCol, getString(R.string.st_theme_bg), R.color.text_value)
        swatches(bgCol, app.mg4dash.ui.Themes.backgroundDots(this), prefs.themeBackground, getString(R.string.st_theme_bg)) { prefs.themeBackground = it; onThemeChanged() }
        text(accentCol, getString(R.string.st_theme_accent), R.color.text_value)
        swatches(accentCol, app.mg4dash.ui.Themes.accentDots(this), prefs.themeAccent, getString(R.string.st_theme_accent)) { prefs.themeAccent = it; onThemeChanged() }
        // Night after sunset, with today's times at the car's position; only in Automatic (24/11): greyed in Light or Dark
        val night = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        theme.addView(night, LinearLayout.LayoutParams(-1, -2))
        toggle(night, R.string.st_night_sun, R.string.st_night_sun_desc, { prefs.nightBySun }) { prefs.nightBySun = it; app.mg4dash.ui.Themes.publish(this) }
        text(night, app.mg4dash.system.SunTimes.position(this)?.let { (lat, lon) ->
            app.mg4dash.system.SunTimes.of(lat, lon)?.let { (rise, set) ->
                val f = android.text.format.DateFormat.getTimeFormat(this)
                getString(R.string.st_night_sun_today, f.format(java.util.Date(set)), f.format(java.util.Date(rise)))
            }
        } ?: getString(R.string.st_night_sun_nopos), R.color.text_sub)
        val auto = prefs.themeMode == 0
        (0 until night.childCount).map { night.getChildAt(it) }.forEach { it.alpha = if (auto) 1f else 0.4f; it.isEnabled = auto }
        tab.advanced += night to 1
        // No outline in Soft
        if (!prefs.softStyle) {
            dropdown(theme, getString(R.string.st_panel_outline), listOf(R.string.st_panel_fade, R.string.st_panel_full, R.string.st_panel_none).map { getString(it) }, { prefs.panelOutline }) {
                if (prefs.panelOutline != it) { prefs.panelOutline = it; recreate() }
            }
            tab.advancedLast(theme)
        }
        explain(theme, R.string.st_theme, getString(R.string.st_theme_desc))
        val bright = panel(tab.left, getString(R.string.br_title))
        brightnessSetting(bright)
        tab.advancedLast(bright)

        picturesSetting(panel(tab.right, getString(R.string.st_pictures)))
        val start = panel(tab.right, getString(R.string.st_at_startup))
        pictureRow(start, app.mg4dash.system.Backgrounds.Kind.SPLASH, R.string.bg_splash)
        val sound = app.mg4dash.sound.SoundTriggerSettings
        switchDoor(start, null, getString(R.string.st_sound_boot_trigger), {
            listOf(sound.getSelectedSoundPath(this)?.let { java.io.File(it).name } ?: getString(R.string.st_sound_no_file),
                getString(R.string.st_sound_volume_level, sound.getVolumeLevel(this))).joinToString(" · ")
        }, { sound.isBootTriggerEnabled(this) }, { sound.setBootTriggerEnabled(this, it) }) { soundWindow() }
    }

    // ════ Car: the equipment and the services, each row opening the window of its card ════
    private fun carTab(tab: Tab) {
        val cards = app.mg4dash.cards.CardWindows
        fun onOff(on: Boolean) = getString(if (on) R.string.sm_on else R.string.sm_off)
        // A choice said inside a line: a small first letter, except for the names (« uSB », « carPlay » were shown)
        val names = cards.sourceLabels(this).drop(3) + getString(R.string.wx_model_meteofrance)
        fun small(s: String) = if (s in names) s else s.replaceFirstChar { it.lowercase(resources.configuration.locales[0]) }
        fun popup(title: Int, icon: Int) = app.mg4dash.ui.OptionsPopup(this, getString(title), icon)
        val closed = { refreshSummaries() }

        val comfort = panel(tab.left, getString(R.string.st_comfort))
        door(comfort, R.drawable.ic_fan, getString(R.string.wc_kind_climate), {
            // Yes and no as the rest of the line says them, not the buttons' capitals (« nON » was shown)
            val seats = prefs.heatedSeats.coerceIn(0, 2)
            getString(R.string.sm_climate, if (seats == 0) small(getString(R.string.st_mode_auto_short)) else onOff(seats == 1),
                onOff(prefs.climateHoldEnabled), small(cards.startLabels(this).let { it[prefs.climateAtStart.coerceIn(it.indices)] }))
        }) { cards.climate(this, popup(R.string.wc_kind_climate, R.drawable.ic_fan)).show(closed) }
        door(comfort, R.drawable.ic_cabin_temp, getString(R.string.cabin_title), { CabinTempWindow.name(this, app.mg4dash.climate.CabinTemp.source(this)) }) {
            CabinTempWindow(this).show(closed)
        }
        door(comfort, R.drawable.ic_window, getString(R.string.st_tab_windows), {
            getString(R.string.sm_windows, onOff(app.mg4dash.car.WindowAutoClose.settings(this).enabled))
        }) { windowsWindow() }
        door(comfort, R.drawable.ic_star, getString(R.string.wh_title), {
            fun side(s: app.mg4dash.system.WheelSide) = app.mg4dash.system.WheelShortcuts.let { w ->
                w.label(this, app.mg4dash.system.WheelPress.values().firstNotNullOfOrNull { w.action(this, s, it) })
            }
            getString(R.string.sm_wheel, side(app.mg4dash.system.WheelSide.LEFT), side(app.mg4dash.system.WheelSide.RIGHT))
        }) { WheelWindow(this).show(closed) }
        switchDoor(comfort, R.drawable.ic_radar, getString(R.string.du_radars), { getString(R.string.sm_radar, onOff(prefs.radarWifiOnly)) },
            { prefs.radarOn }, { app.mg4dash.radar.RadarWarner.set(this, it) }) { showRadarPopup() }
        // After the tyres, on the Vehicle page
        val gauges = app.mg4dash.ui.GaugeSet(prefs)
        switchDoor(comfort, R.drawable.ic_gauge, getString(R.string.sg_gauges), { app.mg4dash.ui.GaugePopup.summary(this) },
            { gauges.on }, { gauges.on = it; closed(); if (it) app.mg4dash.ui.GaugePopup.open(this) }) { app.mg4dash.ui.GaugePopup.open(this) }

        val services = panel(tab.right, getString(R.string.st_energy_services))
        door(services, R.drawable.ic_bolt, getString(R.string.st_energy_charging), { getString(R.string.sm_energy, onOff(prefs.chargeHistory), onOff(prefs.v2lAuto)) }) {
            cards.energy(this, popup(R.string.st_energy_charging, R.drawable.ic_bolt)).show(closed)
        }
        door(services, R.drawable.ic_battery, getString(R.string.vh_battery), {
            val models = app.mg4dash.energy.BatteryCapacity.MODELS.map { it.first }
            getString(R.string.sm_battery, (prefs.batteryModel.takeIf { it in models } ?: models.first()).toString(), onOff(app.mg4dash.system.TrueSocStore.on))
        }) { cards.battery(this) { refreshSummaries() } }
        door(services, R.drawable.ic_music, getString(R.string.st_media_radio), {
            getString(R.string.sm_media, small(cards.sourceLabels(this).let { it[prefs.startSource.coerceIn(it.indices)] }),
                small(cards.playbackLabels(this).let { it[prefs.startPlayback.coerceIn(it.indices)] }))
        }) { cards.media(this, closed = closed) }
        door(services, R.drawable.ic_cloud, getString(R.string.st_weather), {
            val models = app.mg4dash.ui.WeatherCard.MODELS
            getString(R.string.sm_weather, small(getString((models.firstOrNull { it.first == prefs.weatherModel } ?: models.first()).second)), prefs.weatherCity)
        }) { app.mg4dash.ui.WeatherCard.options(this, popup(R.string.st_weather, R.drawable.ic_cloud)).show(closed) }
        door(services, R.drawable.ic_ha, "Home Assistant", {
            if (prefs.haConfigured) getString(R.string.st_ha_url, prefs.haUrl) else getString(R.string.sm_ha_none)
        }) { HaWindow.show(this, closed) }
        door(services, R.drawable.ic_navigation, "ABRP", {
            when {
                prefs.abrpEnabled && prefs.abrpToken.isNotBlank() -> getString(R.string.st_on)
                prefs.abrpToken.isNotBlank() -> getString(R.string.st_off)
                else -> getString(R.string.sm_ha_none)
            }
        }) { AbrpWindow.show(this, closed) }

        note(tab, getString(R.string.st_car_note))
    }

    /** A grey line across a tab, above its columns ([first]) or under them. */
    private fun note(tab: Tab, value: String, first: Boolean = false) = tab.body.addView(TextView(pageContext).apply {
        text = value; setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, NOTE_SP); setPadding(dp(20), 0, dp(20), dp(12))
    }, if (first) 0 else tab.body.childCount)

    // ════ System: the language and the data, the original home, the updates, the backup, the diagnostics ════
    private fun systemTab(tab: Tab) {
        note(tab, getString(R.string.st_shared_all), first = true)
        // Little space left: said at the top in both modes, not only among the diagnostics
        val low = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundResource(R.drawable.bg_panel); setPadding(dp(20), 0, dp(20), 0); tag = TAG_STORAGE_LOW
            elevation = 6f * resources.displayMetrics.density
            visibility = View.GONE
        }
        tab.body.addView(low, 1, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        var storeText: TextView? = null
        fun applyStorage(free: Long, total: Long) {
            fun mb(b: Long) = android.text.format.Formatter.formatShortFileSize(this, b)
            storeText?.text = getString(R.string.st_storage, mb(free), mb(total))
            val show = total > 0 && free < app.mg4dash.system.StorageCleaner.LOW_BYTES
            low.visibility = if (show) View.VISIBLE else View.GONE
        }
        fun showStorage() {
            if (BuildConfig.MOCK) {
                val (free, total) = app.mg4dash.system.StorageCleaner.space()
                applyStorage(free, total)
                return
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
        // Another launcher's startup screen ties with ours before the unlock: ours is off, said here (#222)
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
                        setTextColor(color(R.color.accent_danger))
                        windowTextSize(app.mg4dash.ui.Rows.SUB_SP)
                        setPadding(0, dp(6), 0, dp(2))
                    }, idx)
                }
            }
        }
        explain(valet, R.string.st_home_replace, getString(R.string.st_home_desc) + "\n\n" + getString(R.string.st_rescue_note))
        row(valet,
            button(getString(R.string.st_replace)) { confirmReplace() },
            button(getString(R.string.st_valet)) { confirmValet() },
        )

        // Updates: a line for each app, one check for all, a button on the line that has something new
        val upd = panel(tab.right, getString(R.string.st_update))
        var refreshUpdateAll: () -> Unit = {}
        val dashEntry = dashUpdate(upd) { refreshUpdateAll() }
        val radioEntry = radioDashUpdate(upd) { refreshUpdateAll() }
        val linkEntry = airlinkUpdate(upd) { refreshUpdateAll() }
        val entries = listOfNotNull(dashEntry, radioEntry, linkEntry)
        val engineShown = webEngine(upd)
        if (engineShown) tab.advancedLast(upd)
        explain(upd, R.string.st_update, getString(R.string.st_upd_note, app.mg4dash.system.RadioDashUpdater.TESTED_ON) +
            (if (engineShown) "\n\n" + getString(R.string.st_web_engine_note) else ""))
        val allState = text(upd, "", R.color.text_title).apply { visibility = View.GONE }
        val checkBtn = button(getString(R.string.st_check_updates)) { entries.forEach { it.check() } }.apply {
            minHeight = dp(48)
        }
        val updateAllBtn = button("") {}.apply {
            visibility = View.GONE
            minHeight = dp(48)
            setBackgroundResource(R.drawable.bg_chip)
            isSelected = true
            setTextColor(androidx.core.content.ContextCompat.getColorStateList(this@SettingsActivity, R.color.chip_text))
        }
        fun readyCandidates(): List<UpdateCandidate> = entries.mapNotNull { it.candidate() }.sortedBy { it.target.ordinal }
        fun paintUpdateAll() {
            val running = app.mg4dash.system.UpdateAll.status.value.running
            val count = readyCandidates().size
            updateAllBtn.visibility = if (count >= 2 || running) View.VISIBLE else View.GONE
            if (count >= 2) updateAllBtn.text = getString(R.string.st_upd_all_count, count)
            updateAllBtn.isEnabled = !running && count >= 2
        }
        refreshUpdateAll = { paintUpdateAll() }
        updateAllBtn.setOnClickListener {
            val U = app.mg4dash.system.Updater
            val A = app.mg4dash.system.AirlinkUpdater
            val All = app.mg4dash.system.UpdateAll
            if (All.running || U.state.value.busy || A.running) return@setOnClickListener
            if (app.mg4dash.system.DataUsage.updatesBlocked(this)) {
                allState.text = getString(R.string.du_updates_wait); allState.visibility = View.VISIBLE; return@setOnClickListener
            }
            val list = readyCandidates()
            if (list.size < 2) return@setOnClickListener
            lifecycleScope.launch {
                updateAllBtn.isEnabled = false
                checkBtn.isEnabled = false
                val resolved = mutableListOf<app.mg4dash.system.UpdateAll.Item>()
                var error: Exception? = null
                val ok = withContext(Dispatchers.IO) {
                    try {
                        for (c in list) {
                            val rel = c.release ?: when (c.target) {
                                app.mg4dash.system.UpdateAll.Target.RADIO -> app.mg4dash.system.RadioDashUpdater.latest(prefs.updateBeta, U.CACHE_MS)
                                app.mg4dash.system.UpdateAll.Target.LINK -> A.latest(prefs.updateBeta, U.CACHE_MS)
                                app.mg4dash.system.UpdateAll.Target.DASH -> U.latest(prefs.updateBeta, maxAgeMs = U.CACHE_MS)
                            } ?: throw IllegalStateException("missing release for ${c.name}")
                            resolved += app.mg4dash.system.UpdateAll.Item(c.target, c.name, rel)
                        }
                        true
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("Update", "update all resolve: ${e.message}")
                        error = e
                        false
                    }
                }
                if (isFinishing || isDestroyed) return@launch
                checkBtn.isEnabled = !All.running
                paintUpdateAll()
                if (!ok) {
                    allState.text = U.errorText(this@SettingsActivity, error)
                    allState.visibility = View.VISIBLE
                    return@launch
                }
                if (isFinishing || isDestroyed) return@launch
                val ordered = All.order(resolved)
                val byTarget = list.associateBy { it.target }
                val lines = ordered.mapIndexed { idx, item ->
                    val cur = byTarget[item.target]?.current.orEmpty()
                    val note = if (item.target == app.mg4dash.system.UpdateAll.Target.DASH) " " + getString(R.string.st_upd_all_dash_note) else ""
                    "${idx + 1}. ${item.name} $cur → ${item.release.version}$note"
                }.joinToString("\n")
                val totalMb = String.format(java.util.Locale.getDefault(), "%.1f", ordered.sumOf { it.release.size } / 1_000_000f)
                val msg = android.text.SpannableStringBuilder(getString(R.string.st_upd_all_size, totalMb)).apply {
                    setSpan(android.text.style.ForegroundColorSpan(color(R.color.accent_heat)), 0, length, 0)
                    append("\n\n").append(lines)
                }
                lateinit var w: AlertDialog
                w = app.mg4dash.ui.Windows.show(this@SettingsActivity, getString(R.string.st_upd_all_title, ordered.size),
                    app.mg4dash.ui.Windows.message(this@SettingsActivity, msg), widthDp = 900,
                    buttons = listOf(app.mg4dash.ui.Rows.actionButton(this@SettingsActivity, getString(R.string.st_update_install)) {
                        w.dismiss()
                        if (!All.start(this@SettingsActivity, ordered)) {
                            allState.text = getString(if (app.mg4dash.system.InstallGate.allowed(this@SettingsActivity)) R.string.st_update_busy else R.string.valet_banner_title)
                            allState.visibility = View.VISIBLE
                        }
                    }))
            }
        }
        row(upd, checkBtn, updateAllBtn)
        (upd.getChildAt(upd.childCount - 1).layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(8)
        // Global status message directly under the buttons row (each app shows its own progress bar inside its card)
        (allState.parent as? LinearLayout)?.removeView(allState)
        upd.addView(allState, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        paintUpdateAll()
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                app.mg4dash.system.UpdateAll.status.collect { s ->
                    val busy = s.running
                    checkBtn.isEnabled = !busy
                    entries.forEach { it.setEnabled(!busy) }
                    entries.forEach { it.renderBatch(s) }
                    when (s) {
                        is app.mg4dash.system.UpdateAll.Status.Idle -> {
                            allState.visibility = View.GONE
                        }
                        is app.mg4dash.system.UpdateAll.Status.Running -> {
                            allState.visibility = View.GONE
                        }
                        is app.mg4dash.system.UpdateAll.Status.Done -> {
                            allState.text = getString(R.string.st_upd_all_done)
                            allState.visibility = View.VISIBLE
                        }
                        is app.mg4dash.system.UpdateAll.Status.Failed -> {
                            allState.text = getString(R.string.st_upd_all_failed, s.item.name, s.message)
                            allState.visibility = View.VISIBLE
                        }
                    }
                    paintUpdateAll()
                }
            }
        }
        toggle(upd, R.string.st_update_auto, R.string.st_update_auto_desc, { prefs.updateAuto }) { prefs.updateAuto = it }
        toggle(upd, R.string.st_update_beta, null, { prefs.updateBeta }) { prefs.updateBeta = it }
        tab.advancedLast(upd)
        // Uninstalling MG4Dash, MG4Radio or MG4Link (19/11, #111): one button, its window explains each one
        row(upd, button(getString(R.string.un_button)) { app.mg4dash.ui.UninstallWindow.show(this) { if (!isFinishing && !isDestroyed) recreate() } }.apply { setTextColor(color(R.color.accent_danger)) })
        tab.advancedLast(upd)

        backup(tab)

        // Diagnostics: the firmware, the compatibility test, the logs, the storage, ADB. Advanced only, as a whole
        val diag = panel(tab.left, getString(R.string.st_diag))
        Rows.add(diag, Rows.row(pageContext, getString(R.string.st_compat_fw, app.mg4dash.system.Firmware.version, app.mg4dash.system.Firmware.gen.name),
            getString(if (app.mg4dash.system.Firmware.tested) R.string.st_compat_tested else R.string.st_compat_beta), null, null)
            .apply { setOnLongClickListener { sprChrgTest(); true } })   // hidden test, reserved for trials
        Rows.add(diag, Rows.row(pageContext, getString(R.string.st_compat_report), null,
            Rows.actionButton(pageContext, getString(R.string.st_compat_run)) { Thread { app.mg4dash.car.CarProps.dumpAll() }.start(); Compat.show(this) }, null))
        Rows.add(diag, Rows.row(pageContext, getString(R.string.st_log), null, Rows.chevron(pageContext)) { showLogDialog() })
        // Official releases write errors only (06/12): the whole log back on to reproduce a problem
        toggle(diag, R.string.st_log_full, R.string.st_log_full_desc, { prefs.logFull }) {
            prefs.logFull = it; Log.diskErrorsOnly = !it
            Log.i("Settings", "whole log on disk ${if (it) "on" else "off"}")
        }
        // Storage (26/11: the head unit was full): free space, cleaning now
        Rows.add(diag, Rows.row(pageContext, "", null, cleanButton(), null).also { storeText = firstText(it) })
        showStorage()
        toggle(diag, R.string.st_car_logs, R.string.st_car_logs_desc, { prefs.raw.getBoolean("clean_car_logs", true) }) {
            prefs.raw.edit().putBoolean("clean_car_logs", it).apply()
        }
        // SAIC's offline debug log kept off (#111), on by default; only on firmwares that have it
        if (app.mg4dash.system.SaicLog.available())
            toggle(diag, R.string.st_saic_log, R.string.st_saic_log_desc, { prefs.saicLogOff }) {
                prefs.saicLogOff = it
                Thread { app.mg4dash.system.SaicLog.setOff(this, it, "settings") }.start()
            }
        // ADB over the USB port at each start (as the adbutil app), off by default
        toggle(diag, R.string.st_adb_start, R.string.st_adb_start_desc, { prefs.adbAtStart }) {
            prefs.adbAtStart = it; if (it) app.mg4dash.system.AdbSwitch.enable(this, "setting turned on")
        }
        // Diagnostic only (24/11): shown in the diagnostic mode, five touches on MG4Dash's line in the updates
        if (prefs.raw.getBoolean("diag_mode", false) || prefs.energyLog)
            toggle(diag, R.string.st_energy_log, R.string.st_energy_log_desc, { prefs.energyLog }) { prefs.energyLog = it }
        tab.advanced += diag to (0 until diag.childCount).count { diag.getChildAt(it).tag == Rows.TAG_ROW }
        refreshHome()
    }

    private fun firstText(v: View): TextView? =
        if (v is android.view.ViewGroup) (0 until v.childCount).firstNotNullOfOrNull { firstText(v.getChildAt(it)) } else v as? TextView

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
        /** Tab to open (index). */
        const val EXTRA_TAB = "tab"
        const val TAB_HOME = 0
        const val TAB_LOOK = 1
        const val TAB_CAR = 2
        const val TAB_SYSTEM = 3
        /** Window to open at once: the 4G data (its alert), the speed camera alerter (its tile over another app). */
        const val EXTRA_OPEN = "open"
        const val EXTRA_FINISH_ONLY = "finish_only"
        const val OPEN_DATA = "data"
        const val OPEN_RADAR = "radar"

        private const val TAB_HEIGHT_DP = 64
        /** 24 px in the page's context: a row's summary, the notes, the counter. */
        private const val NOTE_SP = 24f / Rows.PAGE_SCALE
        private const val TAB_SP = 28f / Rows.PAGE_SCALE
        /** An update line's button shown whatever its state (install all the same, the web engine). */
        internal const val ALWAYS = "always"
        internal const val TAG_ADVANCED = "settings_advanced"
        internal const val TAG_STORAGE_LOW = "storage_low"

        /** Home Assistant's settings (24/11: a window like the others, no longer a page). */
        fun openHa(context: android.content.Context) { (context as? android.app.Activity)?.let { HaWindow.show(it) } }
    }

    /** The panel the windows' steppers go into. */
    internal var currentPanel: LinearLayout? = null

    // ── 4G data: total of the month (02/12: calendar months, a year back), by use, day by day, alert ──
    internal var dataListener: ((DataUsage.Snapshot) -> Unit)? = null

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
        radioDashListener?.let { if (app.mg4dash.system.RadioDashUpdater.listener === it) app.mg4dash.system.RadioDashUpdater.listener = null }
        radioDashListener = null
        super.onDestroy()
    }

    /** Auto mode: day / night switch also while the settings are open. */
    private var themeSig = 0
    private var builtVertical = false
    private var builtRight = false
    private var builtLocale = ""
    private var builtShortcuts = false
    private var builtDockAa: String? = null
    private var builtDockSlot = 0
    private var builtDockLongPress = true
    private var builtConnections = false
    @Volatile internal var airlinkListener: ((Boolean) -> Unit)? = null
    @Volatile internal var radioDashListener: ((Boolean) -> Unit)? = null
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
                refreshHome()
                refreshSummaries()
                Fullscreen.apply(this@SettingsActivity)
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
            themeHandler.removeCallbacks(pendingOpenRetry)
            themeHandler.removeCallbacks(recreateRetry)
            if (!app.mg4dash.ui.Themes.changing) {
                recreateQueued = true
                app.mg4dash.ui.Themes.recreateSmooth(this)
                return
            }
            themeHandler.postDelayed(recreateRetry, 120L)
            themeHandler.postDelayed(themeWatch, 5000)
            return
        }
        refreshHome()
        refreshSummaries()
        Fullscreen.apply(this)
        themeHandler.postDelayed(themeWatch, 5000)
        // 1.9.1 review: recreated during the 30 s (theme, language), the confirmation shown again over the new one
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
                .putExtra(app.mg4dash.MainActivity.EXTRA_PAGE, app.mg4dash.ui.Dock.Page.HOME.name)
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

    /**
     * Hidden test of the "SPR_CHRG" BMS property (unknown role, maybe fast charging):
     * read, write a chosen value, reread 2 s later. Everything is noted in the log.
     */
    /**
     * Hidden tests (long press on the firmware line): charge properties written directly,
     * to validate the fallback routes of old firmwares. Read, write, reread 2 s later.
     */
    private fun sprChrgTest() {
        val P = app.mg4dash.car.CarProps
        val view = TextView(this).apply { windowTextSize(20f); setTextColor(color(R.color.text_value)); setPadding(dp(24), dp(12), dp(24), dp(8)) }
        val tests = listOf(
            Triple("SPR_CHRG", P.SPR_CHRG, listOf(0, 1)),
            Triple("CHRG_CTRL", 0x2140f412, listOf(1, 2)),
            Triple("ELEC_CLCK_CTRL", 0x2140f413, listOf(1, 2)),
        )
        fun show() {
            lifecycleScope.launch {
                val vals = withContext(Dispatchers.IO) { tests.map { it.first to P.getInt(it.second) } + ("BMS_CHRG_STS" to P.getInt(0x2140f409)) + ("SP_RSN" to P.getInt(P.BMS_CHRG_SP_RSN)) }
                val s = app.mg4dash.car.CarBridge.state.value
                view.text = vals.joinToString("\n") { "${it.first} = ${it.second ?: "unreadable"}" } +
                    "\nCharge: ${app.mg4dash.car.VehicleState.chargeStatusLabel(s.chargeStatus)}"
                Log.i("SPR", "read: " + vals.joinToString { "${it.first}=${it.second}" })
            }
        }
        fun write(name: String, id: Int, value: Int) {
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) { P.setInt(id, value, name) }
                view.text = "$name ← $value: ${if (ok) "sent" else "refused"}, reading back…"
                kotlinx.coroutines.delay(2_000); show()
            }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(view)
        tests.forEach { (name, id, values) ->
            row(col, *values.map { v -> button("$name ← $v", this) { write(name, id, v) } }.toTypedArray())
        }
        row(col, button("Read again", this) { show() })
        show()
        app.mg4dash.ui.Windows.show(this, "Charge tests", ScrollView(this).apply { addView(col) })
    }

    private fun updateAvailable(current: String, newer: String): CharSequence = updateAvailableText(current, newer)

    /** Full power animation of the live Power widget: drop-down list, preview on a mini map. */
    private fun confirmReplace() {
        // #193: never the home without its safety net: the rescue of this version installed and answering first
        if (!app.mg4dash.system.Rescue.ready(this)) {
            Log.w("Valet", "replacing SAIC home refused: MG4Dash Rescue ${app.mg4dash.system.Rescue.installedVersion(this)} not ready (${app.mg4dash.system.Rescue.installError(this)})")
            app.mg4dash.system.Rescue.prepare(this)
            // 1.9.1 review: a rescue that cannot be installed must not keep MG4Dash off for good: after a while the
            // driver may go on without it, warned of what is lost
            if (app.mg4dash.system.Rescue.refused(this)) {
                app.mg4dash.ui.Windows.confirm(this, getString(R.string.st_replace_no_rescue_title),
                    app.mg4dash.system.Rescue.refusalText(this) + "\n\n" + getString(R.string.st_replace_no_rescue_msg),
                    getString(R.string.st_replace_anyway), danger = true) {
                    Log.w("Valet", "replacing SAIC home without MG4Dash Rescue, the driver warned")
                    replaceNow()
                }
            } else app.mg4dash.ui.Toasts.show(this, app.mg4dash.system.Rescue.refusalText(this), long = true)
            return
        }
        app.mg4dash.system.Rescue.refusalsDone(this)
        app.mg4dash.ui.Windows.confirm(this, getString(R.string.st_replace), getString(R.string.st_replace_msg), getString(R.string.st_replace_btn), danger = false) { replaceNow() }
    }

    private fun replaceNow() {
        val ok = HomeSwitcher.replaceStock(this)
        Log.i("Valet", "replacing SAIC home → $ok")
        // #196: confirmed by a touch within 30 s, or the rescue puts SAIC home back
        if (ok) { app.mg4dash.system.HomeConfirm.start(this); app.mg4dash.system.HomeConfirm.show(this) }
        app.mg4dash.ui.ShortcutsPanel.GlobalStrip.update(this)
        refreshHome(); toastState(ok)
    }

    private fun confirmValet() {
        app.mg4dash.ui.Windows.confirm(this, getString(R.string.st_valet), getString(R.string.st_valet_msg), getString(R.string.activate), danger = false) {
            val ok = HomeSwitcher.switchToStock(this)
            // Phone connection cut by a long press: restored for the dealership
            app.mg4dash.system.ConnectionToggle.restore(this)
            Log.i("Valet", "Maintenance mode → $ok")
            app.mg4dash.ui.ShortcutsPanel.GlobalStrip.update(this)
            refreshHome(); toastState(ok)
            // From now on nothing but the three-finger gesture (19/11): restarted in its light form
            if (ok) app.mg4dash.system.Maintenance.restartLight(this)
        }
    }

    private fun toastState(ok: Boolean) {
        app.mg4dash.ui.Toasts.show(this, getString(if (ok) R.string.st_home_changed else R.string.st_failed))
    }

    private fun refreshHome() {
        if (!::homeState.isInitialized) return
        val cur = HomeSwitcher.currentHome(this)
        homeState.text = getString(R.string.st_current_home, when (cur) {
            HomeSwitcher.STOCK -> getString(R.string.st_home_stock)
            HomeSwitcher.ours(this) -> "MG4Dash"
            null -> getString(R.string.st_home_none)
            else -> cur.flattenToShortString()
        })
    }

    private fun showLogDialog() = showLogDialogUi()

    /** The log window shown (renders of the mockups). */
    internal var logDialog: AlertDialog? = null

    /** Until a style is chosen it follows the home (Soft on Simple): drawn again at once. */
    private fun followHome() {
        if (prefs.softStyle != Soft.on(this) || (prefs.homeStyle == 1) != builtSimple) onThemeChanged()
        else app.mg4dash.ui.Themes.publish(this)
    }
    /** The Simple home chosen when this screen was built: its own rows, the bar on the side. */
    private var builtSimple = false

    internal fun onThemeChanged() {
        app.mg4dash.ui.Themes.publish(this)
        recreate()
    }

    private fun colorGrid(colors: IntArray, selected: Int, title: String, onPick: (Int) -> Unit) = colorGridUi(colors, selected, title, onPick)

    // ── Petites briques d'UI ──

    /** Entry of a text (address, masked token) or a number. */
    private fun ask(title: String, initial: String, secret: Boolean, number: Boolean = false, onOk: (String) -> Unit) =
        app.mg4dash.ui.Ask.show(this, title, initial, secret, number, onOk = onOk)

    /** Settings › Home › Cards offered: a box per card, all ticked at first; half of them in each column. */
    private fun cardsOffered() {
        // By their names, accents sorted with their letter (Énergie with E), in three columns (24/11)
        val collator = java.text.Collator.getInstance(resources.configuration.locales[0]).apply { strength = java.text.Collator.PRIMARY }
        val cards = app.mg4dash.ui.HomeSlots.Card.entries.sortedWith { x, y -> collator.compare(getString(x.label), getString(y.label)) }
        val popup = app.mg4dash.ui.OptionsPopup(this, getString(R.string.st_cards_offered).trimEnd('…', '.', ' '), R.drawable.ic_apps)
            .note(getString(R.string.st_cards_offered_note))
        val per = (cards.size + 2) / 3
        cards.forEachIndexed { i, card ->
            if (i > 0 && i % per == 0) popup.column()
            popup.check(getString(card.label), { card.id !in prefs.cardsOff }) { on ->
                prefs.cardsOff = if (on) prefs.cardsOff - card.id else prefs.cardsOff + card.id
            }
        }
        popup.show()
    }

    internal class SettingsPanel(heading: TextView) : LinearLayout(heading.context) {
        val label = heading
        init { addView(heading) }
    }

    internal fun panel(parent: LinearLayout, title: String): SettingsPanel {
        val heading = Rows.header(pageContext, title).apply { setPadding(0, 0, 0, 0) }
        val p = SettingsPanel(heading).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_panel)
            elevation = 6f * resources.displayMetrics.density   // marked as a panel for the outline style (#40)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        parent.addView(p, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        return p
    }

    internal fun text(parent: LinearLayout, value: String, colorRes: Int): TextView =
        TextView(pageContext).apply {
            text = value; setTextColor(color(colorRes)); windowTextSize(app.mg4dash.ui.Rows.SUB_SP)
            setPadding(0, dp(6), 0, dp(2))
        }.also { parent.addView(it) }

    internal fun explain(panel: SettingsPanel, title: Int, detail: CharSequence, captionParent: LinearLayout = panel) {
        val help = Rows.Help(this, getString(title), detail, pageContext)
        panel.removeView(panel.label)
        panel.addView(help.heading(panel.label), 0)
        captionParent.addView(help.caption(topDp = 6, bottomDp = 2), LinearLayout.LayoutParams(-1, -2))
    }

    internal fun button(label: String, viewContext: Context = pageContext, onClick: () -> Unit): Button =
        Button(viewContext).apply {
            // White text on every button, the close one too: no accent colour in the settings (#98)
            text = label; isAllCaps = false; setTextColor(color(R.color.text_value)); windowTextSize(app.mg4dash.ui.Rows.BUTTON_SP)
            setBackgroundResource(R.drawable.bg_button); minHeight = dp(app.mg4dash.ui.Rows.CONTROL_DP); setPadding(dp(20), dp(6), dp(20), dp(6))
            stateListAnimator = null; elevation = 0f   // no relief or shadow (Material style), like the other buttons
            setOnClickListener { onClick() }
        }

    /**
     * Yes / no option on one line: label (the ": %1$s" of the string is removed) and optional
     * description on the left, a single button on the right showing YES or NO, highlighted when the option is on.
     */
    /** Returns what is needed to repaint the button, for a choice confirmed later in a window. */
    internal fun toggle(parent: LinearLayout, labelRes: Int, descRes: Int?, get: () -> Boolean, set: (Boolean) -> Unit): () -> Unit {
        val sw = app.mg4dash.ui.SwitchView(this).apply { on = get() }
        val line = Rows.rowWithHelp(this, getString(labelRes, "").trimEnd(' ', ':', ' ', ' '), descRes?.let { getString(it) }, sw, pageContext) {
            set(!get()); sw.on = get()
        }
        app.mg4dash.ui.Rows.add(parent, line)
        return { sw.on = get() }
    }

    /** Single choice buttons: the active one is coloured, and the colour follows the choice at once. */
    /** "Label — drop-down menu" line (same menu as the card's sources). */
    internal fun dropdown(parent: LinearLayout, label: String, labels: List<String>, current: () -> Int, onPick: (Int) -> Unit): TextView {
        val drop = app.mg4dash.ui.Rows.value(pageContext, labels[current().coerceIn(0, labels.lastIndex)])
        val line = app.mg4dash.ui.Rows.row(pageContext, label, null, drop) {
            app.mg4dash.ui.SourceMenu.choose(this, drop, labels, current()) { onPick(it); drop.text = labels[it] + "  ▾" }
        }
        app.mg4dash.ui.Rows.add(parent, line)
        return drop
    }

    /** A tab in the banner: a button, tinted and outlined in the theme's colour when chosen. */
    private fun tabButton(label: String): TextView = TextView(pageContext).apply {
        fun shape(fill: Int, line: Int) = android.graphics.drawable.GradientDrawable().apply { setColor(fill); corners(this@SettingsActivity, dp(14).toFloat()); edge(this@SettingsActivity, dp(2), line) }
        val select = app.mg4dash.ui.Themes.select(this@SettingsActivity)
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected), shape(Soft.lit(this@SettingsActivity, (select and 0x00ffffff) or 0x26000000), select))
            addState(intArrayOf(android.R.attr.state_pressed), shape(color(R.color.button_pressed), color(R.color.panel_border)))
            addState(intArrayOf(), shape(Soft.idleOnPage(this@SettingsActivity), color(R.color.panel_border)))
        }
        text = label; gravity = Gravity.CENTER; maxLines = 1; setTextSize(TypedValue.COMPLEX_UNIT_SP, TAB_SP)
        minWidth = dp(164); setPadding(dp(20), 0, dp(20), 0)
        setTextColor(android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(Soft.onLit(this@SettingsActivity, color(R.color.text_value)), color(R.color.text_value))))
        isClickable = true
    }

    /**
     * A row that opens a window: its icon, its name, what is set now on one line (cut when too long), then [control].
     * Written again by [refreshSummaries] once a window closed.
     */
    private fun door(parent: LinearLayout, icon: Int?, title: String, summary: () -> String, control: View? = null, open: () -> Unit) {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; tag = Rows.TAG_ROW; minimumHeight = dp(Rows.ROW_DP)
            Rows.touchable(this); setOnClickListener { open() }
        }
        if (icon != null) line.addView(android.widget.ImageView(this).apply { setImageResource(icon); setColorFilter(app.mg4dash.ui.Themes.select(this@SettingsActivity)) },
            LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(20) })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
        texts.addView(TextView(pageContext).apply { text = title; setTextColor(color(R.color.text_value)); windowTextSize(Rows.TITLE_SP) })
        val sub = TextView(pageContext).apply {
            setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, NOTE_SP); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        texts.addView(sub)
        fun paint() { sub.text = summary() }
        summaries += ::paint; paint()
        line.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        control?.let { line.addView(it, LinearLayout.LayoutParams(-2, dp(Rows.ROW_DP))) }
        line.addView(Rows.chevron(pageContext), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(if (control == null) 20 else 4) })
        Rows.add(parent, line)
    }

    /** The same with a switch of its own, before the chevron: the rest of the row opens the window. */
    private fun switchDoor(parent: LinearLayout, icon: Int?, title: String, summary: () -> String, get: () -> Boolean, set: (Boolean) -> Unit, open: () -> Unit) {
        val sw = app.mg4dash.ui.SwitchView(this).apply { on = get() }
        // A touch area wider than the switch and as high as the row: a near miss does not open the window
        val area = android.widget.FrameLayout(this).apply {
            setPadding(dp(16), 0, dp(16), 0); Rows.touchable(this); contentDescription = title
            addView(sw, android.widget.FrameLayout.LayoutParams(sw.layoutParams.width, sw.layoutParams.height, Gravity.CENTER))
            setOnClickListener { set(!get()); sw.on = get() }
        }
        summaries += { sw.on = get() }
        door(parent, icon, title, summary, area, open)
    }

    internal fun choiceButtons(labels: List<String>, current: () -> Int, onPick: (Int) -> Unit): Array<Button> {
        lateinit var buttons: List<Button>
        fun paint() = buttons.forEachIndexed { i, btn ->
            btn.isSelected = i == current()
        }
        // Same style as the tabs (chips): text in the selection colour when chosen
        buttons = labels.mapIndexed { i, l -> button(l) { onPick(i); paint() }.apply {
            setBackgroundResource(R.drawable.bg_chip)
            setTextColor(androidx.core.content.ContextCompat.getColorStateList(this@SettingsActivity, R.color.chip_text))
            typeface = app.mg4dash.ui.Fonts.medium; titleSpacing = 0.04f
        } }
        paint()
        return buttons.toTypedArray()
    }

    internal fun row(parent: LinearLayout, vararg views: View) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        views.forEachIndexed { i, v ->
            r.addView(v, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = dp(10) })
        }
        parent.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    internal fun color(res: Int) = app.mg4dash.ui.Themes.color(this, res)
    internal fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
