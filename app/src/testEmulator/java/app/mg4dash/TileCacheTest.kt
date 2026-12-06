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

/**
 * #111, 06/12: the OSM tile cache at 200 MB of tiles, the least recently shown going first; the last-shown days written
 * at most once a day per tile; a file far over the limit copied down to the most recently used tiles.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TileCacheTest {
    @get:Rule val tmp = TemporaryFolder()
    private val day = 86_400_000L
    private val today = 20_000L

    /** osmdroid's table in [dir]: [n] tiles of [bytes] bytes, tile i downloaded on day [today] - [n] + i (30-day validity). */
    private fun cache(dir: File, n: Int, bytes: Int): File {
        val f = File(dir, "cache.db")
        SQLiteDatabase.openOrCreateDatabase(f, null).use { d ->
            d.execSQL("CREATE TABLE IF NOT EXISTS tiles (key INTEGER , provider TEXT, tile BLOB, expires INTEGER, PRIMARY KEY (key, provider));")
            d.beginTransaction()
            for (i in 0 until n) d.insert("tiles", null, ContentValues().apply {
                put("key", i); put("provider", "Mapnik"); put("tile", ByteArray(bytes) { (it * 31 + i).toByte() })
                put("expires", (today - n + i) * day + TileCache.VALID_MS)
            })
            d.setTransactionSuccessful(); d.endTransaction()
        }
        return f
    }
    private fun db(f: File) = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READWRITE)
    private fun keys(f: File) = db(f).use { d ->
        d.rawQuery("SELECT key FROM tiles ORDER BY key", null).use { c -> generateSequence { if (c.moveToNext()) c.getLong(0) else null }.toList() }
    }

    @Test fun limitsAndValidity() {
        assertEquals(200L * 1024 * 1024, TileCache.MAX)
        assertTrue(TileCache.TRIM < TileCache.MAX)
        val conf = org.osmdroid.config.Configuration.getInstance()
        TileCache.configure(conf)
        // osmdroid's own trim off for good: it trims by the file's size, which never goes down
        assertTrue(conf.tileFileSystemCacheMaxBytes > 1L shl 50)
        // 30 days whatever the server's max-age
        val now = 1_000_000_000L
        assertEquals(now + 30L * day, org.osmdroid.tileprovider.tilesource.TileSourcePolicy().computeExpirationTime(null, "max-age=15447", now))
    }

    @Test fun theLeastRecentlyShownGoFirstNotTheOldestDownloaded() {
        val f = cache(tmp.newFolder(), 100, 10_000)
        db(f).use { d ->
            // The 10 oldest downloads were shown today, the others never since the update
            TileCache.writeShown(d, (0L until 10L).toList(), today)
            TileCache.trim(d, max = 500_000, trimTo = 400_000)
        }
        val left = keys(f)
        assertEquals(40, left.size)
        // Shown today: kept, although downloaded first
        assertTrue(left.containsAll((0L until 10L).toList()))
        // Then the most recently downloaded of the others
        assertEquals((70L until 100L).toList(), left.filter { it >= 10 })
    }

    @Test fun nothingWrittenForATileAlreadyNotedToday() {
        val f = cache(tmp.newFolder(), 10, 100)
        db(f).use { d ->
            assertEquals(5, TileCache.writeShown(d, (0L until 5L).toList(), today))
            assertEquals(0, TileCache.writeShown(d, (0L until 5L).toList(), today))
            assertEquals(5, TileCache.writeShown(d, (0L until 5L).toList(), today + 1))
        }
        // In memory: a tile drawn again the same day is not queued again
        TileCache.reset()
        repeat(100) { TileCache.shown(7L, today * day + 1000) }
        TileCache.shown(8L, today * day + 2000)
        assertEquals(2, TileCache.pendingCount())
    }

    @Test fun underTheLimitNothingDeleted() {
        val f = cache(tmp.newFolder(), 10, 10_000)
        db(f).use { d -> assertEquals(0L, TileCache.trim(d, max = 200_000, trimTo = 50_000)) }
        assertEquals(10, keys(f).size)
    }

    @Test fun aBigFileCopiedDownToTheMostRecentlyUsed() {
        val dir = tmp.newFolder()
        val f = cache(dir, 200, 10_000)
        db(f).use { d -> TileCache.writeShown(d, listOf(0L, 1L), today) }
        val before = f.length()
        TileCache.copy(dir, keep = 1_000_000, free = Long.MAX_VALUE)
        // The map goes on with the old file meanwhile
        assertEquals(200, keys(f).size)
        TileCache.swap(dir)
        val left = keys(f)
        assertEquals(100, left.size)
        assertTrue("shown today, kept", left.containsAll(listOf(0L, 1L)))
        assertTrue(f.length() < before * 0.6)
        assertFalse(File(dir, "cache.new.db").exists())
    }

    @Test fun aCopyWithoutTheShownTableStillWorks() {
        val dir = tmp.newFolder()
        cache(dir, 50, 10_000)
        TileCache.copy(dir, keep = 200_000, free = Long.MAX_VALUE)
        TileCache.swap(dir)
        assertEquals((30L until 50L).toList(), keys(File(dir, "cache.db")))
    }

    @Test fun aCopyCutShortIsThrownAway() {
        val dir = tmp.newFolder()
        val f = cache(dir, 20, 10_000)
        File(dir, "cache.new.db").writeBytes(ByteArray(1000))
        TileCache.swap(dir)
        assertEquals(20, keys(f).size)
        assertFalse(File(dir, "cache.new.db").exists())
    }

    @Test fun withoutRoomTheOldFileGoesAtTheNextStart() {
        val dir = tmp.newFolder()
        val f = cache(dir, 20, 10_000)
        assertEquals(-1L, TileCache.copy(dir, keep = 100_000, free = 0L))
        TileCache.swap(dir)
        assertFalse(f.exists())
    }
}
