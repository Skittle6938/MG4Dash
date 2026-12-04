package app.mg4dash.showroom

import app.mg4dash.R

internal enum class TyreStatus(val label: Int?) {
    NORMAL(null),
    WATCH(R.string.vh_tire_watch),
    LOW_PRESSURE(R.string.vh_tire_low),
    SENSOR_WARNING(R.string.vh_tire_check);

    companion object {
        /**
         * The pressure's colour (Vehicle page and home card): [normal] when normal, amber to watch, red on an alert or
         * a sensor fault, darker in the [light] theme.
         */
        fun color(status: TyreStatus, light: Boolean, normal: Int, danger: Int): Int = when (status) {
            NORMAL -> normal
            WATCH -> if (light) 0xFF855300.toInt() else 0xFFFFC070.toInt()
            LOW_PRESSURE, SENSOR_WARNING -> if (light) 0xFFAB2438.toInt() else danger
        }

        private const val WATCH_KPA = 240
        private const val ALERT_KPA = 220

        /** The vehicle's state takes precedence until its warning codes are identified. */
        fun from(pressureKpa: Int?, sensorState: Int?): TyreStatus = when {
            sensorState != null && sensorState != 0 -> SENSOR_WARNING
            pressureKpa == null -> NORMAL
            pressureKpa < ALERT_KPA -> LOW_PRESSURE
            pressureKpa < WATCH_KPA -> WATCH
            else -> NORMAL
        }
    }
}
