package app.mg4dash.map

import android.database.sqlite.SQLiteDatabase
import app.mg4dash.system.Log
import java.io.File

/**
 * The OSM card's tile cache on /data (#111, owner 06/12): 200 MB of tiles at most, and over that the tiles not shown for
 * the longest time go first (not the oldest downloaded), down to 170 MB. Each tile downloaded stays valid 30 days.
 *
 * - The day each tile was last shown goes in a small table of its own ([SEEN], beside osmdroid's), from the tiles the
 *   map draws: kept in memory, written at most every 10 minutes and when the car stops, at most once a day per tile.
 *   A tile never noted (a cache from before) counts from its estimated download day, so after any tile shown since.
 * - The size is the tiles' own bytes, checked once a day: over [MAX], the least recently shown are deleted in place
 *   down to [TRIM]. SQLite keeps the file's size and reuses the room freed, so the file stays about [MAX].
 * - osmdroid's own trim is off for good: it trims by the file's size, which never goes down, and would empty the cache
 *   bit by bit at each check.
 * - A file far over the limit (the old setting let it grow to 500 MB) is copied down, its most recently shown [TRIM]
 *   bytes into a new file, in the background; the copy replaces it at the next start, before the map opens it. A copy
 *   cut short is thrown away and made again; without room for it, the old file is removed at the next start.
 */
object TileCache {
    const val MAX = 200L * 1024 * 1024
    const val TRIM = 170L * 1024 * 1024
    /** A file this big gives its room back by a copy at the start (the tiles under [MAX], the rest free pages). */
    const val FILE_MAX = MAX + 50L * 1024 * 1024
    /**
     * A tile downloaded stays valid this long, whatever the server says (06/12, owner: 30 days fixed; OSM's server
     * gives 4 h to 2 days, so a daily trip downloaded its tiles again almost every day). Tiles already in the cache keep
     * the expiry they were saved with.
     */
    const val VALID_MS = 30L * 86_400_000L
    /** The last-shown days written at most this often (and when the car stops). */
    const val FLUSH_MS = 10 * 60_000L
    private const val DAY_MS = 86_400_000L
    private const val TAG = "TileCache"
    private const val DB = "cache.db"
    private const val NEW = "cache.new.db"
    private const val NEW_OK = "cache.new.ok"
    private const val DROP = "cache.drop"
    private const val SEEN = "seen"
    /** The tiles' provider in osmdroid's table: the map's only source. */
    private val PROVIDER get() = org.osmdroid.tileprovider.tilesource.TileSourceFactory.MAPNIK.name()

    /** A tile's last day of use: when it was last shown, else its estimated download day (its expiry less its validity). */
    private const val LAST_USE = "COALESCE(s.day, t.expires / $DAY_MS - ${VALID_MS / DAY_MS})"

    @Volatile private var checked = false
    @Volatile private var dir: File? = null

    /** osmdroid's cache settings: its own trim off for good (see above), and the tiles' validity. */
    fun configure(conf: org.osmdroid.config.IConfigurationProvider) {
        conf.tileFileSystemCacheMaxBytes = Long.MAX_VALUE / 4
        conf.tileFileSystemCacheTrimBytes = Long.MAX_VALUE / 4
        conf.expirationOverrideDuration = VALID_MS
    }

    /**
     * Before osmdroid opens [dir]'s database, once a run: a finished copy put in its place (or the old file removed),
     * a copy started in the background when the file is over [FILE_MAX], then the last-shown days and the daily check.
     */
    @Synchronized fun prepare(dir: File) {
        if (checked) return
        checked = true
        this.dir = dir
        swap(dir)
        if (File(dir, DB).length() > FILE_MAX) worker.post { try { copy(dir) } catch (e: Throwable) { Log.w(TAG, "copy: ${e.message}") } }
        worker.postDelayed(tick, 60_000L)
    }

    // ── The last day each tile was shown ──

    private val worker by lazy { android.os.Handler(android.os.HandlerThread("tile-cache", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply { start() }.looper) }
    private val lock = Any()
    private var today = -1L
    /** Tiles shown today (none written again today), and those not written yet. */
    private val shownToday = HashSet<Long>()
    private val pending = HashSet<Long>()
    private var checkedDay = -1L

    /** A tile drawn on the map (main thread, each frame): nothing but a set when it is already noted today. */
    fun shown(index: Long, now: Long = System.currentTimeMillis()) {
        val d = now / DAY_MS
        synchronized(lock) {
            if (d != today) { today = d; shownToday.clear() }
            if (shownToday.add(index)) pending += index
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            flushNow()
            dailyCheck()
            worker.postDelayed(this, FLUSH_MS)
        }
    }

    /** The car stopping, MG4Dash going away: the days noted written now (off the caller's thread). */
    fun flush() { if (dir != null) worker.post { flushNow() } }

    private fun open(): SQLiteDatabase? {
        val f = dir?.let { File(it, DB) }?.takeIf { it.exists() } ?: return null
        return try { SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READWRITE) } catch (e: Exception) { Log.w(TAG, "open: ${e.message}"); null }
    }

    private fun flushNow() {
        val (keys, day) = synchronized(lock) { if (pending.isEmpty()) return; pending.toList().also { pending.clear() } to today }
        open()?.use { d -> try { writeShown(d, keys, day) } catch (e: Exception) { Log.w(TAG, "shown: ${e.message}") } }
    }

