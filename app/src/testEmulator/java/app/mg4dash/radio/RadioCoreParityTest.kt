package app.mg4dash.radio

import app.mg4dash.radio.core.ClusterPolicy
import app.mg4dash.radio.core.DabFallback
import app.mg4dash.radio.core.LocalName
import app.mg4dash.radio.core.Names
import app.mg4dash.radio.core.Rds
import app.mg4dash.radio.core.Reception
import app.mg4dash.radio.core.Signal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RadioCoreParityTest {

    @Test fun rdsDecodesEbuAccents() {
        val raw = "Caf\u0082 Cr\u0083me"
        assertEquals("Café Crème", Rds.decode(raw))
        // Clean ASCII untouched
        assertEquals("FRANCE INTER", Rds.decode("FRANCE INTER"))
    }

    @Test fun namesPrettifiesAndFormatsFrequency() {
        assertEquals("Chérie FM", Names.pretty("CHERIE FM"))
        assertEquals("RTL", Names.initials("RTL"))
        assertEquals("FI", Names.initials("France Inter"))
        assertEquals("99.3", Names.frequency(99300, false))
        assertEquals("864", Names.frequency(864, true))
    }

    @Test fun localNameMatchesCityVariantsButNotPublicLocal() {
        assertEquals("NRJ", LocalName.core("NRJ PARIS", "PARIS 6A"))
        assertEquals("", LocalName.core("FRANCE BLEU PARIS", "PARIS 6A"))
        assertEquals("", LocalName.core("BBC RADIO LONDON", "LONDON 1"))
    }

    @Test fun dabFallbackStateMachineAndLookup() {
        val m = DabFallback.Machine()
        m.tuned(0L)
        // Inside settle window: ignored
        assertEquals(DabFallback.NONE, m.frame(0, 2, 3_000L, true))
        // After settle, 4s of loss triggers TO_FM
        assertEquals(DabFallback.NONE, m.frame(0, 2, 9_000L, true))
        assertEquals(DabFallback.TO_FM, m.frame(0, 2, 13_000L, true))
        m.fellBack(13_000L)
        // 60s later triggers TRY_DAB
        assertEquals(DabFallback.TRY_DAB, m.tick(73_000L, true))
        // Good quality returns BACK_ON_DAB
        assertEquals(DabFallback.BACK_ON_DAB, m.frame(95, 0, 74_000L, true))

        val idx = mapOf(99300 to "F220", 102700 to "F211")
        val names = mapOf("F220" to "NRJ", "F211" to "RTL")
        assertEquals(99300, DabFallback.fallbackKhz("F220", "NRJ", idx, names))
    }

    @Test fun signalBarsAndReceptionFrameParser() {
        assertEquals(4, Signal.bars(95))
        assertEquals(3, Signal.bars(75))
        assertEquals(2, Signal.bars(50))
        assertEquals(1, Signal.bars(10))
        assertEquals(0, Signal.bars(0))
        assertEquals(Signal.WEAK, Signal.state(70, 1))
        assertEquals(Signal.LOST, Signal.state(0, 2))

        // Valid checksum frame: 0d 0a 86 00 05 0c 64 00 00 00 sum
        val bytes = intArrayOf(0x0d, 0x0a, 0x86, 0x00, 0x05, 0x0c, 0x64, 0x00, 0x00)
        val sum = bytes.sum() and 0xff
        val line = "12-12 13:44:01.232 I/radio_hw_resp: Respond#86: " +
            (bytes + sum).joinToString(" ") { String.format("%02x", it) }
        val parsed = Reception.frame(line)
        assertNotNull(parsed)
        assertEquals(0x0c, parsed!![0])
        assertEquals(0x64, parsed[1])
        assertEquals("13:44:01", Reception.time(line))
    }

    @Test fun clusterPolicyYieldAndBounds() {
        // Cluster display is disabled by default (until MG4Control update)
        assertFalse(ClusterPolicy.enabled(null))
        assertFalse(ClusterPolicy.enabled(""))
        assertFalse(ClusterPolicy.enabled("0"))
        assertTrue(ClusterPolicy.enabled("1"))
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        android.provider.Settings.Global.putString(ctx.contentResolver, ClusterPolicy.PREF_KEY, null)
        assertFalse(app.mg4dash.radio.core.ClusterOverlay.isOn(ctx))

        ClusterPolicy.resetYield()
        assertFalse(ClusterPolicy.yielded(1_000L))
        assertTrue(ClusterPolicy.requestYield(true, "media", 1_000L))
        assertTrue(ClusterPolicy.yielded(2_000L))
        // Navigation-only yield does not hide media
        assertFalse(ClusterPolicy.requestYield(false, "navigation", 3_000L))
        assertTrue(ClusterPolicy.yielded(3_000L))
        assertTrue(ClusterPolicy.requestYield(false, "media", 4_000L))
        assertFalse(ClusterPolicy.yielded(4_000L))
        val b = ClusterPolicy.bounds(1920, 720)
        assertEquals(ClusterPolicy.MAX_SIDE, b[2])
    }

    @Test fun fmLogoItuUrlsBrandsAnd38BlockDabTable() {
        assertEquals("https://tef.noobish.eu/logos/F/", app.mg4dash.radio.core.FmLogoStore.fmdxDir("FR"))
        assertEquals("https://tef.noobish.eu/logos/HOL/F220.png", app.mg4dash.radio.core.FmLogoStore.fmdxUrl("NL", 0xF220))
        assertEquals("https://tef.noobish.eu/logos/BEL/6301.svg", app.mg4dash.radio.core.FmLogoStore.fmdxUrl("BE", 0x6301, ".svg"))

        assertEquals("NRJ", app.mg4dash.radio.core.FmLogoBrands.brand("NRJ DAB+"))
        assertEquals("CHERIE", app.mg4dash.radio.core.FmLogoBrands.brand("Chérie FM"))
        assertEquals("", app.mg4dash.radio.core.FmLogoBrands.brand("LA"))
        assertEquals(0xF2E2, app.mg4dash.radio.core.FmLogoBrands.knownPi("Europe 2"))
        assertEquals(0xF21D, app.mg4dash.radio.core.FmLogoBrands.knownPi("OUI FM"))
        assertTrue(app.mg4dash.radio.core.FmLogoBrands.fmBand(64000))

        // Standard 38-block Band III table: index 21 is 10B (211648), NOT 10N (210096)
        assertEquals(209936, app.mg4dash.radio.model.dabFrequencyKhz(20, 0))
        assertEquals(211648, app.mg4dash.radio.model.dabFrequencyKhz(21, 0))
        assertEquals("10B", app.mg4dash.radio.model.dabChannelLabel(211648))

        // SWI69 10 kHz FM frequency normalization
        assertEquals(103500, app.mg4dash.radio.tuner.CarRadioTunerBackend.normalizeFmKhz(10350))
        assertEquals(99300, app.mg4dash.radio.tuner.CarRadioTunerBackend.normalizeFmKhz(99300))
    }

    @Test fun fmLogoBrandsAsciiAndUnicodeNormalizationParity() {
        assertEquals(listOf("CHERIE", "FM"), app.mg4dash.radio.core.FmLogoBrands.words("Chérie FM"))
        assertEquals("CHERIE", app.mg4dash.radio.core.FmLogoBrands.brand("Chérie FM"))
        assertEquals(0xF224, app.mg4dash.radio.core.FmLogoBrands.knownPi("Chérie FM"))
        assertEquals(listOf("NRJ", "PARIS"), app.mg4dash.radio.core.FmLogoBrands.words("NRJ PARIS DAB"))
        assertEquals(listOf("STRASSE"), app.mg4dash.radio.core.FmLogoBrands.words("Straße"))
        assertEquals(listOf("KISSKISS"), app.mg4dash.radio.core.FmLogoBrands.words("KISSKISS"))
        assertEquals(listOf("NRJ"), LocalName.prefixes("NRJ PARIS"))
        assertEquals(0xF220, app.mg4dash.radio.core.FmLogoBrands.KNOWN_FR_PI[LocalName.prefixes("NRJ PARIS").first()])
    }
}
