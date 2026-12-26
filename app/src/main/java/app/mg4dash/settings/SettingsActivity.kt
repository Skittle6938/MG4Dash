package app.mg4dash.settings

import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.titleSpacing
import app.mg4dash.ui.windowTextSize
import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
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
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.system.DataUsage
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.weather.WeatherRepo
import app.mg4dash.ui.Fullscreen
import app.mg4dash.ui.Rows
import java.util.Locale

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


    private lateinit var prefs: Prefs
    private lateinit var homeState: TextView

    // Only the settings page uses larger type. Dialogs are still built from this activity.
    private val pageContext: Context by lazy { app.mg4dash.ui.Themes.themed(this, big = false, fontScale = 1.3f) }


    /** One tab: its button, its page in two columns, and what it shows in Advanced only. */
    private class Tab(val chip: TextView, val page: View, val body: LinearLayout, val left: LinearLayout, val right: LinearLayout) {
        var built = false
        /** Views shown in Advanced only, with the number of settings they hold. */
        val advanced = mutableListOf<Pair<View, Int>>()
        /** Shown in Advanced only: the last row added to [group]. */
        fun advancedLast(group: LinearLayout) { advanced += group.getChildAt(group.childCount - 1) to 1 }
    }
    private val tabs = mutableListOf<Tab>()
    private var shownTab = 0
    private lateinit var hiddenCount: TextView
    private var activeDataDialog: AlertDialog? = null
    private var activeRadarPopup: app.mg4dash.ui.OptionsPopup? = null
    private var pendingOpen: String? = null
    private var recreateQueued = false
    private val pendingOpenRetry = Runnable { consumePendingOpen() }

    /** The summaries of the rows that open a window, written again once a window closed. */
    private val summaries = mutableListOf<() -> Unit>()
    private fun refreshSummaries() = summaries.forEach { it() }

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
                    } catch (e: Exception) {
                        Log.w("Update", "update all resolve: ${e.message}")
                        error = e
                        false
                    }
                }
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
    private fun diagTouches(line: View) {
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

    private data class UpdateCandidate(
        val target: app.mg4dash.system.UpdateAll.Target,
        val name: String,
        val current: String,
        val version: String,
        val release: app.mg4dash.system.Updater.Release?,
    )
    private class UpdateEntry(
        val check: () -> Unit,
        val candidate: () -> UpdateCandidate?,
        val setEnabled: (Boolean) -> Unit,
        val renderBatch: (app.mg4dash.system.UpdateAll.Status) -> Unit = {},
    )

    private fun withVersion(version: String?, text: String): String =
        if (version.isNullOrBlank()) text else "$version · $text"

    private fun applyBatchItem(
        row: UpdateRow,
        version: String?,
        itemState: app.mg4dash.system.UpdateAll.ItemState?,
        installingRes: Int,
        onDone: () -> Unit,
    ) {
        when (itemState) {
            null -> {}
            app.mg4dash.system.UpdateAll.ItemState.Queued -> {
                row.state.text = withVersion(version, getString(R.string.st_upd_queued))
                row.bar.visibility = View.GONE
            }
            is app.mg4dash.system.UpdateAll.ItemState.Downloading -> {
                row.state.text = withVersion(version, getString(R.string.st_update_downloading, itemState.pct))
                row.bar.visibility = View.VISIBLE
                row.bar.isIndeterminate = false
                row.bar.progress = itemState.pct
            }
            app.mg4dash.system.UpdateAll.ItemState.Downloaded -> {
                row.state.text = withVersion(version, getString(R.string.st_upd_downloaded))
                row.bar.visibility = View.VISIBLE
                row.bar.isIndeterminate = false
                row.bar.progress = 100
            }
            app.mg4dash.system.UpdateAll.ItemState.Installing -> {
                row.state.text = withVersion(version, getString(installingRes))
                row.bar.visibility = View.VISIBLE
                row.bar.isIndeterminate = true
            }
            app.mg4dash.system.UpdateAll.ItemState.Done -> {
                row.bar.visibility = View.GONE
                onDone()
            }
            is app.mg4dash.system.UpdateAll.ItemState.Failed -> {
                row.bar.visibility = View.GONE
                row.state.text = withVersion(version, itemState.message)
            }
        }
    }

    private fun applyBatchFailedItem(
        row: UpdateRow,
        version: String?,
        itemState: app.mg4dash.system.UpdateAll.ItemState?,
        onDone: () -> Unit,
        onRestore: () -> Unit,
    ) {
        when (itemState) {
            null -> {}
            is app.mg4dash.system.UpdateAll.ItemState.Failed -> {
                row.bar.visibility = View.GONE
                row.state.text = withVersion(version, itemState.message)
            }
            app.mg4dash.system.UpdateAll.ItemState.Done -> {
                row.bar.visibility = View.GONE
                onDone()
            }
            else -> {
                row.bar.visibility = View.GONE
                onRestore()
            }
        }
    }

    /** MG4Dash's own line; returns its handle. */
    private fun dashUpdate(upd: LinearLayout, onUpdateChanged: () -> Unit = {}): UpdateEntry {
        val appNew = prefs.raw.getString("upd_new_app", null)?.takeIf { app.mg4dash.system.Updater.isNewer(it) }
        val checked = prefs.raw.getLong("upd_checked_at", 0L) > 0L
        val row = updateLine(upd, "MG4Dash", when {
            appNew != null -> updateAvailable(BuildConfig.VERSION_NAME, appNew)
            checked -> getString(R.string.st_upd_current, BuildConfig.VERSION_NAME)
            else -> BuildConfig.VERSION_NAME
        }, appNew)
        val updState = row.state
        val updButton = row.button
        val updBar = row.bar
        diagTouches(row.card)
        val U = app.mg4dash.system.Updater
        var externalEnabled = true
        var activeVersion: String? = null
        var found: app.mg4dash.system.Updater.Release? = null
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                U.state.collect { s ->
                    if (app.mg4dash.system.UpdateAll.status.value.running) return@collect
                    U.stateText(this@SettingsActivity, s)?.let { txt ->
                        updState.text = if (s.busy) withVersion(
                            activeVersion ?: found?.version ?: prefs.raw.getString("upd_new_app", null)?.takeIf { U.isNewer(it) },
                            txt,
                        ) else txt
                    }
                    updBar.visibility = if (s.busy) View.VISIBLE else View.GONE
                    updBar.isIndeterminate = s !is app.mg4dash.system.Updater.State.Downloading
                    if (s is app.mg4dash.system.Updater.State.Downloading) updBar.progress = s.pct
                    // Greyed while it runs; Try again after a failure
                    updButton.isEnabled = externalEnabled && !s.busy
                    if (s is app.mg4dash.system.Updater.State.Failed) { updButton.text = getString(R.string.upd_try_again); updButton.visibility = View.VISIBLE }
                }
            }
        }
        fun install(r: app.mg4dash.system.Updater.Release) {
            activeVersion = r.version
            if (!U.start(this, r)) updState.text = getString(if (app.mg4dash.system.InstallGate.allowed(this)) R.string.st_update_busy else R.string.st_update_error)
        }
        /** Release notes and Install, for a newer version. */
        fun offer(newer: app.mg4dash.system.Updater.Release) {
            val notes = ScrollView(this).apply {
                setPadding(dp(24), dp(8), dp(24), 0)
                addView(LinearLayout(this@SettingsActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    // Download size and advised connection, in orange and before the notes
                    addView(TextView(this@SettingsActivity).apply {
                        text = U.dataWarning(this@SettingsActivity, newer); windowTextSize(20f)
                        setTextColor(color(R.color.accent_heat)); setPadding(0, 0, 0, dp(10))
                    })
                    addView(TextView(this@SettingsActivity).apply {
                        text = U.plainNotes(newer.notes); windowTextSize(20f)
                        setTextColor(color(R.color.text_value)); setLineSpacing(0f, 1.15f)
                    })
                })
            }
            lateinit var w: AlertDialog
            w = app.mg4dash.ui.Windows.show(this, getString(R.string.st_update_available, BuildConfig.VERSION_NAME, newer.version), notes,
                widthDp = 1100, buttons = listOf(app.mg4dash.ui.Rows.actionButton(this, getString(R.string.st_update_install)) { w.dismiss(); install(newer) }))
        }
        fun check(offerIt: Boolean) {
            if (U.state.value.busy) return
            U.forget()
            if (app.mg4dash.system.DataUsage.updatesBlocked(this)) { updState.text = getString(R.string.du_updates_wait); return }
            updState.text = getString(R.string.st_update_checking)
            lifecycleScope.launch {
                var failed = false
                var error: Exception? = null
                // Updates on Wi-Fi only: one more try a moment later before an error (02/12: the Wi-Fi just joined)
                fun once(): app.mg4dash.system.Updater.Release? = U.latest(prefs.updateBeta, maxAgeMs = U.MANUAL_CACHE_MS)
                val r = withContext(Dispatchers.IO) { try { try { once() } catch (first: Exception) {
                    if (!U.retryCheck(DataUsage.updatesWifiOnly(this@SettingsActivity))) throw first
                    Log.i("Update", "check failed (${first.message}), Wi-Fi only: once more in ${U.RETRY_MS / 1000} s")
                    Thread.sleep(U.RETRY_MS); once()
                } } catch (e: Exception) {
                    // "No internet" only when Android has no working network either; otherwise GitHub was not reached (02/12)
                    Log.w("Update", "${e.message}"); failed = true; error = e; null } }
                val newer = r?.takeIf { U.isNewer(it.version) }
                found = newer
                if (!failed) app.mg4dash.ui.UpdatePrompt.remember(this@SettingsActivity, app = r?.version)
                if (newer != null) updButton.text = getString(R.string.st_update_install)
                updState.text = when {
                    failed -> U.errorText(this@SettingsActivity, error)
                    newer != null -> updateAvailable(BuildConfig.VERSION_NAME, r.version)
                    else -> getString(R.string.st_upd_current, BuildConfig.VERSION_NAME)
                }
                onUpdateChanged()
                if (offerIt && newer != null && !isFinishing) offer(newer)
            }
        }
        updButton.setOnClickListener {
            // After a failure: the same release again, at once, if it is still newer; otherwise a new check (02/12:
            // an old failure stayed on the line and "Try again" never checked GitHub)
            U.retries(U.state.value)?.let { install(it); return@setOnClickListener }
            found?.let { offer(it) } ?: check(offerIt = true)
        }
        return UpdateEntry(
            check = { check(offerIt = false) },
            candidate = {
                val rel = found?.takeIf { U.isNewer(it.version) }
                val ver = rel?.version ?: prefs.raw.getString("upd_new_app", null)?.takeIf { U.isNewer(it) }
                ver?.let { UpdateCandidate(app.mg4dash.system.UpdateAll.Target.DASH, "MG4Dash", BuildConfig.VERSION_NAME, it, rel) }
            },
            setEnabled = { en -> externalEnabled = en; updButton.isEnabled = en && !U.state.value.busy },
            renderBatch = { st ->
                val restoreDash = {
                    val newer = found?.version ?: prefs.raw.getString("upd_new_app", null)?.takeIf { U.isNewer(it) }
                    updState.text = when {
                        newer != null -> updateAvailable(BuildConfig.VERSION_NAME, newer)
                        prefs.raw.getLong("upd_checked_at", 0L) > 0L -> getString(R.string.st_upd_current, BuildConfig.VERSION_NAME)
                        else -> BuildConfig.VERSION_NAME
                    }
                }
                when (st) {
                    is app.mg4dash.system.UpdateAll.Status.Running -> applyBatchItem(
                        row,
                        st.versions[app.mg4dash.system.UpdateAll.Target.DASH],
                        st.items[app.mg4dash.system.UpdateAll.Target.DASH],
                        R.string.st_update_installing,
                    ) {
                        updState.text = getString(R.string.st_upd_current, BuildConfig.VERSION_NAME)
                    }
                    is app.mg4dash.system.UpdateAll.Status.Failed -> applyBatchFailedItem(
                        row,
                        st.versions[app.mg4dash.system.UpdateAll.Target.DASH],
                        st.items[app.mg4dash.system.UpdateAll.Target.DASH],
                        onDone = { updState.text = getString(R.string.st_upd_current, BuildConfig.VERSION_NAME) },
                        onRestore = restoreDash,
                    )
                    is app.mg4dash.system.UpdateAll.Status.Done -> {
                        updBar.visibility = View.GONE
                        updState.text = getString(R.string.st_upd_current, BuildConfig.VERSION_NAME)
                    }
                    is app.mg4dash.system.UpdateAll.Status.Idle -> {}
                }
            },
        )
    }

    // ── Settings backup on the USB stick (#129) ──
    private fun backup(tab: Tab) {
        val bk = panel(tab.right, getString(R.string.bk_title))
        explain(bk, R.string.bk_title, getString(R.string.bk_desc))
        val bkStatus = text(bk, "", R.color.text_value).apply { visibility = View.GONE }
        fun bkSay(s: String) { bkStatus.text = s; bkStatus.visibility = View.VISIBLE }
        val bkSave = button(getString(R.string.bk_save)) {}.apply { isEnabled = false; setTextColor(color(R.color.text_disabled)) }
        val bkRestore = button(getString(R.string.bk_restore)) {}.apply { isEnabled = false; setTextColor(color(R.color.text_disabled)) }
        row(bk, bkSave, bkRestore)
        toggle(bk, R.string.bk_history, R.string.bk_history_desc, { prefs.raw.getBoolean("backup_history", true) }) { prefs.raw.edit().putBoolean("backup_history", it).apply() }
        tab.advancedLast(bk)
        toggle(bk, R.string.bk_token, R.string.bk_token_desc, { prefs.raw.getBoolean("backup_token", false) }) { prefs.raw.edit().putBoolean("backup_token", it).apply() }
        tab.advancedLast(bk)
        // The status line under the options
        (bkStatus.parent as LinearLayout).removeView(bkStatus); bk.addView(bkStatus)
        fun applyBk(stick: Boolean) {
            listOf(bkSave, bkRestore).forEach { it.isEnabled = stick; it.setTextColor(color(if (stick) R.color.text_value else R.color.text_disabled)) }
            if (!stick && bkStatus.visibility != View.VISIBLE) bkSay(getString(R.string.bk_no_usb))
            else if (stick && bkStatus.text == getString(R.string.bk_no_usb)) bkStatus.visibility = View.GONE
        }
        fun paintBk() {
            if (BuildConfig.MOCK) {
                applyBk(app.mg4dash.system.UsbExport.stick(this) != null)
                return
            }
            val appCtx = applicationContext
            lifecycleScope.launch {
                val stick = withContext(Dispatchers.IO) { app.mg4dash.system.UsbExport.stick(appCtx) != null }
                if (!isFinishing && !isDestroyed) applyBk(stick)
            }
        }
        paintBk()
        bk.viewTreeObserver.addOnWindowFocusChangeListener { if (it) paintBk() }
        bkSave.setOnClickListener {
            val o = app.mg4dash.system.SettingsBackup.Options(prefs.raw.getBoolean("backup_history", true), prefs.raw.getBoolean("backup_token", false))
            bkSave.isEnabled = false
            Thread {
                val w = try { app.mg4dash.system.SettingsBackup.save(this, o, BuildConfig.VERSION_NAME) } catch (e: Exception) { Log.w("Backup", "save: ${e.message}"); null }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    bkSave.isEnabled = true
                    when {
                        w == null -> { bkSay(getString(R.string.bk_failed)); paintBk() }
                        w.internal -> bkSay(getString(R.string.usb_saved_internal, w.path))
                        else -> bkSay(getString(R.string.bk_saved, w.path))
                    }
                }
            }.start()
        }
        bkRestore.setOnClickListener {
            val found = app.mg4dash.system.SettingsBackup.find(this)
            if (found.isEmpty()) { bkSay(getString(R.string.bk_none)); return@setOnClickListener }
            val df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.LONG, java.text.DateFormat.SHORT)
            val items = found.map { f ->
                listOf(df.format(java.util.Date(f.created)), f.version.ifEmpty { "?" },
                    (if (f.profiles == 1) getString(R.string.bk_profile_one) else getString(R.string.bk_profiles, f.profiles)),
                    getString(if (f.history) R.string.bk_with_history else R.string.bk_settings_only),
                    android.text.format.Formatter.formatShortFileSize(this, f.file.length())).joinToString("  ·  ")
            }.toTypedArray()
            app.mg4dash.ui.Windows.pick(this, getString(R.string.bk_list_title), items.toList()) { chosen ->
                val f = found[chosen]
                val msg = getString(R.string.bk_confirm, df.format(java.util.Date(f.created))) +
                    (if (!f.haToken) "\n\n" + getString(R.string.bk_confirm_token) else "")
                app.mg4dash.ui.Windows.confirm(this, getString(R.string.bk_confirm_title), msg, getString(R.string.bk_confirm_ok), danger = false) {
                    val ok = try { app.mg4dash.system.SettingsBackup.restore(this, org.json.JSONObject(f.file.readText())) } catch (e: Exception) { Log.w("Backup", "restore: ${e.message}"); false }
                    if (ok) app.mg4dash.system.SettingsBackup.restart(this) else bkSay(getString(R.string.bk_unreadable))
                }
            }
        }
    }

    /** The car's 4G data: the months, the days, the alert, the reset (24/11, once a tab). */
    private fun dataWindow() {
        val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cols.addView(l, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        cols.addView(r, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        val live = dataTab(l, r)
        activeDataDialog?.dismiss()
        var dlg: AlertDialog? = null
        dlg = app.mg4dash.ui.Windows.show(this, getString(R.string.du_tab), cols, widthDp = 1760, onDismiss = {
            DataUsage.unlisten(live)
            if (dataListener === live) dataListener = null
            if (activeDataDialog === dlg) activeDataDialog = null
            if (!isFinishing && !isDestroyed) refreshSummaries()
        })
        activeDataDialog = dlg
    }

    /** The windows: the close when leaving the car, and the travel time of those without a sensor (28/11, once a tab). */
    private fun windowsWindow() {
        lateinit var d: AlertDialog
        val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // A calibration changes the buttons and the times: the window built again
        windowsTab(l, r) { if (!isFinishing) { d.dismiss(); windowsWindow() } }
        val two = r.childCount > 0
        cols.addView(l, LinearLayout.LayoutParams(0, -2, if (two) 0.84f else 1f).apply { if (two) rightMargin = dp(8) })
        if (two) cols.addView(r, LinearLayout.LayoutParams(0, -2, 1.16f).apply { leftMargin = dp(8) })
        d = app.mg4dash.ui.Windows.show(this, getString(R.string.st_tab_windows), cols, widthDp = if (two) 1760 else 1000, onDismiss = { refreshSummaries() })
    }

    /** The startup sound's file, its test and its volume. */
    private fun soundWindow() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        soundSetting(box)
        app.mg4dash.ui.Windows.show(this, getString(R.string.st_sound_boot_trigger), box, R.drawable.ic_music, onDismiss = {
            app.mg4dash.sound.SoundTrigger.stop(this); refreshSummaries()
        })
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
        private const val ALWAYS = "always"
        internal const val TAG_ADVANCED = "settings_advanced"
        internal const val TAG_STORAGE_LOW = "storage_low"

        /** Home Assistant's settings (24/11: a window like the others, no longer a page). */
        fun openHa(context: android.content.Context) { (context as? android.app.Activity)?.let { HaWindow.show(it) } }
    }

    // ── Windows (28/11): the automatic close when leaving the car (WinClose's logic) and the windows' travel time ──
    private fun windowsTab(left: LinearLayout, right: LinearLayout, rebuild: () -> Unit) {
        val W = app.mg4dash.car.WindowAutoClose
        val T = app.mg4dash.car.WindowAutoCloseTrigger
        fun s() = W.settings(this)
        fun set(f: (app.mg4dash.car.WindowAutoClose.Settings) -> app.mg4dash.car.WindowAutoClose.Settings) = W.save(this, f(s()))
        fun stepper(label: String, desc: String?, min: Int, max: Int, step: Int, unit: String, get: () -> Int, put: (Int) -> Unit) {
            val st = app.mg4dash.ui.Stepper(this, min, max, step = { _, _ -> step }, label = { "$it $unit" }, typedTitle = label,
                viewContext = pageContext, get = get, set = put)
            // Lined up with the steppers followed by a switch (84 dp and its 20 dp gap)
            st.view.setPadding(0, 0, dp(Rows.SWITCH_WIDTH_DP + 20), 0)
            app.mg4dash.ui.Rows.add(currentPanel!!, app.mg4dash.ui.Rows.row(pageContext, label, desc, st.view, null))
        }
        val auto = panel(left, getString(R.string.wc_panel_auto)); currentPanel = auto
        toggle(auto, R.string.wc_enable, R.string.wc_enable_desc, { s().enabled }) { v -> set { it.copy(enabled = v) } }
        explain(auto, R.string.wc_panel_auto, getString(R.string.wc_arm))
        // Each switch with its value on one line (30/11: denser and clearer); the value dimmed while it is off
        fun switchedStepper(labelRes: Int, descRes: Int?, on: () -> Boolean, setOn: (Boolean) -> Unit, st: app.mg4dash.ui.Stepper) {
            val sw = app.mg4dash.ui.SwitchView(this).apply { this.on = on() }
            val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            controls.addView(st.view)
            controls.addView(sw, LinearLayout.LayoutParams(sw.layoutParams).apply { leftMargin = dp(20) })
            fun dim() { st.view.alpha = if (on()) 1f else 0.4f }
            dim()
            Rows.add(auto, Rows.rowWithHelp(this, getString(labelRes), descRes?.let { getString(it) }, controls, pageContext) {
                setOn(!on()); sw.on = on(); dim()
            })
        }
        fun stepperOf(title: String, min: Int, max: Int, step: Int, unit: String?, get: () -> Int, put: (Int) -> Unit) =
            app.mg4dash.ui.Stepper(this, min, max, step = { _, _ -> step }, label = { if (unit == null) getString(R.string.cc_min, it) else "$it $unit" }, typedTitle = title, viewContext = pageContext, get = get, set = put)
        switchedStepper(R.string.wc_speed, null, { s().speedOn }, { v -> set { it.copy(speedOn = v) } },
            stepperOf(getString(R.string.wc_speed), T.SPEED_MIN_KMH, T.SPEED_MAX_KMH, 5, "km/h", { s().speedKmh }) { v -> set { it.copy(speedKmh = v) } })
        switchedStepper(R.string.wc_time, null, { s().timeOn }, { v -> set { it.copy(timeOn = v) } },
            stepperOf(getString(R.string.wc_time), T.TIME_MIN_MIN, T.TIME_MAX_MIN, 1, null, { s().timeMin }) { v -> set { it.copy(timeMin = v) } })
        toggle(auto, R.string.wc_both, R.string.wc_both_desc, { s().both }) { v -> set { it.copy(both = v) } }
        stepper(getString(R.string.wc_delay), null, T.DELAY_MIN_S, T.DELAY_MAX_S, 1, "s", { s().delayS }) { v -> set { it.copy(delayS = v) } }
        // The beep and its volume, heard at each change (28/11)
        switchedStepper(R.string.wc_beep, R.string.wc_beep_desc, { s().beep }, { v -> set { it.copy(beep = v) } },
            stepperOf(getString(R.string.wc_beep_volume), W.VOLUME_MIN, W.VOLUME_MAX, W.VOLUME_STEP, "%", { s().beepVolume }) { v ->
                set { it.copy(beepVolume = v) }; W.beep(v)
            })
        val lastText = W.last(this)?.let { (r, at) ->
            val time = android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(at))
            val day = android.text.format.DateFormat.getMediumDateFormat(this).format(java.util.Date(at))
            getString(when (r) {
                app.mg4dash.car.WindowAutoClose.Result.DONE -> R.string.wc_last_done
                app.mg4dash.car.WindowAutoClose.Result.PARTIAL -> R.string.wc_last_partial
                app.mg4dash.car.WindowAutoClose.Result.CANCELLED -> R.string.wc_last_cancelled
            }, "$day $time")
        } ?: getString(R.string.wc_last_none)
        app.mg4dash.ui.Rows.add(auto, app.mg4dash.ui.Rows.row(pageContext, getString(R.string.wc_last), lastText, null, null))

        // MG4Control's own close would fight this one
        if (runCatching { packageManager.getPackageInfo("com.mg4.control", 0) }.isSuccess) text(auto, getString(R.string.wc_mg4control), R.color.accent_heat)
        // Each window without a sensor timed by the user (29/11, after MG4Control): its times replace the travel time
        if (app.mg4dash.car.CarWindows.available) {
            val cal = panel(right, getString(R.string.wcal_panel))
            explain(cal, R.string.wcal_panel, getString(R.string.wcal_desc) + "\n\n" + getString(R.string.wc_sensor_note))
            text(cal, getString(R.string.wc_sensor_short), R.color.text_sub)
            // Each window on one line (30/11, #156): its name, its down and up times (5 s, or calibrated, set by hand
            // by 0.1 s) under the two column headings, and its Calibrate / Recalibrate button at the end
            val step = app.mg4dash.car.CarWindows.CAL_STEP_MS
            val gap = dp(16)
            // The button column as wide as the longer of its two words in this language, so the columns line up
            val buttonW = listOf(R.string.wcal_calibrate, R.string.wcal_recalibrate).maxOf { id ->
                app.mg4dash.ui.Rows.actionButton(pageContext, getString(id)) {}.apply { measure(0, 0) }.measuredWidth
            }
            fun stepperFor(w: app.mg4dash.car.CarWindows.Win, name: Int, open: Boolean, way: Int) = app.mg4dash.ui.Stepper(this,
                (app.mg4dash.car.CarWindows.CAL_MIN_MS / step).toInt(), (app.mg4dash.car.CarWindows.CAL_MAX_MS / step).toInt(),
                label = { String.format(java.util.Locale.getDefault(), "%.1f s", it / 10f) }, typedTitle = "${getString(name)} · ${getString(way)}",
                parse = { t -> t.trim().removeSuffix("s").trim().replace(',', '.').toFloatOrNull()?.let { Math.round(it * 10) } },
                valueMinDp = 106, viewContext = pageContext,
                get = { Math.round(app.mg4dash.car.CarWindows.courseFor(w, open, this) / step.toFloat()) },
                set = { app.mg4dash.car.CarWindows.setTime(this, w, open, it * step) })
            // The steppers' width: − value + (56 + 6 + value + 6 + 56), the value wide enough for a two-digit duration
            val stepperW = stepperFor(WindowCalibration.WINDOWS[0].first, WindowCalibration.WINDOWS[0].second, true, R.string.wcal_down)
                .view.apply { measure(0, 0) }.measuredWidth
            // The headings, once, centred over their columns
            val heads = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; tag = "wcal_heads"; setPadding(0, dp(10), 0, 0) }
            heads.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            for (way in listOf(R.string.wcal_down, R.string.wcal_up)) heads.addView(TextView(pageContext).apply {
                text = getString(way); gravity = Gravity.CENTER; setTextColor(color(R.color.text_title))
                windowTextSize(app.mg4dash.ui.Rows.HEADER_SP)
            }, LinearLayout.LayoutParams(stepperW, -2).apply { leftMargin = gap })
            heads.addView(View(this), LinearLayout.LayoutParams(buttonW, 1).apply { leftMargin = gap })
            cal.addView(heads, LinearLayout.LayoutParams(-1, -2))
            WindowCalibration.WINDOWS.forEach { (w, name) ->
                val line = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; tag = "wcal_line"
                    minimumHeight = dp(app.mg4dash.ui.Rows.ROW_DP); setPadding(0, dp(8), 0, dp(8))
                }
                // A long name goes on two lines rather than pushing the rest
                line.addView(TextView(pageContext).apply {
                    text = getString(name); setTextColor(color(R.color.text_value)); windowTextSize(20f); maxLines = 2
                }, LinearLayout.LayoutParams(0, -2, 1f))
                for ((open, way) in listOf(true to R.string.wcal_down, false to R.string.wcal_up))
                    line.addView(stepperFor(w, name, open, way).view, LinearLayout.LayoutParams(stepperW, -2).apply { leftMargin = gap })
                val label = if (app.mg4dash.car.CarWindows.calibration(w, this) != null) R.string.wcal_recalibrate else R.string.wcal_calibrate
                line.addView(app.mg4dash.ui.Rows.actionButton(pageContext, getString(label)) { WindowCalibration.show(this, w, getString(name)) { rebuild() } },
                    LinearLayout.LayoutParams(buttonW, -2).apply { leftMargin = gap })
                if (w != WindowCalibration.WINDOWS.first().first) cal.addView(app.mg4dash.ui.Rows.divider(this), LinearLayout.LayoutParams(-1, maxOf(1, dp(1) / 2)))
                cal.addView(line, LinearLayout.LayoutParams(-1, -2))
            }
            val reset = app.mg4dash.ui.Rows.actionButton(pageContext, getString(R.string.wc_reset)) { app.mg4dash.car.CarWindows.clearCalibrations(this); rebuild() }
            Rows.add(cal, Rows.rowWithHelp(this, getString(R.string.wc_reset), getString(R.string.wcal_default_desc), reset, pageContext, null))
        }
        currentPanel = null
    }

    /** The panel the windows' steppers go into. */
    private var currentPanel: LinearLayout? = null

    // ── 4G data: total of the month (02/12: calendar months, a year back), by use, day by day, alert ──
    private var dataListener: ((DataUsage.Snapshot) -> Unit)? = null

    private fun dataTab(left: LinearLayout, right: LinearLayout): (DataUsage.Snapshot) -> Unit {
        val total = panel(left, getString(R.string.du_panel_total))
        // The month shown: the current one (live), or one of the year kept
        val monthFormat = java.text.SimpleDateFormat("LLLL yyyy", Locale.getDefault())
        fun monthName(m: Int) = monthFormat.format(DataUsage.calendarOf(m * 100 + 1).time).replaceFirstChar { it.uppercase() }
        val months = DataUsage.months(this)
        var month = months.first()
        var render: (DataUsage.Snapshot) -> Unit = {}
        dropdown(total, getString(R.string.du_month), months.mapIndexed { i, m -> if (i == 0) getString(R.string.du_month_current, monthName(m)) else monthName(m) },
            { months.indexOf(month).coerceAtLeast(0) }) { i ->
            month = months[i]
            (if (i == 0) DataUsage.last else DataUsage.month(this, month))?.let { render(it) }
        }
        val big = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        val amount = TextView(pageContext).apply {
            setTextColor(color(R.color.text_value)); windowTextSize(40f)
            typeface = app.mg4dash.ui.Fonts.medium; includeFontPadding = false
        }
        big.addView(amount)
        big.addView(TextView(pageContext).apply {
            text = getString(R.string.du_used_of, DataUsage.formatRound(this@SettingsActivity, DataUsage.MG_LIMIT))
            setTextColor(color(R.color.text_sub)); windowTextSize(20f); setPadding(dp(12), 0, 0, dp(3))
        })
        total.addView(big, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        val quota = app.mg4dash.ui.QuotaBar(this)
        total.addView(quota, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        text(total, getString(R.string.du_month_reset, DataUsage.MONTHS), R.color.text_title).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(4) }
        // Detail: on the car's 4G, the Wi-Fi client, or both (the quota above stays 4G only)
        var g = DataUsage.show4g(this); var w = DataUsage.showWifi(this)
        if (!g && !w) g = true
        val netRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        netRow.addView(TextView(pageContext).apply {
            text = getString(R.string.du_detail); setTextColor(color(R.color.text_value)); windowTextSize(20f)
        }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(16) })
        val kit = app.mg4dash.ui.Kit(pageContext)
        lateinit var chip4g: TextView
        lateinit var chipWifi: TextView
        var rerender: () -> Unit = {}
        fun pick(new4g: Boolean, newWifi: Boolean) {
            if (!new4g && !newWifi) return   // always one network shown
            g = new4g; w = newWifi
            DataUsage.setShown(this, g, w)
            chip4g.isSelected = g; chipWifi.isSelected = w
            rerender()
        }
        chip4g = kit.toggleTile(getString(R.string.du_net_4g)) { pick(!g, w) }.apply { textSize = Rows.BUTTON_SP; setPadding(dp(22), 0, dp(22), 0); isSelected = g }
        chipWifi = kit.toggleTile(getString(R.string.du_net_wifi)) { pick(g, !w) }.apply { textSize = Rows.BUTTON_SP; setPadding(dp(22), 0, dp(22), 0); isSelected = w }
        netRow.addView(chip4g, LinearLayout.LayoutParams(-2, dp(Rows.CONTROL_DP)))
        netRow.addView(chipWifi, LinearLayout.LayoutParams(-2, dp(Rows.CONTROL_DP)).apply { leftMargin = dp(8) })
        netRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val detailTotal = TextView(pageContext).apply {
            setTextColor(color(R.color.text_value)); windowTextSize(20f)
            typeface = app.mg4dash.ui.Fonts.medium
        }
        netRow.addView(detailTotal)
        total.addView(netRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        val shareLines = HashMap<DataUsage.Use, View>()
        val legendItems = HashMap<DataUsage.Use, List<View>>()
        val radioInstalled = app.mg4dash.system.RadioDashUpdater.installed(this)
        val shares = DataUsage.Use.values().map { u ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            line.addView(TextView(pageContext).apply {
                text = getString(u.label); setTextColor(color(R.color.text_sub)); windowTextSize(20f)
            }, LinearLayout.LayoutParams(dp(180), -2).apply { marginEnd = dp(10) })
            val useColor = color(u.colorRes)
            val bar = app.mg4dash.ui.ShareBar(this).also { it.color = useColor }
            line.addView(bar, LinearLayout.LayoutParams(0, dp(24), 1f))
            val value = TextView(pageContext).apply {
                setTextColor(color(R.color.text_value)); windowTextSize(20f); gravity = Gravity.END
            }
            line.addView(value, LinearLayout.LayoutParams(dp(160), -2))
            total.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            shareLines[u] = line
            Triple(u, bar, value)
        }
        val note = text(total, "", R.color.text_title).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(8) }
        val unavailable = text(total, getString(R.string.du_unavailable), R.color.accent_heat).apply { visibility = View.GONE }

        // Day by day
        val daily = panel(right, getString(R.string.du_daily))
        val dailyDesc = text(daily, "", R.color.text_title)
        val chart = app.mg4dash.ui.DailyBars(pageContext)
        daily.addView(chart, LinearLayout.LayoutParams(-1, dp(230)).apply { topMargin = dp(8) })
        val legend = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        DataUsage.Use.values().forEach { u ->
            val useColor = color(u.colorRes)
            val dot = View(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(useColor) }
            }
            legend.addView(dot, LinearLayout.LayoutParams(dp(14), dp(14)).apply { rightMargin = dp(8) })
            val name = TextView(pageContext).apply {
                text = getString(u.label); setTextColor(color(R.color.text_sub)); windowTextSize(20f); maxLines = 1
            }
            legend.addView(name, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(18) })
            legendItems[u] = listOf(dot, name)
        }
        daily.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(legend) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // Alert
        val alert = panel(right, getString(R.string.du_alert_panel))
        val thresholds = DataUsage.THRESHOLDS
        dropdown(alert, getString(R.string.du_threshold), thresholds.map { DataUsage.formatRound(this, it) },
            { thresholds.indexOf(DataUsage.threshold(this)).let { if (it < 0) thresholds.indexOf(DataUsage.DEFAULT_THRESHOLD) else it } }) {
            DataUsage.setThreshold(this, thresholds[it]); quota.threshold = thresholds[it]
        }
        toggle(alert, R.string.du_popup, null, { DataUsage.popup(this) }) { DataUsage.setPopup(this, it) }
        toggle(alert, R.string.du_wifi_updates, R.string.du_wifi_updates_desc, { DataUsage.updatesWifiOnly(this) }) { DataUsage.setUpdatesWifiOnly(this, it) }
        row(alert, button(getString(R.string.du_reset)) {
            app.mg4dash.ui.Windows.confirm(this, getString(R.string.du_reset), getString(R.string.du_reset_confirm), getString(R.string.du_reset)) { DataUsage.reset(this) }
        })

        val dayFormat = java.text.SimpleDateFormat("EEEE d MMMM", Locale.getDefault())
        val shortFormat = java.text.SimpleDateFormat("d MMM", Locale.getDefault())
        var shown: DataUsage.Snapshot? = null
        chart.onDayTap = { i ->
            shown?.days?.getOrNull(i)?.let { day ->
                chart.selected = i
                val bytes = day.of(g, w)
                val lines = DataUsage.Use.values().filter { bytes[it.ordinal] > 0 }
                    .joinToString("\n") { getString(R.string.du_day_line, getString(it.label), DataUsage.format(this, bytes[it.ordinal])) }
                    .ifEmpty { getString(R.string.du_day_none) }
                app.mg4dash.ui.Windows.show(this, dayFormat.format(DataUsage.calendarOf(day.date).time).replaceFirstChar { it.uppercase() },
                    app.mg4dash.ui.Windows.message(this, lines), sub = netName(g, w) + " · " + DataUsage.format(this, bytes.sum()), widthDp = 760) { chart.selected = -1 }
                    .also { app.mg4dash.ui.Dialogs.hideBars(it) }
            }
        }
        render = { s ->
            shown = s
            amount.text = DataUsage.format(this, s.total)
            quota.used = s.total; quota.threshold = DataUsage.threshold(this)
            val max = DataUsage.Use.values().maxOf { s.of(it, g, w) }.coerceAtLeast(1L)
            for (u in DataUsage.Use.values()) {
                val v = if (DataUsage.shows(u, s.of(u, true, true), radioInstalled)) View.VISIBLE else View.GONE
                shareLines[u]?.visibility = v; legendItems[u]?.forEach { it.visibility = v }
            }
            shares.forEach { (u, bar, value) ->
                val b = s.of(u, g, w)
                bar.fraction = b.toFloat() / max
                value.text = DataUsage.format(this, b)
            }
            val shownTotal = s.total(g, w)
            detailTotal.text = DataUsage.format(this, shownTotal)
            note.text = getString(if (w) R.string.du_note_wifi else R.string.du_note)
            unavailable.visibility = if (s.available) View.GONE else View.VISIBLE
            chart.net4g = g; chart.netWifi = w
            chart.days = s.days
            val biggest = s.days.maxByOrNull { it.sum(g, w) }
            dailyDesc.text = if (biggest == null || biggest.sum(g, w) <= 0) getString(R.string.du_daily_empty) else {
                val bytes = biggest.of(g, w)
                val use = DataUsage.Use.values().maxByOrNull { bytes[it.ordinal] }!!
                // The average over the days gone (all of a past month, up to today for the current one)
                val today = DataUsage.ymd(DataUsage.now())
                val gone = s.days.count { it.date <= today }.coerceAtLeast(1)
                getString(R.string.du_daily_desc, DataUsage.format(this, shownTotal / gone),
                    getString(R.string.du_biggest, DataUsage.format(this, bytes.sum()), shortFormat.format(DataUsage.calendarOf(biggest.date).time), getString(use.label)))
            }
        }
        rerender = { shown?.let(render) }
        // Live readings: the current month only, not over a past month being looked at
        val live: (DataUsage.Snapshot) -> Unit = { s -> if (s.month == month || month == months.first()) render(s) }
        dataListener?.let { DataUsage.unlisten(it) }
        dataListener = live
        DataUsage.listen(live)
        DataUsage.refreshSoon(this)
        return live
    }

    /** "4G", "Wi-Fi" or "4G + Wi-Fi". */
    private fun netName(g: Boolean, w: Boolean): String = listOfNotNull(
        getString(R.string.du_net_4g).takeIf { g }, getString(R.string.du_net_wifi).takeIf { w }).joinToString(" + ")

    override fun onDestroy() {
        if (closedForMaintenance) { super.onDestroy(); return }
        themeHandler.removeCallbacks(themeWatch)
        themeHandler.removeCallbacks(pendingOpenRetry)
        themeHandler.removeCallbacks(recreateRetry)
        activeDataDialog?.dismiss(); activeDataDialog = null
        activeRadarPopup?.dismiss(); activeRadarPopup = null
        dataListener?.let { DataUsage.unlisten(it) }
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

    private class UpdateRow(
        val card: LinearLayout,
        val state: TextView,
        val button: Button,
        val bar: android.widget.ProgressBar,
    )

    /**
     * Name and state on the left; on the right, a short Install button shown only when a newer version is known
     * (the check itself is one button for all the lines) or when its caller shows it; inline progress bar below.
     */
    private fun updateLine(parent: LinearLayout, name: String, state: CharSequence, @Suppress("UNUSED_PARAMETER") newVersion: String?): UpdateRow {
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val topRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(pageContext).apply {
            text = name
            setTextColor(color(R.color.text_value))
            windowTextSize(Rows.SUB_SP)
            setPadding(0, 0, 0, 0)
            includeFontPadding = false
        })
        val stateView = TextView(pageContext).apply {
            setTextColor(color(R.color.text_title))
            windowTextSize(Rows.SUB_SP)
            setPadding(0, dp(1), 0, 0)
            includeFontPadding = false
        }
        texts.addView(stateView)
        topRow.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        val b = button(getString(R.string.st_update_install)) {}.apply {
            visibility = View.GONE
            maxLines = 1
            minHeight = dp(44)
            minWidth = dp(140)
            setPadding(dp(18), dp(4), dp(18), dp(4))
        }
        topRow.addView(b, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12) })
        card.addView(topRow, LinearLayout.LayoutParams(-1, -2))
        val accent = TypedValue().also { theme.resolveAttribute(R.attr.mgSelect, it, true) }.data
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            indeterminateTintList = android.content.res.ColorStateList.valueOf(accent)
        }
        card.addView(bar, LinearLayout.LayoutParams(-1, dp(6)).apply { topMargin = dp(6) })
        parent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        // An update available (text from [updateAvailable]): the card tinted with the theme's selection colour, a bar
        // on its left and the button as the OUI toggles; back to plain as soon as the state says something else
        val plainBg = b.background; val plainText = b.textColors
        stateView.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val on = (stateView.text as? android.text.Spanned)?.getSpans(0, stateView.text.length, NewMark::class.java)?.isNotEmpty() == true
                markAvailable(card, b, on, plainBg, plainText)
            }
        })
        stateView.text = state
        return UpdateRow(card, stateView, b, bar)
    }

    /** Marks an update available text, for [updateLine]. */
    private class NewMark

    /** Compact "current → new", the arrow larger, marked for [updateLine]'s highlight. */
    private fun updateAvailable(current: String, newer: String): CharSequence {
        val s = android.text.SpannableString("$current → $newer")
        val arrow = s.indexOf('→')
        if (arrow >= 0) s.setSpan(android.text.style.RelativeSizeSpan(1.25f), arrow, arrow + 1, 0)
        s.setSpan(NewMark(), 0, s.length, android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        return s
    }

    private fun markAvailable(line: LinearLayout, b: Button, on: Boolean, plainBg: android.graphics.drawable.Drawable?, plainText: android.content.res.ColorStateList) {
        if (b.tag != ALWAYS) b.visibility = if (on) View.VISIBLE else View.GONE
        if (on) {
            val accent = TypedValue().also { theme.resolveAttribute(R.attr.mgSelect, it, true) }.data
            val tint = android.graphics.drawable.GradientDrawable().apply { setColor((accent and 0x00ffffff) or 0x1f000000); corners(this@SettingsActivity, dp(10).toFloat()) }
            val bar = android.graphics.drawable.GradientDrawable().apply { setColor(accent); cornerRadius = dp(2).toFloat() }
            line.background = android.graphics.drawable.LayerDrawable(arrayOf(tint, bar)).apply {
                setLayerSize(1, dp(4), -1); setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
            }
            line.setPadding(dp(12), dp(6), dp(8), dp(6))
            b.setBackgroundResource(R.drawable.bg_chip); b.isSelected = true
            b.setTextColor(androidx.core.content.ContextCompat.getColorStateList(this, R.color.chip_text))
        } else {
            line.background = null; line.setPadding(0, 0, 0, 0)
            b.background = plainBg; b.isSelected = false; b.setTextColor(plainText)
        }
    }

    /**
     * MG4-AA-Airlink (wireless Android Auto, formerly DiAuto MG4+): checked and updated from here when it is
     * installed. One check or update at a time ([app.mg4dash.system.AirlinkUpdater.begin]).
     */
    private fun airlinkUpdate(parent: LinearLayout, onUpdateChanged: () -> Unit = {}): UpdateEntry? {
        val A = app.mg4dash.system.AirlinkUpdater
        var cur = A.installedVersion(this)
        val aaNew = prefs.raw.getString("upd_new_aa", null)?.takeIf { cur != null && app.mg4dash.system.Updater.isNewer(it, cur!!) }
        var found: app.mg4dash.system.Updater.Release? = null
        fun stateText() = when {
            cur == null -> getString(R.string.st_aa_none)
            A.running -> getString(R.string.st_aa_busy)
            found != null && app.mg4dash.system.Updater.isNewer(found!!.version, cur!!) -> updateAvailable(cur!!, found!!.version)
            found != null -> getString(R.string.st_upd_current, cur)
            aaNew != null && app.mg4dash.system.Updater.isNewer(aaNew, cur!!) -> updateAvailable(cur!!, aaNew)
            else -> cur!!
        }
        val row = updateLine(parent, A.NAME, stateText(), aaNew)
        val state = row.state
        val button = row.button
        val bar = row.bar
        fun showState() { state.text = stateText() }
        if (cur == null) return null
        /**
         * The "one at a time" flag taken for this screen: given back whenever Settings goes away before the install
         * starts (Back, day/night recreation). A check cut short or a dialog closed with the screen would leave
         * MG4Link "busy". Null when something already runs, said on the line.
         */
        class Lease : androidx.lifecycle.DefaultLifecycleObserver {
            var started = false
            init { lifecycle.addObserver(this) }
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) { if (!started) A.end() }
            /** This one stops watching once given back or handed over. */
            fun release() { lifecycle.removeObserver(this); A.end() }
        }
        fun lease(): Lease? = if (A.begin()) Lease() else null.also { state.text = getString(R.string.st_aa_busy) }

        /** Release notes and Install, for a newer version. */
        fun offer(r: app.mg4dash.system.Updater.Release) {
            val lease = lease() ?: return
            fun release() = lease.release()
            run { var dialogRef: android.app.AlertDialog? = null; dialogRef = app.mg4dash.ui.Windows.show(this@SettingsActivity, getString(R.string.st_aa_available, r.version),
                    app.mg4dash.ui.Windows.message(this@SettingsActivity, android.text.SpannableStringBuilder(app.mg4dash.system.Updater.dataWarning(this@SettingsActivity, r) + "\n" + getString(R.string.st_aa_session_warning)).apply {
                        setSpan(android.text.style.ForegroundColorSpan(color(R.color.accent_heat)), 0, length, 0)
                        append("\n\n").append(app.mg4dash.system.Updater.plainNotes(r.notes))
                    }), widthDp = 1100,
                    onDismiss = { if (!lease.started) { release(); showState() } },
                    buttons = listOf(app.mg4dash.ui.Rows.actionButton(this@SettingsActivity, getString(R.string.st_update_install)) { dialogRef?.dismiss();
                        lease.started = true
                        lifecycle.removeObserver(lease)
                        lifecycleScope.launch {
                            try {
                                val apk = withContext(Dispatchers.IO) {
                                    A.download(this@SettingsActivity, r) { pct ->
                                        runOnUiThread {
                                            state.text = withVersion(r.version, getString(R.string.st_update_downloading, pct))
                                            bar.visibility = View.VISIBLE
                                            bar.isIndeterminate = false
                                            bar.progress = pct
                                        }
                                    }
                                }
                                // Maintenance mode turned on during the download: not installed
                                if (!app.mg4dash.system.InstallGate.allowed(this@SettingsActivity)) {
                                    release()
                                    bar.visibility = View.GONE
                                    state.text = getString(R.string.valet_banner_title)
                                    return@launch
                                }
                                state.text = withVersion(r.version, getString(R.string.st_aa_installing))
                                bar.visibility = View.VISIBLE
                                bar.isIndeterminate = true
                                A.listener = { ok ->
                                    A.listener = null
                                    runOnUiThread {
                                        bar.visibility = View.GONE
                                        cur = A.installedVersion(this@SettingsActivity) ?: cur
                                        showState()
                                        if (!isFinishing) app.mg4dash.ui.Windows.show(this@SettingsActivity, getString(R.string.st_update),
                                            app.mg4dash.ui.Windows.message(this@SettingsActivity, getString(if (ok) R.string.st_aa_done else R.string.st_update_error)), widthDp = 760)
                                    }
                                }
                                withContext(Dispatchers.IO) { A.install(this@SettingsActivity, apk, r.version) }
                            } catch (e: Exception) {
                                Log.w("Update", "${A.NAME}: ${e.message}")
                                release()
                                bar.visibility = View.GONE
                                state.text = getString(R.string.st_update_error)
                            }
                        }
                    })) }
        }

        fun check(offerIt: Boolean) {
            if (app.mg4dash.system.DataUsage.updatesBlocked(this)) { state.text = getString(R.string.du_updates_wait); return }
            val lease = lease() ?: return
            state.text = getString(R.string.st_update_checking)
            lifecycleScope.launch {
                var error: Exception? = null
                val r = withContext(Dispatchers.IO) { try { A.latest(prefs.updateBeta, maxAgeMs = app.mg4dash.system.Updater.MANUAL_CACHE_MS) } catch (e: Exception) { Log.w("Update", "${A.NAME}: ${e.message}"); error = e; null } }
                lease.release()
                if (r == null) { state.text = app.mg4dash.system.Updater.errorText(this@SettingsActivity, error); return@launch }
                found = r
                cur = A.installedVersion(this@SettingsActivity) ?: cur
                app.mg4dash.ui.UpdatePrompt.remember(this@SettingsActivity, aa = r.version)
                button.text = getString(R.string.st_update_install)
                showState()
                onUpdateChanged()
                if (offerIt && app.mg4dash.system.Updater.isNewer(r.version, cur!!) && !isFinishing) offer(r)
            }
        }
        button.setOnClickListener { found?.let { offer(it) } ?: check(offerIt = true) }
        return UpdateEntry(
            check = { check(offerIt = false) },
            candidate = {
                val c = A.installedVersion(this) ?: cur ?: return@UpdateEntry null
                val rel = found?.takeIf { app.mg4dash.system.Updater.isNewer(it.version, c) }
                val ver = rel?.version ?: prefs.raw.getString("upd_new_aa", null)?.takeIf { app.mg4dash.system.Updater.isNewer(it, c) }
                ver?.let { UpdateCandidate(app.mg4dash.system.UpdateAll.Target.LINK, A.NAME, c, it, rel) }
            },
            setEnabled = { button.isEnabled = it },
            renderBatch = { st ->
                val refreshCur = {
                    cur = A.installedVersion(this@SettingsActivity) ?: cur
                    state.text = getString(R.string.st_upd_current, cur ?: "")
                }
                when (st) {
                    is app.mg4dash.system.UpdateAll.Status.Running -> applyBatchItem(
                        row,
                        st.versions[app.mg4dash.system.UpdateAll.Target.LINK],
                        st.items[app.mg4dash.system.UpdateAll.Target.LINK],
                        R.string.st_aa_installing,
                        refreshCur,
                    )
                    is app.mg4dash.system.UpdateAll.Status.Failed -> applyBatchFailedItem(
                        row,
                        st.versions[app.mg4dash.system.UpdateAll.Target.LINK],
                        st.items[app.mg4dash.system.UpdateAll.Target.LINK],
                        onDone = refreshCur,
                        onRestore = { showState() },
                    )
                    is app.mg4dash.system.UpdateAll.Status.Done -> { bar.visibility = View.GONE; refreshCur() }
                    is app.mg4dash.system.UpdateAll.Status.Idle -> {}
                }
            },
        )
    }

    /** Radio Dash: on every firmware, the firmwares already tested are named in the note below. */
    private fun radioDashUpdate(parent: LinearLayout, onUpdateChanged: () -> Unit = {}): UpdateEntry? {
        val R2 = app.mg4dash.system.RadioDashUpdater
        val installed = R2.installed(this)
        val cur = R2.installedVersion(this)
        val rdNew = prefs.raw.getString("upd_new_rd", null)?.takeIf { !installed || cur == null || app.mg4dash.system.Updater.isNewer(it, cur) }
        // Installed: the version in place; else the one that would be installed (unknown: the latest)
        val validated = if (installed) R2.validated(cur, false) else R2.validated(rdNew, prefs.updateBeta)
        fun stateText(): CharSequence {
            val base: CharSequence = when {
                !installed && rdNew != null -> getString(R.string.st_upd_none_new, rdNew)
                !installed -> getString(R.string.st_rd_none)
                cur == null -> getString(R.string.st_rd_unknown)
                rdNew != null -> updateAvailable(cur, rdNew)
                prefs.raw.getLong("upd_checked_at", 0L) > 0L -> getString(R.string.st_upd_current, cur)
                else -> cur
            }
            // Installed anyway on a firmware not validated (#110): updated as elsewhere, said discreetly
            return if (installed && !validated) android.text.SpannableStringBuilder(base).append(" · ").append(getString(R.string.st_rd_not_validated)) else base
        }
        // What Android would refuse anyway comes first (a newer stock radio, another signing key)
        val blocker = R2.blocker(this)
        // Not validated on this firmware (#111) and not installed: offered only after a clear warning (#110)
        // A firmware tested from some version on (SWI68, SWI133), nothing looked up yet: as elsewhere, the check then decides
        var anyway = blocker == null && !validated && !installed && !(R2.firmwareTested && rdNew == null)
        val how = getString(if (R2.firmwareTested) R.string.st_rd_version_unconfirmed else R.string.st_rd_not_validated_how)
        val row = updateLine(parent, "MG4Radio",
            blocker?.let { getString(it) } ?: if (anyway) how else stateText(),
            rdNew.takeIf { blocker == null && !anyway })
        val state = row.state
        val rdButton = row.button
        val bar = row.bar
        fun showState() { state.text = stateText() }
        if (blocker != null) return null
        if (anyway) { rdButton.text = getString(R.string.st_rd_install_anyway); rdButton.tag = ALWAYS; rdButton.visibility = View.VISIBLE }
        // Not installed, a version known: its Install button, without the highlight of an update
        else if (!installed && rdNew != null) { rdButton.tag = ALWAYS; rdButton.visibility = View.VISIBLE }
        lateinit var warn: () -> Unit
        var found: app.mg4dash.system.Updater.Release? = null
        fun check(offerIt: Boolean, warned: Boolean = false) {
            if (app.mg4dash.system.DataUsage.updatesBlocked(this)) { state.text = getString(R.string.du_updates_wait); return }
            state.text = getString(R.string.st_update_checking)
            lifecycleScope.launch {
                var error: Exception? = null
                val r = withContext(Dispatchers.IO) { try { R2.latest(prefs.updateBeta, maxAgeMs = app.mg4dash.system.Updater.MANUAL_CACHE_MS) } catch (e: Exception) { Log.w("Update", "Radio Dash: ${e.message}"); error = e; null } }
                if (r == null) { state.text = app.mg4dash.system.Updater.errorText(this@SettingsActivity, error); return@launch }
                found = r
                app.mg4dash.ui.UpdatePrompt.remember(this@SettingsActivity, rd = r.version)
                // The version found decides (the one remembered may be a beta, the betas unticked since): never without the warning
                if (!warned && !R2.installed(this@SettingsActivity) && !R2.validated(r.version, prefs.updateBeta)) {
                    anyway = true
                    state.text = how
                    rdButton.text = getString(R.string.st_rd_install_anyway); rdButton.tag = ALWAYS; rdButton.visibility = View.VISIBLE
                    onUpdateChanged()
                    if (offerIt && !isFinishing) warn()
                    return@launch
                }
                anyway = false
                val cur = R2.installedVersion(this@SettingsActivity)
                if (cur != null && !app.mg4dash.system.Updater.isNewer(r.version, cur)) {
                    state.text = getString(R.string.st_upd_current, cur)
                    onUpdateChanged()
                    return@launch
                }
                rdButton.text = getString(R.string.st_update_install)
                if (cur == null) { rdButton.tag = ALWAYS; rdButton.visibility = View.VISIBLE }
                state.text = if (cur == null) (if (R2.installed(this@SettingsActivity)) getString(R.string.st_rd_unknown) else getString(R.string.st_upd_none_new, r.version)) else updateAvailable(cur, r.version)
                onUpdateChanged()
                if (!offerIt || isFinishing) return@launch
                run { var dialogRef: android.app.AlertDialog? = null; dialogRef = app.mg4dash.ui.Windows.show(this@SettingsActivity, getString(R.string.st_rd_available, r.version),
                    app.mg4dash.ui.Windows.message(this@SettingsActivity, android.text.SpannableStringBuilder(app.mg4dash.system.Updater.dataWarning(this@SettingsActivity, r)).apply {
                        setSpan(android.text.style.ForegroundColorSpan(color(R.color.accent_heat)), 0, length, 0)
                        append("\n\n").append(app.mg4dash.system.Updater.plainNotes(r.notes))
                    }), widthDp = 1100,
                    onDismiss = {},
                    buttons = listOf(app.mg4dash.ui.Rows.actionButton(this@SettingsActivity, getString(R.string.st_update_install)) { dialogRef?.dismiss();
                        lifecycleScope.launch {
                            try {
                                val apk = withContext(Dispatchers.IO) {
                                    R2.download(this@SettingsActivity, r) { pct ->
                                        runOnUiThread {
                                            state.text = withVersion(r.version, getString(R.string.st_update_downloading, pct))
                                            bar.visibility = View.VISIBLE
                                            bar.isIndeterminate = false
                                            bar.progress = pct
                                        }
                                    }
                                }
                                if (!app.mg4dash.system.InstallGate.allowed(this@SettingsActivity)) {
                                    bar.visibility = View.GONE
                                    state.text = getString(R.string.valet_banner_title)
                                    return@launch
                                }
                                state.text = withVersion(r.version, getString(R.string.st_rd_installing))
                                bar.visibility = View.VISIBLE
                                bar.isIndeterminate = true
                                R2.listener = { ok ->
                                    R2.listener = null
                                    runOnUiThread {
                                        bar.visibility = View.GONE
                                        showState()
                                        if (!isFinishing) app.mg4dash.ui.Windows.show(this@SettingsActivity, getString(R.string.st_update),
                                            app.mg4dash.ui.Windows.message(this@SettingsActivity, getString(if (ok) R.string.st_rd_done else R.string.st_update_error)), widthDp = 760)
                                    }
                                }
                                withContext(Dispatchers.IO) { R2.install(this@SettingsActivity, apk, r.version) }
                            } catch (e: Exception) {
                                Log.w("Update", "Radio Dash: ${e.message}")
                                bar.visibility = View.GONE
                                state.text = getString(R.string.st_update_error)
                            }
                        }
                    })) }
            }
        }
        warn = {
            app.mg4dash.ui.Windows.confirm(this, "MG4Radio",
                getString(R.string.st_rd_anyway_msg), getString(R.string.st_rd_install_anyway)) { check(offerIt = true, warned = true) }
        }
        // Where a newer version may be out, it is looked up first; the check warns if it is still too old
        rdButton.setOnClickListener { if (anyway && !R2.firmwareTested && !R2.installed(this)) warn() else check(offerIt = true) }
        // A firmware never tested, not installed: only its own button, behind its warning. Tested from a version on: the
        // check tells whether the one offered now is new enough
        return if (anyway && !R2.firmwareTested) null else UpdateEntry(
            check = { check(offerIt = false) },
            candidate = {
                if (!R2.installed(this)) return@UpdateEntry null
                val c = R2.installedVersion(this) ?: return@UpdateEntry null
                val rel = found?.takeIf { app.mg4dash.system.Updater.isNewer(it.version, c) }
                val ver = rel?.version ?: prefs.raw.getString("upd_new_rd", null)?.takeIf { app.mg4dash.system.Updater.isNewer(it, c) }
                ver?.let { UpdateCandidate(app.mg4dash.system.UpdateAll.Target.RADIO, "MG4Radio", c, it, rel) }
            },
            setEnabled = { rdButton.isEnabled = it },
            renderBatch = { st ->
                val refreshCur = {
                    val v = R2.installedVersion(this@SettingsActivity)
                    state.text = if (v != null) getString(R.string.st_upd_current, v) else stateText()
                }
                when (st) {
                    is app.mg4dash.system.UpdateAll.Status.Running -> applyBatchItem(
                        row,
                        st.versions[app.mg4dash.system.UpdateAll.Target.RADIO],
                        st.items[app.mg4dash.system.UpdateAll.Target.RADIO],
                        R.string.st_rd_installing,
                        refreshCur,
                    )
                    is app.mg4dash.system.UpdateAll.Status.Failed -> applyBatchFailedItem(
                        row,
                        st.versions[app.mg4dash.system.UpdateAll.Target.RADIO],
                        st.items[app.mg4dash.system.UpdateAll.Target.RADIO],
                        onDone = refreshCur,
                        onRestore = { showState() },
                    )
                    is app.mg4dash.system.UpdateAll.Status.Done -> { bar.visibility = View.GONE; refreshCur() }
                    is app.mg4dash.system.UpdateAll.Status.Idle -> {}
                }
            },
        )
    }

    /** The startup sound's window: its file, the test, its volume (its switch is on the row that opens it). */
    private fun soundSetting(parent: LinearLayout) {
        text(parent, getString(R.string.st_sound_trigger_desc), R.color.text_sub)

        // Select and import an audio file.
        val selectedPath = app.mg4dash.sound.SoundTriggerSettings.getSelectedSoundPath(this)
        val fileLabel = selectedPath?.let { java.io.File(it).name } ?: getString(R.string.st_sound_no_file)
        val curFileView = text(parent, fileLabel, R.color.text_sub)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val pickBtn = button(getString(R.string.st_sound_pick_file)) {
            val progress = android.app.ProgressDialog.show(this, "", getString(R.string.st_sound_scanning), true)
            Thread {
                val items = app.mg4dash.sound.SoundImporter.findAvailableAudioFiles(this)
                runOnUiThread {
                    progress.dismiss()
                    if (items.isEmpty()) {
                        app.mg4dash.ui.Toasts.show(this, R.string.st_sound_none_found, long = true)
                        return@runOnUiThread
                    }
                    val titles = items.map { "${it.file.name} (${it.durationMs / 1000}s)" }.toTypedArray()
                    app.mg4dash.ui.Windows.pick(this, getString(R.string.st_sound_pick_file), titles.toList()) { which ->
                            val chosen = items[which]
                            if (chosen.file.length() > app.mg4dash.sound.SoundImporter.MAX_FILE_SIZE_BYTES) {
                                app.mg4dash.ui.Toasts.show(this, R.string.st_sound_file_too_large)
                                return@pick
                            }
                            val imported = app.mg4dash.sound.SoundImporter.importSound(this, chosen.file)
                            if (imported != null) {
                                curFileView.text = imported.name
                                app.mg4dash.ui.Toasts.show(this, getString(R.string.st_sound_imported, imported.name))
                            } else {
                                app.mg4dash.ui.Toasts.show(this, R.string.st_sound_import_failed, long = true)
                            }
                    }
                }
            }.start()
        }
        btnRow.addView(pickBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })

        var isTesting = false
        lateinit var testBtn: Button
        testBtn = button(getString(R.string.st_sound_test)) {
            if (isTesting) {
                app.mg4dash.sound.SoundTrigger.stop(this)
                isTesting = false
                testBtn.text = getString(R.string.st_sound_test)
            } else {
                val p = app.mg4dash.sound.SoundTriggerSettings.getSelectedSoundPath(this)
                if (p == null) {
                    app.mg4dash.ui.Toasts.show(this, R.string.st_sound_no_file)
                    return@button
                }
                isTesting = true
                testBtn.text = getString(R.string.st_sound_stop)
                app.mg4dash.sound.SoundTrigger.playSoundFile(this, java.io.File(p), isTest = true) {
                    isTesting = false
                    testBtn.text = getString(R.string.st_sound_test)
                }
            }
        }
        btnRow.addView(testBtn, LinearLayout.LayoutParams(-2, -2))
        parent.addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // Absolute car media level (0..32), restored after playback.
        val savedVolume = app.mg4dash.sound.SoundTriggerSettings.getVolumeLevel(this)
        val volumeLine = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val volumeHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        volumeHeader.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(pageContext).apply { text = getString(R.string.st_sound_volume); windowTextSize(app.mg4dash.ui.Rows.TITLE_SP); setTextColor(color(R.color.text_value)) })
            addView(TextView(pageContext).apply { text = getString(R.string.st_sound_volume_desc); windowTextSize(app.mg4dash.ui.Rows.SUB_SP); setTextColor(color(R.color.text_sub)) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val volumeValue = TextView(pageContext).apply {
            windowTextSize(app.mg4dash.ui.Rows.VALUE_SP)
            setTextColor(color(R.color.accent_action))
        }
        volumeHeader.addView(volumeValue)
        volumeLine.addView(volumeHeader)
        val volumeSlider = SeekBar(this).apply {
            max = app.mg4dash.car.CarMediaVolume.UI_MAX
            progress = savedVolume
            progressTintList = android.content.res.ColorStateList.valueOf(color(R.color.accent_action))
            thumbTintList = android.content.res.ColorStateList.valueOf(color(R.color.accent_action))
        }
        fun showVolume(value: Int) { volumeValue.text = getString(R.string.st_sound_volume_level, value) }
        showVolume(savedVolume)
        volumeSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                showVolume(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) {
                app.mg4dash.sound.SoundTriggerSettings.setVolumeLevel(this@SettingsActivity, seekBar.progress)
            }
        })
        volumeLine.addView(volumeSlider, LinearLayout.LayoutParams(-1, dp(Rows.CONTROL_DP)))
        parent.addView(volumeLine, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    }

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

    /** Log in a window, on demand. */
    private fun showLogDialog() {
        val view = TextView(this).apply {
            setTextColor(color(R.color.text_sub)); windowTextSize(20f)
            typeface = Typeface.MONOSPACE; setTextIsSelectable(true)
            text = Log.snapshot().joinToString("\n")
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        // Under the log: the export's result, or why it cannot be done (#36)
        val status = TextView(this).apply {
            windowTextSize(20f); setPadding(dp(20), dp(10), dp(20), dp(4)); visibility = View.GONE
        }
        val title = getString(R.string.st_log) + " · MG4Dash ${BuildConfig.VERSION_NAME} · ${BuildConfig.FLAVOR}"
        val accent = app.mg4dash.ui.Themes.select(this)
        // Our own row of buttons (#36, #106): Refresh on the left, Export and Eject in the middle, Close on the right
        fun button(label: Int) = android.widget.Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = getString(label); isAllCaps = false; windowTextSize(Rows.BUTTON_SP); setTextColor(accent)
            minHeight = dp(Rows.CONTROL_DP)
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val refresh = button(R.string.st_refresh); val export = button(R.string.st_log_export)
        val eject = button(R.string.st_log_eject)
        fun space() = View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(8))
            addView(refresh); addView(space()); addView(export); addView(eject)
        }
        val d = app.mg4dash.ui.Windows.show(this, getString(R.string.st_log), LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(ScrollView(this@SettingsActivity).apply { addView(view) }, LinearLayout.LayoutParams(-1, dp(430)))
            addView(status)
            addView(row, LinearLayout.LayoutParams(-1, -2))
        }, sub = "MG4Dash ${BuildConfig.VERSION_NAME} · ${BuildConfig.FLAVOR}", widthDp = 1500)
        logDialog = d
        var radioLines: List<Pair<Long, String>> = emptyList()
        // Radio Dash's lines among ours (#80): read from logcat, which takes a moment
        fun withRadio() = Thread {
            val radio = Log.radioLines()
            radioLines = radio
            if (radio.isNotEmpty()) runOnUiThread { if (d.isShowing) view.text = Log.snapshot(radio).joinToString("\n") }
        }.start()
        withRadio()
        var ejecting = false
        fun say(text: String, ok: Boolean) { status.visibility = View.VISIBLE; status.setTextColor(if (ok) accent else color(R.color.text_sub)); status.text = text }
        /** The buttons follow the stick: Export greyed with a line saying so, Eject hidden, without one. */
        fun paintStick() {
            val stick = !ejecting && app.mg4dash.system.UsbExport.stick(this) != null
            export.isEnabled = stick
            export.setTextColor(if (stick) accent else color(R.color.text_disabled))
            eject.visibility = if (stick || ejecting) View.VISIBLE else View.GONE
            eject.isEnabled = !ejecting
            eject.setTextColor(if (!ejecting) accent else color(R.color.text_disabled))
            val noUsb = getString(R.string.st_log_no_usb)
            if (!stick && !ejecting && status.text != getString(R.string.st_log_ejected)) say(noUsb, ok = false)
            else if (stick && status.text == noUsb) status.visibility = View.GONE
        }
        paintStick()
        val watch = object : Runnable { override fun run() { if (!d.isShowing) return; paintStick(); view.postDelayed(this, 2_000) } }
        view.postDelayed(watch, 2_000)
        refresh.setOnClickListener { view.text = Log.snapshot().joinToString("\n"); withRadio(); paintStick() }
        export.setOnClickListener {
            // The whole log kept (up to 20 MB, 03/12): written off the main thread, then copied to the stick
            export.isEnabled = false
            val report = Compat.report(this)
            val latest = Log.snapshot(radioLines)
            Thread {
                val w = try {
                    Log.flush()
                    val logs = Log.folder(this)
                    val kept = Log.kept(logs)
                    val crashes = Log.crashFolder(logs)
                    val name = LogExport.fileName(System.currentTimeMillis())
                    val tmp = java.io.File(cacheDir, name)
                    tmp.bufferedWriter().use { LogExport.write(it, title, report, kept.filter { it.parentFile == crashes },
                        kept.filter { it.parentFile != crashes }, latest) }
                    val (file, shown) = LogExport.packed(tmp, name)
                    app.mg4dash.system.UsbExport.copy(this, shown, file).also { tmp.delete(); file.delete() }
                } catch (e: Throwable) { Log.e("Settings", "log export", e); null }
                runOnUiThread {
                    // The car refused every place on the stick: saved in its own memory, and said so (#110, 21/11)
                    if (w == null) paintStick()
                    else if (w.internal) say(getString(R.string.usb_saved_internal, w.path), ok = false)
                    else say(getString(R.string.st_log_exported, w.path), ok = true)
                    if (w != null) paintStick()
                }
            }.start()
        }
        eject.setOnClickListener {
            ejecting = true; paintStick(); say(getString(R.string.st_log_ejecting), ok = false)
            Thread {
                val failed = app.mg4dash.system.UsbExport.eject(this)
                runOnUiThread {
                    ejecting = false
                    if (failed == null) say(getString(R.string.st_log_ejected), ok = true) else say(getString(R.string.st_log_eject_failed), ok = false)
                    paintStick()
                }
            }.start()
        }
    }

    /** The log window shown (renders of the mockups). */
    internal var logDialog: AlertDialog? = null

    /** GitHub release notes (Markdown) as readable text. */
    /** "Français · km · bar · 24 h": what is shown now, the language marked Auto when it follows the car. */
    private fun formatsSummary(): String {
        val lang = app.mg4dash.system.AppLanguage.shownName(this) +
            if (app.mg4dash.system.AppLanguage.chosen(this).isEmpty()) " (" + getString(R.string.st_mode_auto_short) + ")" else ""
        val miles = app.mg4dash.system.Units.miles(this)
        val pressure = listOf("bar", "psi", "kPa")[(prefs.pressureUnit.let { if (it == 0) (if (miles) 2 else 1) else it } - 1).coerceIn(0, 2)]
        return listOf(lang, app.mg4dash.system.Units.distUnit(this), pressure, if (prefs.clock12) "12 h" else "24 h").joinToString(" · ")
    }

    /** The Language and formats window; a new language: MG4Dash shown again in it (home rebuilt, Settings reopened). */
    private fun languageAndFormats(refresh: () -> Unit) {
        val before = app.mg4dash.system.AppLanguage.chosen(this)
        val codes = listOf("") + app.mg4dash.system.AppLanguage.CODES
        val popup = app.mg4dash.ui.OptionsPopup(this, getString(R.string.st_lang_formats), R.drawable.ic_web)
        popup.choice(getString(R.string.st_language), getString(R.string.st_language_desc),
            listOf(getString(R.string.st_language_auto)) + app.mg4dash.system.AppLanguage.NAMES,
            { codes.indexOf(prefs.appLanguage).coerceAtLeast(0) }) { prefs.appLanguage = codes[it] }
        popup.choice(getString(R.string.st_units), null, listOf(getString(R.string.st_units_car), "km · kWh/100 km", "miles · mi/kWh"), { prefs.units }) { prefs.units = it }
        popup.choice(getString(R.string.st_pressure), null, listOf(getString(R.string.st_mode_auto_short), "bar", "psi", "kPa"), { prefs.pressureUnit }) { prefs.pressureUnit = it }
        popup.choice(getString(R.string.st_clock), null, listOf(R.string.st_clock_24, R.string.st_clock_12).map { getString(it) }, { if (prefs.clock12) 1 else 0 }) { prefs.clock12 = it == 1 }
        popup.show {
            if (app.mg4dash.system.AppLanguage.chosen(this) == before) { refresh(); return@show }
            app.mg4dash.system.AppLanguage.applyToApp(applicationContext)
            app.mg4dash.weather.WeatherRepo.refreshNow(applicationContext)
            // Home and Settings built again in the new language, Settings on top as it was
            startActivities(arrayOf(
                android.content.Intent(this, app.mg4dash.MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK),
                android.content.Intent(this, SettingsActivity::class.java)))
            overridePendingTransition(0, 0)
        }
    }

    /**
     * The driver's own pictures (images-fond): home's in the dark and light looks, and the widgets' background opacity
     * over them. The screen's size is in the window where they are picked.
     */
    private fun picturesSetting(parent: LinearLayout) {
        val B = app.mg4dash.system.Backgrounds
        pictureRow(parent, app.mg4dash.system.Backgrounds.Kind.HOME_DARK, R.string.bg_home_dark)
        pictureRow(parent, app.mg4dash.system.Backgrounds.Kind.HOME_LIGHT, R.string.bg_home_light)
        val pcts = B.OPACITIES
        val op = dropdown(parent, getString(R.string.bg_opacity), pcts.map { "$it %" }, { pcts.indexOf(B.opacity(this)).coerceAtLeast(0) }) {
            B.setOpacity(this, pcts[it]); onThemeChanged()
        }
        // Only over a home picture: greyed with the plain colours
        val any = B.home(this, false) != null || B.home(this, true) != null
        (op.parent as? View)?.let { it.alpha = if (any) 1f else 0.4f; it.isEnabled = any }
    }

    /** One picture: what is used now, its window on a touch. */
    private fun pictureRow(parent: LinearLayout, kind: app.mg4dash.system.Backgrounds.Kind, label: Int) {
        val now = getString(when {
            app.mg4dash.system.Backgrounds.file(this, kind) != null -> R.string.bg_own
            kind == app.mg4dash.system.Backgrounds.Kind.SPLASH -> R.string.bg_logo
            else -> R.string.bg_plain
        })
        Rows.add(parent, Rows.row(pageContext, getString(label), null, Rows.value(pageContext, now)) { pickPicture(kind, getString(label)) })
    }

    /** The pictures of the stick, as thumbnails, and MG4Dash's own first: the one touched becomes [kind]'s. */
    private fun pickPicture(kind: app.mg4dash.system.Backgrounds.Kind, title: String) {
        val B = app.mg4dash.system.Backgrounds
        val files = B.onStick(this)
        val available = Rows.windowWidth(this, 1000) - dp(64)
        val columns = (available / dp(190)).coerceIn(1, 4)
        val grid = android.widget.GridLayout(this).apply { columnCount = columns }
        lateinit var d: AlertDialog
        val (sw, sh) = B.screen(this)
        val tw = (available / columns - dp(30)).coerceAtMost(dp(200))
        val th = tw * sh / sw
        fun tile(label: String, thumb: android.widget.ImageView.() -> Unit, onPick: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)); isClickable = true
            setBackgroundResource(R.drawable.bg_button)
            addView(android.widget.ImageView(this@SettingsActivity).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; setBackgroundColor(color(R.color.text_disabled)); thumb()
            }, LinearLayout.LayoutParams(tw, th))
            addView(TextView(this@SettingsActivity).apply {
                text = label; setTextColor(color(R.color.text_value)); windowTextSize(20f)
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, dp(6), 0, 0)
            }, LinearLayout.LayoutParams(tw, -2))
            setOnClickListener { d.dismiss(); onPick() }
            grid.addView(this, android.widget.GridLayout.LayoutParams().apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
        }
        tile(getString(if (kind == app.mg4dash.system.Backgrounds.Kind.SPLASH) R.string.bg_logo else R.string.bg_plain), {
            setImageDrawable(androidx.core.content.ContextCompat.getDrawable(this@SettingsActivity, R.drawable.bg_root))
        }) { Thread { B.clear(this, kind); runOnUiThread { onThemeChanged() } }.start() }
        for (f in files) tile(f.name, {
            val iv = this
            Thread {
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(f.absolutePath, o)
                var s = 1; while (o.outWidth / (s * 2) >= tw && o.outHeight / (s * 2) >= th) s *= 2
                val bmp = try { android.graphics.BitmapFactory.decodeFile(f.absolutePath, android.graphics.BitmapFactory.Options().apply { inSampleSize = s }) } catch (_: Throwable) { null }
                if (bmp != null) iv.post { iv.setImageBitmap(bmp) }
            }.start()
        }) {
            app.mg4dash.ui.Toasts.show(this, getString(R.string.bg_copying))
            Thread {
                val ok = try { B.choose(this, kind, f) } catch (e: Throwable) { app.mg4dash.system.Log.e("Backgrounds", "choose ${f.name}", e); false }
                runOnUiThread { if (ok) onThemeChanged() else app.mg4dash.ui.Toasts.show(this, getString(R.string.bg_failed)) }
            }.start()
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (files.isEmpty()) addView(TextView(this@SettingsActivity).apply {
                text = getString(R.string.bg_none); setTextColor(color(R.color.text_sub)); windowTextSize(20f)
                setPadding(dp(6), dp(4), dp(6), dp(10))
            })
            addView(grid, LinearLayout.LayoutParams(-2, -2))
        }
        d = app.mg4dash.ui.Windows.show(this, title, content, sub = getString(R.string.bg_screen, sw, sh), widthDp = 1000)
    }

    /** Until a style is chosen it follows the home (Soft on Simple): drawn again at once. */
    private fun followHome() {
        if (prefs.softStyle != Soft.on(this) || (prefs.homeStyle == 1) != builtSimple) onThemeChanged()
        else app.mg4dash.ui.Themes.publish(this)
    }
    /** The Simple home chosen when this screen was built: its own rows, the bar on the side. */
    private var builtSimple = false

    private fun onThemeChanged() {
        app.mg4dash.ui.Themes.publish(this)
        recreate()
    }

    /**
     * Row of colour dots (the first five, and the chosen one when it comes from the grid), circled in white when
     * chosen; "More colours…" opens the grid of all 24 (24/11).
     */
    private fun swatches(parent: LinearLayout, colors: IntArray, selected: Int, title: String, onPick: (Int) -> Unit) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val shown = (0 until app.mg4dash.ui.Themes.FIRST_SWATCHES) + listOfNotNull(selected.takeIf { it >= app.mg4dash.ui.Themes.FIRST_SWATCHES })
        shown.forEachIndexed { k, i ->
            r.addView(dot(colors[i], i == selected) { if (i != selected) onPick(i) }, LinearLayout.LayoutParams(dp(56), dp(56)).apply { if (k > 0) leftMargin = dp(14) })
        }
        parent.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        parent.addView(TextView(pageContext).apply {
            text = getString(R.string.st_more_colors) + "  ›"; setTextColor(app.mg4dash.ui.Themes.select(this@SettingsActivity)); windowTextSize(20f)
            minHeight = dp(Rows.CONTROL_DP); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), 0, dp(14), 0); app.mg4dash.ui.Rows.touchable(this)
            setOnClickListener { colorGrid(colors, selected, title, onPick) }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4); bottomMargin = dp(6) })
    }

    private fun dot(c: Int, chosen: Boolean, onClick: () -> Unit) = View(this).apply {
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(c)
            setStroke(dp(if (chosen) 4 else 1), if (chosen) color(R.color.text_value) else 0xFF4A5366.toInt())
        }
        contentDescription = String.format("#%06X", c and 0xFFFFFF)
        isClickable = true
        setOnClickListener { onClick() }
    }

    /** All 24 colours in the settings' window, six by row: a touch picks one and closes it. */
    private fun colorGrid(colors: IntArray, selected: Int, title: String, onPick: (Int) -> Unit) {
        lateinit var d: android.app.AlertDialog
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
        colors.toList().chunked(6).forEachIndexed { rowIndex, line ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            line.forEachIndexed { k, c ->
                val i = rowIndex * 6 + k
                r.addView(dot(c, i == selected) { d.dismiss(); if (i != selected) onPick(i) }, LinearLayout.LayoutParams(dp(72), dp(72)).apply { setMargins(dp(14), dp(10), dp(14), dp(10)) })
            }
            grid.addView(r, LinearLayout.LayoutParams(-1, -2))
        }
        val group = app.mg4dash.ui.Rows.group(this).apply { addView(grid, LinearLayout.LayoutParams(-1, -2)) }
        d = app.mg4dash.ui.Windows.show(this, title, group, widthDp = 820)
    }

    // ── Petites briques d'UI ──

    /** Entry of a text (address, masked token) or a number. */
    private fun ask(title: String, initial: String, secret: Boolean, number: Boolean = false, onOk: (String) -> Unit) =
        app.mg4dash.ui.Ask.show(this, title, initial, secret, number, onOk = onOk)

    /**
     * Recent web engine (#98): the car's WebView or Chromium 138 for the web app card, downloaded from the
     * MG4Dash-WebView repository; the way back to the car's own. Only on head units that can take it.
     */
    private fun webEngine(parent: LinearLayout): Boolean {
        val we = app.mg4dash.system.WebEngine
        if (!we.installed(this) && !we.possible(this)) return false
        // Built again after an install or a revert, from the engine then in use
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        parent.addView(box, LinearLayout.LayoutParams(-1, -2))
        webEngineRows(box, null)
        return true
    }

    /** One line like MG4Dash's and Radio Dash's: name and state on the left, one button on the right. */
    private fun webEngineRows(box: LinearLayout, message: String?) {
        val we = app.mg4dash.system.WebEngine
        box.removeAllViews()
        val on = we.installed(this)
        fun major(v: String?) = v?.substringBefore('.') ?: "?"
        val row = updateLine(box, getString(R.string.st_web_engine_name), message ?: if (on)
            getString(R.string.st_web_engine_state_on, major(we.current(this)))
        else getString(R.string.st_web_engine_state_orig, major(we.current(this)), major(we.VERSION), we.SIZE / 1_000_000), null)
        val state = row.state
        val b = row.button
        val bar = row.bar
        b.text = if (on) getString(R.string.st_web_engine_revert) else getString(R.string.st_upd_install_ver, major(we.VERSION))
        b.tag = ALWAYS; b.visibility = View.VISIBLE
        var busy = false
        fun finished(ok: Boolean) {
            busy = false
            bar.visibility = View.GONE
            if (!ok) { state.text = getString(R.string.st_update_error); return }
            // Installed: says so; taken off: the line shows the car's own engine again
            webEngineRows(box, if (we.installed(this)) getString(R.string.st_web_engine_done) else null)
        }
        /** The install's end: done, or its real reason on the line (#180). */
        fun installed(why: app.mg4dash.system.WebEngine.Failure?) {
            if (why == null) { finished(true); return }
            // No answer yet: the install may still end, so no second one is started meanwhile
            busy = why == app.mg4dash.system.WebEngine.Failure.NoAnswer
            bar.visibility = if (busy) View.VISIBLE else View.GONE
            if (busy) bar.isIndeterminate = true
            state.text = when (why) {
                is app.mg4dash.system.WebEngine.Failure.Space -> getString(R.string.st_web_engine_space, why.needMb, why.freeMb)
                is app.mg4dash.system.WebEngine.Failure.Refused -> getString(R.string.st_web_engine_refused, why.message)
                app.mg4dash.system.WebEngine.Failure.Download -> getString(R.string.st_update_error)
                app.mg4dash.system.WebEngine.Failure.NoAnswer -> getString(R.string.st_web_engine_no_answer)
                app.mg4dash.system.WebEngine.Failure.Busy -> getString(R.string.st_update_busy)
            }
        }
        b.setOnClickListener {
            if (busy) return@setOnClickListener
            if (on) {
                app.mg4dash.ui.Windows.confirm(this, getString(R.string.st_web_engine_revert_ok), getString(R.string.st_web_engine_revert_confirm), getString(R.string.st_web_engine_revert_ok), danger = false) {
                    busy = true; bar.visibility = View.VISIBLE; bar.isIndeterminate = true; we.revert(this) { finished(it) }
                }
                return@setOnClickListener
            }
            if (app.mg4dash.system.DataUsage.updatesBlocked(this)) { state.text = getString(R.string.du_updates_wait); return@setOnClickListener }
            app.mg4dash.ui.Windows.confirm(this, getString(R.string.st_update_install), getString(R.string.st_web_engine_confirm, we.VERSION, we.SIZE / 1_000_000), getString(R.string.st_update_install), danger = false) {
                    busy = true
                    we.install(this, { step, pct ->
                        runOnUiThread {
                            state.text = when (step) {
                                app.mg4dash.system.WebEngine.Step.DOWNLOAD -> {
                                    bar.visibility = View.VISIBLE
                                    bar.isIndeterminate = false
                                    bar.progress = pct
                                    withVersion(major(we.VERSION), getString(R.string.st_update_downloading, pct))
                                }
                                app.mg4dash.system.WebEngine.Step.INSTALL -> {
                                    bar.visibility = View.VISIBLE
                                    bar.isIndeterminate = true
                                    withVersion(major(we.VERSION), getString(R.string.st_update_installing))
                                }
                            }
                        }
                    }) { installed(it) }
                }
        }
    }

    /**
     * Smart brightness (20/11, mockup v3): compact lines, the text on the left and small buttons on the right.
     * The automatic mode, Android's own (default) or the smart one; the learnt curve, shown on demand for the dark or
     * the light look and edited by hand; a long press on the graph erases this curve or both of this profile.
     */
    private fun brightnessSetting(p: LinearLayout) {
        val smart = app.mg4dash.brightness.SmartBrightness
        // The same buttons as everywhere (24/11: they were smaller here)
        fun small(v: TextView) = v.apply {
            windowTextSize(app.mg4dash.ui.Rows.BUTTON_SP); minWidth = 0; minimumWidth = 0
            setPadding(dp(20), 0, dp(20), 0)
        }
        /** A line: [title] and [sub] on the left, [views] on the right; returns the sub text. */
        fun line(parent: LinearLayout, title: String, sub: String?, vararg views: View, help: Rows.Help? = null): TextView {
            val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(app.mg4dash.ui.Rows.ROW_DP); setPadding(0, dp(12), 0, dp(12)) }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val label = TextView(pageContext).apply {
                text = title; windowTextSize(Rows.TITLE_SP); setTextColor(color(R.color.text_value))
            }
            texts.addView(help?.heading(label) ?: label)
            val s = TextView(pageContext).apply {
                text = sub ?: ""; windowTextSize(app.mg4dash.ui.Rows.SUB_SP); setTextColor(color(R.color.text_sub))
                visibility = if (sub == null) View.GONE else View.VISIBLE
            }
            texts.addView(s)
            l.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(12) })
            views.forEach { v -> l.addView(v, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) }) }
            parent.addView(l, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            return s
        }
        // The mode
        val modeBtns = choiceButtons(listOf(getString(R.string.br_original), getString(R.string.br_smart)), { if (smart.enabled(this)) 1 else 0 }) { i ->
            smart.setEnabled(this, i == 1)
        }.onEach { small(it) }
        androidx.core.content.ContextCompat.getDrawable(this, R.drawable.ic_smart)?.mutate()?.let { star ->
            star.setTint(color(R.color.text_value)); star.setBounds(0, 0, dp(18), dp(18))
            modeBtns[1].text = android.text.SpannableString("*" + getString(R.string.br_smart)).apply {
                setSpan(app.mg4dash.ui.CenteredIconSpan(star, dp(6)), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        val autoTitle = getString(R.string.br_auto)
        val autoHelp = Rows.Help(this, autoTitle, getString(R.string.br_auto_desc), pageContext)
        line(p, autoTitle, null, *modeBtns, help = autoHelp)
        p.addView(autoHelp.caption(topDp = 6, bottomDp = 2))
        // The learnt curve: the current look's at first, the other one by Sombre | Clair (its own curve, edited too)
        val activeLight = smart.isLight(this)
        var shownLight = activeLight
        fun countText() = getString(R.string.br_curve_counts, smart.curve(this, false).points.size, smart.curve(this, true).points.size)
        lateinit var deleteBtn: View
        lateinit var view: app.mg4dash.brightness.CurveView
        val looks = choiceButtons(listOf(getString(R.string.br_look_dark), getString(R.string.br_look_light)).mapIndexed { i, s ->
            if ((i == 1) == activeLight) "$s  •" else s   // the active look's mark
        }, { if (shownLight) 1 else 0 }) { i -> shownLight = i == 1; view.set(smart.curve(this, shownLight)) }.onEach { small(it) }
        val seg = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        looks.forEachIndexed { i, b -> seg.addView(b, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = dp(4) }) }
        lateinit var showBtn: Button
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        showBtn = small(button(getString(R.string.br_curve_show)) {
            val open = box.visibility != View.VISIBLE
            box.visibility = if (open) View.VISIBLE else View.GONE
            seg.visibility = box.visibility
            showBtn.text = getString(if (open) R.string.br_curve_hide else R.string.br_curve_show)
            if (open) view.set(smart.curve(this, shownLight))
        }) as Button
        val curveTitle = getString(R.string.br_curve)
        val curveHelp = Rows.Help(this, curveTitle, getString(R.string.br_curve_hint), pageContext)
        val learnt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val count = line(learnt, curveTitle, countText(), seg, showBtn, help = curveHelp)
        view = app.mg4dash.brightness.CurveView(pageContext, smart.curve(this, shownLight), { smart.levelNow(this) },
            onChange = { c -> smart.save(this, c, shownLight); count.text = countText() },
            onSelect = { on -> deleteBtn.isEnabled = on; deleteBtn.alpha = if (on) 1f else 0.4f })
        view.onLongPress = {
            app.mg4dash.ui.SourceMenu.ask(this, view, getString(R.string.br_erase_title), getString(R.string.br_erase_msg),
                listOf(getString(R.string.br_erase_this), getString(R.string.br_erase_all))) { i ->
                if (i == 0) smart.resetLook(this, shownLight) else smart.reset(this, all = true)
                view.set(smart.curve(this, shownLight)); count.text = countText()
            }
        }
        box.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        deleteBtn = small(button(getString(R.string.br_point_delete)) { view.deleteSelected() }).apply { isEnabled = false; alpha = 0.4f }
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
            addView(curveHelp.caption(),
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) })
            addView(deleteBtn)
        }, LinearLayout.LayoutParams(-1, -2))
        learnt.addView(box, LinearLayout.LayoutParams(-1, -2))
        // Last: shown in Advanced only
        p.addView(learnt, LinearLayout.LayoutParams(-1, -2))
    }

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

    private class SettingsPanel(heading: TextView) : LinearLayout(heading.context) {
        val label = heading
        init { addView(heading) }
    }

    private fun panel(parent: LinearLayout, title: String): SettingsPanel {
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

    private fun text(parent: LinearLayout, value: String, colorRes: Int): TextView =
        TextView(pageContext).apply {
            text = value; setTextColor(color(colorRes)); windowTextSize(app.mg4dash.ui.Rows.SUB_SP)
            setPadding(0, dp(6), 0, dp(2))
        }.also { parent.addView(it) }

    private fun explain(panel: SettingsPanel, title: Int, detail: CharSequence, captionParent: LinearLayout = panel) {
        val help = Rows.Help(this, getString(title), detail, pageContext)
        panel.removeView(panel.label)
        panel.addView(help.heading(panel.label), 0)
        captionParent.addView(help.caption(topDp = 6, bottomDp = 2), LinearLayout.LayoutParams(-1, -2))
    }

    private fun button(label: String, viewContext: Context = pageContext, onClick: () -> Unit): Button =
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
    private fun toggle(parent: LinearLayout, labelRes: Int, descRes: Int?, get: () -> Boolean, set: (Boolean) -> Unit): () -> Unit {
        val sw = app.mg4dash.ui.SwitchView(this).apply { on = get() }
        val line = Rows.rowWithHelp(this, getString(labelRes, "").trimEnd(' ', ':', ' ', ' '), descRes?.let { getString(it) }, sw, pageContext) {
            set(!get()); sw.on = get()
        }
        app.mg4dash.ui.Rows.add(parent, line)
        return { sw.on = get() }
    }

    /** Single choice buttons: the active one is coloured, and the colour follows the choice at once. */
    /** "Label — drop-down menu" line (same menu as the card's sources). */
    private fun dropdown(parent: LinearLayout, label: String, labels: List<String>, current: () -> Int, onPick: (Int) -> Unit): TextView {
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

    private fun choiceButtons(labels: List<String>, current: () -> Int, onPick: (Int) -> Unit): Array<Button> {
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

    private fun row(parent: LinearLayout, vararg views: View) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        views.forEachIndexed { i, v ->
            r.addView(v, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = dp(10) })
        }
        parent.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    private fun color(res: Int) = app.mg4dash.ui.Themes.color(this, res)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
