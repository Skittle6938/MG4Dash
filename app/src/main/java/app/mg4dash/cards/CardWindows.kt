package app.mg4dash.cards

import android.app.Activity
import app.mg4dash.R
import app.mg4dash.system.Prefs
import app.mg4dash.ui.OptionsPopup
import app.mg4dash.ui.Windows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The option windows of the home screen's own cards (climate, energy, power, media) and of the battery: opened by a
 * long press on the card, by the Energy page and from Settings › Car, always the same window. Each one fills a popup;
 * [changed] tells the screen behind what to draw again.
 */
object CardWindows {
    private fun Activity.label(res: Int) = getString(res, "").trimEnd(' ', ':', '\u00a0', '\u202f')

    /** The climate card's options: the heated equipment, keep climate on, the car's start, the fine adjustments. */
    fun climate(a: Activity, popup: OptionsPopup, changed: () -> Unit = {}): OptionsPopup {
        val prefs = Prefs(a)
        popup.choice(a.getString(R.string.st_heated), null, listOf(a.getString(R.string.st_mode_auto_short), a.getString(R.string.yes), a.getString(R.string.no)),
            { prefs.heatedSeats }) { prefs.heatedSeats = it }
            .toggle(a.getString(R.string.st_climhold), a.getString(R.string.st_climhold_desc), { prefs.climateHoldEnabled }) { prefs.climateHoldEnabled = it }
            .choice(a.getString(R.string.st_clim_start), a.getString(R.string.st_clim_start_desc), startLabels(a), { prefs.climateAtStart }) { prefs.climateAtStart = it }
            .toggle(a.getString(R.string.st_air_neutral), null, { prefs.airNeutral }) { prefs.airNeutral = it; changed() }
        if (app.mg4dash.system.Firmware.family == app.mg4dash.system.Firmware.Family.LEGACY)
            popup.toggle(a.getString(R.string.st_hide_saic_climate), a.getString(R.string.st_hide_saic_climate_desc), { prefs.hideSaicClimate }) { prefs.hideSaicClimate = it }
        // The fine adjustments right here (24/11, once a menu of their own)
        return app.mg4dash.ui.TempCalibration.addTo(a, popup) { changed() }
    }

    /** The climate at the car's start, by [Prefs.climateAtStart]. */
    fun startLabels(a: Activity) = listOf(R.string.st_clim_start_nothing, R.string.st_clim_start_last, R.string.st_clim_start_on, R.string.st_clim_start_off).map { a.getString(it) }

    /**
     * The energy card's options (17/11, once in Settings › Home): live power in it, volts and amps, back to it plugged
     * in, V2L, the charge history. [power]: the live power is in this card, its options with it.
     */
    fun energy(a: Activity, popup: OptionsPopup, power: Boolean = Prefs(a).energyCardPower, changed: () -> Unit = {}): OptionsPopup {
        val prefs = Prefs(a)
        popup
            .toggle(a.label(R.string.st_energy_card_power), a.getString(R.string.st_energy_card_power_desc), { prefs.energyCardPower }) { prefs.energyCardPower = it }
            .toggle(a.label(R.string.st_power_va), a.getString(R.string.st_power_va_desc), { prefs.powerVa }) { prefs.powerVa = it }
            .toggle(a.label(R.string.st_stack_auto), null, { prefs.stackAuto }) { prefs.stackAuto = it }
            // V2L on plugging in (#82, here since 24/11): a warning on enabling, the discharge then starts with no other action
            .toggle(a.getString(R.string.st_v2l_auto), a.getString(R.string.st_v2l_auto_desc), { prefs.v2lAuto }) { on ->
                if (!on) prefs.v2lAuto = false
                else Windows.confirm(a, a.getString(R.string.st_v2l_auto), a.getString(R.string.st_v2l_auto_warning),
                    a.getString(R.string.st_v2l_auto_enable), danger = false) { prefs.v2lAuto = true; popup.refresh() }
            }
            // Charge and V2L history (01/12/2026): on by default, and the history itself
            .toggle(a.getString(R.string.chg_record), a.getString(R.string.chg_record_desc), { prefs.chargeHistory }) { prefs.chargeHistory = it; changed() }
            .action(a.getString(R.string.chg_history_title), null, a.getString(R.string.chg_open)) {
                a.startActivity(android.content.Intent(a, app.mg4dash.pages.ChargeHistoryActivity::class.java))
            }
            // On plugging in (#29, 30/11): the Energy page, and the car switched off on a slow charger; both off by default
            .toggle(a.getString(R.string.st_plug_energy), a.getString(R.string.st_plug_energy_desc), { prefs.plugEnergyPage }) { prefs.plugEnergyPage = it }
            .toggle(a.getString(R.string.st_plug_off), a.getString(R.string.st_plug_off_desc), { prefs.plugPowerOff }) { prefs.plugPowerOff = it }
        // Power shown in this card: there is no Power card, so its options (XPower, full-throttle effects) live here
        return if (power) power(a, popup) else popup
    }

