package app.mg4dash.cards

import app.mg4dash.car.VehicleState
import app.mg4dash.showroom.PaintShop
import app.mg4dash.showroom.PlugData
import app.mg4dash.showroom.PlugMode
import app.mg4dash.showroom.PlugTimeline
import app.mg4dash.showroom.PlugTimeline.Phase
import app.mg4dash.showroom.TyreStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/** The car card (#171): its pressures, the plug film's time, the plug's data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarCardTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test fun pressuresInBarWithTheLanguagesSeparator() {
        assertEquals("2,52", CarCard.pressure(252, Locale.FRANCE))
        assertEquals("2.52", CarCard.pressure(252, Locale.US))
        assertEquals("2,40", CarCard.pressure(240, Locale.GERMANY))
        assertEquals("—", CarCard.pressure(null))
        assertEquals("11.2", CarCard.power(11.2f, Locale.US))
        assertEquals("no ,0", "11", CarCard.power(11.02f, Locale.FRANCE))
        assertEquals("7,4", CarCard.power(7.4f, Locale.FRANCE))
        assertEquals("whole on a fast charge", "48", CarCard.power(47.6f, Locale.US))
        assertEquals("1,8", CarCard.power(1.84f, Locale.FRANCE))
        assertEquals("—", CarCard.power(null))
    }

    @Test fun pressureColoursAsOnTheVehiclePage() {
        val white = 0xFFFFFFFF.toInt(); val red = 0xFFFF5252.toInt()
        fun c(kpa: Int?, state: Int? = 0, light: Boolean = false) = TyreStatus.color(TyreStatus.from(kpa, state), light, white, red)
        assertEquals(white, c(252))
        assertEquals(0xFFFFC070.toInt(), c(230))
        assertEquals(0xFF855300.toInt(), c(230, light = true))
        assertEquals(red, c(210))
        assertEquals(0xFFAB2438.toInt(), c(210, light = true))
        assertEquals("sensor fault", red, c(252, state = 3))
        assertEquals(white, c(null))
    }

    @Test fun chargeAndV2lFromTheCar() {
        assertEquals(PlugMode.CHARGE, CarCard.modeOf(VehicleState(chargeStatus = 1)))
        assertEquals(PlugMode.V2L, CarCard.modeOf(VehicleState(chargeStatus = 13)))
        assertEquals(PlugMode.V2L, CarCard.modeOf(VehicleState(chargeStatus = 0, dischargeCtrl = 1)))
        assertNull(CarCard.modeOf(VehicleState(chargeStatus = 0)))
        assertNull(CarCard.modeOf(VehicleState(chargeStatus = 2)))   // plugged, not charging
    }

    @Test fun plugJsonRead() {
        val d = PlugData.get(ctx)
        assertEquals(45, d.frames)
        assertEquals(24, d.fps)
        assertEquals(9, d.cols); assertEquals(5, d.rows)
        assertEquals(2.725f, d.dock, 1e-4f)
        for (v in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) {
            val x = d.views.getValue(v)
            assertEquals("$v outline", 72, x.outline.size)
            assertEquals("$v faces", 45, x.face.size)
            assertNull("$v: frame 0 shows the closed flap", x.face[0])
            x.face.filterNotNull().forEach { assertEquals(7, it.size) }
            assertEquals(3, x.dash.size)
            assertTrue(x.cable.size > 10)
        }
        assertEquals(1600, d.views.getValue(PaintShop.View.Q34).w)
        assertEquals(1840, d.views.getValue(PaintShop.View.SIDE).w)
        // Three-quarter: the face stays open after the film; profile: only seen at frames 1 to 4
        assertNotNull(d.views.getValue(PaintShop.View.Q34).face[44])
        assertEquals((1..4).toList(), d.views.getValue(PaintShop.View.SIDE).face.indices.filter { d.views.getValue(PaintShop.View.SIDE).face[it] != null })
    }

    /** The car at the mock-up's size, centred; its plug's film under the column, inside the card; both views and sizes. */
    @Test fun carCentredFilmUnderTheColumn() {
        val look = app.mg4dash.showroom.CarLook(ctx)
        try {
            for (q in listOf(true, false)) for ((w, h) in listOf(594 to 410, 595 to 696, 659 to 516, 594 to 300)) {
                look.threeQuarter = q
                val card = CarCard(ctx)
                card.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
                card.layout(0, 0, w, h)
                val view = if (q) PaintShop.View.Q34 else PaintShop.View.SIDE
                val v = PlugData.get(ctx).views.getValue(view)
                val k = card.carBox.width() / v.w
                val u = minOf(w / CarCard.MOCK_W, h / CarCard.MOCK_H); val ox = ((w - CarCard.MOCK_W * u) / 2f).coerceAtLeast(0f)
                // The film may go on behind the column (owner, 04/12), drawn under it, never out of the card
                val filmRight = card.carBox.left + v.box.right * k
                assertTrue("$view $w×$h: film to $filmRight, card $w", filmRight <= w)
                assertTrue("$view $w×$h: the column over the car and its film", card.indexOfChild(card.columnView!!) > card.indexOfChild(card.carView))
                assertTrue("$view $w×$h: pressures left of the column", card.rearPressures.right <= card.columnView!!.left)
                assertEquals("$view $w×$h: the mock-up's car width", CarCard.CAR_W * u, ((if (q) 1442f - 166f else 1782f - 61f)) * k, 1f)
                assertTrue("$view $w×$h: car on the card", card.carBox.left + (if (q) 166f else 61f) * k >= 0f)
                // Centred between the inner left edge and the column (owner, 04/12)
                val (vl, vr) = if (q) 166f to 1442f else 61f to 1782f
                val mid = card.carBox.left + (vl + vr) / 2f * k
                assertEquals("$view $w×$h: centred", ox + (CarCard.PAD_L + CarCard.MOCK_W - CarCard.PAD_R - 76f) / 2f * u, mid, 1.5f)
            }
        } finally { look.threeQuarter = true }
    }

    /** The windows' bar down to the card's bottom margin; the gear on the percentage's line, clear of the film and the column. */
    @Test fun barToTheBottomGearClear() {
        val look = app.mg4dash.showroom.CarLook(ctx)
        val prev = app.mg4dash.pages.VehicleActivity.MOCK_GEAR
        try {
            app.mg4dash.pages.VehicleActivity.MOCK_GEAR = 1
            for (q in listOf(true, false)) for ((w, h) in listOf(594 to 410, 595 to 696, 594 to 300)) {
                look.threeQuarter = q
                val card = CarCard(ctx)
                card.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
                card.layout(0, 0, w, h)
                val u = minOf(w / CarCard.MOCK_W, h / CarCard.MOCK_H); val ox = ((w - CarCard.MOCK_W * u) / 2f).coerceAtLeast(0f)
                val oy = ((h - CarCard.MOCK_H * u) / 2f).coerceAtLeast(0f)
                val col = card.columnBounds!!
                assertEquals("$q $w×$h: bar to the bottom margin", oy + (CarCard.MOCK_H - CarCard.PAD_B) * u, col.bottom, 1.5f)
                val view = if (q) PaintShop.View.Q34 else PaintShop.View.SIDE
                val v = PlugData.get(ctx).views.getValue(view)
                val k = card.carBox.width() / v.w
                val film = android.graphics.RectF(card.carBox.left + v.box.left * k, card.carBox.top + v.box.top * k, card.carBox.left + v.box.right * k, card.carBox.top + v.box.bottom * k)
                val g = card.gearBounds
                assertTrue("$q $w×$h: gear $g, film $film", !android.graphics.RectF.intersects(g, film))
                assertTrue("$q $w×$h: gear $g, column $col", g.right <= col.left)
                assertEquals("$q $w×$h: gear on the bottom line", oy + (CarCard.MOCK_H - CarCard.PAD_B) * u, g.bottom, 1.5f)
            }
        } finally { look.threeQuarter = true; app.mg4dash.pages.VehicleActivity.MOCK_GEAR = prev }
    }

    @Test fun windowsPlan() {
        val P = app.mg4dash.car.CarWindows
        assertEquals(app.mg4dash.car.CarWindows.Plan.Full(false), P.plan(.01f, .5f, 4000, 5000))
        assertEquals(app.mg4dash.car.CarWindows.Plan.Full(true), P.plan(.99f, .5f, 4000, 5000))
        assertEquals(app.mg4dash.car.CarWindows.Plan.None, P.plan(.5f, .51f, 4000, 5000))
        assertEquals("down a quarter of its opening time", app.mg4dash.car.CarWindows.Plan.Part(true, 1000), P.plan(.5f, .25f, 4000, 5000))
        assertEquals("up a quarter of its closing time", app.mg4dash.car.CarWindows.Plan.Part(false, 1250), P.plan(.25f, .5f, 4000, 5000))
        assertEquals("unknown: closed first, then down", app.mg4dash.car.CarWindows.Plan.CloseThenOpen(1600), P.plan(.4f, null, 4000, 5000))
        assertTrue(P.reached(.41f, .4f, open = true)); assertFalse(P.reached(.39f, .4f, open = true))
        assertTrue(P.reached(.39f, .4f, open = false))
    }

    @Test fun storedPosition() {
        assertNull(WindowMemory.decode("0.1,0.2"))
        assertEquals(listOf(0f, .5f, 1f, .25f), WindowMemory.decode(WindowMemory.encode(listOf(0f, .5f, 1.2f, .25f))))
        WindowMemory.set(ctx, listOf(.1f, 0f, 0f, 1f))
        assertEquals(listOf(.1f, 0f, 0f, 1f), WindowMemory.get(ctx))
    }

    private fun timeline() = PlugData.get(ctx).let { PlugTimeline(it.rest, it.dock, it.frameTimes) }

    @Test fun theFilmPlaysOnceWhenAChargeStarts() {
        val t = timeline()
        assertFalse(t.update(null, 0))                     // shown, nothing plugged
        assertEquals(Phase.Rest, t.phase(10))
        assertTrue(t.update(PlugMode.CHARGE, 1_000))       // a charge starts: the film, once its sheets are read
        assertEquals(Phase.Rest, t.phase(1_050))
        t.begin(1_100)
        assertEquals("the rest before the film", Phase.Rest, t.phase(1_100 + 500))
        assertEquals(Phase.Film(0), t.phase(1_100 + 550))
        assertEquals(Phase.Film(16), t.phase(1_100 + 550 + 700))
        assertEquals(Phase.Film(44), t.phase(1_100 + 2_700))
        assertTrue(t.phase(1_100 + 2_725) is Phase.Docked)
        assertEquals(Phase.Docked(275), t.phase(1_100 + 3_000))
        assertTrue(t.filmDone(1_100 + 3_000))
        // The same charge read again: nothing new
        assertFalse(t.update(PlugMode.CHARGE, 5_000))
        assertTrue(t.phase(5_000) is Phase.Docked)
    }

    @Test fun shownDuringAChargePlugsAtOnce() {
        val t = timeline()
        assertFalse(t.update(PlugMode.CHARGE, 0))          // first reading: no film
        val p = t.phase(0)
        assertTrue(p is Phase.Docked && p.sinceMs >= PlugTimeline.SETTLED_MS)
        // Hidden, then shown again during it: still no film
        t.reset()
        assertFalse(t.update(PlugMode.CHARGE, 10_000))
        assertTrue(t.phase(10_000) is Phase.Docked)
        // From charge straight to V2L: plugged at once too
        assertFalse(t.update(PlugMode.V2L, 20_000))
        assertTrue(t.phase(20_000) is Phase.Docked)
    }

    @Test fun theCarBackAtRestAtTheEnd() {
        val t = timeline()
        t.update(null, 0)
        assertTrue(t.update(PlugMode.V2L, 100)); t.begin(100)
        assertTrue(t.phase(1_000) is Phase.Film)
        assertFalse(t.update(null, 1_200))                // ended during the film
        assertEquals(Phase.Rest, t.phase(1_300))
        assertNull(t.mode)
        // Its sheets unreadable: plugged at once
        assertTrue(t.update(PlugMode.CHARGE, 2_000)); t.skip(2_000)
        assertTrue(t.phase(2_000) is Phase.Docked)
    }
}
