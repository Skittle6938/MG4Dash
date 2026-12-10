package app.mg4dash

import app.mg4dash.car.CarBridge
import app.mg4dash.system.Firmware
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Heated seats and wheel from what the car declares (SWI69, SWI131, SWI132), with the stock climate's rules
 * (SAIC HVAC_eh32 t11_eh32 handleConfigView): seats hidden on 2 (0xff unreadable, taken as 2), wheel shown on 0.
 * Unreadable: the battery rule; the manual setting always wins.
 */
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

    @Test fun marcsCarAndA64Set() {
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
}
