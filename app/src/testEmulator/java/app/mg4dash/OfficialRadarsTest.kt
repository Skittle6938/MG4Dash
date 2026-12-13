package app.mg4dash

import androidx.test.core.app.ApplicationProvider
import app.mg4dash.radar.CamKind
import app.mg4dash.radar.Camera
import app.mg4dash.radar.Geo
import app.mg4dash.radar.OfficialRadars
import app.mg4dash.radar.Road
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The official French list of fixed cameras as a second source: reading its CSV, merging it with OpenStreetMap. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class OfficialRadarsTest {
    private val header = "Numéro de radar;Type de radar;Date de mise en service;VMA ;Latitude; Longitude"

    /** A straight road going north from 45.0, 5.0 for about 2.2 km. */
    private val road = Road(1, "primary", longArrayOf(10, 11), doubleArrayOf(45.0, 45.02), doubleArrayOf(5.0, 5.0), 80)

    private fun official(n: Long, type: String, lat: Double, lon: Double, vma: Int? = 80) = OfficialRadars.Official(n, type, lat, lon, vma)

    @Test
    fun readsTheCsvWithItsNaAndDecimals() {
        val csv = listOf(header,
            "12001;ETD;31/10/2011 00:00;70;+45.361;+4.2526",
            "12002;ETFR;01/01/2012 00:00;NA;+45.10000;+4.200000",
            "12003;ETT;01/01/2020 00:00;90;+45.12;+4.21",      // 2 decimals: about 1 km, left out
            "12004;XYZ;01/01/2020 00:00;90;+45.123;+4.213",     // unknown type
            "abc;ETF;01/01/2020 00:00;90;+45.123;+4.213",       // no number
            "12005;ETVM;01/01/2020 00:00;110;+45.2000;-1.5000",
            "").joinToString("\r\n")
        val list = OfficialRadars.parse(csv)
        assertEquals(listOf(12001L, 12002L, 12005L), list.map { it.number })
        assertEquals(70, list[0].vma)
        assertNull("NA: no speed", list[1].vma)
        assertEquals(-1.5, list[2].lon, 1e-9)
    }

    @Test
    fun kindsOfTheList() {
        assertEquals(CamKind.FIXED, OfficialRadars.kind("ETF"))
        assertEquals(CamKind.FIXED, OfficialRadars.kind("ETT"))
        assertEquals(CamKind.FIXED, OfficialRadars.kind("ETU"))
        assertEquals(CamKind.DISCRIMINANT, OfficialRadars.kind("ETD"))
        assertEquals(CamKind.SECTION, OfficialRadars.kind("ETVM"))
        assertEquals(CamKind.RED_LIGHT, OfficialRadars.kind("ETFR"))
        assertEquals("level crossings as red lights", CamKind.RED_LIGHT, OfficialRadars.kind("ETPN"))
        assertNull(OfficialRadars.kind("ETM"))
    }

    @Test
    fun compatibleKinds() {
        assertTrue(OfficialRadars.compatible(CamKind.FIXED, CamKind.SECTION))
        assertTrue(OfficialRadars.compatible(CamKind.DISCRIMINANT, CamKind.UNKNOWN))
        assertTrue(OfficialRadars.compatible(CamKind.RED_LIGHT, CamKind.RED_LIGHT))
        assertFalse(OfficialRadars.compatible(CamKind.RED_LIGHT, CamKind.FIXED))
    }

    @Test
    fun aCameraInBothSourcesCountsOnceAndKeepsOsm() {
        val osm = Camera(500, 45.005, 5.0, CamKind.FIXED, null, 0f)
        // 100 m away: the same camera; OSM's kept, the official speed taken as OSM has none
        val m = OfficialRadars.merge(listOf(osm), listOf(official(1, "ETT", 45.0059, 5.0, 90)), listOf(road))
        assertEquals(1, m.cameras.size)
        assertEquals(1, m.merged); assertEquals(0, m.added)
        val kept = m.cameras.single()
        assertEquals(500L, kept.id)
        assertEquals(0f, kept.bearing!!, 0f)
        assertEquals(90, kept.maxspeed)
        // OSM's own speed stays
        val tagged = Camera(501, 45.005, 5.0, CamKind.FIXED, 70, null)
        assertEquals(70, OfficialRadars.merge(listOf(tagged), listOf(official(2, "ETF", 45.005, 5.0, 90)), listOf(road)).cameras.single().maxspeed)
    }

    @Test
    fun anAverageSpeedPointMatchesAnOsmSection() {
        val section = Camera(600, 45.01, 5.0, CamKind.SECTION, 110, 0f)
        val m = OfficialRadars.merge(listOf(section), listOf(official(3, "ETVM", 45.0105, 5.0, 110)), listOf(road))
        assertEquals(1, m.cameras.size); assertEquals(CamKind.SECTION, m.cameras.single().kind)
    }

    @Test
    fun aRedLightNextToASpeedCameraIsAnotherCamera() {
        val osm = Camera(700, 45.005, 5.0, CamKind.FIXED, 50, null)
        val m = OfficialRadars.merge(listOf(osm), listOf(official(4, "ETFR", 45.0055, 5.0, null)), listOf(road))
        assertEquals(2, m.cameras.size); assertEquals(1, m.added)
    }

    @Test
    fun anOfficialCameraAloneIsPutOnTheRoadBothWays() {
        // 0.0005° east (~40 m) of the road, nothing in OSM
        val m = OfficialRadars.merge(emptyList(), listOf(official(12345, "ETF", 45.01, 5.0005, 80)), listOf(road))
        val c = m.cameras.single()
        assertEquals(OfficialRadars.id(12345), c.id)
        assertTrue("negative ids, never an OSM node", c.id < 0)
        assertEquals(5.0, c.lon, 1e-6)
        assertEquals(45.01, c.lat, 1e-6)
        assertNull("no direction: both ways", c.bearing)
        assertEquals(80, c.maxspeed)
        assertEquals(CamKind.FIXED, c.kind)
    }

    @Test
    fun anAverageSpeedPointAloneIsAFixedCamera() {
        val m = OfficialRadars.merge(emptyList(), listOf(official(7, "ETVM", 45.01, 5.0, 110)), listOf(road))
        assertEquals(CamKind.FIXED, m.cameras.single().kind)
    }

    @Test
    fun farFromAnyRoadIsLeftOut() {
        // ~800 m from the road: no road to put it on
        val m = OfficialRadars.merge(emptyList(), listOf(official(9, "ETF", 45.01, 5.01)), listOf(road))
        assertTrue(m.cameras.isEmpty()); assertEquals(0, m.added); assertEquals(1, m.official)
    }

    @Test
    fun beyondTheMergeDistanceTwoCameras() {
        val osm = Camera(800, 45.0, 5.0, CamKind.FIXED, 80, null)
        val far = 45.0 + 200.0 / Geo.M_PER_LAT
        val m = OfficialRadars.merge(listOf(osm), listOf(official(5, "ETF", far, 5.0)), listOf(road))
        assertEquals(2, m.cameras.size)
    }

    @Test
    fun theOsmSourceOffLeavesTheOfficialOnes() {
        // OSM off: what reaches the merge is an empty list, the official camera is added on its own
        val m = OfficialRadars.merge(emptyList(), listOf(official(6, "ETD", 45.005, 5.0)), listOf(road))
        assertEquals(listOf(OfficialRadars.id(6)), m.cameras.map { it.id })
    }

    @Test
    fun sourcesByDefault() {
        val p = Prefs(ApplicationProvider.getApplicationContext())
        assertTrue("OpenStreetMap on by default", p.radarSourceOsm)
        assertFalse("official list off by default", p.radarSourceFrance)
    }

    @Test
    fun latestCsvOfTheDataset() {
        val json = """{"resources":[
            {"format":"pdf","url":"https://static.example/doc.pdf","last_modified":"2025-12-30T13:51:11"},
            {"format":"csv","url":"https://static.example/2024.csv","last_modified":"2024-10-18T12:45:52"},
            {"format":"CSV","url":"https://static.example/2025.csv","last_modified":"2025-12-30T13:42:47"}]}"""
        assertEquals("https://static.example/2025.csv", OfficialRadars.latestCsv(json))
        assertNull(OfficialRadars.latestCsv("""{"resources":[]}"""))
    }

    @Test
    fun aBadDownloadKeepsTheOldFile() {
        val dir = java.nio.file.Files.createTempDirectory("official").toFile()
        val good = (listOf(header) + (1..150).map { "$it;ETF;01/01/2020 00:00;80;+45.${1000 + it};+5.1000" }).joinToString("\r\n")
        assertTrue(OfficialRadars.store(dir, good.toByteArray(charset("windows-1252")), 1_000L))
        assertEquals(150, OfficialRadars.load(dir).size)
        assertFalse("an answer without cameras is not kept", OfficialRadars.store(dir, "<html>error</html>".toByteArray(), 2_000L))
        assertEquals(150, OfficialRadars.load(dir).size)
        assertEquals(1_000L, OfficialRadars.checkedAt(dir))
        assertFalse(OfficialRadars.due(dir, 1_000L + OfficialRadars.CHECK_EVERY_MS - 1))
        assertTrue(OfficialRadars.due(dir, 1_000L + OfficialRadars.CHECK_EVERY_MS))
        dir.deleteRecursively()
    }
}
