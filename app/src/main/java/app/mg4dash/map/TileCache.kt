package app.mg4dash.map

import app.mg4dash.system.Log
import java.io.File

/**
 * The OSM card's tile cache on /data (#111): 100 MB at most, trimmed to 80 MB by osmdroid. A cache grown bigger under
 * the old setting (osmdroid only trimmed it past 500 MB) is removed once at the first start, before the map opens it:
 * SQLite never gives the room of deleted tiles back to the disk, so trimming that file would leave it as big and
 * would delete tiles again at every check.
 */
object TileCache {
    const val MAX = 100L * 1024 * 1024
    const val TRIM = 80L * 1024 * 1024
    private const val TAG = "TileCache"
    @Volatile private var checked = false

    /** Removes [dir]'s tile database when it is over [MAX]; once a run, before osmdroid opens it. True if removed. */
    @Synchronized fun shrink(dir: File): Boolean {
        if (checked) return false
        checked = true
        val db = File(dir, "cache.db")
        val size = db.length()
        if (size <= MAX) return false
        val gone = listOf("", "-journal", "-wal", "-shm").map { File(dir, "cache.db$it") }.filter { it.exists() }.all { it.delete() }
        Log.i(TAG, "tile cache of ${size / 1_048_576} MB removed (over ${MAX / 1_048_576} MB): $gone")
        return gone
    }

    @androidx.annotation.VisibleForTesting internal fun reset() { checked = false }
}
