package app.mg4dash.energy

import java.util.Locale

/**
 * True SOC (trial, 17/12/2026): the share of the energy really there between the car's 0 % and 100 %. The car's %
 * (BMS) mostly counts the charge (A·h); the energy per % follows the voltage (a 64 kWh reads 369.5 V at 14 % and
 * 433.5 V at 93 %: 17 % more energy per % at the top), and the BMS may also squeeze or stretch some zones.
 *
 * A table of [POINTS] points (the car's 0, 5, … 100 %) turns the car's % into the true SOC; the ends don't move. Dash
 * learns it while driving (each second already measured for [BatteryCapacity]: energy out of the pack, the % drop to
 * the tenth, rejected over a 2 % jump, nothing while charging or in V2L), filed in the 5 % band of the car's % at that
 * second, with a slow forgetting ([HALF_LIFE_MS]). A band's kWh per % is measured from [MIN_DROP_PRECISE] % of drop
 * ([MIN_DROP_WHOLE] with whole % only); below, it's mixed with a prior from the voltage, by the share of that drop.
 * Shared with MG4Link through Settings.Global [KEY], written by Dash only ([TrueSocStore]).
 *
 * This file is the pure part (no Android): the bands, the table, the conversion and the key's text.
 */
object TrueSoc {
    /** The shared key: `1;on|off;t0,t5,…,t100`. */
    const val KEY = "mg4_true_soc"
    const val VERSION = 1
    const val BANDS = 20
    const val POINTS = BANDS + 1
    const val STEP = 5f
    const val HALF_LIFE_MS = 30L * 24 * 3600_000L
    /** A band is measured from this drop (%) when the car gives the tenth of %, [MIN_DROP_WHOLE] with whole % only. */
    const val MIN_DROP_PRECISE = 3f
    const val MIN_DROP_WHOLE = 6f
    /** Voltage readings kept for a band's voltage: under this current (A), near the voltage at rest. */
    const val LOW_AMPS = 10f
    /** A band's measured voltage is used from this many readings (seconds). */
    const val MIN_VOLT_READINGS = 30f
    /** A measured kWh per % kept within this share of the prior, either way (a recalibration, a bad second). */
    const val MEASURED_SPAN = 2f
    /** The key is written again when a point moved this much, at most once per [REWRITE_MS]. */
    const val REWRITE_DELTA = 0.5f
    const val REWRITE_MS = 3600_000L
    const val DECAY_STEP_MS = 3_600_000L

    /** What a band's kWh per % comes from. */
    enum class Source { MEASURED, MIX, VOLTAGE }

    /** One band's value: kWh per %, the drop measured (%), its source. */
    data class Band(val kwhPerPct: Float, val drop: Float, val source: Source)

    /**
     * The learnt sums, per band of the car's % (0-5, 5-10 … 95-100): energy (kWh) and % drop of the seconds driven
     * there, the part of that drop seen to the tenth, the voltage readings under [LOW_AMPS] (sum and count); all
     * forgotten slowly from [at], the time of the last decay.
     */
    class Bins(
        val kwh: FloatArray = FloatArray(BANDS), val drop: FloatArray = FloatArray(BANDS), val precise: FloatArray = FloatArray(BANDS),
        val volts: FloatArray = FloatArray(BANDS), val readings: FloatArray = FloatArray(BANDS), var at: Long = 0L, var updated: Long = 0L,
    ) {
        /** Slow forgetting up to [now]: halved every [HALF_LIFE_MS]. */
        fun decay(now: Long) {
            if (at == 0L || now <= at) { if (at == 0L) at = now; return }
            if (now - at < DECAY_STEP_MS) return
            val f = Math.pow(0.5, (now - at).toDouble() / HALF_LIFE_MS).toFloat()
            for (a in listOf(kwh, drop, precise, volts, readings)) for (i in 0 until BANDS) a[i] *= f
            at = now
        }

        /** One second driven at the car's [soc] (where it started): [kwhOut] out of the pack, [pctDrop] of drop, [tenth] when seen to the tenth. */
        fun add(soc: Float, kwhOut: Float, pctDrop: Float, tenth: Boolean, now: Long) {
            if (!soc.isFinite() || !kwhOut.isFinite() || !pctDrop.isFinite()) return
            decay(now)
            val b = band(soc)
            kwh[b] += kwhOut; drop[b] += pctDrop
            if (tenth) precise[b] += pctDrop
            updated = now
        }

        /** One voltage reading at the car's [soc]: kept only under [LOW_AMPS]. */
        fun volt(soc: Float, v: Float, amps: Float, now: Long) {
            if (!soc.isFinite() || !v.isFinite() || !amps.isFinite() || Math.abs(amps) >= LOW_AMPS || v !in 250f..500f) return
            decay(now)
            val b = band(soc)
            volts[b] += v; readings[b] += 1f
        }

        fun clear() { for (a in listOf(kwh, drop, precise, volts, readings)) a.fill(0f); at = 0L; updated = 0L }

        /** Saved as text with the data written every 30 s. */
        fun encode(): String = org.json.JSONObject().apply {
            put("v", 1); put("at", at); put("up", updated)
            fun arr(a: FloatArray) = org.json.JSONArray().apply { a.forEach { put(it.toDouble()) } }
            put("k", arr(kwh)); put("d", arr(drop)); put("p", arr(precise)); put("vs", arr(volts)); put("vn", arr(readings))
        }.toString()

        companion object {
            fun decode(text: String?): Bins = try {
                val o = org.json.JSONObject(text ?: "")
                if (o.optInt("v") != 1) Bins() else {
                    fun arr(k: String) = FloatArray(BANDS) { i -> o.getJSONArray(k).optDouble(i, 0.0).toFloat().takeIf { it.isFinite() } ?: 0f }
                    Bins(arr("k"), arr("d"), arr("p"), arr("vs"), arr("vn"), o.optLong("at"), o.optLong("up"))
                }
            } catch (_: Exception) { Bins() }
        }
    }

