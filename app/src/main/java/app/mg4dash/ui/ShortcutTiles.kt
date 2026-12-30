package app.mg4dash.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.system.AidSwitch
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs

/**
 * The shortcuts menu's tiles: what each one shows (name, state read from the car) and does. A touch sends a single
 * command; the state shown is the car's reading, as for the climate buttons. A tile whose command does not exist on
 * this car (its state cannot be read) is not offered.
 */
object ShortcutTiles {
    private const val TAG = "Shortcuts"

    enum class Tile(val id: String, val icon: Int, val label: Int) {
        FOG("fog", R.drawable.ic_sc_fog, R.string.sc_fog),
        POWER("power", R.drawable.ic_sc_power, R.string.sc_power),
        ESP("esp", R.drawable.ic_sc_esp, R.string.sc_esp),
        AIDS("aids", R.drawable.ic_sc_adas, R.string.sc_adas),
        DEFROST("defrost", R.drawable.ic_sc_defrost, R.string.sc_defrost),
        MODE("mode", R.drawable.ic_sc_mode, R.string.sc_mode),
        REGEN("regen", R.drawable.ic_sc_regen, R.string.sc_regen),
        ONE_PEDAL("one_pedal", R.drawable.ic_sc_one_pedal, R.string.sc_one_pedal),
        CLIMATE("climate", R.drawable.ic_sc_clim, R.string.sc_clim),
        BATTERY_HEAT("battery_heat", R.drawable.ic_sc_battery_heat, R.string.sc_battery_heat),
        /** The charge limit (#250), where the car has one ([ChargeLimit.offered]): a touch opens its values. */
        CHARGE_LIMIT("charge_limit", R.drawable.ic_sc_charge_limit, R.string.sc_charge_limit),
        /** Heated seats (#162): their level, a touch steps it down as the car does (off → 3 → 2 → 1 → off). */
        SEAT_HEAT_L("seat_heat_l", R.drawable.ic_seat_heat_0, R.string.pf_seat_left),
        SEAT_HEAT_R("seat_heat_r", R.drawable.ic_seat_heat_0, R.string.pf_seat_right),
        WHEEL_HEAT("wheel_heat", R.drawable.ic_sc_wheel_heat, R.string.sc_wheel_heat),
        DOORS("doors", R.drawable.ic_sc_doors, R.string.sc_doors),
        CHARGE_LOCK("charge_lock", R.drawable.ic_sc_charge_lock, R.string.sc_charge_lock),
        V2L("v2l", R.drawable.ic_sc_v2l, R.string.sc_v2l),
        SCREEN("screen", R.drawable.ic_sc_screen, R.string.sc_screen),
        ADB("adb", R.drawable.ic_sc_adb, R.string.sc_adb),
        /** The profiles (step 11): with two, a touch goes to the other; from three, it opens the list. */
        PROFILE("profile", R.drawable.ic_sc_profile, R.string.sc_profile),
        /** Towing mode (#214): only on a car with parking sensors, as the stock settings app ([app.mg4dash.car.TowingMode]). */
        TOWING("towing", R.drawable.ic_sc_towing, R.string.sc_towing),
        /** MG4Zorst's engine sound (its issue #1): only with MG4Zorst 0.2.10 or later, its state as MG4Zorst gives it. */
        ZORST("zorst", R.drawable.ic_sc_zorst, R.string.sc_zorst),
        /** The head unit's Wi-Fi and Bluetooth (#217): a touch switches, a long press opens their settings page. */
        WIFI("wifi", R.drawable.ic_sc_wifi, R.string.conn_wifi),
        BLUETOOTH("bluetooth", R.drawable.ic_sc_bt, R.string.conn_bt),
        /** The speed camera alerter: a touch switches it, a long press opens its window. */
        RADAR("radar", R.drawable.ic_radar, R.string.du_radars),
        /** #231: ACC and TJA in turn, never off; and the lane keeping modes the car offers in turn. */
        CRUISE("cruise", R.drawable.ic_sc_cruise, R.string.vh_cruise),
        LANE("lane", R.drawable.ic_sc_lane, R.string.vh_lane),
    }

    /** By default only the first row (13/11): the users add the others. */
    val DEFAULT = listOf(Tile.FOG, Tile.POWER, Tile.ESP, Tile.AIDS, Tile.DEFROST, Tile.MODE)

    /**
     * Tiles chosen, in order; unknown ids (older or newer version) are skipped. The towing mode tile follows its
     * own shared choice (#214): in every profile once added, at its place where the profile has one, else at the end.
     */
    fun chosen(prefs: Prefs): List<Tile> = withTowing(order(prefs.shortcutTiles), prefs.towingTile)

    internal fun withTowing(tiles: List<Tile>, towing: Boolean): List<Tile> = when {
        !towing -> tiles - Tile.TOWING
        Tile.TOWING in tiles -> tiles
        else -> tiles + Tile.TOWING
    }

