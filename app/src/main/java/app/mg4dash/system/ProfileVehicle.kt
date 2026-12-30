package app.mg4dash.system

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.mg4dash.car.CarProps
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CruiseMode
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.VehicleState
import app.mg4dash.ui.Toasts
import kotlin.math.roundToInt

enum class ProfileCategory(val key: String, val title: Int) {
    DASHBOARD("dashboard", R.string.pf_dashboard), DRIVING("driving", R.string.pf_driving),
    AIDS("aids", R.string.sc_adas), COMFORT("comfort", R.string.pf_comfort)
}

/** Values are independent of translated labels and picker positions. Temperatures use half degrees. */
enum class PresetField(val category: ProfileCategory, val title: Int, val assist: DriveSettings.Assist?, private vararg val choices: Int) {
    MODE(ProfileCategory.DRIVING, R.string.dv_mode, *DriveSettings.DRIVE_MODES),
    ECONOMY(ProfileCategory.DRIVING, R.string.vh_endurance, 0, 1),
    REGEN(ProfileCategory.DRIVING, R.string.dv_regen, 0, 1, 2, 3, 6),
    STEERING(ProfileCategory.DRIVING, R.string.vh_steering, 0, 1, 2),
    PEDAL(ProfileCategory.DRIVING, R.string.vh_brake, 0, 1, 2),
    CRUISE(ProfileCategory.AIDS, R.string.vh_cruise, *CruiseMode.CHOICES),
    LANE(ProfileCategory.AIDS, R.string.vh_lane, *DriveSettings.LANE_MODES),
    LANE_SENSITIVITY(DriveSettings.Assist.LANE_SENSITIVITY, R.string.pf_lane_sensitivity),
    LANE_SOUND(DriveSettings.Assist.LANE_SOUND, R.string.pf_lane_sound),
    LANE_VIBRATION(DriveSettings.Assist.LANE_VIBRATION, R.string.pf_lane_vibration),
    FCW(ProfileCategory.AIDS, R.string.vh_aeb, 0, 1, 2),
    FCW_SENSITIVITY(DriveSettings.Assist.FCW_SENSITIVITY, R.string.pf_fcw_sensitivity),
    SIGNS(ProfileCategory.AIDS, R.string.vh_tsr, 0, 1),
    OVERSPEED_SOUND(ProfileCategory.AIDS, R.string.pf_overspeed_sound, 0, 1),
    DROWSINESS(ProfileCategory.AIDS, R.string.vh_udw, 0, 1),
    DROWSINESS_SENSITIVITY(DriveSettings.Assist.DROWSINESS_SENSITIVITY, R.string.pf_drowsiness_sensitivity),
    AUTO_HIGH_BEAM(ProfileCategory.AIDS, R.string.vh_auto_high_beam, 0, 1),
    HVAC(ProfileCategory.COMFORT, R.string.sc_clim, 0, 1),
    AUTO(ProfileCategory.COMFORT, R.string.pf_climate_auto, 0, 1),
    TEMPERATURE(ProfileCategory.COMFORT, R.string.cl_driver_temp),
    AC(ProfileCategory.COMFORT, R.string.pf_ac, 0, 1),
    FAN(ProfileCategory.COMFORT, R.string.cl_fan, *(VehicleState.FAN_MIN..VehicleState.FAN_MAX).toList().toIntArray()),
    AIRFLOW(ProfileCategory.COMFORT, R.string.cl_airflow, 0, 1, 2, 3, 4, 5, 6),
    RECIRC(ProfileCategory.COMFORT, R.string.cl_recirc, 0, 1, 2),
    AUTO_VOLUME(ProfileCategory.COMFORT, R.string.pf_auto_volume, 0, 1, 2),
    CLIMATE_ECO(ProfileCategory.COMFORT, R.string.cl_eco, 0, 1),
    FRONT_DEFROST(ProfileCategory.COMFORT, R.string.cl_def_front, 0, 1),
    REAR_DEFROST(ProfileCategory.COMFORT, R.string.cl_def_rear, 0, 1),
    SEAT_LEFT(ProfileCategory.COMFORT, R.string.pf_seat_left, 0, 1, 2, 3),
    SEAT_RIGHT(ProfileCategory.COMFORT, R.string.pf_seat_right, 0, 1, 2, 3),
    WHEEL(ProfileCategory.COMFORT, R.string.sc_wheel_heat, 0, 1);

    constructor(category: ProfileCategory, title: Int, vararg choices: Int) : this(category, title, null, *choices)
    constructor(option: DriveSettings.Assist, title: Int) : this(ProfileCategory.AIDS, title, option, *option.levels.toList().toIntArray())

    fun supported() = app.mg4dash.BuildConfig.MOCK || when {
        // As MG4Control: the overspeed beep only where it has its own switch (SWI132, SWI133)
        this == OVERSPEED_SOUND -> DriveSettings.overSpeedSoundOffered(Firmware.gen)
        else -> assist == null || assist.supported(Firmware.gen)
    }

    // A lane warning the car reports as unknown (#209) is offered: the profile writes it as the stock settings app does
    fun availableIn(s: VehicleState) = supported() && (this != CRUISE || s.cruiseMode != null) && (this != AUTO_HIGH_BEAM || s.autoHighBeam != null) && (assist?.isLaneWarning != true || assist in s.assist || assist in s.assistUnknown)

