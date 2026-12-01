package app.mg4dash.energy

import org.json.JSONArray
import org.json.JSONObject

/** The three kinds of sessions of the charge history (01/12/2026). */
enum class ChargeKind(val code: String) {
    AC("ac"), DC("dc"), V2L("v2l");

    companion object { fun of(code: String?): ChargeKind = entries.firstOrNull { it.code == code } ?: AC }
}

/**
 * One point of a session's curve. [t]: ms since the start; [kw]: power into the battery (out of it in V2L), always
 * positive, averaged since the point before; [kwh]: energy since the start; [gap]: reached across a time the screen
 * slept (nothing measured), drawn dashed from the point before.
 */
class ChargePoint(val t: Long, val soc: Float, val kw: Float, val volt: Float, val amp: Float, val kwh: Float, val gap: Boolean = false)

/**
 * One charge (AC or DC) or V2L discharge, from plugging in to unplugging (owner's choices of 01/12/2026, see
 * ChargeLog). Everything is measured by MG4Dash: the car gives no power and no kWh counter, so the energy is the
 * battery's voltage × current, every second. [name] is the driver's own name for it; otherwise [station] (the
 * charging station found on OpenStreetMap), then [address], then the kind and the date ([title]).
 */
data class ChargeSession(
    val id: Long,
    val kind: ChargeKind,
    val start: Long,
    val end: Long,
    val name: String? = null,
    val station: String? = null,
    val address: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val socStart: Float? = null,
    val socEnd: Float? = null,
    val kwh: Float = 0f,
    val kwMax: Float = 0f,
    /** Time the power was really flowing (a scheduled charge waits plugged in). */
    val activeMs: Long = 0L,
    /** kWh taken at the plug (AC, from the on-board charger's input), when the car gives it. */
    val gridKwh: Float? = null,
    val odometer: Int? = null,
    val rangeStart: Int? = null,
    val rangeEnd: Int? = null,
    val limit: Int? = null,
    val v2lStop: Int? = null,
    val heat: Boolean = false,
    val outsideTemp: Float? = null,
    /** The battery's reason for stopping (BMS_CHRG_SP_RSN, 1 to 5), when it gave one. */
    val stopReason: Int? = null,
    /** The price of a kWh for this session (€), set for it or taken from the default when it started. */
    val price: Float? = null,
    /** The total paid, typed instead of a price (fast chargers often bill per session). */
    val paid: Float? = null,
    val free: Boolean = false,
    /** The screen slept during it: part of the curve is estimated from the % (dashed). */
    val partial: Boolean = false,
    /** Still plugged in. */
    val open: Boolean = false,
    val points: List<ChargePoint> = emptyList(),
) {
    val durationMs: Long get() = (end - start).coerceAtLeast(0L)
    val socGain: Float? get() = if (socStart != null && socEnd != null) socEnd - socStart else null
    /** Average power while it was flowing. */
    val kwAvg: Float? get() = if (activeMs >= 60_000L && kwh > 0f) kwh / (activeMs / 3_600_000f) else null

    /** Energy the price applies to: the plug's kWh when measured, the battery's otherwise (V2L: none). */
    val billedKwh: Float get() = gridKwh?.takeIf { it >= kwh * 0.8f } ?: kwh

    /** What it cost: free, the total typed, or the price × kWh; null without a price, and for V2L. */
    val cost: Float? get() = when {
        kind == ChargeKind.V2L -> null
        free -> 0f
        paid != null -> paid
        price != null && price > 0f -> price * billedKwh
        else -> null
    }

    /** The price of a kWh actually paid (total ÷ kWh when a total was typed). */
    val pricePerKwh: Float? get() = when {
        kind == ChargeKind.V2L -> null
        free -> 0f
        paid != null && billedKwh > 0.1f -> paid / billedKwh
        else -> price?.takeIf { it > 0f }
    }

    /** The place's name without the driver's own: the station, else the address. */
    val placeName: String? get() = station ?: address

    /** Minutes from 10 to 80 %, only when the session went through all of it (interpolated between points). */
    val tenToEighty: Float? get() = minutesBetween(points, 10f, 80f)

    /** Without its curve (the index of the history). */
    fun summary(): ChargeSession = if (points.isEmpty()) this else copy(points = emptyList())

    fun toJson(withPoints: Boolean = true): JSONObject = JSONObject().apply {
        put("id", id); put("kind", kind.code); put("start", start); put("end", end)
        name?.let { put("name", it) }; station?.let { put("station", it) }; address?.let { put("address", it) }
        lat?.let { put("lat", it) }; lon?.let { put("lon", it) }
        socStart?.let { put("soc0", it.toDouble()) }; socEnd?.let { put("soc1", it.toDouble()) }
        put("kwh", kwh.toDouble()); put("kwmax", kwMax.toDouble()); put("active", activeMs)
        gridKwh?.let { put("grid", it.toDouble()) }
        odometer?.let { put("odo", it) }; rangeStart?.let { put("range0", it) }; rangeEnd?.let { put("range1", it) }
        limit?.let { put("limit", it) }; v2lStop?.let { put("v2lstop", it) }
        if (heat) put("heat", true)
        outsideTemp?.let { put("out", it.toDouble()) }
        stopReason?.let { put("reason", it) }
        price?.let { put("price", it.toDouble()) }; paid?.let { put("paid", it.toDouble()) }
        if (free) put("free", true)
        if (partial) put("partial", true)
        if (open) put("open", true)
        if (withPoints) put("pts", JSONArray().apply { points.forEach { put(encode(it)) } })
    }

    companion object {
        /** A point as a short array: seconds, % ×10, kW ×10, V, A ×10, kWh ×100, gap. */
        internal fun encode(p: ChargePoint) = JSONArray().put(p.t / 1000L).put(Math.round(p.soc * 10f)).put(Math.round(p.kw * 10f))
            .put(Math.round(p.volt)).put(Math.round(p.amp * 10f)).put(Math.round(p.kwh * 100f)).put(if (p.gap) 1 else 0)

        internal fun decode(a: JSONArray) = ChargePoint(a.getLong(0) * 1000L, a.getInt(1) / 10f, a.getInt(2) / 10f, a.getInt(3).toFloat(),
            a.getInt(4) / 10f, a.getInt(5) / 100f, a.optInt(6) == 1)

        private fun JSONObject.f(k: String): Float? = if (has(k)) optDouble(k).toFloat().takeIf { !it.isNaN() } else null
        private fun JSONObject.i(k: String): Int? = if (has(k)) optInt(k) else null
        private fun JSONObject.d(k: String): Double? = if (has(k)) optDouble(k).takeIf { !it.isNaN() } else null
        private fun JSONObject.s(k: String): String? = optString(k, "").takeIf { has(k) && it.isNotBlank() }

        fun fromJson(j: JSONObject): ChargeSession {
            val pts = j.optJSONArray("pts")?.let { a -> (0 until a.length()).mapNotNull { i -> try { decode(a.getJSONArray(i)) } catch (e: Exception) { null } } }.orEmpty()
            return ChargeSession(
                id = j.getLong("id"), kind = ChargeKind.of(j.optString("kind")), start = j.optLong("start"), end = j.optLong("end"),
                name = j.s("name"), station = j.s("station"), address = j.s("address"), lat = j.d("lat"), lon = j.d("lon"),
                socStart = j.f("soc0"), socEnd = j.f("soc1"), kwh = j.f("kwh") ?: 0f, kwMax = j.f("kwmax") ?: 0f, activeMs = j.optLong("active"),
                gridKwh = j.f("grid"), odometer = j.i("odo"), rangeStart = j.i("range0"), rangeEnd = j.i("range1"), limit = j.i("limit"),
                v2lStop = j.i("v2lstop"), heat = j.optBoolean("heat"), outsideTemp = j.f("out"), stopReason = j.i("reason"),
                price = j.f("price"), paid = j.f("paid"), free = j.optBoolean("free"), partial = j.optBoolean("partial"), open = j.optBoolean("open"),
                points = pts,
            )
        }

        /** Minutes the % took from [from] to [to] (linear between points); null if the curve does not cover both. */
        fun minutesBetween(points: List<ChargePoint>, from: Float, to: Float): Float? {
            if (points.size < 2 || points.first().soc > from) return null
            fun at(level: Float): Long? {
                for (k in 1 until points.size) {
                    val a = points[k - 1]; val b = points[k]
                    if (a.soc < level && b.soc >= level) {
                        val f = if (b.soc > a.soc) (level - a.soc) / (b.soc - a.soc) else 1f
                        return a.t + ((b.t - a.t) * f).toLong()
                    }
                    if (k == 1 && a.soc >= level) return a.t
                }
                return null
            }
            val a = at(from) ?: return null
            val b = at(to) ?: return null
            return ((b - a) / 60_000f).takeIf { it > 0f }
        }

        /** Distance in metres between two positions (haversine: no Android in the tests). */
        fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1); val dLon = Math.toRadians(lon2 - lon1)
            val a = Math.sin(dLat / 2).let { it * it } + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2).let { it * it }
            return 2 * r * Math.asin(Math.sqrt(a.coerceIn(0.0, 1.0)))
        }
    }
}