    internal fun order(ids: List<String>?): List<Tile> =
        ids?.mapNotNull { id -> Tile.values().firstOrNull { it.id == id } }?.distinct() ?: DEFAULT

    /** [tile] added at the end, or removed. */
    internal fun toggled(current: List<Tile>, tile: Tile): List<Tile> = if (tile in current) current - tile else current + tile

    fun choose(prefs: Prefs, tiles: List<Tile>) { prefs.towingTile = Tile.TOWING in tiles; prefs.shortcutTiles = tiles.map { it.id } }

    // ── States (read off the main thread) ──

    /** What a tile shows: its state line, inverted (on / unusual state) and whether the car answers for it. */
    data class Shown(val state: String, val inverted: Boolean, val available: Boolean = true, val disabled: Boolean = false, val level: Int? = null,
                     /** Name shown instead of the tile's own (climate: "Heating" or "Cooling"). */
                     val label: String? = null)

    /**
     * Lights on as the car needs them for the rear fog light: SAIC's rule (SystemUI CarLampController.refreshData,
     * message "set the light setting to Auto or Low Beam"): switch on Auto (LIGHT_SWITCH_POS_STS 1) or dipped beam on
     * (DIPD_BEAM_LGHT). null if the car does not say (the tile then stays usable).
     */
    internal fun fogAllowed(switchPos: Int?, dippedBeam: Boolean?): Boolean? = when {
        switchPos == null && dippedBeam == null -> null
        else -> switchPos == 1 || dippedBeam == true
    }
    // Read as the theme reads the lights (CarProps.readAny: every type and area the car may use)
    private fun lightInt(id: Int): Int? = CarProps.readAny(id).trim().toIntOrNull()
    private fun lightBool(id: Int): Boolean? = when (CarProps.readAny(id).trim()) { "true", "1" -> true; "false", "0" -> false; else -> null }
    private const val SIDE_LIGHTS = 557880099        // 0x21409323 VEH_SIDE_LGHT (3 = lights on, the theme's reading)
    /** Lights on exactly as the theme sees them (Themes.rawNight): VEH_SIDE_LGHT not 0. */
    private fun sideLightsOn(): Boolean = CarProps.readAny(SIDE_LIGHTS).let { it.isNotEmpty() && it != "0" && it != "false" }
    private const val LIGHT_SWITCH_POS = 557880119   // 0x21409337 LIGHT_SWITCH_POS_STS
    private const val DIPPED_BEAM = 555782944        // 0x21209320 DIPD_BEAM_LGHT (boolean)
    private const val REAR_FOG = 557880115   // 0x21409333 MASTER_LIGHT_REAR_FOG: read 0 off / 1 on; write 1 = press (stock SystemUI, CarLampController)

    /** Driving aids readable on this car: lane keeping, collision warning, drowsiness warning, auto high beams; true = on. */
    data class Aids(val lane: Boolean?, val fcw: Boolean?, val udw: Boolean?, val autoHighBeam: Boolean? = null) {
        val known get() = listOfNotNull(lane, fcw, udw, autoHighBeam)
    }

    fun aids(s: VehicleState): Aids = Aids(
        lane = s.lasMode?.let { it != 1 },
        fcw = s.fcwState?.let { it == 2 },
        udw = (try { DriveSettings.udwOn() } catch (_: Exception) { null }).let { read ->
            udwHold?.let { (v, until) -> if (read == v || System.currentTimeMillis() >= until) { udwHold = null; read } else v } ?: read
        },
        autoHighBeam = s.autoHighBeam?.let { it == 1 },
    )

    /** Drowsiness warning switched: shown at once until the car reads it (not among the driving settings CarBridge holds). */
    @Volatile private var udwHold: Pair<Boolean, Long>? = null