    fun options(): List<Int> = if (this == TEMPERATURE) (0 until CarBridge.tempSlots).map {
        (CarBridge.tempForSlot(it, CarBridge.tempSlots) * 2).roundToInt()
    }.distinct() else if (this == LANE) app.mg4dash.car.LaneModes.current().toList()
    // One-pedal driving only on a car that offers it (#213)
    else if (this == REGEN && !app.mg4dash.car.OnePedalConfig.offered()) choices.filter { it != DriveSettings.REGEN_ONE_PEDAL }
    else choices.toList()

    // Keep set points across an offline boot or a restore onto a car with different HVAC limits.
    fun accepts(v: Int) = if (this == TEMPERATURE) v in 20..80 else v in choices || (this == REGEN && v == 5)
    fun optionsFor(s: VehicleState) = if (this == REGEN && s.regenLevel == 5) options() + 5 else options()

    fun label(c: Context, v: Int): String = when (this) {
        MODE -> VehicleState.driveModeLabel(v)
        REGEN -> if (v == 5) c.getString(R.string.st_off) else VehicleState.regenLabel(v, null)
        STEERING, PEDAL -> c.getString(listOf(R.string.cf_comfort, R.string.dm_normal, R.string.dm_sport)[v])
        CRUISE -> CruiseMode.label(v)
        LANE -> VehicleState.lasLabel(v)
        FCW -> c.getString(listOf(R.string.st_off, R.string.alert, R.string.aeb_alert_brake)[v])
        LANE_SENSITIVITY, FCW_SENSITIVITY, DROWSINESS_SENSITIVITY ->
            c.getString(listOf(R.string.rg_low, R.string.st_style_standard, R.string.pf_sensitivity_high)[v - 1])
        TEMPERATURE -> VehicleState.tempLabel(v / 2f)
        AIRFLOW -> listOf(R.string.cl_face, R.string.cl_feet, R.string.cl_windshield)
            .filterIndexed { i, _ -> VehicleState.flowParts(v)?.get(i) == true }.joinToString(" + ") { c.getString(it) }
        RECIRC -> VehicleState.recircLabel(v)
        AUTO_VOLUME -> c.getString(listOf(R.string.cl_level_high, R.string.cl_level_medium, R.string.cl_level_low)[v])
        FAN -> v.toString()
        SEAT_LEFT, SEAT_RIGHT -> if (v == 0) c.getString(R.string.st_off) else v.toString()
        else -> c.getString(if (v == 1) R.string.st_on else R.string.st_off)
    }

    fun read(s: VehicleState): Int? {
        fun Boolean?.number() = this?.let { if (it) 1 else 0 }
        return when (this) {
            MODE -> s.driveMode
            REGEN -> if (s.onePedal == 1) DriveSettings.REGEN_ONE_PEDAL else s.regenLevel
            ECONOMY -> s.enduranceMode?.takeIf { DriveSettings.enduranceSettable }
            STEERING -> DriveSettings.customIndex(DriveSettings.Custom.STEERING, s.steeringMode)
            PEDAL -> DriveSettings.customIndex(DriveSettings.Custom.PEDAL, s.brakePedalMode)
            // With SWI133's limiter on, neither ACC nor ICA is: a profile set to off leaves the limiter alone
            CRUISE -> s.cruiseMode?.let { if (it == CruiseMode.LIMITER) CruiseMode.OFF else it }
            LANE -> s.lasMode
            FCW -> when (s.fcwState) { 1 -> 0; 2 -> s.fcwBrakeMode?.takeIf { it in 1..2 }; else -> null }
            SIGNS -> s.tsr
            OVERSPEED_SOUND -> s.overSpeedSound
            DROWSINESS -> s.udw
            AUTO_HIGH_BEAM -> s.autoHighBeam
            LANE_SENSITIVITY, FCW_SENSITIVITY, DROWSINESS_SENSITIVITY, LANE_SOUND, LANE_VIBRATION -> s.assist[assist]
            HVAC -> s.hvacOn.number()
            AUTO -> s.autoOn.number()
            AC -> s.acOn.number()
            TEMPERATURE -> s.driverTemp?.takeIf { it.isFinite() }?.let { (it * 2).roundToInt() }
            AIRFLOW -> s.fanDirection
            RECIRC -> s.recirc
            AUTO_VOLUME -> s.autoAirVolume
            CLIMATE_ECO -> s.ecoOn.number()?.takeIf { Firmware.family == Firmware.Family.A9 || app.mg4dash.BuildConfig.MOCK }
            FRONT_DEFROST -> s.defrostFront.number()
            REAR_DEFROST -> s.defrostRear.number()
            FAN -> s.fanSpeed
            SEAT_LEFT -> s.seatHeatL
            SEAT_RIGHT -> s.seatHeatR
            WHEEL -> s.wheelHeat
        }?.takeIf(::accepts)
    }

    internal fun observation(): CarBridge.Reading? {
        if (app.mg4dash.BuildConfig.MOCK) return CarBridge.Reading(CarBridge.state.value)
        return when {
            category != ProfileCategory.COMFORT -> CarBridge.observedDriving
            this == SEAT_LEFT || this == SEAT_RIGHT || this == WHEEL -> CarBridge.observedHeating
            else -> CarBridge.observedClimate
        }
    }