    /**
     * The power card's options (24/11, once in Settings): MG4 XPower (the power's scale), the effects of a full
     * throttle (one or more ticked, one drawn each time; none: none) and their sounds.
     */
    fun power(a: Activity, popup: OptionsPopup): OptionsPopup {
        val prefs = Prefs(a)
        val fx = app.mg4dash.ui.PowerFx
        popup.toggle(a.getString(R.string.st_instant_cons), a.getString(R.string.st_instant_cons_desc), { prefs.instantCons }) { prefs.instantCons = it }
            .toggle(a.getString(R.string.st_xpower), a.getString(R.string.st_xpower_desc), { prefs.xpower }) { prefs.xpower = it }
            .note(a.getString(R.string.st_power_fx_desc))
        listOf(fx.LIGHTNING to R.string.fx_lightning, fx.FLAMES to R.string.fx_flames, fx.HYPERSPACE to R.string.fx_hyperspace).forEach { (v, name) ->
            popup.check(a.getString(name), { v in prefs.powerFxSet }) { on ->
                prefs.powerFxSet = if (on) prefs.powerFxSet + v else prefs.powerFxSet - v
                if (on) app.mg4dash.ui.FxSound.play(a, v, prefs.fxVolume)
            }
        }
        var trials = 0
        return popup.toggle(a.getString(R.string.st_fx_sound), null, { prefs.fxSound }) { on ->
            prefs.fxSound = on
            if (on) app.mg4dash.ui.FxSound.play(a, app.mg4dash.ui.FxSound.trialStyle(prefs.powerFxSet, trials++), prefs.fxVolume)
        }.slider(a.getString(R.string.st_fx_volume), 100, { prefs.fxVolume }, { if (it == 0) a.getString(R.string.st_fx_volume_off) else "$it %" }, { prefs.fxSound }) { v ->
            prefs.fxVolume = v
            app.mg4dash.ui.FxSound.play(a, app.mg4dash.ui.FxSound.trialStyle(prefs.powerFxSet, trials++), v)
        }
    }

    /** The source and the playback at the car's start, by [Prefs.startSource] and [Prefs.startPlayback]. */
    fun sourceLabels(a: Activity) = listOf(a.getString(R.string.st_src_auto), a.getString(R.string.st_src_car), "Radio", "Bluetooth", "USB", "CarPlay / Android Auto")
    fun playbackLabels(a: Activity) = listOf(R.string.st_play_resume, R.string.st_play_pause, R.string.st_play_play).map { a.getString(it) }

