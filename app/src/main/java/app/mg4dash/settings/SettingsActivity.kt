package app.mg4dash.settings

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


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (app.mg4dash.system.Maintenance.closeIfOn(this)) { closedForMaintenance = true; return }
        prefs = Prefs(this)
        app.mg4dash.ui.Themes.apply(this)
        themeSig = app.mg4dash.ui.Themes.signature(this)
        // The speed camera alerter's own page (17/11): a long press on its card
        // A single scrolling area: two columns of categories, under a fixed banner
        // (title, log, close) that leaves room for the fog light button.
        // The screen's margins as home's (Grand affichage: enlarged like its bar, which then sits where home's does)
        val bd = app.mg4dash.ui.Dock.sized(this).resources.displayMetrics.density
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((16 * bd).toInt(), (12 * bd).toInt(), (16 * bd).toInt(), (12 * bd).toInt()) }
        val vertical = app.mg4dash.ui.Dock.vertical(this)
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(TextView(pageContext).apply {
            text = getString(R.string.st_settings); setTextColor(color(R.color.text_value))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.WINDOW_TITLE_SP); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        var touches = 0; var firstTouch = 0L
        titleBox.addView(TextView(pageContext).apply {
            text = "MG4Dash " + BuildConfig.VERSION_NAME; setTextColor(color(R.color.text_title)); setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.SUB_SP)
            // Five touches within 3 s: the diagnostic mode on or off (the energy recorder in System)
            setOnClickListener {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - firstTouch > 3_000) { firstTouch = now; touches = 0 }
                if (++touches == 5) {
                    val on = !prefs.raw.getBoolean("diag_mode", false)
                    prefs.raw.edit().putBoolean("diag_mode", on).apply()
                    app.mg4dash.ui.Toasts.show(this@SettingsActivity, if (on) R.string.st_diag_on else R.string.st_diag_off)
                    recreate()
                }
            }
        })
        top.addView(titleBox, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = if (vertical) dp(12) else dp(app.mg4dash.ui.Kit.fogSafeDp(this@SettingsActivity) - 8); rightMargin = dp(36) })
        // Tabs (setting themes) in the banner, next to the title: text underlined in the theme's colour when chosen
        val tabBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(tabBar, LinearLayout.LayoutParams(0, dp(72), 1f))
        // Profiles (study v4, step 10): the current one, its menu on every tab
        top.addView(ProfileWindow.button(this, pageContext) { recreate() }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(16) })
        top.addView(app.mg4dash.ui.Rows.closeButton(this) { finish() })
        root.addView(top, LinearLayout.LayoutParams(-1, -2))
        root.addView(app.mg4dash.ui.Rows.divider(this), LinearLayout.LayoutParams(-1, maxOf(1, dp(1))).apply { bottomMargin = dp(12) })
        val pages = android.widget.FrameLayout(this)
        root.addView(pages, LinearLayout.LayoutParams(-1, 0, 1f))
        val tabViews = mutableListOf<View>(); val tabChips = mutableListOf<TextView>()
        fun showTab(i: Int) {
            tabViews.forEachIndexed { k, v -> v.visibility = if (k == i) View.VISIBLE else View.GONE }
            tabChips.forEachIndexed { k, c -> c.isSelected = k == i; c.typeface = Typeface.create(if (k == i) "sans-serif-medium" else "sans-serif", Typeface.NORMAL) }
            prefs.raw.edit().putInt("settings_tab", i).apply()
        }
        /** A tab: two columns of panels in a scrolling area. */
        fun tab(label: Int, leftWeight: Float = 1f): Pair<LinearLayout, LinearLayout> {
            val i = tabViews.size
            val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            cols.addView(l, LinearLayout.LayoutParams(0, -2, leftWeight).apply { rightMargin = dp(8) })
            cols.addView(r, LinearLayout.LayoutParams(0, -2, 2f - leftWeight).apply { leftMargin = dp(8) })
            // Room under the last panel (24/11: its bottom edge was cut), its outline and shadow in sight at the end.
            // No fading edge (29/11): it drew a bar a little above the bottom, white in the day and black at night,
            // over the last lines of text
            val sv = ScrollView(this).apply {
                isVerticalScrollBarEnabled = true; isVerticalFadingEdgeEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
                addView(cols); setPadding(0, 0, 0, dp(24)); clipToPadding = false
            }
            pages.addView(sv, android.widget.FrameLayout.LayoutParams(-1, -1)); tabViews += sv
            val chip = tabLabel(getString(label)).apply { setOnClickListener { showTab(i) } }
            tabBar.addView(chip, LinearLayout.LayoutParams(-2, -1).apply { if (i > 0) leftMargin = dp(10) }); tabChips += chip
            return l to r
        }
        // Tabs, one rule each: Screen = what home shows and how; Appearance = colours, light, day and night; General =
        // formats, typing, startup sound, mobile data; System = the app; Windows. The media's settings: on its card (28/11)
        val (homeL, homeR) = tab(R.string.st_tab_screen)
        val (lookL, lookR) = tab(R.string.st_tab_look)
        val (genL, genR) = tab(R.string.st_tab_general)
        val (sysL, sysR) = tab(R.string.st_tab_system)
        // Last, so the saved tab numbers stay the same (28/11)
        val (winL, winR) = tab(R.string.st_tab_windows, leftWeight = 0.84f)
        // Same dock (or vertical bar) as the other pages
        val dock = LinearLayout(this)
        root.addView(dock, LinearLayout.LayoutParams(-1, dp(84)).apply { topMargin = dp(12) })
        app.mg4dash.ui.Dock.mount(this, root, dock, app.mg4dash.ui.Dock.Page.SETTINGS)
        setContentView(root)
        app.mg4dash.ui.FadeOutline.applyTo(root)

        // ════ Home tab: layout and map ════
        val style = panel(homeL, getString(R.string.st_style))
        explain(style, R.string.st_style, getString(R.string.st_style_desc))
        // Three styles (study v4, step 8): Standard ▾ and Grand affichage ▾ each open their own menu of layouts (with
        // their drawing), Simple stays as it is; each style keeps its layout and cards, the edit mode changes them
        lateinit var paintStyle: () -> Unit
        fun styleMenu(v: View, big: Boolean) = app.mg4dash.ui.LayoutPicker.show(this, v,
            app.mg4dash.ui.HomeSlots.layoutOf(prefs, big).takeIf { (prefs.homeStyle == Prefs.STYLE_BIG) == big && prefs.homeStyle != 1 && prefs.homeStyle != Prefs.STYLE_HERO }, big = big) {
            app.mg4dash.ui.HomeSlots.choose(prefs, it); paintStyle()
        }
        val (heroBtn) = choiceButtons(listOf(getString(R.string.st_style_hero)), { if (prefs.homeStyle == Prefs.STYLE_HERO) 0 else -1 }) { prefs.homeStyle = Prefs.STYLE_HERO; paintStyle() }
        val (layoutBtn) = choiceButtons(listOf(getString(R.string.st_style_standard) + "   ▾"), { if (prefs.homeStyle != 1 && prefs.homeStyle != Prefs.STYLE_BIG && prefs.homeStyle != Prefs.STYLE_HERO) 0 else -1 }) {}
        layoutBtn.setOnClickListener { styleMenu(it, big = false) }
        // Grand affichage (accessibility): everything bigger; Settings itself keeps its size
        val (bigBtn) = choiceButtons(listOf(getString(R.string.st_style_big) + "   ▾"), { if (prefs.homeStyle == Prefs.STYLE_BIG) 0 else -1 }) {}
        bigBtn.setOnClickListener { styleMenu(it, big = true) }
        val (simpleBtn) = choiceButtons(listOf(getString(R.string.st_style_simple)), { if (prefs.homeStyle == 1) 0 else -1 }) { prefs.homeStyle = 1; paintStyle() }
        row(style, heroBtn, layoutBtn)
        row(style, bigBtn, simpleBtn)
        val editBtn = button(getString(R.string.ly_edit)) {
            startActivity(android.content.Intent(this, app.mg4dash.MainActivity::class.java)
                .putExtra(app.mg4dash.ui.CardsEditor.EXTRA_EDIT, true)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        }
        // Cards offered: the cards switched off leave the edit mode and the home screen (with many cards, a shorter list)
        val cardsBtn = button(getString(R.string.st_cards_offered)) { cardsOffered() }
        row(style, editBtn, cardsBtn)
        paintStyle = {
            heroBtn.isSelected = prefs.homeStyle == Prefs.STYLE_HERO
            simpleBtn.isSelected = prefs.homeStyle == 1
            layoutBtn.isSelected = prefs.homeStyle != 1 && prefs.homeStyle != Prefs.STYLE_BIG && prefs.homeStyle != Prefs.STYLE_HERO
            bigBtn.isSelected = prefs.homeStyle == Prefs.STYLE_BIG
            listOf(layoutBtn to false, bigBtn to true).forEach { (btn, big) ->
                btn.setCompoundDrawablesRelativeWithIntrinsicBounds(app.mg4dash.ui.LayoutPicker.glyph(this, app.mg4dash.ui.HomeSlots.layoutOf(prefs, big)), null, null, null)
                btn.setPadding(dp(18), 0, dp(16), 0)
            }
            (editBtn.parent as View).visibility = if (prefs.homeStyle == 1 || prefs.homeStyle == Prefs.STYLE_HERO) View.GONE else View.VISIBLE
        }
        paintStyle()
        // Menu bar: at the bottom, or vertical on the driver's side (read from the car), left or right (#75)
        val barP = panel(homeR, getString(R.string.st_bar_section))
        // Grand affichage (#175): the bar stays on the side, the bottom choice greyed; the saved choice comes back after
        val big = app.mg4dash.ui.BigDisplay.on(this)
        val barLabels = listOf(R.string.st_bar_bottom, R.string.st_bar_auto, R.string.st_bar_left, R.string.st_bar_right).map { getString(it) }
        fun barShown() = if (!prefs.verticalDock && !big) 0 else 1 + prefs.barSide.coerceIn(0, 2)
        val barDrop = app.mg4dash.ui.Rows.value(pageContext, barLabels[barShown()])
        app.mg4dash.ui.Rows.add(barP, app.mg4dash.ui.Rows.row(pageContext, getString(R.string.st_bar), if (big) getString(R.string.st_bar_big) else null, barDrop) {
            app.mg4dash.ui.SourceMenu.choose(this, barDrop, barLabels, barShown(), disabled = if (big) setOf(0) else emptySet(),
                sub = if (big) getString(R.string.st_bar_big) else null) {
                prefs.verticalDock = it > 0
                if (it > 0) prefs.barSide = it - 1
                app.mg4dash.ui.Themes.publish(this); recreate()
            }
        })
        toggle(barP, R.string.st_slim_dock, R.string.st_slim_dock_desc, { prefs.dockSlim }) { prefs.dockSlim = it; if (it) { prefs.verticalDock = true; prefs.wideBar = false }; recreate() }
        toggle(barP, R.string.st_dock_map, R.string.st_dock_map_desc, { prefs.dockShowMap }) { prefs.dockShowMap = it; recreate() }
        toggle(barP, R.string.st_wide_bar, R.string.st_wide_bar_desc, { prefs.wideBar }) { prefs.wideBar = it; if (it) prefs.dockSlim = false; recreate() }
        // Shortcuts menu pulled down from the top; also hides MG's fog light button (gives its corner back)
        toggle(barP, R.string.st_shortcuts_menu, R.string.st_shortcuts_menu_desc, { prefs.shortcutsMenu }) {
            prefs.shortcutsMenu = it; app.mg4dash.system.FogOverlay.settingChanged(this); app.mg4dash.ui.ShortcutsPanel.GlobalStrip.update(this)
            app.mg4dash.ui.Toasts.show(this, getString(R.string.st_shortcuts_menu_restart), long = true)
            app.mg4dash.ui.Themes.publish(this); recreate()
        }
        // The bar's Android Auto button: its app chosen by a long press on it, no longer here (28/11)
        // Shared by every profile: MG's fog button is hidden by an overlay the car only reads at its start
        text(barP, getString(R.string.pf_all), R.color.text_title)
        // Full screen and the top bar hidden during calls: always (24/11, their settings are gone)
        // Audio source: drop-down menu (same style as the card menus)
        row(style, button(getString(R.string.tu_show)) {
            startActivity(android.content.Intent(this, app.mg4dash.MainActivity::class.java)
                .putExtra(app.mg4dash.ui.Tutorial.EXTRA_SHOW, true)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        })

        // ════ Vehicle tab: units, equipment, climate, and startup sound ════
        val wheelPanel = panel(genR, getString(R.string.wh_title))
        row(wheelPanel, button(getString(R.string.wh_configure)) { WheelWindow(this).show() })
        text(wheelPanel, getString(R.string.pf_all), R.color.text_title)
        // Home Assistant back in General (28/11), between the wheel's shortcuts and the 4G data
        val ha = panel(genR, "Home Assistant")
        app.mg4dash.ui.Rows.add(ha, app.mg4dash.ui.Rows.row(pageContext, getString(R.string.st_ha_settings),
            prefs.haUrl.takeIf { it.isNotBlank() }?.let { getString(R.string.st_ha_url, it) } ?: getString(R.string.st_ha_setup_hint),
            app.mg4dash.ui.Rows.chevron(pageContext)) { HaWindow.show(this) })
        // Language, units, tyre pressure and clock in one window (29/11); the row recalls what is shown now
        val formats = panel(genL, getString(R.string.st_lang_formats).uppercase())
        lateinit var formatsRow: LinearLayout
        formatsRow = app.mg4dash.ui.Rows.row(pageContext, formatsSummary(), getString(R.string.st_lang_formats_desc), app.mg4dash.ui.Rows.chevron(pageContext)) {
            languageAndFormats { (formatsRow.getChildAt(0) as? LinearLayout)?.let { (it.getChildAt(0) as? TextView)?.text = formatsSummary() } }
        }
        app.mg4dash.ui.Rows.add(formats, formatsRow)
        // Heated seats and wheel, climate hold, SAIC climate window: in the climate card's options (24/11)
        // Drive mode and regeneration by profile: in the profiles' window (24/11)
        val typing = panel(genL, getString(R.string.st_input))
        toggle(typing, R.string.st_own_keyboard, R.string.st_own_keyboard_desc, { prefs.ownKeyboard }) { prefs.ownKeyboard = it }


        // ════ Appearance tab: theme and effects ════
        val theme = panel(lookL, getString(R.string.st_theme))
        // Brightness (smart brightness, 20/11): right under the theme, with the rest of the look
        dropdown(theme, getString(R.string.st_theme_mode), listOf(R.string.st_mode_auto, R.string.st_mode_dark, R.string.st_mode_light).map { getString(it) }, { prefs.themeMode }) {
            if (prefs.themeMode != it) { prefs.themeMode = it; onThemeChanged() }
        }
        toggle(theme, R.string.st_night_sun, R.string.st_night_sun_desc, { prefs.nightBySun }) { prefs.nightBySun = it; app.mg4dash.ui.Themes.publish(this) }
        // Today's times at the car's position, for information
        text(theme, app.mg4dash.system.SunTimes.position(this)?.let { (lat, lon) ->
            app.mg4dash.system.SunTimes.of(lat, lon)?.let { (rise, set) ->
                val f = android.text.format.DateFormat.getTimeFormat(this)
                getString(R.string.st_night_sun_today, f.format(java.util.Date(set)), f.format(java.util.Date(rise)))
            }
        } ?: getString(R.string.st_night_sun_nopos), R.color.text_sub)
        // Only in Automatic (24/11): greyed in Light or Dark
        // the night row and today's times under it
        val auto = prefs.themeMode == 0
        listOf(theme.getChildAt(theme.childCount - 2), theme.getChildAt(theme.childCount - 1)).forEach { it.alpha = if (auto) 1f else 0.4f; it.isEnabled = auto }
        dropdown(theme, getString(R.string.st_panel_outline), listOf(R.string.st_panel_fade, R.string.st_panel_full, R.string.st_panel_none).map { getString(it) }, { prefs.panelOutline }) {
            if (prefs.panelOutline != it) { prefs.panelOutline = it; recreate() }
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
        picturesSetting(theme)
        explain(theme, R.string.st_theme, getString(R.string.st_theme_desc))

        // Battery (model, reference capacity, health): on the Energy page (24/11)
        app.mg4dash.energy.BatteryCapacity.apply(this)
        // MG4 XPower: in the power card's options (24/11)
        // V2L on plugging in, consumption when stopped and the kWh price: in the energy and consumption cards' options and the Trips page (24/11)
        // Brightness at the top of the right column, above the live power (20/11)
        brightnessSetting(panel(lookR, getString(R.string.br_title)))
        // The live power's effects and sounds: in the power card's options (24/11); the startup sound here, under Sounds
        // Startup sound in General (28/11: the Media and sound tab is gone, the media's settings on its card's long press)
        soundTriggersSetting(panel(genL, getString(R.string.st_sound_trigger).uppercase()))

        // ════ Right column: system, connections, diagnostic ════

        // ── Car home screen and startup ──
        val valet = panel(sysL, getString(R.string.st_home))
        homeState = text(valet, "", R.color.text_sub)
        // Another launcher's startup screen ties with ours before the unlock: ours is off, said here (#222)
        if (!BuildConfig.MOCK || app.mg4dash.system.BootScreenGuard.demo != null) {
            val others = app.mg4dash.system.BootScreenGuard.demo ?: app.mg4dash.system.BootScreenGuard.conflicting(this).map { p ->
                try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() } catch (_: Exception) { p }
            }
            if (others.isNotEmpty()) text(valet, getString(R.string.st_boot_screen_conflict, others.joinToString()), R.color.accent_danger)
        }
        explain(valet, R.string.st_home, getString(R.string.st_home_desc) + "\n\n" + getString(R.string.st_rescue_note))
        row(valet,
            button(getString(R.string.st_replace)) { confirmReplace() },
            button(getString(R.string.st_valet)) { confirmValet() },
        )

        // ── Update from GitHub ──
        val upd = panel(sysL, getString(R.string.st_update))
        val appNew = prefs.raw.getString("upd_new_app", null)?.takeIf { app.mg4dash.system.Updater.isNewer(it) }
        val checked = prefs.raw.getLong("upd_checked_at", 0L) > 0L
        val (updState, updButton) = updateLine(upd, "MG4Dash", when {
            appNew != null -> updateAvailable(BuildConfig.VERSION_NAME, appNew)
            checked -> getString(R.string.st_upd_current, BuildConfig.VERSION_NAME)
            else -> BuildConfig.VERSION_NAME
        }, appNew)
        // Progress of the download and the installation, under the line (the task goes on out of this screen)
        val updBar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(color(R.color.text_value))
        }
        upd.addView(updBar, LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(8) })
        val U = app.mg4dash.system.Updater
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                U.state.collect { s ->
                    U.stateText(this@SettingsActivity, s)?.let { updState.text = it }
                    updBar.visibility = if (s.busy) View.VISIBLE else View.GONE
                    updBar.isIndeterminate = s !is app.mg4dash.system.Updater.State.Downloading
                    if (s is app.mg4dash.system.Updater.State.Downloading) updBar.progress = s.pct
                    // Greyed while it runs; Try again after a failure
                    updButton.isEnabled = !s.busy
                    if (s is app.mg4dash.system.Updater.State.Failed) updButton.text = getString(R.string.upd_try_again)
                }
            }
        }
        fun install(r: app.mg4dash.system.Updater.Release) {
            if (!U.start(this, r)) updState.text = getString(if (app.mg4dash.system.InstallGate.allowed(this)) R.string.st_update_busy else R.string.st_update_error)
        }
        updButton.setOnClickListener {
            // After a failure: the same release again, at once, if it is still newer; otherwise a new check (02/12:
            // an old failure stayed on the line and "Try again" never checked GitHub)
            U.retries(U.state.value)?.let { install(it); return@setOnClickListener }
            U.forget(); updButton.text = getString(R.string.st_update_check)
            if (app.mg4dash.system.DataUsage.updatesBlocked(this)) { updState.text = getString(R.string.du_updates_wait); return@setOnClickListener }
            updState.text = getString(R.string.st_update_checking)
            lifecycleScope.launch {
                var failed = false
                var error: Exception? = null
                // Updates on Wi-Fi only: one more try a moment later before an error (02/12: the Wi-Fi just joined)
                fun once(): app.mg4dash.system.Updater.Release? = app.mg4dash.system.Updater.latest(prefs.updateBeta)
                val r = withContext(Dispatchers.IO) { try { try { once() } catch (first: Exception) {
                    if (!app.mg4dash.system.Updater.retryCheck(DataUsage.updatesWifiOnly(this@SettingsActivity))) throw first
                    Log.i("Update", "check failed (${first.message}), Wi-Fi only: once more in ${app.mg4dash.system.Updater.RETRY_MS / 1000} s")
                    Thread.sleep(app.mg4dash.system.Updater.RETRY_MS); once()
                } } catch (e: Exception) {
                    // "No internet" only when Android has no working network either; otherwise GitHub was not reached (02/12)
                    Log.w("Update", "${e.message}"); failed = true; error = e; null } }
                val newer = r?.takeIf { app.mg4dash.system.Updater.isNewer(it.version) }
                if (!failed) app.mg4dash.ui.UpdatePrompt.remember(this@SettingsActivity, app = r?.version)
                if (newer != null) {
                    updButton.text = getString(R.string.st_upd_install_ver, newer.version)
                }
                updState.text = when {
                    failed -> app.mg4dash.system.Updater.errorText(this@SettingsActivity, error)
                    newer != null -> updateAvailable(BuildConfig.VERSION_NAME, r.version)
                    else -> getString(R.string.st_upd_current, BuildConfig.VERSION_NAME)
                }
                // New version: release notes and Install / Cancel choice
                if (newer != null && !isFinishing) {
                    val notes = ScrollView(this@SettingsActivity).apply {
                        setPadding(dp(24), dp(8), dp(24), 0)
                        addView(LinearLayout(this@SettingsActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            // Download size and advised connection, in orange and before the notes
                            addView(TextView(this@SettingsActivity).apply {
                                text = app.mg4dash.system.Updater.dataWarning(this@SettingsActivity, newer); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                                setTextColor(color(R.color.accent_heat)); setPadding(0, 0, 0, dp(10))
                            })
                            addView(TextView(this@SettingsActivity).apply {
                                text = app.mg4dash.system.Updater.plainNotes(newer.notes); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                                setTextColor(color(R.color.text_value)); setLineSpacing(0f, 1.15f)
                            })
                        })
                    }
                    lateinit var w: android.app.AlertDialog
                    w = app.mg4dash.ui.Windows.show(this@SettingsActivity, getString(R.string.st_update_available, BuildConfig.VERSION_NAME, newer.version), notes,
                        widthDp = 1100, buttons = listOf(app.mg4dash.ui.Rows.actionButton(this@SettingsActivity, getString(R.string.st_update_install)) { w.dismiss(); install(newer) }))
                }
            }
        }
        radioDashUpdate(upd)
        airlinkUpdate(upd)
        val engineShown = webEngine(upd)
        explain(upd, R.string.st_update, getString(R.string.st_upd_note, app.mg4dash.system.RadioDashUpdater.TESTED_ON) +
            (if (engineShown) "\n\n" + getString(R.string.st_web_engine_note) else ""))
        toggle(upd, R.string.st_update_auto, R.string.st_update_auto_desc, { prefs.updateAuto }) { prefs.updateAuto = it }
        toggle(upd, R.string.st_update_beta, null, { prefs.updateBeta }) { prefs.updateBeta = it }
        // Uninstalling MG4Dash, MG4Radio or MG4Link (19/11, #111): one button, its window explains each one
        row(upd, button(getString(R.string.un_button)) { app.mg4dash.ui.UninstallWindow.show(this) { if (!isFinishing && !isDestroyed) recreate() } }.apply { setTextColor(color(R.color.accent_danger)) })

        // ── Settings backup on the USB stick (#129): under Update ──
        val bk = panel(sysR, getString(R.string.bk_title))
        explain(bk, R.string.bk_title, getString(R.string.bk_desc))
        val bkStatus = text(bk, "", R.color.text_value).apply { visibility = View.GONE }
        fun bkSay(s: String) { bkStatus.text = s; bkStatus.visibility = View.VISIBLE }
        val bkSave = button(getString(R.string.bk_save)) {}
        val bkRestore = button(getString(R.string.bk_restore)) {}
        row(bk, bkSave, bkRestore)
        toggle(bk, R.string.bk_history, R.string.bk_history_desc, { prefs.raw.getBoolean("backup_history", true) }) { prefs.raw.edit().putBoolean("backup_history", it).apply() }
        toggle(bk, R.string.bk_token, R.string.bk_token_desc, { prefs.raw.getBoolean("backup_token", false) }) { prefs.raw.edit().putBoolean("backup_token", it).apply() }
        // The status line under the options
        (bkStatus.parent as LinearLayout).removeView(bkStatus); bk.addView(bkStatus)
        fun paintBk() {
            val stick = app.mg4dash.system.UsbExport.stick(this) != null
            listOf(bkSave, bkRestore).forEach { it.isEnabled = stick; it.setTextColor(color(if (stick) R.color.text_value else R.color.text_disabled)) }
            if (!stick && bkStatus.visibility != View.VISIBLE) bkSay(getString(R.string.bk_no_usb))
            else if (stick && bkStatus.text == getString(R.string.bk_no_usb)) bkStatus.visibility = View.GONE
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

        // Weather (the cards' options) and Home Assistant (its own page) left the Connections tab, which is gone (24/11)

        // Home Assistant: its own page, from the shortcuts card's options and a shortcut's menu (24/11)

        // ── Diagnostic: compatibility, log, recorder ──
        val diag = panel(sysR, getString(R.string.st_diag))
        text(diag, getString(R.string.st_compat_fw, app.mg4dash.system.Firmware.version, app.mg4dash.system.Firmware.gen.name), R.color.text_value)
            .apply { setOnLongClickListener { sprChrgTest(); true } }   // hidden test, reserved for trials
        text(diag, getString(if (app.mg4dash.system.Firmware.tested) R.string.st_compat_tested else R.string.st_compat_beta), R.color.text_title)
        row(diag,
            button(getString(R.string.st_compat_run)) { Thread { app.mg4dash.car.CarProps.dumpAll() }.start(); Compat.show(this) },
            button(getString(R.string.st_log)) { showLogDialog() },
        )
        // Official releases write errors only (06/12): the whole log back on to reproduce a problem
        toggle(diag, R.string.st_log_full, R.string.st_log_full_desc, { prefs.logFull }) {
            prefs.logFull = it; Log.diskErrorsOnly = !it
            Log.i("Settings", "whole log on disk ${if (it) "on" else "off"}")
        }
        // Storage (26/11: the head unit was full): free space, a warning under 500 MB, cleaning now
        val store = text(diag, "", R.color.text_value)
        val storeLow = text(diag, getString(R.string.st_storage_low), R.color.accent_heat)
        fun showStorage() {
            val (free, total) = app.mg4dash.system.StorageCleaner.space()
            fun mb(b: Long) = android.text.format.Formatter.formatShortFileSize(this, b)
            store.text = getString(R.string.st_storage, mb(free), mb(total))
            storeLow.visibility = if (total > 0 && free < app.mg4dash.system.StorageCleaner.LOW_BYTES) View.VISIBLE else View.GONE
        }
        showStorage()
        row(diag, button(getString(R.string.st_storage_clean)) {
            Thread { app.mg4dash.system.StorageCleaner.run(this, "settings"); runOnUiThread { showStorage() } }.start()
        })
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
        // Diagnostic only (24/11): shown in the diagnostic mode, five touches on the version in the banner
        if (prefs.raw.getBoolean("diag_mode", false) || prefs.energyLog)
            toggle(diag, R.string.st_energy_log, R.string.st_energy_log_desc, { prefs.energyLog }) { prefs.energyLog = it }

        // ════ 4G data (24/11, once a tab): this month here, the whole detail (months, days, alert, reset) in a window ════
        val data = panel(genR, getString(R.string.du_tab).uppercase())
        val last30 = TextView(pageContext)
        app.mg4dash.ui.Rows.add(data, app.mg4dash.ui.Rows.row(pageContext, getString(R.string.du_last30), null, last30.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); setTextColor(color(R.color.text_value))
            text = DataUsage.last?.let { DataUsage.format(this@SettingsActivity, it.total) } ?: "—"
        }, null))
        app.mg4dash.ui.Rows.add(data, app.mg4dash.ui.Rows.row(pageContext, getString(R.string.du_detail_open), getString(R.string.du_detail_open_desc), app.mg4dash.ui.Rows.chevron(pageContext)) {
            val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            cols.addView(l, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
            cols.addView(r, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
            val live = dataTab(l, r)
            app.mg4dash.ui.Windows.show(this, getString(R.string.du_tab), cols, widthDp = 1760, onDismiss = {
                DataUsage.unlisten(live)
                if (dataListener === live) dataListener = null
            })
        })

        windowsTab(winL, winR)

        refreshHome()
        // The 4G data tab comes before System (1.7.3): a saved System tab stays System
        if (!prefs.raw.contains("settings_tabs_v2")) {
            val t = prefs.raw.getInt("settings_tab", 0)
            prefs.raw.edit().putBoolean("settings_tabs_v2", true).putInt("settings_tab", if (t >= 4) t + 1 else t).apply()
        }
        // The Connections tab is gone (24/11): a saved later tab stays the same tab, a saved Connections opens Home
        if (!prefs.raw.contains("settings_tabs_v3")) {
            val t = prefs.raw.getInt("settings_tab", 0)
            prefs.raw.edit().putBoolean("settings_tabs_v3", true).putInt("settings_tab", if (t > 3) t - 1 else if (t == 3) 0 else t).apply()
        }
        if (!prefs.raw.contains("settings_tabs_v4")) {
            val t = prefs.raw.getInt("settings_tab", 0)
            prefs.raw.edit().putBoolean("settings_tabs_v4", true).putInt("settings_tab", if (t == 2) 3 else t).apply()
        }
        // The Media and sound tab is gone (28/11): a saved later tab stays the same tab, a saved Media opens Screen
        if (!prefs.raw.contains("settings_tabs_v5")) {
            val t = prefs.raw.getInt("settings_tab", 0)
            prefs.raw.edit().putBoolean("settings_tabs_v5", true).putInt("settings_tab", if (t > 2) t - 1 else if (t == 2) 0 else t).apply()
        }
        val asked = intent.getIntExtra(EXTRA_TAB, -1)
        showTab((if (asked >= 0) asked else prefs.raw.getInt("settings_tab", 0)).coerceIn(0, tabViews.size - 1))
    }

    companion object {
        /** Tab to open (index), e.g. [TAB_DATA] from the 4G data alert. */
        const val EXTRA_TAB = "tab"
        /** The 4G data's settings, in General (24/11). */
        const val TAB_DATA = 2
        /** Opens the Home Assistant page (address, token, test) instead of the settings. */

        /** Home Assistant's settings (24/11: a window like the others, no longer a page). */
        fun openHa(context: android.content.Context) { (context as? android.app.Activity)?.let { HaWindow.show(it) } }
    }

    // ── Windows (28/11): the automatic close when leaving the car (WinClose's logic) and the windows' travel time ──
    private fun windowsTab(left: LinearLayout, right: LinearLayout) {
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

        val win = panel(right, getString(R.string.wc_panel_windows)); currentPanel = win
        // MG4Control's own close would fight this one
        val windowDetails = getString(R.string.wc_sensor_note)
        val conflict = runCatching { packageManager.getPackageInfo("com.mg4.control", 0) }.isSuccess
        explain(win, R.string.wc_panel_windows, if (conflict) windowDetails + "\n\n" + getString(R.string.wc_mg4control) else windowDetails)
        // Each window without a sensor timed by the user (29/11, after MG4Control): its times replace the travel time
        if (app.mg4dash.car.CarWindows.available) {
            val cal = panel(right, getString(R.string.wcal_panel))
            explain(cal, R.string.wcal_panel, getString(R.string.wcal_desc))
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
                setTextSize(TypedValue.COMPLEX_UNIT_SP, app.mg4dash.ui.Rows.HEADER_SP)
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
                    text = getString(name); setTextColor(color(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); maxLines = 2
                }, LinearLayout.LayoutParams(0, -2, 1f))
                for ((open, way) in listOf(true to R.string.wcal_down, false to R.string.wcal_up))
                    line.addView(stepperFor(w, name, open, way).view, LinearLayout.LayoutParams(stepperW, -2).apply { leftMargin = gap })
                val label = if (app.mg4dash.car.CarWindows.calibration(w, this) != null) R.string.wcal_recalibrate else R.string.wcal_calibrate
                line.addView(app.mg4dash.ui.Rows.actionButton(pageContext, getString(label)) { WindowCalibration.show(this, w, getString(name)) { recreate() } },
                    LinearLayout.LayoutParams(buttonW, -2).apply { leftMargin = gap })
                if (w != WindowCalibration.WINDOWS.first().first) cal.addView(app.mg4dash.ui.Rows.divider(this), LinearLayout.LayoutParams(-1, maxOf(1, dp(1) / 2)))
                cal.addView(line, LinearLayout.LayoutParams(-1, -2))
            }
            val reset = app.mg4dash.ui.Rows.actionButton(pageContext, getString(R.string.wc_reset)) { app.mg4dash.car.CarWindows.clearCalibrations(this); recreate() }
            Rows.add(cal, Rows.rowWithHelp(this, getString(R.string.wc_reset), getString(R.string.wcal_default_desc), reset, pageContext, null))
        }
        currentPanel = null
    }

    /** The panel the Windows tab's steppers go into. */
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
            setTextColor(color(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); includeFontPadding = false
        }
        big.addView(amount)
        big.addView(TextView(pageContext).apply {
            text = getString(R.string.du_used_of, DataUsage.formatRound(this@SettingsActivity, DataUsage.MG_LIMIT))
            setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); setPadding(dp(12), 0, 0, dp(3))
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
            text = getString(R.string.du_detail); setTextColor(color(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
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
            setTextColor(color(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        netRow.addView(detailTotal)
        total.addView(netRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        val shareLines = HashMap<DataUsage.Use, View>()
        val legendItems = HashMap<DataUsage.Use, List<View>>()
        val radioInstalled = app.mg4dash.system.RadioDashUpdater.installed(this)
        val shares = DataUsage.Use.values().map { u ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            line.addView(TextView(pageContext).apply {
                text = getString(u.label); setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            }, LinearLayout.LayoutParams(dp(180), -2).apply { marginEnd = dp(10) })
            val useColor = color(u.colorRes)
            val bar = app.mg4dash.ui.ShareBar(this).also { it.color = useColor }
            line.addView(bar, LinearLayout.LayoutParams(0, dp(24), 1f))
            val value = TextView(pageContext).apply {
                setTextColor(color(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); gravity = Gravity.END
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
                text = getString(u.label); setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); maxLines = 1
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
        dataListener?.let { DataUsage.unlisten(it) }
        super.onDestroy()
    }

    /** Auto mode: day / night switch also while the settings are open. */
    private var themeSig = 0
    private val themeHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val themeWatch = object : Runnable {
        override fun run() {
            if (app.mg4dash.ui.Themes.signature(this@SettingsActivity) != themeSig && !app.mg4dash.ui.Themes.popupOpen(this@SettingsActivity)) { app.mg4dash.ui.Themes.publish(this@SettingsActivity); app.mg4dash.ui.Themes.recreateSmooth(this@SettingsActivity); return }
            themeHandler.postDelayed(this, 5000)
        }
    }

    override fun onResume() {
        if (closedForMaintenance) { super.onResume(); return }
        super.onResume()
        Fullscreen.apply(this)
        themeHandler.postDelayed(themeWatch, 5000)
        // 1.9.1 review: recreated during the 30 s (theme, language), the confirmation shown again over the new one
        app.mg4dash.system.HomeConfirm.show(this)
    }

    override fun onPause() {
        if (closedForMaintenance) { super.onPause(); return }
        super.onPause()
        themeHandler.removeCallbacks(themeWatch)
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
        val view = TextView(this).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); setTextColor(color(R.color.text_value)); setPadding(dp(24), dp(12), dp(24), dp(8)) }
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

    /** Name and state on the left, a single button on the right: Check, or Install when a newer version is known. */
    private fun updateLine(parent: LinearLayout, name: String, state: CharSequence, newVersion: String?): Pair<TextView, Button> {
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        text(texts, name, R.color.text_value)
        val stateView = text(texts, "", R.color.text_title)
        line.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        val b = button(if (newVersion != null) getString(R.string.st_upd_install_ver, newVersion) else getString(R.string.st_update_check)) {}
        line.addView(b, LinearLayout.LayoutParams(dp(300), -2).apply { leftMargin = dp(16) })
        parent.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        // An update available (text from [updateAvailable]): the line tinted with the theme's selection colour, a bar
        // on its left and the button as the OUI toggles; back to plain as soon as the state says something else
        val plainBg = b.background; val plainText = b.textColors
        stateView.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val on = (stateView.text as? android.text.Spanned)?.getSpans(0, stateView.text.length, NewMark::class.java)?.isNotEmpty() == true
                markAvailable(line, b, on, plainBg, plainText)
            }
        })
        stateView.text = state
        return stateView to b
    }

    /** Marks an update available text, for [updateLine]. */
    private class NewMark

    /** "Update available - current → new", the arrow larger, marked for [updateLine]'s highlight. */
    private fun updateAvailable(current: String, newer: String): CharSequence {
        val s = android.text.SpannableString(getString(R.string.st_upd_new, current, newer))
        val arrow = s.indexOf('→')
        if (arrow >= 0) s.setSpan(android.text.style.RelativeSizeSpan(1.5f), arrow, arrow + 1, 0)
        s.setSpan(NewMark(), 0, s.length, android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        return s
    }

    private fun markAvailable(line: LinearLayout, b: Button, on: Boolean, plainBg: android.graphics.drawable.Drawable?, plainText: android.content.res.ColorStateList) {
        if (on) {
            val accent = TypedValue().also { theme.resolveAttribute(R.attr.mgSelect, it, true) }.data
            val tint = android.graphics.drawable.GradientDrawable().apply { setColor((accent and 0x00ffffff) or 0x1f000000); cornerRadius = dp(10).toFloat() }
            val bar = android.graphics.drawable.GradientDrawable().apply { setColor(accent); cornerRadius = dp(2).toFloat() }
            line.background = android.graphics.drawable.LayerDrawable(arrayOf(tint, bar)).apply {
                setLayerSize(1, dp(4), -1); setLayerGravity(1, Gravity.START or Gravity.FILL_VERTICAL)
            }
            line.setPadding(dp(16), dp(8), dp(8), dp(8))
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
    private fun airlinkUpdate(parent: LinearLayout) {
        val A = app.mg4dash.system.AirlinkUpdater
        var cur = A.installedVersion(this)
        var found: app.mg4dash.system.Updater.Release? = null
        fun stateText() = when {
            cur == null -> getString(R.string.st_aa_none)
            A.running -> getString(R.string.st_aa_busy)
            found != null && app.mg4dash.system.Updater.isNewer(found!!.version, cur!!) -> updateAvailable(cur!!, found!!.version)
            found != null -> getString(R.string.st_upd_current, cur)
            else -> cur!!
        }
        val (state, button) = updateLine(parent, A.NAME, stateText(), null)
        fun showState() { state.text = stateText() }
        if (cur == null) { button.isEnabled = false; button.alpha = 0.4f; return }
        button.setOnClickListener {
            if (app.mg4dash.system.DataUsage.updatesBlocked(this)) { state.text = getString(R.string.du_updates_wait); return@setOnClickListener }
            if (!A.begin()) { state.text = getString(R.string.st_aa_busy); return@setOnClickListener }
            state.text = getString(R.string.st_update_checking)
            // The flag is given back whenever Settings goes away before the install starts (Back, day/night
            // recreation): a check cut short or a dialog closed with the screen would leave MG4Link "busy"
            var started = false
            val lease = object : androidx.lifecycle.DefaultLifecycleObserver {
                override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) { if (!started) A.end() }
            }
            lifecycle.addObserver(lease)
            // A later check of this screen has its own lease: this one stops watching once given back or handed over
            fun release() { lifecycle.removeObserver(lease); A.end() }
            lifecycleScope.launch {
                var error: Exception? = null
                val r = withContext(Dispatchers.IO) { try { A.latest(prefs.updateBeta) } catch (e: Exception) { Log.w("Update", "${A.NAME}: ${e.message}"); error = e; null } }
                if (r == null) { release(); state.text = app.mg4dash.system.Updater.errorText(this@SettingsActivity, error); return@launch }
                found = r
                cur = A.installedVersion(this@SettingsActivity) ?: cur
                if (!app.mg4dash.system.Updater.isNewer(r.version, cur!!)) { release(); state.text = getString(R.string.st_upd_current, cur); return@launch }
                showState()
                run { var dialogRef: android.app.AlertDialog? = null; dialogRef = app.mg4dash.ui.Windows.show(this@SettingsActivity, getString(R.string.st_aa_available, r.version),
                    app.mg4dash.ui.Windows.message(this@SettingsActivity, android.text.SpannableStringBuilder(app.mg4dash.system.Updater.dataWarning(this@SettingsActivity, r) + "\n" + getString(R.string.st_aa_session_warning)).apply {
                        setSpan(android.text.style.ForegroundColorSpan(color(R.color.accent_heat)), 0, length, 0)
                        append("\n\n").append(app.mg4dash.system.Updater.plainNotes(r.notes))
                    }), widthDp = 1100,
                    onDismiss = { if (!started) { release(); showState() } },
                    buttons = listOf(app.mg4dash.ui.Rows.actionButton(this@SettingsActivity, getString(R.string.st_update_install)) { dialogRef?.dismiss();
                        started = true
                        lifecycle.removeObserver(lease)
                        lifecycleScope.launch {
                            try {
                                val apk = withContext(Dispatchers.IO) {
                                    A.download(this@SettingsActivity, r) { pct -> runOnUiThread { state.text = getString(R.string.st_update_downloading, pct) } }
                                }
                                // Maintenance mode turned on during the download: not installed
                                if (!app.mg4dash.system.InstallGate.allowed(this@SettingsActivity)) { release(); state.text = getString(R.string.valet_banner_title); return@launch }
                                state.text = getString(R.string.st_aa_installing)
                                A.listener = { ok -> runOnUiThread {
                                    cur = A.installedVersion(this@SettingsActivity) ?: cur
                                    showState()
                                    if (!isFinishing) app.mg4dash.ui.Windows.show(this@SettingsActivity, getString(R.string.st_update),
                                        app.mg4dash.ui.Windows.message(this@SettingsActivity, getString(if (ok) R.string.st_aa_done else R.string.st_update_error)), widthDp = 760)
                                } }
                                withContext(Dispatchers.IO) { A.install(this@SettingsActivity, apk, r.version) }
                            } catch (e: Exception) {
                                Log.w("Update", "${A.NAME}: ${e.message}")
                                release()
                                state.text = getString(R.string.st_update_error)
                            }
                        }
                    })) }
            }
        }
    }

    /** Radio Dash: on every firmware, the firmwares already tested are named in the note below. */
    private fun radioDashUpdate(parent: LinearLayout) {
        val R2 = app.mg4dash.system.RadioDashUpdater
        val installed = R2.installed(this)
        val cur = R2.installedVersion(this)
        val rdNew = prefs.raw.getString("upd_new_rd", null)?.takeIf { !installed || cur == null || app.mg4dash.system.Updater.isNewer(it, cur) }
        val validated = R2.validated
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
        val anyway = blocker == null && !validated && !installed
        val (state, rdButton) = updateLine(parent, "MG4Radio",
            blocker?.let { getString(it) } ?: if (anyway) getString(R.string.st_rd_not_validated_how) else stateText(),
            rdNew.takeIf { blocker == null && !anyway })
        fun showState() { state.text = stateText() }
        if (blocker != null) { rdButton.isEnabled = false; rdButton.alpha = 0.4f; return }
        if (anyway) rdButton.text = getString(R.string.st_rd_install_anyway)
        fun offer() {
            if (app.mg4dash.system.DataUsage.updatesBlocked(this)) { state.text = getString(R.string.du_updates_wait); return }
            state.text = getString(R.string.st_update_checking)
            lifecycleScope.launch {
                var error: Exception? = null
                val r = withContext(Dispatchers.IO) { try { R2.latest(prefs.updateBeta) } catch (e: Exception) { Log.w("Update", "Radio Dash: ${e.message}"); error = e; null } }
                if (r == null) { state.text = app.mg4dash.system.Updater.errorText(this@SettingsActivity, error); return@launch }
                app.mg4dash.ui.UpdatePrompt.remember(this@SettingsActivity, rd = r.version)
                val cur = R2.installedVersion(this@SettingsActivity)
                if (cur != null && !app.mg4dash.system.Updater.isNewer(r.version, cur)) { state.text = getString(R.string.st_upd_current, cur); return@launch }
                showState()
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
                                    R2.download(this@SettingsActivity, r) { pct -> runOnUiThread { state.text = getString(R.string.st_update_downloading, pct) } }
                                }
                                if (!app.mg4dash.system.InstallGate.allowed(this@SettingsActivity)) { state.text = getString(R.string.valet_banner_title); return@launch }
                                state.text = getString(R.string.st_rd_installing)
                                R2.listener = { ok -> runOnUiThread {
                                    showState()
                                    if (!isFinishing) app.mg4dash.ui.Windows.show(this@SettingsActivity, getString(R.string.st_update),
                                        app.mg4dash.ui.Windows.message(this@SettingsActivity, getString(if (ok) R.string.st_rd_done else R.string.st_update_error)), widthDp = 760)
                                } }
                                withContext(Dispatchers.IO) { R2.install(this@SettingsActivity, apk, r.version) }
                            } catch (e: Exception) {
                                Log.w("Update", "Radio Dash: ${e.message}")
                                state.text = getString(R.string.st_update_error)
                            }
                        }
                    })) }
            }
        }
        rdButton.setOnClickListener {
            if (anyway && !R2.installed(this)) app.mg4dash.ui.Windows.confirm(this, "MG4Radio",
                getString(R.string.st_rd_anyway_msg), getString(R.string.st_rd_install_anyway)) { offer() }
            else offer()
        }
    }

    /** Startup sound settings. */
    private fun soundTriggersSetting(box: SettingsPanel) {
        // "Startup sound" on or off (29/11); the file, its test and its volume only shown when it is on
        val parent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun shown() { parent.visibility = if (app.mg4dash.sound.SoundTriggerSettings.isBootTriggerEnabled(this)) View.VISIBLE else View.GONE }
        toggle(box, R.string.st_sound_boot_trigger, null,
            { app.mg4dash.sound.SoundTriggerSettings.isBootTriggerEnabled(this) },
            { app.mg4dash.sound.SoundTriggerSettings.setBootTriggerEnabled(this, it); shown() }
        )
        box.addView(parent, LinearLayout.LayoutParams(-1, -2))
        shown()
        explain(box, R.string.st_sound_trigger, getString(R.string.st_sound_trigger_desc), captionParent = parent)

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
            addView(TextView(pageContext).apply { text = getString(R.string.st_sound_volume); setTextSize(TypedValue.COMPLEX_UNIT_SP, app.mg4dash.ui.Rows.TITLE_SP); setTextColor(color(R.color.text_value)) })
            addView(TextView(pageContext).apply { text = getString(R.string.st_sound_volume_desc); setTextSize(TypedValue.COMPLEX_UNIT_SP, app.mg4dash.ui.Rows.SUB_SP); setTextColor(color(R.color.text_sub)) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val volumeValue = TextView(pageContext).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, app.mg4dash.ui.Rows.VALUE_SP)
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
            setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.MONOSPACE; setTextIsSelectable(true)
            text = Log.snapshot().joinToString("\n")
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        // Under the log: the export's result, or why it cannot be done (#36)
        val status = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); setPadding(dp(20), dp(10), dp(20), dp(4)); visibility = View.GONE
        }
        val title = getString(R.string.st_log) + " · MG4Dash ${BuildConfig.VERSION_NAME} · ${BuildConfig.FLAVOR}"
        val accent = app.mg4dash.ui.Themes.select(this)
        // Our own row of buttons (#36, #106): Refresh on the left, Export and Eject in the middle, Close on the right
        fun button(label: Int) = android.widget.Button(this, null, android.R.attr.borderlessButtonStyle).apply {
            text = getString(label); isAllCaps = false; setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.BUTTON_SP); setTextColor(accent)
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
     * The driver's own pictures (images-fond): home's in the dark and light looks, the startup screen's, the widgets'
     * background opacity over them, and the screen's size for reference.
     */
    private fun picturesSetting(parent: LinearLayout) {
        val B = app.mg4dash.system.Backgrounds
        fun name(kind: app.mg4dash.system.Backgrounds.Kind) = getString(when {
            B.file(this, kind) != null -> R.string.bg_own
            kind == app.mg4dash.system.Backgrounds.Kind.SPLASH -> R.string.bg_logo
            else -> R.string.bg_plain
        })
        for ((kind, label) in listOf(app.mg4dash.system.Backgrounds.Kind.HOME_DARK to R.string.bg_home_dark,
            app.mg4dash.system.Backgrounds.Kind.HOME_LIGHT to R.string.bg_home_light, app.mg4dash.system.Backgrounds.Kind.SPLASH to R.string.bg_splash)) {
            val v = app.mg4dash.ui.Rows.value(pageContext, name(kind))
            app.mg4dash.ui.Rows.add(parent, app.mg4dash.ui.Rows.row(pageContext, getString(label), null, v) { pickPicture(kind, getString(label)) })
        }
        val pcts = B.OPACITIES
        val op = dropdown(parent, getString(R.string.bg_opacity), pcts.map { "$it %" }, { pcts.indexOf(B.opacity(this)).coerceAtLeast(0) }) {
            B.setOpacity(this, pcts[it]); onThemeChanged()
        }
        // Only over a home picture: greyed with the plain colours
        val any = B.home(this, false) != null || B.home(this, true) != null
        (op.parent as? View)?.let { it.alpha = if (any) 1f else 0.4f; it.isEnabled = any }
        val (w, h) = B.screen(this)
        text(parent, getString(R.string.bg_screen, w, h), R.color.text_sub)
    }

    /** The pictures of the stick, as thumbnails, and MG4Dash's own first: the one touched becomes [kind]'s. */
    private fun pickPicture(kind: app.mg4dash.system.Backgrounds.Kind, title: String) {
        val B = app.mg4dash.system.Backgrounds
        val files = B.onStick(this)
        val available = minOf(dp(1000), resources.displayMetrics.widthPixels - dp(80)) - dp(64)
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
                text = label; setTextColor(color(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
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
                text = getString(R.string.bg_none); setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setPadding(dp(6), dp(4), dp(6), dp(10))
            })
            addView(grid, LinearLayout.LayoutParams(-2, -2))
        }
        d = app.mg4dash.ui.Windows.show(this, title, content, sub = getString(R.string.bg_screen, sw, sh), widthDp = 1000)
    }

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
            text = getString(R.string.st_more_colors) + "  ›"; setTextColor(app.mg4dash.ui.Themes.select(this@SettingsActivity)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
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
        app.mg4dash.ui.Ask.show(this, title, initial, secret, number, onOk)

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
        val (state, b) = updateLine(box, getString(R.string.st_web_engine_name), message ?: if (on)
            getString(R.string.st_web_engine_state_on, major(we.current(this)))
        else getString(R.string.st_web_engine_state_orig, major(we.current(this)), major(we.VERSION), we.SIZE / 1_000_000), null)
        b.text = if (on) getString(R.string.st_web_engine_revert) else getString(R.string.st_upd_install_ver, major(we.VERSION))
        var busy = false
        fun finished(ok: Boolean) {
            busy = false
            if (!ok) { state.text = getString(R.string.st_update_error); return }
            // Installed: says so; taken off: the line shows the car's own engine again
            webEngineRows(box, if (we.installed(this)) getString(R.string.st_web_engine_done) else null)
        }
        /** The install's end: done, or its real reason on the line (#180). */
        fun installed(why: app.mg4dash.system.WebEngine.Failure?) {
            if (why == null) { finished(true); return }
            // No answer yet: the install may still end, so no second one is started meanwhile
            busy = why == app.mg4dash.system.WebEngine.Failure.NoAnswer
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
                    busy = true; we.revert(this) { finished(it) }
                }
                return@setOnClickListener
            }
            if (app.mg4dash.system.DataUsage.updatesBlocked(this)) { state.text = getString(R.string.du_updates_wait); return@setOnClickListener }
            app.mg4dash.ui.Windows.confirm(this, getString(R.string.st_update_install), getString(R.string.st_web_engine_confirm, we.VERSION, we.SIZE / 1_000_000), getString(R.string.st_update_install), danger = false) {
                    busy = true
                    we.install(this, { step, pct ->
                        runOnUiThread {
                            state.text = when (step) {
                                app.mg4dash.system.WebEngine.Step.DOWNLOAD -> getString(R.string.st_update_downloading, pct)
                                app.mg4dash.system.WebEngine.Step.INSTALL -> getString(R.string.st_update_installing)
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, app.mg4dash.ui.Rows.BUTTON_SP); minWidth = 0; minimumWidth = 0
            setPadding(dp(20), 0, dp(20), 0)
        }
        /** A line: [title] and [sub] on the left, [views] on the right; returns the sub text. */
        fun line(parent: LinearLayout, title: String, sub: String?, vararg views: View, help: Rows.Help? = null): TextView {
            val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(app.mg4dash.ui.Rows.ROW_DP); setPadding(0, dp(12), 0, dp(12)) }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val label = TextView(pageContext).apply {
                text = title; setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.TITLE_SP); setTextColor(color(R.color.text_value))
            }
            texts.addView(help?.heading(label) ?: label)
            val s = TextView(pageContext).apply {
                text = sub ?: ""; setTextSize(TypedValue.COMPLEX_UNIT_SP, app.mg4dash.ui.Rows.SUB_SP); setTextColor(color(R.color.text_sub))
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
        val count = line(p, curveTitle, countText(), seg, showBtn, help = curveHelp)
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
        p.addView(box, LinearLayout.LayoutParams(-1, -2))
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
            elevation = dp(6).toFloat()   // marked as a panel for the outline style (#40)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        parent.addView(p, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        return p
    }

    private fun text(parent: LinearLayout, value: String, colorRes: Int): TextView =
        TextView(pageContext).apply {
            text = value; setTextColor(color(colorRes)); setTextSize(TypedValue.COMPLEX_UNIT_SP, app.mg4dash.ui.Rows.SUB_SP)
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
            text = label; isAllCaps = false; setTextColor(color(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, app.mg4dash.ui.Rows.BUTTON_SP)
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

    /** A tab's name in the banner: grey, white and underlined in the theme's colour when chosen. */
    private fun tabLabel(label: String): TextView = TextView(pageContext).apply {
        val line = android.graphics.drawable.LayerDrawable(arrayOf(android.graphics.drawable.ColorDrawable(app.mg4dash.ui.Themes.select(this@SettingsActivity)))).apply {
            setLayerGravity(0, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL); setLayerHeight(0, dp(3))
        }
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected), line)
            addState(intArrayOf(), android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        }
        text = label; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.BUTTON_SP); setPadding(dp(8), 0, dp(8), 0)
        setTextColor(android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(color(R.color.text_value), color(R.color.text_sub))))
        isClickable = true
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
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); letterSpacing = 0.04f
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