    fun permitted(c: Context, s: VehicleState, v: Int): Boolean = when (this) {
        LANE_SENSITIVITY, LANE_SOUND, LANE_VIBRATION -> s.lasMode in 2..5
        FCW_SENSITIVITY -> s.fcwState == 2
        DROWSINESS_SENSITIVITY -> s.udw == 1
        // The stock page only offers the beep with the sign warning on
        OVERSPEED_SOUND -> s.tsr == 1
        STEERING, PEDAL -> s.driveMode == 7
        ECONOMY -> DriveSettings.enduranceSettable
        AUTO, AC, RECIRC, CLIMATE_ECO, FRONT_DEFROST -> s.hvacOn == true
        TEMPERATURE -> s.hvacOn == true && v in options()
        FAN, AIRFLOW -> s.hvacOn == true && s.autoOn == false
        SEAT_LEFT, SEAT_RIGHT -> CarBridge.seatsShown(c)
        WHEEL -> CarBridge.wheelShown(c)
        else -> true
    }

    fun dependencies(): List<PresetField> = when (this) {
        LANE_SENSITIVITY, LANE_SOUND, LANE_VIBRATION -> listOf(LANE)
        FCW_SENSITIVITY -> listOf(FCW)
        DROWSINESS_SENSITIVITY -> listOf(DROWSINESS)
        // Switching the signs on puts the beep back on (MG4Control): the beep is written after them
        OVERSPEED_SOUND -> listOf(SIGNS)
        REGEN, STEERING, PEDAL -> listOf(MODE)
        FAN, AIRFLOW, RECIRC, AC -> listOf(HVAC, AUTO)
        AUTO, TEMPERATURE, CLIMATE_ECO, FRONT_DEFROST -> listOf(HVAC)
        REAR_DEFROST -> listOf(FRONT_DEFROST)
        else -> emptyList()
    }

    fun send(v: Int) {
        when (this) {
            MODE -> CarBridge.setDriveMode(v)
            ECONOMY -> CarBridge.setEndurance(v == 1)
            REGEN -> if (v == DriveSettings.REGEN_ONE_PEDAL) CarBridge.setOnePedal() else CarBridge.setRegenLevel(v)
            STEERING -> CarBridge.setSteering(v)
            PEDAL -> CarBridge.setBrakePedal(v)
            CRUISE -> CarBridge.setCruiseMode(v)
            LANE -> CarBridge.setLaneMode(v)
            FCW -> CarBridge.setFcw(v)
            SIGNS -> CarBridge.setTsr(v == 1)
            OVERSPEED_SOUND -> CarBridge.setOverSpeedSound(v == 1)
            DROWSINESS -> CarBridge.setUdw(v == 1)
            AUTO_HIGH_BEAM -> CarBridge.setAutoHighBeam(v == 1)
            LANE_SENSITIVITY, FCW_SENSITIVITY, DROWSINESS_SENSITIVITY, LANE_SOUND, LANE_VIBRATION ->
                CarBridge.setAssist(requireNotNull(assist), v)
            HVAC -> CarBridge.setHvac(v == 1)
            AUTO -> CarBridge.toggleAuto()
            TEMPERATURE -> CarBridge.setTempValue(v / 2f)
            AC -> CarBridge.toggleAc()
            AIRFLOW -> CarBridge.setFanDirection(v)
            RECIRC -> CarBridge.setRecirc(v)
            AUTO_VOLUME -> CarBridge.setAutoAirVolume(v)
            CLIMATE_ECO -> CarBridge.toggleEco()
            FRONT_DEFROST -> CarBridge.toggleDefrostFront()
            REAR_DEFROST -> CarBridge.toggleDefrostRear()
            FAN -> CarBridge.setFanLevel(v)
            SEAT_LEFT, SEAT_RIGHT -> CarBridge.stepSeatHeat(this == SEAT_LEFT)
            WHEEL -> CarBridge.toggleWheelHeat()
        }
    }

    companion object {
        fun forCategory(category: ProfileCategory) = values().filter { it.category == category }
    }
}

/** One cancellable application. Wait for telemetry at wake-up; wait for dependent writes to settle.
 * A refused toggle is never retried. A heated seat can take up to three distinct downward steps. */
object ProfileVehicle {
    private val main = Handler(Looper.getMainLooper())
    private val order = listOf(ProfileCategory.AIDS, ProfileCategory.DRIVING, ProfileCategory.COMFORT)
    private var pending: Runnable? = null
    private var commands: kotlinx.coroutines.CompletableJob? = null
    @Volatile private var activation = 0L
    /** Aids the driver switched (a star, the menu, a page) since the activation given: the profile no longer sends its own. */
    private val driverChose = java.util.concurrent.ConcurrentHashMap<PresetField, Long>()
    internal fun chosenByDriver(f: PresetField) { driverChose[f] = activation }
    internal fun isDriversChoice(f: PresetField): Boolean = driverChose[f] == activation
    /** Tests: sees every write in order; false keeps it from the car (a refusal). */
    @androidx.annotation.VisibleForTesting internal var sendHook: ((PresetField, Int) -> Boolean)? = null
    /** READY now (tests replace it). */
    @androidx.annotation.VisibleForTesting internal var readyNow: () -> Boolean? = { app.mg4dash.car.ReadyState.ready() }
    /**
     * The car left READY while a profile was being applied: what it did not take is not its refusal (it puts its own
     * values back out of READY and takes the aids only in READY), so it is not reported and the profile is sent again
     * at the next READY, even after a short stop ([ProfileAtReady]).
     */
    @Volatile var resendAtReady: String? = null

    fun cancel() {
        ++activation
        pending?.let(main::removeCallbacks)
        pending = null
        commands?.cancel()
        commands = null
    }

    /** Between two writes; longer after a write the next ones depend on (drive mode, climate on, an aid on). */
    private const val GAP_MS = 250L
    private const val GAP_AFTER_DEPENDENCY_MS = 900L
    /** Before the check pass, and again before the last read after the retry. */
    private const val SETTLE_MS = 3_000L
    /** How long a write waits for a value it must know first (a toggle at wake-up). */
    private const val WAIT_KNOWN_MS = 10_000L

