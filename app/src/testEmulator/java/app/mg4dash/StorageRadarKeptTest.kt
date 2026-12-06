package app.mg4dash

import app.mg4dash.radar.RadarData
import app.mg4dash.radar.RadarRepo
import app.mg4dash.system.StorageCleaner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile

/**
 * The speed cameras' areas in the daily cleaning (#111, 06/12): every place prepared kept at the radius chosen then,
 * the areas there before the rule and those around the car kept too; the others to 100 MB, the least recently used
 * going first down to 80 MB.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StorageRadarKeptTest {
    private val app = RuntimeEnvironment.getApplication()
    private val base get() = app.filesDir
    private val dir get() = RadarData.dir(base)
    private val day = 86_400_000L
    private val now = System.currentTimeMillis()

    /** An area's file of [bytes] (its content does not matter here), last used at [at]. */
    private fun tile(k: RadarData.Key, at: Long, bytes: Long = 1_000L) = File(dir, "$k.txt").apply {
        RandomAccessFile(this, "rw").use { it.setLength(bytes) }
        setLastModified(at)
    }

    /** 300 areas of 1 MB far from every place below, the first one the least recently used. */
    private fun others(n: Int = 300) = (0 until n).map { tile(RadarData.Key(-3000 - it, -9000), now - (n - it) * 60_000L, 1_000_000L) }

    private fun place(lat: Double, lon: Double, km: Int, at: Long = now) = RadarData.addPlace(base, RadarData.Place(lat, lon, km, at))

    private fun area(lat: Double, lon: Double, km: Int) = RadarRepo.prepareBoxes(lat, lon, km).flatMap { RadarRepo.boxTiles(it) }

    private fun trim() = RadarData.trim(base, RadarRepo.keptArea(base, null, null))

    @Before fun empty() { RadarData.clear(base) }

    @Test fun aPreparedPlaceIsKeptWholeAt5_20And50Km() {
        for (km in listOf(5, 20, 50)) {
            RadarData.clear(base)
            place(45.5, 4.5, km)
            val prepared = area(45.5, 4.5, km).map { tile(it, now - 400 * day) }
            val others = others()
            trim()
            assertTrue("$km km", prepared.all { it.exists() })
            val left = others.filter { it.exists() }.sumOf { it.length() }
            assertTrue("$km km: $left", left <= RadarData.OTHER_TRIM_BYTES)
        }
    }

    @Test fun severalPlacesAreAllKept() {
        place(45.5, 4.5, 20); place(48.8, 2.3, 10); place(43.3, 5.4, 5)
        assertEquals(3, RadarData.places(base).size)
        val prepared = (area(45.5, 4.5, 20) + area(48.8, 2.3, 10) + area(43.3, 5.4, 5)).map { tile(it, now - 400 * day) }
        others()
        trim()
        assertTrue(prepared.all { it.exists() })
    }

    @Test fun thePlacePreparedAgainSmallerLeavesItsOuterRingToTheOthers() {
        place(45.5, 4.5, 20, now - 30 * day)
        val wide = area(45.5, 4.5, 20)
        // 2 km away, 5 km: the same place, its radius now 5 km
        place(45.518, 4.5, 5)
        assertEquals(listOf(5), RadarData.places(base).map { it.km })
        val narrow = area(45.518, 4.5, 5).toSet()
        val ring = wide.filter { it !in narrow }
        assertTrue(ring.isNotEmpty())
        // The ring the least recently used of all, then 300 MB of others: the ring goes first
        val inner = narrow.map { tile(it, now - 400 * day) }
        val outer = ring.map { tile(it, now - 500 * day, 100_000L) }
        others()
        trim()
        assertTrue(inner.all { it.exists() })
        assertTrue(outer.none { it.exists() })
    }

    @Test fun theLeastRecentlyUsedGoFirst() {
        val others = others()
        // The oldest download, used today: it stays
        RadarData.used(base, RadarData.Key(-3000, -9000), now)
        trim()
        assertTrue(others[0].exists())
        val left = others.drop(1).filter { it.exists() }
        // The rest: the most recently used kept, down to 80 MB
        assertEquals(left, others.drop(1).takeLast(left.size))
        assertTrue("${left.size}", left.size in 75..85)
    }

    @Test fun theAreasFromBeforeTheRuleAreKept() {
        File(dir, "baseline.lst").delete()
        val before = (0 until 50).map { tile(RadarData.Key(2000, it), now - 400 * day, 1_000_000L) }
        assertEquals(50, RadarData.baseline(base).size)
        // Listed once: the areas coming later are not in it
        val later = others()
        assertEquals(50, RadarData.baseline(base).size)
        trim()
        assertTrue(before.all { it.exists() })
        assertTrue(later.filter { it.exists() }.sumOf { it.length() } <= RadarData.OTHER_TRIM_BYTES)
    }

    @Test fun theAreasAroundTheCarAreKept() {
        val car = RadarData.keysAround(46.0, 6.0, 0.036, 0.051).map { tile(it, now - 400 * day, 1_000_000L) }
        others()
        RadarData.trim(base, RadarRepo.keptArea(base, 46.0, 6.0))
        assertTrue(car.all { it.exists() })
    }

    @Test fun nothingRemovedUnder100Mb() {
        val few = others(100)
        val dates = few.map { it.lastModified() }
        assertEquals(0L, trim())
        assertTrue(few.all { it.exists() })
        // Nothing written either
        assertEquals(dates, few.map { it.lastModified() })
    }

    @Test fun anAreaNeverNotedAsUsedCountsFromItsDownload() {
        val old = tile(RadarData.Key(-1, -9500), now - 900 * day, 1_000_000L)
        others()
        trim()
        assertFalse(old.exists())
    }

    @Test fun clearingForgetsThePlacesAndTheAreasFromBefore() {
        place(45.5, 4.5, 20)
        File(dir, "baseline.lst").delete()
        tile(RadarData.Key(2000, 1), now)
        assertEquals(1, RadarData.baseline(base).size)
        RadarData.clear(base)
        assertTrue(RadarData.places(base).isEmpty())
        assertTrue(RadarData.baseline(base).isEmpty())
        assertEquals(0, RadarData.size(base).first)
    }

    @Test fun theDailyCleaningKeepsThePreparedPlace() {
        place(45.5, 4.5, 20)
        val prepared = area(45.5, 4.5, 20).map { tile(it, now - 400 * day) }
        val others = others()
        StorageCleaner.run(app, "test")
        assertTrue(prepared.all { it.exists() })
        assertTrue(others.filter { it.exists() }.sumOf { it.length() } <= RadarData.OTHER_TRIM_BYTES)
    }
}
