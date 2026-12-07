package app.mg4dash

import app.mg4dash.car.CarProps
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 07/12: a property the car does not declare is never asked for. The car's CarPropertyService writes an error line for
 * each such read ("propId is not in config list"): 0x11400e03, read by the car card four times a second, filled the
 * system log.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPropsDeclaredTest {
    @After fun reset() { CarProps.testDeclared = null }

    @Test fun aFailingUnlistedPropertyIsDroppedOnce() {
        val turn = 0x21409326; val absent = 0x11400e07
        CarProps.setInt(turn, 1, "test")
        CarProps.testDeclared = setOf(turn)
        assertTrue(CarProps.declares(absent))
        assertNull("unreadable", CarProps.getInt(absent))
        assertFalse("then no longer asked for", CarProps.declares(absent))
        assertNull(CarProps.getFloat(absent)); assertNull(CarProps.getBool(absent))
        assertNull(CarProps.readIntArea(absent, 0x1000000)); assertNull(CarProps.readBytes(absent))
        assertEquals("", CarProps.readAny(absent))
        assertEquals(1, CarProps.getInt(turn))
        CarProps.setInt(turn, 0, "test")
    }

    /** A property that reads without error is never dropped, even missing from the list the app is given. */
    @Test fun aReadablePropertyIsNeverDropped() {
        val vendor = 0x21409323
        CarProps.setInt(vendor, 2, "test")
        CarProps.testDeclared = emptySet()
        repeat(5) { assertEquals(2, CarProps.getInt(vendor)) }
        assertTrue(CarProps.declares(vendor))
        CarProps.setInt(vendor, 0, "test")
    }

    @Test fun nothingDroppedWhileTheListIsUnknown() {
        val p = 0x11400e08
        assertNull(CarProps.getInt(p))
        assertTrue(CarProps.declares(p))
    }

    /** The stop lights' pedal pressure on a car that does not list it: read once, then never asked for again. */
    @Test fun aMissingBrakePressureIsReadOnce() {
        val id = app.mg4dash.cards.CarCard.BRAKE_PRESSURE
        val mock = CarProps::class.java.getDeclaredField("mock").apply { isAccessible = true }.get(CarProps) as MutableMap<*, *>
        val absent = CarProps::class.java.getDeclaredField("absent").apply { isAccessible = true }.get(CarProps) as MutableSet<*>
        mock.remove(id)
        CarProps.testDeclared = setOf(0x21409326)
        try {
            assertNull(CarProps.getInt(id))
            assertFalse(CarProps.declares(id))
            assertNull("no longer read", CarProps.getInt(id))
        } finally { absent.remove(id) }
    }

    @Test fun theCarCardNoLongerAsksForTheMissingHazardProperty() {
        val src = java.io.File("src/main/java/app/mg4dash/cards/CarCard.kt").readText()
        assertFalse(src.contains("getInt(HAZARD)"))
        assertFalse(src.contains("= 0x11400e03"))
    }
}
