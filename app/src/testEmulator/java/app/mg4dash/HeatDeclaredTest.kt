package app.mg4dash

import app.mg4dash.car.CarBridge
import app.mg4dash.system.Firmware
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Heated seats and wheel from what the car declares (SWI69, SWI131, SWI132), with the stock climate's rules
 * (SAIC HVAC_eh32 t11_eh32 handleConfigView): seats hidden on 2 (0xff unreadable, taken as 2), wheel shown on 0.
 * Unreadable: the battery rule; the manual setting always wins.
 */
@RunWith(RobolectricTestRunner::class)
class HeatDeclaredTest {
    private val gens = listOf(null) + Firmware.Gen.values().toList()
    private val seatValues = listOf(null, 0, 1, 2, 4, 0xff)
    private val wheelValues = listOf(null, 0, 1)

    private fun batteryRule(battery: Int, gen: Firmware.Gen?) = CarBridge.heatingShown(0, battery, gen, exposed = true)

    @Test fun table() {
        for (gen in gens) for (seat in seatValues) for (wheel in wheelValues) for (setting in 0..2) for (battery in listOf(51, 64, 77)) {
            val declared = gen in CarBridge.DECLARED_HEAT_FIRMWARES
            val seats = CarBridge.seatsShown(setting, battery, gen, true, seat)
            val wheelShown = CarBridge.wheelShown(setting, battery, gen, true, wheel)
            val case = "$gen seat=$seat wheel=$wheel setting=$setting battery=$battery"
            val expSeats = when {
                setting == 1 -> true; setting == 2 -> false
                declared && seat != null -> seat != 2 && seat != 0xff
                else -> batteryRule(battery, gen)
            }
            val expWheel = when {
                setting == 1 -> true; setting == 2 -> false
                declared && wheel != null -> wheel == 0
                else -> batteryRule(battery, gen)
            }
            assertEquals("seats $case", expSeats, seats)
            assertEquals("wheel $case", expWheel, wheelShown)
        }
    }

    @Test fun onlyTheA9OnesSeenInTheStockClimate() {
        assertEquals(setOf(Firmware.Gen.SWI69, Firmware.Gen.SWI131, Firmware.Gen.SWI132), CarBridge.DECLARED_HEAT_FIRMWARES)
    }

    @Test fun theOwnersCarAndA64Set() {
        // SWI69 Standard: 02 / 01, battery 51 → hidden (as before)
        assertEquals(false, CarBridge.seatsShown(0, 51, Firmware.Gen.SWI69, true, 2))
        assertEquals(false, CarBridge.wheelShown(0, 51, Firmware.Gen.SWI69, true, 1))
        // The same car set on 64 kWh: hidden now (shown before by the battery rule)
        assertEquals(false, CarBridge.seatsShown(0, 64, Firmware.Gen.SWI69, true, 2))
        assertEquals(false, CarBridge.wheelShown(0, 64, Firmware.Gen.SWI69, true, 1))
        // An equipped SWI69 on 51 kWh: shown now (3 levels, wheel)
        assertEquals(true, CarBridge.seatsShown(0, 51, Firmware.Gen.SWI69, true, 4))
        assertEquals(true, CarBridge.wheelShown(0, 51, Firmware.Gen.SWI69, true, 0))
        // SWI173 keeps the battery rule whatever it declares
        assertEquals(true, CarBridge.seatsShown(0, 64, Firmware.Gen.SWI173, true, 2))
    }

    private fun probe() = CarBridge.DeclaredProbe("t")
    private val S = CarBridge.DeclaredProbe.STABLE_MS

    @Test fun earlyDefaultsThenTheRealValue() {
        // CarAdapter's defaults before its read (0 seats, 0 wheel here) then the real 2 / 1: never 0 kept
        val p = probe()
        assertEquals(null, p.step(0, 0, 0))
        assertEquals(null, p.step(S, 2, 2))
        assertEquals(2, p.step(2 * S, 2, 2))
    }

    @Test fun oneOddReadingKeepsNothing() {
        // 2 kept before, then 0 once: nothing new kept (the kept 2 stays in the preferences)
        val p = probe()
        assertEquals(null, p.step(0, 0, 0))
        assertEquals(null, p.step(S, 2, 2))
        assertEquals(null, p.step(S + 1000, 0, 0).also { })
    }

    @Test fun serviceAndByteDisagree() {
        val p = probe()
        assertEquals(null, p.step(0, 0, 2))
        assertEquals(null, p.step(S, 0, 2))
        assertEquals(null, p.step(2 * S, 0, null))
    }

    @Test fun sixFailuresThenStop() {
        val p = probe()
        for (i in 0 until CarBridge.DeclaredProbe.MAX_TRIES) { assertTrue(p.due(i * S)); assertEquals(null, p.step(i * S, null, null)) }
        assertFalse(p.due(100 * S))
    }

    @Test fun notBeforeTwentySeconds() {
        val p = probe()
        p.step(0, 2, 2)
        assertFalse(p.due(S - 1))
        assertTrue(p.due(S))
    }

    @Test fun eachOneOnItsOwn() {
        // The seats sure, the wheel unreadable: the wheel is asked again, the seats no more
        val seats = probe(); val wheel = probe()
        seats.step(0, 2, 2); wheel.step(0, null, null)
        seats.step(S, 2, 2); wheel.step(S, null, null)
        assertFalse(seats.due(2 * S)); assertTrue(wheel.due(2 * S))
    }

    @Test fun seatByte() {
        assertEquals(2, CarBridge.seatFromByte(0xff)); assertEquals(2, CarBridge.seatFromByte(-1)); assertEquals(4, CarBridge.seatFromByte(4))
        assertEquals(null, CarBridge.seatFromByte(null))
    }

    @Test fun wheelByteFf() {
        // SAIC keeps the signed byte (-1 for 0xff); both sides from 0 to 255 here
        assertEquals(255, CarBridge.wheelFromByte(-1)); assertEquals(255, CarBridge.wheelFromService(255)); assertEquals(255, CarBridge.wheelFromService(-1))
        val p = probe()
        assertEquals(null, p.step(0, CarBridge.wheelFromService(255), CarBridge.wheelFromByte(-1)))
        assertEquals(255, p.step(S, CarBridge.wheelFromService(-1), CarBridge.wheelFromByte(-1)))
        // Kept 0xff: wheel hidden, even set on 64 kWh
        assertFalse(CarBridge.wheelShown(0, 64, Firmware.Gen.SWI69, true, 255))
        // 0: shown, as before
        assertEquals(0, CarBridge.wheelFromByte(0))
        assertTrue(CarBridge.wheelShown(0, 51, Firmware.Gen.SWI69, true, 0))
    }
}
