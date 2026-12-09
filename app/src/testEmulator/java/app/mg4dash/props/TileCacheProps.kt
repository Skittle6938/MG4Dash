package app.mg4dash.props

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import app.mg4dash.map.TileCache
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** D1, D2: the copy down of an old tile cache (auto_vacuum 0). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TileCacheProps {
    @get:Rule val tmp = TemporaryFolder()
    private val day = 86_400_000L

    /** A tile: its size, its download day, the day it was last shown (null: never noted). */
    data class T(val bytes: Int, val day: Long, val seen: Long?)

    private fun cache(dir: File, tiles: List<T>, withSeen: Boolean): File {
        val f = File(dir, "cache.db")
        SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { d ->
            d.execSQL("CREATE TABLE IF NOT EXISTS tiles (key INTEGER , provider TEXT, tile BLOB, expires INTEGER, PRIMARY KEY (key, provider));")
            if (withSeen) d.execSQL("CREATE TABLE IF NOT EXISTS seen (key INTEGER, provider TEXT, day INTEGER, PRIMARY KEY (key, provider))")
            d.beginTransaction()
            tiles.forEachIndexed { i, t ->
                d.insert("tiles", null, ContentValues().apply { put("key", i); put("provider", "Mapnik"); put("tile", ByteArray(t.bytes) { (it + i).toByte() }); put("expires", t.day * day + TileCache.VALID_MS) })
                if (withSeen && t.seen != null) d.insert("seen", null, ContentValues().apply { put("key", i); put("provider", "Mapnik"); put("day", t.seen) })
            }
            d.setTransactionSuccessful(); d.endTransaction()
        }
        return f
    }
    private val tileSets = Arb.list(Arb.bind(Arb.int(100, 5_000), Arb.long(20_000, 20_004), Arb.long(20_000, 20_006)) { b, d, s -> T(b, d, s.takeIf { it <= 20_004 }) }, 1..40)

    /** D1: whatever number of size checks while the map is shown, one copy at most per process (the old file stays until the next start). */
    @Test fun oneCopyAtMostPerProcess() = runBlocking<Unit> {
        checkAll(Props.config(300), tileSets, Arb.int(1, 8)) { tiles, rounds ->
            val dir = tmp.newFolder(); cache(dir, tiles, true)
            var copies = 0
            repeat(rounds) { if (TileCache.copyDue(dir, giveBack = true, autoVacuum = 0L)) { TileCache.copy(dir, keep = Long.MAX_VALUE / 4, free = Long.MAX_VALUE / 2); copies++ } }
            assertTrue("$rounds size checks: $copies copies", copies <= 1)
        }
    }

    /** D1: a later copy cut at any byte (the process dying), the next start keeps a sound database with tiles. */
    @Test fun aCopyCutShortNeverReplacesTheCache() = runBlocking<Unit> {
        checkAll(Props.config(300), tileSets, Arb.int(0, Int.MAX_VALUE), Arb.boolean()) { tiles, cutAt, journal ->
            val dir = tmp.newFolder(); cache(dir, tiles, true)
            // A first copy finished in this run (marked), then a second one, cut short when the process died: its file partly written
            TileCache.copy(dir, keep = Long.MAX_VALUE / 4, free = Long.MAX_VALUE / 2)
            TileCache.beforeMark = { throw IllegalStateException("process gone") }
            try { TileCache.copy(dir, keep = Long.MAX_VALUE / 4, free = Long.MAX_VALUE / 2) } catch (_: IllegalStateException) {} finally { TileCache.beforeMark = null }
            val done = File(dir, "cache.new.db").readBytes()
            File(dir, "cache.new.db").writeBytes(done.copyOf(cutAt % done.size))
            if (journal) File(dir, "cache.new.db-journal").writeBytes(ByteArray(512) { 1 })
            TileCache.swap(dir)
            val ok = try {
                SQLiteDatabase.openDatabase(File(dir, "cache.db").path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
                    val check = d.rawQuery("PRAGMA quick_check", null).use { it.moveToFirst(); it.getString(0) }
                    val n = d.rawQuery("SELECT COUNT(*) FROM tiles", null).use { it.moveToFirst(); it.getInt(0) }
                    check == "ok" && n > 0
                }
            } catch (e: Exception) { false }
            assertTrue("${tiles.size} tiles, copy cut at ${cutAt % done.size}/${done.size} B, journal $journal: the cache after the start is not sound", ok)
        }
    }

    /** D2: the copy holds at most [keep] bytes of tiles (the free room was checked for that much). */
    @Test fun theCopyHoldsAtMostKeep() = runBlocking<Unit> {
        checkAll(Props.config(1_000), tileSets, Arb.boolean(), Arb.int(0, 100)) { tiles, withSeen, share ->
            val dir = tmp.newFolder(); cache(dir, tiles, withSeen)
            val keep = tiles.sumOf { it.bytes }.toLong() * share / 100
            TileCache.copy(dir, keep = keep, free = Long.MAX_VALUE / 2)
            val held = File(dir, "cache.new.db").takeIf { it.exists() }?.let { f ->
                SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY).use { d -> d.rawQuery("SELECT COALESCE(SUM(LENGTH(tile)), 0) FROM tiles", null).use { it.moveToFirst(); it.getLong(0) } }
            } ?: 0L
            assertTrue("${tiles.size} tiles (seen table $withSeen), keep $keep: $held bytes copied", held <= keep)
        }
    }
}
