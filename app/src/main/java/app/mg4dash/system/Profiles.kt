package app.mg4dash.system

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Driver identities, dashboard ownership and restartable switches. Vehicle presets are fixed, explicit choices. */
object Profiles {
    private const val TAG = "Profiles"
    const val FILE = "mg4_profiles"
    private const val SETTINGS = "mg4launcher"
    private const val SOUND = "mg4_sound_triggers"
    const val MAX = 5
    const val NAME_MAX = 16

    data class Profile(val id: String, val name: String, val phone: String? = null, val phoneEnabled: Boolean = phone != null)

    enum class Refusal { EMPTY, TOO_LONG, TAKEN, FULL, LAST }

    // ── Personal or shared: every setting written in the code is one or the other (ProfilesKeysTest) ──

    /** The settings that follow the profile, by name. */
    val PERSONAL = setOf(
        // Home: style, layout and cards of each place, the shortcuts card's tiles, the connection bar
        "climate_layout", "phone_layout", "energy_layout", "vehicle_layout", "radio_layout",
        "home_style", "simple_pages", "simple_start", "simple_show_car", "simple_heating", "simple_gauge_tab_driver", "simple_gauge_tab_other", "start_page", "home_style_before_big", "home_layout", "home_layout_big", "home_widget", "secondary_widget", "stack_page",
        "stack_auto", "weather_page", "shortcuts_page", "energy_card_power", "conn_icons_hidden", "conn_icons_hidden_simple", "conn_usb_shown", "fav_phone_count",
        // Look: theme, background, colour, transitions, night at sunset, effects and their volume
        "theme_mode", "theme_bg", "theme_accent", "theme_style", "bg_splash", "bg_home_dark", "bg_home_light", "bg_opacity", "theme_smooth", "night_by_sun", "panel_fade", "panel_none", "climate_fx", "climate_fx_mode", "power_fx",
        "fx_sound", "fx_volume", "power_va", "power_fx_on", "instant_cons",
        // Bar: at the bottom or vertical, side, wide, the Android Auto button's app
        "vertical_dock", "bar_side", "wide_bar", "dock_aa_target", "dock_slot", "dock_long_press",
        // Shortcuts menu: its tiles and the brightness bar (the menu itself stays shared, for MG's fog button)
        "shortcut_tiles", "shortcuts_brightness",
        // Screen: full screen, top bar during calls, MG4Dash's keyboard; the brightness
        "fullscreen", "call_bar_hidden", "own_keyboard", "bright_auto", "bright_adj", "bright_value", "bright_smart",
        // Settings: every setting shown, or the everyday ones only
        "settings_advanced",
        // Media: start source and playback, MG4Radio's bands
        "start_source", "start_playback", "pause_out_of_ready", "radio_dash_bands", "radio_dash_am",
        // Map and web
        "map_app", "map_apps_recent", "map_zoom", "map_heading_up", "map_theme", "map_auto_hide", "map_float", "map_float_rect",
        "map_floating", "map_offline_switch", "map_radar", "map_guidance", "map_zoom_before_radar", "web_url", "web_urls", "web_float", "web_float_rect", "web_floating", "web_wake_s", "map_direct_touch", "web_direct_touch",
        // Services: Home Assistant, the weather's town and model
        "ha_url", "ha_token", "ha_confirm", "weather_city", "weather_lat", "weather_lon", "weather_model",
        // Units, 12 h clock, consumption period
        "units", "pressure_unit", "clock_12", "consumption_period",
        // Speed cameras: sounds, visual alerts, volumes, thresholds
        "radar_sound", "radar_visual", "radar_banner", "radar_percent", "radar_prepare_km", "radar_high", "radar_high_pct", "radar_low", "radar_low_pct",
        "radar_on", "radar_on_map", "radar_on_map_mode", "radar_threshold_mode", "radar_mixed_low", "radar_mixed_low_pct", "radar_mixed_high", "radar_mixed_high_pct",
    )

    /** The settings that follow the profile, by family. */
    val PERSONAL_PREFIXES = listOf("gauge_", "slots_", "slot_now_", "conn_slot_", "wc_", "sc_", "fav_phone_", "radar_snd_", "radar_vol_", "radar_rep_",
        // The smart brightness's learnt curves (one per light / dark look)
        "bright_curve_",
        // The cards switched off (Settings › Home › Cards offered)
        "cards_off",
        // The home cards' own settings (cards.CardPrefs: "card_<id>_<name>")
        "card_")