    fun read(context: Context, tile: Tile): Shown {
        val s = CarBridge.state.value
        fun t(r: Int) = context.getString(r)
        fun onOff(on: Boolean?) = if (on == null) Shown("", false, false) else Shown(t(if (on) R.string.sc_on else R.string.sc_off), on)
        return when (tile) {
            Tile.FOG -> onOff(CarProps.getInt(REAR_FOG)?.let { if (it in 0..1) it == 1 else null }).let { s ->
                // Lights off: greyed, a touch only says to turn them on (the car would refuse it)
                if (s.available && !s.inverted && fogAllowed(lightInt(LIGHT_SWITCH_POS), lightBool(DIPPED_BEAM)) == false &&
                    // Lights seen on by the theme's reading (VEH_SIDE_LGHT 3): never greyed, the car decides. On SWI69
                    // LIGHT_SWITCH_POS_STS and DIPD_BEAM_LGHT always read 0 / false and VEH_SIDE_LGHT is 3 with the
                    // parking lights as with the dipped beam (14/11): a refusal is told after the press instead (act)
                    !sideLightsOn())
                    Shown(t(R.string.sc_lights_off), false, disabled = true) else s
            }
            Tile.POWER -> Shown("", false)
            Tile.ESP -> CarBridge.escActive()?.let { Shown(t(if (it) R.string.sc_active else R.string.sc_inactive), !it) } ?: Shown("", false, false)
            Tile.AIDS -> aidsState(context, aids(s))
            Tile.DEFROST -> onOff(s.defrostRear)
            Tile.MODE -> s.driveMode?.let { Shown(VehicleState.driveModeLabel(it), false, level = it) } ?: Shown("", false, false)
            Tile.REGEN -> s.regenLevel?.let { Shown(VehicleState.regenLabel(it, s.onePedal), false, level = it.takeIf { _ -> s.onePedal != 1 }) } ?: Shown("", false, false)
            // Not fitted on this car (#213): as an unequipped wheel
            Tile.ONE_PEDAL -> if (!app.mg4dash.car.OnePedalConfig.offered()) Shown("", false, false) else onOff(s.onePedal?.let { it == 1 })
            Tile.CLIMATE -> climate(context, s)
            // DRVNG_PTC_HEAT: read 0 = on, 1 = off (found on the car on 2026-10-15)
            Tile.BATTERY_HEAT -> onOff(CarProps.getInt(CarProps.DRVNG_PTC_HEAT)?.let { if (it in 0..1) it == 0 else null })
            Tile.CHARGE_LIMIT -> limit(if (ChargeLimit.offered(context)) ChargeLimit.read()?.let { ChargeLimit.shown(context, it) } else null)
            // Equipped cars only (#162): the home's heating buttons' rule, and the car's reading
            Tile.SEAT_HEAT_L -> if (!CarBridge.seatsShown(context)) Shown("", false, false) else seat(context, s.seatHeatL)
            Tile.SEAT_HEAT_R -> if (!CarBridge.seatsShown(context)) Shown("", false, false) else seat(context, s.seatHeatR)
            Tile.WHEEL_HEAT -> if (!CarBridge.wheelShown(context)) Shown("", false, false) else onOff(s.wheelHeat?.let { it > 0 })
            Tile.DOORS -> CarBridge.doorsLocked()?.let { Shown(t(if (it) R.string.sc_locked else R.string.sc_unlocked), !it) } ?: Shown("", false, false)
            Tile.CHARGE_LOCK -> CarBridge.chargeLockLocked()?.let { Shown(t(if (it) R.string.sc_locked else R.string.sc_unlocked), it) } ?: Shown("", false, false)
            Tile.V2L -> if (!CarBridge.chargeControl) Shown("", false, false) else onOff(VehicleState.isDischarging(s))
            Tile.SCREEN -> Shown("", false)
            Tile.ADB -> onOff(app.mg4dash.system.AdbSwitch.on(context))
            Tile.PROFILE -> Shown(app.mg4dash.system.Profiles.current(context).name, false)
            Tile.TOWING -> if (!app.mg4dash.car.TowingMode.offered()) Shown("", false, false) else onOff(app.mg4dash.car.TowingMode.read()).let { s ->
                // A trailer the car handles itself: the stock switch is locked
                if (s.available && app.mg4dash.car.TowingMode.lockedNow()) Shown(t(R.string.sc_trailer_attached), true, disabled = true) else s
            }
            Tile.ZORST -> zorst(context)
            Tile.WIFI -> onOff(app.mg4dash.system.Radios.on(context, app.mg4dash.system.Radios.Kind.WIFI))
            Tile.BLUETOOTH -> onOff(app.mg4dash.system.Radios.on(context, app.mg4dash.system.Radios.Kind.BLUETOOTH))
            Tile.RADAR -> onOff(Prefs(context).radarOn)
            Tile.CRUISE, Tile.LANE -> aidOf(tile)!!.let { a -> a.read(s)?.let { aidShown(a, it) } ?: Shown("", false, false) }
        }
    }

    private fun aidOf(tile: Tile): AidSwitch.Aid? = when (tile) { Tile.CRUISE -> AidSwitch.Aid.CRUISE; Tile.LANE -> AidSwitch.Aid.LANE; else -> null }

    /** A driving aid's tile (#231): its mode, lit unless off. */
    internal fun aidShown(a: AidSwitch.Aid, v: Int) =
        Shown(a.label(v), v != if (a == AidSwitch.Aid.CRUISE) app.mg4dash.car.CruiseMode.OFF else 1, level = v)

    /**
     * The engine sound's tile: absent without MG4Zorst 0.2.10 or in maintenance mode; lit while MG4Zorst says the sound
     * plays. Never changed before its answer (no hold): a touch shows nothing new until its STATE.
     */
    internal fun zorst(context: Context): Shown {
        if (!app.mg4dash.system.Zorst.offered(context)) return Shown("", false, false)
        val st = app.mg4dash.system.Zorst.status()
        return Shown(ZorstControls.stateText(context, st), st == app.mg4dash.system.Zorst.Status.RUNNING)
    }

