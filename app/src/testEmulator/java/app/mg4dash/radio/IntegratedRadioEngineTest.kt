package app.mg4dash.radio

import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RdsFlags
import app.mg4dash.radio.store.RadioStore
import app.mg4dash.radio.tuner.MockRadioTunerBackend
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class IntegratedRadioEngineTest {

    private lateinit var mock: MockRadioTunerBackend

    @Before fun setUp() {
        val ctx = RuntimeEnvironment.getApplication()
        RadioStore.resetForTest()
        ctx.getSharedPreferences(RadioStore.PREFS_NAME, 0).edit().clear().commit()
        mock = MockRadioTunerBackend()
        RadioEngine.start(ctx, mock)
        // Populate mock DAB list synchronously for tests
        RadioEngine.onDabStationList(mock.mockDabStations)
    }

    @After fun tearDown() {
        RadioEngine.stop()
    }

    @Test fun bandSwitchingAndPlayPause() {
        RadioEngine.setBand(RadioBands.FM)
        assertEquals(RadioBands.FM, RadioEngine.state.value.band)
        RadioEngine.play()
        assertTrue(RadioEngine.state.value.playing)
        assertFalse(mock.isMuted)
        RadioEngine.pause()
        assertFalse(RadioEngine.state.value.playing)
        assertTrue(mock.isMuted)
    }

    @Test fun fmTuningUpdatesRdsAndName() {
        RadioEngine.setBand(RadioBands.FM)
        RadioEngine.tuneAnalog(RadioBands.FM, 99300)
        assertEquals(99300, RadioEngine.state.value.frequencyKhz)
        assertEquals("NRJ", RadioEngine.state.value.stationName)
        assertEquals(0xF220, RadioEngine.state.value.piCode)
    }

    @Test fun favoritesToggleReorderAndCycle() {
        RadioEngine.setBand(RadioBands.DAB)
        val first = mock.mockDabStations[0]
        val second = mock.mockDabStations[2]
        assertTrue(RadioEngine.toggleDabFavorite(first))
        assertTrue(RadioEngine.toggleDabFavorite(second))
        assertEquals(2, RadioEngine.state.value.dabFavorites.size)
        // Reorder: second before first
        RadioEngine.reorderFavorites(RadioBands.DAB, listOf(second.serviceId, first.serviceId))
        assertEquals(second.serviceId, RadioEngine.state.value.dabFavorites[0].serviceId)
        // Cycle in favOnly mode stays within favorites
        RadioEngine.setFavOnly(true)
        RadioEngine.tuneDab(second)
        RadioEngine.nextStation()
        assertEquals(first.serviceId, RadioEngine.state.value.dabServiceId)
        RadioEngine.nextStation()
        assertEquals(second.serviceId, RadioEngine.state.value.dabServiceId)
    }

    @Test fun rdsFlagsAndAmCustomNamePersist() {
        RadioEngine.setRdsFlag(RdsFlags.TA, true)
        assertTrue((RadioEngine.state.value.rdsConfig and RdsFlags.TA) != 0)
        RadioEngine.setRdsFlag(RdsFlags.TA, false)
        assertFalse((RadioEngine.state.value.rdsConfig and RdsFlags.TA) != 0)
        RadioEngine.setAmName(864, "France Bleu")
        assertEquals("France Bleu", RadioStore.get(RuntimeEnvironment.getApplication()).amName(864))
    }

    @Test fun fmScanStartStopRestoresFrequency() {
        RadioEngine.setBand(RadioBands.FM)
        RadioEngine.tuneAnalog(RadioBands.FM, 102700)
        RadioEngine.startScan()
        assertTrue(RadioEngine.state.value.scanning)
        RadioEngine.stopScan(restore = true)
        assertFalse(RadioEngine.state.value.scanning)
        assertEquals(102700, RadioEngine.state.value.frequencyKhz)
    }

    @Test fun tunerActiveTracksReleaseAndStop() {
        assertTrue(RadioEngine.isStarted())
        assertTrue(RadioEngine.isTunerActive())
        RadioEngine.play()
        assertTrue(RadioEngine.state.value.playing)
        RadioEngine.releaseTuner()
        assertFalse(RadioEngine.isTunerActive())
        assertFalse(RadioEngine.state.value.playing)
        assertTrue("Engine stays started in standby", RadioEngine.isStarted())
    }
}
