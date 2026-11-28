package app.mg4dash.system

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.VehicleState
import app.mg4dash.ui.Toasts
import kotlin.math.roundToInt

enum class ProfileCategory(val key: String, val title: Int) {
    DASHBOARD("dashboard", R.string.pf_dashboard), DRIVING("driving", R.string.pf_driving),
    AIDS("aids", R.string.sc_adas), COMFORT("comfort", R.string.pf_comfort)
}

/** Values are independent of translated labels and picker positions. Temperatures use half degrees. */
enum class PresetField(val category: ProfileCategory, val title: Int, private vararg val choices: Int) {
    MODE(ProfileCategory.DRIVING, R.string.dv_mode, *DriveSettings.DRIVE_MODES),
    ECONOMY(ProfileCategory.DRIVING, R.string.vh_endurance, 0, 1),
    REGEN(ProfileCategory.DRIVING, R.string.dv_regen, 0, 1, 2, 3, 6),
    STEERING(ProfileCategory.DRIVING, R.string.vh_steering, 0, 1, 2),
    PEDAL(ProfileCategory.DRIVING, R.string.vh_brake, 0, 1, 2),
    LANE(ProfileCategory.AIDS, R.string.vh_lane, *DriveSettings.LANE_MODES),
    FCW(ProfileCategory.AIDS, R.string.vh_aeb, 0, 1, 2),
    SIGNS(ProfileCategory.AIDS, R.string.vh_tsr, 0, 1),
    DROWSINESS(ProfileCategory.AIDS, R.string.vh_udw, 0, 1),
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

    fun options(): List<Int> = if (this == TEMPERATURE) (0 until CarBridge.tempSlots).map {
        (CarBridge.tempForSlot(it, CarBridge.tempSlots) * 2).roundToInt()
    }.distinct() else choices.toList()

    // Keep set points across an offline boot or a restore onto a car with different HVAC limits.
    fun accepts(v: Int) = if (this == TEMPERATURE) v in 20..80 else v in choices || (this == REGEN && v == 5)
    fun optionsFor(s: VehicleState) = if (this == REGEN && s.regenLevel == 5) options() + 5 else options()

    fun label(c: Context, v: Int): String = when (this) {
        MODE -> VehicleState.driveModeLabel(v)
        REGEN -> if (v == 5) c.getString(R.string.st_off) else VehicleState.regenLabel(v, null)
        STEERING, PEDAL -> c.getString(listOf(R.string.cf_comfort, R.string.dm_normal, R.string.dm_sport)[v])
        LANE -> VehicleState.lasLabel(v)
        FCW -> c.getString(listOf(R.string.st_off, R.string.alert, R.string.aeb_alert_brake)[v])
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
            LANE -> s.lasMode
            FCW -> when (s.fcwState) { 1 -> 0; 2 -> s.fcwBrakeMode?.takeIf { it in 1..2 }; else -> null }
            SIGNS -> s.tsr
            DROWSINESS -> s.udw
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
        STEERING, PEDAL -> s.driveMode == 7
        ECONOMY -> DriveSettings.enduranceSettable
        AUTO, AC, RECIRC, CLIMATE_ECO, FRONT_DEFROST -> s.hvacOn == true
        TEMPERATURE -> s.hvacOn == true && v in options()
        FAN, AIRFLOW -> s.hvacOn == true && s.autoOn == false
        SEAT_LEFT, SEAT_RIGHT, WHEEL -> CarBridge.heatingShown(c)
        else -> true
    }

