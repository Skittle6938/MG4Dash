package app.mg4dash.system

import android.content.Context
import java.io.File
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Log: logcat ("MG4L.<area>" tag) + memory buffer of the last 300 lines, viewable in the launcher settings without
 * ADB; and since 03/12, every line kept on disk too (logs/, a file per day, the full date on each line), so the log
 * outlives the car switching off, a restart and a crash: 7 days at most, 20 MB at most ([prune]). A crash's whole
 * stack and Android's own records of MG4Dash's crashes and freezes and of the system's restarts go to logs/crashes/.
 */
object Log {
    private const val PREFIX = "MG4L."
    private const val MAX = 300
    private class Line(val at: Long, val text: String)
    private val buffer = ArrayDeque<Line>(MAX)
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    /** Kept on disk: what is older goes, then the oldest while the whole is bigger (the file being written stays). */
    const val KEEP_MS = 7L * 24 * 3600_000
    const val KEEP_BYTES = 20L * 1024 * 1024
    /** A day's file bigger than this: the next lines go to a new one (so that [prune] can drop the old part). */
    const val FILE_BYTES = 4L * 1024 * 1024
    /** Lines written at least this often; an error at once (the lines before a sudden power cut are kept). */
    const val FLUSH_MS = 10_000L
    /** One crash record (the stack, an entry of Android's DropBox) at most this size. */
    const val RECORD_BYTES = 64 * 1024
    /** Lines waiting for the folder (before [init]): the last ones. */
    private const val EARLY = 2_000

    fun i(tag: String, msg: String) { android.util.Log.i(PREFIX + tag, msg); add("I", tag, msg, null) }
    fun w(tag: String, msg: String) { android.util.Log.w(PREFIX + tag, msg); add("W", tag, msg, null) }
    fun e(tag: String, msg: String, t: Throwable? = null) {
        android.util.Log.e(PREFIX + tag, msg, t)
        add("E", tag, if (t != null) "$msg : ${t.javaClass.simpleName} ${t.message}" else msg, t)
    }

    /**
     * Maintenance mode (06/12): MG4Dash records nothing, its log included. Only errors still reach the file;
     * the other lines stay in memory and in logcat.
     */
    @Volatile var quiet = false

    /**
     * Official releases (06/12): only errors reach the file by default, every line still in memory (the log
     * window) and in logcat. Betas and -dev builds keep the whole log; the setting log_full brings it back.
     */
    @Volatile var diskErrorsOnly = false

    /** The whole log on disk by default: betas and local -dev builds; an official release (no '-') errors only. */
    fun fullByDefault(version: String): Boolean = version.contains('-')

    @Synchronized
    private fun add(level: String, tag: String, msg: String, t: Throwable?) {
        if (quiet && level != "E") return
        if (buffer.size >= MAX) buffer.removeFirst()
        val now = System.currentTimeMillis()
        buffer.addLast(Line(now, "${line(now, level, tag)}  $msg"))
        if (diskErrorsOnly && level != "E") return
        val full = "${stamp(now)} $level/$tag  $msg" + (t?.let { "\n" + stack(it).trimEnd() } ?: "")
        queue.offer(full)
        // Warnings and errors written at once: the writer woken (it takes no lock, so never slows the caller)
        if (level == "E" || level == "W") { urgent.set(true); writerIdle.set(false); writer?.let { java.util.concurrent.locks.LockSupport.unpark(it) } }
        else if (writerIdle.compareAndSet(true, false)) writer?.let { java.util.concurrent.locks.LockSupport.unpark(it) }
        if (dir == null) while (queue.size > EARLY) queue.poll()
    }

    private fun line(at: Long, level: String, tag: String) = synchronized(fmt) { "${fmt.format(Date(at))} $level/$tag" }

    /** Most recent lines first. */
    @Synchronized
    fun snapshot(): List<String> = buffer.reversed().map { it.text }

    /** Most recent lines first, with the radio's lines among ours ([radioLines]). */
    fun snapshot(radio: List<Pair<Long, String>>): List<String> {
        val ours = synchronized(this) { buffer.map { it.at to it.text } }
        val since = ours.firstOrNull()?.first ?: 0L
        // Stable sort: lines of the same millisecond keep their order
        return (ours + radio.filter { it.first >= since }).sortedBy { it.first }.reversed().map { it.second }
    }

    // ── Kept on disk ──

    @Volatile private var dir: File? = null
    private val queue = LinkedBlockingQueue<String>()
    private val urgent = AtomicBoolean(false)
    private val writerIdle = AtomicBoolean(false)
    private val fileLock = Any()
    private var dirty = false
    private var out: Writer? = null
    private var outFile: File? = null
    @Volatile private var writerStarted = false
    @Volatile private var writer: Thread? = null
    @Volatile private var crashInstalled = false

    /** logs/ of the storage readable before the car's unlock too (MG4Dash starts on the boot screen). */
    fun folder(context: Context): File = File(context.createDeviceProtectedStorageContext().filesDir, "logs")
    fun crashFolder(logs: File): File = File(logs, "crashes")