    /** Shared by every profile (the car, the system, the data, the climate, the state of the moment), by name. */
    val SHARED = setOf(
        // The car
        "storage_clean_at", "clean_car_logs", "version", "paint", "roof", "wheel", "three_quarter", "rhd", "livery", "last_official",   // its look on the pages (CarLook, own file)
        "battery_kwh", "battery_model", "battery_shared_copy", "battery_shared_taken_over", "battery_nmc_seen", "battery_new_kwh", "heated_seats", "temp_offset", "charge_limit", "v2l_auto", "plug_energy_page", "plug_power_off", "kwh_price", "xpower", "true_soc",
        "rhd_cached", "force_rhd", "popup_frame", "volume_signal_taken_back", "volume_overlay_refused", "call_overlay_refused", "heat_seen", "heat_cfg_seat", "heat_cfg_wheel", "dash_display_off", "dash_display_off_boot", "hvac", "manual_dir", "manual_fan", "manual_recirc", "cap_current", "cap_current_drop",
        "cap_samples", "soh_drop", "soh_km", "soh_kwh", "last_soc", "ref_km", "ref_low", "ref_soc", "power_cons_source", "power_scale_kw",
        // The shortcuts menu itself (MG's fog button), its aids memory
        "shortcuts_menu", "shortcut_fcw", "shortcut_lane_mode", "towing_tile",
        // The system: updates, ADB, maintenance mode, Settings' tab, the option of the drive mode per profile
        "update_auto", "update_beta", "update_skipped", "upd_checked_at", "upd_new_app", "upd_new_rd", "upd_new_aa", "upd_new_play", "radio_dash_pending", "radio_dash_version",
        "adb_at_start", "usb_phone_kick", "saic_log_off", "log_full", "climate_at_start", "climate_restore", "valet_mode", "valet_auto", "settings_tab", "settings_tabs_v2", "settings_tabs_v3", "settings_tabs_v4", "settings_tabs_v5", "settings_tabs_v6", "app_language", "diag_mode", "radar_prepared_at", "defaults_v1", "fell_back", "stock_home", "alive_at",
        "warmup_boot", "conn_migrated", "connection_icons", "connection_off", "last_night", "profiles_drive", "mock_offline",
        // The settings backup's two options (#129)
        "backup_history", "backup_token",
        // The data
        "energy_log", "source_history", "stop_frozen", "trip_rd_end", "trip_rd_km", "trip_rd_km1", "trip_rd_t", "radar_isa_fallback",
        "radar_isa_log", "radar_isa_write", "radar_refresh_hours", "radar_wifi_only", "radar_src_osm", "radar_src_fr", "sun_lat", "sun_lon", "city_lang", "city_lat",
        "city_lon", "city_name", "weather_code",
        // The climate: keep climate on, its cycles, the SAIC climate hidden
        "climhold_enabled", "climhold_fan", "climhold_gap_min", "climhold_lock_sec", "climhold_max_min", "climhold_run_min", "climhold_runs",
        "climhold_scheduled", "climhold_screen_off", "climhold_start_min", "climhold_temp", "ac_cycle_active", "ac_cycle_off", "ac_cycle_on", "ac_cycle_resume",
        "hide_saic_climate",
        // Where the inside temperature is read
        "cabin_temp_source", "cabin_ha_entity", "cabin_ha_name", "cabin_ble_mac", "cabin_ble_name", "cabin_ismart",
        // The joystick's long presses on the climate (one choice for the car)
        "wheel_climate_long",
        // The volume bar in MG4Dash's style (one choice for the car)
        "volume_bar",
        // The global floating call banner replacing SAIC's (one choice for the car)
        "call_banner_overlay",
        "hvac_drawer_refused",
        // ABRP live telemetry (shared by the car)
        "abrp_enabled", "abrp_token", "abrp_api_key",
        // The state of the moment
        "last_playing", "last_playing_at", "playing_before", "tutorial_pending", "tutorial_shortcuts_seen", app.mg4dash.ui.HomeChooser.PENDING,
    )

    /** Shared, by family: the energy monitor, the consumption curve, the car's windows, the trips list, the tutorial's steps seen. */
    val SHARED_PREFIXES = listOf("em_", "cc_", "chg_", "win_", "trip_", "trips_", "tutorial_", "profile_",
        // Each profile's own drive choice (24/11), kept in the profiles' file with the profile
        "drive_on_", "wheel_shortcut_")