    /**
     * [keys] shown on [day], in one transaction; nothing written for a tile already noted that day (Android 9's SQLite
     * has no upsert: an insert ignored when there, then an update only when older). Returns the rows changed.
     */
    internal fun writeShown(d: SQLiteDatabase, keys: Collection<Long>, day: Long): Int {
        d.execSQL("CREATE TABLE IF NOT EXISTS $SEEN (key INTEGER, provider TEXT, day INTEGER, PRIMARY KEY (key, provider))")
        var changed = 0
        val provider = PROVIDER
        d.beginTransaction()
        try {
            val ins = d.compileStatement("INSERT OR IGNORE INTO $SEEN (key, provider, day) VALUES (?, ?, ?)")
            val upd = d.compileStatement("UPDATE $SEEN SET day = ? WHERE key = ? AND provider = ? AND day < ?")
            for (k in keys) {
                ins.bindLong(1, k); ins.bindString(2, provider); ins.bindLong(3, day)
                if (ins.executeInsert() != -1L) { changed++; continue }
                upd.bindLong(1, day); upd.bindLong(2, k); upd.bindString(3, provider); upd.bindLong(4, day)
                changed += upd.executeUpdateDelete()
            }
            d.setTransactionSuccessful()
        } finally { d.endTransaction() }
        return changed
    }

    /** Once a day: the tiles' bytes over [MAX], the least recently shown deleted down to [TRIM]. */
    private fun dailyCheck() {
        val day = System.currentTimeMillis() / DAY_MS
        if (day == checkedDay) return
        checkedDay = day
        open()?.use { d -> try { trim(d) } catch (e: Exception) { Log.w(TAG, "trim: ${e.message}") } }
    }

    private fun hasSeen(d: SQLiteDatabase, schema: String = "main") =
        d.rawQuery("SELECT 1 FROM $schema.sqlite_master WHERE type = 'table' AND name = '$SEEN'", null).use { it.moveToFirst() }

    /** The tiles of [d] over [max] bytes: the least recently used deleted down to [trimTo]. Returns the bytes deleted. */
    internal fun trim(d: SQLiteDatabase, max: Long = MAX, trimTo: Long = TRIM): Long {
        var total = d.rawQuery("SELECT SUM(LENGTH(tile)) FROM tiles", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        if (total <= max) return 0L
        val before = total
        if (!hasSeen(d)) d.execSQL("CREATE TABLE IF NOT EXISTS $SEEN (key INTEGER, provider TEXT, day INTEGER, PRIMARY KEY (key, provider))")
        val gone = ArrayList<Long>()
        d.rawQuery("SELECT t.rowid, LENGTH(t.tile) FROM tiles t LEFT JOIN $SEEN s ON s.key = t.key AND s.provider = t.provider ORDER BY $LAST_USE", null).use { c ->
            while (total > trimTo && c.moveToNext()) { gone += c.getLong(0); total -= c.getLong(1) }
        }
        d.beginTransaction()
        try {
            gone.chunked(500).forEach { ids -> d.execSQL("DELETE FROM tiles WHERE rowid IN (${ids.joinToString(",")})") }
            d.execSQL("DELETE FROM $SEEN WHERE NOT EXISTS (SELECT 1 FROM tiles t WHERE t.key = $SEEN.key AND t.provider = $SEEN.provider)")
            d.setTransactionSuccessful()
        } finally { d.endTransaction() }
        Log.i(TAG, "tiles over ${max / 1_048_576} MB: ${gone.size} least recently shown deleted, ${before / 1_048_576} → ${total / 1_048_576} MB")
        return before - total
    }

    // ── A file far over the limit, copied down ──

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
     * The most recently used tiles of [dir]'s database, [keep] bytes at most, copied with their last-shown days into a
     * new file marked finished; when [free] room does not allow it, the old file is marked to be removed instead.
     * Returns the bytes copied, or -1.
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
            n.execSQL("CREATE TABLE IF NOT EXISTS $SEEN (key INTEGER, provider TEXT, day INTEGER, PRIMARY KEY (key, provider))")
            n.execSQL("ATTACH DATABASE ? AS old", arrayOf(db.path))
            val seen = hasSeen(n, "old")
            val from = if (seen) "old.tiles t LEFT JOIN old.$SEEN s ON s.key = t.key AND s.provider = t.provider"
                else "old.tiles t LEFT JOIN (SELECT NULL AS key, NULL AS provider, NULL AS day) s ON 0"
            // The last day of use from which the most recent tiles fit in [keep]
            var total = 0L
            var cutoff = Long.MIN_VALUE
            n.rawQuery("SELECT $LAST_USE AS u, LENGTH(t.tile) FROM $from WHERE t.expires IS NOT NULL ORDER BY u DESC", null).use { c ->
                while (c.moveToNext()) {
                    val len = c.getLong(1)
                    if (total + len > keep) break
                    total += len; cutoff = c.getLong(0)
                }
            }
            if (total > 0) {
                n.execSQL("INSERT INTO tiles SELECT t.key, t.provider, t.tile, t.expires FROM $from WHERE t.expires IS NOT NULL AND $LAST_USE >= ?", arrayOf<Any>(cutoff))
                if (seen) n.execSQL("INSERT INTO $SEEN SELECT s.key, s.provider, s.day FROM old.$SEEN s JOIN tiles t ON t.key = s.key AND t.provider = s.provider")
            }
            copied = total
            n.execSQL("DETACH DATABASE old")
        }
        File(dir, NEW_OK).createNewFile()
        Log.i(TAG, "tile cache of ${db.length() / 1_048_576} MB copied down to ${out.length() / 1_048_576} MB, in place at the next start")
        return copied
    }

    @androidx.annotation.VisibleForTesting internal fun reset() { checked = false; dir = null; synchronized(lock) { today = -1; shownToday.clear(); pending.clear() } }
    @androidx.annotation.VisibleForTesting internal fun pendingCount() = synchronized(lock) { pending.size }
}