    /** Settings that switch something on and off: sent only when the current value is known, never twice blindly. */
    private val toggles = setOf(PresetField.HVAC, PresetField.AUTO, PresetField.AC, PresetField.CLIMATE_ECO, PresetField.FRONT_DEFROST,
        PresetField.REAR_DEFROST, PresetField.WHEEL, PresetField.SEAT_LEFT, PresetField.SEAT_RIGHT)

    /**
     * Whether [f] applies once the profile is in place: judged on the profile's own values where it sets them, else on
     * the car's. Steering and brake pedal only in Custom mode, climate settings only with the climate on, and so on.
     * A setting that does not apply is skipped quietly, never reported as failed (28/11: Sport listed them).
     */
    internal fun appliesWith(c: Context?, f: PresetField, targets: Map<PresetField, Int>, s: VehicleState): Boolean {
        fun exp(x: PresetField) = targets[x] ?: x.read(s)
        val v = targets[f]
        return when (f) {
            PresetField.LANE_SENSITIVITY, PresetField.LANE_SOUND, PresetField.LANE_VIBRATION -> exp(PresetField.LANE) in 2..5
            PresetField.FCW_SENSITIVITY -> exp(PresetField.FCW) in 1..2
            PresetField.DROWSINESS_SENSITIVITY -> exp(PresetField.DROWSINESS) == 1
            PresetField.OVERSPEED_SOUND -> exp(PresetField.SIGNS) == 1
            PresetField.STEERING, PresetField.PEDAL -> exp(PresetField.MODE) == 7
            PresetField.ECONOMY -> app.mg4dash.car.DriveSettings.enduranceSettable
            PresetField.AUTO, PresetField.AC, PresetField.RECIRC, PresetField.CLIMATE_ECO, PresetField.FRONT_DEFROST,
            PresetField.AUTO_VOLUME -> exp(PresetField.HVAC) == 1
            PresetField.TEMPERATURE -> exp(PresetField.HVAC) == 1 && (v == null || v in f.options())
            PresetField.FAN, PresetField.AIRFLOW -> exp(PresetField.HVAC) == 1 && exp(PresetField.AUTO) == 0
            PresetField.SEAT_LEFT, PresetField.SEAT_RIGHT -> c == null || CarBridge.seatsShown(c)
            PresetField.WHEEL -> c == null || CarBridge.wheelShown(c)
            else -> true
        }
    }

    /** For the aids, the setting [appliesWith] judges [f] on: unknown on both the profile and the car, [f] waits. */
    internal fun gates(f: PresetField): List<PresetField> = when (f) {
        PresetField.LANE_SENSITIVITY, PresetField.LANE_SOUND, PresetField.LANE_VIBRATION -> listOf(PresetField.LANE)
        PresetField.FCW_SENSITIVITY -> listOf(PresetField.FCW)
        PresetField.DROWSINESS_SENSITIVITY -> listOf(PresetField.DROWSINESS)
        PresetField.OVERSPEED_SOUND -> listOf(PresetField.SIGNS)
        // Driving and comfort keep their rules (a climate setting with the climate state unknown is skipped)
        else -> emptyList()
    }

    /** #209: a setting judged on a value nobody knows yet waits for it; unknown never means "does not apply". */
    internal fun gateUnknown(f: PresetField, targets: Map<PresetField, Int>, s: VehicleState) =
        gates(f).any { (targets[it] ?: it.read(s)) == null }

    /** How long the aids still unknown when the profile is written are waited for (#209). */
    private const val LATE_MS = 120_000L
    private const val LATE_POLL_MS = 1_000L
    /** #209: a lane warning written on "unknown" is confirmed in about 0.5 s on the SWI69 (11/12); not by then, once more. */
    internal const val CONFIRM_MS = 3_000L
    /** #209: how many times a lane warning the car puts back during the watch is written again. */
    internal const val MAX_REWRITES = 3

    /**
     * #209: the car answers "unknown" (SWI69 100) for this lane warning: it tells it only once something writes it. Not
     * the same as unreadable (no service, -1), which is never written blind.
     */
    internal fun carUnknown(f: PresetField, s: VehicleState) = f.assist?.isLaneWarning == true && f.assist in s.assistUnknown

    /** #209: a lane warning written on "unknown", watched in memory until the end of the watch. */
    private class Blind(var sentAt: Long, val firstAt: Long = sentAt, var resent: Boolean = false, var rewrites: Int = 0)

    /** One-pedal driving depends on the battery's charge (28/11): sent, never checked nor reported. */
    internal fun unchecked(f: PresetField, v: Int?) = f == PresetField.REGEN && v == app.mg4dash.car.DriveSettings.REGEN_ONE_PEDAL

    /** Seat heating goes down one level per press (3 → 2 → 1 → off → 3): presses from [from] to [to]. */
    internal fun seatPresses(from: Int, to: Int) = ((from - to) % 4 + 4) % 4

    // ── Towing mode (#214) ──

    /**
     * The aids towing mode itself writes (stock VehicleSettingService.openOrCloseTowingMode: the cruise control, the lane
     * keeping mode and the collision warning, put back to 1, to 5 or 3 and to 2 when it ends): a profile does not write them while it is on.
     */
    internal val TOWING_CUT = setOf(PresetField.CRUISE, PresetField.LANE, PresetField.FCW)

