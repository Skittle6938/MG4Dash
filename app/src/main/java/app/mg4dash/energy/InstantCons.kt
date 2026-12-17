package app.mg4dash.energy

/**
 * Instant consumption (#224), shown instead of the live power when chosen: battery power ÷ speed, in kWh/100 km,
 * averaged over the last few seconds. From [MIN_KMH] (at a standstill it would be infinite), kept down to [EXIT_KMH]
 * so that a speed wavering around 10 km/h in traffic does not swap it with the power each second: below, null and
 * the power shows as before. Negative while regenerating.
 */
class InstantCons(private val windowMs: Long = WINDOW_MS) {
    private val times = ArrayDeque<Long>()
    private val kws = ArrayDeque<Float>()
    private val speeds = ArrayDeque<Float>()
    /** Shown now: then it stays down to [EXIT_KMH], else it starts only from [MIN_KMH]. */
    private var active = false

    /**
     * One reading at [atMs]: [kw] drawn (negative: recovered), [kmh] the speed. The kWh/100 km over the window (the
     * energy over the distance, not a mean of ratios), or null with no reading, below [MIN_KMH] when not shown yet,
     * below [EXIT_KMH] once shown; leaving starts the window again.
     */
    fun add(atMs: Long, kw: Float?, kmh: Float?): Float? {
        if (kw == null || kmh == null || !kw.isFinite() || !kmh.isFinite() || kmh < (if (active) EXIT_KMH else MIN_KMH)) { clear(); return null }
        times.addLast(atMs); kws.addLast(kw); speeds.addLast(kmh)
        while (times.isNotEmpty() && atMs - times.first() > windowMs) { times.removeFirst(); kws.removeFirst(); speeds.removeFirst() }
        active = true
        return kws.sum() / speeds.sum() * 100f
    }

    fun clear() { times.clear(); kws.clear(); speeds.clear(); active = false }

    companion object {
        /** From this speed the consumption shows instead of the power (km/h). */
        const val MIN_KMH = 10f
        /** Once shown, the power comes back only below this speed (km/h). */
        const val EXIT_KMH = 8f
        /** Averaged over this time (ms). */
        const val WINDOW_MS = 3000L
        private const val KM_PER_MI = 1.609344f

        /** The speed now (km/h): the car's, else a recent GPS speed (old firmwares without the car's, as the energy counts, #19). */
        fun speedNow(): Float? = app.mg4dash.car.CarBridge.state.value.speedKmh ?: app.mg4dash.map.LocationRepo.location.value
            ?.takeIf { it.hasSpeed() && android.os.SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 10_000_000_000L }?.speed?.times(3.6f)

        /** kWh/100 km from [kw] and [kmh]; null below [MIN_KMH]. */
        fun per100(kw: Float, kmh: Float): Float? = if (kmh < MIN_KMH || kmh <= 0f) null else kw / kmh * 100f

        /**
         * The value and its unit as the averages show them: "14.2 kWh/100" (negative while recovering), or in miles
         * "4.4 mi/kWh", with a dash when that has no meaning (recovering or almost nothing drawn).
         */
        fun text(per100: Float, miles: Boolean, locale: java.util.Locale = java.util.Locale.getDefault()): String =
            // No decimal from 100 (accelerating from 10 km/h, recovering slowly): the width of "99.9"
            if (!miles) String.format(locale, if (Math.abs(per100) >= 99.95f) "%.0f kWh/100" else "%.1f kWh/100", per100)
            else if (per100 < 0.5f) "— mi/kWh"
            else String.format(locale, "%.1f mi/kWh", (100f / KM_PER_MI) / per100)
    }
}
