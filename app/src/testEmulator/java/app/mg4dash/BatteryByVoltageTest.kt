package app.mg4dash

import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import app.mg4dash.energy.BatteryByVoltage
import app.mg4dash.energy.BatteryByVoltage.NMC
import app.mg4dash.energy.SharedBattery
import app.mg4dash.system.BatteryStore
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The battery told by the pack voltage (real readings of the compatibility reports, 10/12/2026) and shared with MG4Link. */
@RunWith(RobolectricTestRunner::class)
class BatteryByVoltageTest {
    private data class P(val ticket: String, val soc: Float, val volts: Float, val amps: Float, val battery: Int)

    private val real = listOf(
            P("Dash #208", 77.7f, 346.0f, 3.7f, 51),
            P("Dash #201", 48.2f, 341.8f, 7.2f, 51),
            P("Dash #198", 45.7f, 380.5f, -8.3f, 64),
            P("Dash #195", 61.7f, 393.5f, 1.7f, 64),
            P("Dash #191", 77.6f, 429.0f, 1.8f, 77),
            P("Dash #180", 70.4f, 403.5f, 1.5f, 64),
            P("Dash #166", 89.5f, 424.8f, 12.5f, 64),
            P("Dash #164", 75.5f, 407.5f, 1.5f, 64),
            P("Dash #157", 64.5f, 395.5f, 0.7f, 64),
            P("Dash #142", 68.0f, 400.0f, 0.8f, 64),
            P("Dash #142", 79.6f, 414.5f, 0.8f, 64),
            P("Dash #140", 75.3f, 408.8f, 0.6f, 64),
            P("Dash #137", 61.3f, 397.5f, -11.6f, 64),
            P("Dash #136", 65.9f, 400.5f, 0.7f, 64),
            P("Dash #135", 35.1f, 378.8f, -6.0f, 64),
            P("Dash #132", 58.1f, 390.3f, 0.8f, 64),
            P("Dash #130", 76.4f, 405.8f, 7.0f, 64),
            P("Dash #127", 57.1f, 342.3f, 1.7f, 51),
            P("Dash #123", 75.3f, 426.3f, 1.0f, 77),
            P("Dash #123", 75.1f, 425.3f, 9.8f, 77),
            P("Dash #114", 65.6f, 351.5f, -18.0f, 51),
            P("Dash #110", 67.6f, 402.0f, 0.6f, 64),
            P("Dash #108", 72.7f, 346.0f, 1.5f, 51),
            P("Dash #106", 81.9f, 415.5f, 3.6f, 64),
            P("Dash #105", 47.6f, 381.3f, 2.2f, 64),
            P("Dash #104", 70.7f, 403.5f, 1.7f, 64),
            P("Dash #103", 79.5f, 432.0f, 0.0f, 77),
            P("Dash #102", 66.5f, 400.3f, -4.3f, 64),
            P("Dash #101", 37.2f, 340.8f, 1.7f, 51),
            P("Dash #99", 79.2f, 414.3f, 1.8f, 64),
            P("Dash #94", 74.8f, 408.5f, 0.8f, 64),
            P("Dash #90", 76.7f, 410.8f, 0.6f, 64),
            P("Dash #88", 77.4f, 411.3f, 1.4f, 64),
            P("Dash #80", 14.4f, 369.5f, 1.0f, 64),
            P("Dash #75", 60.4f, 390.8f, 0.8f, 64),
            P("Dash #68", 93.3f, 433.5f, 0.5f, 64),
            P("Dash #62", 55.3f, 389.0f, -4.3f, 64),
            P("Dash #60", 80.0f, 432.8f, 0.0f, 77),
            P("Dash #59", 54.3f, 386.3f, 0.5f, 64),
            P("Dash #58", 79.9f, 415.8f, -7.6f, 64),
            P("Dash #54", 31.5f, 376.0f, 0.7f, 64),
            P("Dash #50", 79.4f, 430.8f, 0.8f, 77),
            P("Dash #49", 79.9f, 414.3f, 0.8f, 64),
            P("Dash #49", 78.1f, 412.0f, 1.7f, 64),
            P("Dash #45", 41.8f, 341.8f, 0.8f, 51),
            P("Dash #39", 38.8f, 378.5f, 8.8f, 64),
            P("Dash #37", 64.2f, 397.8f, -4.3f, 64),
            P("Dash #35", 66.2f, 341.5f, 30.2f, 51),
            P("Dash #32", 77.3f, 411.3f, 0.8f, 64),
            P("Dash #31", 45.1f, 382.8f, -4.3f, 64),
            P("Dash #28", 87.9f, 424.3f, -3.4f, 64),
            P("Dash #28", 57.9f, 389.5f, 0.8f, 64),
            P("Dash #27", 52.8f, 384.8f, 0.8f, 64),
            P("Dash #22", 68.8f, 345.0f, 0.8f, 51),
            P("Dash #21", 80.5f, 415.5f, 1.9f, 64),
            P("Dash #20", 80.7f, 416.0f, 0.8f, 64),
            P("Dash #19", 79.9f, 415.0f, 0.6f, 64),
            P("Dash #10", 75.0f, 343.8f, 1.0f, 51)
    )

