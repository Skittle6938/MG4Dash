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

    @Test fun anUndeclaredPropertyIsNeverRead() {
        val turn = 0x21409326; val absent = 0x11400e03
        CarProps.setInt(turn, 1, "test"); CarProps.setInt(absent, 1, "test")
        CarProps.testDeclared = setOf(turn)
        assertTrue(CarProps.declares(turn)); assertFalse(CarProps.declares(absent))
        assertEquals(1, CarProps.getInt(turn))
        assertNull("not asked for", CarProps.getInt(absent))
        assertNull(CarProps.getFloat(absent)); assertNull(CarProps.getBool(absent))
        assertNull(CarProps.readIntArea(absent, 0x1000000)); assertNull(CarProps.readBytes(absent))
        assertEquals("", CarProps.readAny(absent))
        CarProps.setInt(turn, 0, "test")
    }

    @Test fun everythingAskedWhileTheListIsUnknown() {
        assertTrue(CarProps.declares(0x11400e03))
    }

    @Test fun theCarCardNoLongerAsksForTheMissingHazardProperty() {
        val src = java.io.File("src/main/java/app/mg4dash/cards/CarCard.kt").readText()
        assertFalse(src.contains("getInt(HAZARD)"))
        assertFalse(src.contains("= 0x11400e03"))
    }
}
