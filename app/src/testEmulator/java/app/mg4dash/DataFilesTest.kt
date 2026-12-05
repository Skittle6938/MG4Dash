package app.mg4dash

import android.content.Context
import android.os.Looper
import app.mg4dash.system.DataFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** #111: trip and consumption data out of the settings file, written at most every 2 min, at stops, and only when changed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DataFilesTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private fun file(name: String) = c.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val looper get() = shadowOf(Looper.getMainLooper())

    @Before fun clean() {
        listOf("mg4launcher", DataFiles.LIVE, DataFiles.HISTORY).forEach { file(it).edit().clear().commit() }
        DataFiles.resetForTest()
    }

    @Test fun keysAndTheirFile() {
        assertEquals(DataFiles.LIVE, DataFiles.fileOf("em_c_out"))
        assertEquals(DataFiles.LIVE, DataFiles.fileOf("soh_kwh"))
        assertEquals(DataFiles.LIVE, DataFiles.fileOf("ref_low"))
        assertEquals(DataFiles.HISTORY, DataFiles.fileOf("em_months"))
        assertEquals(DataFiles.HISTORY, DataFiles.fileOf("cc_trip"))
        assertEquals(DataFiles.HISTORY, DataFiles.fileOf("trip_cur"))
        assertEquals(DataFiles.HISTORY, DataFiles.fileOf("trip_rd_t"))
        // Settings, and MG4Link's contract, stay
        assertNull(DataFiles.fileOf("cc_stopped"))
        assertNull(DataFiles.fileOf("cap_samples"))
        assertNull(DataFiles.fileOf("theme_mode"))
        assertNull(DataFiles.fileOf("trips_list"))
    }

    @Test fun movedOnceWithoutLoss() {
        file("mg4launcher").edit().putFloat("em_c_out", 12.5f).putString("cc_trip", "1,2,3").putString("trip_log", "a;b")
            .putInt("ref_low", 40).putBoolean("cc_stopped", false).putString("cap_samples", "[]").putInt("theme_mode", 2).commit()
        val live = DataFiles.live(c); val hist = DataFiles.history(c)
        assertEquals(12.5f, live.getFloat("em_c_out", 0f)); assertEquals(40, live.getInt("ref_low", 0))
        assertEquals("1,2,3", hist.getString("cc_trip", null)); assertEquals("a;b", hist.getString("trip_log", null))
        val s = file("mg4launcher")
        assertFalse(s.contains("em_c_out")); assertFalse(s.contains("cc_trip")); assertFalse(s.contains("trip_log")); assertFalse(s.contains("ref_low"))
        assertFalse(s.getBoolean("cc_stopped", true)); assertEquals("[]", s.getString("cap_samples", null)); assertEquals(2, s.getInt("theme_mode", 0))
        // Once: a data key written later to the settings by an old path is not moved again at the next start
        s.edit().putFloat("em_c_out", 1f).commit(); DataFiles.resetForTest(); DataFiles.live(c)
        assertTrue(s.contains("em_c_out"))
    }

    @Test fun nothingWrittenWithoutAChange() {
        file(DataFiles.LIVE).edit().putFloat("em_c_out", 3f).commit()
        val live = DataFiles.live(c); live.takeWrites()
        live.edit().putFloat("em_c_out", 3f).apply()
        assertFalse(live.flush(sync = false))
        // Changed then back: nothing either
        live.edit().putFloat("em_c_out", 4f).apply(); live.edit().putFloat("em_c_out", 3f).apply()
        assertFalse(live.flush(sync = false))
        assertEquals(0, live.takeWrites())
    }

    @Test fun atMostOneWriteEveryTwoMinutes() {
        val live = DataFiles.live(c); live.takeWrites()
        // 12 saves, one every 10 s as the trip in progress
        repeat(11) { i -> live.edit().putFloat("em_c_out", i + 1f).apply(); looper.idleFor(10, TimeUnit.SECONDS) }
        live.edit().putFloat("em_c_out", 12f).apply()
        assertEquals("not yet in the file", 0f, file(DataFiles.LIVE).getFloat("em_c_out", 0f))
        assertEquals("read back from memory", 12f, live.getFloat("em_c_out", 0f))
        looper.idleFor(11, TimeUnit.SECONDS)
        assertEquals(12f, file(DataFiles.LIVE).getFloat("em_c_out", 0f))
        assertEquals(1, live.takeWrites())
        looper.idleFor(5, TimeUnit.MINUTES)
        assertEquals("nothing new: nothing written", 0, live.takeWrites())
    }

    @Test fun commitAndStopsWriteAtOnce() {
        val live = DataFiles.live(c); val hist = DataFiles.history(c)
        live.edit().putFloat("em_c_heat", 1f).apply()
        live.edit().putInt("em_c_km0", 1234).commit()
        assertEquals("a period start, at once, with what came before", 1234, file(DataFiles.LIVE).getInt("em_c_km0", 0))
        assertEquals(1f, file(DataFiles.LIVE).getFloat("em_c_heat", 0f))
        hist.edit().putString("trip_cur", "x").apply(); live.edit().putFloat("em_c_heat", 2f).apply()
        DataFiles.flushAll("test")
        looper.idle()
        assertEquals("x", file(DataFiles.HISTORY).getString("trip_cur", null))
        assertEquals(2f, file(DataFiles.LIVE).getFloat("em_c_heat", 0f))
    }

    @Test fun removalsAndClear() {
        val hist = DataFiles.history(c)
        hist.edit().putString("cc_open", "1").putString("cc_open_d", "2").commit()
        hist.edit().remove("cc_open").apply()
        assertFalse(hist.contains("cc_open")); assertTrue(hist.contains("cc_open_d"))
        assertEquals(setOf("cc_open_d"), hist.all.keys)
        hist.edit().clear().putString("trip_log", "t").apply()
        assertEquals(setOf("trip_log"), hist.all.keys)
        hist.flush(sync = true)
        assertEquals(setOf("trip_log"), file(DataFiles.HISTORY).all.keys)
    }

    @Test fun carStopping() {
        val s = DataFiles.Stops()
        assertFalse("first readings", s.step(true, false, false))
        assertFalse(s.step(true, false, false))
        assertTrue("into P", s.step(true, true, false))
        assertFalse(s.step(true, true, false))
        assertTrue("out of READY", s.step(false, true, false))
        assertFalse("unknown readings never count", s.step(null, null, null))
        assertTrue("plugged in", s.step(false, true, true))
        assertFalse(s.step(true, false, true))
        assertTrue("into P again", s.step(true, true, true))
    }
}
