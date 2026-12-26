package app.mg4dash

import app.mg4dash.radar.CamKind
import app.mg4dash.radar.Camera
import app.mg4dash.radar.Geo
import app.mg4dash.radar.RadarData
import app.mg4dash.radar.RadarRepo
import app.mg4dash.radar.Road
import app.mg4dash.radar.Thresholds
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ParkedRadarTest {
    private val savedFields = mutableMapOf<String, Any?>()
    private lateinit var savedState: RadarRepo.State
    private val fieldNames = listOf(
        "loadedKeys", "roads", "lastMatchedKeys", "lastMatchedThresholds",
        "lastMatchedLat", "lastMatchedLon", "zoneCam",
    )

    private fun getField(name: String): Any? =
        RadarRepo::class.java.getDeclaredField(name).apply { isAccessible = true }.get(RadarRepo)

    private fun setField(name: String, value: Any?) {
        val f = RadarRepo::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(RadarRepo, value)
    }

    @Suppress("UNCHECKED_CAST")
    private fun stateFlow(): MutableStateFlow<RadarRepo.State> =
        RadarRepo::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(RadarRepo) as MutableStateFlow<RadarRepo.State>

    @Before
    fun save() {
        for (name in fieldNames) savedFields[name] = getField(name)
        savedState = stateFlow().value
    }

    @After
    fun restore() {
        for ((name, value) in savedFields) setField(name, value)
        stateFlow().value = savedState
    }

    @Test
    fun parkedShortCircuitSkipsUnder3mAndLowSpeedThenRestarts() {
        val lat = 48.8566
        val lon = 2.3522
        val key = RadarData.Key.of(lat, lon)
        val otherKey = RadarData.Key.of(lat + 0.05, lon + 0.05)
        val road = Road(1L, "residential", longArrayOf(10L, 11L), doubleArrayOf(lat, lat + 0.001), doubleArrayOf(lon, lon), 50, null, null, 0)
        val thr = Thresholds(3f, 8f, false, false)

        setField("loadedKeys", setOf(key))
        setField("roads", listOf(road))
        setField("lastMatchedKeys", setOf(key))
        setField("lastMatchedThresholds", thr)
        setField("lastMatchedLat", lat)
        setField("lastMatchedLon", lon)
        setField("zoneCam", null)
        stateFlow().value = RadarRepo.State(status = RadarRepo.Status.OK, speedKmh = 0f, limit = 50)

        // Stationary within 3 m with a fresh equal Thresholds instance
        val equalThr = Thresholds(3f, 8f, false, false)
        assertTrue(RadarRepo.canSkipParkedMatch(0f, lat, lon, equalThr))
        // Tiny GPS jitter (~1.1 m)
        assertTrue(RadarRepo.canSkipParkedMatch(0.5f, lat + 0.00001, lon, equalThr))
        // Speed >= 1 km/h restarts matching
        assertFalse(RadarRepo.canSkipParkedMatch(1f, lat, lon, equalThr))
        // Unknown speed restarts matching
        assertFalse(RadarRepo.canSkipParkedMatch(null, lat, lon, equalThr))
        // Move >= 3 m restarts matching (~4.4 m)
        val movedLat = lat + 0.00004
        assertTrue(Geo.dist(lat, lon, movedLat, lon) >= 3.0)
        assertFalse(RadarRepo.canSkipParkedMatch(0f, movedLat, lon, equalThr))
        // Threshold change restarts matching
        assertFalse(RadarRepo.canSkipParkedMatch(0f, lat, lon, thr.copy(low = 5f)))

        // Active camera zone restarts matching
        setField("zoneCam", Camera(99L, lat, lon, CamKind.FIXED, 50, null))
        assertFalse(RadarRepo.canSkipParkedMatch(0f, lat, lon, equalThr))
        setField("zoneCam", null)

        // Loaded keys mismatch restarts matching
        setField("loadedKeys", setOf(key, otherKey))
        assertFalse(RadarRepo.canSkipParkedMatch(0f, lat, lon, equalThr))
        setField("loadedKeys", setOf(key))

        // Empty roads restarts matching
        setField("roads", emptyList<Road>())
        assertFalse(RadarRepo.canSkipParkedMatch(0f, lat, lon, equalThr))
        setField("roads", listOf(road))

        // Non-OK status restarts matching
        stateFlow().value = RadarRepo.State(status = RadarRepo.Status.OFF_ROAD, speedKmh = 0f)
        assertFalse(RadarRepo.canSkipParkedMatch(0f, lat, lon, equalThr))
    }
}
