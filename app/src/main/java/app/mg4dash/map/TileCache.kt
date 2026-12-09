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
 * - The size is the pages in use, (page_count − freelist_count) × page_size, right whether the file gives its free
 *   pages back (auto-vacuum) or keeps them for reuse. Checked a minute after the start, then every 10 minutes and when
 *   the car stops if the map showed tiles meanwhile: over [MAX], the least recently shown deleted by small batches with
 *   pauses on a background thread, down to [TRIM], without zeroing the freed pages (secure_delete off: map images).
 * - Android's SQLite makes its databases in auto_vacuum FULL, which moves pages to the file's end at each commit that
 *   frees some (about 4 times the bytes deleted written again, measured). The cache is switched once to INCREMENTAL
 *   (a header change, no copy): the freed pages are reused by the next tiles, the file stays about [MAX]. A file over
 *   [FILE_MAX] gives its free pages back by an incremental vacuum; in mode 0 (no auto-vacuum) only a copy can, made
 *   in the background and put in place at the next start (an old cache grown to 600 MB by the former setting).
 * - osmdroid's own trim is off for good: it measures the file and goes by the expiry date, not by use.
 */
object TileCache {
    const val MAX = 200L * 1024 * 1024
    const val TRIM = 170L * 1024 * 1024
    /** A file this big gives its free pages back (incremental vacuum, or a copy in mode 0). */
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
    /** Tiles shown since the last size check: the map was open, osmdroid may have saved some. */
    @Volatile private var showedSince = true
    /** The pause between two batches of deletions, for osmdroid's own writes and the rest of the system. */
    private const val BATCH = 100
    private const val PAUSE_MS = 200L

    /** osmdroid's cache settings: its own trim off for good (see above), and the tiles' validity. */
    fun configure(conf: org.osmdroid.config.IConfigurationProvider) {
        conf.tileFileSystemCacheMaxBytes = Long.MAX_VALUE / 4
        conf.tileFileSystemCacheTrimBytes = Long.MAX_VALUE / 4
        conf.expirationOverrideDuration = VALID_MS
    }

    /**
     * Before osmdroid opens [dir]'s database, once a run: a finished copy put in its place (or the old file removed),
     * then the last-shown days and the size checks, the first one a minute later.
     */
    @Synchronized fun prepare(dir: File) {
        if (checked) return
        checked = true
        this.dir = dir
        swap(dir)
        worker.postDelayed(tick, 60_000L)
    }

    // ── The last day each tile was shown ──

