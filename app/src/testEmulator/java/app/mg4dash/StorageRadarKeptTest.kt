package app.mg4dash

import app.mg4dash.radar.RadarData
import app.mg4dash.system.StorageCleaner
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * The daily cleaning never touches the speed cameras' areas, however old or big: a stale area stays in use until a new
 * one is in (18/11), and an area prepared for a trip may be all there is without the car's data. Only the clearing
 * button of the radar settings removes them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StorageRadarKeptTest {
    @Test fun theDailyCleaningKeepsEveryRadarArea() {
        val app = RuntimeEnvironment.getApplication()
        val dir = RadarData.dir(app.filesDir)
        val old = File(dir, "2280_150.txt").apply { writeBytes(ByteArray(140_000)); setLastModified(System.currentTimeMillis() - 400L * 86_400_000L) }
        // Over 100 MB of areas, as a prepared radius of 20 km
        val many = (0 until 800).map { File(dir, "1_$it.txt").apply { writeBytes(ByteArray(140_000)) } }
        StorageCleaner.run(app, "test")
        assertTrue(old.exists())
        assertTrue(many.all { it.exists() })
    }
}
