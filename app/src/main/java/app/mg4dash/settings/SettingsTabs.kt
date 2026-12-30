package app.mg4dash.settings

import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import app.mg4dash.R
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Rows
import app.mg4dash.ui.windowTextSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ════ Home: its style, the bar ════
internal fun SettingsActivity.homeTab(tab: SettingsActivity.Tab) {
    builtSimple = prefs.homeStyle == 1
    val style = panel(tab.left, getString(R.string.st_home_style))
    explain(style, R.string.st_home_style, getString(R.string.st_style_desc))
    // Three styles (study v4, step 8): Standard ▾ and Grand affichage ▾ each open their own menu of layouts
    lateinit var paintStyle: () -> Unit
    fun styleMenu(v: View, big: Boolean) = app.mg4dash.ui.LayoutPicker.show(
        this, v,
        app.mg4dash.ui.HomeSlots.layoutOf(prefs, big).takeIf { (prefs.homeStyle == Prefs.STYLE_BIG) == big && prefs.homeStyle != 1 },
        big = big,
    ) {
        app.mg4dash.ui.HomeSlots.choose(prefs, it)
        paintStyle()
        followHome()
    }
    val (layoutBtn) = choiceButtons(listOf(getString(R.string.st_style_standard) + "\u00A0▾"), { if (prefs.homeStyle != 1 && prefs.homeStyle != Prefs.STYLE_BIG) 0 else -1 }) {}
    layoutBtn.setOnClickListener { styleMenu(it, big = false) }
    val (bigBtn) = choiceButtons(listOf(getString(R.string.st_style_big) + "\u00A0▾"), { if (prefs.homeStyle == Prefs.STYLE_BIG) 0 else -1 }) {}
    bigBtn.setOnClickListener { styleMenu(it, big = true) }
    val (simpleBtn) = choiceButtons(listOf(getString(R.string.st_style_simple)), { if (prefs.homeStyle == 1) 0 else -1 }) { prefs.homeStyle = 1; paintStyle(); followHome() }
    row(style, layoutBtn, bigBtn, simpleBtn)
    fun toHome(extra: String) {
        startActivity(
            android.content.Intent(this, app.mg4dash.MainActivity::class.java).putExtra(extra, true)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
    if (builtSimple) {
        simplePane(style)
        toggle(style, R.string.sh_car_under_weather, R.string.sh_car_under_weather_desc, { prefs.simpleShowCar }) {
            prefs.simpleShowCar = it
        }
    }
    val editBtn = button(getString(R.string.ly_edit)) { toHome(app.mg4dash.ui.CardsEditor.EXTRA_EDIT) }
    row(style, editBtn)
    val cardsBtn = button(getString(R.string.st_cards_offered)) { cardsOfferedUi() }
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
        val cards = prefs.homeStyle != 1
        (editBtn.parent as View).visibility = if (cards) View.VISIBLE else View.GONE
        cardsBtn.isEnabled = cards
        cardsBtn.alpha = if (cards) 1f else 0.4f
    }
    paintStyle()

    val pages = panel(tab.left, getString(R.string.simple_page_layouts))
    val layouts = listOf(R.string.simple_follow, R.string.st_style_simple, R.string.st_style_full).map { getString(it) }
    listOf(
        R.string.dock_climate to prefs::climateLayout,
        R.string.dock_phone to prefs::phoneLayout,
        R.string.dock_energy to prefs::energyLayout,
        R.string.dock_vehicle to prefs::vehicleLayout,
    ).forEach { (name, choice) ->
        dropdown(pages, getString(name), layouts, { choice.get() }) { choice.set(it) }
    }
    dropdown(pages, getString(R.string.st_layout_radio), layouts, { prefs.radioLayout }) {
        prefs.radioLayout = it
        app.mg4dash.ui.Themes.publish(this)
    }

    val barP = panel(tab.right, getString(R.string.st_bar_section))
    val big = app.mg4dash.ui.BigDisplay.on(this)
    val sideNote = if (big) getString(R.string.st_bar_big) else if (builtSimple) getString(R.string.st_bar_simple) else null
    val barLabels = listOf(R.string.st_bar_bottom, R.string.st_bar_auto, R.string.st_bar_left, R.string.st_bar_right).map { getString(it) }
    fun barShown() = if (!prefs.verticalDock && sideNote == null) 0 else 1 + prefs.barSide.coerceIn(0, 2)
    val barDrop = Rows.value(pageContext, barLabels[barShown()])
    Rows.add(
        barP,
        Rows.row(pageContext, getString(R.string.st_bar), sideNote, barDrop) {
            app.mg4dash.ui.SourceMenu.choose(this, barDrop, barLabels, barShown(), disabled = if (sideNote != null) setOf(0) else emptySet(), sub = sideNote) {
                if (sideNote == null) prefs.verticalDock = it > 0
                if (it > 0) prefs.barSide = it - 1
                app.mg4dash.ui.Themes.publish(this)
                recreate()
            }
        },
    )
    if (!builtSimple) toggle(barP, R.string.st_wide_bar, R.string.st_wide_bar_desc, { prefs.wideBar }) { prefs.wideBar = it; recreate() }
    toggle(barP, R.string.st_shortcuts_menu, R.string.st_shortcuts_menu_desc, { prefs.shortcutsMenu }) {
        prefs.shortcutsMenu = it
        app.mg4dash.system.FogOverlay.settingChanged(this)
        app.mg4dash.ui.ShortcutsPanel.GlobalStrip.update(this)
        app.mg4dash.ui.Toasts.show(this, getString(R.string.st_shortcuts_menu_restart), long = true)
        app.mg4dash.ui.Themes.publish(this)
        recreate()
    }
    tab.advancedLast(barP)
    ((barP.getChildAt(barP.childCount - 1) as LinearLayout).getChildAt(0) as LinearLayout).addView(
        TextView(pageContext).apply { text = getString(R.string.pf_all); setTextColor(color(R.color.text_sub)); windowTextSize(Rows.SUB_SP) },
    )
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
        ((phoneP.getChildAt(phoneP.childCount - 1) as LinearLayout).getChildAt(0) as LinearLayout).addView(
            TextView(pageContext).apply { text = getString(R.string.pf_all); setTextColor(color(R.color.text_sub)); windowTextSize(Rows.SUB_SP) },
        )
    }

    val startP = panel(tab.right, getString(R.string.st_at_startup))
    val start = app.mg4dash.system.StartPage
    val startDrop = Rows.value(pageContext, getString(start.chosen(prefs).title))
    Rows.add(
        startP,
        Rows.row(pageContext, getString(R.string.st_start_page), getString(R.string.st_start_page_desc), startDrop) {
            app.mg4dash.ui.SourceMenu.choose(this, startDrop, start.PAGES.map { getString(it.title) }, start.PAGES.indexOf(start.chosen(prefs))) {
                prefs.startPage = start.PAGES[it].name
                startDrop.text = getString(start.PAGES[it].title) + "  ▾"
            }
        },
    )
    tab.advanced += startP to 1
}

