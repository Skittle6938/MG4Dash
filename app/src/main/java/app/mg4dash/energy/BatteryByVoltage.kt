package app.mg4dash.energy

/**
 * The battery told from the pack voltage at rest, while nothing is known about it (10/12/2026, from the real readings
 * of the compatibility reports): the 51 kWh LFP stays from 341 to 352 V whatever its charge (flat curve); the NMC
 * packs climb with it, from 369.5 V at 14 %; at the same charge the 77 kWh reads 16 to 18 V above the 64 kWh.
 * Readings at rest only, never while charging. Decided once; only a hand choice replaces it.
 */
object BatteryByVoltage {
    /** NMC, size not told by this reading. */
    const val NMC = 1

    /** The 64 kWh's curve at rest (charge %, pack V), from the reports. */
    private val CURVE_64 = listOf(
        14.4f to 369.5f, 31.5f to 376.0f, 38.8f to 378.5f, 45.7f to 380.5f, 52.8f to 384.8f, 57.9f to 389.5f,
        61.7f to 393.5f, 64.5f to 395.5f, 68.0f to 400.0f, 70.7f to 403.5f, 74.8f to 408.5f, 78.1f to 412.0f,
        79.9f to 414.3f, 89.5f to 424.8f, 93.3f to 433.5f)

    /** The 64 kWh's voltage at [soc], linear between the points (ends kept). */
    internal fun curve64(soc: Float): Float {
        if (soc <= CURVE_64.first().first) return CURVE_64.first().second
        for (k in 1 until CURVE_64.size) {
            val (s1, v1) = CURVE_64[k - 1]; val (s2, v2) = CURVE_64[k]
            if (soc <= s2) return v1 + (soc - s1) / (s2 - s1) * (v2 - v1)
        }
        return CURVE_64.last().second
    }

    /**
     * One reading: 51, 64, 77, [NMC] or null (nothing told). [soc] %, [volts] pack voltage, [amps] pack current,
     * [charging] the car's charge status, [chargeState] 0x2140f409 (not 0: ignored; unreadable: the charge status
     * and the current limits are trusted). The car's invalid markers (82.3, 511.5, not finite) tell nothing, nor a
     * voltage outside 300-460 V.
     */
    fun judge(soc: Float?, volts: Float?, amps: Float?, charging: Boolean, chargeState: Int? = 0): Int? {
        if (charging || (chargeState != null && chargeState != 0)) return null
        if (!valid(soc) || !valid(volts) || !valid(amps)) return null
        soc!!; volts!!; amps!!
        if (volts !in 300f..460f) return null
        if (soc !in 15f..90f || Math.abs(amps) >= 30f) return null
        // The 51 is decided for good: under 10 A only, a cold pack's sag under load could pass a 64 below 358 V
        if (volts < 358f) return if (Math.abs(amps) < 10f) 51 else null
        if (volts < 364f) return null
        if (soc !in 70f..85f || Math.abs(amps) >= 10f) return NMC
        val d = gap(soc, volts)
        return when {
            d in -8f..6f -> 64
            d in 11f..25f -> 77
            else -> NMC   // between, or a pack unlike ours: no size
        }
    }

    /** The gap to the 64 kWh's curve, in V. */
    fun gap(soc: Float, volts: Float): Float = volts - curve64(soc)

    private fun valid(v: Float?) = v != null && v.isFinite() && v != 82.3f && v != 511.5f

    /**
     * Readings made sure of, decided once. A size (51, 64 or 77) needs [AGREE] readings in a row giving it, each
     * [GAP_MS] at least after the one before; a different size starts again from it, and so does an NMC reading
     * after 51s (an NMC reading tells no size, so it doesn't break a run of 64 or 77). "NMC" alone needs [AGREE]
     * readings of 364 V or more in a row (NMC, 64 and 77 count together; a 51 starts again). Ignored readings break
     * nothing. [nmcKnown]: the NMC already kept on an earlier run.
     */
    class Probe(nmcKnown: Boolean = false) {
        private var value: Int? = null
        private var count = 0
        private var nmcCount = 0
        private var lastAt = Long.MIN_VALUE / 2
        var readings = 0; private set
        var nmc = nmcKnown; private set
        var decided: Int? = null; private set

        val done get() = decided != null
        fun due(now: Long) = !done && now - lastAt >= GAP_MS

        /** The run in progress, for the report: "64 x2", or "none". */
        val series get() = value?.let { "$it x$count" } ?: "none"