    /** A heated seat's tile for its [level] (0 to 3): "Off" or "Level n", on (lit) above 0; unavailable if unread. */
    internal fun seat(context: Context, level: Int?): Shown = when (level) {
        null -> Shown("", false, false)
        0 -> Shown(context.getString(R.string.sc_off), false, level = 0)
        else -> Shown(context.getString(R.string.level_n, level), true, level = level)
    }

    /** The charge limit's tile: the % at which the car stops, also its level; unavailable if [percent] is not known. */
    internal fun limit(percent: Int?): Shown = if (percent == null) Shown("", false, false) else Shown("$percent %", false, level = percent)

    /** The charge limit chosen in the tile's box: sent, and the state to show at once (held until the car gives it back). */
    fun setLimit(context: Context, percent: Int): Shown {
        ChargeLimit.set(context, percent)
        return hold(Tile.CHARGE_LIMIT, limit(percent))
    }

    /** The heated seat's level after a touch: the car's step goes down, off → 3 → 2 → 1 → off. */
    internal fun nextSeatHeat(level: Int): Int = (level + 3) % 4

    /**
     * Tile lit in the theme's accent colour (14/11, mockup A): what it switches is on / active, ESP active
     * included (unlike [Shown.inverted], which marks the unusual state for the icons). Padlocks: locked. Android Auto:
     * connected. Levels (drive mode, regeneration, charge limit) and actions (switch off, screen off) are never lit.
     */
    fun lit(tile: Tile, s: Shown?): Boolean {
        if (s == null || !s.available || s.state.isEmpty() || s.disabled) return false
        return when (tile) {
            Tile.ESP, Tile.DOORS -> !s.inverted
            Tile.AIDS -> s.level != 0
            Tile.MODE, Tile.REGEN, Tile.CHARGE_LIMIT, Tile.POWER, Tile.SCREEN, Tile.PROFILE -> false
            else -> s.inverted
        }
    }

    /**
     * The only word beside the icon (the Simple home's shortcuts, #243): its state for a tile that goes through several
     * (the icon tells which one it is), else its name.
     */
    fun word(context: Context, tile: Tile, s: Shown?): String = when {
        tile in STEPS && s != null && s.available && s.state.isNotEmpty() -> s.state
        // "80 %" alone would not say what it is
        tile == Tile.CHARGE_LIMIT && s?.available == true && s.level != null -> context.getString(R.string.chg_limit_chip, s.level)
        else -> s?.label ?: context.getString(tile.label)
    }
    private val STEPS = setOf(Tile.MODE, Tile.CRUISE, Tile.LANE, Tile.PROFILE)

    /** Icon of [tile] for the state [s]: padlock open when unlocked, gauge needle on the drive mode (eco left, sport right). */
    fun icon(tile: Tile, s: Shown?): Int {
        // State unknown (not read yet, or not given by the car): the tile's usual icon
        if (s == null || !s.available || s.state.isEmpty()) return tile.icon
        val on = s.inverted
        return when (tile) {
            Tile.DOORS -> if (on) R.drawable.ic_sc_doors_open else tile.icon
            Tile.MODE -> when (s.level) { 2 -> R.drawable.ic_sc_mode_eco; 3 -> R.drawable.ic_sc_mode_normal; 4 -> R.drawable.ic_sc_mode_sport; else -> tile.icon }
            Tile.FOG -> if (on) tile.icon else R.drawable.ic_sc_fog_off
            // ESP: inverted when it is off
            Tile.ESP -> if (on) R.drawable.ic_sc_esp_off else tile.icon
            Tile.CLIMATE -> when { !on -> R.drawable.ic_sc_clim_off; s.level == 1 -> R.drawable.ic_sc_clim_heat; s.level == NEUTRAL -> R.drawable.ic_fan; else -> tile.icon }
            Tile.AIDS -> if (s.level == 0) R.drawable.ic_sc_adas_off else tile.icon
            Tile.DEFROST -> if (on) tile.icon else R.drawable.ic_sc_defrost_off
            Tile.WHEEL_HEAT -> if (on) tile.icon else R.drawable.ic_sc_wheel_heat_off
            Tile.SEAT_HEAT_L, Tile.SEAT_HEAT_R -> when (s.level) { 1 -> R.drawable.ic_seat_heat_1; 2 -> R.drawable.ic_seat_heat_2; 3 -> R.drawable.ic_seat_heat_3; else -> R.drawable.ic_seat_heat_0 }
            Tile.BATTERY_HEAT -> if (on) tile.icon else R.drawable.ic_sc_battery_heat_off
            Tile.REGEN -> when (s.level) { 0 -> R.drawable.ic_sc_regen_0; 1 -> R.drawable.ic_sc_regen_1; 2 -> R.drawable.ic_sc_regen_2; 3 -> R.drawable.ic_sc_regen_3; else -> tile.icon }
            Tile.ONE_PEDAL -> if (on) R.drawable.ic_sc_one_pedal_on else tile.icon
            Tile.CHARGE_LOCK -> if (on) tile.icon else R.drawable.ic_sc_charge_lock_open
            Tile.V2L -> if (on) R.drawable.ic_sc_v2l_on else tile.icon
            Tile.ADB -> if (on) R.drawable.ic_sc_adb_on else tile.icon
            // The car alone when off, with its trailer when on
            Tile.TOWING -> if (on) R.drawable.ic_sc_towing_on else tile.icon
            Tile.ZORST -> if (on) tile.icon else R.drawable.ic_sc_zorst_off
            Tile.WIFI -> if (on) tile.icon else R.drawable.ic_sc_wifi_off
            Tile.BLUETOOTH -> if (on) tile.icon else R.drawable.ic_sc_bt_off
            Tile.RADAR -> if (on) tile.icon else R.drawable.ic_radar_off
            // ACC, and off: the two cars and their gap; TJA: the same between the lane lines
            Tile.CRUISE -> if (s.level == app.mg4dash.car.CruiseMode.TJA) R.drawable.ic_sc_tja else tile.icon
            // Warning only: the exclamation mark; assistance, emergency and off: the arrows
            Tile.LANE -> if (s.level == 2) R.drawable.ic_sc_lane_alert else tile.icon
            else -> tile.icon
        }
    }

