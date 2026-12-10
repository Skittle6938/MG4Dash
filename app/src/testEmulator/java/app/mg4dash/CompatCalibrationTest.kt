package app.mg4dash

import app.mg4dash.settings.Compat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The compatibility report's Calibration line: short arrays in hex, long ones by length, never the car's identifiers. */
class CompatCalibrationTest {
    @Test fun formatsAndFilters() {
        val values = mapOf(0x21704202 to byteArrayOf(2), 0x21704211 to byteArrayOf(1, 0x10), 0x21704244 to ByteArray(17))
        val text = Compat.calibrationText({ true }) { values[it] }
        assertEquals("4202=02 4211=0110 4244=len 17", text)
    }

    @Test fun neverTheIdentifiers() {
        val asked = mutableListOf<Int>()
        val text = Compat.calibrationText({ true }) { asked += it; byteArrayOf(0x42) }
        for (id in listOf(0x21704254, 0x21704256, 0x21704258, 0x2170425d, 0x2170425e, 0x2170427b, 0x2170427c, 0x2170427d, 0x2170427e)) {
            assertFalse("%x read".format(id), id in asked)
            assertFalse("%x shown".format(id), String.format("%04x=", id and 0xffff) in text)
        }
        assertTrue(text.startsWith("4200=42"))
        assertTrue("427f=42" in text)
    }

    @Test fun undeclaredOrUnreadable() {
        assertEquals("—", Compat.calibrationText({ false }) { byteArrayOf(1) })
        assertEquals("—", Compat.calibrationText({ true }) { null })
    }
}
