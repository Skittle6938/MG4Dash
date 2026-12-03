package app.mg4dash.settings

import java.io.File
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The log written to the USB stick (#36, Settings › System › Log): a text file to attach to an issue, the
 * Compatibility report at the top, then (03/12) the crashes and Android's records, newest first, the whole log kept
 * on disk (7 days at most), oldest first, and last the latest lines with Radio Dash's among them.
 */
object LogExport {
    /** Bigger than this, the file goes zipped (GitHub takes 25 MB at most). */
    const val ZIP_BYTES = 20L * 1024 * 1024

    /** mg4dash_log_YYYYMMDD_HHMM.txt */
    fun fileName(now: Long): String = "mg4dash_log_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(now)) + ".txt"

    /** [lines] as shown, newest first: written oldest first, after the [header] and the [report]. */
    fun text(header: String, report: String, lines: List<String>): String = buildString {
        append(header).append("\n\n")
        append(report.trimEnd()).append("\n\n")
        append("── Log ──\n")
        lines.asReversed().forEach { append(it).append('\n') }
    }

    /**
     * The whole export into [w]: [header], [report], the [records] (crash files, newest first), the [kept] log files
     * (oldest first) and the [latest] lines (as shown, newest first: written oldest first).
     */
    fun write(w: Writer, header: String, report: String, records: List<File>, kept: List<File>, latest: List<String>) {
        w.append(header).append("\n\n")
        w.append(report.trimEnd()).append("\n\n")
        w.append("── Crashes, freezes and system restarts (7 days at most, newest first) ──\n")
        val recs = records.sortedByDescending { it.name }
        if (recs.isEmpty()) w.append("None.\n")
        for (f in recs) {
            w.append("\n▶ ").append(f.name).append('\n')
            f.bufferedReader().use { it.copyTo(w) }
            w.append('\n')
        }
        val logs = kept.sortedBy { it.name }
        w.append("\n── Log kept (7 days at most, oldest first)")
        if (logs.isNotEmpty()) w.append(": ").append(logs.first().name).append(" → ").append(logs.last().name)
        w.append(" ──\n")
        for (f in logs) f.bufferedReader().use { it.copyTo(w) }
        w.append("\n── Latest lines, with Radio Dash's ──\n")
        latest.asReversed().forEach { w.append(it).append('\n') }
    }

    /** [txt] as it is, or zipped (.zip, the text inside) when bigger than [ZIP_BYTES]: the file to copy and its name. */
    fun packed(txt: File, name: String): Pair<File, String> {
        if (txt.length() <= ZIP_BYTES) return txt to name
        val zip = File(txt.parentFile, txt.name + ".zip")
        ZipOutputStream(zip.outputStream().buffered()).use { z ->
            z.putNextEntry(ZipEntry(name)); txt.inputStream().use { it.copyTo(z) }; z.closeEntry()
        }
        return zip to name.removeSuffix(".txt") + ".zip"
    }
}