    // ── Shown at once (as the climate and driving settings): the state touched, held against older readings ──

    /** How long a state touched is kept while the car has not confirmed it. */
    const val HOLD_MS = 4_000L
    private val holds = java.util.concurrent.ConcurrentHashMap<Tile, Pair<Shown, Long>>()

    /**
     * What to show from the car's [read] and the state [hold] (state, until) at [now]; true if still held: the car
     * confirming it ends the hold, a reading still on the old value does not bring the tile back meanwhile, and once
     * the hold is over the car's value is shown whatever it is.
     */
    internal fun held(read: Shown, hold: Pair<Shown, Long>?, now: Long): Pair<Shown, Boolean> = when {
        hold == null -> read to false
        read.state == hold.first.state && read.inverted == hold.first.inverted -> read to false
        now < hold.second -> hold.first to true
        else -> read to false
    }

    /** The state to show for [tile] given the car's [read] now. */
    fun shown(tile: Tile, read: Shown, now: Long = System.currentTimeMillis()): Shown {
        // The climate: its guessed mode gives way as soon as the car says it is on (its own state line and mode)
        if (tile == Tile.CLIMATE) holds[tile]?.let { h -> if (read.available && read.inverted == h.first.inverted && read.state.isNotEmpty()) holds.remove(tile) }
        val (v, keep) = held(read, holds[tile], now)
        if (!keep) holds.remove(tile)
        return v
    }

    @androidx.annotation.VisibleForTesting internal fun forgetHolds() = holds.clear()

    private fun hold(tile: Tile, s: Shown): Shown { holds[tile] = s to System.currentTimeMillis() + HOLD_MS; return s }

    /** [cur] switched: on ↔ off with the tile's own words and inversion; null if the state is not known. */
    internal fun flipped(context: Context, tile: Tile, cur: Shown?): Shown? {
        if (cur == null || !cur.available || cur.state.isEmpty()) return null
        fun t(r: Int) = context.getString(r)
        val inv = cur.inverted
        return when (tile) {
            // inverted = on
            Tile.FOG, Tile.DEFROST, Tile.ONE_PEDAL, Tile.CLIMATE, Tile.BATTERY_HEAT, Tile.WHEEL_HEAT, Tile.V2L, Tile.TOWING, Tile.WIFI, Tile.BLUETOOTH, Tile.RADAR ->
                Shown(t(if (!inv) R.string.sc_on else R.string.sc_off), !inv)
            // inverted = off (unusual)
            Tile.ESP -> Shown(t(if (inv) R.string.sc_active else R.string.sc_inactive), !inv)
            // inverted = unlocked
            Tile.DOORS -> Shown(t(if (inv) R.string.sc_locked else R.string.sc_unlocked), !inv)
            // inverted = locked
            Tile.CHARGE_LOCK -> Shown(t(if (!inv) R.string.sc_locked else R.string.sc_unlocked), !inv)
            Tile.SEAT_HEAT_L, Tile.SEAT_HEAT_R -> seat(context, nextSeatHeat(cur.level ?: 0))
            else -> null
        }
    }

    // ── Actions: a single command each, from the state shown (quick touches follow one another) ──

    /** Drive mode and regeneration chosen by quick touches: only the last one is sent, once the touches stop. */
    private const val SETTLE_MS = 600L
    /** Rear fog light turned on: read again after this long (the car answers in about 0.3 s). */
    internal const val FOG_CHECK_MS = 1_500L
    /** The rear fog light still off after the press: the car refused it (lights not on dipped beam or Auto). */
    internal fun fogRefused(read: Int?): Boolean = read == 0
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var modeTarget: Int? = null
    private var regenTarget: Int? = null
    private val sendMode = Runnable { modeTarget?.let { modeTarget = null; CarBridge.setDriveMode(it) } }
    private val sendRegen = Runnable { regenTarget?.let { regenTarget = null; CarBridge.setRegenLevel(it) } }