    /**
     * The media card's options (28/11, from Settings › Media and sound): what plays when MG4Dash starts, the card, then
     * Radio Dash's radio and FM station logos. [changed]: the card drawn again; [lyrics]: its lyrics button.
     */
    fun media(a: Activity, changed: () -> Unit = {}, lyrics: () -> Unit = {}, closed: () -> Unit = {}) {
        val prefs = Prefs(a)
        val popup = OptionsPopup(a, a.getString(R.string.st_media), R.drawable.ic_music)
        // By category (12/12): playback, display, then Radio Dash's radio and FM station logos
        popup.section(a.getString(R.string.st_media_cat_playback))
        popup.choice(a.getString(R.string.st_start_source), a.getString(R.string.st_start_source_desc), sourceLabels(a), { prefs.startSource }) { prefs.startSource = it }
        popup.choice(a.getString(R.string.st_start_playback), null, playbackLabels(a), { prefs.startPlayback }) { prefs.startPlayback = it }
        popup.toggle(a.getString(R.string.st_pause_ready), a.getString(R.string.st_pause_ready_desc), { prefs.pauseOutOfReady }) { prefs.pauseOutOfReady = it }
        popup.section(a.getString(R.string.st_media_cat_display))
        popup.toggle(a.getString(R.string.st_media_hide_art), null, { prefs.mediaHideArt }) { prefs.mediaHideArt = it; changed() }
        popup.toggle(a.getString(R.string.st_media_lyrics), a.getString(R.string.st_media_lyrics_desc), { prefs.mediaLyricsButton }) { prefs.mediaLyricsButton = it; lyrics() }
        // Only for those with Radio Dash: DAB and FM as two home sources; AM where the radio has it (not the SWI69 family)
        var watch: android.database.ContentObserver? = null
        if (app.mg4dash.system.RadioDashUpdater.installed(a)) {
            // Too tall for the screen in one column: Radio Dash's two categories in columns of their own
            popup.column()
            popup.section(a.getString(R.string.st_media_cat_radio))
            popup.toggle(a.getString(R.string.st_radio_bands), a.getString(R.string.st_radio_bands_desc), { prefs.radioDashBands }) { prefs.radioDashBands = it }
            // FM reception country for the station logos (#210): automatic (with the country found) or any country
            val fm = app.mg4dash.system.FmCountry
            val countries = fm.countries()
            fun auto() = fm.name(fm.current(a) ?: fm.detected(a))?.let { a.getString(R.string.st_fm_country_auto_found, it) } ?: a.getString(R.string.st_fm_country_auto)
            popup.choice(a.getString(R.string.st_fm_country), { a.getString(R.string.st_fm_country_desc) }, { listOf(auto()) + countries.map { it.second } },
                { fm.manual(a).let { m -> if (m.isEmpty()) 0 else countries.indexOfFirst { it.first == m } + 1 } }) { i ->
                fm.setManual(a, if (i == 0) "" else countries[i - 1].first)
            }
            if (app.mg4dash.system.Firmware.family != app.mg4dash.system.Firmware.Family.A9)
                popup.toggle(a.getString(R.string.st_radio_am), a.getString(R.string.st_radio_am_desc), { prefs.radioDashAm }) { prefs.radioDashAm = it; app.mg4dash.ui.Themes.publish(a) }
            // Trial (MG4Radio #6): the stock radio switched off, the wheel's keys then only reach Radio Dash (LEGACY only)
            if (app.mg4dash.system.StockRadioSwitch.offered(a))
                popup.toggle(a.getString(R.string.st_stock_radio_off), a.getString(R.string.st_stock_radio_off_desc),
                    { app.mg4dash.system.StockRadioSwitch.option(a) }) { on -> Thread({ app.mg4dash.system.StockRadioSwitch.setOption(a, on) }, "stock-radio").start() }
            // Trial: Radio Dash takes the radio back from the stock radio's service (LEGACY only)
            if (app.mg4dash.system.StockRadioTakeover.offered(a))
                popup.toggle(a.getString(R.string.st_stock_radio_takeover), a.getString(R.string.st_stock_radio_takeover_desc),
                    { app.mg4dash.system.StockRadioTakeover.option(a) }) { on -> Thread({ app.mg4dash.system.StockRadioTakeover.setOption(a, on) }, "stock-radio").start() }
            // FM station logos (#210, 12/12): layout, download, what Radio Dash keeps
            val logos = app.mg4dash.system.FmLogos
            popup.column()
            popup.section(a.getString(R.string.st_media_cat_logos))
            popup.choice(a.getString(R.string.st_fm_logo_layout), null, listOf(a.getString(R.string.st_fm_logo_right), a.getString(R.string.st_fm_logo_watermark)),
                { prefs.fmLogoStyle }) { prefs.fmLogoStyle = it; changed() }
            popup.toggle(a.getString(R.string.st_fm_logos_download), a.getString(R.string.st_fm_logos_download_desc), { prefs.fmLogosDownload }) { logos.setDownload(a, it) }
            popup.liveAction({ logos.cache(a)?.let { (n, b) -> a.getString(R.string.st_fm_logos_kept, n, android.text.format.Formatter.formatShortFileSize(a, b)) } },
                a.getString(R.string.st_fm_logos_clear)) { logos.clear(a) }
            // The kept logos' line follows Radio Dash while the window is open
            watch = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) { override fun onChange(self: Boolean) = popup.refresh() }.also {
                try { a.contentResolver.registerContentObserver(android.provider.Settings.Global.getUriFor(logos.KEY_CACHE), false, it) } catch (_: Exception) {}
            }
        }
        popup.show {
            watch?.let { try { a.contentResolver.unregisterContentObserver(it) } catch (_: Exception) {} }
            closed()
        }
    }

    /**
     * The battery's settings (24/11): its model (the reference of the estimated health) and the new capacity used
     * for the health, with what MG4Dash measured. [closed] after a change and once it goes.
     */
    fun battery(a: Activity, closed: () -> Unit) {
        val prefs = Prefs(a)
        val bc = app.mg4dash.energy.BatteryCapacity
        val f = { v: Float -> String.format(java.util.Locale.getDefault(), "%.1f", v) }
        val models = bc.MODELS.map { it.first }
        fun measured() = bc.fromCar()?.let { a.getString(R.string.st_cap_car, f(it)) }
            ?: bc.estimate(a)?.let { a.getString(R.string.st_cap_est, f(it.first), it.second) }
            ?: bc.progress(a).provisional?.let { a.getString(R.string.st_cap_est_current, f(it)) }
            ?: a.getString(R.string.st_cap_none)
        val popup = OptionsPopup(a, a.getString(R.string.vh_battery), R.drawable.ic_battery)
            .choice(a.getString(R.string.en_battery_model), a.getString(R.string.en_battery_model_desc),
                models.map { "$it kWh" }, { models.indexOf(prefs.batteryModel).coerceAtLeast(0) }) { prefs.batteryModel = models[it] }
            .choice(a.label(R.string.st_new_cap), a.getString(R.string.en_new_cap_desc),
                listOf(a.getString(R.string.st_new_cap_default, f(bc.modelNominal(a))), a.getString(R.string.st_new_cap_item_custom)),
                { if (prefs.batteryNewKwh > 0f) 1 else 0 }) { choice ->
                if (choice == 0) prefs.batteryNewKwh = 0f
                else app.mg4dash.ui.Ask.show(a, a.getString(R.string.st_new_cap_title), if (prefs.batteryNewKwh > 0f) prefs.batteryNewKwh.toString() else "", secret = false, number = true) { typed ->
                    typed.trim().replace(',', '.').toFloatOrNull()?.takeIf { it in 30f..120f }?.let { prefs.batteryNewKwh = Math.round(it * 10f) / 10f }
                    closed()
                }
            }
            .note(::measured)
            // True SOC (trial, 17/12): off by default, its details beside it
            .toggle(a.getString(R.string.tsoc_option), a.getString(R.string.tsoc_option_desc), a.getString(R.string.tsoc_details) + " ›",
                { app.mg4dash.ui.TrueSocDetails.show(a) }, { app.mg4dash.system.TrueSocStore.on }) { on ->
                app.mg4dash.system.TrueSocStore.setOn(a, on)
            }
        val reset = a.getString(R.string.vh_soh_reset)
        popup.action(a.getString(R.string.vh_soh), null, reset, dismiss = false) {
            Windows.confirm(a, reset, a.getString(R.string.vh_soh_reset_confirm), reset) {
                MainScope().launch {
                    withContext(Dispatchers.IO) { bc.resetHealth(a) }
                    if (a.isDestroyed) return@launch
                    popup.refresh()
                    closed()
                }
            }
        }
        popup.show { closed() }
    }
}