/** The Simple home's pane on the driver's side (18/12): its pages, and the one at the start. */
internal fun SettingsActivity.simplePane(panel: LinearLayout) {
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
            line.addView(
                android.widget.ImageView(this).apply { setImageResource(p.icon); setColorFilter(app.mg4dash.ui.Themes.select(this@simplePane)) },
                0,
                LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(20) },
            )
            Rows.add(body, line)
        }
        Rows.add(
            body,
            Rows.row(this, getString(R.string.sh_start), getString(R.string.sh_start_desc), start) {
                val on = pages.chosen(prefs)
                app.mg4dash.ui.SourceMenu.choose(this, start, on.map { getString(it.title) }, on.indexOf(pages.start(prefs)), title = getString(R.string.sh_start)) {
                    pages.setStart(prefs, on[it]); paint()
                }
            },
        )
        paint()
        app.mg4dash.ui.Windows.show(this, title, body, sub = getString(R.string.sh_pages)) { refreshSummaries() }
    }
}

// ════ Look: theme, brightness, pictures, the start ════
internal fun SettingsActivity.lookTab(tab: SettingsActivity.Tab) {
    val theme = panel(tab.left, getString(R.string.st_theme))
    dropdown(theme, getString(R.string.st_theme_mode), listOf(R.string.st_mode_auto, R.string.st_mode_dark, R.string.st_mode_light).map { getString(it) }, { prefs.themeMode }) {
        if (prefs.themeMode != it) { prefs.themeMode = it; onThemeChanged() }
    }
    dropdown(theme, getString(R.string.st_look_style), listOf(R.string.st_look_classic, R.string.st_look_soft).map { getString(it) }, { if (prefs.softStyle) 1 else 0 }) {
        val before = prefs.softStyle
        prefs.themeStyle = it + 1
        if (prefs.softStyle != before) onThemeChanged()
    }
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
    val night = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    theme.addView(night, LinearLayout.LayoutParams(-1, -2))
    toggle(night, R.string.st_night_sun, R.string.st_night_sun_desc, { prefs.nightBySun }) { prefs.nightBySun = it; app.mg4dash.ui.Themes.publish(this) }
    text(
        night,
        app.mg4dash.system.SunTimes.position(this)?.let { (lat, lon) ->
            app.mg4dash.system.SunTimes.of(lat, lon)?.let { (rise, set) ->
                val f = android.text.format.DateFormat.getTimeFormat(this)
                getString(R.string.st_night_sun_today, f.format(java.util.Date(set)), f.format(java.util.Date(rise)))
            }
        } ?: getString(R.string.st_night_sun_nopos),
        R.color.text_sub,
    )
    val auto = prefs.themeMode == 0
    (0 until night.childCount).map { night.getChildAt(it) }.forEach { it.alpha = if (auto) 1f else 0.4f; it.isEnabled = auto }
    tab.advanced += night to 1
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
        listOf(
            sound.getSelectedSoundPath(this)?.let { java.io.File(it).name } ?: getString(R.string.st_sound_no_file),
            getString(R.string.st_sound_volume_level, sound.getVolumeLevel(this)),
        ).joinToString(" · ")
    }, { sound.isBootTriggerEnabled(this) }, { sound.setBootTriggerEnabled(this, it) }) { soundWindow() }
}

