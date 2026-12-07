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
        write(context, lines)
        if (!wideStarted) { wideStarted = true; startWide(context.applicationContext) }
    }

    @Synchronized private fun write(context: android.content.Context, lines: List<String>) {
        lines.forEach { Log.i("CarProbe", it) }
        try {
            val dir = context.getExternalFilesDir(null) ?: return
            val f = java.io.File(dir, "probe.txt")
            if (f.length() > FILE_BYTES) { java.io.File(dir, "probe.1.txt").delete(); f.renameTo(java.io.File(dir, "probe.1.txt")) }
            java.io.File(dir, "probe.txt").appendText(lines.joinToString(NL, postfix = NL))
        } catch (_: Exception) { }
    }

    // ── The wide probe: every listed integer, boolean and integer-array property, by one listener ──

    private var wideStarted = false
    /** A property changing more than this often in [BUSY_WINDOW_MS], once [BUSY_AFTER_MS] have passed, is set aside. */
    const val BUSY_CHANGES = 20
    const val BUSY_WINDOW_MS = 10_000L
    const val BUSY_AFTER_MS = 10_000L
    /** The wide probe stops by itself after this. */
    const val WIDE_MS = 2 * 3600_000L
    const val SNAPSHOT_MS = 5 * 60_000L
    const val VOLTS_MS = 30_000L

    /** What the wide probe keeps of each property: its last value per area, its recent changes, set aside or not. */
    internal class Wide(val startedAt: Long) {
        val lastValue = HashMap<Long, String>()
        val recent = HashMap<Int, ArrayDeque<Long>>()
        val busy = HashSet<Int>()

        /** The line to write for an event, or null (first value seen, unchanged, or set aside); "busy" once when set aside. */
        fun event(id: Int, area: Int, value: String, now: Long, t: String): String? {
            if (id in busy) return null
            val key = (id.toLong() shl 32) or (area.toLong() and 0xFFFFFFFFL)
            val before = lastValue.put(key, value)
            if (before == null || before == value) return null
            val q = recent.getOrPut(id) { ArrayDeque() }
            q.addLast(now)
            while (q.isNotEmpty() && now - q.first() > BUSY_WINDOW_MS) q.removeFirst()
            if (now - startedAt >= BUSY_AFTER_MS && q.size > BUSY_CHANGES) {
                busy += id
                return "$t 0x${Integer.toHexString(id)} set aside: more than 2 changes a second"
            }
            return "$t 0x${Integer.toHexString(id)} ${typeOf(id)} area=0x${Integer.toHexString(area)} = $value"
        }
    }

    internal fun typeOf(id: Int) = when (id and 0x00FF0000) { 0x00200000 -> "bool"; 0x00400000 -> "int"; 0x00410000 -> "int[]"; else -> "?" }

    internal fun text(v: Any?): String = when (v) {
        is IntArray -> v.contentToString()
        is Array<*> -> v.contentToString()
        null -> "null"
        else -> v.toString()
    }

    private fun startWide(context: android.content.Context) {
        val startedAt = System.currentTimeMillis()
        val wide = Wide(startedAt)
        val pending = ArrayList<String>()
        val refused = ArrayList<String>()
        // The ones the car would not register (07/12: most of SAIC's own, a NullPointerException in its registerListener)
        // are read instead, once a second
        val polled = ArrayList<Int>()
        var stop: (() -> Unit)? = null
        stop = CarProps.listenAll({ id, area, value ->
            val now = System.currentTimeMillis()
            synchronized(pending) {
                wide.event(id, area, text(value), now, clock.format(java.util.Date(now)))?.let { pending += it }
            }
        }, { id, why -> synchronized(refused) { refused += "0x${Integer.toHexString(id)} $why"; if (id != 0) polled += id } })
        val t0 = clock.format(java.util.Date(startedAt))
        write(context, listOf(if (stop == null) "$t0 wide probe: not started (no service or list)"
            else "$t0 wide probe started: every listed int, bool and int[] property (listened to, or read every second when the car refuses), changes only, for 2 h"))
        if (stop == null) return
        // Written once a second, from a background thread; stopped after 2 h. Floats (not listened to): all read at the
        // start and every 5 min, and the 12 V candidates (BAT_VOL and any float between 10 and 16) every 30 s
        Thread({
            var snapAt = 0L; var voltsAt = 0L
            var volts: List<Pair<Int, Int>> = emptyList()
            try {
                while (System.currentTimeMillis() - startedAt < WIDE_MS) {
                    val now = System.currentTimeMillis()
                    if (now - snapAt >= SNAPSHOT_MS) {
                        snapAt = now; voltsAt = now
                        val snap = CarProps.floatSnapshot()
                        val t = clock.format(java.util.Date(now))
                        write(context, listOf("$t floats: ${snap.size} values") + snap.map { (id, area, v) -> "$t   float 0x${Integer.toHexString(id)} area=0x${Integer.toHexString(area)} = $v" })
                        volts = snap.filter { (id, _, v) -> id == CarProps.BAT_VOL || v in 10f..16f }.map { (id, area, _) -> id to area }
                            .ifEmpty { listOf(CarProps.BAT_VOL to 0x1000000) }
                    } else if (now - voltsAt >= VOLTS_MS) {
                        voltsAt = now
                        write(context, listOf("${clock.format(java.util.Date(now))} 12 V candidates: " + volts.joinToString(" | ") { (id, area) ->
                            "0x${Integer.toHexString(id)}/0x${Integer.toHexString(area)} ${CarProps.readFloatArea(id, area)}" }))
                    }
                    val ids = synchronized(refused) { polled.toList() }
                    for (id in ids) {
                        val v = CarProps.readAny(id)
                        if (v.isEmpty()) continue
                        val at = System.currentTimeMillis()
                        synchronized(pending) { wide.event(id, 0, v, at, clock.format(java.util.Date(at)))?.let { pending += "$it (read)" } }
                    }
                    Thread.sleep(1_000)
                    val out = ArrayList<String>()
                    synchronized(refused) { if (refused.isNotEmpty()) { out += "${clock.format(java.util.Date())} not registered: " + refused.joinToString(", "); refused.clear() } }
                    synchronized(pending) { out += pending; pending.clear() }
                    if (out.isNotEmpty()) write(context, out)
                }
            } catch (_: InterruptedException) { }
            stop?.invoke()
            write(context, listOf("${clock.format(java.util.Date())} wide probe stopped after 2 h"))
        }, "CarProbeWide").apply { isDaemon = true }.start()
    }
}