    private val worker by lazy { android.os.Handler(android.os.HandlerThread("tile-cache", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply { start() }.looper) }
    private val lock = Any()
    private var today = -1L
    /** Tiles shown today (none written again today), and those not written yet. */
    private val shownToday = HashSet<Long>()
    private val pending = HashSet<Long>()

    /** A tile drawn on the map (main thread, each frame): nothing but a set when it is already noted today. */
    fun shown(index: Long, now: Long = System.currentTimeMillis()) {
        val d = now / DAY_MS
        synchronized(lock) {
            if (d != today) { today = d; shownToday.clear() }
            if (shownToday.add(index)) pending += index
        }
        showedSince = true
    }

    private var logged = false

    private val tick = object : Runnable {
        override fun run() {
            flushNow()
            sizeCheck()
            worker.postDelayed(this, FLUSH_MS)
        }
    }

    /** The car stopping, MG4Dash going away: the days noted written and the size checked now (off the caller's thread). */
    fun flush() { if (dir != null) worker.post { flushNow(); sizeCheck() } }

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

    /** The file's state, logged once a run (#111: the car's auto-vacuum mode, checked on its own log). */
    internal data class Pages(val autoVacuum: Long, val pageSize: Long, val pageCount: Long, val freelist: Long) {
        /** The bytes of the pages in use, whatever the mode. */
        val used get() = (pageCount - freelist) * pageSize
    }

    private fun pragma(d: SQLiteDatabase, q: String) = d.rawQuery("PRAGMA $q", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

    internal fun pages(d: SQLiteDatabase) = Pages(pragma(d, "auto_vacuum"), pragma(d, "page_size"), pragma(d, "page_count"), pragma(d, "freelist_count"))

    /** Over [MAX] in use: trimmed; FULL auto-vacuum switched to INCREMENTAL; a file over [FILE_MAX] given back. */
    private fun sizeCheck() {
        if (!showedSince) return
        showedSince = false
        val db = dir?.let { File(it, DB) } ?: return
        open()?.use { d ->
            try {
                if (!logged) { logged = true; pages(d).let { p -> Log.i(TAG, "cache.db: auto_vacuum ${p.autoVacuum}, page_size ${p.pageSize}, page_count ${p.pageCount}, freelist ${p.freelist}, in use ${p.used / 1_048_576} MB, file ${db.length() / 1_048_576} MB") } }
                incremental(d)
                trim(d)
                if (copyDue(db.parentFile!!, giveBack(d, db), pages(d).autoVacuum)) worker.post { try { copy(db.parentFile!!) } catch (e: Throwable) { Log.w(TAG, "copy: ${e.message}") } }
            } catch (e: Exception) { Log.w(TAG, "size: ${e.message}"); showedSince = true }
        }
    }

    /**
     * FULL auto-vacuum (Android's default) switched to INCREMENTAL: no pages moved at each commit any more, the freed
     * ones reused. Allowed without a VACUUM between these two modes; the header alone is written. Returns true if done.
     */
    internal fun incremental(d: SQLiteDatabase): Boolean {
        if (pragma(d, "auto_vacuum") != 1L) return false
        d.execSQL("PRAGMA auto_vacuum = INCREMENTAL")
        // The mode is stored by the next write transaction
        d.execSQL("CREATE TABLE IF NOT EXISTS $SEEN (key INTEGER, provider TEXT, day INTEGER, PRIMARY KEY (key, provider))")
        d.execSQL("PRAGMA user_version = ${pragma(d, "user_version")}")
        val now = pragma(d, "auto_vacuum")
        Log.i(TAG, "auto_vacuum FULL → $now")
        return now == 2L
    }

    private fun hasSeen(d: SQLiteDatabase, schema: String = "main") =
        d.rawQuery("SELECT 1 FROM $schema.sqlite_master WHERE type = 'table' AND name = '$SEEN'", null).use { it.moveToFirst() }

    /**
     * The pages in use of [d] over [max] bytes: the least recently used tiles deleted by batches of [batch], [pause] ms
     * apart, until [trimTo]. Returns the bytes of pages freed.
     */
    internal fun trim(d: SQLiteDatabase, max: Long = MAX, trimTo: Long = TRIM, pause: Long = PAUSE_MS, batch: Int = BATCH): Long {
        val before = pages(d).used
        if (before <= max) return 0L
        if (!hasSeen(d)) d.execSQL("CREATE TABLE IF NOT EXISTS $SEEN (key INTEGER, provider TEXT, day INTEGER, PRIMARY KEY (key, provider))")
        // Map images only: the freed pages need not be written over with zeros (Android's SQLite does it by default)
        d.rawQuery("PRAGMA secure_delete = OFF", null).use { it.moveToFirst() }
        val order = ArrayList<Long>()
        d.rawQuery("SELECT t.rowid FROM tiles t LEFT JOIN $SEEN s ON s.key = t.key AND s.provider = t.provider ORDER BY $LAST_USE", null).use { c ->
            while (c.moveToNext()) order += c.getLong(0)
        }
        var used = before
        var gone = 0
        for (ids in order.chunked(batch)) {
            if (used <= trimTo) break
            val list = ids.joinToString(",")
            d.beginTransaction()
            try {
                d.execSQL("DELETE FROM $SEEN WHERE EXISTS (SELECT 1 FROM tiles t WHERE t.rowid IN ($list) AND t.key = $SEEN.key AND t.provider = $SEEN.provider)")
                d.execSQL("DELETE FROM tiles WHERE rowid IN ($list)")
                d.setTransactionSuccessful()
            } finally { d.endTransaction() }
            gone += ids.size
            used = pages(d).used
            if (pause > 0 && used > trimTo) Thread.sleep(pause)
        }
        Log.i(TAG, "tiles over ${max / 1_048_576} MB: $gone least recently shown deleted, ${before / 1_048_576} → ${used / 1_048_576} MB in use")
        return before - used
    }

    /**
     * A file over [FILE_MAX] (an old cache) gives its free pages back down to [MAX]: by an incremental vacuum, by
     * batches; returns true when only a copy can (auto_vacuum 0).
     */
    internal fun giveBack(d: SQLiteDatabase, db: File, fileMax: Long = FILE_MAX, keep: Long = MAX, pause: Long = PAUSE_MS): Boolean {
        val p = pages(d)
        if (p.pageCount * p.pageSize <= fileMax || p.freelist == 0L) return false
        if (p.autoVacuum != 2L) return p.autoVacuum == 0L
        var left = minOf(p.freelist, (p.pageCount * p.pageSize - keep) / p.pageSize)
        while (left > 0) {
            val n = minOf(left, 2_560L)   // 10 MB at a time
            d.rawQuery("PRAGMA incremental_vacuum($n)", null).use { while (it.moveToNext()) {} }
            left -= n
            if (pause > 0 && left > 0) Thread.sleep(pause)
        }
        Log.i(TAG, "free pages given back: file ${p.pageCount * p.pageSize / 1_048_576} → ${db.length() / 1_048_576} MB")
        return false
    }

    // ── A file far over the limit in mode 0, copied down ──

    /** Tests: where a copy is cut short (the process dying before the copy is marked finished). */
    @androidx.annotation.VisibleForTesting internal var beforeMark: (() -> Unit)? = null

    /**
     * A copy down is due: only a copy can give the room back ([giveBack] true in mode 0), and none is finished yet
     * (the old file stays until the next start: once copied, not again every [FLUSH_MS]).
     */
    internal fun copyDue(dir: File, giveBack: Boolean, autoVacuum: Long): Boolean =
        giveBack && autoVacuum == 0L && !File(dir, NEW_OK).exists()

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
        // Not finished until marked again: a copy cut short is never taken for a finished one at the next start
        File(dir, NEW_OK).delete()
        files(dir, NEW).forEach { it.delete() }
        if (free < keep + 50L * 1024 * 1024) {
            File(dir, DROP).createNewFile()
            Log.w(TAG, "no room to copy the tile cache (${free / 1_048_576} MB free): removed at the next start")
            return -1
        }
        var copied = 0L
        SQLiteDatabase.openOrCreateDatabase(out, null).use { n ->
            // Freed pages reused, never moved (see above): set before the first table
            n.execSQL("PRAGMA auto_vacuum = INCREMENTAL")
            // osmdroid's own table (SqlTileWriter); it makes its index itself
            n.execSQL("CREATE TABLE IF NOT EXISTS tiles (key INTEGER , provider TEXT, tile BLOB, expires INTEGER, PRIMARY KEY (key, provider));")
            n.execSQL("CREATE TABLE IF NOT EXISTS $SEEN (key INTEGER, provider TEXT, day INTEGER, PRIMARY KEY (key, provider))")
            n.execSQL("ATTACH DATABASE ? AS old", arrayOf(db.path))
            val seen = hasSeen(n, "old")
            val from = if (seen) "old.tiles t LEFT JOIN old.$SEEN s ON s.key = t.key AND s.provider = t.provider"
                else "old.tiles t LEFT JOIN (SELECT NULL AS key, NULL AS provider, NULL AS day) s ON 0"
            // The most recently used tiles that fit in [keep], tile by tile (a whole last day could hold far more)
            var total = 0L
            n.execSQL("CREATE TEMP TABLE pick (key INTEGER, provider TEXT)")
            n.beginTransaction()
            try {
                val add = n.compileStatement("INSERT INTO pick VALUES (?, ?)")
                n.rawQuery("SELECT $LAST_USE AS u, LENGTH(t.tile), t.key, t.provider FROM $from WHERE t.expires IS NOT NULL ORDER BY u DESC, t.key DESC", null).use { c ->
                    while (c.moveToNext()) {
                        val len = c.getLong(1)
                        if (total + len > keep) break
                        total += len
                        add.bindLong(1, c.getLong(2)); add.bindString(2, c.getString(3)); add.executeInsert()
                    }
                }
                n.setTransactionSuccessful()
            } finally { n.endTransaction() }
            if (total > 0) {
                n.execSQL("INSERT INTO tiles SELECT t.key, t.provider, t.tile, t.expires FROM old.tiles t JOIN pick p ON p.key = t.key AND p.provider = t.provider")
                if (seen) n.execSQL("INSERT INTO $SEEN SELECT s.key, s.provider, s.day FROM old.$SEEN s JOIN tiles t ON t.key = s.key AND t.provider = s.provider")
            }
            copied = total
            n.execSQL("DETACH DATABASE old")
        }
        beforeMark?.invoke()
        File(dir, NEW_OK).createNewFile()
        Log.i(TAG, "tile cache of ${db.length() / 1_048_576} MB copied down to ${out.length() / 1_048_576} MB, in place at the next start")
        return copied
    }

    @androidx.annotation.VisibleForTesting internal fun reset() { checked = false; dir = null; showedSince = true; logged = false; synchronized(lock) { today = -1; shownToday.clear(); pending.clear() } }
    @androidx.annotation.VisibleForTesting internal fun pendingCount() = synchronized(lock) { pending.size }
}
