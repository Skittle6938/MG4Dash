package app.mg4dash.radio

import android.media.AudioManager
import app.mg4dash.radio.model.DabStation
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RadioStation
import app.mg4dash.radio.model.RdsFlags
import app.mg4dash.radio.store.RadioStore
import app.mg4dash.radio.tuner.MockRadioTunerBackend
import app.mg4dash.radio.tuner.RadioTunerBackend
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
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

        // Transient loss while playing -> pauses radio, unmutes shared DSP channel 0, and drops hasAudioFocus
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, hadFocus = true)
        assertFalse(RadioEngine.state.value.playing)
        assertFalse(mock.isMuted)
        assertFalse("hasAudioFocus must be false during LOSS_TRANSIENT", mock.hasAudioFocus)

        // Calling pause() TWICE while transient focus is lost must NEVER mute DSP channel 0
        RadioEngine.pause()
        RadioEngine.pause()
        assertFalse("Repeated pause() during transient loss must not mute active transient audio", mock.isMuted)

        // Focus returns -> because user paused manually during transient loss, stays paused & re-mutes
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN, hadFocus = true)
        assertFalse(RadioEngine.state.value.playing)
        assertTrue(mock.hasAudioFocus)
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

        // CAN_DUCK while playing keeps playing; CAN_DUCK while manually paused never unmutes;
        // LOSS_TRANSIENT (-2) when not skipped by Focus.skip unmutes DSP bus 0 unconditionally (Siri/assistant parity)
        // and re-mutes on subsequent GAIN (+1) because stoppedByUser == true.
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, hadFocus = true)
        assertTrue("CAN_DUCK must keep radio playing", RadioEngine.state.value.playing)
        RadioEngine.pause()
        assertTrue(mock.isMuted)
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, hadFocus = true)
        assertTrue("CAN_DUCK must never unmute a manually paused radio", mock.isMuted)
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, hadFocus = true)
        assertFalse("LOSS_TRANSIENT must unmute shared DSP bus 0 on A9 so voice/call audio is never silenced", mock.isMuted)
        assertFalse(mock.hasAudioFocus)
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_GAIN, hadFocus = true)
        assertTrue("GAIN after LOSS_TRANSIENT must re-mute a manually paused radio", mock.isMuted)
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
            override fun scanDab(start: Boolean) {}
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
            override fun scanDab(start: Boolean) {}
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

    @Test fun autoFmOffBlocksFallbackAndOnSwitchesWithFocus() {
        val ctx = RuntimeEnvironment.getApplication()
        // Populate FM frequency -> PI mapping matching FRANCE INTER (0xF201)
        val logos = app.mg4dash.radio.core.FmLogoStore.get(ctx)
        logos.rememberPi(87800, 0xF201)
        RadioEngine.setBand(RadioBands.DAB)
        RadioEngine.tuneDab(mock.mockDabStations[0]) // FRANCE INTER, sid 0xF201
        assertTrue(RadioEngine.state.value.playing)

        // With Auto FM OFF, handleFallbackAction(TO_FM) must NEVER switch band
        app.mg4dash.radio.core.DabFallback.setOn(ctx, false)
        RadioEngine.handleFallbackAction(app.mg4dash.radio.core.DabFallback.TO_FM)
        assertEquals("Auto FM OFF must stay on DAB+", RadioBands.DAB, RadioEngine.state.value.band)

        // With Auto FM ON, handleFallbackAction(TO_FM) switches to FM 87800 and TRY_DAB probes back
        app.mg4dash.radio.core.DabFallback.setOn(ctx, true)
        RadioEngine.handleFallbackAction(app.mg4dash.radio.core.DabFallback.TO_FM)
        assertEquals(RadioBands.FM, RadioEngine.state.value.band)
        assertEquals(87800, RadioEngine.state.value.frequencyKhz)
        RadioEngine.handleFallbackAction(app.mg4dash.radio.core.DabFallback.TRY_DAB)
        assertEquals(RadioBands.DAB, RadioEngine.state.value.band)
        app.mg4dash.radio.core.DabFallback.setOn(ctx, false)
    }

    @Test fun hardwareDabScanPollsUntilStableAndStopsWithScanFalse() {
        RadioEngine.stop()
        val ctx = RuntimeEnvironment.getApplication()
        val scanDabCalls = ArrayList<Boolean>()
        var queries = 0
        var listenerRef: RadioTunerBackend.Listener? = null
        val hwBackend = object : RadioTunerBackend {
            override val isMock: Boolean = false
            override val hasDabModule: Boolean = true
            override var isMuted: Boolean = false
            override var hasAudioFocus: Boolean = true
            override fun start(listener: RadioTunerBackend.Listener) { listenerRef = listener }
            override fun stop() { listenerRef = null }
            override fun openBand(band: Int): Boolean = true
            override fun tuneAnalog(band: Int, frequencyKhz: Int) {}
            override fun tuneDab(station: DabStation) {}
            override fun stepAnalog(forward: Boolean) {}
            override fun seekAnalog(forward: Boolean) {}
            override fun scanAnalog(forward: Boolean) {}
            override fun cancelAnalog() {}
            override fun stepDab(forward: Boolean) {}
            override fun scanDab(start: Boolean) { scanDabCalls.add(start) }
            override fun queryDabStationList() {
                queries++
                if (queries == 1) {
                    // Partial first multiplex arrives at 3 s — scan must NOT finish yet!
                    listenerRef?.onDabStationList(listOf(mock.mockDabStations[0]))
                } else {
                    // Full list settles at 6 s+
                    listenerRef?.onDabStationList(mock.mockDabStations)
                }
            }
            override fun setDabServiceFollow(enabled: Boolean) {}
            override fun setDabAnnouncements(flags: Int) {}
            override fun stopDabAnnouncement() {}
            override fun setRdsConfig(flags: Int) {}
            override fun setMute(muted: Boolean) { isMuted = muted }
            override fun requestAudioFocus(band: Int): Boolean { hasAudioFocus = true; return true }
            override fun abandonAudioFocus() { hasAudioFocus = false }
        }
        RadioEngine.start(ctx, hwBackend)
        RadioEngine.setBand(RadioBands.DAB)
        queries = 0
        scanDabCalls.clear()

        RadioEngine.startScan()
        assertTrue(RadioEngine.state.value.scanning)
        assertEquals(listOf(true), scanDabCalls)

        // After 3 s (first partial multiplex), scan must still be running
        ShadowLooper.idleMainLooper(3L, TimeUnit.SECONDS)
        assertTrue("Hardware DAB scan must not stop on first partial multiplex", RadioEngine.state.value.scanning)

        // Advance to 18 s (past 15 s min settle with >= 3 stable polls) -> scan completes cleanly and calls scanDab(false)
        repeat(5) { ShadowLooper.idleMainLooper(3L, TimeUnit.SECONDS) }
        assertFalse("Hardware DAB scan should settle after >=15s and 3 stable polls", RadioEngine.state.value.scanning)
        assertEquals(listOf(true, false), scanDabCalls)
        assertEquals(mock.mockDabStations.size, RadioEngine.state.value.scanDoneCount)
    }

    @Test fun dspHal20BlocksDabAndUsesAutoStoreScanList() {
        RadioEngine.stop()
        val ctx = RuntimeEnvironment.getApplication()
        RadioStore.get(ctx).band = RadioBands.DAB
        var dabCalled = false
        var scanAnalogCalled = false
        var tuneAnalogCalls = 0
        val dspBackend = object : RadioTunerBackend {
            override val isMock: Boolean = false
            override val isDsp: Boolean = true
            override val hasDabModule: Boolean = false
            override var isMuted: Boolean = false
            override var hasAudioFocus: Boolean = true
            override fun start(listener: RadioTunerBackend.Listener) {}
            override fun stop() {}
            override fun openBand(band: Int): Boolean { if (band == RadioBands.DAB) dabCalled = true; return true }
            override fun tuneAnalog(band: Int, frequencyKhz: Int) { tuneAnalogCalls++ }
            override fun tuneDab(station: DabStation) { dabCalled = true }
            override fun stepAnalog(forward: Boolean) {}
            override fun seekAnalog(forward: Boolean) {}
            override fun scanAnalog(forward: Boolean) { scanAnalogCalled = true }
            override fun cancelAnalog() {}
            override fun stepDab(forward: Boolean) { dabCalled = true }
            override fun scanDab(start: Boolean) { dabCalled = true }
            override fun queryDabStationList() { dabCalled = true }
            override fun setDabServiceFollow(enabled: Boolean) { dabCalled = true }
            override fun setDabAnnouncements(flags: Int) { dabCalled = true }
            override fun stopDabAnnouncement() { dabCalled = true }
            override fun setRdsConfig(flags: Int) {}
            override fun setMute(muted: Boolean) { isMuted = muted }
            override fun requestAudioFocus(band: Int): Boolean { hasAudioFocus = true; return true }
            override fun abandonAudioFocus() { hasAudioFocus = false }
        }
        RadioEngine.start(ctx, dspBackend)
        assertEquals("DSP without DAB must fall back to FM on activation", RadioBands.FM, RadioEngine.state.value.band)
        assertFalse("DSP tuner must never call any DAB method", dabCalled)
        assertEquals(listOf(RadioBands.FM), RadioEngine.state.value.availableBands)

        // Start FM scan on DSP -> delegates to scanAnalog (auto_store) instead of tune(87500) FmAmScan loop
        RadioEngine.tuneAnalog(RadioBands.FM, 99300)
        tuneAnalogCalls = 0
        RadioEngine.startScan()
        assertTrue(RadioEngine.state.value.scanning)
        assertTrue("DSP scan must invoke scanAnalog(auto_store)", scanAnalogCalled)
        assertEquals("DSP scan must not run manual tune(87500) loop", 0, tuneAnalogCalls)

        // Simulate ProgramList.OnCompleteListener delivering auto_store results
        val discovered = listOf(
            app.mg4dash.radio.model.RadioStation(88200, 0, RadioBands.FM, "CULTURE", piCode = 0xF202),
            app.mg4dash.radio.model.RadioStation(103500, 0, RadioBands.FM, "EUROPE 2", piCode = 0xF219),
        )
        RadioEngine.onAnalogScanList(RadioBands.FM, discovered)
        assertFalse(RadioEngine.state.value.scanning)
        assertEquals(2, RadioEngine.state.value.scanDoneCount)
        assertEquals(99300, RadioEngine.state.value.frequencyKhz)
        assertTrue(RadioEngine.state.value.fmStations.any { it.channelNumber == 103500 })

        // Verify tuneDab() and reloadFromStore() strictly refuse DAB on non-DAB DSP tuner
        RadioEngine.tuneDab(mock.mockDabStations.first())
        assertEquals("tuneDab on non-DAB DSP must keep FM", RadioBands.FM, RadioEngine.state.value.band)
        assertFalse("tuneDab on non-DAB DSP must never call DAB methods", dabCalled)
        RadioStore.get(ctx).band = RadioBands.DAB
        RadioEngine.reloadFromStore()
        assertEquals("reloadFromStore on non-DAB DSP must force FM", RadioBands.FM, RadioEngine.state.value.band)

        // Verify AM band classification & Indonesia ITU folder code
        assertEquals(RadioBands.AM, app.mg4dash.radio.tuner.CarRadioTunerBackend.classifyAnalogBand(864, RadioBands.AM, null))
        assertEquals(RadioBands.AM, app.mg4dash.radio.tuner.CarRadioTunerBackend.classifyAnalogBand(1701, RadioBands.AM, null))
        assertTrue(app.mg4dash.radio.core.FmLogoStore.fmdxDir("ID").endsWith("/INS/"))

        // Verify MediaHub reflects active integrated RadioEngine band directly (including on _P without browserControllers)
        assertEquals(app.mg4dash.media.MediaHub.RADIO_FM, app.mg4dash.media.MediaHub.currentBandSource())
        assertEquals(listOf(app.mg4dash.media.MediaHub.RADIO_FM), app.mg4dash.media.MediaHub.radioBands(am = false, dab = false))
    }

    @Test fun dabRescanWithPreExistingListDoesNotStopEarlyBeforeCallbacks() {
        RadioEngine.stop()
        val ctx = RuntimeEnvironment.getApplication()
        RadioStore.get(ctx).replaceDabStations(mock.mockDabStations)
        val scanDabCalls = ArrayList<Boolean>()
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
            override fun scanDab(start: Boolean) { scanDabCalls.add(start) }
            override fun queryDabStationList() { /* silent until hardware finishes */ }
            override fun setDabServiceFollow(enabled: Boolean) {}
            override fun setDabAnnouncements(flags: Int) {}
            override fun stopDabAnnouncement() {}
            override fun setRdsConfig(flags: Int) {}
            override fun setMute(muted: Boolean) { isMuted = muted }
            override fun requestAudioFocus(band: Int): Boolean { hasAudioFocus = true; return true }
            override fun abandonAudioFocus() { hasAudioFocus = false }
        }
        RadioEngine.start(ctx, hwBackend)
        RadioEngine.setBand(RadioBands.DAB)
        RadioEngine.startScan()
        assertTrue(RadioEngine.state.value.scanning)

        // Advance 21 s without any fresh onDabStationList callback -> must NOT cut short at 15 s on stale pre-existing list!
        repeat(7) { ShadowLooper.idleMainLooper(3L, TimeUnit.SECONDS) }
        assertTrue("DAB rescan must not settle early on stale pre-existing station list", RadioEngine.state.value.scanning)

        // Advance to 30 s max -> finishes cleanly
        repeat(3) { ShadowLooper.idleMainLooper(3L, TimeUnit.SECONDS) }
        assertFalse(RadioEngine.state.value.scanning)
        assertEquals(listOf(true, false), scanDabCalls)
    }

    @Test fun radioMediaBrowserServiceSkipsEngineInMaintenance() {
        RadioEngine.stop()
        val ctx = RuntimeEnvironment.getApplication()
        app.mg4dash.system.Prefs(ctx).valetMode = true
        try {
            val ctrl = org.robolectric.Robolectric.buildService(RadioMediaBrowserService::class.java).create()
            assertFalse("RadioMediaBrowserService must not start RadioEngine in maintenance mode", RadioEngine.isStarted())
            org.junit.Assert.assertNull(ctrl.get().onGetRoot("com.android.systemui", 1000, null))
            ctrl.destroy()
        } finally {
            app.mg4dash.system.Prefs(ctx).valetMode = false
        }
    }

    @Test fun resolvesDabFavoriteAcrossCitiesAndFmFavoriteByPi() {
        val ctx = RuntimeEnvironment.getApplication()
        val store = RadioStore.get(ctx)
        // Old city favorite on ensemble 0x9999 / idx 5 vs live local multiplex M1 (0xF001 / idx 12)
        val oldCityFav = DabStation(10, "FRANCE INTER", 0xF201L, "OLD", 0x9999, 5, 1, 178352)
        val resolvedBySid = RadioEngine.resolveDabStation(oldCityFav)
        assertEquals(0xF001, resolvedBySid.ensembleId)
        assertEquals(12, resolvedBySid.frequencyIndex)

        // Different serviceId in another city matched by station name -> remembers alternate code
        val diffSidFav = DabStation(10, "NRJ", 0xAAAAAL, "OLD", 0x8888, 3, 1, 178352)
        val resolvedByName = RadioEngine.resolveDabStation(diffSidFav)
        assertEquals(0xF220L, resolvedByName.serviceId)
        assertTrue(0xF220L in store.dabFavCodes(0xAAAAAL))

        // FM favorite out of area resolves via remembered PI onto local scanned frequency
        store.addFavorite(app.mg4dash.radio.model.RadioStation(95500, 0, RadioBands.FM, "NRJ"))
        store.setFmFavPi(95500, 0xF220)
        store.replacePreScanned(RadioBands.FM, listOf(app.mg4dash.radio.model.RadioStation(100300, 0, RadioBands.FM, "NRJ")))
        app.mg4dash.radio.core.FmLogoStore.get(ctx).rememberPi(100300, 0xF220)
        RadioEngine.reloadFromStore()
        RadioEngine.tuneAnalog(RadioBands.FM, 95500)
        assertEquals("Out-of-area FM favorite should follow local PI frequency", 100300, RadioEngine.state.value.frequencyKhz)
        assertEquals(100300, store.fmFavAt(95500))
    }

    @Test fun hardenedFmScanIgnoresAfJumpsPreservesListOnZeroAndStopsOnPauseAndFocusLoss() {
        RadioEngine.stop()
        val ctx = RuntimeEnvironment.getApplication()
        val store = RadioStore.get(ctx)
        store.replacePreScanned(RadioBands.FM, listOf(app.mg4dash.radio.model.RadioStation(99300, 0, RadioBands.FM, "NRJ")))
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
            override fun scanDab(start: Boolean) {}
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
        RadioEngine.setBand(RadioBands.FM)
        RadioEngine.tuneAnalog(RadioBands.FM, 99300)

        // 0-station scan (parking garage) preserves existing pre_scanned_table
        RadioEngine.startScan()
        assertTrue(RadioEngine.state.value.scanning)
        // Fake empty 87.5 MHz callback must be ignored
        RadioEngine.onProgramChanged(RadioBands.FM, 87500, "", 0, true)
        repeat(34) { ShadowLooper.idleMainLooper(500L, TimeUnit.MILLISECONDS) }
        assertFalse(RadioEngine.state.value.scanning)
        assertEquals(0, RadioEngine.state.value.scanDoneCount)
        assertEquals("Existing FM list preserved on 0-station scan", 1, RadioEngine.state.value.fmStations.size)

        // AF jump while dwelling (not waiting seek) must be ignored and not trigger premature wraparound
        RadioEngine.startScan()
        ShadowLooper.idleMainLooper(500L, TimeUnit.MILLISECONDS) // issues first seekAnalog
        RadioEngine.onProgramChanged(RadioBands.FM, 95000, "INTER", 0xF201, true) // lands on 95.0, now dwelling
        assertTrue(RadioEngine.state.value.scanning)
        RadioEngine.onProgramChanged(RadioBands.FM, 88000, "INTER", 0xF201, true) // AF jump backwards while dwelling -> ignored!
        assertTrue("AF jump while dwelling must not terminate scan", RadioEngine.state.value.scanning)
        assertEquals(95000, RadioEngine.state.value.frequencyKhz)

        // pause() stops ongoing scan cleanly
        RadioEngine.pause()
        assertFalse("pause() must stop scan", RadioEngine.state.value.scanning)

        // AUDIOFOCUS_LOSS stops ongoing scan cleanly
        RadioEngine.startScan()
        assertTrue(RadioEngine.state.value.scanning)
        RadioEngine.onAudioFocusChanged(AudioManager.AUDIOFOCUS_LOSS, hadFocus = true)
        assertFalse("AUDIOFOCUS_LOSS must stop scan", RadioEngine.state.value.scanning)
    }

    @Test fun announcementsTaCancelAndAmDisableSwitchOffAm() {
        val ctx = RuntimeEnvironment.getApplication()
        // FM TA announcement -> cancelAnnouncement dismisses and restores FM
        RadioEngine.setBand(RadioBands.FM)
        RadioEngine.tuneAnalog(RadioBands.FM, 107700)
        RadioEngine.onRdsTaInfo(107700, "107.7", true)
        assertTrue(RadioEngine.state.value.announcementActive)
        assertEquals("107.7", RadioEngine.state.value.announcementLabel)
        RadioEngine.cancelAnnouncement()
        assertFalse(RadioEngine.state.value.announcementActive)
        assertEquals("", RadioEngine.state.value.announcementLabel)

        // Turning AM OFF while listening to AM switches away cleanly in refreshBands()
        app.mg4dash.system.Prefs(ctx).radioDashAm = true
        RadioEngine.refreshBands()
        RadioEngine.setBand(RadioBands.AM)
        assertEquals(RadioBands.AM, RadioEngine.state.value.band)
        app.mg4dash.system.Prefs(ctx).radioDashAm = false
        RadioEngine.refreshBands()
        assertFalse("Disabling AM while on AM must switch away", RadioEngine.state.value.band == RadioBands.AM)
    }

    @Test fun setBandAndTunerReopenedNeverUnmuteWithoutAudioFocus() {
        RadioEngine.stop()
        val ctx = RuntimeEnvironment.getApplication()
        var unmutedCount = 0
        var denyFocus = false
        val backend = object : RadioTunerBackend {
            override val isMock: Boolean = false
            override val hasDabModule: Boolean = true
            override var isMuted: Boolean = false
            override var hasAudioFocus: Boolean = false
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
            override fun scanDab(start: Boolean) {}
            override fun queryDabStationList() {}
            override fun setDabServiceFollow(enabled: Boolean) {}
            override fun setDabAnnouncements(flags: Int) {}
            override fun stopDabAnnouncement() {}
            override fun setRdsConfig(flags: Int) {}
            override fun setMute(muted: Boolean) { isMuted = muted; if (!muted) unmutedCount++ }
            override fun requestAudioFocus(band: Int): Boolean {
                if (denyFocus) { hasAudioFocus = false; return false }
                hasAudioFocus = true; return true
            }
            override fun abandonAudioFocus() { hasAudioFocus = false }
        }
        RadioEngine.start(ctx, backend)
        RadioEngine.play()
        assertTrue(RadioEngine.state.value.playing)

        // Deny focus -> setBand must NOT unmute and must drop playing
        denyFocus = true
        backend.hasAudioFocus = false
        unmutedCount = 0
        RadioEngine.setBand(RadioBands.FM)
        assertEquals("setBand must not unmute when focus denied", 0, unmutedCount)
        assertFalse(RadioEngine.state.value.playing)

        // Re-enable playing then simulate tuner reopen while focus denied -> must not unmute
        denyFocus = false
        RadioEngine.play()
        denyFocus = true
        backend.hasAudioFocus = false
        unmutedCount = 0
        RadioEngine.onTunerReopened()
        assertEquals("onTunerReopened must not unmute without focus", 0, unmutedCount)
        assertFalse(RadioEngine.state.value.playing)
    }

    @Test fun multiEnsembleDabFavoritesToggleAndCycleWithoutInfiniteLoop() {
        val paris = DabStation(10, "FRANCE INTER", 0xF201L, "M1-Paris", 0xF001, 12, 1, 195936)
        val lyon = DabStation(10, "FRANCE INTER", 0xF201L, "M1-Lyon", 0xF002, 20, 1, 209936)
        val rtl = DabStation(10, "RTL", 0xF211L, "M2", 0xF003, 25, 1, 216928)
        RadioEngine.onDabStationList(listOf(paris, lyon, rtl))
        RadioEngine.setBand(RadioBands.DAB)
        RadioEngine.setFavOnly(true)
        assertTrue(RadioEngine.toggleDabFavorite(paris))
        assertTrue(RadioEngine.toggleDabFavorite(lyon))
        assertTrue(RadioEngine.toggleDabFavorite(rtl))
        assertEquals(3, RadioEngine.state.value.dabFavorites.size)

        // Cycling from Paris -> Lyon -> RTL must reach RTL instead of looping between index 0 and 1
        RadioEngine.tuneDab(paris)
        assertEquals(0xF001, RadioEngine.state.value.dabEnsembleId)
        RadioEngine.nextStation()
        assertEquals(0xF002, RadioEngine.state.value.dabEnsembleId)
        RadioEngine.nextStation()
        assertEquals(0xF211L, RadioEngine.state.value.dabServiceId)

        // Removing Lyon favorite keeps Paris favorite intact
        assertFalse(RadioEngine.toggleDabFavorite(lyon))
        assertEquals(2, RadioEngine.state.value.dabFavorites.size)
        assertTrue(RadioEngine.state.value.dabFavorites.any { it.serviceId == 0xF201L && it.ensembleId == 0xF001 })
    }

    @Test fun clusterSourceExtractionAndLogoUpdateIncrementsArtRev() {
        // ClusterOverlay.extractCarSourceCode parses both raw Numbers and SAIC AudioAttributes bundle
        assertEquals(3, app.mg4dash.radio.core.ClusterOverlay.extractCarSourceCode(3))
        val fakeAttr = object {
            @Suppress("unused")
            fun getBundle(): android.os.Bundle = android.os.Bundle().apply { putInt("key_car_source_type", 70) }
        }
        assertEquals(70, app.mg4dash.radio.core.ClusterOverlay.extractCarSourceCode(fakeAttr))
        org.junit.Assert.assertNull(app.mg4dash.radio.core.ClusterOverlay.extractCarSourceCode(null))

        // FmLogoStore.onUpdated increments RadioSnapshot.artRev so MutableStateFlow emits even for non-current tiles
        val ctx = RuntimeEnvironment.getApplication()
        val revBefore = RadioEngine.state.value.artRev
        app.mg4dash.radio.core.FmLogoStore.get(ctx).onUpdated?.invoke()
        ShadowLooper.idleMainLooper()
        assertTrue("Logo update must bump artRev", RadioEngine.state.value.artRev > revBefore)
    }

    @Test fun tunerReopenedOnNonDabDspForcesFmAndBandSwitchClearsAnnouncements() {
        RadioEngine.stop()
        val ctx = RuntimeEnvironment.getApplication()
        var dabAvailable = true
        val backend = object : RadioTunerBackend {
            override val isMock: Boolean = false
            override val isDsp: Boolean = true
            override val hasDabModule: Boolean get() = dabAvailable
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
            override fun scanDab(start: Boolean) {}
            override fun queryDabStationList() {}
            override fun setDabServiceFollow(enabled: Boolean) {}
            override fun setDabAnnouncements(flags: Int) {}
            override fun stopDabAnnouncement() {}
            override fun setRdsConfig(flags: Int) {}
            override fun setMute(muted: Boolean) { isMuted = muted }
            override fun requestAudioFocus(band: Int): Boolean { hasAudioFocus = true; return true }
            override fun abandonAudioFocus() { hasAudioFocus = false }
        }
        RadioStore.get(ctx).band = RadioBands.DAB
        RadioEngine.start(ctx, backend)
        assertEquals(RadioBands.DAB, RadioEngine.state.value.band)
        RadioEngine.onDabAnnouncement(true, "TRAFFIC")
        assertTrue(RadioEngine.state.value.announcementActive)

        // Switching band clears announcement banner cleanly
        RadioEngine.setBand(RadioBands.FM)
        assertFalse(RadioEngine.state.value.announcementActive)

        // Cold-boot reopen discovers DSP has no DAB -> onTunerReopened forces FM
        RadioEngine.setBand(RadioBands.DAB)
        assertEquals(RadioBands.DAB, RadioEngine.state.value.band)
        dabAvailable = false
        RadioEngine.onTunerReopened()
        assertEquals(RadioBands.FM, RadioEngine.state.value.band)
    }

    @Test fun dspFmScanPlaceholderRdsPsIsDiscardedAndRealNetworksKept() {
        // #282: HAL 2.0 DSP scan on SWI173 repeats a constant placeholder PS ("rockband") with pi == 0
        val bogus = listOf(
            RadioStation(87600, 0, RadioBands.FM, "rockband", piCode = 0),
            RadioStation(90100, 0, RadioBands.FM, "rockband", piCode = 0),
            RadioStation(95400, 0, RadioBands.FM, "rockband", piCode = 0),
            RadioStation(104200, 0, RadioBands.FM, "rockband", piCode = 0),
        )
        assertEquals("rockband", RadioScanController.detectPlaceholderPs(bogus))

        // Distinct real RDS names are never flagged
        val distinct = listOf(
            RadioStation(87800, 0, RadioBands.FM, "INTER", piCode = 0),
            RadioStation(90400, 0, RadioBands.FM, "CULTURE", piCode = 0),
            RadioStation(105500, 0, RadioBands.FM, "INFO", piCode = 0),
        )
        org.junit.Assert.assertNull(RadioScanController.detectPlaceholderPs(distinct))

        // Real national network sharing one valid PI code across multiple frequencies is kept
        val network = listOf(
            RadioStation(87800, 0, RadioBands.FM, "INTER", piCode = 0xF201),
            RadioStation(90400, 0, RadioBands.FM, "INTER", piCode = 0xF201),
            RadioStation(95200, 0, RadioBands.FM, "INTER", piCode = 0xF201),
        )
        org.junit.Assert.assertNull(RadioScanController.detectPlaceholderPs(network))

        // Full DSP scan callback strips placeholder PS, clears stale store name, and blocks live echo without PI
        RadioEngine.stop()
        val ctx = RuntimeEnvironment.getApplication()
        val store = RadioStore.get(ctx)
        store.band = RadioBands.FM
        store.setFmName(87600, "rockband")
        val dspBackend = object : RadioTunerBackend {
            override val isMock: Boolean = false
            override val isDsp: Boolean = true
            override val hasDabModule: Boolean = false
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
            override fun scanDab(start: Boolean) {}
            override fun queryDabStationList() {}
            override fun setDabServiceFollow(enabled: Boolean) {}
            override fun setDabAnnouncements(flags: Int) {}
            override fun stopDabAnnouncement() {}
            override fun setRdsConfig(flags: Int) {}
            override fun setMute(muted: Boolean) { isMuted = muted }
            override fun requestAudioFocus(band: Int): Boolean { hasAudioFocus = true; return true }
            override fun abandonAudioFocus() { hasAudioFocus = false }
        }
        RadioEngine.start(ctx, dspBackend)
        RadioEngine.startScan()
        RadioEngine.onAnalogScanList(RadioBands.FM, bogus)
        assertEquals(4, RadioEngine.state.value.fmStations.size)
        assertTrue(RadioEngine.state.value.fmStations.all { it.programService.isEmpty() })
        assertEquals("", store.fmName(87600))

        // Live tune echoing "rockband" with pi == 0 is ignored; genuine RDS name is accepted
        RadioEngine.tuneAnalog(RadioBands.FM, 90100)
        RadioEngine.onProgramChanged(RadioBands.FM, 90100, "rockband", 0, true)
        assertEquals("", RadioEngine.state.value.stationName)
        RadioEngine.onProgramChanged(RadioBands.FM, 90100, "RTL", 0xF211, true)
        assertEquals("RTL", RadioEngine.state.value.stationName)

        // #282: placeholder filter persists across RadioEngine restarts and cleans manually-tuned
        // frequencies even when backend.isDsp flips to true only inside start(listener) (CarRadioTunerBackend boot order)
        assertEquals("rockband", store.placeholderFmPs)
        RadioEngine.stop()
        store.placeholderFmPs = null
        store.fmChannelKhz = 101400
        store.setFmName(101400, "RockBand")
        var lateDspFlag = false
        val lateDspBackend = object : RadioTunerBackend {
            override val isMock: Boolean = false
            override val isDsp: Boolean get() = lateDspFlag
            override val hasDabModule: Boolean = false
            override var isMuted: Boolean = false
            override var hasAudioFocus: Boolean = true
            override fun start(listener: RadioTunerBackend.Listener) { lateDspFlag = true }
            override fun stop() {}
            override fun openBand(band: Int): Boolean = true
            override fun tuneAnalog(band: Int, frequencyKhz: Int) {}
            override fun tuneDab(station: DabStation) {}
            override fun stepAnalog(forward: Boolean) {}
            override fun seekAnalog(forward: Boolean) {}
            override fun scanAnalog(forward: Boolean) {}
            override fun cancelAnalog() {}
            override fun stepDab(forward: Boolean) {}
            override fun scanDab(start: Boolean) {}
            override fun queryDabStationList() {}
            override fun setDabServiceFollow(enabled: Boolean) {}
            override fun setDabAnnouncements(flags: Int) {}
            override fun stopDabAnnouncement() {}
            override fun setRdsConfig(flags: Int) {}
            override fun setMute(muted: Boolean) { isMuted = muted }
            override fun requestAudioFocus(band: Int): Boolean { hasAudioFocus = true; return true }
            override fun abandonAudioFocus() { hasAudioFocus = false }
        }
        RadioEngine.start(ctx, lateDspBackend)
        assertEquals("Manually-tuned RockBand must be purged at startup once isDsp is detected", "", RadioEngine.state.value.stationName)
        assertEquals("", store.fmName(101400))
        RadioEngine.onProgramChanged(RadioBands.FM, 101400, "RockBand", 0, true)
        assertEquals("", RadioEngine.state.value.stationName)
        assertEquals("101.4 MHz", RadioEngine.state.value.displayName)

        // #282: A9 bridge publishes formatted frequency when FM has no RDS name; legacy _P keeps blank
        val unnamedSnap = RadioEngine.state.value
        assertEquals("101.4 MHz", app.mg4dash.radio.bridge.RadioBridgeService.stationBundleName(unnamedSnap, isA9 = true))
        assertEquals("", app.mg4dash.radio.bridge.RadioBridgeService.stationBundleName(unnamedSnap, isA9 = false))

        // Named RDS station still publishes its name on both A9 and _P
        RadioEngine.onProgramChanged(RadioBands.FM, 101400, "HIT FM", 0xE222, true)
        val namedSnap = RadioEngine.state.value
        assertEquals("Hit FM", app.mg4dash.radio.bridge.RadioBridgeService.stationBundleName(namedSnap, isA9 = true))
        assertEquals("Hit FM", app.mg4dash.radio.bridge.RadioBridgeService.stationBundleName(namedSnap, isA9 = false))
    }

    @Test fun dabSlideshowCropsUniformSideBarsAndPreservesRealWidescreen() {
        // 320x240 DAB+ slideshow with uniform dark-blue sidebars (40 px each side) around a 240x240 center cover
        val pillarboxed = android.graphics.Bitmap.createBitmap(320, 240, android.graphics.Bitmap.Config.ARGB_8888)
        pillarboxed.eraseColor(0xFF102030.toInt())
        val centerRow = IntArray(240) { 0xFFE63946.toInt() }
        for (y in 0 until 240) pillarboxed.setPixels(centerRow, 0, 240, 40, y, 240, 1)
        // Simulate slight JPEG compression variation (+6 on one sidebar pixel)
        pillarboxed.setPixel(20, 120, 0xFF162234.toInt())

        val cropped = RadioLogoHelper.cropUniformSideBars(pillarboxed)
        assertEquals(240, cropped.width)
        assertEquals(240, cropped.height)
        assertEquals(0xFFE63946.toInt(), cropped.getPixel(120, 120))

        // Real widescreen 320x180 photo with varying colors along the sides must NOT be cropped
        val wide = android.graphics.Bitmap.createBitmap(320, 180, android.graphics.Bitmap.Config.ARGB_8888)
        wide.eraseColor(0xFF224466.toInt())
        val topRow = IntArray(320) { 0xFFFFCC00.toInt() }
        for (y in 0 until 90) wide.setPixels(topRow, 0, 320, 0, y, 320, 1)

        val kept = RadioLogoHelper.cropUniformSideBars(wide)
        assertSame(wide, kept)

        // Already-square cover is untouched
        val sq = android.graphics.Bitmap.createBitmap(200, 200, android.graphics.Bitmap.Config.ARGB_8888)
        assertSame(sq, RadioLogoHelper.cropUniformSideBars(sq))
    }

    @Test fun fmStepDwellHandlesUntunedBeforeTunedAndEarlyRdsWithoutDeadlock() {
        // #290: SWI69 FM scan sends onProgramChanged(isTuned=false) then onRdsMainInfo then isTuned=true
        RadioEngine.stop()
        val ctx = RuntimeEnvironment.getApplication()
        RadioStore.get(ctx).band = RadioBands.FM
        val seeks = mutableListOf<Boolean>()
        val rdsConfigs = mutableListOf<Int>()
        val backend = object : RadioTunerBackend {
            override val isMock: Boolean = false
            override val isDsp: Boolean = false
            override val hasDabModule: Boolean = true
            override var isMuted: Boolean = false
            override var hasAudioFocus: Boolean = true
            override fun start(listener: RadioTunerBackend.Listener) {}
            override fun stop() {}
            override fun openBand(band: Int): Boolean = true
            override fun tuneAnalog(band: Int, frequencyKhz: Int) {}
            override fun tuneDab(station: DabStation) {}
            override fun stepAnalog(forward: Boolean) {}
            override fun seekAnalog(forward: Boolean) { seeks.add(forward) }
            override fun scanAnalog(forward: Boolean) {}
            override fun cancelAnalog() {}
            override fun stepDab(forward: Boolean) {}
            override fun scanDab(start: Boolean) {}
            override fun queryDabStationList() {}
            override fun setDabServiceFollow(enabled: Boolean) {}
            override fun setDabAnnouncements(flags: Int) {}
            override fun stopDabAnnouncement() {}
            override fun setRdsConfig(flags: Int) { rdsConfigs.add(flags) }
            override fun setMute(muted: Boolean) { isMuted = muted }
            override fun requestAudioFocus(band: Int): Boolean { hasAudioFocus = true; return true }
            override fun abandonAudioFocus() { hasAudioFocus = false }
        }
        RadioEngine.start(ctx, backend)
        RadioEngine.tuneAnalog(RadioBands.FM, 102700)
        rdsConfigs.clear()
        RadioEngine.startScan()
        assertTrue(RadioEngine.state.value.scanning)
        assertTrue("RDS AF must be temporarily disabled during FM scan", rdsConfigs.isNotEmpty() && (rdsConfigs.last() and RdsFlags.AF) == 0)

        // Advance past initial 87.5 MHz settle -> first seekAnalog(true) issued
        ShadowLooper.idleMainLooper(500L, TimeUnit.MILLISECONDS)
        assertEquals(1, seeks.size)

        // Station 1 (87.9 MHz): untuned callback first, then empty RDS noise (ignored), then real RDS, then isTuned=true
        RadioEngine.onProgramChanged(RadioBands.FM, 87900, "", 0, isTuned = false)
        RadioEngine.onRdsMainInfo(87900, "", 0)
        assertTrue("Empty RDS while untuned must not record bogus station", RadioEngine.state.value.fmStations.none { it.channelNumber == 87900 })
        ShadowLooper.idleMainLooper(350L, TimeUnit.MILLISECONDS)
        RadioEngine.onRdsMainInfo(87900, "RADIO 1", 0x5201)
        RadioEngine.onProgramChanged(RadioBands.FM, 87900, "RADIO 1", 0x5201, isTuned = true)
        assertTrue("Scan must NOT falsely terminate on first station", RadioEngine.state.value.scanning)

        // Dwell finishes (>= FM_SCAN_MIN_DWELL_MS = 1000 ms with fresh PS) and issues 2nd seek
        ShadowLooper.idleMainLooper(1_200L, TimeUnit.MILLISECONDS)
        assertEquals("Scan must advance to 2nd seek after settling 87.9 MHz", 2, seeks.size)

        // Station 2 (88.5 MHz, < 1 MHz above 87.9 to also test narrow-band wraparound):
        // untuned callback then isTuned=true with no RDS in between (Case C)
        RadioEngine.onProgramChanged(RadioBands.FM, 88500, "", 0, isTuned = false)
        ShadowLooper.idleMainLooper(200L, TimeUnit.MILLISECONDS)
        RadioEngine.onProgramChanged(RadioBands.FM, 88500, "", 0, isTuned = true)
        assertTrue(RadioEngine.state.value.scanning)

        // Dwell without RDS waits FM_SCAN_MAX_DWELL_MS (5000 ms) + next 500 ms poll -> advances to 3rd seek
        ShadowLooper.idleMainLooper(5_500L, TimeUnit.MILLISECONDS)
        assertEquals("Scan must advance to 3rd seek after 88.5 MHz dwell", 3, seeks.size)

        // #294: delayed callback on seekStartKhz (88.5 MHz) after 2 s when 2 stations are settled must NOT abort scan
        ShadowLooper.idleMainLooper(2_000L, TimeUnit.MILLISECONDS)
        RadioEngine.onProgramChanged(RadioBands.FM, 88500, "", 0, isTuned = true)
        assertTrue("Delayed same-frequency callback after 2 stations must not abort FM scan", RadioEngine.state.value.scanning)

        // Narrow-band wraparound back to settled 87.9 MHz where early onRdsMainInfo arrives BEFORE isTuned=true
        ShadowLooper.idleMainLooper(400L, TimeUnit.MILLISECONDS)
        RadioEngine.onProgramChanged(RadioBands.FM, 87900, "", 0, isTuned = false)
        RadioEngine.onRdsMainInfo(87900, "RADIO 1", 0x5201)
        assertFalse("Scan must finish cleanly on narrow-band wraparound via early RDS", RadioEngine.state.value.scanning)
        assertTrue("RDS AF must be restored after FM scan completes", (rdsConfigs.last() and RdsFlags.AF) != 0)
        assertEquals(2, RadioEngine.state.value.fmStations.size)
        assertEquals(102700, RadioEngine.state.value.frequencyKhz)
    }

    @Test fun staleFmRtFromPreviousStationBlockedEvenAfter15SecondsOnDifferentStation() {
        // #294: RNE 1 (88.2 MHz) has RT; switching to Vida FM (94.2 MHz, no RT) must block
        // RNE 1's buffered HAL RT echo even 15+ seconds after RDS lock on Vida FM.
        RadioEngine.setBand(RadioBands.FM)
        RadioEngine.tuneAnalog(RadioBands.FM, 88200)
        RadioEngine.onRdsMainInfo(88200, "RNE 1", 0xE211)
        RadioEngine.onRdsText("Las Tardes En Rne (David Cantero, Marta Solano)")
        assertEquals("Las Tardes En Rne (David Cantero, Marta Solano)", RadioEngine.state.value.radioText)

        // Switch to Vida FM (94.2 MHz) and confirm its RDS PS/PI
        RadioEngine.tuneAnalog(RadioBands.FM, 94200)
        assertEquals("", RadioEngine.state.value.radioText)
        RadioEngine.onRdsMainInfo(94200, "Vida FM", 0xE599)

        // 15 seconds later, SAIC HAL re-emits RNE 1's cached RT buffer -> must STILL be dropped on Vida FM
        ShadowSystemClock.advanceBy(Duration.ofSeconds(15))
        RadioEngine.onRdsText("Las Tardes En Rne (David Cantero, Marta Solano)")
        assertEquals("Stale RT from RNE 1 must never leak onto Vida FM", "", RadioEngine.state.value.radioText)

        // #294: even if hardware AF jump leaves RNE 1's PI (0xE211) on Vida FM, conflicting brand blocks stale RT
        RadioEngine.onProgramChanged(RadioBands.FM, 94200, "Vida FM", 0xE211, isTuned = true)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(15))
        RadioEngine.onRdsText("Las Tardes En Rne (David Cantero, Marta Solano)")
        assertEquals("Conflicting station brand must block stale RT even with stale matching PI", "", RadioEngine.state.value.radioText)

        // Multi-hop switch to a 3rd station with no RT still blocks RNE 1's buffered RT
        RadioEngine.tuneAnalog(RadioBands.FM, 98100)
        RadioEngine.onRdsMainInfo(98100, "Local FM", 0xE777)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(15))
        RadioEngine.onRdsText("Las Tardes En Rne (David Cantero, Marta Solano)")
        assertEquals("Stale RT from RNE 1 must stay blocked across multi-hop switches", "", RadioEngine.state.value.radioText)

        // Returning to RNE 1 (88.2 MHz) past the grace window accepts RNE 1's RT again
        RadioEngine.tuneAnalog(RadioBands.FM, 88200)
        RadioEngine.onRdsMainInfo(88200, "RNE 1", 0xE211)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        RadioEngine.onRdsText("Las Tardes En Rne (David Cantero, Marta Solano)")
        assertEquals("Las Tardes En Rne (David Cantero, Marta Solano)", RadioEngine.state.value.radioText)

        // Switching to another RNE 1 simulcast frequency (same PI 0xE211) also accepts the same RT past grace
        RadioEngine.tuneAnalog(RadioBands.FM, 91600)
        RadioEngine.onRdsMainInfo(91600, "RNE 1", 0xE211)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        RadioEngine.onRdsText("Las Tardes En Rne (David Cantero, Marta Solano)")
        assertEquals("Las Tardes En Rne (David Cantero, Marta Solano)", RadioEngine.state.value.radioText)

        // Switching to Vida FM again and receiving Vida FM's own genuine RT is accepted
        RadioEngine.tuneAnalog(RadioBands.FM, 94200)
        RadioEngine.onRdsMainInfo(94200, "Vida FM", 0xE599)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        RadioEngine.onRdsText("Musica sin pausas en Vida FM")
        assertEquals("Musica sin pausas en Vida FM", RadioEngine.state.value.radioText)
    }

    @Test fun staleDabDlsFromPreviousServiceBlockedEvenAfter15SecondsOnDifferentService() {
        // Use a silent non-mock backend (like the real car HAL where new DAB services may send no DLS)
        RadioEngine.stop()
        val ctx = RuntimeEnvironment.getApplication()
        val silentBackend = object : RadioTunerBackend {
            override val isMock: Boolean = false
            override val isDsp: Boolean = false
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
            override fun scanDab(start: Boolean) {}
            override fun queryDabStationList() {}
            override fun setDabServiceFollow(enabled: Boolean) {}
            override fun setDabAnnouncements(flags: Int) {}
            override fun stopDabAnnouncement() {}
            override fun setRdsConfig(flags: Int) {}
            override fun setMute(muted: Boolean) { isMuted = muted }
            override fun requestAudioFocus(band: Int): Boolean { hasAudioFocus = true; return true }
            override fun abandonAudioFocus() { hasAudioFocus = false }
        }
        RadioEngine.start(ctx, silentBackend)
        RadioEngine.onDabStationList(mock.mockDabStations)
        RadioEngine.setBand(RadioBands.DAB)
        val stA = mock.mockDabStations[0]
        val stB = mock.mockDabStations[1]
        val stC = mock.mockDabStations[2]
        RadioEngine.tuneDab(stA)
        RadioEngine.onDabMainInfo(stA.frequencyKhz, stA.serviceId, stA.ensembleId, stA.pty)
        RadioEngine.onDabDlsText("Show on Station A")
        assertEquals("Show on Station A", RadioEngine.state.value.dabDls)

        // Switch stA -> stB (no DLS)
        RadioEngine.tuneDab(stB)
        RadioEngine.onDabMainInfo(stB.frequencyKhz, stB.serviceId, stB.ensembleId, stB.pty)
        assertEquals("", RadioEngine.state.value.dabDls)

        // 15 seconds later, stale DLS from stA arrives while tuned to stB -> must be dropped
        ShadowSystemClock.advanceBy(Duration.ofSeconds(15))
        RadioEngine.onDabDlsText("Show on Station A")
        assertEquals("Stale DLS from stA must not leak onto stB", "", RadioEngine.state.value.dabDls)

        // Multi-hop stB -> stC (no DLS) -> stale DLS from stA still blocked
        RadioEngine.tuneDab(stC)
        RadioEngine.onDabMainInfo(stC.frequencyKhz, stC.serviceId, stC.ensembleId, stC.pty)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(15))
        RadioEngine.onDabDlsText("Show on Station A")
        assertEquals("Stale DLS from stA must stay blocked on stC", "", RadioEngine.state.value.dabDls)

        // Returning to stA past grace accepts stA's DLS again
        RadioEngine.tuneDab(stA)
        RadioEngine.onDabMainInfo(stA.frequencyKhz, stA.serviceId, stA.ensembleId, stA.pty)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        RadioEngine.onDabDlsText("Show on Station A")
        assertEquals("Show on Station A", RadioEngine.state.value.dabDls)

        // Switching to stB and receiving genuine DLS for stB is accepted
        RadioEngine.tuneDab(stB)
        RadioEngine.onDabMainInfo(stB.frequencyKhz, stB.serviceId, stB.ensembleId, stB.pty)
        RadioEngine.onDabDlsText("Show on Station B")
        assertEquals("Show on Station B", RadioEngine.state.value.dabDls)
    }

    @Test fun customFmNameProtectedFromRdsAndClearsWhenBlank() {
        RadioEngine.setBand(RadioBands.FM)
        RadioEngine.tuneAnalog(RadioBands.FM, 101400)
        RadioEngine.setFmName(101400, "Hitz FM")
        assertEquals("Hitz FM", RadioEngine.state.value.stationName)

        // Subsequent RDS callbacks must NOT overwrite the user's custom FM name
        RadioEngine.onProgramChanged(RadioBands.FM, 101400, "ROCKBAND", 0xE111, isTuned = true)
        RadioEngine.onRdsMainInfo(101400, "OTHER", 0xE111)
        assertEquals("Hitz FM", RadioEngine.state.value.stationName)

        // Clearing the custom name reverts to frequency and allows RDS again
        RadioEngine.setFmName(101400, "")
        assertEquals("", RadioEngine.state.value.stationName)
        assertEquals("101.4 MHz", RadioEngine.state.value.displayName)
        RadioEngine.onRdsMainInfo(101400, "ERA FM", 0xE222)
        assertEquals("ERA FM", RadioEngine.state.value.stationName)
    }
}