    fun dependencies(): List<PresetField> = when (this) {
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
            LANE -> CarBridge.setLaneMode(v)
            FCW -> CarBridge.setFcw(v)
            SIGNS -> CarBridge.setTsr(v == 1)
            DROWSINESS -> CarBridge.setUdw(v == 1)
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
    private var pending: Runnable? = null
    private var commands: kotlinx.coroutines.CompletableJob? = null
    @Volatile private var activation = 0L

    fun cancel() {
        ++activation
        pending?.let(main::removeCallbacks)
        pending = null
        commands?.cancel()
        commands = null
    }

    fun apply(context: Context, id: String) {
        val c = context.applicationContext
        cancel()
        val epoch = activation
        if (Prefs(c).valetMode) return
        val targets = ProfileCategory.values().filter { it != ProfileCategory.DASHBOARD && Profiles.enabled(c, id, it) }
            .flatMap { Profiles.values(c, id, it).entries }.associate { it.toPair() }
        if (targets.isEmpty()) return
        val commandJob = kotlinx.coroutines.Job()
        commands = commandJob

        val todo = PresetField.values().filterTo(mutableListOf()) { it in targets }
        val unavailable = mutableListOf<PresetField>()
        val started = SystemClock.uptimeMillis()
        var sent: PresetField? = null
        var lastValue: Int? = null
        val attempts = mutableMapOf<PresetField, Int>()
        var checkAfter = 0L
        var requestedAt = 0L
        fun current() = activation == epoch && !Prefs(c).valetMode && Profiles.current(c).id == id
        val run = object : Runnable {
            override fun run() {
                if (!current()) return
                val now = SystemClock.uptimeMillis()
                val inFlight = sent
                if (inFlight != null) {
                    val sample = inFlight.observation()?.takeIf { it.time > requestedAt }
                    val confirming = sample == null || (inFlight.category != ProfileCategory.COMFORT && CarBridge.drivePending.value.isNotEmpty())
                    if (now < checkAfter || (confirming && now < checkAfter + 8_000)) {
                        main.postDelayed(this, 250); return
                    }
                    val actual = if (confirming) null else sample?.let { inFlight.read(it.state) }
                    val seat = inFlight == PresetField.SEAT_LEFT || inFlight == PresetField.SEAT_RIGHT
                    if (actual == targets[inFlight]) todo.remove(inFlight)
                    else if (!seat || attempts.getValue(inFlight) >= 3 || lastValue == null || actual != (lastValue!! + 3) % 4) {
                        unavailable += inFlight
                        todo.remove(inFlight)
                    }
                    sent = null
                }
                // Unknown sensors wait for wake-up without blocking independent, available categories.
                val field = todo.firstOrNull { f ->
                    val sample = f.observation()
                    val fresh = sample != null && now - sample.time < 15_000 && f.read(sample.state) != null
                    val settling = f.category != ProfileCategory.COMFORT && CarBridge.drivePending.value.isNotEmpty()
                    fresh && !settling && f.dependencies().none { it in todo }
                }
                if (field != null) {
                    val value = targets.getValue(field)
                    val s = field.observation()?.state ?: run { main.post(this); return }
                    val actual = field.read(s)
                    when {
                        !field.permitted(c, s, value) -> { unavailable += field; todo.remove(field) }
                        actual == value -> todo.remove(field)
                        else -> {
                            lastValue = actual
                            sent = field
                            requestedAt = now
                            checkAfter = now + if (field.category == ProfileCategory.COMFORT) 3_000 else 650
                            attempts[field] = attempts.getOrDefault(field, 0) + 1
                            // A manual press may already be in flight. Never reverse it using an optimistic toggle.
                            if (field.category != ProfileCategory.COMFORT || field.read(CarBridge.state.value) == actual)
                                CarBridge.withProfileRequest(commandJob, ::current) { field.send(value) }
                        }
                    }
                }
                if (todo.isNotEmpty() && (field != null || sent != null || now - started < 60_000)) {
                    main.postDelayed(this, if (field == null) 500 else if (sent == null) 0 else 250)
                } else {
                    unavailable.addAll(todo)
                    if (unavailable.isNotEmpty()) {
                        val names = unavailable.distinct().joinToString(", ") { c.getString(it.title) }
                        Log.w("Profiles", "profile $id partially applied: $names")
                        Toasts.show(c, c.getString(R.string.pf_partial, names), long = true)
                    }
                    commandJob.complete()
                    pending = null
                }
            }
        }
        pending = run
        main.post(run)
    }
}