// ════ Car: the equipment and the services, each row opening the window of its card ════
internal fun SettingsActivity.carTab(tab: SettingsActivity.Tab) {
    val cards = app.mg4dash.cards.CardWindows
    fun onOff(on: Boolean) = getString(if (on) R.string.sm_on else R.string.sm_off)
    val names = cards.sourceLabels(this).drop(3) + getString(R.string.wx_model_meteofrance)
    fun small(s: String) = if (s in names) s else s.replaceFirstChar { it.lowercase(resources.configuration.locales[0]) }
    fun popup(title: Int, icon: Int) = app.mg4dash.ui.OptionsPopup(this, getString(title), icon)
    val closed = { refreshSummaries() }

    val comfort = panel(tab.left, getString(R.string.st_comfort))
    door(comfort, R.drawable.ic_fan, getString(R.string.wc_kind_climate), {
        val seats = prefs.heatedSeats.coerceIn(0, 2)
        getString(
            R.string.sm_climate,
            if (seats == 0) small(getString(R.string.st_mode_auto_short)) else onOff(seats == 1),
            onOff(prefs.climateHoldEnabled),
            small(cards.startLabels(this).let { it[prefs.climateAtStart.coerceIn(it.indices)] }),
        )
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
    door(services, R.drawable.ic_music, getString(R.string.st_media), {
        getString(
            R.string.sm_media,
            small(cards.sourceLabels(this).let { it[prefs.startSource.coerceIn(it.indices)] }),
            small(cards.playbackLabels(this).let { it[prefs.startPlayback.coerceIn(it.indices)] }),
        )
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

/**
 * Hidden tests (long press on the firmware line): charge properties written directly,
 * to validate the fallback routes of old firmwares. Read, write, reread 2 s later.
 */
internal fun SettingsActivity.sprChrgTest() {
    val P = app.mg4dash.car.CarProps
    val view = TextView(this).apply { windowTextSize(20f); setTextColor(color(R.color.text_value)); setPadding(dp(24), dp(12), dp(24), dp(8)) }
    val tests = listOf(
        Triple("SPR_CHRG", P.SPR_CHRG, listOf(0, 1)),
        Triple("CHRG_CTRL", 0x2140f412, listOf(1, 2)),
        Triple("ELEC_CLCK_CTRL", 0x2140f413, listOf(1, 2)),
    )
    fun show() {
        lifecycleScope.launch {
            val vals = withContext(Dispatchers.IO) {
                tests.map { it.first to P.getInt(it.second) } + ("BMS_CHRG_STS" to P.getInt(0x2140f409)) + ("SP_RSN" to P.getInt(P.BMS_CHRG_SP_RSN))
            }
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
            kotlinx.coroutines.delay(2_000)
            show()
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
