package app.mg4dash

import app.mg4dash.map.RainRadar
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #200: the rain radar over the map, off by default; RainViewer's list, its tiles at zoom 7, when to ask again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RainRadarTest {
    private val json = """{"version":"2.0","generated":1796820629,"host":"https://tilecache.rainviewer.com","radar":{"past":[
        {"time":1796820000,"path":"/v2/radar/e08605853b36"},{"time":1796820600,"path":"/v2/radar/fc43c57662bb"}],"nowcast":[]},"satellite":{"infrared":[]}}"""

    @Test fun offByDefault() {
        val p = Prefs(RuntimeEnvironment.getApplication())
        p.raw.edit().remove("map_radar").commit()
        assertFalse(p.mapRadar)
    }

    @Test fun theLatestFrame() {
        val f = RainRadar.frame(json)!!
        assertEquals("/v2/radar/fc43c57662bb", f.path)
        assertEquals(1_796_820_600_000L, f.time)
        assertEquals("https://tilecache.rainviewer.com/v2/radar/fc43c57662bb/256/7/64/44/2/1_1.png", RainRadar.tileUrl(f, RainRadar.Tile(64, 44)))
        assertNull("no frame", RainRadar.frame("""{"host":"https://x","radar":{"past":[]}}"""))
        assertNull("no https host", RainRadar.frame("""{"host":"http://x","radar":{"past":[{"time":1,"path":"/a"}]}}"""))
    }

    @Test fun theTilesOfAView() {
        // Paris at zoom 7: x 64, y 44
        assertEquals(64, RainRadar.x(2.35)); assertEquals(44, RainRadar.y(48.86))
        assertTrue(RainRadar.lon(64) <= 2.35 && 2.35 < RainRadar.lon(65))
        assertTrue(RainRadar.lat(44) >= 48.86 && 48.86 > RainRadar.lat(45))
        assertEquals(listOf(RainRadar.Tile(64, 44)), RainRadar.tiles(48.9, 48.8, 2.3, 2.4))
        assertEquals(4, RainRadar.tiles(49.5, 47.5, 0.5, 4.0).size)
        assertTrue("bounded", RainRadar.tiles(80.0, -80.0, -170.0, 170.0).size <= RainRadar.MAX_TILES)
    }

    @Test fun every10Minutes() {
        val t = 1_800_000_000_000L
        assertTrue(RainRadar.due(0L, t))
        assertFalse(RainRadar.due(t, t + 9 * 60_000))
        assertTrue(RainRadar.due(t, t + RainRadar.REFRESH_MS))
        assertTrue("clock moved back", RainRadar.due(t, t - 1))
    }

    /** the owner 09/12: on, the map comes out to zoom 11; the driver's choice then kept; off, the zoom before back. */
    @Test fun theZoomFollowsTheRadar() {
        val p = Prefs(RuntimeEnvironment.getApplication())
        p.raw.edit().remove("map_radar").remove("map_zoom_before_radar").putInt("map_zoom", 16).commit()
        p.switchRadar(true)
        assertTrue(p.mapRadar); assertEquals(11, p.mapZoom)
        p.mapZoom = 12
        p.switchRadar(true)
        assertEquals("on again: nothing changes", 12, p.mapZoom)
        p.switchRadar(false)
        assertFalse(p.mapRadar); assertEquals(16, p.mapZoom)
        p.mapZoom = 10
        p.switchRadar(true); assertEquals("already wider: kept", 10, p.mapZoom)
        p.switchRadar(false); assertEquals(10, p.mapZoom)
        p.raw.edit().remove("map_radar").remove("map_zoom").commit()
    }

    /** The zoom setting goes from 9 to 18; the default (radar off) stays 16. */
    @Test fun theZoomRange() {
        val p = Prefs(RuntimeEnvironment.getApplication())
        p.raw.edit().remove("map_zoom").commit()
        assertEquals(16, p.mapZoom)
        assertEquals(9..18, p.MAP_ZOOMS)
        assertTrue(p.RADAR_ZOOM in p.MAP_ZOOMS)
    }
}