    /**
     * From the app's start, first of all: the folder, the lines said before, a session line, the old files dropped,
     * the writer, the crash record, then what Android recorded since the last time ([DropBox]).
     */
    fun init(context: Context, version: String) {
        // Before the unlock the setting is not readable: the build's default until LauncherApp applies it
        diskErrorsOnly = !fullByDefault(version)
        val d = folder(context)
        synchronized(fileLock) {
            if (dir != d) { closeFile(); dir = d.apply { mkdirs() } }
        }
        crashFolder(d).mkdirs()
        add("I", "Log", "──── MG4Dash $version started ────", null)
        installCrashRecord()
        if (!writerStarted) {
            writerStarted = true
            writer = Thread({ writerLoop() }, "MG4Dash-log").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.also { it.start() }
        }
        Thread({
            try {
                prune(d, System.currentTimeMillis(), currentFile())
                val k = kept(d)
                val crashes = k.count { it.parentFile == crashFolder(d) }
                i("Log", "kept: ${k.size - crashes} log file(s) and $crashes crash record(s), ${k.sumOf { it.length() } / 1024} KB, " +
                    "since ${k.minOfOrNull { it.lastModified() }?.let { stamp(it) } ?: "now"}")
            } catch (_: Throwable) {}
        }, "MG4Dash-log-start").apply { isDaemon = true }.start()
    }

    /**
     * What Android recorded since the last time ([DropBox]), copied into the log folder. Called by the full start only,
     * after the maintenance test (06/12 review: nothing recorded in maintenance mode).
     */
    fun collectDropBox(context: Context) {
        val d = dir ?: return
        Thread({
            try { DropBox.collect(context, d) } catch (e: Throwable) { w("Log", "DropBox: ${e.javaClass.simpleName} ${e.message}") }
        }, "MG4Dash-dropbox").apply { isDaemon = true }.start()
    }

