package app.mg4dash

import app.mg4dash.radar.RadarData
import app.mg4dash.radar.RadarRepo
import app.mg4dash.system.Prefs
import app.mg4dash.system.StorageCleaner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * The speed cameras' areas in the daily cleaning (06/12): the prepared area always kept, at the radius the driver
 * chose; the other areas (driven through, older preparations) kept to 100 MB, the oldest going first; nothing at all
 * removed when a preparation was made but its place is not known.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StorageRadarKeptTest {
    private val app = RuntimeEnvironment.getApplication()
    private val dir get() = RadarData.dir(app.filesDir)
    private fun tile(k: RadarData.Key, at: Long) = File(dir, "$k.txt").apply { writeBytes(ByteArray(140_000)); setLastModified(at) }

    @Test fun thePreparedAreaIsKeptAndTheRestTrimmedOldestFirst() {
        val prefs = Prefs(app)
        prefs.radarPrepareKm = 20
        prefs.raw.edit().putString(RadarRepo.PREP_CENTER_KEY, "45.5,4.5").putLong(RadarRepo.PREPARED_AT_KEY, 1L).commit()
        val area = RadarRepo.keptArea(app)!!
        // The radius of 20 km: hundreds of areas, all kept however old
        assertTrue("${area.size}", area.size > 500)
        val now = System.currentTimeMillis()
        val prepared = area.take(900).map { tile(it, now - 400L * 86_400_000L) }
        // 900 areas driven through elsewhere (126 MB), the first ones the oldest
        val others = (0 until 900).map { tile(RadarData.Key(1000 + it, -5000), now - (900 - it) * 60_000L) }
        StorageCleaner.run(app, "test")
        assertTrue(prepared.all { it.exists() })
        val left = others.filter { it.exists() }
        assertTrue(left.sumOf { it.length() } <= RadarData.OTHER_KEEP_BYTES)
        // The newest stay
        assertEquals(left, others.takeLast(left.size))
    }

    @Test fun nothingRemovedWhenThePreparedPlaceIsUnknown() {
        Prefs(app).raw.edit().remove(RadarRepo.PREP_CENTER_KEY).putLong(RadarRepo.PREPARED_AT_KEY, 1L).commit()
        val many = (0 until 900).map { tile(RadarData.Key(1, it), System.currentTimeMillis() - 400L * 86_400_000L) }
        StorageCleaner.run(app, "test")
        assertTrue(many.all { it.exists() })
    }

    @Test fun preparationOfFiftyKilometresKeptWhole() {
        Prefs(app).radarPrepareKm = 50
        Prefs(app).raw.edit().putString(RadarRepo.PREP_CENTER_KEY, "48.8,2.3").putLong(RadarRepo.PREPARED_AT_KEY, 1L).commit()
        val area = RadarRepo.keptArea(app)!!
        // About 484 MB at 140 kB an area: far over any fixed limit, still all kept
        assertTrue("${area.size}", area.size * 140_000L > 400_000_000L)
    }
}