    /** The band of the car's [soc]: 0 for 0-5 %, 19 for 95-100 %. */
    fun band(soc: Float): Int = (soc / STEP).toInt().coerceIn(0, BANDS - 1)

    /** The middle of band [i], in the car's %. */
    fun centre(i: Int): Float = i * STEP + STEP / 2f

    /** The 51 kWh LFP's voltage at rest (charge %, pack V), from the reports: 341 to 352 V over most of the range. */
    private val CURVE_LFP = listOf(0f to 330f, 5f to 338f, 10f to 341f, 20f to 343f, 40f to 345.5f, 60f to 347.5f, 80f to 349.5f, 95f to 352f, 100f to 356f)

    private fun interpolate(curve: List<Pair<Float, Float>>, soc: Float): Float {
        if (soc <= curve.first().first) return curve.first().second
        for (k in 1 until curve.size) {
            val (s1, v1) = curve[k - 1]; val (s2, v2) = curve[k]
            if (soc <= s2) return v1 + (soc - s1) / (s2 - s1) * (v2 - v1)
        }
        return curve.last().second
    }

    /** The chemistry's voltage at rest at [soc] for battery [model] (51 LFP; 64; 77 = the 64's, 17 V higher). */
    fun chemistryVolts(model: Int, soc: Float): Float = when (model) {
        51 -> interpolate(CURVE_LFP, soc)
        77 -> BatteryByVoltage.curve64(soc) + 17f
        else -> BatteryByVoltage.curve64(soc)
    }

    /** Band [i]'s voltage: the readings under [LOW_AMPS] once there are enough, else the chemistry's. */
    fun bandVolts(bins: Bins, i: Int, model: Int): Float =
        if (bins.readings[i] >= MIN_VOLT_READINGS) bins.volts[i] / bins.readings[i] else chemistryVolts(model, centre(i))

    /** The drop a band needs to be measured: [MIN_DROP_PRECISE] when most of it was seen to the tenth. */
    fun minDrop(bins: Bins, i: Int): Float = if (bins.drop[i] > 0f && bins.precise[i] >= bins.drop[i] / 2f) MIN_DROP_PRECISE else MIN_DROP_WHOLE

    /**
     * Each band's kWh per %: the prior from the voltage (the mean kWh per %, [capacityKwh] ÷ 100, × the band's
     * voltage ÷ the mean voltage), the measured value from its minimum drop, mixed between by the share of that drop.
     */
    fun bands(bins: Bins, capacityKwh: Float, model: Int): List<Band> {
        val cap = capacityKwh.takeIf { it.isFinite() && it > 0f } ?: 60f
        val v = FloatArray(BANDS) { bandVolts(bins, it, model) }
        val mean = v.average().toFloat()
        return (0 until BANDS).map { i ->
            val prior = cap / 100f * v[i] / mean
            val d = bins.drop[i]
            val need = minDrop(bins, i)
            val measured = if (d > 0f && bins.kwh[i] > 0f) (bins.kwh[i] / d).coerceIn(prior / MEASURED_SPAN, prior * MEASURED_SPAN) else null
            val w = if (measured == null) 0f else (d / need).coerceIn(0f, 1f)
            when {
                measured == null || w <= 0f -> Band(prior, d.coerceAtLeast(0f), Source.VOLTAGE)
                w >= 1f -> Band(measured, d, Source.MEASURED)
                else -> Band(w * measured + (1f - w) * prior, d, Source.MIX)
            }
        }
    }

