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
}
