package app.mg4dash.cards

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.TextView
import androidx.core.view.descendants
import app.mg4dash.R
import app.mg4dash.car.VehicleState
import app.mg4dash.ui.HomeSlots
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-mdpi")
class EnergyFlowCardTest {
    private val travelling = VehicleState(speedKmh = 45f, chargeStatus = 0, batteryPercent = 68)

    @Test fun changingDriveAxlesDoesNotFollowTheBatteryPower() {
        val rear = FlowFrame.from(3, true, travelling, 84f)
        assertTrue(rear.rearLit)
        assertFalse(rear.frontLit)
        assertEquals(true, rear.dual)
        val awd = FlowFrame.from(9, null, travelling, 2f)
        assertTrue(awd.rearLit && awd.frontLit)
        assertEquals(true, awd.dual)
        assertFalse(FlowFrame.from(null, true, travelling, 84f).frontLit)
        for (code in listOf(null, 0, 255, 12)) {
            val unknown = FlowFrame.from(code, false, travelling, -16f)
            assertEquals(EnergyFlow.UNKNOWN, unknown.mode)
            assertFalse(unknown.rearLit)
        }
    }

    @Test fun recoveryKnowsTheDrivenAxlesButNeverTheirPowerSplit() {
        val rwd = FlowFrame.from(7, false, travelling, -16f)
        val xp = FlowFrame.from(7, true, travelling, -23f)
        val unidentified = FlowFrame.from(7, null, travelling, null)
        assertTrue(rwd.rearLit && !rwd.frontLit)
        assertEquals(R.string.flow_regen, rwd.label)
        // Even on an XPower, only the rear wheels regenerate (#197)
        assertTrue(xp.rearLit && !xp.frontLit)
        assertEquals(R.string.flow_regen_total, xp.label)
        assertFalse(unidentified.frontLit || unidentified.rearLit)
        assertEquals(R.string.flow_regen_total, unidentified.label)
    }

    @Test fun pluggedInWheelFlowStopsEvenWithAnOldDriveCode() {
        fun plugged(status: Int) = FlowFrame.from(9, true, travelling.copy(chargeCableConnected = true, chargeStatus = status), 1f)
        assertEquals(EnergyFlow.CONNECTED, plugged(7).mode)
        assertEquals(EnergyFlow.CHARGE, plugged(1).mode)
        assertEquals(EnergyFlow.V2L, plugged(13).mode)
        for (status in listOf(7, 1, 13)) assertFalse(plugged(status).frontLit || plugged(status).rearLit)
        assertEquals(EnergyFlow.CHARGE, FlowFrame.from(8, false, VehicleState(), null).mode)
        assertEquals(EnergyFlow.CHARGE, FlowFrame.from(8, false, VehicleState(chargeCableConnected = true), null).mode)
        assertEquals(EnergyFlow.CONNECTED, FlowFrame.from(8, false, VehicleState(chargeCableConnected = true, chargeStatus = 7), null).mode)
        assertEquals(EnergyFlow.UNKNOWN, FlowFrame.from(8, false, travelling, null).mode)
    }