    /**
     * Held with them: their settings, judged on them ([appliesWith]: lane sensitivity, sound and vibration with a lane
     * mode on, FCW sensitivity with the warning on), sent right after them. Every other aid applies as usual.
     */
    internal val TOWING_HELD = listOf(PresetField.CRUISE, PresetField.LANE, PresetField.LANE_SENSITIVITY, PresetField.LANE_SOUND, PresetField.LANE_VIBRATION,
        PresetField.FCW, PresetField.FCW_SENSITIVITY)

    /** Whether [f] is written now: [towing] on, or not read yet (null, the car link starting), holds [TOWING_HELD]. */
    internal fun applies(f: PresetField, towing: Boolean?) = towing == false || f !in TOWING_HELD

    /**
     * Towing mode as read from the car now: false where it is not offered; null while PDC cannot be read yet on a car
     * that may have it (its property list unknown or holding it), false on a car whose list lacks it (never readable).
     */
    internal fun towingNow(): Boolean? = try {
        if (!app.mg4dash.car.TowingMode.offered()) false
        else app.mg4dash.car.TowingMode.read() ?: if (app.mg4dash.BuildConfig.MOCK) false else unread(CarProps.listed(app.mg4dash.car.TowingMode.PDC))
    } catch (_: Exception) { false }

    /** PDC unread: waited for (null) unless the car's property list says it has none. */
    internal fun unread(listed: Boolean?): Boolean? = if (listed == false) false else null

    /** The profile [id]'s held aids, as they are sent (a lane mode this car does not offer: its equivalent). */
    internal fun towingAids(c: Context, id: String): Map<PresetField, Int> = order.filter { Profiles.enabled(c, id, it) }
        .flatMap { Profiles.values(c, id, it).entries }.associate { it.toPair() }
        .filterKeys { it in TOWING_HELD && it.supported() }
        .mapValues { (f, v) -> if (f == PresetField.LANE) app.mg4dash.car.LaneModes.equivalent(v) else v }

    /**
     * Sends the profile [id]'s held aids, in order (lane mode, its settings, then the warning and its sensitivity),
     * each only if it applies with the profile's own values, while [still] holds (profile current, no valet mode).
     */
    internal fun sendTowingAids(c: Context, id: String, keepDrivers: Boolean = false, still: () -> Boolean) {
        val v = towingAids(c, id)
        var s = CarBridge.state.value
        // The cruise mode not told yet (a start): after the others, once the car gives it
        val late = PresetField.CRUISE.takeIf { it in v && it.read(s) == null }
        for (f in TOWING_HELD.filter { it != late } + listOfNotNull(late)) {
            val x = v[f] ?: continue
            if (f == late) {
                var waited = 0L
                while (f.read(CarBridge.state.value) == null && waited < CRUISE_WAIT_MS && still()) { Thread.sleep(CRUISE_STEP_MS); waited += CRUISE_STEP_MS }
                s = CarBridge.state.value
                if (f.read(s) == null) { Log.i("Profiles", "CRUISE: not given by the car, not sent"); continue }
            }
            if (!still()) { Log.i("Profiles", "towing aids: profile $id no longer current, stopped"); return }
            if (!appliesWith(c, f, v, s)) continue
            // Switched by the driver while towing mode was awaited: theirs
            if (keepDrivers && isDriversChoice(f)) continue
            Log.i("Profiles", "towing mode off: ${f.name} $x sent")
            if (sendHook?.invoke(f, x) == false) continue
            f.send(x)
            if (f in TOWING_CUT) Thread.sleep(TOWING_GAP_MS)
        }
    }

    /** Waits for the settings that follow a lane mode or warning just written. */
    internal var TOWING_GAP_MS = 500L
    /** A cruise mode not told yet is waited for this long: the driving settings are read every 15 s at the slowest. */
    internal var CRUISE_WAIT_MS = 20_000L
    private const val CRUISE_STEP_MS = 250L
    internal const val TOWING_SETTLE_MS = 2_000L
    private const val TOWING_WAIT_MS = 120_000L

    private fun stillFor(c: Context, id: String, epoch: Long): () -> Boolean =
        { activation == epoch && !Prefs(c).valetMode && Profiles.current(c).id == id }

    /**
     * Towing mode turned off from the tile, its writes done: once the stock service has put its own values back, the
     * current profile's lane keeping and collision warning (whether or not they were held back).
     */
    fun afterTowing(context: Context) {
        val c = context.applicationContext
        if (Prefs(c).valetMode) return
        val id = Profiles.current(c).id
        val still = stillFor(c, id, activation)
        Thread {
            try { Thread.sleep(TOWING_SETTLE_MS); sendTowingAids(c, id, still = still) } catch (e: Exception) { Log.w("Profiles", "after towing: ${e.message}") }
        }.start()
    }

    /**
     * At start, towing mode not read yet (#209's rule: unknown never means off): the held aids wait for the reading;
     * off, they are sent; on, they wait for the tile to turn it off ([afterTowing]). Still unread after
     * [TOWING_WAIT_MS] (a firmware where it never reads): sent all the same, as before towing mode existed.
     */
    private fun whenTowingKnown(c: Context, id: String, epoch: Long) {
        val still = stillFor(c, id, epoch)
        Thread {
            try {
                if (awaitTowing(::towingNow, still, TOWING_WAIT_MS, TOWING_STEP_MS) { Thread.sleep(it) }) sendTowingAids(c, id, keepDrivers = true, still = still)
            } catch (e: Exception) { Log.w("Profiles", "towing wait: ${e.message}") }
        }.start()
    }