    /**
     * The table: the true SOC at the car's 0, 5 … 100 %: 100 × the energy of the bands below ÷ the whole, to the tenth,
     * strictly rising, 0 and 100 at the ends.
     */
    fun table(bands: List<Band>): FloatArray {
        val e = bands.map { (it.kwhPerPct * STEP).coerceAtLeast(1e-4f) }
        val total = e.sum()
        val t = FloatArray(POINTS)
        var acc = 0f
        for (k in 1 until POINTS) { acc += e[k - 1]; t[k] = Math.round(1000f * acc / total) / 10f }
        t[0] = 0f; t[BANDS] = 100f
        // Strictly rising to the tenth, room kept for the top
        for (k in 1 until BANDS) t[k] = t[k].coerceIn(t[k - 1] + 0.1f, 100f - (BANDS - k) * 0.1f)
        for (k in 0 until POINTS) t[k] = Math.round(t[k] * 10f) / 10f
        return t
    }

    /** The table with no measurement and the same voltage everywhere: the car's % itself. */
    val IDENTITY: FloatArray = FloatArray(POINTS) { it * STEP }

    /** The car's % ([soc], to the tenth) as the true SOC, linear between the table's points. */
    fun toTrue(soc: Float, t: FloatArray): Float {
        val s = soc.coerceIn(0f, 100f)
        val k = (s / STEP).toInt().coerceIn(0, BANDS - 1)
        return t[k] + (s - k * STEP) / STEP * (t[k + 1] - t[k])
    }

    /** A true SOC back to the car's % (the table read the other way). */
    fun toCar(trueSoc: Float, t: FloatArray): Float {
        val s = trueSoc.coerceIn(0f, 100f)
        var k = 0
        while (k < BANDS - 1 && s > t[k + 1]) k++
        val span = t[k + 1] - t[k]
        return k * STEP + if (span > 0f) (s - t[k]) / span * STEP else 0f
    }

    /** The key's text: version, option, the table to the tenth with a decimal point whatever the language. */
    fun keyText(on: Boolean, t: FloatArray): String =
        "$VERSION;${if (on) "on" else "off"};" + t.joinToString(",") { String.format(Locale.ROOT, "%.1f", it) }

    /** The key read back: the option and the table, or null when not of this version or not valid. */
    data class Key(val on: Boolean, val table: FloatArray)

    fun parseKey(text: String?): Key? {
        val p = text?.trim()?.split(';') ?: return null
        if (p.size != 3 || p[0] != VERSION.toString() || p[1] !in listOf("on", "off")) return null
        val n = p[2].split(',').map { it.trim().toFloatOrNull() ?: return null }
        if (n.size != POINTS || n.first() != 0f || n.last() != 100f) return null
        for (k in 1 until POINTS) if (n[k] <= n[k - 1]) return null
        return Key(p[1] == "on", n.toFloatArray())
    }

    /**
     * Whether the key is written again: never read or not valid, the option changed, or a point moved [REWRITE_DELTA]
     * or more with [REWRITE_MS] gone since the last write ([lastAt], 0: none this run).
     */
    fun rewrite(written: Key?, on: Boolean, t: FloatArray, lastAt: Long, now: Long): Boolean {
        if (written == null || written.on != on) return true
        val moved = (0 until POINTS).any { Math.abs(written.table[it] - t[it]) >= REWRITE_DELTA - 1e-4f }
        return moved && (lastAt == 0L || now - lastAt >= REWRITE_MS)
    }

    /**
     * A battery % sent by MG4Link (arrival, stops) in the scale Dash shows now: [linkTrue] for MG4Link's "true" scale
     * (absent: the car's, an older MG4Link); [on] for Dash's option.
     */
    fun fromLink(pct: Int, linkTrue: Boolean, on: Boolean, t: FloatArray): Int = when {
        on && !linkTrue -> Math.round(toTrue(pct.toFloat(), t))
        !on && linkTrue -> Math.round(toCar(pct.toFloat(), t))
        else -> pct
    }
}
