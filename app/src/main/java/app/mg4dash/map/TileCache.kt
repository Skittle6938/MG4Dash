package app.mg4dash.map

import android.database.sqlite.SQLiteDatabase
import app.mg4dash.system.Log
import java.io.File

/**
 * The OSM card's tile cache on /data (#111): 200 MB at most (more would cost mobile data to fetch again), trimmed to
 * 170 MB by osmdroid, the tiles whose download expires first going first. osmdroid's own trim level (500 MB) was
 * above the old 200 MB maximum, so a cache could have grown past it: such a cache is trimmed once at the first start,
 * off the main thread, the oldest tiles first, then compacted (SQLite never gives the room of deleted rows back to the
 * disk by itself). Removed whole only when there is not room enough to compact it.
 */
object TileCache {
    const val MAX = 200L * 1024 * 1024
    const val TRIM = 170L * 1024 * 1024
    private const val TAG = "TileCache"
    @Volatile private var checked = false

    /** Trims [dir]'s tile database when it is over [MAX]: once a run, in the background. True if it was started. */
    @Synchronized fun shrink(dir: File): Boolean {
        if (checked) return false
        checked = true
        val db = File(dir, "cache.db")
        if (db.length() <= MAX) return false
        Thread({ try { trim(db) } catch (e: Throwable) { Log.w(TAG, "trim: ${e.message}") } }, "tile-cache-trim")
            .apply { priority = Thread.MIN_PRIORITY }.start()
        return true
    }

    /**
     * Deletes the tiles of [db] whose expiry comes first until their bytes are under [trimTo], then compacts the file
     * when [free] room allows it (a compaction writes a copy of what is left), else removes the file. Returns the
     * file's size afterwards (0 when removed).
     */
    internal fun trim(db: File, trimTo: Long = TRIM, free: Long = db.parentFile?.usableSpace ?: 0L): Long {
        val before = db.length()
        var deleted = 0
        // null: the database could not be read or was busy (the map's own writer): left as it is, tried again next start
        val compacted: Boolean? = try {
            SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READWRITE).use { d ->
                var total = d.rawQuery("SELECT SUM(LENGTH(tile)) FROM tiles", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
                if (total > trimTo) {
                    val gone = ArrayList<Long>()
                    d.rawQuery("SELECT rowid, LENGTH(tile) FROM tiles ORDER BY expires IS NULL, expires", null).use { c ->
                        while (total > trimTo && c.moveToNext()) { gone += c.getLong(0); total -= c.getLong(1) }
                    }
                    d.beginTransaction()
                    try {
                        gone.chunked(500).forEach { ids -> d.execSQL("DELETE FROM tiles WHERE rowid IN (${ids.joinToString(",")})") }
                        d.setTransactionSuccessful()
                    } finally { d.endTransaction() }
                    deleted = gone.size
                }
                // What is left, written again: needs about that much room
                if (free > total + 20L * 1024 * 1024) { d.execSQL("VACUUM"); true } else false
            }
        } catch (e: Exception) { Log.w(TAG, "tile cache not trimmed: ${e.message}"); null }
        if (compacted == null) return db.length()
        if (!compacted) {
            val gone = listOf("", "-journal", "-wal", "-shm").map { File(db.path + it) }.filter { it.exists() }.all { it.delete() }
            Log.i(TAG, "tile cache of ${before / 1_048_576} MB removed (no room to compact it): $gone")
            return if (db.exists()) db.length() else 0L
        }
        Log.i(TAG, "tile cache trimmed: $deleted tiles, ${before / 1_048_576} → ${db.length() / 1_048_576} MB")
        return db.length()
    }

    @androidx.annotation.VisibleForTesting internal fun reset() { checked = false }
}