    @Test fun noRealReadingIsToldWrong() {
        for (p in real) {
            val got = BatteryByVoltage.judge(p.soc, p.volts, p.amps, false)
            val ok = got == null || got == p.battery || (got == NMC && p.battery != 51)
            assertTrue("${p.ticket} ${p.soc} % ${p.volts} V ${p.amps} A: expected ${p.battery}, got $got", ok)
        }
    }

    @Test fun sizeToldInTheRestWindow() {
        for (p in real.filter { it.soc in 70f..85f && Math.abs(it.amps) < 10f && it.battery != 51 })
            assertEquals("${p.ticket} ${p.soc} %", p.battery, BatteryByVoltage.judge(p.soc, p.volts, p.amps, false))
        for (p in real.filter { it.battery == 51 && it.soc in 15f..90f && Math.abs(it.amps) < 10f })
            assertEquals(p.ticket, 51, BatteryByVoltage.judge(p.soc, p.volts, p.amps, false))
    }

    @Test fun outsideTheRangesNothingIsTold() {
        assertNull(BatteryByVoltage.judge(50f, 345f, 1f, true))           // charging
        assertNull(BatteryByVoltage.judge(50f, 345f, 1f, false, 2))       // charge state not 0
        assertEquals(51, BatteryByVoltage.judge(50f, 345f, 1f, false, null))   // charge state unreadable: trusted to the rest
        assertNull(BatteryByVoltage.judge(20f, 350f, 25f, false))        // 51 only under 10 A (a cold 64 sags)
        assertEquals(51, BatteryByVoltage.judge(20f, 350f, 8f, false))
        assertEquals(NMC, BatteryByVoltage.judge(20f, 370f, 25f, false))
        assertNull(BatteryByVoltage.judge(50f, 511.5f, 1f, false))       // invalid markers
        assertNull(BatteryByVoltage.judge(82.3f, 410f, 1f, false))
        assertNull(BatteryByVoltage.judge(50f, 345f, 82.3f, false))
        assertNull(BatteryByVoltage.judge(Float.NaN, 345f, 1f, false))
        assertNull(BatteryByVoltage.judge(50f, 290f, 1f, false))         // outside 300-460 V
        assertNull(BatteryByVoltage.judge(80f, 465f, 1f, false))
        assertEquals(NMC, BatteryByVoltage.judge(78f, 400f, 1f, false))  // gap -12 V: unlike our 64s
        assertEquals(NMC, BatteryByVoltage.judge(75f, 438f, 1f, false))  // gap +30 V: unlike our 77s
        assertNull(BatteryByVoltage.judge(50f, 345f, 40f, false))         // strong current
        assertNull(BatteryByVoltage.judge(10f, 345f, 1f, false))          // SOC too low
        assertNull(BatteryByVoltage.judge(95f, 430f, 1f, false))          // SOC too high
        assertNull(BatteryByVoltage.judge(50f, 361f, 1f, false))          // between LFP and NMC
        assertNull(BatteryByVoltage.judge(null, 345f, 1f, false))
        assertEquals(NMC, BatteryByVoltage.judge(78f, 420f, 1f, false))   // d = 8 V: size not told
        assertEquals(NMC, BatteryByVoltage.judge(78f, 430f, 15f, false))  // current too high for the size
        assertEquals(NMC, BatteryByVoltage.judge(60f, 390f, 1f, false))   // out of the size window
    }