    /**
     * Wakes every [FLUSH_MS], or at once for a warning or an error, and writes what waits. Lines are taken from the queue
     * under [fileLock] only: a line taken outside it could still be on its way to the file when [flush] found the queue
     * empty and returned (08/12: LogOfficialTest now and then missed its last line; a crash record could have too).
     */
    private fun writerLoop() {
        var last = android.os.SystemClock.elapsedRealtime()
        while (true) {
            try {
                if (queue.isEmpty()) {
                    val isDirty = synchronized(fileLock) { dirty }
                    if (!isDirty) {
                        writerIdle.set(true)
                        if (queue.isEmpty()) java.util.concurrent.locks.LockSupport.park()
                        writerIdle.set(false)
                    } else {
                        val waitMs = (FLUSH_MS - (android.os.SystemClock.elapsedRealtime() - last)).coerceIn(1L, FLUSH_MS)
                        java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(waitMs))
                    }
                }
                if (Thread.interrupted()) return
                synchronized(fileLock) {
                    val wasDirty = dirty
                    var wrote = false
                    while (true) {
                        val line = queue.poll() ?: break
                        write(line)
                        wrote = true
                    }
                    if (wrote) dirty = true
                    val now = android.os.SystemClock.elapsedRealtime()
                    val wasUrgent = urgent.getAndSet(false)
                    if (!wasDirty && dirty && !wasUrgent) {
                        last = now
                    }
                    if (dirty && (wasUrgent || now - last >= FLUSH_MS)) {
                        out?.flush()
                        dirty = false
                        last = now
                    }
                }
            } catch (_: Throwable) { closeFile() }
        }
    }

    /** Every line waiting written and on disk now (a crash, the tests). */
    fun flush() = synchronized(fileLock) {
        try {
            while (true) write(queue.poll() ?: break)
            out?.flush()
            dirty = false
        } catch (_: Throwable) { closeFile() }
    }

    /** Under [fileLock]. */
    private fun write(text: String) {
        val d = dir ?: return
        val now = System.currentTimeMillis()
        val f = outFile
        if (f == null || !f.name.startsWith(fileDay(now)) || f.length() >= FILE_BYTES) {
            closeFile()
            val nf = File(d, fileName(now))
            outFile = nf
            out = java.io.BufferedWriter(java.io.OutputStreamWriter(java.io.FileOutputStream(nf, true), Charsets.UTF_8), 16 * 1024)
            // A new file (a new day, or the last one full): the old ones trimmed now, not only at the next start, which
            // can be weeks away on a car that sleeps instead of switching off (#111)
            if (f != null) try { prune(d, now, nf) } catch (_: Throwable) {}
        }
        out!!.write(text); out!!.write("\n")
    }

    private fun closeFile() = synchronized(fileLock) {
        try { out?.close() } catch (_: Throwable) {}
        out = null; outFile = null; dirty = false
    }

    private fun currentFile(): File? = synchronized(fileLock) { outFile }

    /** mg4dash_20261203_185102.log: the day first (a new file each day), sorted by name = by time. */
    internal fun fileName(at: Long) = "mg4dash_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(at)) + ".log"
    private fun fileDay(at: Long) = "mg4dash_" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(at))
    internal fun stamp(at: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(at))
    private fun stack(t: Throwable) = java.io.StringWriter().also { t.printStackTrace(java.io.PrintWriter(it)) }.toString()

    /** The log files and the crash records kept, oldest first. */
    fun kept(logs: File): List<File> = ((logs.listFiles()?.toList() ?: emptyList()) + (crashFolder(logs).listFiles()?.toList() ?: emptyList()))
        .filter { it.isFile && (it.name.endsWith(".log") || it.name.endsWith(".txt")) }

    /**
     * Older than [KEEP_MS] goes, then the oldest while the whole is over [KEEP_BYTES]; [current] (being written) never.
     * Returns what was deleted.
     */
    internal fun prune(logs: File, now: Long, current: File?): List<File> {
        val gone = mutableListOf<File>()
        val files = kept(logs).sortedBy { it.lastModified() }.toMutableList()
        for (f in files.toList()) if (f != current && now - f.lastModified() > KEEP_MS && f.delete()) { gone += f; files -= f }
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= KEEP_BYTES) break
            if (f == current) continue
            val n = f.length()
            if (f.delete()) { gone += f; total -= n }
        }
        return gone
    }

    // ── The last crash ──

    /**
     * The crash's whole stack written to logs/crashes/ and the log flushed, before the process dies (the handlers
     * installed later, the crash guard's, come first and end here). Only once per process.
     */
    private fun installCrashRecord() {
        if (crashInstalled) return
        crashInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try { recordCrash(thread, error, System.currentTimeMillis()) } catch (_: Throwable) {}
            previous?.uncaughtException(thread, error)
        }
    }

    /** Written at once (the process is about to die): the crash's file, and the log with a line pointing to it. */
    internal fun recordCrash(thread: Thread, error: Throwable, at: Long): File? {
        val d = dir ?: return null
        val text = "MG4Dash crashed on ${stamp(at)}, thread \"${thread.name}\"\n\n" + stack(error)
        val f = saveRecord(d, at, "crash", text)
        android.util.Log.e(PREFIX + "Crash", "crash recorded: ${f?.name}")
        add("E", "Crash", "MG4Dash crashed: ${error.javaClass.name}: ${error.message} (whole stack: ${f?.name})", null)
        flush()
        return f
    }

    /** A record in logs/crashes/: crash_20261203_185102_<kind>.txt, cut at [RECORD_BYTES]. */
    internal fun saveRecord(logs: File, at: Long, kind: String, text: String): File? = try {
        val c = crashFolder(logs).apply { mkdirs() }
        var f = File(c, "crash_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(at)) + "_" + kind + ".txt")
        var n = 2
        while (f.exists()) f = File(c, f.name.removeSuffix(".txt").substringBeforeLast("~") + "~${n++}.txt")
        f.writeText(cut(text))
        f.setLastModified(at)
        f
    } catch (_: Throwable) { null }

    internal fun cut(text: String): String =
        if (text.length <= RECORD_BYTES) text else text.substring(0, RECORD_BYTES) + "\n… (cut at ${RECORD_BYTES / 1024} KB)\n"

    // ── Radio Dash's lines ──

    private val LOGCAT = Regex("""^\s*(\d+)\.(\d{3})\d*\s+\d+\s+\d+\s+([VDIWEF])\s+(.+?)\s*: ?(.*)$""")

    /**
     * Radio Dash's lines (and the radio's own on the bands), which only go to logcat: in the window, they say
     * whether a band asked by MG4Dash got there (#80). The car runs MG4Dash as the system, which reads the
     * whole logcat; elsewhere only our own lines come back, and none of them match. Takes a moment: not on
     * the main thread.
     */
    fun radioLines(max: Int = 120): List<Pair<Long, String>> = try {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "epoch"))
        val out = ArrayDeque<Pair<Long, String>>(max)
        p.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { l ->
                val r = radioLine(l) ?: return@forEach
                if (out.size >= max) out.removeFirst()
                out.addLast(r)
            }
        }
        p.destroy()
        out.toList()
    } catch (e: Exception) {
        emptyList()
    }

    /** A logcat line ("-v epoch") of Radio Dash or of the radio on its band or source: time and our line format. */
    internal fun radioLine(l: String): Pair<Long, String>? {
        val (sec, ms, level, tag, msg) = LOGCAT.find(l)?.destructured ?: return null
        if (tag.startsWith(PREFIX) || !radio(tag, msg)) return null
        val at = sec.toLong() * 1000 + ms.toLong()
        return at to "${line(at, level, tag)}  $msg"
    }

    /** Radio Dash, and what the radio says about its band and its source. */
    private fun radio(tag: String, msg: String) = tag == "RadioDash" ||
        tag.contains("radio", ignoreCase = true) && (msg.contains("band", ignoreCase = true) || msg.contains("source", ignoreCase = true))
}
