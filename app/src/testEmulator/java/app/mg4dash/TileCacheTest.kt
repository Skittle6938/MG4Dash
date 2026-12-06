package app.mg4dash

import app.mg4dash.map.TileCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/** #111: the OSM tile cache at 100 MB at most, a bigger one from before removed once at the start. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TileCacheTest {
    private fun db(dir: File, bytes: Long) = File(dir, "cache.db").also { RandomAccessFile(it, "rw").use { f -> f.setLength(bytes) } }

    @Test fun limitsBelowOsmdroidsDefaults() {
        assertEquals(100L * 1024 * 1024, TileCache.MAX)
        // The trim level must be under the maximum, or osmdroid never trims
        assertTrue(TileCache.TRIM < TileCache.MAX)
    }

    @Test fun aCacheOverTheMaximumIsRemovedOnce() {
        val dir = Files.createTempDirectory("tiles").toFile()
        TileCache.reset()
        db(dir, 300L * 1024 * 1024); File(dir, "cache.db-journal").writeText("x")
        assertTrue(TileCache.shrink(dir))
        assertFalse(File(dir, "cache.db").exists())
        assertFalse(File(dir, "cache.db-journal").exists())
        // Once a run only: the map has it open afterwards
        db(dir, 300L * 1024 * 1024)
        assertFalse(TileCache.shrink(dir))
        dir.deleteRecursively()
    }

    @Test fun aCacheUnderTheMaximumIsKept() {
        val dir = Files.createTempDirectory("tiles").toFile()
        TileCache.reset()
        db(dir, 60L * 1024 * 1024)
        assertFalse(TileCache.shrink(dir))
        assertTrue(File(dir, "cache.db").exists())
        dir.deleteRecursively()
    }
}
