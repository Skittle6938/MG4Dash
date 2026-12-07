package app.mg4dash.car

import app.mg4dash.BuildConfig
import app.mg4dash.system.Log

/**
 * #182, test builds only (a version ending in "-dev"): the hazard lights' property is still to be found (07/12: neither
 * 0x21409326 = 3 nor 0x11400e03 on the MG4). While the car card is shown, its candidates are read four times a second and
 * each change goes to the log ("MG4L.CarProbe"), with the time to the millisecond. Nothing at all in a release.
 */
object CarProbe {
    val ON: Boolean = BuildConfig.VERSION_NAME.endsWith("-dev")

    /** The candidates the car declares (config list, 07/12): the indicator, the lamps' outputs, the light switches. */
    val IDS = intArrayOf(
        0x21409326, 0x21409323, 0x21409327,
        0x2140932b, 0x2140932c, 0x2140932d, 0x2140932e, 0x2140932f,
        0x21209324, 0x21209325, 0x2120931f, 0x21209321, 0x21209322,
    )

    private val last = HashMap<Int, String>()
    private val clock = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)

    /** One round of reads (from the car card's IO thread), a line for each value changed since the last. */
    @Synchronized fun poll() {
        if (!ON) return
        val t = clock.format(java.util.Date())
        for (id in IDS) {
            val v = CarProps.readAny(id)
            if (last.put(id, v) != v) Log.i("CarProbe", "$t 0x${Integer.toHexString(id)} = ${v.ifEmpty { "-" }}")
        }
    }
}
