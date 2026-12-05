package app.mg4dash.climate

import kotlin.math.abs

/**
 * The air's colour on the Climate page and the climate card (#34, 04/12, from mquiambao00): orange when the climate
 * heats, blue when it cools, and neutral when the set point is close to the outside temperature (it then does little
 * either way), or when it is below it with the A/C off (it cannot cool). A hint from the set point and the outside
 * temperature: the car does not give the cabin's.
 */
enum class AirTone { HEAT, COOL, NEUTRAL;

    companion object {
        /** Neutral below this gap (°C) between the set point and outside, coloured above [COLOURED]; between, as before. */
        const val NEUTRAL_BELOW = 3.5f
        const val COLOURED_ABOVE = 4.5f

        /**
         * The tone for the set point [set] and the outside [outside] (°C), the A/C [ac] (null: unknown), [previous]
         * the tone shown (the margin between the two thresholds keeps it: no blinking as the outside moves by tenths).
         * Outside or set point unknown: as before this tone existed (orange above the outside, else blue).
         */
        fun of(set: Float?, outside: Float?, ac: Boolean?, previous: AirTone? = null): AirTone {
            if (set == null || outside == null) return if ((set ?: 0f) > (outside ?: 99f)) HEAT else COOL
            val gap = set - outside
            val coloured = if (gap > 0f) HEAT else COOL
            val tone = when {
                abs(gap) < NEUTRAL_BELOW -> NEUTRAL
                abs(gap) > COLOURED_ABOVE -> coloured
                previous == NEUTRAL -> NEUTRAL
                previous == coloured -> coloured
                else -> if (abs(gap) >= (NEUTRAL_BELOW + COLOURED_ABOVE) / 2f) coloured else NEUTRAL
            }
            // Below the outside with the A/C off: nothing cools the air
            return if (tone == COOL && ac == false) NEUTRAL else tone
        }

        /**
         * The set point compared with the outside (04/12, owner): the one MG4Dash shows, with the calibration [offset]
         * ([app.mg4dash.car.VehicleState.tempOffset]); LO, HI and unknown as the car gives them.
         */
        fun setPoint(t: Float?, offset: Int = app.mg4dash.car.VehicleState.tempOffset,
                     lo: Float = app.mg4dash.car.VehicleState.tempLo, hi: Float = app.mg4dash.car.VehicleState.tempHi): Float? =
            if (t == null || t.isNaN() || t <= 0f || t <= lo || t >= hi) t else t + offset

        /**
         * The tone the colours take: [tone], or always neutral with the climate card's option (04/12, owner; off by
         * default). The mode's word (heating, cooling, ventilation) keeps following [tone].
         */
        fun shown(tone: AirTone, alwaysNeutral: Boolean): AirTone = if (alwaysNeutral) NEUTRAL else tone

        /**
         * The Climate page's set-point bar (#34, 05/12): orange while the air is shown heating, blue cooling; null when
         * it is shown neutral (the option, or close to outside): then the neutral air's colour, like every bar (owner).
         */
        fun barColour(shown: AirTone): Int? = when (shown) {
            HEAT -> app.mg4dash.R.color.accent_heat
            COOL -> app.mg4dash.R.color.accent_cold
            NEUTRAL -> null
        }

        /** The fan bars (page and card): blue as ever, neutral when the air is shown neutral (05/12, owner). */
        fun fanBarNeutral(shown: AirTone?): Boolean = shown == NEUTRAL
    }
}
