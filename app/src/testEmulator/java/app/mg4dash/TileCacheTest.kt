package app.mg4dash

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import app.mg4dash.map.TileCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** #111: the OSM tile cache at 200 MB at most; a bigger one trimmed once, oldest tiles first, then compacted. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TileCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    /** osmdroid's table: [n] tiles of [bytes] bytes, the first ones expiring first. */
    private fun cache(n: Int, bytes: Int): File {
        val f = File(tmp.newFolder(), "cache.db")
        SQLiteDatabase.openOrCreateDatabase(f, null).use { d ->
            d.execSQL("CREATE TABLE tiles (key INTEGER, provider TEXT, tile BLOB, expires INTEGER, PRIMARY KEY (key, provider))")
            d.beginTransaction()
            for (i in 0 until n) d.insert("tiles", null, ContentValues().apply {
                put("key", i); put("provider", "Mapnik"); put("tile", ByteArray(bytes) { (it * 31 + i).toByte() }); put("expires", 1_000L + i)
            })
            d.setTransactionSuccessful(); d.endTransaction()
        }
        return f
    }
    private fun keys(f: File) = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
        d.rawQuery("SELECT key FROM tiles ORDER BY key", null).use { c -> generateSequence { if (c.moveToNext()) c.getLong(0) else null }.toList() }
    }

    @Test fun limits() {
        assertEquals(200L * 1024 * 1024, TileCache.MAX)
        // Under the maximum, or osmdroid never trims
        assertTrue(TileCache.TRIM < TileCache.MAX)
    }

    @Test fun trimmedOldestFirstThenCompacted() {
        val f = cache(200, 10_000)
        val before = f.length()
        val after = TileCache.trim(f, trimTo = 1_000_000, free = Long.MAX_VALUE)
        val left = keys(f)
        // The tiles expiring first are gone, the newest 100 stay
        assertEquals(100, left.size)
        assertEquals(100L, left.first())
        // The file itself got smaller (no data to download again for what stays)
        assertTrue("$before → $after", after < before * 0.6)
    }

    @Test fun removedOnlyWithoutRoomToCompact() {
        val f = cache(50, 10_000)
        assertEquals(0L, TileCache.trim(f, trimTo = 100_000, free = 0L))
        assertFalse(f.exists())
    }

    @Test fun underTheMaximumNothingHappens() {
        val dir = tmp.newFolder()
        TileCache.reset()
        java.io.RandomAccessFile(File(dir, "cache.db"), "rw").use { it.setLength(150L * 1024 * 1024) }
        assertFalse(TileCache.shrink(dir))
    }
}
