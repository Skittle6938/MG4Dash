package app.mg4dash.cards

import app.mg4dash.car.VehicleState
import app.mg4dash.showroom.PaintShop
import app.mg4dash.showroom.PlugData
import app.mg4dash.showroom.PlugMode
import app.mg4dash.showroom.PlugState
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

    @Test fun oneFailedMotionPropertyDoesNotMaskTheOthers() {
        fun read(failing: Int?) = CarCard.readMotionValues({ id ->
            if (id == failing) error("Property unavailable")
            when (id) {
                CarCard.TURN -> 1
                CarCard.BRAKE_PRESSURE -> 23
                else -> error("Unexpected property")
            }
        }) { if (failing == null) error("Speed unavailable") else 42f }

        assertEquals(Triple(null, 42f, 23), read(CarCard.TURN))
        assertEquals(Triple(1, 42f, null), read(CarCard.BRAKE_PRESSURE))
        assertEquals(Triple(1, null, 23), read(null))
    }

    /** #252: in the unit chosen in the settings, as on the Vehicle page, with the language's separator. */
    @Test fun pressuresInTheChosenUnit() {
        val prefs = app.mg4dash.system.Prefs(ctx)
        val units = prefs.units; val unit = prefs.pressureUnit; val locale = Locale.getDefault()
        val read = listOf(Triple<Int?, Int?, Int?>(252, 0, 21), Triple(240, 0, 22), Triple(40, 0, 21), Triple(null, null, null))
        fun shown() = CarCard(ctx).let { it.showTyres(read); it.tyreTexts }
        try {
            Locale.setDefault(Locale.FRANCE)
            prefs.units = 1; prefs.pressureUnit = 0
            assertEquals("automatic, in km: bar", listOf("2,52", "2,40", "—", "—"), shown())
            prefs.units = 2
            assertEquals("automatic, in miles: psi", listOf("36,5", "34,8", "—", "—"), shown())
            prefs.pressureUnit = 3
            assertEquals("kPa", listOf("252", "240", "—", "—"), shown())
            Locale.setDefault(Locale.US)
            prefs.pressureUnit = 1
            assertEquals("bar, even in miles", listOf("2.52", "2.40", "—", "—"), shown())
            prefs.units = 1; prefs.pressureUnit = 2
            assertEquals("psi, even in km", listOf("36.5", "34.8", "—", "—"), shown())
            assertEquals("the Vehicle page's figure", app.mg4dash.system.Units.pressureText(ctx, 252), shown()[0] + " psi")
        } finally { prefs.units = units; prefs.pressureUnit = unit; Locale.setDefault(locale) }
    }

    @Test fun powersWithTheLanguagesSeparator() {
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

    @Test fun cableConnectionAndCurrentAreIndependent() {
        fun state(status: Int?, wired: Boolean? = null, discharge: Int? = null) =
            PlugState.from(VehicleState(chargeStatus = status, chargeCableConnected = wired, dischargeCtrl = discharge))

        assertNull(state(null).connected)
        assertEquals(PlugState(false, PlugMode.CHARGE, false), state(0))
        assertEquals(PlugState(true, PlugMode.CHARGE, false), state(0, wired = true))
        for (status in listOf(2, 5, 6, 7, 8, 9)) assertEquals(PlugState(true, PlugMode.CHARGE, false), state(status))
        for (status in listOf(1, 3, 10, 12)) assertEquals(PlugState(true, PlugMode.CHARGE, true), state(status))
        for (status in listOf(11, 14, 15)) assertEquals(PlugState(true, PlugMode.V2L, false), state(status))
        assertEquals(PlugState(true, PlugMode.V2L, true), state(13))
        assertEquals(PlugState(true, PlugMode.V2L, true), state(0, discharge = 1))
        // The unplug signal can arrive before the charging status catches up.
        assertEquals(PlugState(false, PlugMode.CHARGE, false), state(1, wired = false))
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
            for (q in listOf(true, false)) for ((w, h) in listOf(594 to 410, 595 to 696, 659 to 516, 640 to 300)) {
                look.threeQuarter = q
                val card = CarCard(ctx)
                card.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
                card.layout(0, 0, w, h)
                val view = if (q) PaintShop.View.Q34 else PaintShop.View.SIDE
                val v = PlugData.get(ctx).views.getValue(view)
                val k = card.carBox.width() / v.w
                val u = (w / CarCard.MOCK_W).coerceIn(1f, 1.2f)
                // The film may go on behind the column (04/12), drawn under it, never out of the card
                val filmRight = card.carBox.left + v.box.right * k
                assertTrue("$view $w×$h: film to $filmRight, card $w", filmRight <= w)
                assertTrue("$view $w×$h: the column over the car and its film", card.indexOfChild(card.columnView!!) > card.indexOfChild(card.carView))
                assertTrue("$view $w×$h: pressures left of the column", card.rearPressures.right <= card.columnView!!.left)
                assertTrue("$view $w×$h: the car at most its size", ((if (q) 1442f - 166f else 1782f - 61f)) * k <= CarCard.CAR_W * u + 1f)
                assertTrue("$view $w×$h: car on the card", card.carBox.left + (if (q) 166f else 61f) * k >= 0f)
                // Centred between the inner left edge and the column (04/12)
                val (vl, vr) = if (q) 166f to 1442f else 61f to 1782f
                val mid = card.carBox.left + (vl + vr) / 2f * k
                assertEquals("$view $w×$h: centred", (CarCard.PAD_L * u + card.columnBounds!!.left) / 2f, mid, 1.5f)
            }
        } finally { look.threeQuarter = true }
    }

    /** The windows' bar down to the card's bottom margin; the gear on the percentage's line, clear of the film and the column. */
    @Test fun barToTheBottomGearClear() {
        val look = app.mg4dash.showroom.CarLook(ctx)
        val prev = app.mg4dash.pages.VehicleActivity.MOCK_GEAR
        try {
            app.mg4dash.pages.VehicleActivity.MOCK_GEAR = 1
            for (q in listOf(true, false)) for ((w, h) in listOf(594 to 410, 595 to 696, 640 to 300)) {
                look.threeQuarter = q
                val card = CarCard(ctx)
                card.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
                card.layout(0, 0, w, h)
                val u = (w / CarCard.MOCK_W).coerceIn(1f, 1.2f)
                val col = card.columnBounds!!
                assertEquals("$q $w×$h: bar to the bottom margin", h - CarCard.PAD_B * u, col.bottom, 1.5f)
                assertEquals("$q $w×$h: column against the right edge", w - CarCard.PAD_R * u, col.right, 1.5f)
                val view = if (q) PaintShop.View.Q34 else PaintShop.View.SIDE
                val v = PlugData.get(ctx).views.getValue(view)
                val k = card.carBox.width() / v.w
                val film = android.graphics.RectF(card.carBox.left + v.box.left * k, card.carBox.top + v.box.top * k, card.carBox.left + v.box.right * k, card.carBox.top + v.box.bottom * k)
                val g = card.gearBounds
                assertTrue("$q $w×$h: gear $g, film $film", !android.graphics.RectF.intersects(g, film))
                assertTrue("$q $w×$h: gear $g, column $col", g.right <= col.left)
                assertEquals("$q $w×$h: gear on the bottom line", h - CarCard.PAD_B * u, g.bottom, 1.5f)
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

    @Test fun theFilmPlaysOnceWhenTheCableIsConnected() {
        val t = timeline()
        t.update(false, 0)
        assertEquals(Phase.Rest, t.phase(10))
        t.update(true, 1_000)
        assertTrue(t.waiting)
        assertEquals(Phase.Rest, t.phase(1_050))
        t.begin(1_100)
        assertEquals("the rest before the film", Phase.Rest, t.phase(1_100 + 500))
        assertEquals(Phase.Film(0), t.phase(1_100 + 550))
        assertEquals(Phase.Film(16), t.phase(1_100 + 550 + 700))
        assertEquals(Phase.Film(44), t.phase(1_100 + 2_700))
        assertTrue(t.phase(1_100 + 2_725) is Phase.Docked)
        assertEquals(Phase.Docked(275), t.phase(1_100 + 3_000))
        assertTrue(t.filmDone(1_100 + 3_000))
        // A charge starting or stopping while connected leaves the connector docked.
        for ((time, status) in listOf(5000L to 1, 6000L to 2, 7000L to 11, 8000L to 13, 9000L to 14)) {
            t.update(PlugState.from(VehicleState(chargeStatus = status)).connected, time)
            assertEquals(Phase.Docked(time - 3_825L), t.phase(time))
        }
    }

    @Test fun shownDuringAChargePlugsAtOnce() {
        val t = timeline()
        t.update(null, 0)
        t.update(true, 10)                                // first known reading: no film
        val p = t.phase(10)
        assertTrue(p is Phase.Docked && p.sinceMs >= PlugTimeline.SETTLED_MS)
        // Hidden, then shown again during it: still no film
        t.reset()
        t.update(true, 10_000)
        assertTrue(t.phase(10_000) is Phase.Docked)
    }

    @Test fun unpluggingCancelsTheFilmAndRepluggingCanPlayItAgain() {
        val t = timeline()
        t.update(false, 0)
        t.update(true, 100)
        assertTrue(t.waiting)
        t.begin(100)
        assertTrue(t.phase(1_000) is Phase.Film)
        t.update(false, 1_200)
        assertEquals(Phase.Rest, t.phase(1_300))
        assertFalse(t.waiting)
        // Its sheets unreadable: plugged at once
        t.update(true, 2_000)
        assertTrue(t.waiting)
        t.skip(2_000)
        assertTrue(t.phase(2_000) is Phase.Docked)
    }

    /** #246: bare tyre pairs (24/20), clear of each other, the wheels, the column, live power and gear. */
    @Test fun tyrePairsClearEveryElementInAllConfigurations() {
        val look = app.mg4dash.showroom.CarLook(ctx)
        val opts = CardPrefs(ctx, app.mg4dash.ui.HomeSlots.Card.CAR)
        val prevGear = app.mg4dash.pages.VehicleActivity.MOCK_GEAR
        val prevKw = CarCard.debugLiveKw
        try {
            app.mg4dash.pages.VehicleActivity.MOCK_GEAR = 1
            CarCard.debugLiveKw = 12f
            val sizes = listOf(594 to 410, 595 to 696, 659 to 516, 640 to 300)
            for (q in listOf(true, false)) {
                look.threeQuarter = q
                for (hide in listOf(false, true)) {
                    opts.setBool(CarCard.HIDE_OPENINGS, hide)
                    for (power in listOf(false, true)) {
                        opts.setBool(CarCard.LIVE_POWER, power)
                        for (temps in listOf(true, false)) {
                            opts.setBool(CarCard.TYRE_TEMPS, temps)
                            for ((w, h) in sizes) {
                                val card = CarCard(ctx)
                                card.shown(true)
                                repeat(6) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS) }
                                card.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
                                card.layout(0, 0, w, h)
                                val tag = "q=$q hide=$hide power=$power temps=$temps ${w}x$h"
                                val f = card.frontPressures
                                val r = card.rearPressures
                                assertTrue("$tag: front pair has size", f.width > 0 && f.height > 0)
                                assertTrue("$tag: rear pair has size", r.width > 0 && r.height > 0)
                                assertTrue("$tag: pairs do not overlap (${f.right} vs ${r.left})", f.right < r.left)
                                assertTrue("$tag: front inside left margin", f.left >= 0)
                                if (!hide) {
                                    assertTrue("$tag: rear left of column (${r.right} vs ${card.columnView!!.left})", r.right <= card.columnView!!.left)
                                } else {
                                    assertTrue("$tag: rear inside card (${r.right} vs $w)", r.right <= w)
                                }
                                val view = if (q) PaintShop.View.Q34 else PaintShop.View.SIDE
                                val meta = PaintShop.meta(ctx).getValue(view)
                                val k = card.carBox.width() / meta.w
                                val gF = card.carBox.top + meta.anchors.getJSONObject("front").getJSONArray("ground").getDouble(1).toFloat() * k
                                val gR = card.carBox.top + meta.anchors.getJSONObject("rear").getJSONArray("ground").getDouble(1).toFloat() * k
                                assertTrue("$tag: front below wheel (${f.top} vs $gF)", f.top >= gF - 1f)
                                assertTrue("$tag: rear below wheel (${r.top} vs $gR)", r.top >= gR - 1f)
                                val gear = card.gearBounds
                                assertTrue("$tag: front above gear (${f.bottom} vs ${gear.top})", f.bottom <= gear.top + 1f)
                                assertTrue("$tag: rear above gear (${r.bottom} vs ${gear.top})", r.bottom <= gear.top + 1f)
                                card.powerBounds?.let { pb ->
                                    assertTrue("$tag: front above power bar (${f.bottom} vs ${pb.top})", f.bottom <= pb.top + 1f)
                                    assertTrue("$tag: rear above power bar (${r.bottom} vs ${pb.top})", r.bottom <= pb.top + 1f)
                                }
                                card.shown(false)
                            }
                        }
                    }
                }
            }
        } finally {
            look.threeQuarter = true
            opts.setBool(CarCard.HIDE_OPENINGS, false)
            opts.setBool(CarCard.LIVE_POWER, false)
            opts.setBool(CarCard.TYRE_TEMPS, true)
            app.mg4dash.pages.VehicleActivity.MOCK_GEAR = prevGear
            CarCard.debugLiveKw = prevKw
        }
    }

    /** #246: bare tyre readings without box background, 24 px pressure and 20 px temperature at u = 1. */
    @Test fun bareTyreReadingsUse24And20PxWithoutBoxes() {
        val card = CarCard(ctx)
        card.measure(android.view.View.MeasureSpec.makeMeasureSpec(594, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(410, android.view.View.MeasureSpec.EXACTLY))
        card.layout(0, 0, 594, 410)
        val front = card.frontPressures as android.widget.LinearLayout
        val rear = card.rearPressures as android.widget.LinearLayout
        assertNull(front.background)
        assertNull(rear.background)
        assertEquals(2, front.childCount)
        assertEquals(2, rear.childCount)
        val cell = front.getChildAt(0) as android.widget.LinearLayout
        val pressure = cell.getChildAt(0) as android.widget.TextView
        val temp = cell.getChildAt(1) as android.widget.TextView
        assertEquals(24f, pressure.textSize, 0.1f)
        assertEquals(20f, temp.textSize, 0.1f)
    }
}
