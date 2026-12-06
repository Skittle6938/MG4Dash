package app.mg4dash.map

import android.database.sqlite.SQLiteDatabase
import app.mg4dash.system.Log
import java.io.File

/**
 * The OSM card's tile cache on /data (#111): 200 MB at most (more would cost mobile data to fetch again), trimmed to
 * 170 MB by osmdroid, the tiles whose download expires first going first.
 *
 * osmdroid's own trim level (500 MB) was above the old 200 MB maximum, so a cache may have grown past it. SQLite never
 * gives the room of deleted rows back, and osmdroid trims by the file's size: trimming that file in place would empty
 * it at every check. Such a cache is copied instead, its newest [TRIM] bytes of tiles into a new file, in the
 * background while the map goes on with the old one (osmdroid's trim held off meanwhile); the copy replaces it at the
 * next start, before the map opens it. A copy cut short (the screen off, the power cut) is thrown away and made again.
 * Without room for the copy, the old file is removed at the next start instead.
 */
object TileCache {
    const val MAX = 200L * 1024 * 1024
    const val TRIM = 170L * 1024 * 1024
    private const val TAG = "TileCache"
    private const val DB = "cache.db"
    private const val NEW = "cache.new.db"
    private const val NEW_OK = "cache.new.ok"
    private const val DROP = "cache.drop"
    /**
     * A tile downloaded stays valid this long, whatever the server says (06/12, owner: 30 days fixed; OSM's server
     * gives 4 h to 2 days, so a daily trip downloaded its tiles again almost every day). Tiles already in the cache keep
     * the expiry they were saved with.
     */
    const val VALID_MS = 30L * 86_400_000L
    @Volatile private var checked = false

    /** osmdroid's cache settings: the size limits (held off while a copy is due) and the tiles' validity. */
    fun configure(conf: org.osmdroid.config.IConfigurationProvider, copying: Boolean) {
        conf.tileFileSystemCacheMaxBytes = if (copying) Long.MAX_VALUE / 4 else MAX
        conf.tileFileSystemCacheTrimBytes = if (copying) Long.MAX_VALUE / 4 else TRIM
        conf.expirationOverrideDuration = VALID_MS
    }
    @Volatile private var due = false

    /**
     * Before osmdroid opens [dir]'s database, once a run: a finished copy put in its place (or the old file removed),
     * then a copy started in the background when the file is over [MAX]. True while that copy is due: osmdroid must not
     * trim the old file meanwhile.
     */
    @Synchronized fun prepare(dir: File): Boolean {
        if (checked) return due
        checked = true
        swap(dir)
        val db = File(dir, DB)
        if (db.length() <= MAX) return false
        due = true
        Thread({ try { copy(dir) } catch (e: Throwable) { Log.w(TAG, "copy: ${e.message}") } }, "tile-cache-copy")
            .apply { priority = Thread.MIN_PRIORITY }.start()
        return true
    }

    private fun files(dir: File, name: String) = listOf("", "-journal", "-wal", "-shm").map { File(dir, name + it) }

    /** What the last run left: the finished copy in place of the old file, or the old file removed. */
    internal fun swap(dir: File) {
        val ok = File(dir, NEW_OK)
        when {
            ok.exists() && File(dir, NEW).exists() -> {
                val before = File(dir, DB).length()
                files(dir, DB).forEach { it.delete() }
                val moved = File(dir, NEW).renameTo(File(dir, DB))
                Log.i(TAG, "tile cache copied in: ${before / 1_048_576} → ${File(dir, DB).length() / 1_048_576} MB ($moved)")
            }
            File(dir, DROP).exists() -> {
                Log.i(TAG, "tile cache of ${File(dir, DB).length() / 1_048_576} MB removed (no room to copy it)")
                files(dir, DB).forEach { it.delete() }
            }
        }
        // A copy cut short, or what is left of the above
        files(dir, NEW).forEach { it.delete() }
        ok.delete(); File(dir, DROP).delete()
    }

    /**
     * The newest tiles of [dir]'s database, [keep] bytes at most, copied into a new file marked finished; when [free]
     * room does not allow the copy, the old file is marked to be removed instead. Returns the bytes copied, or -1.
     */
    internal fun copy(dir: File, keep: Long = TRIM, free: Long = dir.usableSpace): Long {
        val db = File(dir, DB)
        val out = File(dir, NEW)
        files(dir, NEW).forEach { it.delete() }
        if (free < keep + 50L * 1024 * 1024) {
            File(dir, DROP).createNewFile()
            Log.w(TAG, "no room to copy the tile cache (${free / 1_048_576} MB free): removed at the next start")
            return -1
        }
        var copied = 0L
        SQLiteDatabase.openOrCreateDatabase(out, null).use { n ->
            // osmdroid's own table (SqlTileWriter); it makes its index itself
            n.execSQL("CREATE TABLE IF NOT EXISTS tiles (key INTEGER , provider TEXT, tile BLOB, expires INTEGER, PRIMARY KEY (key, provider));")
            n.execSQL("ATTACH DATABASE ? AS old", arrayOf(db.path))
            // The expiry from which the newest tiles fit in [keep]
            var total = 0L
            var cutoff = Long.MIN_VALUE
            n.rawQuery("SELECT expires, LENGTH(tile) FROM old.tiles WHERE expires IS NOT NULL ORDER BY expires DESC", null).use { c ->
                while (c.moveToNext()) {
                    val len = c.getLong(1)
                    if (total + len > keep) break
                    total += len; cutoff = c.getLong(0)
                }
            }
            if (total > 0) n.execSQL("INSERT INTO tiles SELECT key, provider, tile, expires FROM old.tiles WHERE expires >= ?", arrayOf<Any>(cutoff))
            copied = total
            n.execSQL("DETACH DATABASE old")
        }
        File(dir, NEW_OK).createNewFile()
        Log.i(TAG, "tile cache of ${db.length() / 1_048_576} MB copied down to ${out.length() / 1_048_576} MB, in place at the next start")
        return copied
    }

    @androidx.annotation.VisibleForTesting internal fun reset() { checked = false; due = false }
}
