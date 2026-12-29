package app.mg4dash.radio

import android.media.AudioManager
import app.mg4dash.radio.model.DabStation
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RdsFlags
import app.mg4dash.radio.store.RadioStore
import app.mg4dash.radio.tuner.MockRadioTunerBackend
import app.mg4dash.radio.tuner.RadioTunerBackend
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
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.TimeUnit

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
        assertTrue("Clicking/tuning an FM station must start playback", RadioEngine.state.value.playing)
        assertFalse("Clicking/tuning an FM station must unmute", mock.isMuted)
        assertTrue("Clicking/tuning an FM station must acquire audio focus", mock.hasAudioFocus)
    }

    @Test fun dabTuningStartsPlaybackAndUnmutes() {
        RadioEngine.pause()
        assertFalse(RadioEngine.state.value.playing)
        assertTrue(mock.isMuted)
        val target = mock.mockDabStations[1]
        RadioEngine.tuneDab(target)
        assertEquals(target.serviceId, RadioEngine.state.value.dabServiceId)
        assertTrue("Clicking/tuning a DAB station must start playback", RadioEngine.state.value.playing)
        assertFalse("Clicking/tuning a DAB station must unmute", mock.isMuted)
        assertTrue("Clicking/tuning a DAB station must acquire audio focus", mock.hasAudioFocus)
    }

    @Test fun customAmNamePropagatesToStationLists() {
        RadioEngine.toggleAnalogFavorite(RadioBands.AM, 864, "")
        RadioEngine.setAmName(864, "France Bleu")
        val fav = RadioEngine.state.value.amFavorites.firstOrNull { it.channelNumber == 864 }
        assertEquals("France Bleu", fav?.programService)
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

    @Test fun dabDlsClearedOnBandSwitchToFmAndEchoBlocked() {
        RadioEngine.setBand(RadioBands.DAB)
        RadioEngine.tuneDab(mock.mockDabStations[0])
        RadioEngine.onDabDlsText("Cauet sur Europe 2")
        assertEquals("Cauet sur Europe 2", RadioEngine.state.value.dabDls)
        assertEquals("Cauet sur Europe 2", RadioEngine.state.value.radioText)
        assertEquals("", RadioEngine.state.value.fmRadioText)

        // Even if an empty DLS arrives right before leaving DAB+, the last non-empty DLS filter stays armed
        RadioEngine.onDabDlsText("")

        // Switch DAB+ -> FM: subtitle must be immediately cleared (no DAB+ DLS leak)
        RadioEngine.setBand(RadioBands.FM)
        assertEquals(RadioBands.FM, RadioEngine.state.value.band)
        assertEquals("", RadioEngine.state.value.dabDls)
        // MockRadioTunerBackend emits mock FM RT only for known frequencies; verify no Europe 2 DAB DLS leaked
        assertFalse(RadioEngine.state.value.radioText.contains("Cauet", ignoreCase = true))

        // Tune to an FM station with no mock RT, then simulate SAIC HAL echoing stale DAB+ DLS (case/spaces variant)
        RadioEngine.tuneAnalog(RadioBands.FM, 99900)
        assertEquals("", RadioEngine.state.value.radioText)
        assertEquals("", RadioEngine.state.value.fmRadioText)
        RadioEngine.onRdsText("  CAUET   SUR EUROPE 2 ")
        assertEquals("Stale DAB+ DLS echoed onto FM must be dropped", "", RadioEngine.state.value.radioText)
        assertEquals("", RadioEngine.state.value.fmRadioText)

        // Late asynchronous DAB+ callback while on FM must not pollute FM subtitle
        RadioEngine.onDabDlsText("Late DAB Show")
        assertEquals("", RadioEngine.state.value.radioText)
        assertEquals("", RadioEngine.state.value.dabDls)
        assertEquals("", RadioEngine.state.value.fmRadioText)

        // Fresh genuine FM RT must still be accepted
        RadioEngine.onRdsText("Sud Radio - Grand Matin")
        assertEquals("Sud Radio - Grand Matin", RadioEngine.state.value.fmRadioText)
        assertEquals("Sud Radio - Grand Matin", RadioEngine.state.value.radioText)
        assertEquals("", RadioEngine.state.value.dabDls)
    }

    @Test fun fmRtClearedOnBandSwitchToDabAndAmNeverShowsSubtitle() {
        RadioEngine.setBand(RadioBands.FM)
        RadioEngine.tuneAnalog(RadioBands.FM, 99300)
        RadioEngine.onRdsText("NRJ - Hit Music Only")
        assertEquals("NRJ - Hit Music Only", RadioEngine.state.value.fmRadioText)
        assertEquals("NRJ - Hit Music Only", RadioEngine.state.value.radioText)

        // Switch FM -> DAB+: FM RT cleared; late FM RT ignored on DAB+
        RadioEngine.setBand(RadioBands.DAB)
        assertEquals("", RadioEngine.state.value.fmRadioText)
        RadioEngine.onRdsText("Late FM RT")
        assertFalse(RadioEngine.state.value.radioText.contains("Late FM RT"))

        // Switch to AM (enable AM band first via prefs)
        app.mg4dash.system.Prefs(RuntimeEnvironment.getApplication()).radioDashAm = true
        RadioEngine.setBand(RadioBands.AM)
        assertEquals(RadioBands.AM, RadioEngine.state.value.band)
        assertEquals("", RadioEngine.state.value.radioText)
        // Late FM RT and late DAB DLS must never show on AM
        RadioEngine.onRdsText("Leaked FM on AM")
        RadioEngine.onDabDlsText("Leaked DAB on AM")
        assertEquals("", RadioEngine.state.value.radioText)
        assertEquals("", RadioEngine.state.value.fmRadioText)
        assertEquals("", RadioEngine.state.value.dabDls)
    }

    @Test fun stationChangesClearPreviousSubtitleAndBlockImmediateEcho() {
        // FM station A -> FM station B
        RadioEngine.setBand(RadioBands.FM)
        RadioEngine.tuneAnalog(RadioBands.FM, 103500)
        RadioEngine.onRdsText("Cauet sur Europe 2")
        assertEquals("Cauet sur Europe 2", RadioEngine.state.value.radioText)

        RadioEngine.tuneAnalog(RadioBands.FM, 99900)
        assertEquals("", RadioEngine.state.value.radioText)
        // Immediate stale RT echo from previous FM station before RDS lock on 99.9
        RadioEngine.onRdsText("Cauet sur Europe 2")
        assertEquals("", RadioEngine.state.value.radioText)
        // Genuine new RT on 99.9 passes
        RadioEngine.onRdsText("Sud Radio Direct")
        assertEquals("Sud Radio Direct", RadioEngine.state.value.radioText)

        // DAB station A -> DAB station B via onDabMainInfo
        RadioEngine.setBand(RadioBands.DAB)
        RadioEngine.tuneDab(mock.mockDabStations[0])
        RadioEngine.onDabDlsText("Emission Station A")
        assertEquals("Emission Station A", RadioEngine.state.value.dabDls)

        val stB = mock.mockDabStations[1]
        RadioEngine.onDabMainInfo(stB.frequencyKhz, stB.serviceId, stB.ensembleId, stB.pty)
        assertEquals("", RadioEngine.state.value.dabDls)
        assertEquals("", RadioEngine.state.value.radioText)
        // Immediate stale DLS echo from station A dropped
        RadioEngine.onDabDlsText("Emission Station A")
        assertEquals("", RadioEngine.state.value.dabDls)
        // Genuine new DLS on station B accepted
        RadioEngine.onDabDlsText("Emission Station B")
        assertEquals("Emission Station B", RadioEngine.state.value.dabDls)
    }

    @Test fun audioFocusLossUnmutesSharedDspChannelAndPauseWithoutFocusNeverMutes() {
        // Start playing FM (radio has focus, unmuted)
        RadioEngine.setBand(RadioBands.FM)
        RadioEngine.tuneAnalog(RadioBands.FM, 99300)
        assertTrue(RadioEngine.state.value.playing)
        assertTrue(mock.hasAudioFocus)
        assertFalse(mock.isMuted)

        // User pauses radio while holding focus -> mutes hardware
        RadioEngine.pause()
        assertFalse(RadioEngine.state.value.playing)
        assertTrue(mock.isMuted)

        // Android Auto takes audio focus -> AUDIOFOCUS_LOSS MUST unmute shared DSP channel 0
        // and abandon focus so AA music is never silenced!
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS, hadFocus = true)
        assertFalse(RadioEngine.state.value.playing)
        assertFalse("AUDIOFOCUS_LOSS must unmute shared DSP bus 0 for Android Auto", mock.isMuted)
        assertFalse("AUDIOFOCUS_LOSS must abandon audio focus", mock.hasAudioFocus)

        // Calling pause() again while radio does NOT have focus must NEVER mute DSP bus 0
        RadioEngine.pause()
        assertFalse("pause() without focus must not mute active Android Auto/BT audio", mock.isMuted)
    }

    @Test fun transientAudioFocusLossUnmutesAndResumesOrReMutesOnGain() {
        RadioEngine.setBand(RadioBands.FM)
        RadioEngine.tuneAnalog(RadioBands.FM, 99300)
        assertTrue(RadioEngine.state.value.playing)
        assertFalse(mock.isMuted)

        // Transient loss while playing -> pauses radio and unmutes shared DSP channel 0
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, hadFocus = true)
        assertFalse(RadioEngine.state.value.playing)
        assertFalse(mock.isMuted)

        // Calling pause() while transient focus is lost must NOT mute DSP channel 0
        RadioEngine.pause()
        assertFalse("pause() during transient loss must not mute active transient audio", mock.isMuted)

        // Focus returns -> because user paused manually during transient loss, stays paused & re-mutes
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN, hadFocus = true)
        assertFalse(RadioEngine.state.value.playing)
        assertTrue("Re-mute on gain when user manually paused radio", mock.isMuted)

        // Resume playing, then transient loss + gain without manual pause -> resumes automatically
        RadioEngine.play()
        assertTrue(RadioEngine.state.value.playing)
        assertFalse(mock.isMuted)
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, hadFocus = true)
        assertFalse(RadioEngine.state.value.playing)
        assertFalse(mock.isMuted)
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN, hadFocus = true)
        assertTrue(RadioEngine.state.value.playing)
        assertFalse(mock.isMuted)

        // CAN_DUCK while playing keeps playing; CAN_DUCK while manually paused never unmutes!
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, hadFocus = true)
        assertTrue("CAN_DUCK must keep radio playing", RadioEngine.state.value.playing)
        RadioEngine.pause()
        assertTrue(mock.isMuted)
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, hadFocus = true)
        assertTrue("CAN_DUCK must never unmute a manually paused radio", mock.isMuted)
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, hadFocus = true)
        assertTrue("LOSS_TRANSIENT must never unmute a manually paused radio", mock.isMuted)
    }

    @Test fun fullFmScanCollectsStationsStopsAtWraparoundRestoresFreqAndShowsDoneBanner() {
        RadioEngine.setBand(RadioBands.FM)
        RadioEngine.tuneAnalog(RadioBands.FM, 102700)
        assertEquals(102700, RadioEngine.state.value.frequencyKhz)

        RadioEngine.startScan()
        assertTrue(RadioEngine.state.value.scanning)
        assertEquals(-1, RadioEngine.state.value.scanDoneCount)

        // Advance virtual clock in 500 ms ticks until wraparound finishes the full band scan
        var steps = 0
        while (RadioEngine.state.value.scanning && steps < 60) {
            ShadowLooper.idleMainLooper(500L, TimeUnit.MILLISECONDS)
            steps++
        }

        assertFalse("FM scan should complete cleanly at wraparound", RadioEngine.state.value.scanning)
        assertEquals("Original FM frequency must be restored after scan", 102700, RadioEngine.state.value.frequencyKhz)
        assertEquals("All 6 mock FM stations must be discovered", mock.mockFmStations.size, RadioEngine.state.value.fmStations.size)
        assertEquals("End-of-scan banner must report discovered station count", mock.mockFmStations.size, RadioEngine.state.value.scanDoneCount)

        // Still visible at 9 s, cleared at 10 s
        ShadowLooper.idleMainLooper(9L, TimeUnit.SECONDS)
        assertEquals(mock.mockFmStations.size, RadioEngine.state.value.scanDoneCount)

        ShadowLooper.idleMainLooper(2L, TimeUnit.SECONDS)
        assertEquals(-1, RadioEngine.state.value.scanDoneCount)
    }

    @Test fun dabScanShowsDoneCountForTenSecondsAndClearsOnBandSwitch() {
        RadioEngine.setBand(RadioBands.DAB)
        RadioEngine.startScan()
        assertFalse("Mock DAB scan completes synchronously via onDabStationList", RadioEngine.state.value.scanning)
        assertEquals(mock.mockDabStations.size, RadioEngine.state.value.scanDoneCount)

        // Switching band clears the banner immediately
        RadioEngine.setBand(RadioBands.FM)
        assertEquals(-1, RadioEngine.state.value.scanDoneCount)
    }

    @Test fun nonMockGuardsBlockEarlyRtStaleFreqAndAllowSameStationAfterGrace() {
        RadioEngine.stop()
        val ctx = RuntimeEnvironment.getApplication()
        val hwBackend = object : RadioTunerBackend {
            override val isMock: Boolean = false
            override val hasDabModule: Boolean = true
            override var isMuted: Boolean = false
            override var hasAudioFocus: Boolean = true
            override fun start(listener: RadioTunerBackend.Listener) {}
            override fun stop() {}
            override fun openBand(band: Int): Boolean = true
            override fun tuneAnalog(band: Int, frequencyKhz: Int) {}
            override fun tuneDab(station: DabStation) {}
            override fun stepAnalog(forward: Boolean) {}
            override fun seekAnalog(forward: Boolean) {}
            override fun scanAnalog(forward: Boolean) {}
            override fun cancelAnalog() {}
            override fun stepDab(forward: Boolean) {}
            override fun scanDab(forward: Boolean) {}
            override fun queryDabStationList() {}
            override fun setDabServiceFollow(enabled: Boolean) {}
            override fun setDabAnnouncements(flags: Int) {}
            override fun stopDabAnnouncement() {}
            override fun setRdsConfig(flags: Int) {}
            override fun setMute(muted: Boolean) { isMuted = muted }
            override fun requestAudioFocus(band: Int): Boolean { hasAudioFocus = true; return true }
            override fun abandonAudioFocus() { hasAudioFocus = false }
        }
        RadioEngine.start(ctx, hwBackend)
        val europe2Dab = DabStation(10, "EUROPE 2", 0xF219L, "M2", 0xF002, 25, 0, 216928)
        RadioEngine.onDabStationList(listOf(europe2Dab))
        RadioEngine.tuneDab(europe2Dab)
        RadioEngine.onDabDlsText("Cauet sur Europe 2")
        assertEquals("Cauet sur Europe 2", RadioEngine.state.value.dabDls)

        // Switch to FM 99.9 (different station: Sud Radio, PI 0xF212)
        RadioEngine.tuneAnalog(RadioBands.FM, 99900)

        // 1) Stale old-frequency onProgramChanged within PENDING_FREQ_GUARD_MS (1200ms) is ignored
        ShadowSystemClock.advanceBy(Duration.ofMillis(200))
        RadioEngine.onProgramChanged(RadioBands.FM, 103500, "EUROPE 2", 0xF219, true)
        assertEquals(99900, RadioEngine.state.value.frequencyKhz)

        // 2) Pre-lock RT dropped while pendingFmFreqKhz is armed
        RadioEngine.onRdsText("Sud Radio - Early Pre-Lock")
        assertEquals("", RadioEngine.state.value.fmRadioText)

        // 3) Lock frequency via onProgramChanged, but within FM_RT_SETTLE_MS (500ms) early RT is still dropped
        RadioEngine.onProgramChanged(RadioBands.FM, 99900, "SUDRADIO", 0xF212, true)
        RadioEngine.onRdsText("Sud Radio - Early Settle")
        assertEquals("", RadioEngine.state.value.fmRadioText)

        // 4) Past settle + grace (3s), stale DAB+ DLS echoed onto a DIFFERENT FM station is STILL dropped
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        RadioEngine.onRdsMainInfo(99900, "SUDRADIO", 0xF212)
        RadioEngine.onRdsText("Cauet sur Europe 2")
        assertEquals("", RadioEngine.state.value.fmRadioText)

        // 5) Genuine FM RT on Sud Radio is accepted
        RadioEngine.onRdsText("Sud Radio - Direct")
        assertEquals("Sud Radio - Direct", RadioEngine.state.value.fmRadioText)

        // 6) Switch back to DAB+ Europe 2, then to SAME station on FM (PI 0xF219):
        //    blocked before grace, accepted once RDS confirms same PI past STALE_RT_GRACE_MS!
        RadioEngine.tuneDab(europe2Dab)
        RadioEngine.onDabDlsText("Cauet sur Europe 2")
        RadioEngine.tuneAnalog(RadioBands.FM, 103500)
        RadioEngine.onProgramChanged(RadioBands.FM, 103500, "EUROPE 2", 0xF219, true)
        RadioEngine.onRdsMainInfo(103500, "EUROPE 2", 0xF219)
        ShadowSystemClock.advanceBy(Duration.ofMillis(800))
        RadioEngine.onRdsText("Cauet sur Europe 2")
        assertEquals("Blocked before STALE_RT_GRACE_MS", "", RadioEngine.state.value.fmRadioText)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        RadioEngine.onRdsText("Cauet sur Europe 2")
        assertEquals("Same-station FM RT accepted past grace", "Cauet sur Europe 2", RadioEngine.state.value.fmRadioText)
    }

    @Test fun fmScanTerminatesPromptlyWithZeroOrSingleStation() {
        RadioEngine.stop()
        val ctx = RuntimeEnvironment.getApplication()
        var singleStationMode = false
        var listenerRef: RadioTunerBackend.Listener? = null
        val stubBackend = object : RadioTunerBackend {
            override val isMock: Boolean = true
            override val hasDabModule: Boolean = true
            override var isMuted: Boolean = false
            override var hasAudioFocus: Boolean = true
            override fun start(listener: RadioTunerBackend.Listener) { listenerRef = listener }
            override fun stop() { listenerRef = null }
            override fun openBand(band: Int): Boolean = true
            override fun tuneAnalog(band: Int, frequencyKhz: Int) {
                listenerRef?.onProgramChanged(band, frequencyKhz, "", 0, true)
            }
            override fun tuneDab(station: DabStation) {}
            override fun stepAnalog(forward: Boolean) {}
            override fun seekAnalog(forward: Boolean) {
                if (singleStationMode) {
                    listenerRef?.onProgramChanged(RadioBands.FM, 99300, "NRJ", 0xF220, true)
                }
                // In 0-station mode, tuner never finds a broadcast carrier
            }
            override fun scanAnalog(forward: Boolean) {}
            override fun cancelAnalog() {}
            override fun stepDab(forward: Boolean) {}
            override fun scanDab(forward: Boolean) {}
            override fun queryDabStationList() {}
            override fun setDabServiceFollow(enabled: Boolean) {}
            override fun setDabAnnouncements(flags: Int) {}
            override fun stopDabAnnouncement() {}
            override fun setRdsConfig(flags: Int) {}
            override fun setMute(muted: Boolean) { isMuted = muted }
            override fun requestAudioFocus(band: Int): Boolean { hasAudioFocus = true; return true }
            override fun abandonAudioFocus() { hasAudioFocus = false }
        }
        RadioEngine.start(ctx, stubBackend)
        RadioEngine.setBand(RadioBands.FM)
        RadioEngine.tuneAnalog(RadioBands.FM, 101500)

        // Case 1: 0 stations -> finishes at 15 s stall watchdog (well below 15 min ceiling)
        singleStationMode = false
        RadioEngine.startScan()
        assertTrue(RadioEngine.state.value.scanning)
        var ticks = 0
        while (RadioEngine.state.value.scanning && ticks < 40) {
            ShadowLooper.idleMainLooper(500L, TimeUnit.MILLISECONDS)
            ticks++
        }
        assertFalse("0-station FM scan must finish at 15 s stall watchdog", RadioEngine.state.value.scanning)
        assertEquals(0, RadioEngine.state.value.scanDoneCount)
        assertEquals(101500, RadioEngine.state.value.frequencyKhz)

        // Case 2: 1 station -> finishes on single-station wraparound right after 1 s dwell
        singleStationMode = true
        RadioEngine.startScan()
        assertTrue(RadioEngine.state.value.scanning)
        ticks = 0
        while (RadioEngine.state.value.scanning && ticks < 20) {
            ShadowLooper.idleMainLooper(500L, TimeUnit.MILLISECONDS)
            ticks++
        }
        assertFalse("1-station FM scan must finish promptly on wraparound", RadioEngine.state.value.scanning)
        assertEquals(1, RadioEngine.state.value.scanDoneCount)
        assertEquals(101500, RadioEngine.state.value.frequencyKhz)
    }
}
