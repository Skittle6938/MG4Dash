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
    @After fun reset() { CarCard.debugLiveKw = 0f; CarCard.debugTurn = null }

    private fun card(): CarCard {
        val act = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val card = CarCard(act)
        act.setContentView(FrameLayout(act).apply { addView(card, FrameLayout.LayoutParams(594, 410)) })
        card.shown(true)
        repeat(30) { shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS); Thread.sleep(10) }
        return card
    }

    /** 07/12: the hazard lights guessed from both turn lamps, with no indicator chosen; left and right from 0x21409326. */
    @Test fun hazardGuessedFromBothLamps() {
        assertTrue(CarCard.hazardFromLamps(0, 1_000, 1_100, 2_000))
        assertFalse("a lamp seen too long ago", CarCard.hazardFromLamps(0, 500, 1_900, 2_000))
        assertFalse("never seen", CarCard.hazardFromLamps(0, Long.MIN_VALUE / 2, 1_900, 2_000))
        assertFalse("an indicator chosen", CarCard.hazardFromLamps(1, 1_900, 1_900, 2_000))
        assertFalse("unknown", CarCard.hazardFromLamps(null, 1_900, 1_900, 2_000))
        try {
            app.mg4dash.car.CarProps.setInt(CarCard.LAMP_LEFT, 1, "test"); app.mg4dash.car.CarProps.setInt(CarCard.LAMP_RIGHT, 1, "test")
            CarCard.debugTurn = 0
            assertEquals(app.mg4dash.showroom.CarMotion.Signal.HAZARD, card().motionSignal)
            CarCard.debugTurn = 1
            assertEquals("the left indicator wins", app.mg4dash.showroom.CarMotion.Signal.LEFT, card().motionSignal)
        } finally {
            app.mg4dash.car.CarProps.setInt(CarCard.LAMP_LEFT, 0, "test"); app.mg4dash.car.CarProps.setInt(CarCard.LAMP_RIGHT, 0, "test")
        }
    }

    @Test fun probeOnlyInTestBuilds() {
        assertEquals(app.mg4dash.BuildConfig.VERSION_NAME.endsWith("-dev"), app.mg4dash.car.CarProbe.ON)
        val src = java.io.File("src/main/java/app/mg4dash/car/CarProbe.kt").readText()
        assertTrue("nothing in a release", src.contains("if (!ON) return"))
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

    /** #182 (owner 19:06): the animations are an option, off by default; off, nothing is read nor drawn. */
    /** owner 19:59: the animations are on by default; switched off, nothing is read. */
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

    /** owner 19:17: each tyre's temperature under its pressure, "21°", an option on by default. */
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
}
