package app.mg4dash

import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargePlaces
import app.mg4dash.energy.ChargePoint
import app.mg4dash.energy.ChargeSession
import app.mg4dash.energy.ChargeStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/** The charge history on disk and its places (01/12/2026). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ChargeStoreTest {
    private fun dir(): File = Files.createTempDirectory("charges").toFile()

    private fun session(id: Long, n: Int = 100, kind: ChargeKind = ChargeKind.DC, lat: Double? = 47.0, lon: Double? = 4.8) = ChargeSession(
        id, kind, id, id + n * 5000L, lat = lat, lon = lon, socStart = 10f, socEnd = 80f, kwh = 42f, kwMax = 130f, activeMs = n * 5000L,
        points = (0 until n).map { ChargePoint(it * 5000L, 10f + it * 0.7f, 100f, 380f, 263.2f, it * 0.42f, gap = it == 50) },
    )

    @Test fun aSessionGoesAndComesBackWhole() {
        val st = ChargeStore(dir())
        val s = session(1_000L).copy(name = "Ionity · Beaune", price = 0.39f, partial = true, heat = true, stopReason = 2)
        st.save(s)
        val back = st.load(1_000L)!!
        assertEquals(s.copy(open = false).toJson().toString(), back.toJson().toString())
        assertEquals(100, back.points.size)
        assertTrue(back.points[50].gap)
        assertEquals(0.7f * 99 + 10f, back.points.last().soc, 0.05f)
    }

    @Test fun theIndexListsTheNewestFirstWithoutCurves() {
        val d = dir()
        val st = ChargeStore(d)
        listOf(3_000L, 1_000L, 2_000L).forEach { st.save(session(it)) }
        val l = ChargeStore(d).list()
        assertEquals(listOf(3_000L, 2_000L, 1_000L), l.map { it.id })
        assertTrue(l.all { it.points.isEmpty() })
    }

    @Test fun aLostIndexIsRebuilt() {
        val d = dir()
        ChargeStore(d).apply { save(session(1L)); save(session(2L)) }
        File(d, "index.json").delete()
        assertEquals(2, ChargeStore(d).list().size)
    }

    @Test fun renameDeleteOneAndAll() {
        val st = ChargeStore(dir())
        st.save(session(1L)); st.save(session(2L)); st.save(session(3L))
        st.update(2L) { it.copy(name = "Maison") }
        assertEquals("Maison", st.list().single { it.id == 2L }.name)
        assertEquals(100, st.load(2L)!!.points.size)
        st.delete(1L)
        assertEquals(listOf(3L, 2L), st.list().map { it.id })
        assertNull(st.load(1L))
        st.deleteAll()
        assertTrue(st.list().isEmpty())
    }

    @Test fun theSessionInProgressIsKeptApart() {
        val st = ChargeStore(dir())
        st.saveCurrent(session(5L))
        assertTrue(st.loadCurrent()!!.open)
        assertTrue(st.list().isEmpty())
        st.saveCurrent(null)
        assertNull(st.loadCurrent())
    }

    @Test fun overTheLimitTheOldestCurvesAreThinnedNotDeleted() {
        val st = ChargeStore(dir())
        (1L..6L).forEach { st.save(session(it, n = 400)) }
        val before = st.bytes()
        st.trim(before * 3 / 4)
        assertEquals(6, st.list().size)
        assertTrue(st.bytes() <= before * 3 / 4 + 20_000)
        // The oldest thinned, its figures kept, the newest untouched
        val old = st.load(1L)!!
        assertTrue(old.points.size in 200..210)
        assertEquals(42f, old.kwh)
        assertTrue(old.points.any { it.gap })
        assertEquals(400, st.load(6L)!!.points.size)
    }

    @Test fun aRealSessionStaysSmall() {
        // A 40 min fast charge (a point every 5 s) and a 9 h slow one (every 30 s)
        val st = ChargeStore(dir())
        st.save(session(1L, n = 480)); st.save(session(2L, n = 1080, kind = ChargeKind.AC))
        assertTrue("${st.bytes()} bytes", st.bytes() < 90_000)
    }

    @Test fun placesNamedNearbyAndTheirLastPrice() {
        val home = session(1L, kind = ChargeKind.AC, lat = 48.80000, lon = 2.30000).copy(name = "Maison", price = 0.2f)
        val far = session(2L, kind = ChargeKind.AC, lat = 48.90000, lon = 2.30000).copy(name = "Travail", price = 0.1f)
        val all = listOf(home, far)
        // 100 m away: the same place; 11 km: another
        assertEquals("Maison", ChargePlaces.namedNear(all, 48.80090, 2.30000))
        assertNull(ChargePlaces.namedNear(all, 48.85, 2.3))
        assertEquals(0.2f, ChargePlaces.lastPriceNear(all, 48.8001, 2.3, ChargeKind.AC)!!.pricePerKwh)
        assertNull(ChargePlaces.lastPriceNear(all, 48.8001, 2.3, ChargeKind.DC))
        val again = session(3L, kind = ChargeKind.AC, lat = 48.8002, lon = 2.3).copy(start = 3L)
        assertEquals(1L, ChargePlaces.previousAt(all + again, again)!!.id)
    }

    @Test fun theNearestStationsNameFromOpenStreetMap() {
        val json = """{"elements":[
            {"type":"node","lat":47.0010,"lon":4.8,"tags":{"amenity":"charging_station","operator":"Tesla"}},
            {"type":"way","center":{"lat":47.0002,"lon":4.8},"tags":{"amenity":"charging_station","name":"Ionity Aire de Beaune"}},
            {"type":"node","lat":47.0001,"lon":4.8,"tags":{"amenity":"charging_station"}}]}"""
        assertEquals("Ionity Aire de Beaune", ChargePlaces.stationName(json, 47.0, 4.8))
        assertNull(ChargePlaces.stationName("""{"elements":[]}""", 47.0, 4.8))
        assertTrue(ChargePlaces.stationQuery(47.0, 4.8).contains("around:150,47.000000,4.800000"))
        assertEquals("Rue de la Paix, Paris", ChargePlaces.addressOf("""{"address":{"road":"Rue de la Paix","city":"Paris","postcode":"75002"}}"""))
    }
}