    @Test fun probeDecidesOnceAfterThreeAgreeingReadings() {
        val pr = BatteryByVoltage.Probe()
        assertNull(pr.step(0, 51)); assertNull(pr.step(20_000, 51)); assertEquals(51, pr.step(40_000, 51))
        assertTrue(pr.done); assertFalse(pr.due(100_000)); assertNull(pr.step(60_000, 64))
        val q = BatteryByVoltage.Probe()
        q.step(0, 64); q.step(20_000, 64); assertEquals(NMC, q.step(40_000, 77)) // no size (run starts again), NMC made sure of
        q.step(60_000, 77); assertEquals(77, q.step(80_000, 77))
        val r = BatteryByVoltage.Probe()
        assertTrue(r.due(0)); r.step(0, NMC); assertFalse(r.due(10_000)); assertTrue(r.due(20_000))
    }

    @Test fun nmcBreaksA51RunOnly() {
        val pr = BatteryByVoltage.Probe()
        pr.step(0, 64); pr.step(20_000, NMC); assertEquals(NMC, pr.step(40_000, 64)) // 3 readings of 364 V or more
        assertTrue(pr.nmc)
        assertEquals(64, pr.step(60_000, 64))
        val q = BatteryByVoltage.Probe()
        q.step(0, 51); q.step(20_000, NMC); q.step(40_000, 51); assertNull(q.step(60_000, 51))
        assertFalse(q.done)
        val r = BatteryByVoltage.Probe()
        r.step(0, NMC); r.step(20_000, null); r.step(40_000, NMC); assertFalse(r.nmc) // ignored readings break nothing
        assertEquals(NMC, r.step(60_000, NMC)); assertNull(r.step(80_000, NMC))           // kept once
        val s = BatteryByVoltage.Probe()
        s.step(0, NMC); s.step(20_000, NMC); s.step(40_000, 51); assertNull(s.step(60_000, NMC)); assertFalse(s.nmc)
        val known = BatteryByVoltage.Probe(nmcKnown = true)
        known.step(0, NMC); known.step(20_000, NMC); assertNull(known.step(40_000, NMC))
        assertEquals(64, BatteryByVoltage.meanwhile(true, 51))
        assertEquals(51, BatteryByVoltage.meanwhile(false, 51))
        assertEquals(64, BatteryByVoltage.meanwhile(true, 64))
    }

    @Test fun sharedValueParsing() {
        assertEquals(SharedBattery.Entry(64, false, false), SharedBattery.parse("64;auto;dash"))
        assertEquals(SharedBattery.Entry(77, true, true), SharedBattery.parse("77;manual;link"))
        assertEquals(SharedBattery.Entry(51, true, false, true), SharedBattery.parse("51;manual;dash;old"))
        assertEquals("51;manual;dash;old", SharedBattery.Entry(51, true, false, true).toString())
        for (bad in listOf(null, "", "64", "60;auto;dash", "64;maybe;dash", "64;auto;phone", "auto;link", "64;auto"))
            assertNull(bad, SharedBattery.parse(bad))
        // read leniently, written strictly
        assertEquals("64;auto;dash", SharedBattery.parse(" 64 ; AUTO ;Dash ").toString())
        assertEquals("77;manual;link", SharedBattery.parse("77;manual;link;new;x").toString())
        assertEquals("51;manual;dash;old", SharedBattery.parse("51;Manual;dash;x; OLD").toString())
    }

    @Test fun takeOverRules() {
        assertEquals("64;manual;dash;old", SharedBattery.takeOver(64, null).toString())
        assertEquals("64;manual;dash;old", SharedBattery.takeOver(64, SharedBattery.parse("77;auto;link")).toString())
        assertEquals("64;manual;dash;old", SharedBattery.takeOver(64, SharedBattery.parse("77;manual;link;old")).toString()) // Dash wins
        assertNull(SharedBattery.takeOver(64, SharedBattery.parse("77;manual;link")))  // recent choice kept
        assertNull(SharedBattery.takeOver(null, null))
    }

    @Test fun keyReadStates() {
        assertEquals(SharedBattery.Read.Absent, SharedBattery.read(null, false))
        assertEquals(SharedBattery.Read.Absent, SharedBattery.read("", false))
        assertEquals(SharedBattery.Read.Absent, SharedBattery.read("   ", false))
        assertEquals(SharedBattery.Read.Unreadable, SharedBattery.read("64;auto", false))
        assertEquals(SharedBattery.Read.Unreadable, SharedBattery.read(null, true))
        assertEquals(SharedBattery.Read.Present(SharedBattery.Entry(64, false, true)), SharedBattery.read("64;auto;link", false))
    }