    /** [key] follows the profile; anything else in the settings stays shared. */
    fun isPersonal(key: String): Boolean = key in PERSONAL || PERSONAL_PREFIXES.any { key.startsWith(it) }

    /** A key of the start sound's file that follows the profile: its settings, not the car volume it is restoring after a cut. */
    fun isSoundSetting(key: String): Boolean = !key.startsWith("volume_restore_")

    /** What a profile started from the default settings gets: the first install's defaults (LauncherApp, defaults_v1). */
    internal fun firstInstall(): JSONObject = JSONObject()
        .put("fullscreen", JSONArray().put("b").put(true)).put("vertical_dock", JSONArray().put("b").put(true))
        .put("wide_bar", JSONArray().put("b").put(true)).put("settings_advanced", JSONArray().put("b").put(false))
        .put("radar_on", JSONArray().put("b").put(false))

    /** [key] is known: personal or shared. */
    fun classified(key: String): Boolean = isPersonal(key) || key in SHARED || SHARED_PREFIXES.any { key.startsWith(it) }

    // ── The list and the current profile ──

    private fun store(c: Context): SharedPreferences = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun settings(c: Context): SharedPreferences = c.applicationContext.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
    private fun sound(c: Context): SharedPreferences = c.applicationContext.getSharedPreferences(SOUND, Context.MODE_PRIVATE)