    @Test fun missingReadingsStayUnknownAndOldOnesExpire() {
        assertEquals(9, FlowReading(9, 100).fresh(2100))
        assertNull(FlowReading(9, 100).fresh(2101))
        assertNull(FlowReading(9, 100).fresh(99))
        assertEquals(FlowFrame(), FlowFrame.from(null, null, VehicleState(), Float.NaN))
        assertEquals(68f, FlowFrame.from(3, false, travelling.copy(socPrecise = 0f), null).soc)
        for (code in listOf(0, 14)) assertEquals(EnergyFlow.STOPPED, FlowFrame.from(code, true, travelling.copy(speedKmh = 0f), 1.4f).mode)
        assertEquals(EnergyFlow.NEUTRAL, FlowFrame.from(14, true, travelling, 0.6f).mode)
        assertEquals(EnergyFlow.NEUTRAL, FlowFrame.from(14, null, VehicleState(), null).mode)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun motionIsConfinedToTheActiveAxlesOrThePack() {
        val diagram = EnergyFlowDiagram(RuntimeEnvironment.getApplication()).apply {
            layout(0, 0, 600, 277)
            live = true
        }
        fun snapshot() = Bitmap.createBitmap(600, 277, Bitmap.Config.ARGB_8888).also { diagram.draw(Canvas(it)) }
        fun changes(mode: EnergyFlow, dual: Boolean, live: Boolean = true): List<Boolean> {
            diagram.frame = FlowFrame(mode, dual, 68f)
            diagram.live = live
            val before = snapshot()
            ShadowSystemClock.advanceBy(Duration.ofMillis(400))
            val after = snapshot()
            // Front axle, centre pack and rear axle in the landscape canvas.
            return listOf(105..200, 225..392, 424..518).map { strip ->
                strip.any { x -> (25..250).any { y -> before.getPixel(x, y) != after.getPixel(x, y) } }
            }
        }
        assertEquals(listOf(false, false, true), changes(EnergyFlow.REAR, false))
        assertEquals(listOf(true, false, true), changes(EnergyFlow.AWD, true))
        assertEquals(listOf(false, false, true), changes(EnergyFlow.REGEN, false))
        for (mode in listOf(EnergyFlow.CHARGE, EnergyFlow.V2L))
            assertEquals(listOf(false, true, false), changes(mode, true))
        assertEquals(listOf(false, false, false), changes(EnergyFlow.CONNECTED, true))
        assertEquals(listOf(false, false, false), changes(EnergyFlow.AWD, true, live = false))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun uprightTheBatteryFillsFromTheBottom() {
        fun greenness(portrait: Boolean, x: Int, y: Int): Int {
            val (w, h) = if (portrait) 277 to 600 else 600 to 277
            val diagram = EnergyFlowDiagram(RuntimeEnvironment.getApplication()).apply {
                this.portrait = portrait; layout(0, 0, w, h); frame = FlowFrame(EnergyFlow.CONNECTED, false, 10f)
            }
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { diagram.draw(Canvas(it)) }
            return bmp.getPixel(x, y).let { android.graphics.Color.green(it) - android.graphics.Color.red(it) }
        }
        // First and last cell centres: landscape left/right, upright top/bottom (x runs downwards once turned).
        assertTrue(greenness(false, 228, 138) > greenness(false, 391, 138) + 20)
        assertTrue(greenness(true, 138, 391) > greenness(true, 138, 228) + 20)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun batteryFrameTakesTheFlowColourAndTheCarShowsMoreOnDark() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = app.mg4dash.system.Prefs(ctx)
        val saved = prefs.themeMode
        try {
            for ((theme, alpha) in listOf(1 to 89, 2 to 50)) {
                prefs.themeMode = theme
                val diagram = EnergyFlowDiagram(ctx).apply { layout(0, 0, 600, 277) }
                assertEquals(alpha, diagram.photo.alpha)
                // Top edge of the battery frame (render 620, 205), between the car's lines
                fun frame(mode: EnergyFlow): Int {
                    diagram.frame = FlowFrame(mode, false, 50f, 30f)
                    val bmp = Bitmap.createBitmap(600, 277, Bitmap.Config.ARGB_8888).also { diagram.draw(Canvas(it)) }
                    return bmp.getPixel(310, 111)
                }
                val idle = frame(EnergyFlow.CONNECTED)
                for (mode in listOf(EnergyFlow.CHARGE, EnergyFlow.V2L, EnergyFlow.REAR, EnergyFlow.REGEN)) {
                    val ink = diagram.ink(FlowFrame(mode, false, 50f, 30f))
                    val lit = frame(mode)
                    fun distance(a: Int, b: Int) = listOf(android.graphics.Color::red, android.graphics.Color::green, android.graphics.Color::blue)
                        .sumOf { kotlin.math.abs(it(a) - it(b)) }
                    assertTrue("$mode on theme $theme", distance(lit, ink) < distance(idle, ink) - 60)
                }
            }
        } finally { prefs.themeMode = saved }
    }

    @Test fun drivingTakesThePowerBarColourForTheCarsRange() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = app.mg4dash.system.Prefs(ctx)
        val (model, xp) = prefs.batteryModel to prefs.xpower
        fun c(id: Int) = app.mg4dash.ui.Themes.color(ctx, id)
        val (blue, orange, red) = Triple(c(R.color.accent_action), c(R.color.accent_heat), c(R.color.accent_danger))
        try {
            val diagram = EnergyFlowDiagram(ctx)
            fun ink(mode: EnergyFlow, kw: Float?) = diagram.ink(FlowFrame(mode, mode == EnergyFlow.AWD, 50f, kw))
            // 51 kWh: 54 kW continuous, 125 kW max (red from 100 kW)
            prefs.batteryModel = 51; prefs.xpower = false
            assertEquals(listOf(blue, blue, orange, orange, red), listOf(null, 54f, 55f, 99f, 100f).map { ink(EnergyFlow.REAR, it) })
            // Other batteries: 68 / 150 (red from 120 kW)
            prefs.batteryModel = 64
            assertEquals(listOf(blue, orange, red), listOf(68f, 119f, 120f).map { ink(EnergyFlow.REAR, it) })
            // XPower: 68 / 320 (red from 256 kW)
            prefs.xpower = true
            assertEquals(listOf(blue, orange, orange, red), listOf(60f, 150f, 255f, 256f).map { ink(EnergyFlow.AWD, it) })
            // Regen and charging green, V2L amber, whatever the power
            val green = app.mg4dash.ui.Themes.energy(ctx)
            assertEquals(listOf(green, green, orange), listOf(ink(EnergyFlow.REGEN, -30f), ink(EnergyFlow.CHARGE, 11f), ink(EnergyFlow.V2L, 2f)))
        } finally { prefs.batteryModel = model; prefs.xpower = xp }
    }

    @Test fun cardUsesTheFrameAndChangesOrientationWithItsPlace() {
        val ctx = RuntimeEnvironment.getApplication()
        val card = HomeCards.create(HomeSlots.Card.ENERGY_FLOW, ctx) as EnergyFlowCard
        val diagram = card.descendants.filterIsInstance<EnergyFlowDiagram>().single()
        val empty = card.descendants.filterIsInstance<TextView>().single { it.text == ctx.getText(R.string.card_no_data) }
        assertTrue(card.framed && card.isClickable)
        assertEquals(View.VISIBLE, empty.visibility)
        card.shown(true); card.shown(true)
        assertTrue(diagram.live)
        card.render(FlowFrame(EnergyFlow.REGEN, true, 68f, -23f))
        assertEquals(View.GONE, empty.visibility)
        assertTrue(card.descendants.filterIsInstance<TextView>().any { it.text == "−23 kW" })
        for (size in HomeSlots.Size.entries) {
            assertTrue(HomeSlots.fits(card.card, size))
            val w = if (size == HomeSlots.Size.TALL) 595 else 659
            val h = if (size == HomeSlots.Size.TALL) 696 else 252
            card.place(CardPlace(size))
            card.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            card.layout(0, 0, w, h)
            assertEquals(h > w, diagram.portrait)
            assertTrue(diagram.renderWidth.value > 0)
        }
        card.shown(false); card.shown(false)
        assertFalse(diagram.live)
        card.render(FlowFrame())
        assertEquals(View.VISIBLE, empty.visibility)
    }

    @Test fun tyresAreAnOptionOffByDefaultAndPersonal() {
        val ctx = RuntimeEnvironment.getApplication()
        val opts = CardPrefs(ctx, HomeSlots.Card.ENERGY_FLOW)
        val read = listOf(Triple<Int?, Int?, Int?>(250, 0, 28), Triple(235, 0, 27), Triple(40, 0, 200), Triple(null, null, null))
        fun shown(): List<EnergyFlowDiagram.Tyre>? {
            val card = HomeCards.create(HomeSlots.Card.ENERGY_FLOW, ctx) as EnergyFlowCard
            card.showTyres(read)
            return card.descendants.filterIsInstance<EnergyFlowDiagram>().single().tyres
        }
        try {
            assertTrue(app.mg4dash.system.Profiles.isPersonal(opts.key(EnergyFlowCard.TYRES)))
            assertEquals("off: nothing drawn", null, shown())
            opts.setBool(EnergyFlowCard.TYRES, true)
            val tyres = shown()!!
            assertEquals(app.mg4dash.system.Units.pressureNumber(ctx, 250), tyres[0].pressure)
            assertEquals("28°", tyres[0].temp)
            // Outside what a sensor can say: no figure rather than a wrong one
            assertEquals(listOf("—", "—"), tyres.drop(2).map { it.pressure })
            assertEquals(listOf(null, null), tyres.drop(2).map { it.temp })
        } finally { opts.setBool(EnergyFlowCard.TYRES, false) }
    }

    @Test fun tyreLabelsStayInTheDrawingApartAndAtTheirWheel() {
        val ctx = RuntimeEnvironment.getApplication()
        // Every place of the home, in its real size
        val places = mapOf(HomeSlots.Size.SMALL to (594 to 274), HomeSlots.Size.MEDIUM to (594 to 410), HomeSlots.Size.TALL to (595 to 696),
            HomeSlots.Size.WIDE to (1197 to 410), HomeSlots.Size.PANORAMA to (1792 to 410), HomeSlots.Size.LARGE to (1189 to 696),
            HomeSlots.Size.WIDE169 to (1237 to 696),
            HomeSlots.Size.QUARTER to (659 to 252), HomeSlots.Size.HALF to (659 to 516), HomeSlots.Size.BAND to (1330 to 252))
        assertEquals(HomeSlots.Size.entries.toSet(), places.keys)
        for ((size, dp) in places) {
            val themed = app.mg4dash.ui.Themes.themed(ctx, big = size.big)
            val d = themed.resources.displayMetrics.density
            val card = HomeCards.create(HomeSlots.Card.ENERGY_FLOW, themed) as EnergyFlowCard
            card.place(CardPlace(size))
            val (cw, ch) = (dp.first * d).toInt() to (dp.second * d).toInt()
            card.measure(View.MeasureSpec.makeMeasureSpec(cw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ch, View.MeasureSpec.EXACTLY))
            card.layout(0, 0, cw, ch)
            val diagram = card.descendants.filterIsInstance<EnergyFlowDiagram>().single()
            val (width, height, portrait) = Triple(diagram.width.toFloat(), diagram.height.toFloat(), diagram.portrait)
            run {
                val r = EnergyFlowDiagram.places(width, height, portrait, 72 * d, 66 * d, 6 * d)
                val at = "$size $width x $height portrait $portrait: $r"
                for (p in r) assertTrue(at, p.left >= 0 && p.right <= width && p.top >= 0 && p.bottom <= height)
                for (i in r.indices) for (j in i + 1 until r.size) assertFalse(at, android.graphics.RectF.intersects(r[i], r[j]))
                val (fl, fr, rl, rr) = r
                if (portrait) assertTrue(at, fl.left < fr.left && rl.left < rr.left && fl.top < rl.top && fr.top < rr.top)
                // Lying, nose left: the left side is the lower one
                else assertTrue(at, fl.left < rl.left && fr.left < rr.left && fl.top > fr.top && rl.top > rr.top)
            }
        }
    }
}
