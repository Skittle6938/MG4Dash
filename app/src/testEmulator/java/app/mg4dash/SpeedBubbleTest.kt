package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.mg4dash.cards.HomeCards
import app.mg4dash.radar.CamKind
import app.mg4dash.radar.Level
import app.mg4dash.radar.RadarRepo
import app.mg4dash.radar.RadarRepo.State
import app.mg4dash.radar.RadarRepo.Status
import app.mg4dash.radar.SpeedBubble
import app.mg4dash.system.Prefs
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
    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)

    private val road = State(status = Status.OK, speedKmh = 48f, limit = 50)
    private val inZone = road.copy(zone = RadarRepo.InZone(CamKind.FIXED, 50, 400.0))

    @Before fun fresh() { prefs.raw.edit().clear().commit(); state.value = State(); ProjectionTileCard.linkShowing = false }
    @After fun off() { state.value = State() }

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

    private fun draw(s: State): Bitmap {
        val b = SpeedBubble(activity).apply { show(s); measure(0, 0); layout(0, 0, measuredWidth, measuredHeight) }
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
}
