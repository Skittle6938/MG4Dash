package app.mg4dash

import app.mg4dash.climate.AirTone
import app.mg4dash.climate.AirTone.COOL
import app.mg4dash.climate.AirTone.HEAT
import app.mg4dash.climate.AirTone.NEUTRAL
import org.junit.Assert.assertEquals
import org.junit.Test

/** The air's colour (#34): heating, cooling, or neutral when the set point is close to outside or nothing cools. */
class AirToneTest {
    @Test fun farApartColoured() {
        assertEquals(HEAT, AirTone.of(21f, 5f, ac = true))
        assertEquals(COOL, AirTone.of(20f, 30f, ac = true))
    }

    @Test fun closeIsNeutral() {
        assertEquals("21 set, 20 outside", NEUTRAL, AirTone.of(21f, 20f, ac = true))
        assertEquals(NEUTRAL, AirTone.of(20f, 23f, ac = true))
        assertEquals(NEUTRAL, AirTone.of(20f, 20f, ac = null))
    }

    @Test fun marginKeepsWhatIsShown() {
        // Between 3.5 and 4.5 °C: the tone shown stays, no blinking as the outside moves by tenths
        assertEquals(NEUTRAL, AirTone.of(21f, 17f, ac = true, previous = NEUTRAL))
        assertEquals(HEAT, AirTone.of(21f, 17f, ac = true, previous = HEAT))
        assertEquals(HEAT, AirTone.of(21f, 16.4f, ac = true, previous = NEUTRAL))
        assertEquals(NEUTRAL, AirTone.of(21f, 17.6f, ac = true, previous = HEAT))
    }

    @Test fun belowOutsideWithoutAcIsNeutral() {
        assertEquals("nothing cools", NEUTRAL, AirTone.of(18f, 30f, ac = false))
        assertEquals("A/C unknown: as before", COOL, AirTone.of(18f, 30f, ac = null))
        assertEquals("heating needs no A/C", HEAT, AirTone.of(24f, 5f, ac = false))
    }

    @Test fun unknownOutsideAsBefore() {
        assertEquals(COOL, AirTone.of(21f, null, ac = true))
        assertEquals(COOL, AirTone.of(null, 10f, ac = true))
    }

    /** The climate card's option (04/12): the colours always neutral, off by default. */
    @Test fun alwaysNeutralOption() {
        assertEquals(AirTone.NEUTRAL, AirTone.shown(AirTone.HEAT, alwaysNeutral = true))
        assertEquals(AirTone.NEUTRAL, AirTone.shown(COOL, alwaysNeutral = true))
        assertEquals(AirTone.HEAT, AirTone.shown(AirTone.HEAT, alwaysNeutral = false))
        assertEquals(COOL, AirTone.shown(COOL, alwaysNeutral = false))
    }

    /** The gap is taken from the set point as shown, calibration included (04/12); LO and HI as the car gives them. */
    @Test fun calibratedSetPoint() {
        assertEquals(17f, AirTone.setPoint(22f, -5, 17.5f, 32.5f)!!, 0f)
        assertEquals("LO", 17.5f, AirTone.setPoint(17.5f, -5, 17.5f, 32.5f)!!, 0f)
        assertEquals("HI", 32.5f, AirTone.setPoint(32.5f, -5, 17.5f, 32.5f)!!, 0f)
        assertEquals(null, AirTone.setPoint(null, -5, 17.5f, 32.5f))
        // 22 shown as 17 with 11 outside: 6 above, heating; the raw 22 would say the same, 15 outside tells them apart
        assertEquals(AirTone.HEAT, AirTone.of(AirTone.setPoint(22f, -5, 17.5f, 32.5f), 11f, ac = false))
        assertEquals("17 shown, 15 outside: neutral", AirTone.NEUTRAL, AirTone.of(AirTone.setPoint(22f, -5, 17.5f, 32.5f), 15f, ac = false))
        assertEquals("raw 22, 15 outside: heating", AirTone.HEAT, AirTone.of(22f, 15f, ac = false))
    }

    /** The bars (05/12, owner): orange heating, blue cooling, the neutral air's colour when it is shown neutral. */
    @Test fun setPointBar() {
        val heat = app.mg4dash.R.color.accent_heat; val cold = app.mg4dash.R.color.accent_cold
        assertEquals(heat, AirTone.barColour(AirTone.shown(AirTone.HEAT, alwaysNeutral = false)))
        assertEquals(cold, AirTone.barColour(AirTone.COOL))
        assertEquals("neutral option: neutral, not blue", null, AirTone.barColour(AirTone.shown(AirTone.HEAT, alwaysNeutral = true)))
        assertEquals(null, AirTone.barColour(AirTone.NEUTRAL))
        org.junit.Assert.assertTrue(AirTone.fanBarNeutral(AirTone.shown(AirTone.COOL, alwaysNeutral = true)))
        org.junit.Assert.assertFalse("outside neutral nothing changes", AirTone.fanBarNeutral(AirTone.COOL))
        org.junit.Assert.assertFalse(AirTone.fanBarNeutral(AirTone.HEAT))
        org.junit.Assert.assertFalse(AirTone.fanBarNeutral(null))
    }
}