    /** The profiles, in their order; at the first call the current settings become the profile "Principal". */
    fun list(c: Context): List<Profile> {
        val raw = store(c).getString("list", null)
        if (raw == null) {
            val main = Profile("p1", c.getString(app.mg4dash.R.string.pf_main))
            write(c, listOf(main)); store(c).edit().putString("current", main.id).commit()
            return listOf(main)
        }
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { index ->
                val o = a.getJSONObject(index)
                val phone = o.optString("phone").takeIf { it.isNotBlank() && !o.isNull("phone") }
                // Before the switch existed, every associated phone activated its profile.
                Profile(o.getString("id"), o.getString("name"), phone, phone != null && o.optBoolean("phoneEnabled", true))
            }
        } catch (e: Exception) { null }?.takeIf { it.isNotEmpty() } ?: run {
            // Damaged list: the first profile again, the settings in place kept
            Log.w(TAG, "profiles list unreadable: the Main profile again")
            val main = Profile("p1", c.getString(app.mg4dash.R.string.pf_main)); write(c, listOf(main)); store(c).edit().putString("current", main.id).commit()
            listOf(main)
        }
    }

    private fun write(c: Context, list: List<Profile>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name)
            .put("phone", it.phone ?: "").put("phoneEnabled", it.phoneEnabled)) }
        store(c).edit().putString("list", a.toString()).commit()
    }

    fun dashboardOwner(c: Context): Profile = list(c).firstOrNull { it.id == store(c).getString("dashboard_owner", null) } ?: current(c)

    /**
     * Every profile's saved copy of its settings (own pictures, images-fond), less the copy of the profile shown: its
     * settings are the live ones and its copy is only rewritten at the next switch, unless its settings are pending.
     */
    internal fun savedCopies(c: Context): List<String> {
        val s = store(c)
        val owner = s.getString("dashboard_owner", null) ?: try { dashboardOwner(c).id } catch (_: Exception) { null }
        val live = owner?.takeIf { !s.getBoolean("dashboard_pending_$it", false) }
        return s.all.filterKeys { it.startsWith("data_") && it != "data_$live" }.values.mapNotNull { it as? String }
    }

    fun current(c: Context): Profile = list(c).let { l -> l.firstOrNull { it.id == store(c).getString("current", null) } ?: l.first() }

    /**
     * Changes at each dashboard loaded (a switch with the dashboard, an edit of another one): in the theme's signature,
     * so that the open screens rebuild even with the same theme. A switch without the dashboard leaves it as it is.
     */
    fun generation(c: Context): Int = store(c).getInt("generation", 0)

    /** Why [name] is refused for a profile ([except]: the one being renamed), or null. */
    fun refusal(c: Context, name: String, except: String? = null): Refusal? {
        val n = name.trim()
        return when {
            n.isEmpty() -> Refusal.EMPTY
            n.length > NAME_MAX -> Refusal.TOO_LONG
            list(c).any { it.id != except && it.name.equals(n, ignoreCase = true) } -> Refusal.TAKEN
            else -> null
        }
    }

    /**
     * A new profile named [name]: from the current profile's settings ([fromCurrent]) or from the defaults, with an
     * optional [phone] paired. Not switched to.
     */
    fun create(c: Context, name: String, fromCurrent: Boolean, phone: String? = null): Pair<Profile?, Refusal?> {
        val l = list(c)
        if (l.size >= MAX) return null to Refusal.FULL
        refusal(c, name)?.let { return null to it }
        // Never a deleted profile's id again (its trips and drive memory stay its own)
        val next = maxOf(store(c).getInt("next_id", 2), (l.mapNotNull { it.id.drop(1).toIntOrNull() }.maxOrNull() ?: 0) + 1)
        store(c).edit().putInt("next_id", next + 1).commit()
        val id = "p$next"
        val p = Profile(id, name.trim(), phone?.takeIf { it.isNotBlank() })
        val data = if (fromCurrent) snapshot(settings(c)) else firstInstall()
        val snd = if (fromCurrent) snapshot(sound(c), all = true) else JSONObject()
        store(c).edit().putString("data_$id", data.toString()).putString("sound_$id", snd.toString())
            .putBoolean("drive_on_$id", false).commit()
        write(c, l + p)
        Log.i(TAG, "profile ${p.name} created (${if (fromCurrent) "from ${current(c).name}" else "from the defaults"})")
        return p to null
    }

    fun rename(c: Context, id: String, name: String): Refusal? {
        refusal(c, name, except = id)?.let { return it }
        write(c, list(c).map { if (it.id == id) it.copy(name = name.trim()) else it })
        return null
    }

    fun setPhone(c: Context, id: String, address: String?, enabled: Boolean) {
        val phone = address?.takeIf { it.isNotBlank() }
        write(c, list(c).map { if (it.id == id) it.copy(phone = phone, phoneEnabled = phone != null && enabled) else it })
    }

    // ── The profile applied at the car's start (#169) ──

    /** The start profile's choices besides a profile's id: the last one used (default), or none. */
    const val START_LAST = "last"
    const val START_NONE = "none"
    /** Why a switch is made at the car's start: like the phone's, not a choice by hand. */
    const val START = "start"

    /** The profile applied at the car's start: [START_LAST], [START_NONE] or a profile's id (gone: the last used). */
    fun startChoice(c: Context): String {
        val v = store(c).getString("start_profile", null) ?: return START_LAST
        return if (v == START_LAST || v == START_NONE || list(c).any { it.id == v }) v else START_LAST
    }

    fun setStartChoice(c: Context, v: String) { store(c).edit().putString("start_profile", v).apply() }

    /** The profile after [current] in [ids] (wrapping around), or null when fewer than 2 profiles exist. */
    fun nextId(ids: List<String>, current: String): String? =
        if (ids.size < 2) null else ids[(ids.indexOf(current).coerceAtLeast(0) + 1) % ids.size]

    /** The profile to apply at start for [choice] ([current]: the last used); null: none. */
    internal fun startTarget(choice: String, profiles: List<Profile>, current: String): String? = when (choice) {
        START_NONE -> null
        START_LAST -> current
        else -> profiles.firstOrNull { it.id == choice }?.id ?: current
    }

    /**
     * A new start of the car (not a restart of MG4Dash): the boot counter differs from the one whose start profile was
     * applied. Nothing written here: [markBoot] once the profile is applied or given up, so that MG4Dash restarted
     * while waiting tries again (05/12).
     */
    internal fun newBoot(c: Context, bootCount: Int?): Boolean = bootCount != null && bootCount != store(c).getInt("start_boot", -1)

    internal fun markBoot(c: Context, bootCount: Int) { store(c).edit().putInt("start_boot", bootCount).commit() }

    /** The longest wait for the car link at the start; then what can be applied is (05/12). */
    internal const val START_WAIT_MS = 60_000L
    private const val START_STEP_MS = 250L

    /** The start profile waits for the car link: the paired phone's profile comes after it, never during (05/12). */
    @Volatile var startPending = false
        internal set

    /** A switch underway: the settings shown are still the previous profile's. */
    fun switching(c: Context): Boolean = store(c).contains("switching")

    /** The car link is ready for a profile: connected, its driving mode read (05/12). */
    internal fun linkReady(s: app.mg4dash.car.VehicleState): Boolean = s.connected && s.driveMode != null

    /**
     * At the car's start, before a paired phone is looked at: the chosen profile applied with its categories (driving
     * mode, comfort…; one pedal as ever, strong first) once the car link is ready, or after [START_WAIT_MS] anyway.
     * Applied at once from MG4Dash's start, the car had read nothing yet and the settings were lost (05/12). A
     * paired phone connecting after still switches.
     */
    fun applyAtStart(c: Context, ready: () -> Boolean = { linkReady(app.mg4dash.car.CarBridge.state.value) },
                     handler: android.os.Handler = android.os.Handler(android.os.Looper.getMainLooper())) {
        if (Maintenance.blocks(c, "profile at start")) return
        val boot = try { android.provider.Settings.Global.getInt(c.contentResolver, android.provider.Settings.Global.BOOT_COUNT) } catch (_: Exception) { null }
        if (!newBoot(c, boot)) return
        val choice = startChoice(c)
        val id = startTarget(choice, list(c), current(c).id)
        if (id == null) { markBoot(c, boot!!); Log.i(TAG, "car start (boot $boot): no profile applied (option)"); return }
        val name = list(c).firstOrNull { it.id == id }?.name
        Log.i(TAG, "car start (boot $boot): profile $name ($choice), waiting for the car link")
        startPending = true
        val t0 = android.os.SystemClock.uptimeMillis()
        handler.post(object : Runnable {
            override fun run() {
                val waited = android.os.SystemClock.uptimeMillis() - t0
                val ok = try { ready() } catch (_: Exception) { false }
                if (!ok && waited < START_WAIT_MS) { handler.postDelayed(this, START_STEP_MS); return }
                if (ok) Log.i(TAG, "car start: car link ready in $waited ms, profile $name applied")
                else Log.w(TAG, "car start: car link not ready after $waited ms, profile $name applied anyway")
                try {
                    // Chosen by hand meanwhile (a star, the menu): that choice stays
                    if (manualThisStart) Log.i(TAG, "car start: a profile chosen by hand meanwhile, start profile skipped")
                    else switchTo(c, id, START)
                } finally {
                    markBoot(c, boot!!)
                    startPending = false
                }
                PhoneProfile.afterStart(c, if (manualThisStart) null else id)
            }
        })
    }

    /** [id] deleted: never the last; the current one hands over first (to the next in the list). */
    fun delete(c: Context, id: String, after: () -> Unit = {}): Refusal? {
        val l = list(c)
        if (l.size <= 1) return Refusal.LAST
        if (l.none { it.id == id }) return null
        if (current(c).id == id) switchTo(c, l.first { it.id != id }.id, "deleted")
        if (dashboardOwner(c).id == id) displayDashboard(c, current(c).id)
        write(c, list(c).filter { it.id != id })
        val e = store(c).edit()
        (listOf("data", "sound", "drive", "drive_on", "dashboard_pending") + ProfileCategory.values().flatMap { listOf("apply_" + it.key, "preset_" + it.key) })
            .forEach { e.remove("${it}_$id") }
        e.commit()
        WheelShortcuts.forgetProfile(c, id)
        // Chosen for the car's start: back to the last used
        if (store(c).getString("start_profile", null) == id) setStartChoice(c, START_LAST)
        after()
        return null
    }

    // ── The switch ──

    /** Listeners told after each switch (the screens, the bar, the shortcuts menu, MG4Radio). */
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(Profile) -> Unit>()
    fun onSwitch(l: (Profile) -> Unit) { listeners += l }
    fun offSwitch(l: (Profile) -> Unit) { listeners -= l }

    /** A profile chosen by hand since this start (Settings, the tile): the paired phone no longer switches. */
    @Volatile var manualThisStart = false

    fun enabled(c: Context, id: String, category: ProfileCategory): Boolean =
        if (category == ProfileCategory.DRIVING) DriveMemory.enabled(c, id)
        else store(c).getBoolean("apply_${category.key}_$id", category == ProfileCategory.DASHBOARD)

    fun enable(c: Context, id: String, category: ProfileCategory, on: Boolean) {
        if (category == ProfileCategory.DRIVING) DriveMemory.setEnabled(c, id, on)
        else store(c).edit().putBoolean("apply_${category.key}_$id", on).apply()
    }

    fun values(c: Context, id: String, category: ProfileCategory): Map<PresetField, Int> {
        val s = store(c)
        val raw = s.getString("preset_${category.key}_$id", null)
        if (raw == null && category == ProfileCategory.DRIVING) {
            val old = DriveMemory.Drive.decode(s.getString("drive_$id", null)) ?: return emptyMap()
            return listOfNotNull(old.mode?.let { PresetField.MODE to it },
                (if (old.onePedal == 1) app.mg4dash.car.DriveSettings.REGEN_ONE_PEDAL else old.regen)?.let { PresetField.REGEN to it })
                .filter { (field, value) -> field.accepts(value) }.toMap()
        }
        val obj = try { JSONObject(raw ?: "{}") } catch (_: org.json.JSONException) { return emptyMap() }
        return PresetField.forCategory(category).mapNotNull { f -> obj.optInt(f.name, Int.MIN_VALUE).takeIf(f::accepts)?.let { f to it } }.toMap()
    }

    fun saveValues(c: Context, id: String, category: ProfileCategory, values: Map<PresetField, Int>) {
        if (list(c).none { it.id == id } || category == ProfileCategory.DASHBOARD) return
        val obj = JSONObject()
        values.filter { (f, v) -> f.category == category && f.accepts(v) }.forEach { (f, v) -> obj.put(f.name, v) }
        store(c).edit().putString("preset_${category.key}_$id", obj.toString()).apply()
    }

    private fun saveVisible(c: Context, e: SharedPreferences.Editor) {
        val owner = dashboardOwner(c).id
        if (!store(c).getBoolean("dashboard_pending_$owner", false)) {
            e.putString("data_$owner", snapshot(settings(c)).toString())
                .putString("sound_$owner", snapshot(sound(c), all = true).toString())
        }
    }

    /** Copy a saved preset, including an unapplied dashboard draft. The destination keeps its switches and identity. */
    fun copyCategories(c: Context, source: String, target: String, categories: Set<ProfileCategory>) {
        if (source == target || !list(c).map { it.id }.containsAll(listOf(source, target))) return
        if (ProfileCategory.DASHBOARD in categories) {
            val s = store(c)
            val live = dashboardOwner(c).id == source && !s.getBoolean("dashboard_pending_$source", false)
            val data = if (live) snapshot(settings(c)).toString() else s.getString("data_$source", null) ?: firstInstall().toString()
            val snd = if (live) snapshot(sound(c), all = true).toString() else s.getString("sound_$source", "{}")
            s.edit().putString("data_$target", data).putString("sound_$target", snd)
                .putBoolean("dashboard_pending_$target", dashboardOwner(c).id == target).commit()
        }
        categories.filter { it != ProfileCategory.DASHBOARD }.forEach { saveValues(c, target, it, values(c, source, it)) }
    }

    fun duplicate(c: Context, source: String, name: String): Pair<Profile?, Refusal?> {
        if (list(c).none { it.id == source }) return null to Refusal.EMPTY
        val result = create(c, name, false)
        result.first?.let { new ->
            copyCategories(c, source, new.id, ProfileCategory.values().toSet())
            ProfileCategory.values().forEach { enable(c, new.id, it, enabled(c, source, it)) }
        }
        return result
    }

    /** Open the chosen layout in the existing dashboard editor without applying any vehicle category. */
    fun displayDashboard(c: Context, id: String) {
        if (list(c).none { it.id == id }) return
        // An explicit dashboard edit supersedes a layout still waiting behind a vehicle preset.
        if (store(c).contains("switching")) resume(c)
        if (dashboardOwner(c).id == id && !store(c).getBoolean("dashboard_pending_$id", false)) return
        val e = store(c).edit()
        saveVisible(c, e)
        e.putString("dashboard_editing", id).commit()
        loadDashboard(c, id)
        store(c).edit().remove("dashboard_editing").putInt("generation", generation(c) + 1).commit()
    }

    fun switchTo(c: Context, id: String, why: String, onChanged: () -> Unit = {}): Boolean {
        val from = current(c)
        val to = list(c).firstOrNull { it.id == id } ?: return false
        // Neither the paired phone nor the start's profile is a choice by hand: a phone connecting still switches after
        if (why != "phone" && why != START) { manualThisStart = true; ProfileAtReady.manualAt = android.os.SystemClock.elapsedRealtime() }
        val s = store(c)
        val owner = dashboardOwner(c).id
        val activateDashboard = enabled(c, id, ProfileCategory.DASHBOARD) &&
            (owner != id || s.getBoolean("dashboard_pending_$id", false))
        val changed = from.id != id || activateDashboard || s.contains("switching")
        if (changed) {
            val e = s.edit()
            saveVisible(c, e)
            // The selected driver and the still-visible dashboard can differ while the car responds.
            e.putString("dashboard_owner", owner).putString("current", id)
                .putString("switching", "${from.id}>${to.id}").commit()
        }
        fun showSelection() {
            if (!changed || s.getString("switching", null)?.substringAfter('>') != id) return
            finish(c, id, saveOutgoing = true)
            listeners.forEach { try { it(to) } catch (err: Exception) { Log.w(TAG, "after switch: ${err.message}") } }
            onChanged()
        }
        if (!activateDashboard) showSelection()
        ProfileVehicle.apply(c, id, if (activateDashboard) ::showSelection else null)
        Log.i(TAG, "profile ${from.name} → ${to.name} ($why)")
        return changed
    }

    private fun loadDashboard(c: Context, id: String) {
        val s = store(c)
        put(settings(c), JSONObject(s.getString("data_$id", null) ?: firstInstall().toString()), all = false)
        put(sound(c), JSONObject(s.getString("sound_$id", null) ?: "{}"), all = true)
        s.edit().putString("dashboard_owner", id).remove("dashboard_pending_$id").commit()
    }

    private fun finish(c: Context, to: String, saveOutgoing: Boolean = false) {
        val s = store(c)
        val load = enabled(c, to, ProfileCategory.DASHBOARD) &&
            (dashboardOwner(c).id != to || s.getBoolean("dashboard_pending_$to", false))
        val owner = dashboardOwner(c).id
        if (load) {
            // The old layout could still be edited while the car was waking. During crash recovery
            // the live data may already be partly replaced, so keep the snapshot taken at selection.
            if (saveOutgoing) s.edit().also { saveVisible(c, it) }.commit()
            loadDashboard(c, to)
        }
        val e = s.edit().putString("current", to).remove("switching")
        if (!load) e.putString("dashboard_owner", owner)
        // The screens rebuild only for a dashboard loaded: without it nothing they draw from the settings changed (06/12,
        // the owner: a black flash at each switch); what shows the driver is refreshed in place ([onSwitch])
        if (load) e.putInt("generation", generation(c) + 1)
        e.commit()
    }

    /** Replay only the dashboard transaction after process death. A vehicle command belongs to an explicit activation. */
    fun resume(c: Context): Boolean {
        val s = store(c)
        s.getString("dashboard_editing", null)?.let { id ->
            loadDashboard(c, id)
            s.edit().remove("dashboard_editing").putInt("generation", generation(c) + 1).commit()
            return true
        }
        val mark = s.getString("switching", null) ?: return false
        finish(c, mark.substringAfter('>'))
        return true
    }

    /** [prefs]' personal settings ([all]: every one, for the start sound's file), with their types. */
    internal fun snapshot(prefs: SharedPreferences, all: Boolean = false): JSONObject {
        val o = JSONObject()
        prefs.all.forEach { (k, v) ->
            if (v == null || (if (all) !isSoundSetting(k) else !isPersonal(k))) return@forEach
            val t = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is String -> "s"; is Set<*> -> "S"; else -> return@forEach }
            o.put(k, JSONArray().put(t).put(if (v is Set<*>) JSONArray(v.map { it.toString() }) else v))
        }
        return o
    }

    /** The personal settings of [prefs] ([all]: every one) replaced by [data]. */
    internal fun put(prefs: SharedPreferences, data: JSONObject, all: Boolean) {
        val e = prefs.edit()
        prefs.all.keys.filter { if (all) isSoundSetting(it) else isPersonal(it) }.forEach { e.remove(it) }
        data.keys().forEach { k ->
            if (if (all) !isSoundSetting(k) else !isPersonal(k)) return@forEach
            val a = data.getJSONArray(k)
            when (a.getString(0)) {
                "b" -> e.putBoolean(k, a.getBoolean(1)); "i" -> e.putInt(k, a.getInt(1)); "l" -> e.putLong(k, a.getLong(1))
                "f" -> e.putFloat(k, a.getDouble(1).toFloat()); "s" -> e.putString(k, a.getString(1))
                "S" -> e.putStringSet(k, a.getJSONArray(1).let { s -> (0 until s.length()).map { s.getString(it) }.toSet() })
            }
        }
        e.commit()
    }
}
