package app.mg4dash

import android.content.Intent
import app.mg4dash.radio.RadioBridgeClient
import app.mg4dash.radio.RadioLogoHelper
import app.mg4dash.ui.Dock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class RadioIntegratedPageTest {

    @Test
    fun opensInlineViaActionOpenRadioAndReturnsHome() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        ShadowLooper.idleMainLooper()
        assertEquals(Dock.Page.HOME, a.currentPage)

        val radioIntent = Intent(RadioBridgeClient.ACTION_OPEN_RADIO)
        controller.newIntent(radioIntent)
        ShadowLooper.idleMainLooper()

        assertEquals(Dock.Page.RADIO, a.currentPage)
        assertNotNull(a.pageDeck?.slotView(Dock.Page.RADIO))

        @Suppress("DEPRECATION")
        a.onBackPressed()
        ShadowLooper.idleMainLooper()
        assertEquals(Dock.Page.HOME, a.currentPage)
        controller.destroy()
    }

    @Test
    fun mockBridgeCommandsUpdateState() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        RadioBridgeClient.start(a)
        assertTrue(RadioBridgeClient.state.value.connected)

        RadioBridgeClient.setBand(RadioBridgeClient.BAND_FM)
        assertEquals(RadioBridgeClient.BAND_FM, RadioBridgeClient.state.value.band)

        RadioBridgeClient.tune(RadioBridgeClient.BAND_FM, 104_300)
        assertEquals(104_300, RadioBridgeClient.state.value.khz)
        assertEquals("RTL", RadioBridgeClient.state.value.name)

        RadioBridgeClient.setFavOnly(false)
        assertFalse(RadioBridgeClient.state.value.favOnly)
        RadioBridgeClient.setFavOnly(true)
        assertTrue(RadioBridgeClient.state.value.favOnly)

        RadioBridgeClient.toggle()
        assertFalse(RadioBridgeClient.state.value.playing)
        RadioBridgeClient.toggle()
        assertTrue(RadioBridgeClient.state.value.playing)

        RadioBridgeClient.setBand(RadioBridgeClient.BAND_AM)
        RadioBridgeClient.setAmName(864, "Ma Station AM")
        assertEquals("Ma Station AM", RadioBridgeClient.state.value.name)
        controller.destroy()
    }

    @Test
    fun logoHelperFormatsNamesAndFrequencies() {
        assertEquals("Chérie FM", RadioLogoHelper.pretty("CHERIE FM"))
        assertEquals("France Info", RadioLogoHelper.pretty("FRANCEINFO"))
        assertEquals("RTL", RadioLogoHelper.initials("RTL"))
        assertEquals("FI", RadioLogoHelper.initials("France Inter"))
        assertEquals("104.3", RadioLogoHelper.frequency(104_300, am = false))
        assertEquals("102.35", RadioLogoHelper.frequency(102_350, am = false))
        assertEquals("864", RadioLogoHelper.frequency(864, am = true))
        assertEquals("MHz", RadioLogoHelper.unit(am = false))
        assertEquals("kHz", RadioLogoHelper.unit(am = true))
    }
}
