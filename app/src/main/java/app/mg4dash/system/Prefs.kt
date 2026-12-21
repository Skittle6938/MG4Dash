package app.mg4dash.system

import android.content.Context
import android.content.SharedPreferences
import app.mg4dash.ui.Soft
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Persistent launcher settings. */
class Prefs(context: Context) {
    private val appCtx: Context = context.applicationContext ?: context
    companion object {
        /** [homeStyle] of Grand affichage (2 is taken by the old Map style). */
        const val STYLE_STANDARD = 0
        const val STYLE_SIMPLE = 1
        const val STYLE_BIG = 3

        /**
         * The battery taken until one is chosen: 64 kWh on the firmwares only the Luxury 64 kWh has, SWI68 (#166)
         * and SWI133 (#206: a fresh install hid its heated seats and wheel), 51 kWh otherwise.
         */
        fun defaultBatteryModel(gen: Firmware.Gen?): Int = if (gen == Firmware.Gen.SWI68 || gen == Firmware.Gen.SWI133) 64 else 51
    }

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE)

    /** A setting read from and written to [sp] at each access, with its default when absent. */
    private class Pref<T>(
        private val key: String,
        private val default: T,
        private val read: SharedPreferences.(String, T) -> T,
        private val write: SharedPreferences.Editor.(String, T) -> SharedPreferences.Editor,
    ) : ReadWriteProperty<Prefs, T> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>): T = thisRef.sp.read(key, default)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: T) = thisRef.sp.edit().write(key, value).apply()
    }
    private fun bool(key: String, default: Boolean) = Pref(key, default, SharedPreferences::getBoolean, SharedPreferences.Editor::putBoolean)
    private fun int(key: String, default: Int) = Pref(key, default, SharedPreferences::getInt, SharedPreferences.Editor::putInt)
    private fun long(key: String, default: Long) = Pref(key, default, SharedPreferences::getLong, SharedPreferences.Editor::putLong)
    private fun float(key: String, default: Float) = Pref(key, default, SharedPreferences::getFloat, SharedPreferences.Editor::putFloat)
    private fun string(key: String, default: String?) = Pref(key, default, SharedPreferences::getString, SharedPreferences.Editor::putString)

    /** Usable battery capacity, for the consumption estimate; with no measurement, the chosen model's (51 kWh: 49 from 100 % to 0 % displayed). */
    var batteryKwh: Float
        get() = sp.getFloat("battery_kwh", app.mg4dash.energy.BatteryCapacity.MODELS.firstOrNull { it.first == batteryModel }?.second ?: 49f)
        set(v) = sp.edit().putFloat("battery_kwh", v).apply()

    /** Model's original battery, in gross kWh: 51, 64 or 77 (battery health reference). */
    /**
     * The battery (gross kWh): the one shared with MG4Link, else Dash's hand choice, else told by the pack voltage,
     * else [defaultBatteryModel] ([BatteryStore]). Setting it is a hand choice.
     */
    var batteryModel: Int
        get() = BatteryStore.used(appCtx)
        set(v) = BatteryStore.choose(appCtx, v)

    /** Map layout: vertical bar on the left instead of the bottom dock (issue #6). */
    var verticalDock by bool("vertical_dock", false)

    /** Vertical bar twice as wide, larger icons (#67). */
    var wideBar by bool("wide_bar", false)

    /** Map layout: without the widget titles (issue #6). */
    /** Consumption widget period: 0 = since the charge, 1 = current trip, 2 = last 1,000 km. */
    var consumptionPeriod by int("consumption_period", 0)

    /** Tyre pressure: 0 = auto (psi with miles, otherwise bar), 1 = bar, 2 = psi, 3 = kPa. */
    var pressureUnit by int("pressure_unit", 0)

    /** Intermittent A/C (#34): compressor on and off durations, in seconds. */
    var acCycleOnSec: Int
        get() = sp.getInt("ac_cycle_on", 300)
        set(v) = sp.edit().putInt("ac_cycle_on", v.coerceIn(30, 1800)).apply()
    var acCycleOffSec: Int
        get() = sp.getInt("ac_cycle_off", 300)
        set(v) = sp.edit().putInt("ac_cycle_off", v.coerceIn(30, 1800)).apply()
    /**
     * MG4Dash's climate actions on the joystick (re-press in AUTO, long presses, [app.mg4dash.climate.WheelCentre]) and its
     * redrawn climate popup; on by default. Off: the car's own joystick and popup.
     */
    var wheelClimateLong by bool("wheel_climate_long", true)
    /** The volume bar at the top in MG4Dash's style over the car's ([app.mg4dash.ui.VolumeBar]); off: the car's own. */
    var volumeBar by bool("volume_bar", true)
    /** Intermittent A/C taken up on the next trip (#61, default); off: it ends with the trip (#34, 01/12). */
    var acCycleResume by bool("ac_cycle_resume", true)
    /** Intermittent A/C turned on by the driver: stays active from one trip to the next until stopped (#61). */
    var acCycleOn by bool("ac_cycle_active", false)

    /** The air's colour always neutral (climate card's option, 04/12): a home card setting, so per profile. */
    var airNeutral by bool("card_climate_neutral_air", false)

    /** The media card without its cover (#36, 05/12), the home picture seen through it; a home card setting, so per profile. */
    var mediaHideArt by bool("card_media_hide_art", false)
    /** The media card's lyrics button, on every home ([app.mg4dash.cards.MediaLyrics]); on by default (18/12), a choice already made is kept. */
    var mediaLyricsButton by bool("card_media_lyrics_button", true)
    /** An FM station logo on the media card: 0 on the right (default), 1 as a watermark (12/12). */
    var fmLogoStyle by int("fm_logo_style", 0)
    /** Radio Dash downloads the FM station logos ([FmLogos]); on by default. */
    var fmLogosDownload by bool("fm_logos_download", true)

    /** Calibration of the displayed set point, in degrees (−5 to +5): display only, the car receives its value. */
    var tempOffset: Int
        get() = sp.getInt("temp_offset", 0).coerceIn(-5, 5)
        set(v) = sp.edit().putInt("temp_offset", v.coerceIn(-5, 5)).apply()

    /** Map: default zoom (14 to 18) and theme (0 = like the app, 1 = light, 2 = dark). */
    var mapZoom by int("map_zoom", 16)
    /** The zoom levels offered for the map: 9 to 18 (9 to 13 for the rain radar, #200). */
    val MAP_ZOOMS get() = 9..18
    val RADAR_ZOOM get() = 11
    var mapTheme by int("map_theme", 0)
    /** Shortcuts page in the map widget's rotation (#38); unticked: map ↔ consumption. */
    var shortcutsPage by bool("shortcuts_page", true)
    /** Address of the map widget's web app card (#97); empty = not set. */
    var webUrl: String
        get() = sp.getString("web_url", "") ?: ""
        set(v) = sp.edit().putString("web_url", v.trim()).apply()
    /** Addresses of the web app card (#98), in their order; the one shown is [webUrl]. */
    var webUrls: List<String>
        get() {
            val one = listOfNotNull(webUrl.ifBlank { null })
            val raw = sp.getString("web_urls", null) ?: return one
            return try { org.json.JSONArray(raw).let { a -> (0 until a.length()).map { a.getString(it) }.filter { it.isNotBlank() } } } catch (_: Exception) { one }
        }
        set(v) = sp.edit().putString("web_urls", org.json.JSONArray(v.filter { it.isNotBlank() }.distinct()).toString()).apply()
    /** A web page or an app in a card stays awake this long after its last touch, then rests (#98). */
    var webWakeSeconds by int("web_wake_s", 10)
    /** Double tap on the web app (trial): false = the fixed full screen (as before), true = a window detached over home. */
    var webFloat by bool("web_float", false)
    /** The web app's window detached over home: it stays so after a rebuild or a new start. */
    var webFloating by bool("web_floating", false)
    /** Its place and size (left, top, width, height in px), kept when it goes back to its card; null = not set yet. */
    var webFloatRect: IntArray?
        get() = rect("web_float_rect")
        set(v) = sp.edit().putString("web_float_rect", v?.joinToString(",")).apply()
    /** The same for the map card and the app shown in it (#98): double tap = a window detached over home. */
    var mapFloat by bool("map_float", false)
    var mapFloating by bool("map_floating", false)
    var mapFloatRect: IntArray?
        get() = rect("map_float_rect")
        set(v) = sp.edit().putString("map_float_rect", v?.joinToString(",")).apply()
    private fun rect(key: String) =
        sp.getString(key, null)?.split(",")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 4 && it[2] > 0 && it[3] > 0 }?.toIntArray()
    /** App shown in the map widget instead of the map (#41, trial); null = OSM map. */
    var mapApp: String?
        get() = sp.getString("map_app", null)
        set(v) {
            sp.edit().putString("map_app", v).apply()
            if (v != null) mapAppsRecent = (listOf(v) + mapAppsRecent.filter { it != v }).take(3)
        }
    /** The last 3 apps chosen for the map card, newest first (#98): its long press menu offers them. */
    var mapAppsRecent: List<String>
        get() = (sp.getString("map_apps_recent", null) ?: mapApp ?: "").split('\n').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("map_apps_recent", v.joinToString("\n")).apply()
    /** New capacity entered by hand for the health calculation (#77); 0 = the model's default value. */
    var batteryNewKwh by float("battery_new_kwh", 0f)

    /** Radio Dash installed: DAB and FM as two separate sources on home. */
    var radioDashBands by bool("radio_dash_bands", true)

    /** Radio Dash: AM band (tab, band change) on cars whose radio has it (Radio Dash #2), off by default. */
    var radioDashAm by bool("radio_dash_am", false)

    /** V2L discharge started on plugging in the adapter (#82), off by default. */
    var v2lAuto by bool("v2l_auto", false)

    /** #29: the Energy page opens when a charger or the V2L adapter is plugged in (off by default). */
    var plugEnergyPage by bool("plug_energy_page", false)

    /** Charge and V2L history (01/12/2026): every session recorded, on by default (energy card's options). */
    var chargeHistory by bool("chg_enabled", true)

    /** The live charge page's curve for fast charges: power by the % (true, Q2) or by the time. */
    var chargeBySoc by bool("chg_by_soc", true)

    /** The same for slow charges: by the time (false, Q2) or by the %. */
    var chargeBySocAc by bool("chg_by_soc_ac", false)

    /** #29: the car is switched off when a slow (AC) charger is plugged in (off by default). */
    var plugPowerOff by bool("plug_power_off", false)
    var mapOfflineSwitch by bool("map_offline_switch", true)
    /** Rain radar over the OpenStreetMap map (#200, RainViewer), off by default. */
    var mapRadar by bool("map_radar", false)
    /** The guidance panel over the OpenStreetMap map (10/12): off, the map keeps all its room; the guidance goes on elsewhere. */
    var mapGuidance by bool("map_guidance", true)

    /**
     * The radar switched (#200, the owner 09/12): on, the map comes out to [RADAR_ZOOM] where showers show (RainViewer
     * stops at zoom 7), its zoom before kept; the driver may then choose another. Off, the zoom before comes back.
     */
    fun switchRadar(on: Boolean) {
        if (on == mapRadar) return
        if (on) {
            val before = mapZoom
            sp.edit().putBoolean("map_radar", true).putInt("map_zoom_before_radar", before)
                .putInt("map_zoom", minOf(before, RADAR_ZOOM)).apply()
        } else {
            val before = sp.getInt("map_zoom_before_radar", -1)
            sp.edit().putBoolean("map_radar", false).remove("map_zoom_before_radar")
                .apply { if (before in MAP_ZOOMS) putInt("map_zoom", before) }.apply()
        }
    }

    /** Heated seats / wheel: 0 = auto (64 / 77 kWh battery), 1 = show, 2 = hide. */
    var heatedSeats by int("heated_seats", 0)

    /** One-pedal driving (#213): 0 = like the car, 1 = shown, 2 = hidden ([app.mg4dash.car.OnePedalConfig.choice]). */
    var onePedalChoice by int("one_pedal_choice", 0)

    /** Units: 0 = like the car, 1 = km, 2 = miles. */
    var units by int("units", 0)

    /** Widget titles: always hidden (less busy, the option was removed). */
    val hideTitles: Boolean get() = true

    /** Map layout weather: 0 = hourly forecast, 1 = daily. */
    var weatherPage by int("weather_page", 0)

    /** Fallback weather position when the vehicle gives no location. */
    var weatherLat by float("weather_lat", 48.8566f)
    var weatherLon by float("weather_lon", 2.3522f)
    /** Open-Meteo weather model (#67): empty = Open-Meteo's automatic choice ("best match"). */
    var weatherModel: String
        get() = sp.getString("weather_model", "") ?: ""
        set(v) = sp.edit().putString("weather_model", v).apply()

    var weatherCity: String
        get() = sp.getString("weather_city", "Paris") ?: "Paris"
        set(v) = sp.edit().putString("weather_city", v).apply()

    /** #179: the climate at start ([ClimateAtStop.NOTHING], LAST, ON, OFF). Nothing by default, shared. */
    var climateAtStart: Int
        get() = (if (!sp.contains(ClimateAtStop.KEY) && sp.getBoolean(ClimateAtStop.OLD_KEY, false)) ClimateAtStop.LAST   // the switch of 4f788d77
            else sp.getInt(ClimateAtStop.KEY, ClimateAtStop.NOTHING)).takeIf { it in ClimateAtStop.NOTHING..ClimateAtStop.OFF } ?: ClimateAtStop.NOTHING
        set(v) = sp.edit().putInt(ClimateAtStop.KEY, v).apply()

    /** Keep climate on (long press on the climate power button). Off by default. */
    var climateHoldEnabled by bool("climhold_enabled", false)
    /** Maximum keep climate on duration in minutes; 0 = unlimited (only the battery threshold stops it). */
    /** Delay before locking the doors in keep climate on, in seconds (time to get out with the key). */
    var climateHoldLockSec by int("climhold_lock_sec", 20)
    /** Keep climate on's set point and fan level (#26), applied as the climate starts; 0: the climate's own. */
    var climateHoldTemp by float("climhold_temp", 0f)
    var climateHoldFan by int("climhold_fan", 0)
    /** Keep climate on at a set time (otherwise right away), first cycle time (minutes since midnight), cycles. */
    var climateHoldScheduled by bool("climhold_scheduled", false)
    var climateHoldStartMin by int("climhold_start_min", 18 * 60)
    /** Keep climate on: screen off once the doors are locked (sleeping in the car, discretion). */
    var climateHoldScreenOff by bool("climhold_screen_off", false)
    var climateHoldRuns by int("climhold_runs", 1)
    var climateHoldRunMin by int("climhold_run_min", 15)
    var climateHoldGapMin by int("climhold_gap_min", 30)
    var climateHoldMaxMin by int("climhold_max_min", 0)

    /** MG4 XPower (320 kW): recognised by itself above 350 hp measured, or chosen in the settings. */
    var xpower by bool("xpower", false)

    /** Full power animation of the Power widget: 0 = none, 1 = rocket (removed, counts as random), 2 = lightning, 3 = flames, 4 = random, 5 = light speed. */
    var powerFx by int("power_fx", 4)

    /**
     * The full power animations ticked (21/11): one of them drawn at each trigger, never the others; none ticked,
     * no animation. Until first set, the old single choice: random = all three, one = that one, none = none.
     */
    var powerFxSet: Set<Int>
        get() = sp.getString("power_fx_on", null)?.let { s -> s.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in app.mg4dash.ui.PowerFx.STYLES }.toSet() }
            ?: app.mg4dash.ui.PowerFx.fromSetting(powerFx)
        set(v) = sp.edit().putString("power_fx_on", v.filter { it in app.mg4dash.ui.PowerFx.STYLES }.sorted().joinToString(",")).apply()
    /** Size step of the shortcuts card in a place of [size] (Shortcuts.grid): 0 = 4 per row as before. */
    fun shortcutsDensity(size: app.mg4dash.ui.HomeSlots.Size?): Int = sp.getInt("sc_density_${size ?: "MEDIUM"}", 0).coerceIn(0, 2)
    fun setShortcutsDensity(size: app.mg4dash.ui.HomeSlots.Size?, d: Int) = sp.edit().putInt("sc_density_${size ?: "MEDIUM"}", d.coerceIn(0, 2)).apply()

    /** Sounds of the full power animations (Settings › Look, under the animation): off by default (15/11). */
    // ── Speed camera alerter (test, OpenStreetMap) ──
    /** The alerter on or off for this profile ([app.mg4dash.radar.RadarWarner]). */
    val radarOn: Boolean get() = app.mg4dash.radar.RadarWarner.on(this)
    /** Orange and red speed on the card when over the limit. */
    var radarVisual by bool("radar_visual", true)
    /** The speed, the limit and the camera zone over the Android Auto card's map ([app.mg4dash.radar.SpeedBubble]). */
    var radarOnMap by bool("radar_on_map", false)
    /** Thresholds in % of the limit instead of the speed unit. */
    var radarThresholdMode: app.mg4dash.radar.ThresholdMode
        get() = app.mg4dash.radar.ThresholdMode.entries.firstOrNull { it.name == sp.getString("radar_threshold_mode", null) }
            ?: if (sp.getBoolean("radar_percent", false)) app.mg4dash.radar.ThresholdMode.PERCENT else app.mg4dash.radar.ThresholdMode.SPEED
        set(v) = sp.edit().putString("radar_threshold_mode", v.name).apply()
    private fun radarMarginKey(strong: Boolean, percent: Boolean, mixed: Boolean): String =
        when {
            mixed && strong -> if (percent) "radar_mixed_high_pct" else "radar_mixed_high"
            mixed -> if (percent) "radar_mixed_low_pct" else "radar_mixed_low"
            strong -> if (percent) "radar_high_pct" else "radar_high"
            else -> if (percent) "radar_low_pct" else "radar_low"
        }

    fun radarMargin(strong: Boolean, percent: Boolean, mixed: Boolean): Float {
        val default = when {
            strong && mixed -> 5f
            strong && percent -> 8f
            strong -> app.mg4dash.radar.Thresholds.DEFAULT_HIGH
            percent -> 2f
            else -> app.mg4dash.radar.Thresholds.DEFAULT_LOW
        }
        return sp.getFloat(radarMarginKey(strong, percent, mixed), default)
    }

    fun setRadarMargin(strong: Boolean, percent: Boolean, mixed: Boolean, value: Float) {
        sp.edit().putFloat(radarMarginKey(strong, percent, mixed), value.coerceIn(0f, 50f)).apply()
    }
    /** The strong alert in a camera zone shows a banner over every app, Android Auto too. */
    var radarBanner by bool("radar_banner", true)
    /** Radius of the prepared trips (km), one of [app.mg4dash.radar.RadarRepo.PREPARE_RADII]. */
    var radarPrepareKm: Int
        get() = app.mg4dash.radar.RadarRepo.prepareRadius(sp.getInt("radar_prepare_km", app.mg4dash.radar.RadarRepo.PREPARE_DEFAULT_KM))
        set(v) = sp.edit().putInt("radar_prepare_km", v).apply()
    /** Age after which the tiles around the car are downloaded again (hours), one of [app.mg4dash.radar.RadarRepo.REFRESH_HOURS]. */
    var radarRefreshHours: Int
        get() = sp.getInt("radar_refresh_hours", app.mg4dash.radar.RadarRepo.REFRESH_DEFAULT_HOURS).coerceIn(1, 720)   // any hour (24/11)
        set(v) = sp.edit().putInt("radar_refresh_hours", v).apply()
    /** Sound of each kind of alert. */
    fun radarSoundOf(kind: app.mg4dash.radar.RadarAlert.Kind): app.mg4dash.radar.RadarAlert.Sound =
        sp.getString("radar_snd_" + kind.key, null)?.let { k -> app.mg4dash.radar.RadarAlert.Sound.values().firstOrNull { it.key == k } } ?: kind.sound
    fun setRadarSoundOf(kind: app.mg4dash.radar.RadarAlert.Kind, v: app.mg4dash.radar.RadarAlert.Sound) = sp.edit().putString("radar_snd_" + kind.key, v.key).apply()
    /** Volume (%) of each kind of alert ([app.mg4dash.radar.RadarAlert.Kind]). */
    fun radarVolume(kind: app.mg4dash.radar.RadarAlert.Kind): Int = sp.getInt("radar_vol_" + kind.key, kind.volume)
    fun setRadarVolume(kind: app.mg4dash.radar.RadarAlert.Kind, v: Int) = sp.edit().putInt("radar_vol_" + kind.key, v.coerceIn(0, 100)).apply()
    /** Seconds between two beeps of the same alert while it lasts, 0 = once only. */
    fun radarRepeat(kind: app.mg4dash.radar.RadarAlert.Kind): Int = sp.getInt("radar_rep_" + kind.key, kind.repeat)
    fun setRadarRepeat(kind: app.mg4dash.radar.RadarAlert.Kind, v: Int) = sp.edit().putInt("radar_rep_" + kind.key, v).apply()
    /** No OpenStreetMap download on the car's 4G: the tiles already kept only. */
    var radarWifiOnly by bool("radar_wifi_only", false)
    /** Camera sources: OpenStreetMap (on by default) and the official French list (off by default). */
    var radarSourceOsm by bool("radar_src_osm", true)
    var radarSourceFrance by bool("radar_src_fr", false)

    /**
     * Heating / cooling on the climate card, its page and the Keep climate screen (#34, set in the card's long-press
     * panel): 0 none, 1 the word only, 2 the word and the animation (default). The old Appearance switch carries over:
     * on = word and animation, off = word only.
     */
    var climateFxMode: Int
        get() = sp.getInt("climate_fx_mode", if (sp.contains("climate_fx")) (if (sp.getBoolean("climate_fx", true)) 2 else 1) else 2).coerceIn(0, 2)
        set(v) = sp.edit().putInt("climate_fx_mode", v.coerceIn(0, 2)).apply()

    /** The warm / cold animation (card, Keep climate screen). */
    val climateFx: Boolean get() = climateFxMode == 2

    /** The word Heating / Cooling (card, page). */
    val climateIndicator: Boolean get() = climateFxMode >= 1

    var fxSound by bool("fx_sound", false)
    /** Volume of the full power animations' sounds, in % (Settings › Look, under the animation). */
    var fxVolume: Int
        get() = sp.getInt("fx_volume", app.mg4dash.ui.FxSound.DEFAULT_VOLUME)
        set(v) = sp.edit().putInt("fx_volume", v.coerceIn(0, 100)).apply()

    /**
     * "Power" energy card (#29): live power bar in the energy card, without
     * drive mode or KERS; the Power page then leaves the scrolling widget.
     */
    /** Audio source at startup: 0 automatic (default), 1 like the car, 2 radio, 3 Bluetooth, 4 USB, 5 CarPlay / Android Auto. */
    var startSource: Int
        // Restored from a profile or a backup: any number read as a known choice
        get() = app.mg4dash.media.StartSource.of(sp.getInt("start_source", 0)).ordinal
        set(v) = sp.edit().putInt("start_source", v).apply()


    /** Phone connection app disabled by MG4Dash (long press on the Android Auto button). */
    var connectionOff by string("connection_off", null)

    /** Connection icons on the weather card (#86). */
    /** Connection icons hidden from the bar, chosen by a long press on it (#86); the phone's network by default. */
    var hiddenConnectionIcons: Set<String>
        get() = sp.getStringSet("conn_icons_hidden", setOf("phone_net")) ?: emptySet()
        set(v) = sp.edit().putStringSet("conn_icons_hidden", v).apply()
    /** The same at the top of the Simple home (18/12), USB included: only the phone, the Wi-Fi and the car's network at first. */
    var hiddenSimpleIcons: Set<String>
        get() = sp.getStringSet("conn_icons_hidden_simple", setOf("phone_net", "bt", "hotspot", "usb_a", "usb_c")) ?: emptySet()
        set(v) = sp.edit().putStringSet("conn_icons_hidden_simple", v).apply()
    /** USB ports shown in the bar (#86): none until the user asks. */
    var shownUsbPorts: Set<String>
        get() = sp.getStringSet("conn_usb_shown", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("conn_usb_shown", v).apply()
    var connectionIcons by bool("connection_icons", true)

    /** Price of a kWh (#102), 0 for none: the cost of each trip, kept with it. */
    var kwhPrice by float("kwh_price", 0f)


    /** Play at car start: 0 as when stopped (default), 1 always paused, 2 always playing. */
    var startPlayback by int("start_playback", 0)

    /** Playback paused when the car leaves READY (25/11), off by default. */
    var pauseOutOfReady by bool("pause_out_of_ready", false)

    /** Last playback state seen (#36), recorded at each change, with its time ([lastPlayingAt], wall clock). */
    var lastPlaying by bool("last_playing", true)

    var lastPlayingAt by long("last_playing_at", 0L)

    /** The state before the last change: kept when that change is the head unit's shutdown pause. */
    var playingBefore by bool("playing_before", true)

    /** The playback state frozen when the car left READY in P: -1 none, 0 paused, 1 playing (cleared at the next READY). */
    var stopFrozen by int("stop_frozen", -1)

    /** "Alive" heartbeat (wall clock), every 5 s while MG4Dash runs: tells the shutdown pause apart without READY. */
    var aliveAt by long("alive_at", 0L)

    /** Sources chosen by the user, most recent first (automatic mode). */
    var sourceHistory: List<String>
        get() = sp.getString("source_history", "").orEmpty().split(',').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("source_history", v.joinToString(",")).apply()

    /** Power card: voltage and current (current, min / max) under the bar; off by default. */
    var powerVa by bool("power_va", false)

    /** The live power shows the instant consumption above 10 km/h (#224); off by default. */
    var instantCons by bool("instant_cons", false)

    /**
     * The trip card (now "Energy use", the trip's consumption split) among the home's defaults and ticked in Cards
     * offered: kept for the installs updated to this version, not for new ones (12/12: it was mistaken for the
     * Recent trips). Decided once, on the first read: a new install has its first install time equal to its last update.
     */
    val tripByDefault: Boolean
        get() {
            if (sp.contains("trip_default")) return sp.getBoolean("trip_default", true)
            val v = try {
                val pi = appCtx.packageManager.getPackageInfo(appCtx.packageName, 0)
                // Any difference: an update (the head unit's clock can sit at 2019 at an update, before the time is set)
                pi.firstInstallTime != pi.lastUpdateTime
            } catch (_: Exception) { true }
            // Maintenance mode writes nothing: decided again outside it
            if (!valetMode) sp.edit().putBoolean("trip_default", v).apply()
            return v
        }

    /** Cards switched off in Settings › Home › Cards offered (their ids): out of the edit mode and of the home screen. */
    var cardsOff: Set<String>
        get() = sp.getStringSet("cards_off", null)?.toSet() ?: if (tripByDefault) emptySet() else setOf("trip")
        set(v) = sp.edit().putStringSet("cards_off", v.toSet()).apply()

    var energyCardPower by bool("energy_card_power", false)

    /** Consumption shown on the power card, and the range taken from it (#29): 0 last charge, 1 trip, 2 last km, 3 the car's. */
    var consSource by int("power_cons_source", 1)

    /** Secondary widget of the right column: 0 = trip, 1 = status, 2 = compact weather. */
    var secondaryWidget by int("secondary_widget", 0)

    /** Briefly opens the SAIC launcher at startup so it registers its interface. */

    /** Service mode: the SAIC launcher stays home, MG4Dash does not take back control. */
    var valetMode: Boolean
        get() = sp.getBoolean("valet_mode", false)
        set(v) = sp.edit().putBoolean("valet_mode", v).commit().let { }
    /**
     * Service mode put by MG4Dash's own crash guard (3 crashes in a row), not by the driver: MG4Dash Rescue may then
     * bring MG4Dash back as the home once its code is repaired (19/11). False for the driver's choice, and for a service
     * mode from before this setting.
     */
    var valetAuto: Boolean
        get() = sp.getBoolean("valet_auto", false)
        set(v) = sp.edit().putBoolean("valet_auto", v).commit().let { }

    /** Wanted charge limit (%), sent to the car. */
    var chargeLimit by int("charge_limit", 100)

    /** Hides the SAIC side bar and banner (immersive mode). */
    /** MG4Dash's own full width keyboard in its text fields, instead of Android's (#93). */
    var ownKeyboard by bool("own_keyboard", true)
    /** The SAIC call window kept full screen too, so the top bar stays hidden during calls (on by default). */
    /** The top bar hidden during calls too: always (24/11, its setting is gone). */
    val callBarHidden: Boolean get() = true

    /** Full screen (the car's bars hidden): always (24/11, its setting is gone). */
    val fullscreen: Boolean get() = true

    /** Widget central haut : 0 = carte OpenStreetMap, 1 = raccourcis. */
    /** Old SDK: bring MG4Dash back in front when the SAIC launcher opens its climate screen (#48). */
    var hideSaicClimate by bool("hide_saic_climate", true)

    /** Day / night change: true = 5 s wait and fade (default), false = immediate. */
    /** Auto mode: night also between sunset and sunrise, even with lights off (#64); on by default. */
    var nightBySun by bool("night_by_sun", true)

    /** Vertical bar side: 0 = driver's side (read from the car), 1 = left, 2 = right (#75). */
    var barSide by int("bar_side", 0)


    var homeWidget by int("home_widget", 0)

    /** Dock's Android Auto button: component of another app, or null = stock Android Auto. */
    var dockAaTarget by string("dock_aa_target", null)

    /** Home Assistant: address (e.g. http://homeassistant.local:8123) and long-lived access token. */
    var haUrl: String
        get() = sp.getString("ha_url", "") ?: ""
        set(v) = sp.edit().putString("ha_url", v.trim()).apply()
    var haToken: String
        get() = sp.getString("ha_token", "") ?: ""
        set(v) = sp.edit().putString("ha_token", v.trim()).apply()
    val haConfigured: Boolean get() = haUrl.isNotBlank() && haToken.isNotBlank()

    /** Cabin temperature source for the Simple header: 0 = off, 1 = MG iSMART, 2 = Home Assistant, 3 = BLE sensor, 4 = outside temp, 5 = weather. */
    var cabinTempSource by int("cabin_temp_source", 0)
    /** When true, fall back to the car's outside temperature (or weather forecast) if cabin temperature is unavailable. */
    var cabinTempFallback by bool("cabin_temp_fallback", true)
    var cabinHaEntity: String
        get() = sp.getString("cabin_ha_entity", "") ?: ""
        set(v) = sp.edit().putString("cabin_ha_entity", v.trim()).apply()
    var cabinBleMac: String
        get() = sp.getString("cabin_ble_mac", "") ?: ""
        set(v) = sp.edit().putString("cabin_ble_mac", v.trim().uppercase(java.util.Locale.US)).apply()
    var cabinBleName: String
        get() = sp.getString("cabin_ble_name", "") ?: ""
        set(v) = sp.edit().putString("cabin_ble_name", v.trim()).apply()
    var cabinIsmartRegion: String
        get() = sp.getString("cabin_ismart_region", "eu") ?: "eu"
        set(v) = sp.edit().putString("cabin_ismart_region", v.trim().lowercase(java.util.Locale.US)).apply()
    var cabinIsmartUser: String
        get() = sp.getString("cabin_ismart_user", "") ?: ""
        set(v) = sp.edit().putString("cabin_ismart_user", v.trim()).apply()
    var cabinIsmartPass: String
        get() = sp.getString("cabin_ismart_pass", "") ?: ""
        set(v) = sp.edit().putString("cabin_ismart_pass", v).apply()
    var cabinIsmartVin: String
        get() = sp.getString("cabin_ismart_vin", "") ?: ""
        set(v) = sp.edit().putString("cabin_ismart_vin", v.trim().uppercase(java.util.Locale.US)).apply()
    var cabinIsmartToken: String
        get() = sp.getString("cabin_ismart_token", "") ?: ""
        set(v) = sp.edit().putString("cabin_ismart_token", v.trim()).apply()
    var cabinIsmartTokenExp by long("cabin_ismart_token_exp", 0L)

    /** Energy data recorder (diagnostic, CSV file). */
    /** "Map" layout: page shown in the stack (0 energy, 1 trip, 2 power, 3 phone). */
    var stackPage by int("stack_page", 0)

    /** Auto stack: goes back to the battery when the car is plugged in. */
    var stackAuto by bool("stack_auto", true)

    /** Dock's left slot: 0 = clock, 1 = Wi-Fi settings. */
    var dockSlot by int("dock_slot", 0)

    /** Home map oriented to the car's heading (otherwise north up). */
    var mapHeadingUp by bool("map_heading_up", false)

    /** MG4Dash and Radio Dash checked in the background, every week (every day with betas). */
    var updateAuto by bool("update_auto", true)

    /** Update: also offer beta versions (GitHub pre-releases). */
    var updateBeta by bool("update_beta", true)

    /** Non-beta release for which the user chose "do not notify again" at startup (version, e.g. 1.1.0). */
    var updateSkipped by string("update_skipped", null)

    var energyLog: Boolean
        get() = sp.getBoolean("energy_log", false)   // off by default: a write every 5 s wears the storage
        set(v) = sp.edit().putBoolean("energy_log", v).apply()

    /**
     * Home style: 0 = the layouts, 1 = simple (3 panes + 2 shortcuts + weather), [STYLE_BIG] = Grand affichage
     * (everything bigger, BigDisplay). 2 is the old Map style, still stored on old installs (HomeSlots.layoutOf).
     */
    var homeStyle by int("home_style", 0)

    /** Secondary pages, independent of the button theme: 0 follows home, 1 simple, 2 full. */
    var climateLayout by int("climate_layout", 0)
    var phoneLayout by int("phone_layout", 0)
    var energyLayout by int("energy_layout", 0)
    var vehicleLayout by int("vehicle_layout", 0)

    fun simpleLayout(choice: Int) = when (choice) { 1 -> true; 2 -> false; else -> homeStyle == 1 }

    /** Simple home: the pages of its pane on the driver's side (ui.SimplePages' bits) and the one shown at the start. */
    var simplePages by int("simple_pages", 7)
    var simpleStart by int("simple_start", 0)
    /** Simple home: show heated seats and steering wheel row on the climate card when equipped (default on). */
    var simpleHeating by bool("simple_heating", true)

    /** Simple home drift power gauge: style (0 dial, 1 LED tach, 2 multi-pod, 3 EV arc), HV voltage pod, unit, cons source, shift lights, opening sweep. */
    var simpleGaugeStyle by int("simple_gauge_style", 0)
    var simpleGaugeHv by bool("simple_gauge_hv", false)
    var simpleGaugeUnit by int("simple_gauge_unit", 0)
    var simpleGaugeCons by int("simple_gauge_cons", 0)
    var simpleGaugeShift by bool("simple_gauge_shift", true)
    var simpleGaugeSweep by bool("simple_gauge_sweep", true)
    var simpleGaugeLayout by int("simple_gauge_layout", 0)
    var simpleGaugeAccent by int("simple_gauge_accent", 0)
    var simpleGaugeRegenColor by int("simple_gauge_regen_color", 0)
    var simpleGaugeNeedle by int("simple_gauge_needle", 0)
    var simpleGaugeFinish by int("simple_gauge_finish", 0)
    var simpleGaugeFx by int("simple_gauge_fx", 2)

    /** The page opened when the car starts (#239), a [WheelPage] name; null: home. Read through [StartPage.chosen]. */
    var startPage by string("start_page", null)

    /** Layout of the places (#38), a HomeSlots.Layout key; null: from [homeStyle] (2 = map on the right). */
    var homeLayout by string("home_layout", null)

    /** Profiles keep the drive mode and the regeneration (Settings › Vehicle, step 12): off by default, shared. */
    var profilesDrive by bool("profiles_drive", false)

    /** The style before Grand affichage (0 Standard, 1 Simple), which its shortcuts tile goes back to. */
    var styleBeforeBig by int("home_style_before_big", 0)

    /** Layout of Grand affichage (a HomeSlots.Layout key of two columns); null: Four. Kept apart from [homeLayout]. */
    var homeLayoutBig by string("home_layout_big", null)

    /** Theme: background (0 navy, 1 black, 2 charcoal, 3 dark green, 4 burgundy) and buttons (0 blue, 1 grey, 2 red, 3 green, 4 orange). */
    var themeBackground: Int
        get() = sp.getInt("theme_bg", 1)   // black by default
        set(v) = sp.edit().putInt("theme_bg", v).commit().let { }
    /** MG4Dash's language ("" = the car's, otherwise en, fr, de…), Settings › General › Language and formats (29/11). */
    var appLanguage: String
        get() = sp.getString("app_language", "") ?: ""
        set(v) = sp.edit().putString("app_language", v).commit().let { }
    /** 12 h clock without AM / PM; 24 h by default (#18). */
    var clock12 by bool("clock_12", false)
    /** Home panel outline: faded downwards (dashboard style, #38) or full (#40). */
    var panelFade by bool("panel_fade", true)
    /** No outline at all around the home panels; [panelFade] kept for when it is chosen again. */
    var panelNone by bool("panel_none", false)
    /** The outline chosen: 0 faded, 1 full, 2 none. */
    var panelOutline: Int
        get() = if (panelNone) 2 else if (panelFade) 0 else 1
        set(v) { panelNone = v == 2; panelFade = v == 0 }
    /** Light / dark: 0 = auto (the car's day / night), 1 = dark, 2 = light. */
    var themeMode: Int
        get() = sp.getInt("theme_mode", 0)
        set(v) = sp.edit().putInt("theme_mode", v).commit().let { }
    var themeAccent: Int
        get() = sp.getInt("theme_accent", app.mg4dash.ui.Themes.DEFAULT_ACCENT)
        set(v) = sp.edit().putInt("theme_accent", v).commit().let { }
    /** Style of every screen: 0 = never chosen (it follows the home), 1 = Classic, 2 = Soft. */
    var themeStyle: Int
        get() = sp.getInt("theme_style", 0)
        set(v) = sp.edit().putInt("theme_style", v).commit().let { }
    /** The style shown: the one chosen; until then Soft on the Simple home, Classic on the others. */
    val softStyle: Boolean get() = when (themeStyle) { 1 -> false; 2 -> true; else -> homeStyle == 1 }

    /**
     * Shortcuts menu (pulled down from the top of the screen), on by default: it also hides MG's fog light button
     * (FogOverlay, from the head unit's next start) and gives back the top left corner it kept free. Off: as before (button in its place, no menu).
     */
    var shortcutsMenu by bool("shortcuts_menu", true)

    /**
     * Settings shown in full, or the everyday ones only. Per profile; off on a new install and in a profile made from the
     * defaults, on where it was never written: an older version's settings, from which nothing disappears.
     */
    var settingsAdvanced by bool("settings_advanced", true)

    /** Towing mode tile added to the shortcuts menu (#214): shared by every profile, unlike the other tiles. */
    var towingTile by bool("towing_tile", false)

    /** Tiles shown in the shortcuts menu, in order (ids of [app.mg4dash.ui.ShortcutTiles.Tile]); null = the default first row. */
    var shortcutTiles: List<String>?
        get() = sp.getString("shortcut_tiles", null)?.split(',')?.filter { it.isNotBlank() }
        set(v) = sp.edit().putString("shortcut_tiles", v?.joinToString(",")).apply()

    /** Lane keeping mode to restore when the driving aids are turned back on from the shortcuts menu (3 = assist). */
    var shortcutLaneMode by int("shortcut_lane_mode", 3)

    /** Front collision choice to restore likewise (1 = warning, 2 = warning + braking). */
    var shortcutFcw by int("shortcut_fcw", 2)

    /** Screen brightness bar under the shortcuts menu's tiles (on by default; switched in its edit mode). */
    var shortcutsBrightness by bool("shortcuts_brightness", true)

    /** ADB turned on at each start (once unlocked), as the adbutil app does; off by default. */
    var adbAtStart by bool("adb_at_start", false)

    /** SAIC's offline debug log kept off (SaicLog, #111); on by default, a choice made stays. */
    var saicLogOff: Boolean
        get() = sp.getBoolean(SaicLog.KEY, true)
        set(v) = sp.edit().putBoolean(SaicLog.KEY, v).apply()

    /** MG4Dash's whole log written to disk (Log.diskErrorsOnly); by default on in betas, off in official releases. */
    var logFull: Boolean
        get() = sp.getBoolean("log_full", Log.fullByDefault(app.mg4dash.BuildConfig.VERSION_NAME))
        set(v) = sp.edit().putBoolean("log_full", v).apply()

    // ── Standalone 7" instrument cluster gauges (Display #1, Navigation tile takeover) ──
    /** Take over the 7" instrument cluster's Navigation tile with live background-rendered MG4Dash gauges. */
    var clusterNavTakeover by bool("cluster_nav_takeover", false)
    /** Active gauge shown on the Navigation tab ("drift", "power", "consumption", "battery_cabin", "tyres", "charging"). */
    var clusterNavGauge: String
        get() = sp.getString("cluster_nav_gauge", app.mg4dash.cluster.ClusterGaugeKind.DRIFT_POWER.id)
            ?: app.mg4dash.cluster.ClusterGaugeKind.DRIFT_POWER.id
        set(v) = sp.edit().putString("cluster_nav_gauge", v).apply()
    /** Optional gauge shown on the Media tab ("none" leaves the stock Media tile untouched). */
    var clusterMediaGauge: String
        get() = sp.getString("cluster_media_gauge", app.mg4dash.cluster.ClusterGaugeKind.NONE)
            ?: app.mg4dash.cluster.ClusterGaugeKind.NONE
        set(v) = sp.edit().putString("cluster_media_gauge", v).apply()
    /** Cycle cluster gauges using right steering-wheel joystick Up/Down when cluster has focus. */
    var clusterWheelCycle by bool("cluster_wheel_cycle", true)
    /** Automatically show the Charging gauge while plugged in and charging. */
    var clusterChargeAuto by bool("cluster_charge_auto", true)
    /** Full-scale power arc cap in kW (0 = Auto-learn from peak power). */
    var clusterPowerMax by int("cluster_power_max", 0)
    /** Learned peak power ceiling in kW when clusterPowerMax == 0. */
    var clusterPowerLearned by int("cluster_power_learned", 170)
    /** Show Power gauge in horsepower (hp) instead of kW. */
    var clusterUseHp by bool("cluster_use_hp", false)
    /** Consumption gauge unit ("kwh100" or "wh"). */
    var clusterConsUnit: String
        get() = sp.getString("cluster_cons_unit", app.mg4dash.cluster.ClusterConsUnit.KWH_PER_100.id)
            ?: app.mg4dash.cluster.ClusterConsUnit.KWH_PER_100.id
        set(v) = sp.edit().putString("cluster_cons_unit", v).apply()
    /** Cluster gauge telemetry refresh rate in ms (250, 500, or 1000). */
    var clusterRefreshMs by int("cluster_refresh_ms", 500)
    /** Force showing the gauge on Display #1 even if the firmware does not report the active tab. */
    var clusterAlwaysShow by bool("cluster_always_show", false)
    /** High-fidelity ambient particle & glow effects on the 7" cluster Drive-Mode gauge. */
    var clusterFx by bool("cluster_fx", true)

    val raw: SharedPreferences get() = sp
}
