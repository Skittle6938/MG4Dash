package app.mg4dash

import app.mg4dash.system.PhoneNumbers
import app.mg4dash.system.SaicPhone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Numbers written as in the car's country, and SAIC's call window kept behind for a call placed here. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneNumbersTest {
    @Test fun asTheCountryWritesThem() {
        for (n in listOf("0612345678", "061-234-5678", "(061) 234-5678", "06 12 34 56 78")) assertEquals(n, "06 12 34 56 78", PhoneNumbers.show(n, "FR"))
        assertEquals("+33 6 12 34 56 78", PhoneNumbers.show("+33612345678", "FR"))
        assertEquals("+33 6 12 34 56 78", PhoneNumbers.show("+33-61-234-5678", "FR"))
        assertEquals("+33 6 12 34 56 78", PhoneNumbers.show("+33612345678", "GB"))
        assertEquals("020 7946 0958", PhoneNumbers.show("0207-946-0958", "GB"))
        assertEquals("0470 12 34 56", PhoneNumbers.show("047-012-3456", "BE"))
        assertEquals("612 34 56 78", PhoneNumbers.show("612-345-678", "ES"))
    }

    @Test fun whatIsNotAPlainNumberStays() {
        for (n in listOf("*21#", "Private", "0612345678,,12", "", "3646", "15")) assertEquals(n, PhoneNumbers.show(n, "FR"))
        // Not valid in this country: plain digits, never the American dashes
        assertEquals("0470123456789", PhoneNumbers.show("0470-123-456789", "FR"))
    }

    @Test fun aNameThatIsANumberToo() {
        val c = RuntimeEnvironment.getApplication()
        assertEquals("Garage 24", PhoneNumbers.name(c, "Garage 24"))
        assertEquals("Claire Martin", PhoneNumbers.name(c, "Claire Martin"))
    }

    private fun run(callAt: Long, over: Long = Long.MAX_VALUE): Pair<Int, Long> {
        var t = 0L; var first = -1L
        val n = SaicPhone.burst({ t in callAt until over }, { if (first < 0) first = t }, { t }, { t += it })
        return n to first
    }

    @Test fun theWindowIsShrunkFromTheCallsFirstMoment() {
        val (n, first) = run(callAt = 700)
        assertTrue("$first", first in 700..720)
        assertEquals((SaicPhone.BURST_MS / SaicPhone.STEP_MS).toInt() + 1, n)
    }

    @Test fun nothingSentWithoutACallNorAfterIt() {
        assertEquals(0, run(callAt = Long.MAX_VALUE).first)
        assertTrue(run(callAt = 0, over = 300).first in 10..30)
    }
}