    @Test fun usedPriorities() {
        fun k(s: String?) = SharedBattery.read(s, false)
        val auto77 = SharedBattery.parse("77;auto;dash")
        assertEquals(77, SharedBattery.used(k("77;auto;dash"), null, 64, 51))     // the key rules, auto too
        assertEquals(77, SharedBattery.used(k("77;manual;link"), null, 64, 51))
        assertEquals(64, SharedBattery.used(k(null), null, 64, 51))               // absent, no copy: Dash's choice
        assertEquals(51, SharedBattery.used(k(null), auto77, 64, 51))             // absent with a copy: a reset
        assertEquals(77, SharedBattery.used(SharedBattery.Read.Unreadable, auto77, 64, 51))
        assertEquals(64, SharedBattery.used(SharedBattery.Read.Unreadable, null, 64, 51))
        assertEquals(51, SharedBattery.used(SharedBattery.Read.Unreadable, null, null, 51))
    }

    // --- the store, on Android's settings (Robolectric) ---
    private val c get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun key() = Settings.Global.getString(c.contentResolver, SharedBattery.KEY)
    private fun setKey(v: String?) = Settings.Global.putString(c.contentResolver, SharedBattery.KEY, v)
    private val sp get() = Prefs(c).raw

    @Before fun clean() {
        sp.edit().clear().commit(); setKey(null)
    }

    @Test fun handChoiceReplacesADetection() {
        BatteryStore.detected(c, 77)
        assertEquals("77;auto;dash", key()); assertEquals(77, Prefs(c).batteryModel)
        assertFalse(BatteryStore.mayDetect(c))
        Prefs(c).batteryModel = 64
        assertEquals("64;manual;dash", key()); assertEquals(64, Prefs(c).batteryModel)
    }

    @Test fun detectionReplacesNothing() {
        Prefs(c).batteryModel = 51
        BatteryStore.detected(c, 77)
        assertEquals("51;manual;dash", key())
        sp.edit().clear().commit(); setKey("64;auto;link")
        assertFalse(BatteryStore.mayDetect(c))
        BatteryStore.detected(c, 77)
        assertEquals("64;auto;link", key()); assertEquals(64, Prefs(c).batteryModel)
    }

    @Test fun malformedKeyTouchesNothing() {
        setKey("64;auto")
        assertFalse(BatteryStore.mayDetect(c))
        BatteryStore.detected(c, 51)
        assertEquals("64;auto", key())
        sp.edit().putString(BatteryStore.COPY, "77;auto;dash").putInt("battery_model", 64).commit()
        BatteryStore.follow(c)
        assertEquals("77;auto;dash", sp.getString(BatteryStore.COPY, null)); assertEquals(64, BatteryStore.chosen(c))
        assertEquals(77, Prefs(c).batteryModel)   // unreadable: Dash's copy
    }

    @Test fun keyClearedIsAReset() {
        for (copy in listOf("77;manual;link", "64;auto;dash")) {
            sp.edit().putString(BatteryStore.COPY, copy).putInt("battery_model", 77).putBoolean(BatteryStore.NMC_SEEN, true).commit()
            setKey(null)
            assertFalse(BatteryStore.mayDetect(c))
            BatteryStore.follow(c)
            assertNull(sp.getString(BatteryStore.COPY, null)); assertNull(BatteryStore.chosen(c))
            assertTrue(BatteryStore.nmcSeen(c))     // kept
            assertTrue(BatteryStore.mayDetect(c))   // detection allowed again
            assertNull(key())                       // never written back from the copy
        }
    }

    @Test fun autoKeyDropsAnOlderChoiceAfterTheTakeOver() {
        sp.edit().putInt("battery_model", 64).commit(); setKey("77;auto;link")
        BatteryStore.follow(c)
        assertEquals(64, BatteryStore.chosen(c))  // not taken over yet: kept
        BatteryStore.takeOver(c)
        assertEquals("64;manual;dash;old", key())
        setKey("77;auto;link"); BatteryStore.follow(c)
        assertNull(BatteryStore.chosen(c)); assertEquals("77;auto;link", sp.getString(BatteryStore.COPY, null))
    }

    @Test fun takeOverOnceAndAgainAfterRestore() {
        sp.edit().putInt("battery_model", 64).commit(); setKey("77;manual;link")
        BatteryStore.takeOver(c)
        assertEquals("77;manual;link", key())   // a recent choice in Link is kept
        assertTrue(sp.getBoolean(BatteryStore.TAKEN_OVER, false))
        setKey(null); BatteryStore.takeOver(c); assertNull(key())  // once
        sp.edit().remove(BatteryStore.TAKEN_OVER).commit()           // as a settings restore does
        BatteryStore.takeOver(c); assertEquals("64;manual;dash;old", key())
    }

