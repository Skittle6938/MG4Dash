package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.mg4dash.cards.HomeCards
import app.mg4dash.map.NavRepo
import app.mg4dash.radar.CamKind
import app.mg4dash.radar.Level
import app.mg4dash.radar.RadarPage
import app.mg4dash.radar.RadarRepo
import app.mg4dash.radar.RadarRepo.State
import app.mg4dash.radar.RadarRepo.Status
import app.mg4dash.radar.SpeedBubble
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.ProjectionTileCard
import app.mg4dash.ui.ProjectionTileCard.Look
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

/** The speed over the Android Auto card's map (21/12): when it shows, and its colours at the alerter's own levels. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class SpeedBubbleTest {
    private val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
    private val prefs = Prefs(activity)
    @Suppress("UNCHECKED_CAST")
    private val state = RadarRepo::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(RadarRepo) as MutableStateFlow<State>
    @Suppress("UNCHECKED_CAST")
    private val navFlow = NavRepo::class.java.getDeclaredField("_nav").apply { isAccessible = true }.get(NavRepo) as MutableStateFlow<NavRepo.Nav?>
    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)

    private val road = State(status = Status.OK, speedKmh = 48f, limit = 50)
    private val inZone = road.copy(zone = RadarRepo.InZone(CamKind.FIXED, 50, 400.0))
    private val mapsStop = NavRepo.Stop(legMeters = 5000L, legSeconds = 300L, arrivalPercent = 65, destination = true, name = null, address = null, charge = null)
    private val wazeNav = SimpleHomeBench.turn.copy(stops = emptyList())
    private val mapsNav = SimpleHomeBench.turn.copy(stops = listOf(mapsStop))

    @Before fun fresh() { prefs.raw.edit().clear().commit(); state.value = State(); navFlow.value = null; ProjectionTileCard.linkShowing = false }
    @After fun off() { state.value = State(); navFlow.value = null }

    private fun card() = HomeCards.create(Card.AA, activity) as ProjectionTileCard
    private fun bubble(c: ProjectionTileCard) = (0 until c.childCount).map { c.getChildAt(it) }.first { it is SpeedBubble } as SpeedBubble
    private fun look(c: ProjectionTileCard, l: Look) {
        ProjectionTileCard::class.java.getDeclaredMethod("show", Look::class.java).apply { isAccessible = true }.invoke(c, l); idle()
    }

    @Test fun offByDefaultThenAtOnce() {
        val c = card(); c.shown(true); look(c, Look.PICTURE)
        state.value = road; idle()
        assertFalse(prefs.radarOnMap); assertEquals(View.GONE, bubble(c).visibility)
        prefs.radarOnMap = true; idle()
        assertEquals("turned on while the map is there", View.VISIBLE, bubble(c).visibility)
        prefs.radarOnMap = false; idle()
        assertEquals(View.GONE, bubble(c).visibility)
        c.shown(false)
    }

    @Test fun onlyOverThePictureOnScreen() {
        prefs.radarOnMap = true; state.value = road
        val c = card(); val b = bubble(c)
        look(c, Look.PICTURE); assertEquals("card not on screen", View.GONE, b.visibility)
        c.shown(true); idle()
        for (l in Look.values()) { look(c, l); assertEquals(l.name, l == Look.PICTURE, b.visibility == View.VISIBLE) }
        look(c, Look.PICTURE); assertEquals(View.VISIBLE, b.visibility)
        state.value = State(); idle(); assertEquals("alerter off", View.GONE, b.visibility)
        state.value = road; idle(); assertEquals(View.VISIBLE, b.visibility)
        c.shown(false); idle(); assertEquals(View.GONE, b.visibility)
    }

    @Test fun touchesGoToTheMap() {
        prefs.radarOnMap = true
        val b = SpeedBubble(activity).apply { show(road) }
        assertEquals(View.VISIBLE, b.visibility)
        assertFalse(b.isClickable); assertFalse(b.isLongClickable); assertFalse(b.hasOnClickListeners())
    }

    private fun draw(s: State, navState: NavRepo.Nav? = null): Bitmap {
        val b = SpeedBubble(activity).apply { show(s, navState); measure(0, 0); layout(0, 0, measuredWidth, measuredHeight) }
        return Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { b.draw(Canvas(it)) }
    }
    /** A colour in the digits' place (left of the badges, above the unit). */
    private fun digits(b: Bitmap, color: Long) = (14..70).any { x -> (32..68).any { y -> b.getPixel(x, y) == color.toInt() } }
    /** Any drawing where a badge goes, outside the bubble. */
    private fun badge(b: Bitmap, y: Int) = android.graphics.Color.alpha(b.getPixel(112, y)) != 0

    @Test fun coloursAtTheLevels() {
        prefs.radarOnMap = true
        assertTrue(digits(draw(road), 0xFFFFFFFF))
        assertTrue(digits(draw(road.copy(speedKmh = 54f, level = Level.LIGHT)), 0xFFFF9100))
        val strong = road.copy(speedKmh = 63f, level = Level.STRONG)
        assertTrue(digits(draw(strong), 0xFFFF5252))
        prefs.radarVisual = false
        draw(strong).let { assertTrue(digits(it, 0xFFFFFFFF)); assertFalse(digits(it, 0xFFFF5252)) }
    }

    @Test fun signAndCameraOnlyWhenKnown() {
        prefs.radarOnMap = true
        val sign = 91; val camera = 27
        draw(road).let { assertTrue(badge(it, sign)); assertFalse(badge(it, camera)) }
        draw(inZone).let { assertTrue(badge(it, sign)); assertTrue(badge(it, camera)) }
        draw(road.copy(limit = null)).let { assertFalse(badge(it, sign)); assertFalse(badge(it, camera)) }
        draw(road.copy(status = Status.OFF_ROAD)).let { assertFalse("no road, no limit", badge(it, sign)) }
        // The sign's ring: red, grey when the limit is only estimated
        assertEquals(0xFFD32F2F.toInt(), draw(road).getPixel(124, sign))
        assertEquals(0xFF8A8F98.toInt(), draw(road.copy(estimated = true)).getPixel(124, sign))
        assertEquals("a zone's own limit is known", 0xFFD32F2F.toInt(), draw(inZone.copy(estimated = true)).getPixel(124, sign))
        assertNull(State().shownLimit)
    }

    @Test fun radarOnMapModeBackwardsCompatibleAndSynced() {
        assertFalse(prefs.radarOnMap)
        assertEquals(SpeedBubble.MODE_OFF, prefs.radarOnMapMode)
        assertTrue(Profiles.PERSONAL.contains("radar_on_map_mode"))

        // Upgrade from legacy boolean only (no radar_on_map_mode key)
        prefs.raw.edit().clear().putBoolean("radar_on_map", true).commit()
        assertEquals(SpeedBubble.MODE_FULL, prefs.radarOnMapMode)
        prefs.raw.edit().clear().putBoolean("radar_on_map", false).commit()
        assertEquals(SpeedBubble.MODE_OFF, prefs.radarOnMapMode)

        // Out-of-range mode value falls back to legacy boolean
        prefs.raw.edit().putBoolean("radar_on_map", true).putInt("radar_on_map_mode", 99).commit()
        assertEquals(SpeedBubble.MODE_FULL, prefs.radarOnMapMode)
        prefs.raw.edit().putBoolean("radar_on_map", false).putInt("radar_on_map_mode", -1).commit()
        assertEquals(SpeedBubble.MODE_OFF, prefs.radarOnMapMode)

        // Bidirectional sync
        prefs.radarOnMapMode = SpeedBubble.MODE_RADAR_ONLY
        assertEquals(SpeedBubble.MODE_RADAR_ONLY, prefs.radarOnMapMode)
        assertEquals(SpeedBubble.MODE_RADAR_ONLY, prefs.raw.getInt("radar_on_map_mode", -1))
        assertTrue(prefs.radarOnMap)

        prefs.radarOnMapMode = SpeedBubble.MODE_OFF
        assertEquals(SpeedBubble.MODE_OFF, prefs.radarOnMapMode)
        assertFalse(prefs.radarOnMap)

        prefs.radarOnMapMode = 7
        assertEquals(SpeedBubble.MODE_RADAR_ONLY, prefs.radarOnMapMode)
        assertTrue(prefs.radarOnMap)

        prefs.radarOnMap = false
        assertEquals(SpeedBubble.MODE_OFF, prefs.radarOnMapMode)
        prefs.radarOnMap = true
        assertEquals(SpeedBubble.MODE_FULL, prefs.radarOnMapMode)
    }

    private fun assertRadarOnlyBitmap(b: Bitmap) {
        // Bottom-left red badge (center 30, 91; outer radius 30; inner red radius 26.5 -> dark rim 0..3.5)
        assertEquals(0xFF0A0D12.toInt(), b.getPixel(2, 91))
        assertEquals(0xFFD32F2F.toInt(), b.getPixel(10, 91))
        // White camera icon drawn inside the red badge
        assertTrue((18..42).any { x -> (76..106).any { y -> b.getPixel(x, y) == 0xFFFFFFFF.toInt() } })
        // No speed bubble, no limit sign, no upper-right camera badge
        for (x in 65 until b.width) for (y in 0 until b.height) {
            assertEquals("unexpected pixel at ($x,$y)", 0, android.graphics.Color.alpha(b.getPixel(x, y)))
        }
        for (x in 0 until b.width) for (y in 0..55) {
            assertEquals("unexpected pixel at ($x,$y)", 0, android.graphics.Color.alpha(b.getPixel(x, y)))
        }
    }

    @Test fun radarOnlyModeShowsOnlyBadgeInZone() {
        prefs.radarOnMapMode = SpeedBubble.MODE_RADAR_ONLY
        val c = card(); val b = bubble(c)
        c.shown(true); look(c, Look.PICTURE)

        state.value = road; idle()
        assertEquals("outside zone: hidden", View.GONE, b.visibility)
        state.value = inZone; idle()
        assertEquals("in zone: visible", View.VISIBLE, b.visibility)
        assertFalse(b.isClickable); assertFalse(b.isLongClickable); assertFalse(b.hasOnClickListeners())
        assertRadarOnlyBitmap(draw(inZone))

        state.value = State(zone = inZone.zone); idle()
        assertEquals("alerter off (no speed): hidden", View.GONE, b.visibility)
        c.shown(false)
    }

    @Test fun fullModeAutoSwitchesToRadarOnlyDuringGoogleMapsGuidance() {
        prefs.radarOnMapMode = SpeedBubble.MODE_FULL
        val c = card(); val b = bubble(c)
        c.shown(true); look(c, Look.PICTURE)

        // No guidance: full bubble outside and inside zone
        state.value = road; navFlow.value = null; idle()
        assertEquals(View.VISIBLE, b.visibility)
        assertTrue(digits(draw(road), 0xFFFFFFFF))

        // Google Maps guidance (stops non-empty): switches to radar-only automatically
        navFlow.value = mapsNav; idle()
        assertEquals("Maps guiding outside zone: hidden", View.GONE, b.visibility)
        state.value = inZone; idle()
        assertEquals("Maps guiding in zone: visible", View.VISIBLE, b.visibility)
        assertRadarOnlyBitmap(draw(inZone, mapsNav))

        // Waze / guidance without stops: returns to full bubble
        state.value = road; navFlow.value = wazeNav; idle()
        assertEquals("no stops: back to full", View.VISIBLE, b.visibility)
        assertTrue(digits(draw(road, wazeNav), 0xFFFFFFFF))

        // Back to Maps then guidance ended
        navFlow.value = mapsNav; idle()
        assertEquals(View.GONE, b.visibility)
        navFlow.value = null; idle()
        assertEquals(View.VISIBLE, b.visibility)
        c.shown(false)
    }

    @Test fun followInitializesAndResetsNavState() {
        prefs.radarOnMapMode = SpeedBubble.MODE_FULL
        navFlow.value = mapsNav
        state.value = road
        val c = card(); val b = bubble(c)
        c.shown(true); look(c, Look.PICTURE); idle()
        assertEquals("initial Maps nav hides outside zone", View.GONE, b.visibility)
        c.shown(false); idle()
        assertEquals(View.GONE, b.visibility)
        navFlow.value = null
        c.shown(true); look(c, Look.PICTURE); idle()
        assertEquals("stale nav was reset on unfollow", View.VISIBLE, b.visibility)
        c.shown(false)
    }

    @Test fun radarPageSegmentedSelectorUpdatesModeAndFitsAllLanguages() {
        fun findText(v: View, text: String): android.widget.TextView? =
            (v as? android.widget.TextView)?.takeIf { it.text.toString() == text }
                ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { findText(g.getChildAt(it), text) } }

        val win = RadarPage(activity, prefs).window()
        val off = findText(win, activity.getString(R.string.rp_on_map_off))!!
        val full = findText(win, activity.getString(R.string.rp_on_map_full))!!
        val only = findText(win, activity.getString(R.string.rp_on_map_radar_only))!!

        only.performClick()
        assertEquals(SpeedBubble.MODE_RADAR_ONLY, prefs.radarOnMapMode)
        assertTrue(prefs.radarOnMap)
        off.performClick()
        assertEquals(SpeedBubble.MODE_OFF, prefs.radarOnMapMode)
        assertFalse(prefs.radarOnMap)
        full.performClick()
        assertEquals(SpeedBubble.MODE_FULL, prefs.radarOnMapMode)
        assertTrue(prefs.radarOnMap)

        val origQualifiers = "en-w1920dp-h720dp-land-mdpi"
        try {
            for (lang in listOf("en", "fr", "de", "es", "it", "nl", "tr", "cs", "el")) {
                org.robolectric.RuntimeEnvironment.setQualifiers("$lang-w1920dp-h720dp-land-mdpi")
                val ctl = Robolectric.buildActivity(android.app.Activity::class.java).setup()
                try {
                    val a = ctl.get()
                    val w = RadarPage(a, Prefs(a)).window()
                    w.measure(
                        View.MeasureSpec.makeMeasureSpec(1776, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.AT_MOST),
                    )
                    w.layout(0, 0, w.measuredWidth, w.measuredHeight)
                    val firstChip = findText(w, a.getString(R.string.rp_on_map_off))!!
                    val seg = firstChip.parent as android.view.ViewGroup
                    val row = seg.parent as android.view.ViewGroup
                    val texts = row.getChildAt(0)
                    assertTrue("$lang seg (${seg.width}) must fit inside row (${row.width})", seg.width < row.width && seg.right <= row.width)
                    assertTrue("$lang title column must remain visible (width=${texts.width})", texts.width > 0)
                    for (res in listOf(R.string.rp_on_map_off, R.string.rp_on_map_full, R.string.rp_on_map_radar_only)) {
                        val chip = findText(w, a.getString(res))!!
                        val avail = chip.width - chip.compoundPaddingLeft - chip.compoundPaddingRight
                        assertTrue(
                            "$lang chip '${chip.text}' lineWidth=${chip.layout.getLineWidth(0)} > avail=$avail",
                            chip.layout.getLineWidth(0) <= avail + 1f,
                        )
                    }
                } finally {
                    ctl.pause().stop().destroy()
                }
            }
        } finally {
            org.robolectric.RuntimeEnvironment.setQualifiers(origQualifiers)
        }
    }
}
