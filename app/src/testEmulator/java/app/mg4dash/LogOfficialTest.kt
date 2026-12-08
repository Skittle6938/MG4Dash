package app.mg4dash

import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Official releases write errors only to disk by default (06/12, owner); betas and -dev the whole log; the setting brings it back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LogOfficialTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun onDisk(): String {
        Log.flush()
        return Log.folder(app).listFiles { f -> f.isFile }.orEmpty().joinToString("\n") { it.readText() }
    }

    private fun says(version: String, tag: String): Pair<Boolean, Boolean> {
        Log.init(app, version)
        Log.i("Test", "info $tag"); Log.e("Test", "error $tag")
        val disk = onDisk()
        assertTrue("every line still in the log window", Log.snapshot().any { it.contains("info $tag") })
        assertTrue("errors always on disk", disk.contains("error $tag"))
        return disk.contains("info $tag") to disk.contains("error $tag")
    }

    @After fun back() { Log.diskErrorsOnly = false }

    @Test fun officialErrorsOnly() {
        assertFalse("official release: no info line on disk", says("1.9.0", "official").first)
    }

    @Test fun betaAndDevWhole() {
        assertTrue(says("1.9.1-beta1", "beta").first)
        assertTrue(says("1.9.1-dev", "dev").first)
    }

    /**
     * 08/12: a flush leaves no line behind, the writer thread busy or not. Before, the writer could take a line off the
     * queue just before a flush and write it only after the flush had returned (settingBringsItBack failed now and then).
     */
    @Test fun aFlushLeavesNoLineBehind() {
        Log.init(app, "1.9.1-dev")
        val file = { Log.folder(app).listFiles { f -> f.isFile && f.name.endsWith(".log") }.orEmpty().maxByOrNull { it.name } }
        repeat(400) { n ->
            Log.i("Race", "line $n")
            // Now and then the writer is woken too, as by any warning from another thread
            if (n % 3 == 0) Thread { Log.w("Race", "woken $n") }.start()
            Log.flush()
            assertTrue("line $n on disk right after the flush", file()?.readLines()?.any { it.endsWith("  line $n") } == true)
        }
    }

    /** 08/12: the log off (official release, errors only), info lines never reach the disk, the writer awake or not. */
    @Test fun offNothingWritten() {
        Log.init(app, "1.9.0")
        Log.flush()
        val before = Log.folder(app).listFiles { f -> f.isFile }.orEmpty().associate { it.name to it.length() }
        repeat(50) { Log.i("Off", "info $it") }
        Thread.sleep(Log.FLUSH_MS + 500)
        val after = Log.folder(app).listFiles { f -> f.isFile }.orEmpty().associate { it.name to it.length() }
        assertTrue("nothing written while off: $before → $after", before == after)
    }

    @Test fun settingBringsItBack() {
        Log.init(app, "1.9.0")
        val p = Prefs(app)
        // The default follows the build (-dev locally, official on GitHub's runners), then the user's choice stays
        assertTrue(p.logFull == Log.fullByDefault(BuildConfig.VERSION_NAME))
        p.logFull = false; assertFalse(Prefs(app).logFull)
        // On again as the setting does: the whole log on disk in an official release
        p.logFull = true; Log.diskErrorsOnly = !p.logFull
        Log.i("Test", "info setting on")
        assertTrue(onDisk().contains("info setting on"))
        assertTrue(Log.fullByDefault("2.0.0-beta3")); assertFalse(Log.fullByDefault("2.0.0"))
    }
}
