package app.mg4dash

import app.mg4dash.car.CarProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #182's wide probe (test builds): changes only, and a property changing more than twice a second set aside after 10 s. */
class CarProbeWideTest {
    @Test fun changesOnly() {
        val w = CarProbe.Wide(0)
        assertNull("the first value is the baseline", w.event(0x21409326, 0, "0", 100, "t"))
        assertNull("unchanged", w.event(0x21409326, 0, "0", 200, "t"))
        assertEquals("t 0x21409326 int area=0x0 = 1", w.event(0x21409326, 0, "1", 300, "t"))
        assertNull("another area: its own baseline", w.event(0x21409326, 0x1000000, "1", 400, "t"))
    }

    @Test fun busyPropertiesSetAsideAfter10s() {
        val w = CarProbe.Wide(0)
        val speed = 0x21601563
        w.event(speed, 0, "0", 0, "t")
        var aside: String? = null
        for (i in 1..200) { val l = w.event(speed, 0, "$i", i * 100L, "t"); if (l?.contains("set aside") == true) { aside = l; break } }
        assertNotNull(aside)
        assertNull("nothing more from it", w.event(speed, 0, "x", 50_000, "t"))
        // A slow one keeps being written
        val lamp = 0x21209324
        w.event(lamp, 0, "false", 0, "t")
        for (i in 1..30) assertTrue(w.event(lamp, 0, if (i % 2 == 0) "false" else "true", 20_000L + i * 1_000L, "t")!!.contains("bool"))
    }

    @Test fun arraysWritten() {
        assertEquals("[1, 2]", CarProbe.text(intArrayOf(1, 2)))
        assertEquals("int[]", CarProbe.typeOf(0x21410001))
    }
}
