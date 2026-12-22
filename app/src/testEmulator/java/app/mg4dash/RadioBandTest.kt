package app.mg4dash

import app.mg4dash.media.MediaHub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Radio band read from its metadata: DAB and FM are two sources with Radio Dash, AM a third one with its option on. */
@RunWith(RobolectricTestRunner::class)
class RadioBandTest {
    @Test fun dabFromTheAuthor() {
        assertEquals(MediaHub.RADIO_DAB, MediaHub.radioBandOf("DAB", "France Info"))
    }

    @Test fun fmAndAmFromTheFrequencyInTheTitle() {
        assertEquals(MediaHub.RADIO_FM, MediaHub.radioBandOf(null, "FM 98.20"))
        assertEquals(MediaHub.RADIO_AM, MediaHub.radioBandOf(null, "AM 1098"))
    }

    @Test fun unknownWithoutEither() {
        assertNull(MediaHub.radioBandOf(null, ""))
        assertNull(MediaHub.radioBandOf(null, null))
    }

    /** MG4Radio #33: AM on, but absent from the source menu. */
    @Test fun amInTheMenuWithItsOptionOnly() {
        assertEquals(listOf(MediaHub.RADIO_DAB, MediaHub.RADIO_FM), MediaHub.radioBands(am = false))
        assertEquals(listOf(MediaHub.RADIO_DAB, MediaHub.RADIO_FM, MediaHub.RADIO_AM), MediaHub.radioBands(am = true))
    }

    /** The names Radio Dash takes in its "band" extra (contract with MG4Radio), and what the menu says. */
    @Test fun eachBandAskedForByItsName() {
        assertEquals(listOf("DAB", "FM", "AM"), MediaHub.radioBands(am = true).map { MediaHub.bandName(it) })
        assertEquals(listOf("RADIO DAB", "RADIO FM", "RADIO AM"), MediaHub.radioBands(am = true).map { MediaHub.sourceLabel(it) })
        for (other in listOf("com.saicmotor.radio", "com.android.bluetooth", "AM")) assertNull(other, MediaHub.bandName(other))
    }
}