    /** True when the held aids are to be sent now: towing read off, or never read within [waitMs]; false if on or no longer wanted. */
    internal fun awaitTowing(read: () -> Boolean?, still: () -> Boolean, waitMs: Long, stepMs: Long, sleep: (Long) -> Unit): Boolean {
        var waited = 0L
        while (still()) {
            when (read()) {
                false -> { Log.i("Profiles", "towing mode read off: held aids sent"); return true }
                true -> { Log.i("Profiles", "towing mode read on: held aids wait for it to end"); return false }
                null -> if (waited >= waitMs) { Log.i("Profiles", "towing mode still unread after ${waitMs / 1000} s: held aids sent"); return true }
                    else { sleep(stepMs); waited += stepMs }
            }
        }
        return false
    }
    private const val TOWING_STEP_MS = 2_000L

    /**
     * Applies a profile (28/11: switching took too long): every setting written one after the other first, in the
     * order aids, driving, comfort; then a single check after a short settle, with one more try for what did not take;
     * a last read reports what the car really refused. Settings that do not apply are skipped, not reported.
     */
    fun apply(context: Context, id: String, dashboard: (() -> Unit)?) {
        val c = context.applicationContext
        cancel()
        val epoch = activation
        if (Prefs(c).valetMode) { dashboard?.invoke(); return }
        val own = order.filter { Profiles.enabled(c, id, it) }
            .flatMap { Profiles.values(c, id, it).entries }.associate { it.toPair() }
        // #179: the climate as it was left, while it is being put back (never over the profile's own settings)
        // #214: towing mode on (or not read yet), the aids it writes and their settings are held
        val towing = towingNow()
        val all = (ClimateAtStop.pending(c, id).filterKeys { it !in own } + own).filterKeys { it.supported() }
        all.keys.filter { !applies(it, towing) }.takeIf { it.isNotEmpty() }?.let { held ->
            Log.i("Profiles", "profile $id: towing mode ${if (towing == null) "not read yet" else "on"}, ${held.joinToString { it.name }} held")
            if (towing == null) whenTowingKnown(c, id, epoch)
        }
        val targets = all.filterKeys { applies(it, towing) }.mapValues { (f, v) ->
            // A lane mode this car does not offer: its equivalent, as the stock app maps it; the profile keeps its own value
            if (f == PresetField.REGEN && v == DriveSettings.REGEN_ONE_PEDAL && !app.mg4dash.car.OnePedalConfig.offered())
                DriveSettings.REGEN_STRONG.also { Log.i("Profiles", "profile $id: one-pedal not fitted on this car, strong sent") }
            else if (f != PresetField.LANE) v else app.mg4dash.car.LaneModes.equivalent(v).also {
                if (it != v) Log.i("Profiles", "profile $id: lane mode $v not offered on this car (${app.mg4dash.car.LaneModes.current().joinToString()}), $it sent")
            }
        }
        if (targets.isEmpty()) { dashboard?.invoke(); return }
        // What is sent and what the car says now (05/12: the start profile's settings lost before the car link was up)
        Log.i("Profiles", "profile $id: ${targets.size} setting(s) to apply, car link ${if (CarBridge.state.value.connected) "up" else "down"}: " +
            targets.keys.joinToString { it.name })
        val commandJob = kotlinx.coroutines.Job()
        commands = commandJob
        fun current() = activation == epoch && !Prefs(c).valetMode && Profiles.current(c).id == id
        val started = SystemClock.uptimeMillis()
        val readyAtStart = readyNow() == true
        var dashboardShown = false
        fun showDashboard() { if (!dashboardShown) { dashboardShown = true; dashboard?.invoke() } }
        if (targets.keys.none { it.category != ProfileCategory.COMFORT }) showDashboard()

        fun state() = CarBridge.state.value
        fun send(f: PresetField, v: Int) {
            if (sendHook?.invoke(f, v) == false) return
            CarBridge.withProfileRequest(commandJob, ::current) { f.send(v) }
        }
        fun sendAll(f: PresetField, v: Int, actual: Int?) {
            if (f == PresetField.SEAT_LEFT || f == PresetField.SEAT_RIGHT) repeat(seatPresses(actual ?: 0, v)) { send(f, v) } else send(f, v)
        }
        val queue = targets.keys.sortedBy { order.indexOf(it.category) }.toMutableList()
        /** #209: aids the car had not told yet when the writing ended: sent once it tells them. */
        val late = mutableListOf<PresetField>()
        /** #209: lane warnings the car did not know, written as the stock settings app does and watched. */
        val blind = mutableMapOf<PresetField, Blind>()
        val sentAt = mutableMapOf<PresetField, Long>()
        /** Added to the next gap: one-pedal still to come after strong regeneration. */
        var hold = 0L

        /** One setting: false while it must wait for the car to tell its current value. */
        fun write(f: PresetField): Boolean {
            val s = state()
            val v = targets.getValue(f)
            if (isDriversChoice(f)) return true
            if (gateUnknown(f, targets, s)) return false
            if (!appliesWith(c, f, targets, s)) return true
            // #209: "unknown" on the car (not unreadable), lane keeping on: written as the stock settings app does
            if (carUnknown(f, s)) {
                Log.i("Profiles", "${f.name}: unknown on the car (100), lane mode ${targets[PresetField.LANE] ?: s.lasMode}, $v written")
                send(f, v); blind[f] = Blind(SystemClock.uptimeMillis())
                return true
            }
            val actual = f.read(s)
            // The signs just turned on by this profile: the car turns the beep back on by itself shortly after
            // (MG4Control), so the beep is always written after them, whatever it read before
            val afterSigns = f == PresetField.OVERSPEED_SOUND && PresetField.SIGNS in sentAt && targets[PresetField.SIGNS] == 1
            if (actual == v && !afterSigns) return true
            // An unreadable aid is never sent blind (#209), nor cruise / auto high beam on a car that does not give them
            if (actual == null && (f.assist != null || f == PresetField.CRUISE || f == PresetField.AUTO_HIGH_BEAM)) return false
            // Not read yet (an aid asleep at wake-up): wait a little for it; a toggle never goes blind
            if (actual == null && (f in toggles || SystemClock.uptimeMillis() - started < WAIT_KNOWN_MS)) return false
            // One-pedal (29/11): strong regeneration first, so that if the car refuses one-pedal (battery too
            // full) it stays on strong rather than on what it was
            if (f == PresetField.REGEN && v == app.mg4dash.car.DriveSettings.REGEN_ONE_PEDAL) {
                if (s.regenLevel != app.mg4dash.car.DriveSettings.REGEN_STRONG) {
                    send(f, app.mg4dash.car.DriveSettings.REGEN_STRONG)
                    main.postDelayed({ if (current()) send(f, v) }, GAP_AFTER_DEPENDENCY_MS)
                    // The next setting after one-pedal, not between the two
                    hold = GAP_AFTER_DEPENDENCY_MS
                } else send(f, v)
                sentAt[f] = SystemClock.uptimeMillis()
                return true
            }
            sendAll(f, v, actual)
            sentAt[f] = SystemClock.uptimeMillis()
            return true
        }

        /**
         * 4. #209: the aids the car told late, polled in memory for [LATE_MS] at most (or until READY ends): sent once
         * told, read back, sent once more; never told, sent again at the next READY. No message either way.
         */
        fun watchLate() {
            val lateJob = kotlinx.coroutines.Job()
            commands = lateJob
            val until = SystemClock.uptimeMillis() + LATE_MS
            val lateSent = mutableMapOf<PresetField, Long>()
            val retried = mutableSetOf<PresetField>()
            fun lateSend(f: PresetField, v: Int) {
                if (sendHook?.invoke(f, v) == false) return
                CarBridge.withProfileRequest(lateJob, ::current) { f.send(v) }
            }
            /** #209, end of the watch: a lane warning the car never kept is reported now, and only now. */
            fun endBlind() {
                val never = blind.keys
                if (never.isNotEmpty()) {
                    Log.w("Profiles", "profile $id: ${never.joinToString { it.name }} never kept by the car in ${LATE_MS / 1000} s, refused")
                    Toasts.show(c, c.getString(R.string.pf_partial, never.joinToString(", ") { c.getString(it.title) }), long = true)
                }
                blind.clear()
            }
            val step = object : Runnable {
                override fun run() {
                    if (!current()) return
                    if (readyAtStart && readyNow() == false) {
                        val never = blind.keys
                        if (late.isNotEmpty() || never.isNotEmpty()) {
                            Log.i("Profiles", "profile $id: READY ended before the car told or kept ${(late + never).joinToString { it.name }}, sent again at the next READY")
                            resendAtReady = id
                        }
                        blind.clear(); pending = null; lateJob.complete(); return
                    }
                    val s = state()
                    val now = SystemClock.uptimeMillis()
                    for (f in late.toList()) {
                        val v = targets.getValue(f)
                        if (isDriversChoice(f)) { late.remove(f); continue }
                        if (gateUnknown(f, targets, s)) continue
                        if (!appliesWith(c, f, targets, s)) { late.remove(f); continue }
                        if (carUnknown(f, s)) {
                            Log.i("Profiles", "${f.name}: unknown on the car (100), lane mode ${targets[PresetField.LANE] ?: s.lasMode}, $v written")
                            lateSend(f, v); blind[f] = Blind(now); late.remove(f); continue
                        }
                        val actual = f.read(s) ?: continue
                        val at = lateSent[f]
                        when {
                            actual == v -> { late.remove(f); if (at != null) Log.i("Profiles", "${f.name}: taken after the car told it") }
                            at == null -> { Log.i("Profiles", "${f.name}: told by the car ($actual), $v sent"); lateSend(f, v); lateSent[f] = now }
                            now - at < SETTLE_MS -> Unit
                            f !in retried -> { Log.i("Profiles", "${f.name}: $actual instead of $v, sent again"); lateSend(f, v); retried += f; lateSent[f] = now }
                            else -> { Log.w("Profiles", "${f.name}: $actual instead of $v, refused by the car"); late.remove(f) }
                        }
                    }
                    // #209: the lane warnings written on "unknown", judged on the car's own reading (not the value shown
                    // while a command waits): confirmed, once more if not, again each time the car puts the other value back
                    for ((f, b) in blind.toList()) {
                        val v = targets.getValue(f)
                        if (!appliesWith(c, f, targets, s)) { Log.i("Profiles", "${f.name}: lane mode now ${s.lasMode}, no longer watched"); blind.remove(f); continue }
                        val raw = f.observation()?.state ?: s
                        val actual = if (carUnknown(f, raw)) null else f.read(raw)
                        val since = now - b.sentAt
                        when {
                            // Confirmed: the watch of this warning ends (review 12/12), so a change of the driver's afterwards stays
                            actual == v -> { Log.i("Profiles", "${f.name}: $v confirmed by the car $since ms after the write, no longer watched"); blind.remove(f) }
                            actual == null -> if (!b.resent && since >= CONFIRM_MS) {
                                Log.i("Profiles", "${f.name}: ${if (carUnknown(f, raw)) "still unknown" else "unreadable"} $since ms after the write, $v sent once more")
                                lateSend(f, v); b.resent = true; b.sentAt = now
                            }
                            since < CONFIRM_MS -> Unit
                            b.rewrites < MAX_REWRITES -> {
                                Log.i("Profiles", "${f.name}: the car went to $actual, $v sent again")
                                lateSend(f, v); b.rewrites++; b.sentAt = now
                            }
                            else -> Unit
                        }
                    }
                    if (late.isEmpty() && blind.isEmpty()) { pending = null; lateJob.complete(); return }
                    if (now > until) {
                        // A car without it never tells it: nothing to send again at each READY
                        if (late.remove(PresetField.CRUISE)) Log.i("Profiles", "CRUISE: not given by this car, left alone")
                        if (late.remove(PresetField.AUTO_HIGH_BEAM)) Log.i("Profiles", "AUTO_HIGH_BEAM: not given by this car, left alone")
                        if (late.isNotEmpty())
                            Log.i("Profiles", "profile $id: ${late.joinToString { it.name }} not told by the car in ${LATE_MS / 1000} s, sent again at the next READY")
                        endBlind(); if (late.isNotEmpty()) resendAtReady = id
                        pending = null; lateJob.complete(); return
                    }
                    pending = this
                    main.postDelayed(this, LATE_POLL_MS)
                }
            }
            pending = step
            main.post(step)
        }

        fun finish() {
            showDashboard()
            if (!current()) return
            val s = state()
            val refused = targets.keys.filter { f ->
                f !in blind && !isDriversChoice(f) && !unchecked(f, targets[f]) && appliesWith(c, f, targets, s) && f.read(s).let { it != null && it != targets[f] }
            }
            val ms = SystemClock.uptimeMillis() - started
            if (refused.isNotEmpty() && readyAtStart && readyNow() == false) {
                Log.i("Profiles", "profile $id: the car left READY during the application (${refused.joinToString { it.name }} " +
                    "not taken), not reported, sent again at the next READY")
                resendAtReady = id
            } else if (refused.isNotEmpty()) {
                val names = refused.joinToString(", ") { c.getString(it.title) }
                Log.w("Profiles", "profile $id applied in $ms ms, refused by the car: $names")
                Toasts.show(c, c.getString(R.string.pf_partial, names), long = true)
            } else Log.i("Profiles", "profile $id applied in $ms ms")
            if (readyAtStart && readyNow() == true) resendAtReady = null
            commandJob.complete()
            pending = null
            if (late.isNotEmpty() || blind.isNotEmpty()) watchLate()
        }

        // 3. The last read after the retry
        val last = Runnable { if (current()) finish() }
        // 2. The check: what was sent and is not right yet gets one more try (toggles only on a reading newer than the write)
        val check = Runnable {
            if (!current()) return@Runnable
            showDashboard()
            val s = state()
            var retried = false
            for ((f, at) in sentAt.entries.toList()) {
                val v = targets.getValue(f)
                if (!appliesWith(c, f, targets, s) || isDriversChoice(f)) continue
                // One-pedal never sent again; strong regeneration once more if the car is on neither
                if (f == PresetField.REGEN && v == app.mg4dash.car.DriveSettings.REGEN_ONE_PEDAL) {
                    val regen = s.regenLevel
                    if (f.read(s) != v && regen != null && regen != app.mg4dash.car.DriveSettings.REGEN_STRONG) {
                        Log.i("Profiles", "REGEN: $regen before one-pedal, strong sent again")
                        send(f, app.mg4dash.car.DriveSettings.REGEN_STRONG)
                        retried = true
                    }
                    continue
                }
                if (unchecked(f, v)) continue
                val actual = f.read(s)
                if (actual == v) continue
                val fresh = (f.observation()?.time ?: 0L) > at
                if (f in toggles && (!fresh || actual == null)) continue
                Log.i("Profiles", "${f.name}: $actual instead of $v, sent again")
                sendAll(f, v, actual)
                retried = true
            }
            pending = last
            main.postDelayed(last, if (retried) SETTLE_MS else 0L)
        }
        // 1. Every setting written in turn
        val writer = object : Runnable {
            override fun run() {
                if (!current()) return
                val now = SystemClock.uptimeMillis()
                val next = queue.firstOrNull() ?: run {
                    showDashboard()
                    pending = check; main.postDelayed(check, if (sentAt.isEmpty()) 0L else SETTLE_MS); return
                }
                // The layout as soon as aids and driving are written, not after the check (28/11: it lagged)
                if (next.category == ProfileCategory.COMFORT) showDashboard()
                val written = write(next)
                if (written || now - started > WAIT_KNOWN_MS) {
                    queue.remove(next)
                    if (!written && (next.assist != null || next == PresetField.CRUISE || next == PresetField.AUTO_HIGH_BEAM)) {
                        late += next
                        Log.i("Profiles", "${next.name}: not told by the car yet, waiting for it")
                    }
                    val gap = if (!sentAt.containsKey(next)) 0L
                        else if (targets.keys.any { next in it.dependencies() }) GAP_AFTER_DEPENDENCY_MS else GAP_MS
                    main.postDelayed(this, gap + hold)
                    hold = 0L
                } else {
                    // Its current value not known yet (just woken up): the others go first, this one again later
                    queue.remove(next); queue.add(next)
                    main.postDelayed(this, if (queue.all { f -> f.read(state()) == null }) 500L else 0L)
                }
            }
        }
        pending = writer
        main.post(writer)
    }
}
