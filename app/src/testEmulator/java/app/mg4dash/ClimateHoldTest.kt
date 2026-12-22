package app.mg4dash

import app.mg4dash.car.CarBridge
import org.junit.Assert.assertEquals
import org.junit.Test

/** Climate buttons shown at once when touched (#34): the car has a second to answer, then held until it reads the same, 4 s at most. */
class ClimateHoldTest {
    @Test fun recirculationCycleFromTheDisplay() {
        // outside (1) → recirculated (0) → auto (2) → outside: from what is shown, a second quick touch chains
        assertEquals(0, CarBridge.nextRecirc(1))
        assertEquals(2, CarBridge.nextRecirc(0))
        assertEquals(1, CarBridge.nextRecirc(2))
        assertEquals(1, CarBridge.nextRecirc(null))
        assertEquals(2, CarBridge.nextRecirc(CarBridge.nextRecirc(1)))
    }

    @Test fun heldUntilConfirmedOrFourSeconds() {
        val held = CarBridge.Chosen(0, at = 10_000, forMs = 4_000)
        // The car still on the old mode (or a step in between): the chosen one stays shown, no flicker
        assertEquals(0 to true, held.shown(1, 11_000))
        assertEquals(0 to true, held.shown(2, 12_000))
        // Confirmed: the car's value, the hold ends
        assertEquals(0 to false, held.shown(0, 12_500))
        // Refused (not reached after 4 s): back to the car's real state
        assertEquals(1 to false, held.shown(1, 14_001))
    }

    /** 22/12: the old value can come back between two readings of the new one, which does not end the hold in the first second. */
    @Test fun theFirstSecondIsTheCarsToAnswer() {
        val held = CarBridge.Chosen(22f, at = 10_000, forMs = 3_000)
        assertEquals(22f to true, held.shown(22f, 10_300))
        assertEquals(22f to true, held.shown(21f, 10_600))
        assertEquals(22f to true, held.shown(null, 10_999))
        assertEquals(22f to false, held.shown(22f, 11_000))
    }

    @Test fun onOffButtonsUseTheSameHold() {
        // The same rule (power, A/C, AUTO, ECO, defrost)
        val on = CarBridge.Chosen(true, at = 0, forMs = 4_000)
        assertEquals(true to true, on.shown(false, 1_500))
        assertEquals(true to false, on.shown(true, 1_900))
        assertEquals(false to false, on.shown(false, 5_000))
    }
}
