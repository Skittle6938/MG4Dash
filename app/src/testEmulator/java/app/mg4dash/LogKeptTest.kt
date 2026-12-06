package app.mg4dash

import android.content.Context
import android.os.DropBoxManager
import app.mg4dash.settings.LogExport
import app.mg4dash.system.DropBox
import app.mg4dash.system.Log
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.StringWriter

/** The log kept on disk (03/12): what is kept, the crash's stack before the process dies, Android's records, the export. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LogKeptTest {
    @get:Rule val tmp = TemporaryFolder()
    private val app get() = RuntimeEnvironment.getApplication()
    private val day = 24 * 3600_000L

    @org.junit.After fun back() { Log.diskErrorsOnly = false }

    private fun file(dir: File, name: String, bytes: Int, at: Long) = File(dir, name).apply {
        parentFile!!.mkdirs(); writeBytes(ByteArray(bytes) { 'x'.code.toByte() }); setLastModified(at)
    }

    /** Older than 7 days goes, the rest stays; the file being written stays whatever its age. */
    @Test fun keptSevenDays() {
        val now = 100 * day
        val logs = tmp.newFolder("logs")
        val old = file(logs, "mg4dash_a.log", 10, now - 8 * day)
        val oldCrash = file(Log.crashFolder(logs), "crash_a_crash.txt", 10, now - 8 * day)
        val recent = file(logs, "mg4dash_b.log", 10, now - 6 * day)
        val current = file(logs, "mg4dash_c.log", 10, now - 9 * day)
        val gone = Log.prune(logs, now, current)
        assertEquals(setOf(old, oldCrash), gone.toSet())
        assertTrue(recent.exists()); assertTrue("the file being written", current.exists())
    }

    /** Over 20 MB: the oldest go first until it fits; never the file being written. */
    @Test fun keptTwentyMegabytes() {
        val now = 100 * day
        val logs = tmp.newFolder("logs")
        val mb = 1024 * 1024
        val current = file(logs, "mg4dash_1.log", 4 * mb, now - 5 * day)
        val a = file(logs, "mg4dash_2.log", 4 * mb, now - 4 * day)
        val b = file(logs, "mg4dash_3.log", 4 * mb, now - 3 * day)
        val c = file(logs, "mg4dash_4.log", 4 * mb, now - 2 * day)
        val d = file(logs, "mg4dash_5.log", 4 * mb, now - 1 * day)
        val e = file(logs, "mg4dash_6.log", 4 * mb, now)
        val gone = Log.prune(logs, now, current)
        assertEquals("the oldest after the current one", listOf(a), gone)
        assertTrue(current.exists()); listOf(b, c, d, e).forEach { assertTrue(it.exists()) }
        assertTrue(Log.kept(logs).sumOf { it.length() } <= Log.KEEP_BYTES)
        assertTrue("other files left alone", file(logs, "dropbox_seen", 5, 0).let { Log.prune(logs, now, current); it.exists() })
    }

    /** #111: a new file (the last one full) trims the old ones at once, not only at the next start. */
    @Test fun trimmedAtEachNewFile() {
        // The whole log on disk, whatever the build (an official one writes errors only)
        Log.diskErrorsOnly = false
        val logs = Log.folder(app)
        val old = file(logs, "mg4dash_20200101_000000.log", 10, System.currentTimeMillis() - 8 * day)
        val line = "y".repeat(1024)
        repeat((Log.FILE_BYTES / 1024 + 10).toInt()) { Log.i("Test", line); if (it % 500 == 0) Log.flush() }
        Log.flush()
        assertFalse("older than 7 days, gone at the new file", old.exists())
    }

    /** The app started: lines on disk with the full date, the session line, the crash's whole stack written at once. */
    @Test fun linesAndTheCrashOnDisk() {
        // As LauncherApp.onCreate does, in the whole log's mode (a beta): not the build's own, which CI makes official
        val version = "1.9.0-beta1"
        Log.init(app, version)
        val logs = Log.folder(app)
        Log.i("Test", "a kept line")
        Log.flush()
        val text = Log.kept(logs).filter { it.name.endsWith(".log") }.joinToString("") { it.readText() }
        assertTrue(text, Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3} I/Test {2}a kept line""").containsMatchIn(text))
        assertTrue(text.contains("──── MG4Dash $version started ────"))
        val error = IllegalStateException("boom", RuntimeException("deep cause"))
        val f = Log.recordCrash(Thread.currentThread(), error, System.currentTimeMillis())!!
        // Already on disk, without waiting for the writer: the process dies right after
        assertEquals(Log.crashFolder(logs), f.parentFile)
        val rec = f.readText()
        assertTrue(rec.contains("IllegalStateException: boom")); assertTrue(rec.contains("deep cause")); assertTrue(rec.contains("at app.mg4dash"))
        val after = Log.kept(logs).filter { it.name.endsWith(".log") }.joinToString("") { it.readText() }
        assertTrue(after.contains("E/Crash  MG4Dash crashed: java.lang.IllegalStateException: boom (whole stack: ${f.name})"))
    }

    @Test fun recordCut() {
        val logs = tmp.newFolder("logs")
        val f = Log.saveRecord(logs, 0L, "crash", "y".repeat(Log.RECORD_BYTES * 2))!!
        assertTrue(f.length() < Log.RECORD_BYTES + 100)
        val g = Log.saveRecord(logs, 0L, "crash", "second")!!
        assertFalse("a second record of the same second its own file", f == g)
        assertEquals("second", g.readText())
    }

    /** MG4Dash's crashes and freezes, not another app's; the system's restarts; only the new ones; the last time kept. */
    @Test fun androidsRecords() {
        val dbm = app.getSystemService(Context.DROPBOX_SERVICE) as DropBoxManager
        val box = shadowOf(dbm)
        box.addData("system_app_crash", 1_000L, ("Process: app.mg4dash\nFlags: 0x1\n\njava.lang.NullPointerException: x\n\tat app.mg4dash.A").toByteArray())
        box.addData("system_app_crash", 2_000L, ("Process: com.saicmotor.radio\n\njava.lang.Error").toByteArray())
        box.addData("system_app_anr", 3_000L, ("Process: app.mg4dash\nSubject: Input dispatching timed out\n").toByteArray())
        box.addData("SYSTEM_RESTART", 4_000L, ("system restarted").toByteArray())
        box.addData("data_app_crash", 5_000L, ("Process: app.mg4dashfake\n\nnope").toByteArray())
        val got = DropBox.read(dbm, 1_500)
        assertEquals(listOf("system_app_anr" to 3_000L, "SYSTEM_RESTART" to 4_000L), got.map { it.tag to it.at })
        assertEquals(listOf("system_app_crash"), DropBox.read(dbm, 0).filter { it.at == 1_000L }.map { it.tag })
        assertEquals("java.lang.NullPointerException: x", DropBox.firstLine("Process: app.mg4dash\nFlags: 0x1\n\njava.lang.NullPointerException: x"))

        val logs = tmp.newFolder("logs")
        File(logs, "dropbox_seen").writeText("1500")
        DropBox.collect(app, logs, now = 10_000)
        assertEquals("4000", File(logs, "dropbox_seen").readText())
        val recs = Log.crashFolder(logs).listFiles()!!.map { it.name }.sorted()
        assertEquals(2, recs.size)
        assertTrue(recs.any { it.endsWith("_system_app_anr.txt") }); assertTrue(recs.any { it.endsWith("_SYSTEM_RESTART.txt") })
        // Nothing new: nothing more
        DropBox.collect(app, logs, now = 11_000)
        assertEquals(2, Log.crashFolder(logs).listFiles()!!.size)
    }

    /** The report, the crashes newest first, the log kept oldest first, the latest lines oldest first. */
    @Test fun exportContent() {
        val logs = tmp.newFolder("logs")
        val crashes = Log.crashFolder(logs).apply { mkdirs() }
        File(crashes, "crash_20261201_100000_crash.txt").writeText("OLD CRASH")
        File(crashes, "crash_20261203_100000_system_app_anr.txt").writeText("NEW ANR")
        File(logs, "mg4dash_20261202_080000.log").writeText("line of the 2nd\n")
        File(logs, "mg4dash_20261203_080000.log").writeText("line of the 3rd\n")
        val w = StringWriter()
        LogExport.write(w, "Log · MG4Dash 1.8.1", "Firmware: SWI69", crashes.listFiles()!!.toList(),
            logs.listFiles()!!.filter { it.isFile }, listOf("18:03 newest", "18:01 oldest"))
        val t = w.toString()
        val order = listOf("Log · MG4Dash 1.8.1", "Firmware: SWI69", "── Crashes", "NEW ANR", "OLD CRASH", "── Log kept",
            "line of the 2nd", "line of the 3rd", "── Latest lines", "18:01 oldest", "18:03 newest")
        order.zipWithNext().forEach { (a, b) -> assertTrue("$a before $b", t.indexOf(a) in 0 until t.indexOf(b)) }
        val none = StringWriter().also { LogExport.write(it, "h", "r", emptyList(), emptyList(), emptyList()) }.toString()
        assertTrue(none.contains("None."))
    }

    /** Small: as it is; over 20 MB: zipped, the text inside. */
    @Test fun bigExportZipped() {
        val small = tmp.newFile("a.txt").apply { writeText("small") }
        assertEquals(small to "x.txt", LogExport.packed(small, "x.txt"))
        val big = tmp.newFile("b.txt").apply { writeBytes(ByteArray((LogExport.ZIP_BYTES + 10).toInt()) { 'a'.code.toByte() }) }
        val (zip, name) = LogExport.packed(big, "mg4dash_log_1.txt")
        assertEquals("mg4dash_log_1.zip", name)
        assertTrue(zip.length() < 1024 * 1024)
        java.util.zip.ZipFile(zip).use { z -> assertEquals(big.length(), z.getEntry("mg4dash_log_1.txt").size) }
    }
}
