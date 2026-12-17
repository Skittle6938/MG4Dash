package app.mg4dash

import android.content.Context
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import app.mg4dash.cards.CarCard
import app.mg4dash.cards.CardPrefs
import app.mg4dash.system.Profiles
import app.mg4dash.ui.HomeSlots
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** #178: the car card's two options, off by default, per profile; the column hidden and the live power's row. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class CarCardOptionsTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val opts get() = CardPrefs(ctx, HomeSlots.Card.CAR)

    @Before fun clean() { ctx.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit().clear().commit() }
    @After fun reset() { CarCard.debugLiveKw = 0f; CarCard.debugTurn = null; CarCard.debugSpeed = null }

    private fun card(): CarCard {
        val act = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val card = CarCard(act)
        act.setContentView(FrameLayout(act).apply { addView(card, FrameLayout.LayoutParams(594, 410)) })
        card.shown(true)
        repeat(30) { shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS); Thread.sleep(10) }
        return card
    }

    /**
     * 07/12: 0x21209324/25 are the turn lamps' validity flags, not their state: no hazard lights guessed from them. Left
     * and right come from 0x21409326 (1, 2), the hazard lights from its 3 only.
     */
    @Test fun noHazardGuessedFromTheValidityFlags() {
        try {
            app.mg4dash.car.CarProps.setInt(0x21209324, 1, "test"); app.mg4dash.car.CarProps.setInt(0x21209325, 1, "test")
            CarCard.debugTurn = 0
            assertEquals(app.mg4dash.showroom.CarMotion.Signal.NONE, card().motionSignal)
            CarCard.debugTurn = 1
            assertEquals(app.mg4dash.showroom.CarMotion.Signal.LEFT, card().motionSignal)
            CarCard.debugTurn = 3
            assertEquals(app.mg4dash.showroom.CarMotion.Signal.HAZARD, card().motionSignal)
        } finally {
            app.mg4dash.car.CarProps.setInt(0x21209324, 0, "test"); app.mg4dash.car.CarProps.setInt(0x21209325, 0, "test")
        }
        val src = java.io.File("src/main/java/app/mg4dash/cards/CarCard.kt").readText()
        assertFalse(src.contains("LAMP_LEFT") || src.contains("hazardFromLamps") || src.contains("lampOf("))
    }

    @Test fun offByDefault() {
        assertFalse(opts.bool(CarCard.HIDE_OPENINGS, false))
        val c = card()
        assertEquals(View.VISIBLE, c.columnView?.visibility)
    }

    @Test fun perProfileAndInTheBackup() {
        assertTrue(Profiles.isPersonal(opts.key(CarCard.HIDE_OPENINGS)))
        assertTrue(Profiles.isPersonal(opts.key(CarCard.LIVE_POWER)))
        assertTrue(Profiles.isPersonal(opts.key(CarCard.ANIMATIONS)))
        assertTrue(Profiles.isPersonal(opts.key(CarCard.TYRE_TEMPS)))
    }

    /** #182 (19:06): the animations are an option, off by default; off, nothing is read nor drawn. */
    /** the owner 19:59: the animations are on by default; switched off, nothing is read. */
    @Test fun animationsOnByDefault() {
        CarCard.debugTurn = 1
        val c = card()
        assertTrue(c.animated)
        assertEquals(app.mg4dash.showroom.CarMotion.Signal.LEFT, c.motionSignal)
        opts.setBool(CarCard.ANIMATIONS, false)
        val off = card()
        assertFalse(off.animated)
        assertEquals("off: the indicator is not even read", app.mg4dash.showroom.CarMotion.Signal.NONE, off.motionSignal)
    }

    @Test fun hiddenColumnGivesTheCarMoreRoom() {
        val before = card().carBox.width()
        opts.setBool(CarCard.HIDE_OPENINGS, true)
        val c = card()
        assertEquals(View.GONE, c.columnView?.visibility)
        assertTrue("car ${c.carBox.width()} vs $before", c.carBox.width() > before * 1.1f)
    }

    @Test fun livePowerTakesARowUnderTheCar() {
        val before = card().carBox.width()
        opts.setBool(CarCard.LIVE_POWER, true)
        CarCard.debugLiveKw = -18f
        val c = card()
        assertTrue(c.carBox.width() <= before)
        assertTrue(c.powerRow != null)
    }

    /** #224: the instant consumption instead of the kW under the car, the Power card's setting, from 10 km/h. */
    @Test fun instantConsumptionUnderTheCar() {
        opts.setBool(CarCard.LIVE_POWER, true)
        app.mg4dash.system.Prefs(ctx).instantCons = true
        CarCard.debugLiveKw = 12f; CarCard.debugSpeed = 80f
        val c = card()
        assertEquals("15.0 kWh/100", c.powerRow?.replace(',', '.'))
        CarCard.debugLiveKw = -20f; CarCard.debugSpeed = 20f
        val r = card()
        assertEquals("-100 kWh/100", r.powerRow)
        CarCard.debugSpeed = 5f
        assertEquals("below 10 km/h: the power", "−20 kW", card().powerRow)
        app.mg4dash.system.Prefs(ctx).instantCons = false
        CarCard.debugSpeed = 80f
        assertEquals("−20 kW", card().powerRow)
    }

    /** the owner 19:17: each tyre's temperature under its pressure, "21°", an option on by default. */
    @Test fun tyreTemperaturesOnByDefault() {
        val c = card()
        assertEquals(listOf("21°", "22°", "21°", "22°"), c.tempTexts)
    }

    @Test fun tyreTemperaturesHiddenWhenOffOrUnknown() {
        opts.setBool(CarCard.TYRE_TEMPS, false)
        assertEquals(listOf("", "", "", ""), card().tempTexts)
        opts.setBool(CarCard.TYRE_TEMPS, true)
        // One sensor unreadable: its place stays empty, the others shown
        app.mg4dash.car.CarProps.setInt(0x2140155b + 1, 999, "test")
        try { assertEquals(listOf("21°", "", "21°", "22°"), card().tempTexts) }
        finally { app.mg4dash.car.CarProps.setInt(0x2140155b + 1, 22, "test") }
    }

    /** the owner 22:13: the stop lights from the brake pedal's pressure, pressed above 300, released under 100. */
    @Test fun stopLightsFollowThePedal() {
        val m = app.mg4dash.showroom.CarMotion
        assertTrue(m.brakeOf(4425, false)); assertTrue(m.brakeOf(301, false))
        assertFalse(m.brakeOf(0, true)); assertFalse(m.brakeOf(99, true))
        assertTrue("between the two, unchanged", m.brakeOf(200, true)); assertFalse(m.brakeOf(200, false))
        assertFalse("unreadable", m.brakeOf(null, true))
        try {
            app.mg4dash.car.CarProps.setInt(CarCard.BRAKE_PRESSURE, 4500, "test")
            assertTrue(card().motionBrake)
            opts.setBool(CarCard.ANIMATIONS, false)
            assertFalse("animations off: not read", card().motionBrake)
        } finally { app.mg4dash.car.CarProps.setInt(CarCard.BRAKE_PRESSURE, 0, "test") }
    }

    /** The stop lights hidden with the card: nothing read nor drawn once it is hidden. */
    @Test fun stopLightsOffWhenHidden() {
        try {
            app.mg4dash.car.CarProps.setInt(CarCard.BRAKE_PRESSURE, 4500, "test")
            val c = card()
            assertTrue(c.motionBrake)
            c.shown(false)
            repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS) }
            assertFalse(c.motionBrake)
        } finally { app.mg4dash.car.CarProps.setInt(CarCard.BRAKE_PRESSURE, 0, "test") }
    }
}