        /**
         * One judged reading at [now]: the size when it is decided (once), [NMC] when NMC is made sure of (once, and
         * only when no size is decided by the same reading), else null.
         */
        fun step(now: Long, judged: Int?): Int? {
            if (done) return null
            lastAt = now; readings++
            if (judged != 51 && judged != 64 && judged != 77 && judged != NMC) return null
            var nmcNow = false
            if (judged == 51) nmcCount = 0
            else if (++nmcCount >= AGREE && !nmc) { nmc = true; nmcNow = true }
            if (judged == NMC) {
                if (value == 51) { value = null; count = 0 }
                return if (nmcNow) NMC else null
            }
            if (judged != value) { value = judged; count = 1 }
            else if (++count >= AGREE) { decided = judged; return judged }
            return if (nmcNow) NMC else null
        }

        companion object {
            const val AGREE = 3
            const val GAP_MS = 20_000L
        }
    }

    /** Before a decision: 64 for an NMC kept when the firmware's default is the 51, else the default. */
    fun meanwhile(sawNmc: Boolean, fallback: Int): Int = if (sawNmc && fallback == 51) 64 else fallback
}

/**
 * The battery shared with MG4Link in Settings.Global [KEY]: "<51|64|77>;<auto|manual>;<dash|link>", with ";old" at the
 * end for a hand choice taken over from an older version. Read leniently, written strictly; badly formed = unreadable.
 */
object SharedBattery {
    const val KEY = "mg4_battery"

    data class Entry(val kwh: Int, val manual: Boolean, val byLink: Boolean, val old: Boolean = false) {
        override fun toString() = "$kwh;${if (manual) "manual" else "auto"};${if (byLink) "link" else "dash"}" + if (old) ";old" else ""
    }

    /** Read leniently (spaces and case ignored, fields after the third ignored but "old"); [Entry.toString] writes strictly. */
    fun parse(s: String?): Entry? {
        val f = s?.split(';')?.map { it.trim().lowercase(java.util.Locale.ROOT) } ?: return null
        if (f.size < 3) return null
        val kwh = f[0].toIntOrNull()?.takeIf { it == 51 || it == 64 || it == 77 } ?: return null
        val manual = when (f[1]) { "manual" -> true; "auto" -> false; else -> return null }
        val byLink = when (f[2]) { "link" -> true; "dash" -> false; else -> return null }
        return Entry(kwh, manual, byLink, "old" in f.drop(3))
    }

    /** The key as read: present ([entry]), absent (read, no value or blank) or unreadable (failed, or badly formed). */
    sealed class Read {
        data class Present(val entry: Entry) : Read()
        object Absent : Read()
        object Unreadable : Read()
    }

    fun read(raw: String?, failed: Boolean): Read = when {
        failed -> Read.Unreadable
        raw.isNullOrBlank() -> Read.Absent
        else -> parse(raw)?.let { Read.Present(it) } ?: Read.Unreadable
    }

    /**
     * The battery used. The shared key rules as soon as it can be read: present = its value (auto or manual);
     * absent = Dash's hand choice, unless Dash still holds a copy (a reset, not yet followed: [meanwhile]);
     * unreadable = Dash's copy, else its hand choice, else [meanwhile].
     */
    fun used(key: Read, copy: Entry?, chosen: Int?, meanwhile: Int): Int = when (key) {
        is Read.Present -> key.entry.kwh
        Read.Absent -> if (copy != null) meanwhile else chosen ?: meanwhile
        Read.Unreadable -> copy?.kwh ?: chosen ?: meanwhile
    }

    /** The voltage is probed only when the key is read absent and Dash knows nothing (no copy, no hand choice). */
    fun mayDetect(key: Read, copy: Entry?, chosen: Int?): Boolean = key == Read.Absent && copy == null && chosen == null

    /** What following the key does to Dash's own settings. */
    data class Follow(val copy: Entry?, val chosen: Int?, val clearChosen: Boolean)

    /**
     * Following the key: present manual = copy and hand choice set to it; present auto = copy set, an older hand
     * choice dropped (only once [takenOver]); absent with a copy = a reset ("Auto" in MG4Link): copy and hand choice
     * cleared, detection allowed again; absent without copy, or unreadable: nothing (null).
     */
    fun follow(key: Read, copy: Entry?, takenOver: Boolean): Follow? = when (key) {
        is Read.Present -> if (key.entry.manual) Follow(key.entry, key.entry.kwh, false)
            else Follow(key.entry, null, takenOver)
        Read.Absent -> if (copy != null) Follow(null, null, true) else null
        Read.Unreadable -> null
    }

    /** Once, at this version's first start: the older hand choice [chosen] to write as "…;manual;dash;old", else null. */
    fun takeOver(chosen: Int?, key: Entry?): Entry? {
        if (chosen == null || (key != null && key.manual && !key.old)) return null
        return Entry(chosen, manual = true, byLink = false, old = true)
    }
}
