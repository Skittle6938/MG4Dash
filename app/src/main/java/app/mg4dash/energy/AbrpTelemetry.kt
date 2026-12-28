package app.mg4dash.energy

import app.mg4dash.car.VehicleState

/**
 * One reading of the car for ABRP's telemetry API (`https://api.iternio.com/1/tlm/send`), with the
 * field names that API documents. Every field but [utc] and [soc] is optional: a value the car does
 * not give is left out rather than guessed.
 */
data class AbrpSample(
    val utc: Long,
    val soc: Double?,
    val powerKw: Double? = null,
    val speedKmh: Double? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val elevation: Double? = null,
    val heading: Double? = null,
    val isCharging: Boolean? = null,
    val isParked: Boolean? = null,
    val extTempC: Double? = null,
    val battTempC: Double? = null,
    val estBatteryRangeKm: Double? = null,
    val odometerKm: Double? = null,
    val soh: Double? = null,
    val capacityKwh: Double? = null,
)

/** Pure: the JSON ABRP expects, charging state rules, and whether a sample is worth sending. */
object AbrpTelemetry {

    const val API_URL = "https://api.iternio.com/1/tlm/send"
    private val ACTIVE_CHARGE_STATES = setOf(1, 3, 10, 12)
    private val POSITION_FIELDS = Regex("\"(lat|lon|elevation|heading)\":[^,}]*,?")

    /** ABRP plans from the charge: a reading without a valid % is not worth the T-box data. */
    fun worthSending(sample: AbrpSample): Boolean =
        sample.soc != null && sample.soc.isFinite() && sample.soc in 0.0..100.0

    fun json(sample: AbrpSample): String {
        val fields = linkedMapOf<String, Any?>(
            "utc" to sample.utc,
            "soc" to sample.soc?.round(1),
            "power" to sample.powerKw?.round(2),
            "speed" to sample.speedKmh?.round(1),
            "lat" to sample.lat?.round(6),
            "lon" to sample.lon?.round(6),
            "elevation" to sample.elevation?.round(0),
            "heading" to sample.heading?.round(0),
            "is_charging" to sample.isCharging,
            "is_parked" to sample.isParked,
            "ext_temp" to sample.extTempC?.round(1),
            "batt_temp" to sample.battTempC?.round(1),
            "est_battery_range" to sample.estBatteryRangeKm?.round(0),
            "odometer" to sample.odometerKm?.round(1),
            "soh" to sample.soh?.round(1),
            "capacity" to sample.capacityKwh?.round(1),
        )
        return fields.entries
            .filter { it.value != null }
            .joinToString(",", "{", "}") { (k, v) -> "\"$k\":${literal(v!!)}" }
    }

    /** The JSON as the log may show it: exported logs end up in public issues, never the position. */
    fun withoutPosition(json: String): String = json
        .replace(POSITION_FIELDS, "")
        .replace(",,", ",")
        .replace("{,", "{")
        .replace(",}", "}")

    /**
     * Charging when a cable is in and the pack takes power. Power alone also goes negative under
     * regeneration, and the cable alone stays in after a charge has finished. V2L is never charging.
     */
    fun isCharging(
        plugged: Boolean?,
        powerKw: Double?,
        chargeStatus: Int? = null,
        chargeCtrl: Int? = null,
    ): Boolean? = when {
        VehicleState.isDischargeMode(chargeStatus) -> false
        plugged == false -> false
        plugged == true -> when {
            powerKw != null && powerKw.isFinite() -> powerKw < -0.3
            chargeStatus != null -> chargeStatus in ACTIVE_CHARGE_STATES
            chargeCtrl != null -> chargeCtrl == 1
            else -> null
        }
        else -> null
    }

    private fun literal(v: Any): String = when (v) {
        is Boolean -> v.toString()
        is Long, is Int -> v.toString()
        is Double -> if (v == Math.floor(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString()
            else v.toString()
        else -> "\"$v\""
    }

    private fun Double.round(digits: Int): Double? {
        if (!isFinite()) return null
        val f = Math.pow(10.0, digits.toDouble())
        val r = Math.round(this * f) / f
        return if (r == -0.0) 0.0 else r
    }
}

/**
 * How often a reading goes out. Driving needs it often for the plan to follow the car; a parked
 * car changes slowly, and a charging one only needs the charge to move. After repeated failures
 * (no signal, data quota used up) it backs off, so a dead T-box costs nothing.
 */
object AbrpSchedule {
    const val DRIVING_MS = 10_000L
    const val CHARGING_MS = 30_000L
    const val PARKED_MS = 300_000L
    const val BACKOFF_MS = 120_000L

    /** Up to this much added to each interval, so the cars do not all send in the same second. */
    const val MAX_JITTER_MS = 3_000L

    /** [random] in 0..1 (Random.nextDouble), gives 0..[MAX_JITTER_MS]. */
    fun jitterMs(random: Double): Long = (random.coerceIn(0.0, 1.0) * MAX_JITTER_MS).toLong()

    fun intervalMs(sample: AbrpSample, failures: Int): Long {
        val base = when {
            sample.isCharging == true -> CHARGING_MS
            (sample.speedKmh ?: 0.0) > 1.0 -> DRIVING_MS
            sample.isParked == false -> DRIVING_MS
            else -> PARKED_MS
        }
        return if (failures >= 3) maxOf(base, BACKOFF_MS) else base
    }
}