    /**
     * Touch on [tile] showing [shown]; returns the state to show at once (held until the car confirms it).
     * The aids (their list), the charge limit (its values) and the switch off (refused while driving) are handled by the menu.
     */
    fun act(activity: Context, tile: Tile, shown: Shown?): Shown? {
        val s = CarBridge.state.value
        Log.i(TAG, "tile ${tile.id} (state ${shown?.state})")
        if (shown?.disabled == true) {
            if (tile == Tile.FOG) Toasts.show(activity, R.string.sc_lights_needed)
            if (tile == Tile.TOWING) Toasts.show(activity, R.string.sc_towing_locked)
            return null
        }
        val next = flipped(activity, tile, shown)?.let { n -> if (tile == Tile.CLIMATE && n.inverted) predicted(activity, s, n) else n }
        when (tile) {
            Tile.FOG -> {
                val turningOn = shown?.inverted != true
                background {
                    CarProps.setInt(REAR_FOG, 1, "rear fog light (press)")
                    if (turningOn) {
                        // With the parking lights only the car ignores the press silently (#38, SWI69: answered in
                        // 0.34 s with the dipped beam), and no readable property tells parking lights from dipped beam
                        Thread.sleep(FOG_CHECK_MS)
                        if (fogRefused(CarProps.getInt(REAR_FOG))) {
                            Log.i(TAG, "rear fog light refused by the car (parking lights only?)")
                            holds.remove(Tile.FOG)
                            main.post { Toasts.show(activity, R.string.sc_lights_needed) }
                        }
                    }
                }
            }
            Tile.ESP -> background { CarBridge.toggleEsc() }
            Tile.TOWING -> { val on = shown?.inverted ?: return null; background { app.mg4dash.car.TowingMode.set(activity, !on) } }
            Tile.DEFROST -> CarBridge.toggleDefrostRear()
            Tile.MODE -> {
                val target = nextDriveMode(modeTarget ?: s.driveMode)
                modeTarget = target; main.removeCallbacks(sendMode); main.postDelayed(sendMode, SETTLE_MS)
                return hold(tile, Shown(VehicleState.driveModeLabel(target), false, level = target))
            }
            Tile.REGEN -> {
                val target = nextRegen(regenTarget ?: s.regenLevel?.takeIf { s.onePedal != 1 })
                regenTarget = target; main.removeCallbacks(sendRegen); main.postDelayed(sendRegen, SETTLE_MS)
                return hold(tile, Shown(VehicleState.regenLabel(target, 0), false, level = target))
            }
            Tile.ONE_PEDAL -> CarBridge.toggleOnePedal()
            Tile.CLIMATE -> CarBridge.togglePower()
            Tile.BATTERY_HEAT -> {
                val on = shown?.inverted == true
                background { CarProps.setInt(CarProps.DRVNG_PTC_HEAT, if (on) 2 else 1, "battery heating ${if (on) "off" else "on"}") }
            }
            Tile.WHEEL_HEAT -> CarBridge.toggleWheelHeat()
            Tile.SEAT_HEAT_L, Tile.SEAT_HEAT_R -> CarBridge.stepSeatHeat(tile == Tile.SEAT_HEAT_L)
            Tile.DOORS -> { val locked = shown?.let { !it.inverted } ?: return null; background { CarBridge.setDoors(!locked) } }
            Tile.CHARGE_LOCK -> { val locked = shown?.inverted ?: return null; CarBridge.setChargeLock(!locked) }
            Tile.V2L -> if (shown?.inverted ?: VehicleState.isDischarging(s)) CarBridge.stopV2L() else CarBridge.startV2L()
            Tile.SCREEN -> activity.startActivity(Intent(activity, ScreenOffActivity::class.java).apply { if (activity !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
            Tile.ADB -> if (shown?.inverted == true) app.mg4dash.system.AdbSwitch.disable(activity, "shortcuts menu")
                else app.mg4dash.system.AdbSwitch.enable(activity, "shortcuts menu")
            Tile.PROFILE -> {
                val list = app.mg4dash.system.Profiles.list(activity)
                val cur = app.mg4dash.system.Profiles.current(activity)
                val next = nextProfile(list.map { it.id }, cur.id)
                if (list.size >= 3 && activity is Activity) main.post {
                    SourceMenu.choose(activity, activity.window.decorView, list.map { it.name }, list.indexOf(cur), centred = true) { i -> app.mg4dash.system.Profiles.switchTo(activity, list[i].id, "tile") }
                } else app.mg4dash.system.Profiles.switchTo(activity, next ?: cur.id, "tile")
                return null
            }
            // Its state stays MG4Zorst's: nothing held, the tile follows its answer
            Tile.ZORST -> { app.mg4dash.system.Zorst.toggle(activity); return null }
            Tile.WIFI, Tile.BLUETOOTH -> {
                val on = shown?.inverted ?: return null
                val kind = radio(tile) ?: return null
                // Android's refusal said, as the fog light's (the tile goes back by itself after the hold)
                background { if (!app.mg4dash.system.Radios.set(activity, kind, !on)) main.post { Toasts.show(activity, R.string.sc_radio_refused) } }
            }
            Tile.RADAR -> app.mg4dash.radar.RadarWarner.set(activity, shown?.inverted != true)
            Tile.CRUISE, Tile.LANE -> {
                val a = aidOf(tile)!!
                val target = a.next(s) ?: return null
                val held = hold(tile, aidShown(a, target))
                AidSwitch.step(activity, a) { holds.remove(tile) }
                return held
            }
            Tile.POWER, Tile.AIDS, Tile.CHARGE_LIMIT -> {}
        }
        return next?.let { hold(tile, it) }
    }

    /** The radio a Wi-Fi or Bluetooth tile switches. */
    fun radio(tile: Tile): app.mg4dash.system.Radios.Kind? = when (tile) {
        Tile.WIFI -> app.mg4dash.system.Radios.Kind.WIFI
        Tile.BLUETOOTH -> app.mg4dash.system.Radios.Kind.BLUETOOTH
        else -> null
    }

    /** The settings page a long press on a Wi-Fi or Bluetooth tile opens. */
    fun settingsAction(tile: Tile): String? = when (tile) {
        Tile.WIFI -> android.provider.Settings.ACTION_WIFI_SETTINGS
        Tile.BLUETOOTH -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
        else -> null
    }

    /** The profile a touch on the Profile tile goes to: the next one (with two, the other one); null with one. */
    internal fun nextProfile(ids: List<String>, current: String): String? =
        app.mg4dash.system.Profiles.nextId(ids, current)

    /** The aids tile after a change in its list, shown at once. */
    fun aidsShown(context: Context, a: Aids): Shown = aidsState(context, a).let { if (it.available) hold(Tile.AIDS, it) else it }

    private fun aidsState(context: Context, a: Aids): Shown {
        val k = a.known
        fun t(r: Int) = context.getString(r)
        return when {
            k.isEmpty() -> Shown("", false, false)
            k.all { it } -> Shown(t(R.string.sc_aids_on), false, level = 2)
            k.none { it } -> Shown(t(R.string.sc_aids_off), true, level = 0)
            else -> Shown(t(R.string.sc_aids_some), true, level = 1)
        }
    }

    /** Last climate mode shown (true = cooling), kept within [CLIM_HYSTERESIS] so it does not flicker. */
    @Volatile private var lastCooling: Boolean? = null
    private const val CLIM_HYSTERESIS = 0.5f

    /**
     * Climate (mockup B): off = fan crossed out; on = snowflake ("Cooling") with the A/C on and a set point below
     * the outside temperature, otherwise heat waves ("Heating"); with no valid outside temperature, snowflake with the
     * A/C on. The state line: set point and outside temperature.
     */
    internal fun climate(context: Context, s: VehicleState, now: Long = android.os.SystemClock.elapsedRealtime(),
                         watts: Float? = app.mg4dash.energy.EnergyMonitor.climateW.takeIf { it > 0f }): Shown {
        val on = s.hvacOn ?: return Shown("", false, false)
        fun t(r: Int) = context.getString(r)
        val drawing = app.mg4dash.climate.ClimateDraw.shared.update(now, on, watts)
        if (!on) return Shown(t(R.string.sc_off), false, level = 0)
        val out = s.outsideTemp?.takeIf { it > -60f && it < 70f }
        val set = s.driverTemp
        val state = if (set != null) context.getString(R.string.sc_clim_state, temp(set), out?.let { temp(it) } ?: "?") else ""
        // Only the blower measured (#34): neither heating nor cooling
        // The set point as shown (with the calibration) against the outside (04/12)
        val shown = app.mg4dash.climate.AirTone.setPoint(set)
        val mode = if (drawing == false) null else modeFor(s.acOn == true, shown, out, lastCooling)
        // The air's tone (#34): set point close to outside, or nothing to cool: "Ventilation", as the blower alone
        lastTone = app.mg4dash.climate.AirTone.of(shown, out, s.acOn, lastTone)
        if (mode == null || lastTone == app.mg4dash.climate.AirTone.NEUTRAL) return Shown(state, true, level = NEUTRAL, label = t(R.string.sc_ventilation))
        lastCooling = mode == 2
        // The card's option (04/12): the colour neutral, the word as it is
        val level = if (app.mg4dash.system.Prefs(context).airNeutral) NEUTRAL else mode
        return Shown(state, true, level = level, label = t(if (mode == 2) R.string.sc_cooling else R.string.sc_heating))
    }

    /** Climate on, neither heating nor cooling (the blower, or no rule applies): the fan. */
    const val NEUTRAL = 3
    /** The air's tone last shown, kept for its margin (#34). */
    private var lastTone: app.mg4dash.climate.AirTone? = null

    /**
     * The mode by the rule (#34): with the A/C on, cooling when the set point is under the outside temperature (as
     * before); with the A/C off never cooling, heating only with the set point more than [HEAT_MARGIN] above outside,
     * otherwise neither. 1 heating, 2 cooling, null neither.
     */
    internal fun modeFor(ac: Boolean, set: Float?, out: Float?, last: Boolean?): Int? = when {
        !ac -> if (set != null && out != null && set > out + HEAT_MARGIN) 1 else null
        else -> if (coolingFor(true, set, out, last)) 2 else 1
    }
    private const val HEAT_MARGIN = 1f

    /**
     * The climate switched on, shown at once (17/11: the icon changed only seconds later): the car has no heating
     * or cooling reading, the mode is the set point against the outside temperature, so it is known from the last
     * readings before the car confirms the switch-on. Before, the tile showed a plain "On" held [HOLD_MS] until the
     * car's state line came.
     */
    private fun predicted(context: Context, s: VehicleState, on: Shown): Shown =
        climate(context, s.copy(hvacOn = true)).takeIf { it.available && it.inverted } ?: on

    /**
     * The climate's mode as the shortcut tile shows it (#122), for the climate card and page: its icon and its word
     * ("Heating", "Cooling"), with the guess made at the switch-on until the car tells its own; null when off or unknown.
     */
    fun climateMode(context: Context, s: VehicleState, always: Boolean = false): Pair<Int, String>? {
        if (!always && !app.mg4dash.system.Prefs(context).climateIndicator) return null
        val v = shown(Tile.CLIMATE, climate(context, s))
        if (!v.available || !v.inverted || (v.level != 1 && v.level != 2 && v.level != NEUTRAL)) return null
        val icon = icon(Tile.CLIMATE, v)
        return icon to (v.label ?: context.getString(Tile.CLIMATE.label))
    }

    /** [mode] as text: its icon at the text's size then its word, in [color]. */
    fun modeText(context: Context, mode: Pair<Int, String>, color: Int, sizePx: Int): CharSequence {
        val d = androidx.core.content.ContextCompat.getDrawable(context, mode.first)?.mutate() ?: return mode.second
        d.setTint(color); d.setBounds(0, 0, sizePx, sizePx)
        return android.text.SpannableString("  " + mode.second).apply {
            setSpan(android.text.style.ImageSpan(d, android.text.style.DynamicDrawableSpan.ALIGN_BOTTOM), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    internal fun coolingFor(ac: Boolean, set: Float?, out: Float?, last: Boolean?): Boolean = when {
        out == null || set == null -> ac
        !ac -> false
        last != null && Math.abs(set - out) < CLIM_HYSTERESIS -> last
        else -> set < out
    }

    private fun temp(v: Float): String =
        if (v % 1f == 0f) "${v.toInt()} °C" else String.format(java.util.Locale.getDefault(), "%.1f °C", v)

    /** Drive mode touched: eco → normal → sport → eco (snow and custom go to normal). */
    internal fun nextDriveMode(cur: Int?): Int = when (cur) { 2 -> 3; 3 -> 4; 4 -> 2; else -> 3 }

    /** Regeneration touched: 0 → 1 → 2 → 3 → 0 (one pedal or unknown → 1). */
    internal fun nextRegen(cur: Int?): Int = when (cur) { 0 -> 1; 1 -> 2; 2 -> 3; 3 -> 0; else -> 1 }

    /** Driving aid switched from the list; the mode turned off is kept to be put back. */
    fun setLane(context: Context, on: Boolean) {
        val p = Prefs(context)
        if (!on) CarBridge.state.value.lasMode?.takeIf { it != 1 }?.let { p.shortcutLaneMode = it }
        AidSwitch.set(context, AidSwitch.Aid.LANE, if (on) app.mg4dash.car.LaneModes.equivalent(p.shortcutLaneMode) else 1, say = false)
    }

    fun setFcw(context: Context, on: Boolean) {
        val p = Prefs(context)
        if (on) CarBridge.setFcw(p.shortcutFcw)
        else { CarBridge.state.value.fcwBrakeMode?.takeIf { it in 1..2 }?.let { p.shortcutFcw = it }; CarBridge.setFcw(0) }
    }

    fun setUdw(on: Boolean) { udwHold = on to System.currentTimeMillis() + HOLD_MS; background { DriveSettings.setUdw(on) } }

    fun setAutoHighBeam(on: Boolean) { CarBridge.setAutoHighBeam(on) }

    private fun background(block: () -> Unit) = Thread {
        try { block() } catch (e: Exception) { Log.w(TAG, "command: ${e.message}") }
    }.start()
}
