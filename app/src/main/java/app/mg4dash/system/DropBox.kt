package app.mg4dash.system

import android.content.Context
import android.os.DropBoxManager
import java.io.File

/**
 * What Android itself recorded (03/12), as it does for every app: MG4Dash's crashes and freezes (ANR), and the
 * system's own restarts (for Radio Dash #6). Read at each start from the entries newer than the last one read
 * (logs/dropbox_seen), each kept as a record in logs/crashes/ with a line in the log. MG4Dash is the system on the
 * car: it may read them (READ_LOGS); elsewhere Android refuses, and nothing is read.
 */
object DropBox {
    /** MG4Dash's own: only the entries of its process (MG4Dash or its rescue app). */
    val APP_TAGS = listOf("system_app_crash", "system_app_anr", "system_app_native_crash",
        "data_app_crash", "data_app_anr", "data_app_native_crash")
    /** The whole system's: every entry. */
    val SYSTEM_TAGS = listOf("system_server_crash", "system_server_watchdog", "system_server_anr",
        "SYSTEM_TOMBSTONE", "SYSTEM_RESTART", "SYSTEM_LAST_KMSG")
    /** The first time: what Android kept of the last 7 days. */
    private const val FIRST_MS = Log.KEEP_MS
    private const val SEEN = "dropbox_seen"

    data class Entry(val tag: String, val at: Long, val text: String)

    /** The entries to keep among those after [since], oldest first. */
    fun read(dbm: DropBoxManager, since: Long): List<Entry> {
        val all = mutableListOf<Entry>()
        for (tag in APP_TAGS + SYSTEM_TAGS) {
            var t = since
            while (true) {
                val e = dbm.getNextEntry(tag, t) ?: break
                t = e.timeMillis
                val text = try { e.getText(Log.RECORD_BYTES + 1) ?: "" } finally { e.close() }
                if (wanted(tag, text)) all += Entry(tag, t, text)
            }
        }
        return all.sortedBy { it.at }
    }

    /** A system entry always; an app's only when it is MG4Dash's ("Process: app.mg4dash" at the top). */
    internal fun wanted(tag: String, text: String): Boolean = tag in SYSTEM_TAGS ||
        tag in APP_TAGS && Regex("""^Process: app\.mg4dash(\.\w+)?\s*$""", RegexOption.MULTILINE).containsMatchIn(text.take(2_000))

    /** Off the main thread: the new entries saved, the time of the last one remembered. */
    fun collect(context: Context, logs: File, now: Long = System.currentTimeMillis()) {
        val dbm = context.getSystemService(Context.DROPBOX_SERVICE) as? DropBoxManager ?: return
        val seenFile = File(logs, SEEN)
        val since = seenFile.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: (now - FIRST_MS)
        val entries = try { read(dbm, since) } catch (e: SecurityException) {
            Log.w("DropBox", "Android's records not readable: ${e.message}"); return
        }
        for (e in entries) {
            val f = Log.saveRecord(logs, e.at, e.tag, "Android's record \"${e.tag}\" of ${Log.stamp(e.at)}\n\n" + e.text)
            Log.w("DropBox", "${e.tag} of ${Log.stamp(e.at)}: ${firstLine(e.text)} (${f?.name})")
        }
        if (entries.isNotEmpty() || !seenFile.isFile) {
            val last = entries.maxOfOrNull { it.at } ?: since
            seenFile.writeText(maxOf(last, since).toString())
        }
        Log.i("DropBox", "${entries.size} new record(s) of Android since ${Log.stamp(since)}")
    }

    /** What the entry is about, on one line: its exception or its reason. */
    internal fun firstLine(text: String): String = text.lineSequence().map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !Regex("""^(Process|PID|Flags|Package|Foreground|Build|Activity|Subject|Parent|Process-Runtime|Loaded-?\w*|Time|Uid|Cmdline|Abort message)\b.*""").matches(it) }
        ?.take(160) ?: ""
}