    @Test fun linkHandChoiceAdoptedWithoutWritingBack() {
        setKey("77;manual;link")
        BatteryStore.follow(c)
        assertEquals("77;manual;link", key())
        assertEquals(77, BatteryStore.chosen(c)); assertEquals(77, Prefs(c).batteryModel)
    }

    @Test fun decidedOnceNoProbingAfterRestart() {
        BatteryStore.detected(c, 77)
        assertFalse(BatteryStore.mayDetect(c))
        BatteryStore.follow(c)                         // as at the next start
        assertFalse(BatteryStore.mayDetect(c)); assertEquals(77, Prefs(c).batteryModel)
    }

    @Test fun nmcKeptAcrossRestartsAndDroppedBy51() {
        val fallback = Prefs.defaultBatteryModel(app.mg4dash.system.Firmware.gen)
        assertEquals(fallback, Prefs(c).batteryModel)
        BatteryStore.markNmc(c)
        assertTrue(BatteryStore.nmcSeen(c)); assertNull(key())       // never in the shared key
        assertEquals(BatteryByVoltage.meanwhile(true, fallback), Prefs(c).batteryModel)
        assertTrue(BatteryStore.mayDetect(c))
        assertTrue(BatteryByVoltage.Probe(BatteryStore.nmcSeen(c)).nmc)
        BatteryStore.detected(c, 51)
        assertFalse(BatteryStore.nmcSeen(c)); assertEquals("51;auto;dash", key())
    }

    @Test fun maintenance() {
        Prefs(c).valetMode = true
        try {
            Prefs(c).batteryModel = 77
            assertEquals("77;manual;dash", key())                       // the user's gesture is written
            BatteryStore.markNmc(c); assertFalse(BatteryStore.nmcSeen(c))
            setKey("64;manual;link"); BatteryStore.follow(c)
            assertEquals(77, BatteryStore.chosen(c))                     // following writes nothing
            assertEquals("77;manual;dash", sp.getString(BatteryStore.COPY, null))
            assertEquals(64, Prefs(c).batteryModel)                      // but the key is read live
            sp.edit().clear().putBoolean("valet_mode", true).commit(); setKey(null)
            BatteryStore.detected(c, 51); assertNull(key())
        } finally { Prefs(c).valetMode = false }
    }

    @Test fun backupLeavesTheCarsBatteryOut() {
        assertTrue(BatteryStore.COPY in app.mg4dash.system.SettingsBackup.LOCAL)
        assertTrue(BatteryStore.NMC_SEEN in app.mg4dash.system.SettingsBackup.LOCAL)
    }

    @Test fun blankKeyIsAReset() {
        sp.edit().putString(BatteryStore.COPY, "77;manual;link").putInt("battery_model", 77).commit()
        setKey(" ")
        BatteryStore.follow(c)
        assertNull(BatteryStore.chosen(c)); assertTrue(BatteryStore.mayDetect(c))
    }

    @Test fun copyOnlyFromTheKeyReadBack() {
        BatteryStore.choose(c, 64)
        assertEquals("64;manual;dash", sp.getString(BatteryStore.COPY, null))
    }

    @Test fun resetInTheSameRunDetectsAgain() {
        val bridge = app.mg4dash.car.CarBridge
        var reads = 0
        val lfp = { reads++; app.mg4dash.car.CarBridge.VoltageReading(50f, 345f, 1f, 0, false) }
        var t = 1_000_000L
        repeat(3) { bridge.voltageStep(c, t, lfp); t += 20_000 }
        assertEquals("51;auto;dash", key()); assertEquals(3, reads)
        repeat(3) { bridge.voltageStep(c, t, lfp); t += 20_000 }
        assertEquals(3, reads)                                   // decided: nothing probed again
        setKey("64;manual;link"); BatteryStore.follow(c)
        bridge.voltageStep(c, t, lfp); t += 20_000; assertEquals(3, reads)
        setKey(null); BatteryStore.follow(c)                     // "Auto" in MG4Link
        assertTrue(BatteryStore.mayDetect(c))
        repeat(3) { bridge.voltageStep(c, t, lfp); t += 20_000 }
        assertEquals(6, reads); assertEquals("51;auto;dash", key())
    }
}
