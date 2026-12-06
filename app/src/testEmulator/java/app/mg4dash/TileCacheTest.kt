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

/** #111: the OSM tile cache at 200 MB at most; a bigger one copied down to its newest tiles, swapped in at the next start. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TileCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    /** osmdroid's table in [dir]: [n] tiles of [bytes] bytes, the first ones expiring first. */
    private fun cache(dir: File, n: Int, bytes: Int): File {
        val f = File(dir, "cache.db")
        SQLiteDatabase.openOrCreateDatabase(f, null).use { d ->
            d.execSQL("CREATE TABLE IF NOT EXISTS tiles (key INTEGER , provider TEXT, tile BLOB, expires INTEGER, PRIMARY KEY (key, provider));")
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

    @Test fun copiedDownToTheNewestThenSwappedInAtTheNextStart() {
        val dir = tmp.newFolder()
        val db = cache(dir, 200, 10_000)
        val before = db.length()
        assertEquals(1_000_000L, TileCache.copy(dir, keep = 1_000_000, free = Long.MAX_VALUE))
        // The map goes on with the old file meanwhile
        assertEquals(200, keys(db).size)
        TileCache.swap(dir)
        val left = keys(db)
        // The tiles expiring last stay: the newest 100
        assertEquals(100, left.size)
        assertEquals(100L, left.first())
        assertTrue("${db.length()} < $before", db.length() < before * 0.6)
        assertFalse(File(dir, "cache.new.db").exists())
    }

    @Test fun aCopyCutShortIsThrownAway() {
        val dir = tmp.newFolder()
        val db = cache(dir, 20, 10_000)
        // The screen cut during the copy: a new file without its mark
        File(dir, "cache.new.db").writeBytes(ByteArray(1000))
        TileCache.swap(dir)
        assertEquals(20, keys(db).size)
        assertFalse(File(dir, "cache.new.db").exists())
    }

    @Test fun withoutRoomTheOldFileGoesAtTheNextStart() {
        val dir = tmp.newFolder()
        val db = cache(dir, 20, 10_000)
        assertEquals(-1L, TileCache.copy(dir, keep = 100_000, free = 0L))
        assertTrue(db.exists())
        TileCache.swap(dir)
        assertFalse(db.exists())
    }

    /** 06/12: a tile downloaded stays valid 30 days, whatever the server's max-age (4 h to 2 days). */
    @Test fun tilesValidThirtyDays() {
        val conf = org.osmdroid.config.Configuration.getInstance()
        TileCache.configure(conf, copying = false)
        val now = 1_000_000_000L
        val expires = org.osmdroid.tileprovider.tilesource.TileSourcePolicy().computeExpirationTime(null, "max-age=15447, stale-while-revalidate=604800", now)
        assertEquals(now + 30L * 86_400_000L, expires)
        assertEquals(TileCache.MAX, conf.tileFileSystemCacheMaxBytes)
    }

    @Test fun underTheMaximumNothingHappens() {
        val dir = tmp.newFolder()
        TileCache.reset()
        java.io.RandomAccessFile(File(dir, "cache.db"), "rw").use { it.setLength(150L * 1024 * 1024) }
        assertFalse(TileCache.prepare(dir))
    }
}
