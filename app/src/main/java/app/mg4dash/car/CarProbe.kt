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
    private val clock = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.US)
    private const val NL = "\n"
    private const val SUMMARY_MS = 30_000L
    /** Two files of this size in turn: only the last megabyte is kept. */
    private const val FILE_BYTES = 512L * 1024
    private var started = false
    private var summaryAt = 0L

    /**
     * One round of reads (from the car card's IO thread, while it is shown): a line for each candidate whose reading
     * changed (type, area, status, value or the exception met), and every 30 s a summary of all. Written to probe.txt in
     * the app's external files folder (adb pull; probe.1.txt the one before: the last megabyte kept), and to the log.
     */
    @Synchronized fun poll(context: android.content.Context) {
        if (!ON) return
        val now = System.currentTimeMillis()
        val t = clock.format(java.util.Date(now))
        val lines = ArrayList<String>()
        val read = IDS.associateWith { CarProps.probeRead(it) }
        if (!started) {
            started = true
            lines += "$t start (${BuildConfig.VERSION_NAME}), ${IDS.size} candidates:"
            for (id in IDS) lines += "$t   0x${Integer.toHexString(id)} " + when {
                !CarProps.declares(id) -> "dropped (unreadable, not in the car's list)"
                CarProps.listed(id) == false -> "kept, not in the app's list"
                CarProps.listed(id) == null -> "kept, list unknown"
                else -> "kept, listed"
            } + " | " + read.getValue(id)
        }
        for ((id, r) in read) if (last.put(id, r) != r && summaryAt != 0L) lines += "$t 0x${Integer.toHexString(id)} $r"
        if (now - summaryAt >= SUMMARY_MS) {
            summaryAt = now
            lines += "$t summary: " + read.entries.joinToString(" | ") { (id, r) -> "${Integer.toHexString(id)} ${r.substringAfter("value=", r)}" }
        }
        if (lines.isEmpty()) return
        lines.forEach { Log.i("CarProbe", it) }
        try {
            val dir = context.getExternalFilesDir(null) ?: return
            val f = java.io.File(dir, "probe.txt")
            if (f.length() > FILE_BYTES) { java.io.File(dir, "probe.1.txt").delete(); f.renameTo(java.io.File(dir, "probe.1.txt")) }
            java.io.File(dir, "probe.txt").appendText(lines.joinToString(NL, postfix = NL))
        } catch (_: Exception) { }
    }
}
