package app.mg4dash.energy

/**
 * Instant consumption (#224), shown instead of the live power when chosen: battery power ÷ speed, in kWh/100 km,
 * averaged over the last few seconds. Only above [MIN_KMH] (at a standstill it would be infinite): below, null and
 * the power shows as before. Negative while regenerating.
 */
class InstantCons(private val windowMs: Long = WINDOW_MS) {
    private val times = ArrayDeque<Long>()
    private val kws = ArrayDeque<Float>()
    private val speeds = ArrayDeque<Float>()

    /**
     * One reading at [atMs]: [kw] drawn (negative: recovered), [kmh] the speed. The kWh/100 km over the window (the
     * energy over the distance, not a mean of ratios), or null below [MIN_KMH] or with no reading; a slow reading
     * starts the window again.
     */
    fun add(atMs: Long, kw: Float?, kmh: Float?): Float? {
        if (kw == null || kmh == null || !kw.isFinite() || !kmh.isFinite() || kmh < MIN_KMH) { clear(); return null }
        times.addLast(atMs); kws.addLast(kw); speeds.addLast(kmh)
        while (times.isNotEmpty() && atMs - times.first() > windowMs) { times.removeFirst(); kws.removeFirst(); speeds.removeFirst() }
        return per100(kws.sum(), speeds.sum())
    }

    fun clear() { times.clear(); kws.clear(); speeds.clear() }

    companion object {
        /** Below this speed the power shows instead (km/h). */
        const val MIN_KMH = 10f
        /** Averaged over this time (ms). */
        const val WINDOW_MS = 3000L
        private const val KM_PER_MI = 1.609344f

        /** kWh/100 km from [kw] and [kmh]; null below [MIN_KMH]. */
        fun per100(kw: Float, kmh: Float): Float? = if (kmh < MIN_KMH || kmh <= 0f) null else kw / kmh * 100f

        /**
         * The value and its unit as the averages show them: "14.2 kWh/100" (negative while recovering), or in miles
         * "4.4 mi/kWh", with a dash when that has no meaning (recovering or almost nothing drawn).
         */
        fun text(per100: Float, miles: Boolean, locale: java.util.Locale = java.util.Locale.getDefault()): String =
            if (!miles) String.format(locale, "%.1f kWh/100", per100)
            else if (per100 < 0.5f) "— mi/kWh"
            else String.format(locale, "%.1f mi/kWh", (100f / KM_PER_MI) / per100)
    }
}
