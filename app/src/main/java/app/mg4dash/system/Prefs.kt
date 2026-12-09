package app.mg4dash.system

import android.content.Context
import android.content.SharedPreferences

/** Persistent launcher settings. */
class Prefs(context: Context) {
    companion object {
        /** [homeStyle] of Grand affichage (2 is taken by the old Map style). */
        const val STYLE_BIG = 3
    }

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE)

    /** Usable battery capacity, for the consumption estimate; with no measurement, the chosen model's (51 kWh: 49 from 100 % to 0 % displayed). */
    var batteryKwh: Float
        get() = sp.getFloat("battery_kwh", app.mg4dash.energy.BatteryCapacity.MODELS.firstOrNull { it.first == batteryModel }?.second ?: 49f)
        set(v) = sp.edit().putFloat("battery_kwh", v).apply()

    /** Model's original battery, in gross kWh: 51, 64 or 77 (battery health reference). */
    /**
     * The battery (gross kWh), chosen in the Energy page's options; never chosen: 51, or 64 on SWI68, which the
     * Standard 51 kWh never had (#166: an SWI68 Long Range taken for a 51 kWh hid its heated seats and wheel).
     */
    var batteryModel: Int
        get() = sp.getInt("battery_model", if (app.mg4dash.system.Firmware.gen == app.mg4dash.system.Firmware.Gen.SWI68) 64 else 51)
        set(v) = sp.edit().putInt("battery_model", v).apply()

    /** Map layout: vertical bar on the left instead of the bottom dock (issue #6). */
    var verticalDock: Boolean
        get() = sp.getBoolean("vertical_dock", false)
        set(v) = sp.edit().putBoolean("vertical_dock", v).apply()

    /** Vertical bar twice as wide, larger icons (#67). */
    var wideBar: Boolean
        get() = sp.getBoolean("wide_bar", false)
        set(v) = sp.edit().putBoolean("wide_bar", v).apply()

    /** Map layout: without the widget titles (issue #6). */
    /** Consumption widget period: 0 = since the charge, 1 = current trip, 2 = last 1,000 km. */
    var consumptionPeriod: Int
        get() = sp.getInt("consumption_period", 0)
        set(v) = sp.edit().putInt("consumption_period", v).apply()

    /** Tyre pressure: 0 = auto (psi with miles, otherwise bar), 1 = bar, 2 = psi, 3 = kPa. */
    var pressureUnit: Int
        get() = sp.getInt("pressure_unit", 0)
        set(v) = sp.edit().putInt("pressure_unit", v).apply()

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
    var wheelClimateLong: Boolean
        get() = sp.getBoolean("wheel_climate_long", true)
        set(v) = sp.edit().putBoolean("wheel_climate_long", v).apply()
    /** Intermittent A/C taken up on the next trip (#61, default); off: it ends with the trip (#34, 01/12). */
    var acCycleResume: Boolean
        get() = sp.getBoolean("ac_cycle_resume", true)
        set(v) = sp.edit().putBoolean("ac_cycle_resume", v).apply()
    /** Intermittent A/C turned on by the driver: stays active from one trip to the next until stopped (#61). */
    var acCycleOn: Boolean
        get() = sp.getBoolean("ac_cycle_active", false)
        set(v) = sp.edit().putBoolean("ac_cycle_active", v).apply()

    /** The air's colour always neutral (climate card's option, 04/12): a home card setting, so per profile. */
    var airNeutral: Boolean
        get() = sp.getBoolean("card_climate_neutral_air", false)
        set(v) = sp.edit().putBoolean("card_climate_neutral_air", v).apply()

    /** The media card without its cover (#36, 05/12), the home picture seen through it; a home card setting, so per profile. */
    var mediaHideArt: Boolean
        get() = sp.getBoolean("card_media_hide_art", false)
        set(v) = sp.edit().putBoolean("card_media_hide_art", v).apply()

    /** Calibration of the displayed set point, in degrees (−5 to +5): display only, the car receives its value. */
    var tempOffset: Int
        get() = sp.getInt("temp_offset", 0).coerceIn(-5, 5)
        set(v) = sp.edit().putInt("temp_offset", v.coerceIn(-5, 5)).apply()

    /** Map: default zoom (14 to 18) and theme (0 = like the app, 1 = light, 2 = dark). */
    var mapZoom: Int
        get() = sp.getInt("map_zoom", 16)
        set(v) = sp.edit().putInt("map_zoom", v).apply()
    /** The zoom levels offered for the map: 9 to 18 (9 to 13 for the rain radar, #200). */
    val MAP_ZOOMS get() = 9..18
    val RADAR_ZOOM get() = 11
    var mapTheme: Int
        get() = sp.getInt("map_theme", 0)
        set(v) = sp.edit().putInt("map_theme", v).apply()
    /** With no connection (and no cached tiles), the map gives way to the energy widget (#15). */
    /** Zoom +, zoom − and full screen buttons hidden, shown for a few seconds on touching the map (#15). */
    var mapAutoHide: Boolean
        get() = sp.getBoolean("map_auto_hide", false)
        set(v) = sp.edit().putBoolean("map_auto_hide", v).apply()
    /** Shortcuts page in the map widget's rotation (#38); unticked: map ↔ consumption. */
    var shortcutsPage: Boolean
        get() = sp.getBoolean("shortcuts_page", true)
        set(v) = sp.edit().putBoolean("shortcuts_page", v).apply()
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
    var webWakeSeconds: Int
        get() = sp.getInt("web_wake_s", 10)
        set(v) = sp.edit().putInt("web_wake_s", v).apply()
    /** Double tap on the web app (trial): false = the fixed full screen (as before), true = a window detached over home. */
    var webFloat: Boolean
        get() = sp.getBoolean("web_float", false)
        set(v) = sp.edit().putBoolean("web_float", v).apply()
    /** The web app's window detached over home: it stays so after a rebuild or a new start. */
    var webFloating: Boolean
        get() = sp.getBoolean("web_floating", false)
        set(v) = sp.edit().putBoolean("web_floating", v).apply()
    /** Its place and size (left, top, width, height in px), kept when it goes back to its card; null = not set yet. */
    var webFloatRect: IntArray?
        get() = rect("web_float_rect")
        set(v) = sp.edit().putString("web_float_rect", v?.joinToString(",")).apply()
    /** The same for the map card and the app shown in it (#98): double tap = a window detached over home. */
    var mapFloat: Boolean
        get() = sp.getBoolean("map_float", false)
        set(v) = sp.edit().putBoolean("map_float", v).apply()
    var mapFloating: Boolean
        get() = sp.getBoolean("map_floating", false)
        set(v) = sp.edit().putBoolean("map_floating", v).apply()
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
    var batteryNewKwh: Float
        get() = sp.getFloat("battery_new_kwh", 0f)
        set(v) = sp.edit().putFloat("battery_new_kwh", v).apply()

    /** Radio Dash installed: DAB and FM as two separate sources on home. */
    var radioDashBands: Boolean
        get() = sp.getBoolean("radio_dash_bands", true)
        set(v) = sp.edit().putBoolean("radio_dash_bands", v).apply()

    /** Radio Dash: AM band (tab, band change) on cars whose radio has it (Radio Dash #2), off by default. */
    var radioDashAm: Boolean
        get() = sp.getBoolean("radio_dash_am", false)
        set(v) = sp.edit().putBoolean("radio_dash_am", v).apply()

    /** V2L discharge started on plugging in the adapter (#82), off by default. */
    var v2lAuto: Boolean
        get() = sp.getBoolean("v2l_auto", false)
        set(v) = sp.edit().putBoolean("v2l_auto", v).apply()

    /** #29: the Energy page opens when a charger or the V2L adapter is plugged in (off by default). */
    var plugEnergyPage: Boolean
        get() = sp.getBoolean("plug_energy_page", false)
        set(v) = sp.edit().putBoolean("plug_energy_page", v).apply()

    /** Charge and V2L history (01/12/2026): every session recorded, on by default (energy card's options). */
    var chargeHistory: Boolean
        get() = sp.getBoolean("chg_enabled", true)
        set(v) = sp.edit().putBoolean("chg_enabled", v).apply()

    /** The live charge page's curve for fast charges: power by the % (true, owner Q2) or by the time. */
    var chargeBySoc: Boolean
        get() = sp.getBoolean("chg_by_soc", true)
        set(v) = sp.edit().putBoolean("chg_by_soc", v).apply()

    /** The same for slow charges: by the time (false, owner Q2) or by the %. */
    var chargeBySocAc: Boolean
        get() = sp.getBoolean("chg_by_soc_ac", false)
        set(v) = sp.edit().putBoolean("chg_by_soc_ac", v).apply()

    /** #29: the car is switched off when a slow (AC) charger is plugged in (off by default). */
    var plugPowerOff: Boolean
        get() = sp.getBoolean("plug_power_off", false)
        set(v) = sp.edit().putBoolean("plug_power_off", v).apply()
    var mapOfflineSwitch: Boolean
        get() = sp.getBoolean("map_offline_switch", true)
        set(v) = sp.edit().putBoolean("map_offline_switch", v).apply()
    /** Rain radar over the OpenStreetMap map (#200, RainViewer), off by default. */
    var mapRadar: Boolean
        get() = sp.getBoolean("map_radar", false)
        set(v) = sp.edit().putBoolean("map_radar", v).apply()

    /**
     * The radar switched (#200, owner 09/12): on, the map comes out to [RADAR_ZOOM] where showers show (RainViewer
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
    var heatedSeats: Int
        get() = sp.getInt("heated_seats", 0)
        set(v) = sp.edit().putInt("heated_seats", v).apply()

    /** Units: 0 = like the car, 1 = km, 2 = miles. */
    var units: Int
        get() = sp.getInt("units", 0)
        set(v) = sp.edit().putInt("units", v).apply()

    /** Widget titles: always hidden (less busy, the option was removed). */
    val hideTitles: Boolean get() = true

    /** Map layout weather: 0 = hourly forecast, 1 = daily. */
    var weatherPage: Int
        get() = sp.getInt("weather_page", 0)
        set(v) = sp.edit().putInt("weather_page", v).apply()

    /** Fallback weather position when the vehicle gives no location. */
    var weatherLat: Float
        get() = sp.getFloat("weather_lat", 48.8566f)
        set(v) = sp.edit().putFloat("weather_lat", v).apply()
    var weatherLon: Float
        get() = sp.getFloat("weather_lon", 2.3522f)
        set(v) = sp.edit().putFloat("weather_lon", v).apply()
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
    var climateHoldEnabled: Boolean
        get() = sp.getBoolean("climhold_enabled", false)
        set(v) = sp.edit().putBoolean("climhold_enabled", v).apply()
    /** Maximum keep climate on duration in minutes; 0 = unlimited (only the battery threshold stops it). */
    /** Delay before locking the doors in keep climate on, in seconds (time to get out with the key). */
    var climateHoldLockSec: Int
        get() = sp.getInt("climhold_lock_sec", 20)
        set(v) = sp.edit().putInt("climhold_lock_sec", v).apply()
    /** Keep climate on's set point and fan level (#26), applied as the climate starts; 0: the climate's own. */
    var climateHoldTemp: Float
        get() = sp.getFloat("climhold_temp", 0f)
        set(v) = sp.edit().putFloat("climhold_temp", v).apply()
    var climateHoldFan: Int
        get() = sp.getInt("climhold_fan", 0)
        set(v) = sp.edit().putInt("climhold_fan", v).apply()
    /** Keep climate on at a set time (otherwise right away), first cycle time (minutes since midnight), cycles. */
    var climateHoldScheduled: Boolean
        get() = sp.getBoolean("climhold_scheduled", false)
        set(v) = sp.edit().putBoolean("climhold_scheduled", v).apply()
    var climateHoldStartMin: Int
        get() = sp.getInt("climhold_start_min", 18 * 60)
        set(v) = sp.edit().putInt("climhold_start_min", v).apply()
    /** Keep climate on: screen off once the doors are locked (sleeping in the car, discretion). */
    var climateHoldScreenOff: Boolean
        get() = sp.getBoolean("climhold_screen_off", false)
        set(v) = sp.edit().putBoolean("climhold_screen_off", v).apply()
    var climateHoldRuns: Int
        get() = sp.getInt("climhold_runs", 1)
        set(v) = sp.edit().putInt("climhold_runs", v).apply()
    var climateHoldRunMin: Int
        get() = sp.getInt("climhold_run_min", 15)
        set(v) = sp.edit().putInt("climhold_run_min", v).apply()
    var climateHoldGapMin: Int
        get() = sp.getInt("climhold_gap_min", 30)
        set(v) = sp.edit().putInt("climhold_gap_min", v).apply()
    var climateHoldMaxMin: Int
        get() = sp.getInt("climhold_max_min", 0)
        set(v) = sp.edit().putInt("climhold_max_min", v).apply()

    /** MG4 XPower (320 kW): recognised by itself above 350 hp measured, or chosen in the settings. */
    var xpower: Boolean
        get() = sp.getBoolean("xpower", false)
        set(v) = sp.edit().putBoolean("xpower", v).apply()

    /** Full power animation of the Power widget: 0 = none, 1 = rocket (removed, counts as random), 2 = lightning, 3 = flames, 4 = random, 5 = light speed. */
    var powerFx: Int
        get() = sp.getInt("power_fx", 4)
        set(v) = sp.edit().putInt("power_fx", v).apply()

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
    /** Orange and red speed on the card when over the limit. */
    var radarVisual: Boolean
        get() = sp.getBoolean("radar_visual", true)
        set(v) = sp.edit().putBoolean("radar_visual", v).apply()
    /** Beeps: 0 none, 1 strong alerts only, 2 both levels (the strong alert in a camera zone always beeps). */
    var radarSound: Int
        get() = sp.getInt("radar_sound", 0)
        set(v) = sp.edit().putInt("radar_sound", v.coerceIn(0, 2)).apply()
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
    var radarBanner: Boolean
        get() = sp.getBoolean("radar_banner", true)
        set(v) = sp.edit().putBoolean("radar_banner", v).apply()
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
    var radarWifiOnly: Boolean
        get() = sp.getBoolean("radar_wifi_only", false)
        set(v) = sp.edit().putBoolean("radar_wifi_only", v).apply()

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

    var fxSound: Boolean
        get() = sp.getBoolean("fx_sound", false)
        set(v) = sp.edit().putBoolean("fx_sound", v).apply()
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
    var connectionOff: String?
        get() = sp.getString("connection_off", null)
        set(v) = sp.edit().putString("connection_off", v).apply()

    /** Connection icons on the weather card (#86). */
    /** Connection icons hidden from the bar, chosen by a long press on it (#86); the phone's network by default. */
    var hiddenConnectionIcons: Set<String>
        get() = sp.getStringSet("conn_icons_hidden", setOf("phone_net")) ?: emptySet()
        set(v) = sp.edit().putStringSet("conn_icons_hidden", v).apply()
    /** USB ports shown in the bar (#86): none until the user asks. */
    var shownUsbPorts: Set<String>
        get() = sp.getStringSet("conn_usb_shown", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("conn_usb_shown", v).apply()
    var connectionIcons: Boolean
        get() = sp.getBoolean("connection_icons", true)
        set(v) = sp.edit().putBoolean("connection_icons", v).apply()

    /** Price of a kWh (#102), 0 for none: the cost of each trip, kept with it. */
    var kwhPrice: Float
        get() = sp.getFloat("kwh_price", 0f)
        set(v) = sp.edit().putFloat("kwh_price", v).apply()


    /** Play at car start: 0 as when stopped (default), 1 always paused, 2 always playing. */
    var startPlayback: Int
        get() = sp.getInt("start_playback", 0)
        set(v) = sp.edit().putInt("start_playback", v).apply()

    /** Playback paused when the car leaves READY (25/11), off by default. */
    var pauseOutOfReady: Boolean
        get() = sp.getBoolean("pause_out_of_ready", false)
        set(v) = sp.edit().putBoolean("pause_out_of_ready", v).apply()

    /** Last playback state seen (#36), recorded at each change, with its time ([lastPlayingAt], wall clock). */
    var lastPlaying: Boolean
        get() = sp.getBoolean("last_playing", true)
        set(v) = sp.edit().putBoolean("last_playing", v).apply()

    var lastPlayingAt: Long
        get() = sp.getLong("last_playing_at", 0L)
        set(v) = sp.edit().putLong("last_playing_at", v).apply()

    /** The state before the last change: kept when that change is the head unit's shutdown pause. */
    var playingBefore: Boolean
        get() = sp.getBoolean("playing_before", true)
        set(v) = sp.edit().putBoolean("playing_before", v).apply()

    /** The playback state frozen when the car left READY in P: -1 none, 0 paused, 1 playing (cleared at the next READY). */
    var stopFrozen: Int
        get() = sp.getInt("stop_frozen", -1)
        set(v) = sp.edit().putInt("stop_frozen", v).apply()

    /** "Alive" heartbeat (wall clock), every 5 s while MG4Dash runs: tells the shutdown pause apart without READY. */
    var aliveAt: Long
        get() = sp.getLong("alive_at", 0L)
        set(v) = sp.edit().putLong("alive_at", v).apply()

    /** Sources chosen by the user, most recent first (automatic mode). */
    var sourceHistory: List<String>
        get() = sp.getString("source_history", "").orEmpty().split(',').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("source_history", v.joinToString(",")).apply()

    /** Power card: voltage and current (current, min / max) under the bar; off by default. */
    var powerVa: Boolean
        get() = sp.getBoolean("power_va", false)
        set(v) = sp.edit().putBoolean("power_va", v).apply()

    /** Cards switched off in Settings › Home › Cards offered (their ids): out of the edit mode and of the home screen. */
    var cardsOff: Set<String>
        get() = sp.getStringSet("cards_off", null)?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("cards_off", v.toSet()).apply()

    var energyCardPower: Boolean
        get() = sp.getBoolean("energy_card_power", false)
        set(v) = sp.edit().putBoolean("energy_card_power", v).apply()

    /** Consumption shown on the power card, and the range taken from it (#29): 0 last charge, 1 trip, 2 last km, 3 the car's. */
    var consSource: Int
        get() = sp.getInt("power_cons_source", 1)
        set(v) = sp.edit().putInt("power_cons_source", v).apply()

    /** Secondary widget of the right column: 0 = trip, 1 = status, 2 = compact weather. */
    var secondaryWidget: Int
        get() = sp.getInt("secondary_widget", 0)
        set(v) = sp.edit().putInt("secondary_widget", v).apply()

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
    var chargeLimit: Int
        get() = sp.getInt("charge_limit", 100)
        set(v) = sp.edit().putInt("charge_limit", v).apply()

    /** Hides the SAIC side bar and banner (immersive mode). */
    /** MG4Dash's own full width keyboard in its text fields, instead of Android's (#93). */
    var ownKeyboard: Boolean
        get() = sp.getBoolean("own_keyboard", true)
        set(v) = sp.edit().putBoolean("own_keyboard", v).apply()
    /** The SAIC call window kept full screen too, so the top bar stays hidden during calls (on by default). */
    /** The top bar hidden during calls too: always (24/11, its setting is gone). */
    val callBarHidden: Boolean get() = true

    /** Full screen (the car's bars hidden): always (24/11, its setting is gone). */
    val fullscreen: Boolean get() = true

    /** Widget central haut : 0 = carte OpenStreetMap, 1 = raccourcis. */
    /** Old SDK: bring MG4Dash back in front when the SAIC launcher opens its climate screen (#48). */
    var hideSaicClimate: Boolean
        get() = sp.getBoolean("hide_saic_climate", true)
        set(v) = sp.edit().putBoolean("hide_saic_climate", v).apply()

    /** Day / night change: true = 5 s wait and fade (default), false = immediate. */
    /** Auto mode: night also between sunset and sunrise, even with lights off (#64); on by default. */
    var nightBySun: Boolean
        get() = sp.getBoolean("night_by_sun", true)
        set(v) = sp.edit().putBoolean("night_by_sun", v).apply()

    /** Vertical bar side: 0 = driver's side (read from the car), 1 = left, 2 = right (#75). */
    var barSide: Int
        get() = sp.getInt("bar_side", 0)
        set(v) = sp.edit().putInt("bar_side", v).apply()


    var homeWidget: Int
        get() = sp.getInt("home_widget", 0)
        set(v) = sp.edit().putInt("home_widget", v).apply()

    /** Dock's Android Auto button: component of another app, or null = stock Android Auto. */
    var dockAaTarget: String?
        get() = sp.getString("dock_aa_target", null)
        set(v) = sp.edit().putString("dock_aa_target", v).apply()

    /** Home Assistant: address (e.g. http://homeassistant.local:8123) and long-lived access token. */
    var haUrl: String
        get() = sp.getString("ha_url", "") ?: ""
        set(v) = sp.edit().putString("ha_url", v.trim()).apply()
    var haToken: String
        get() = sp.getString("ha_token", "") ?: ""
        set(v) = sp.edit().putString("ha_token", v.trim()).apply()
    val haConfigured: Boolean get() = haUrl.isNotBlank() && haToken.isNotBlank()

    /** Energy data recorder (diagnostic, CSV file). */
    /** "Map" layout: page shown in the stack (0 energy, 1 trip, 2 power, 3 phone). */
    var stackPage: Int
        get() = sp.getInt("stack_page", 0)
        set(v) = sp.edit().putInt("stack_page", v).apply()

    /** Auto stack: goes back to the battery when the car is plugged in. */
    var stackAuto: Boolean
        get() = sp.getBoolean("stack_auto", true)
        set(v) = sp.edit().putBoolean("stack_auto", v).apply()

    /** Dock's left slot: 0 = clock, 1 = Wi-Fi settings. */
    var dockSlot: Int
        get() = sp.getInt("dock_slot", 0)
        set(v) = sp.edit().putInt("dock_slot", v).apply()

    /** Home map oriented to the car's heading (otherwise north up). */
    var mapHeadingUp: Boolean
        get() = sp.getBoolean("map_heading_up", false)
        set(v) = sp.edit().putBoolean("map_heading_up", v).apply()

    /** MG4Dash and Radio Dash checked in the background, every week (every day with betas). */
    var updateAuto: Boolean
        get() = sp.getBoolean("update_auto", true)
        set(v) = sp.edit().putBoolean("update_auto", v).apply()

    /** Update: also offer beta versions (GitHub pre-releases). */
    var updateBeta: Boolean
        get() = sp.getBoolean("update_beta", true)
        set(v) = sp.edit().putBoolean("update_beta", v).apply()

    /** Non-beta release for which the user chose "do not notify again" at startup (version, e.g. 1.1.0). */
    var updateSkipped: String?
        get() = sp.getString("update_skipped", null)
        set(v) = sp.edit().putString("update_skipped", v).apply()

    var energyLog: Boolean
        get() = sp.getBoolean("energy_log", false)   // off by default: a write every 5 s wears the storage
        set(v) = sp.edit().putBoolean("energy_log", v).apply()

    /**
     * Home style: 0 = the layouts, 1 = simple (3 panes + 2 shortcuts + weather), [STYLE_BIG] = Grand affichage
     * (everything bigger, BigDisplay). 2 is the old Map style, still stored on old installs (HomeSlots.layoutOf).
     */
    var homeStyle: Int
        get() = sp.getInt("home_style", 0)
        set(v) = sp.edit().putInt("home_style", v).apply()

    /** Layout of the places (#38), a HomeSlots.Layout key; null: from [homeStyle] (2 = map on the right). */
    var homeLayout: String?
        get() = sp.getString("home_layout", null)
        set(v) = sp.edit().putString("home_layout", v).apply()

    /** Profiles keep the drive mode and the regeneration (Settings › Vehicle, step 12): off by default, shared. */
    var profilesDrive: Boolean
        get() = sp.getBoolean("profiles_drive", false)
        set(v) = sp.edit().putBoolean("profiles_drive", v).apply()

    /** The style before Grand affichage (0 Standard, 1 Simple), which its shortcuts tile goes back to. */
    var styleBeforeBig: Int
        get() = sp.getInt("home_style_before_big", 0)
        set(v) = sp.edit().putInt("home_style_before_big", v).apply()

    /** Layout of Grand affichage (a HomeSlots.Layout key of two columns); null: Four. Kept apart from [homeLayout]. */
    var homeLayoutBig: String?
        get() = sp.getString("home_layout_big", null)
        set(v) = sp.edit().putString("home_layout_big", v).apply()

    /** Theme: background (0 navy, 1 black, 2 charcoal, 3 dark green, 4 burgundy) and buttons (0 blue, 1 grey, 2 red, 3 green, 4 orange). */
    var themeBackground: Int
        get() = sp.getInt("theme_bg", 1)   // black by default
        set(v) = sp.edit().putInt("theme_bg", v).commit().let { }
    /** MG4Dash's language ("" = the car's, otherwise en, fr, de…), Settings › General › Language and formats (29/11). */
    var appLanguage: String
        get() = sp.getString("app_language", "") ?: ""
        set(v) = sp.edit().putString("app_language", v).commit().let { }
    /** 12 h clock without AM / PM; 24 h by default (#18). */
    var clock12: Boolean
        get() = sp.getBoolean("clock_12", false)
        set(v) = sp.edit().putBoolean("clock_12", v).apply()
    /** Home panel outline: faded downwards (dashboard style, #38) or full (#40). */
    var panelFade: Boolean
        get() = sp.getBoolean("panel_fade", true)
        set(v) = sp.edit().putBoolean("panel_fade", v).apply()
    /** Light / dark: 0 = auto (the car's day / night), 1 = dark, 2 = light. */
    var themeMode: Int
        get() = sp.getInt("theme_mode", 0)
        set(v) = sp.edit().putInt("theme_mode", v).commit().let { }
    var themeAccent: Int
        get() = sp.getInt("theme_accent", app.mg4dash.ui.Themes.DEFAULT_ACCENT)
        set(v) = sp.edit().putInt("theme_accent", v).commit().let { }

    /**
     * Shortcuts menu (pulled down from the top of the screen), on by default: it also hides MG's fog light button
     * (FogOverlay, from the head unit's next start) and gives back the top left corner it kept free. Off: as before (button in its place, no menu).
     */
    var shortcutsMenu: Boolean
        get() = sp.getBoolean("shortcuts_menu", true)
        set(v) = sp.edit().putBoolean("shortcuts_menu", v).apply()

    /** Tiles shown in the shortcuts menu, in order (ids of [app.mg4dash.ui.ShortcutTiles.Tile]); null = the default first row. */
    var shortcutTiles: List<String>?
        get() = sp.getString("shortcut_tiles", null)?.split(',')?.filter { it.isNotBlank() }
        set(v) = sp.edit().putString("shortcut_tiles", v?.joinToString(",")).apply()

    /** Lane keeping mode to restore when the driving aids are turned back on from the shortcuts menu (3 = assist). */
    var shortcutLaneMode: Int
        get() = sp.getInt("shortcut_lane_mode", 3)
        set(v) = sp.edit().putInt("shortcut_lane_mode", v).apply()

    /** Front collision choice to restore likewise (1 = warning, 2 = warning + braking). */
    var shortcutFcw: Int
        get() = sp.getInt("shortcut_fcw", 2)
        set(v) = sp.edit().putInt("shortcut_fcw", v).apply()

    /** Screen brightness bar under the shortcuts menu's tiles (on by default; switched in its edit mode). */
    var shortcutsBrightness: Boolean
        get() = sp.getBoolean("shortcuts_brightness", true)
        set(v) = sp.edit().putBoolean("shortcuts_brightness", v).apply()

    /** ADB turned on at each start (once unlocked), as the adbutil app does; off by default. */
    var adbAtStart: Boolean
        get() = sp.getBoolean("adb_at_start", false)
        set(v) = sp.edit().putBoolean("adb_at_start", v).apply()

    /** SAIC's offline debug log kept off (SaicLog, #111); on by default, a choice made stays. */
    var saicLogOff: Boolean
        get() = sp.getBoolean(SaicLog.KEY, true)
        set(v) = sp.edit().putBoolean(SaicLog.KEY, v).apply()

    /** MG4Dash's whole log written to disk (Log.diskErrorsOnly); by default on in betas, off in official releases. */
    var logFull: Boolean
        get() = sp.getBoolean("log_full", Log.fullByDefault(app.mg4dash.BuildConfig.VERSION_NAME))
        set(v) = sp.edit().putBoolean("log_full", v).apply()

    val raw: SharedPreferences get() = sp
}
