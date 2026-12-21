package app.mg4dash

import android.content.Context
import android.widget.TextView
import app.mg4dash.climate.BleCabinTemp
import app.mg4dash.climate.CabinTempRepo
import app.mg4dash.climate.CabinTempRepo.Reading
import app.mg4dash.climate.CabinTempRepo.Source
import app.mg4dash.climate.SaicIsmartClient
import app.mg4dash.climate.SaicIsmartClient.SaicCrypto
import app.mg4dash.settings.CabinTempWindow
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.system.SettingsBackup
import app.mg4dash.ui.Dialogs
import app.mg4dash.ui.SimpleHeader
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Cabin temperature stack tests:
 *  - passive BLE thermometer decoders (BTHome v2, ATC1441, pvvx, MiBeacon, Govee, SwitchBot, RuuviTag)
 *  - SAIC MG iSMART v2.1 crypto (against official saic-python-client-ng test vectors) & sentinel filtering
 *  - Home Assistant entity parsing (°C/°F, unavailable, SAIC sentinels) & staleness rules
 *  - SimpleHeader never falls back to outdoor temperature or weather forecast
 *  - Profiles classification, SettingsBackup secret protection, USB import parsing, and CabinTempWindow safety
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class CabinTempTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    private fun hex(s: String): ByteArray {
        val clean = s.replace(" ", "")
        return ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    // ── BLE advertisement parsers ──

    @Test fun bleBTHomeV2ParsesPositiveNegativeAndSkipsEncrypted() {
        // BTHome v2: 0x40 (unencrypted v2), packet id 0x00=0x09, battery 0x01=0x64, temp 0x02 = 23.45 °C (0x0929 LE -> 29 09)
        assertEquals(23.45f, BleCabinTemp.parseBTHomeV2(hex("40 00 09 01 64 02 29 09"))!!, 0.001f)
        // Negative temp: -4.50 °C (-450 = 0xFE3E LE -> 3E FE)
        assertEquals(-4.50f, BleCabinTemp.parseBTHomeV2(hex("40 02 3E FE"))!!, 0.001f)
        // 0.1 °C factor object 0x45: 19.5 °C (195 = 0x00C3 LE -> C3 00)
        assertEquals(19.5f, BleCabinTemp.parseBTHomeV2(hex("40 45 C3 00"))!!, 0.001f)
        // Encrypted BTHome v2 (bit 0 = 1) must be ignored
        assertNull(BleCabinTemp.parseBTHomeV2(hex("41 02 29 09")))
        // Wrong version / truncated
        assertNull(BleCabinTemp.parseBTHomeV2(hex("20 02 29 09")))
        assertNull(BleCabinTemp.parseBTHomeV2(hex("40 02 29")))
    }

    @Test fun bleAtc1441AndPvvx() {
        // ATC1441 (13 bytes): MAC(6) + temp BE/10(2) + hum(1) + batt%(1) + batt_mV(2) + cnt(1)
        // +22.5 °C = 225 = 0x00E1
        val atcPos = BleCabinTemp.parseAtcOrPvvx(hex("A4 C1 38 11 22 33 00 E1 32 64 0B B8 01"))
        assertEquals("ATC1441", atcPos!!.first)
        assertEquals(22.5f, atcPos.second, 0.001f)
        // -3.2 °C = -32 = 0xFFE0
        val atcNeg = BleCabinTemp.parseAtcOrPvvx(hex("A4 C1 38 11 22 33 FF E0 32 64 0B B8 01"))
        assertEquals(-3.2f, atcNeg!!.second, 0.001f)

        // pvvx custom (15 bytes): MAC_rev(6) + temp LE/100(2) + hum(2) + batt_mV(2) + batt%(1) + cnt(1) + flags(1)
        // +21.34 °C = 2134 = 0x0856 -> 56 08
        val pvvxPos = BleCabinTemp.parseAtcOrPvvx(hex("33 22 11 38 C1 A4 56 08 88 13 B8 0B 64 01 00"))
        assertEquals("pvvx", pvvxPos!!.first)
        assertEquals(21.34f, pvvxPos.second, 0.001f)
        // -12.34 °C = -1234 = 0xFB2E -> 2E FB
        val pvvxNeg = BleCabinTemp.parseAtcOrPvvx(hex("33 22 11 38 C1 A4 2E FB 88 13 B8 0B 64 01 00"))
        assertEquals(-12.34f, pvvxNeg!!.second, 0.001f)

        // Wrong size
        assertNull(BleCabinTemp.parseAtcOrPvvx(ByteArray(14)))
    }

    @Test fun bleMiBeaconGoveeSwitchBotAndRuuvi() {
        // MiBeacon unencrypted: fc=0x0050 (MAC+object), productId=0x055B, cnt=1, MAC(6), obj=0x1004 len=2 val=231 (23.1 °C)
        assertEquals(23.1f, BleCabinTemp.parseMiBeacon(hex("50 00 5B 05 01 11 22 33 44 55 66 04 10 02 E7 00"))!!, 0.001f)
        // MiBeacon encrypted (fc bit 3 set = 0x0058) -> null
        assertNull(BleCabinTemp.parseMiBeacon(hex("58 00 5B 05 01 11 22 33 44 55 66 04 10 02 E7 00")))

        // Govee H5075: +21.5 °C & 50.0% -> 215500 = 0x0349CC
        assertEquals(21.5f, BleCabinTemp.parseGovee(hex("00 03 49 CC 64 00"))!!, 0.001f)
        // Govee H5075 negative: -5.2 °C & 50.0% -> 0x800000 | 52500 = 0x80CD14
        assertEquals(-5.2f, BleCabinTemp.parseGovee(hex("00 80 CD 14 64 00"))!!, 0.001f)

        // SwitchBot service data (model 'T'=0x54): +22.4 °C (frac=4, int=0x80|22=0x96)
        assertEquals(22.4f, BleCabinTemp.parseSwitchBotService(hex("54 00 64 04 96 32"))!!, 0.001f)
        // SwitchBot service data negative: -3.7 °C (frac=7, int=0x03)
        assertEquals(-3.7f, BleCabinTemp.parseSwitchBotService(hex("54 00 64 07 03 32"))!!, 0.001f)
        // SwitchBot mfg data (11 bytes): +18.9 °C
        assertEquals(18.9f, BleCabinTemp.parseSwitchBotMfg(hex("AA BB CC DD EE FF 00 00 09 92 32"))!!, 0.001f)

        // RuuviTag RAWv2: fmt 0x05, +24.30 °C (4860 = 0x12FC), -10.00 °C (-2000 = 0xF830), sentinel 0x8000 -> null
        assertEquals(24.30f, BleCabinTemp.parseRuuviV5(hex("05 12 FC"))!!, 0.001f)
        assertEquals(-10.00f, BleCabinTemp.parseRuuviV5(hex("05 F8 30"))!!, 0.001f)
        assertNull(BleCabinTemp.parseRuuviV5(hex("05 80 00")))
        assertNull(BleCabinTemp.parseRuuviV5(hex("03 12 FC")))
    }

    // ── SAIC MG iSMART crypto & parsing ──

    @Test fun saicVerificationStringMatchesUpstreamGoldenVectors() {
        // Golden vectors straight from saic-python-client-ng/tests/security_test.py
        assertEquals(
            "afd4eaf98af2d964f8ea840fc144ee7bae95dbeeeb251d5e3a01371442f92eeb",
            SaicCrypto.verificationString(
                requestPath = "/api/v1/data",
                timestampMs = "20230514123000",
                tenantId = "1234",
                contentType = "application/json",
                requestContent = """{"key": "value"}""",
                userToken = "dummy_token",
            ),
        )
        assertEquals(
            "ff8cb13ebcce5958e7fbfe602716c653fd72ce78842be87b6d50dccede198735",
            SaicCrypto.verificationString(
                requestPath = "",
                timestampMs = "20230514123000",
                tenantId = "1234",
                contentType = "application/json",
                requestContent = """{"key": "value"}""",
                userToken = "dummy_token",
            ),
        )
        assertEquals(
            "332c85836aa9afc864282436a740eb2cc778fafd1fea74dd887c1f8de5056de0",
            SaicCrypto.verificationString(
                requestPath = "/api/v1/data",
                timestampMs = "20230514123000",
                tenantId = "1234",
                contentType = "application/json",
                requestContent = "",
                userToken = "dummy_token",
            ),
        )
    }

    @Test fun saicResponseEncryptDecryptRoundTripAndBadHexSafety() {
        val ts = "1734700000000"
        val ct = "application/json"
        val plain = """{"code":0,"data":{"basicVehicleStatus":{"interiorTemperature":21}}}"""
        val keyHex = SaicCrypto.md5Hex(ts + "1" + ct)
        val ivHex = SaicCrypto.md5Hex(ts)
        val encHex = SaicCrypto.aesCbcEncryptHex(plain, keyHex, ivHex)
        assertEquals(plain, SaicCrypto.decryptResponse(encHex, ts, ct))
        // Corrupted or odd-length hex fails cleanly with null (no crash)
        assertNull(SaicCrypto.decryptResponse("abc", ts, ct))
        assertNull(SaicCrypto.decryptResponse("zzzz", ts, ct))
    }

    @Test fun saicInteriorTempAndPhoneParsing() {
        assertEquals(21f, SaicIsmartClient.parseInteriorTemp(21)!!, 0.001f)
        assertEquals(-5f, SaicIsmartClient.parseInteriorTemp(-5)!!, 0.001f)
        assertNull(SaicIsmartClient.parseInteriorTemp(87))      // SAIC sleeping sentinel
        assertNull(SaicIsmartClient.parseInteriorTemp(-128))    // SAIC missing sentinel
        assertNull(SaicIsmartClient.parseInteriorTemp(null))
        assertNull(SaicIsmartClient.parseInteriorTemp(95))

        assertEquals("44" to "7700900000", SaicIsmartClient.splitPhone("+447700900000", ""))
        assertEquals("353" to "871234567", SaicIsmartClient.splitPhone("+353 871234567", ""))
        assertEquals("353" to "871234567", SaicIsmartClient.splitPhone("+353871234567", ""))
        assertEquals("1" to "5551234567", SaicIsmartClient.splitPhone("+15551234567", ""))
        assertEquals("61" to "412345678", SaicIsmartClient.splitPhone("412345678", "+61"))
    }

    // ── Home Assistant & staleness ──

    @Test fun homeAssistantParsingAndStaleness() {
        assertEquals(21.4f, CabinTempRepo.parseHaTemp("""{"state":"21.4","attributes":{"unit_of_measurement":"°C"}}""")!!, 0.01f)
        assertEquals(20.0f, CabinTempRepo.parseHaTemp("""{"state":"68.0","attributes":{"unit_of_measurement":"°F"}}""")!!, 0.01f)
        assertNull(CabinTempRepo.parseHaTemp("""{"state":"unavailable","attributes":{"unit_of_measurement":"°C"}}"""))
        assertNull(CabinTempRepo.parseHaTemp("""{"state":"unknown","attributes":{"unit_of_measurement":"°C"}}"""))
        assertNull(CabinTempRepo.parseHaTemp("""{"state":"87","attributes":{"unit_of_measurement":"°C"}}"""))
        assertNull(CabinTempRepo.parseHaTemp("""{"state":"-128","attributes":{"unit_of_measurement":"°C"}}"""))

        val now = 1_750_000_000_000L
        val bleFresh = Reading(22f, now - CabinTempRepo.STALE_BLE_MS + 1000L, Source.BLE)
        val bleStale = Reading(22f, now - CabinTempRepo.STALE_BLE_MS - 1000L, Source.BLE)
        assertNotNull(CabinTempRepo.freshOrNull(bleFresh, now))
        assertNull(CabinTempRepo.freshOrNull(bleStale, now))

        val ismartFresh = Reading(19f, now - CabinTempRepo.STALE_REMOTE_MS + 1000L, Source.ISMART)
        val ismartStale = Reading(19f, now - CabinTempRepo.STALE_REMOTE_MS - 1000L, Source.ISMART)
        assertNotNull(CabinTempRepo.freshOrNull(ismartFresh, now))
        assertNull(CabinTempRepo.freshOrNull(ismartStale, now))

        // Small clock skew accepted, extreme future timestamp rejected
        assertNotNull(CabinTempRepo.freshOrNull(Reading(20f, now + 60_000L, Source.ISMART), now))
        assertNull(CabinTempRepo.freshOrNull(Reading(20f, now + 600_000L, Source.ISMART), now))
        assertNull(CabinTempRepo.freshOrNull(Reading(Float.NaN, now, Source.BLE), now))
    }

    // ── SimpleHeader UI: never falls back to outdoor temperature ──

    @Test fun simpleHeaderShowsRealCabinTempAndNeverFallsBackToOutdoor() {
        SimpleHomeBench.reset()
        val a = SimpleHomeBench.open()
        val header = SimpleHeader(a)

        // With fallback OFF: car reports 14 °C outdoor temp — null cabin reading MUST show "—", never "14°"
        SimpleHomeBench.prefs.cabinTempFallback = false
        SimpleHomeBench.car.value = SimpleHomeBench.car.value.copy(outsideTemp = 14f)
        header.render(null)
        val nullTexts = SimpleHomeBench.all(header.view).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("shows dash when cabin temp missing and fallback off: $nullTexts", "—" in nullTexts)
        assertFalse("must not fall back to outdoor 14° when fallback off: $nullTexts", "14°" in nullTexts)

        // With fallback ON (default): null cabin reading falls back to car outside temp 14°
        SimpleHomeBench.prefs.cabinTempFallback = true
        header.render(null)
        val fallbackTexts = SimpleHomeBench.all(header.view).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("falls back to outdoor 14° when fallback on: $fallbackTexts", "14°" in fallbackTexts)

        header.render(Reading(21.4f, System.currentTimeMillis(), Source.BLE))
        val validTexts = SimpleHomeBench.all(header.view).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("shows real cabin temp 21°: $validTexts", "21°" in validTexts)

        // Opening the cabin settings window works cleanly and closes via Dialogs.closeAll()
        ShadowDialog.reset()
        CabinTempWindow.show(a)
        SimpleHomeBench.idle()
        assertTrue("CabinTempWindow opens", ShadowDialog.getLatestDialog()?.isShowing == true)
        Dialogs.closeAll()
        SimpleHomeBench.idle()
    }

    // ── USB import, Profiles classification, and SettingsBackup secret protection ──

    @Test fun ismartImportAndBackupExcludeSecretsAndEphemeralTokens() {
        val kv = CabinTempWindow.parseIsmartImport(listOf("# comment", "region=au", "user=driver@example.com", "password=my_secret_pw", "vin=lsjwh409xpn123456"))
        assertEquals("au", kv.region)
        assertEquals("driver@example.com", kv.user)
        assertEquals("my_secret_pw", kv.pass)
        assertEquals("LSJWH409XPN123456", kv.vin)

        val pos = CabinTempWindow.parseIsmartImport(listOf("+447700900000", "pass123", "eu", "LSJWH409XPN654321"))
        assertEquals("+447700900000", pos.user)
        assertEquals("pass123", pos.pass)
        assertEquals("eu", pos.region)
        assertEquals("LSJWH409XPN654321", pos.vin)

        // All cabin_* keys are classified as car-shared
        for (k in listOf("cabin_temp_source", "cabin_ha_entity", "cabin_ble_mac", "cabin_ble_name",
            "cabin_ismart_region", "cabin_ismart_user", "cabin_ismart_pass", "cabin_ismart_vin",
            "cabin_ismart_token", "cabin_ismart_token_exp")) {
            assertTrue("classified: $k", Profiles.classified(k))
            assertFalse("shared (not personal): $k", Profiles.isPersonal(k))
        }

        // Backup excludes ephemeral token always, and guards password behind Options.haToken
        val prefs = Prefs(ctx)
        prefs.raw.edit().clear().commit()
        prefs.cabinTempSource = Source.ISMART.id
        prefs.cabinIsmartUser = "driver@example.com"
        prefs.cabinIsmartPass = "super_secret_ismart_pw"
        prefs.cabinIsmartToken = "ephemeral_session_tok"
        prefs.cabinIsmartTokenExp = 1_900_000_000_000L

        val noSecrets = SettingsBackup.build(ctx, SettingsBackup.Options(history = false, haToken = false), "1.9.2")
        assertTrue("source saved", noSecrets.contains("cabin_temp_source"))
        assertTrue("user saved", noSecrets.contains("driver@example.com"))
        assertFalse("password excluded when haToken=false", noSecrets.contains("super_secret_ismart_pw"))
        assertFalse("ephemeral token always excluded", noSecrets.contains("ephemeral_session_tok"))

        val withSecrets = SettingsBackup.build(ctx, SettingsBackup.Options(history = false, haToken = true), "1.9.2")
        assertTrue("password included when haToken=true", withSecrets.contains("super_secret_ismart_pw"))
        assertFalse("ephemeral token still excluded", withSecrets.contains("ephemeral_session_tok"))

        prefs.raw.edit().clear().commit()
        assertTrue(SettingsBackup.restore(ctx, JSONObject(withSecrets)))
        assertEquals(Source.ISMART.id, prefs.cabinTempSource)
        assertEquals("super_secret_ismart_pw", prefs.cabinIsmartPass)
        assertEquals("", prefs.cabinIsmartToken)
    }
}
