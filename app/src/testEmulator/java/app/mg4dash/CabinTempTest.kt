package app.mg4dash

import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import android.util.SparseArray
import app.mg4dash.climate.BleThermometer
import app.mg4dash.climate.CabinTemp
import app.mg4dash.climate.CabinTemp.Source
import app.mg4dash.climate.CabinTemp.Trouble
import app.mg4dash.climate.Ismart
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.system.SecretBox
import app.mg4dash.system.SettingsBackup
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBluetoothDevice
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The temperature inside the car (idea from #251), read from the source chosen: what each thermometer, Home Assistant
 * and MG iSMART say is understood, a value never comes from anywhere else nor stays shown too long, and the MG iSMART
 * account is neither readable, nor saved, nor tried again and again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class CabinTempTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(c)
    private val realKey = SecretBox.key
    private val realExchange = Ismart.exchange
    private val realListen = BleThermometer.listen
    private val realPace = Ismart.askCarEveryMs

    @Before fun start() {
        prefs.raw.edit().clear().commit()
        SecretBox.key = { SecretKeySpec(ByteArray(32) { it.toByte() }, "AES") }
        Ismart.askCarEveryMs = 1
        CabinTemp.reset(); CabinTemp.mock = false
    }

    @After fun end() {
        SecretBox.key = realKey; Ismart.exchange = realExchange; BleThermometer.listen = realListen; Ismart.askCarEveryMs = realPace
        prefs.raw.edit().clear().commit()
        CabinTemp.reset()
    }

    private fun hex(s: String) = s.filter { it != ' ' }.chunked(2) { it.toString().toInt(16).toByte() }.toByteArray()
    private fun near(expected: Float, actual: Float?) { assertNotNull("no value for $expected", actual); assertEquals(expected, actual!!, .001f) }
    /** Why [read] gave nothing. */
    private fun trouble(read: suspend () -> Unit): Trouble = runBlocking { try { read(); Trouble.NONE } catch (e: java.io.IOException) { CabinTemp.why(e) } }

    // ── Bluetooth thermometers ──

    @Test fun btHome() {
        near(23.45f, BleThermometer.btHome(hex("40 00 09 01 64 02 29 09")))
        near(-4.5f, BleThermometer.btHome(hex("40 02 3E FE")))
        near(19.5f, BleThermometer.btHome(hex("40 45 C3 00")))
        near(-22f, BleThermometer.btHome(hex("40 57 EA")))
        near(22.4f, BleThermometer.btHome(hex("40 58 40")))
        // A Shelly BLU H&T: number, battery, humidity, then the temperature
        near(21f, BleThermometer.btHome(hex("44 00 22 01 64 2E 39 45 D2 00")))
        // Values of three bytes and a text before it: walked over at their own size
        near(21f, BleThermometer.btHome(hex("40 04 13 8A 01 05 13 8A 14 45 D2 00")))
        near(21f, BleThermometer.btHome(hex("40 53 03 4D 47 34 57 15")))
        // Encrypted, another version, cut short, a value unknown here: no guess
        for (s in listOf("41 02 29 09", "20 02 29 09", "40 02 29", "40 FE 01 02 29 09", "40", "")) assertNull(s, BleThermometer.btHome(hex(s)))
    }

    @Test fun xiaomiAndItsFreeFirmwares() {
        near(22.5f, BleThermometer.atc(hex("A4 C1 38 11 22 33 00 E1 32 64 0B B8 01")))
        near(-3.2f, BleThermometer.atc(hex("A4 C1 38 11 22 33 FF E0 32 64 0B B8 01")))
        near(21.34f, BleThermometer.atc(hex("33 22 11 38 C1 A4 56 08 88 13 B8 0B 64 01 00")))
        near(-12.34f, BleThermometer.atc(hex("33 22 11 38 C1 A4 2E FB 88 13 B8 0B 64 01 00")))
        assertNull(BleThermometer.atc(ByteArray(14)))
        near(23.1f, BleThermometer.xiaomi(hex("50 00 5B 05 01 11 22 33 44 55 66 04 10 02 E7 00")))
        near(21.5f, BleThermometer.xiaomi(hex("50 20 AA 01 08 66 55 44 33 22 11 0D 10 04 D7 00 58 02")))
        assertNull("encrypted", BleThermometer.xiaomi(hex("58 00 5B 05 01 11 22 33 44 55 66 04 10 02 E7 00")))
        assertNull("nothing in it", BleThermometer.xiaomi(hex("10 00 5B 05 01 11 22 33 44 55 66")))
    }

    @Test fun goveeSwitchBotAndRuuvi() {
        near(21.5f, BleThermometer.govee(hex("00 03 49 CC 64 00")))
        near(-5.2f, BleThermometer.govee(hex("00 80 CD 14 64 00")))
        assertNull("another Govee, with another meaning", BleThermometer.govee(hex("01 01 01 03 49 CC 64 00")))
        near(22.4f, BleThermometer.switchBot(hex("54 00 64 04 96 32"), null))
        near(-3.7f, BleThermometer.switchBot(hex("54 00 64 07 03 32"), null))
        val maker = hex("AA BB CC DD EE FF 00 00 09 92 32")
        near(18.9f, BleThermometer.switchBot(hex("77 00 64"), maker))
        assertNull("a curtain is no thermometer", BleThermometer.switchBot(hex("63 00 64 04 96 32"), maker))
        near(24.3f, BleThermometer.ruuvi(hex("05 12 FC")))
        near(-10f, BleThermometer.ruuvi(hex("05 F8 30")))
        assertNull(BleThermometer.ruuvi(hex("05 80 00"))); assertNull(BleThermometer.ruuvi(hex("03 12 FC")))
    }

    /** Whatever the device, from what it announces; an impossible value is no value. */
    @Test fun whatIsAnnounced() {
        fun service(id: String) = ParcelUuid.fromString("0000$id-0000-1000-8000-00805f9b34fb")
        near(23.45f, BleThermometer.temperature(mapOf(service("fcd2") to hex("40 02 29 09")), null))
        near(22.5f, BleThermometer.temperature(mapOf(service("181a") to hex("A4 C1 38 11 22 33 00 E1 32 64 0B B8 01")), null))
        near(21.5f, BleThermometer.temperature(emptyMap(), SparseArray<ByteArray>().apply { put(0xEC88, hex("00 03 49 CC 64 00")) }))
        assertNull("a phone, a headset", BleThermometer.temperature(emptyMap(), SparseArray<ByteArray>().apply { put(0x004C, hex("10 05 03 18 AA BB")) }))
        assertNull("90 °C", BleThermometer.temperature(mapOf(service("fcd2") to hex("40 57 5A")), null))
    }

    private val mine = "A4:C1:38:11:22:33"
    private fun announce(address: String, bytes: String) = ScanResult(ShadowBluetoothDevice.newInstance(address),
        ReflectionHelpers.callStaticMethod<ScanRecord>(ScanRecord::class.java, "parseFromBytes", ReflectionHelpers.ClassParameter.from(ByteArray::class.java, hex(bytes))), -60, 0)
    private val at23 = "07 16 D2 FC 40 02 29 09"

    /** Only the one chosen, asked for by its address, the search as light as can be and stopped at its first value. */
    @Test fun onlyTheThermometerChosen() {
        var filters: List<ScanFilter>? = null; var pace = -1; var stopped = 0
        BleThermometer.listen = { f, s, heard ->
            filters = f; pace = s.scanMode
            heard(announce("A4:C1:38:00:00:01", "07 16 D2 FC 40 02 3E FE"))
            heard(announce(mine, at23));
            { stopped++ }
        }
        assertEquals("none chosen", Trouble.NOT_SET, trouble { BleThermometer.read(c, byHand = false) })
        assertEquals(-1, pace)
        prefs.cabinBleMac = mine
        near(23.45f, runBlocking { BleThermometer.read(c, byHand = false) }.tempC)
        assertEquals(listOf(mine), filters!!.map { it.deviceAddress })
        assertEquals(ScanSettings.SCAN_MODE_LOW_POWER, pace); assertEquals(1, stopped)
        runBlocking { BleThermometer.read(c, byHand = true) }
        assertEquals("asked by hand: at once", ScanSettings.SCAN_MODE_LOW_LATENCY, pace); assertEquals(2, stopped)
    }

    @Test fun theSearchStopsWithTheScreen() {
        var stopped = false
        BleThermometer.listen = { _, _, _ -> { stopped = true } }
        prefs.cabinBleMac = mine
        runBlocking {
            val reading = launch { BleThermometer.read(c, byHand = false) }
            yield(); assertFalse(stopped)
            reading.cancelAndJoin()
        }
        assertTrue(stopped)
    }

    // ── Home Assistant ──

    private fun ha(state: String, unit: String = "°C", more: String = "") = CabinTemp.ofHa(JSONObject("""{"state":"$state","attributes":{"unit_of_measurement":"$unit"}$more}"""))

    @Test fun homeAssistant() {
        near(21.4f, ha("21.4")?.tempC); near(20f, ha("68.0", "°F")?.tempC); near(-5f, ha("-5")?.tempC)
        for (none in listOf("unavailable", "unknown", "", "87", "-128")) assertNull("« $none »", ha(none))
        // Changed two hours ago, still reported a minute ago: current. Not reported since: too old to be shown.
        fun ago(min: Long) = Instant.now().minusSeconds(min * 60).toString()
        assertTrue(ha("21", more = ""","last_updated":"${ago(120)}","last_reported":"${ago(1)}"""")!!.usable)
        assertFalse(ha("21", more = ""","last_updated":"${ago(120)}"""")!!.usable)
        assertTrue("a clock ahead of ours", ha("21", more = ""","last_updated":"${ago(-5)}"""")!!.usable)
    }

    @Test fun theSensorsOffered() {
        fun one(id: String, name: String, unit: String, kind: String) = """{"entity_id":"$id","state":"20","attributes":{"friendly_name":"$name","unit_of_measurement":"$unit","device_class":"$kind"}}"""
        val found = CabinTemp.sensors(JSONArray("[" + listOf(one("sensor.living_room", "Living room", "°C", "temperature"), one("sensor.mg4_interior_temperature", "Interior", "°C", "temperature"),
            one("sensor.humidity", "Humidity", "%", "humidity"), one("climate.house", "House", "°C", "temperature"), one("sensor.attic", "Attic", "°F", "")).joinToString(",") + "]"))
        assertEquals("the car's first, then by name", listOf("Interior", "Attic", "Living room"), found.map { it.name })
        assertEquals("20 °F", found[1].value)
    }

    // ── MG iSMART: the wrapping ──

    /** The library's own examples (saic-python-client-ng, tests/security_test.py). */
    @Test fun signedAsThePhoneApp() {
        fun sign(path: String, body: String) = Ismart.seal(body, path, "dummy_token", "application/json", "20230514123000", "1234").signature
        assertEquals("afd4eaf98af2d964f8ea840fc144ee7bae95dbeeeb251d5e3a01371442f92eeb", sign("/api/v1/data", """{"key": "value"}"""))
        assertEquals("ff8cb13ebcce5958e7fbfe602716c653fd72ce78842be87b6d50dccede198735", sign("", """{"key": "value"}"""))
        assertEquals("332c85836aa9afc864282436a740eb2cc778fafd1fea74dd887c1f8de5056de0", sign("/api/v1/data", ""))
    }

    private fun hash(kind: String, t: String) = MessageDigest.getInstance(kind).digest(t.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun md5(t: String) = hash("MD5", t)
    private fun aes(mode: Int, key: String, iv: String) = Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(mode, SecretKeySpec(hex(key), "AES"), IvParameterSpec(hex(iv))) }

    /** What was sent, in clear, as MG's server reads it. */
    private fun opened(r: Ismart.Sent): String {
        val at = r.headers.getValue("APP-SEND-DATE"); val type = r.headers.getValue("ORIGINAL-CONTENT-TYPE")
        val key = md5(md5("/" + r.url.substringAfter("/v1/") + r.headers.getValue("tenant-id") + (r.headers["blade-auth"] ?: "") + "app") + at + "1" + type)
        return String(aes(Cipher.DECRYPT_MODE, key, md5(at)).doFinal(hex(r.body)))
    }

    /** An answer wrapped as MG's. */
    private fun wrapped(text: String): Ismart.Got {
        val at = "1734700000000"; val type = "application/json"
        val sealed = aes(Cipher.ENCRYPT_MODE, md5(at + "1" + type), md5(at)).doFinal(text.toByteArray()).joinToString("") { "%02x".format(it) }
        return Ismart.Got(200, sealed, mapOf("ORIGINAL-CONTENT-TYPE" to type, "APP-SEND-DATE" to at))
    }

    // ── MG iSMART: the account and its session ──

    private val sent = mutableListOf<Ismart.Sent>()
    private val paths get() = sent.map { it.url.substringAfter("/v1/").substringBefore("?") }

    /** MG's server: [answer] by path, a session that opens and one car when it says nothing. */
    private fun mg(answer: (String) -> Ismart.Got? = { null }) {
        sent.clear()
        Ismart.exchange = { r ->
            sent += r
            val path = r.url.substringAfter("/v1/").substringBefore("?")
            answer(path) ?: when (path) {
                "oauth/token" -> wrapped("""{"code":0,"data":{"access_token":"token-1","expires_in":864000}}""")
                "vehicle/list" -> wrapped("""{"code":0,"data":{"vinList":[{"vin":"TESTVIN0000000002","modelName":"MG ZS"},{"vin":"TESTVIN0000000001","name":null,"modelName":"MG4","isCurrentVehicle":true}]}}""")
                "vehicle/status/cache" -> wrapped(status(21, ageMin = 1))
                else -> error("not asked for: $path")
            }
        }
    }
    private fun status(t: Int, ageMin: Int) = """{"code":0,"data":{"statusTime":${System.currentTimeMillis() / 1000 - ageMin * 60},"basicVehicleStatus":{"interiorTemperature":$t}}}"""
    private fun read(byHand: Boolean = false) = runBlocking { Ismart.read(c, byHand) }
    private fun account() { assertTrue(Ismart.edit(c, Ismart.Region.EU, "driver@example.com", "abc")) }
    /** The last sign-in was [min] minutes ago. */
    private fun signedIn(min: Long) {
        prefs.cabinIsmart = SecretBox.close(JSONObject(SecretBox.open(prefs.cabinIsmart!!)!!).put("signedAt", System.currentTimeMillis() - min * 60_000).toString())
    }

    @Test fun readFromTheAccount() {
        assertEquals("nothing typed", Trouble.NOT_SET, trouble { read() })
        account(); mg()
        near(21f, read().tempC)
        assertEquals(listOf("oauth/token", "vehicle/list", "vehicle/status/cache"), paths)
        assertTrue(sent.all { it.url.startsWith("https://gateway-mg-eu.soimt.com/") })
        // The password as its SHA-1 only, never itself; the car's number as its SHA-256
        val form = opened(sent.first())
        assertTrue(form, "username=driver%40example.com" in form && "loginType=2" in form && "password=${hash("SHA-1", "abc")}" in form)
        assertFalse("password=abc" in form)
        assertFalse(sent.any { "TESTVIN" in it.url })
        assertEquals("the car the account is set to", "MG4", Ismart.account(c).car)
        // The session and the car are kept: one request the next time
        mg(); read()
        assertEquals(listOf("vehicle/status/cache"), paths)
        assertEquals("token-1", sent.single().headers["blade-auth"])
    }

    @Test fun anOldCopyIsNotEnough() {
        account()
        var asked = 0
        mg { path ->
            when (path) {
                "vehicle/status/cache" -> Ismart.Got(200, status(9, ageMin = 20))
                "vehicle/status" -> if (asked++ == 0) Ismart.Got(200, """{"code":4,"message":"wait"}""", mapOf("event-id" to "77")) else Ismart.Got(200, status(19, ageMin = 0))
                else -> null
            }
        }
        near(19f, read().tempC)
        assertEquals(listOf("0", "77"), sent.filter { "vehicle/status?" in it.url }.map { it.headers["event-id"] })
        // The car does not answer: the copy, as long as it can be shown, then nothing
        mg { path -> when (path) { "vehicle/status/cache" -> Ismart.Got(200, status(9, ageMin = 20)); "vehicle/status" -> Ismart.Got(200, """{"code":3}"""); else -> null } }
        near(9f, read().tempC)
        mg { path -> when (path) { "vehicle/status/cache" -> Ismart.Got(200, status(9, ageMin = 40)); "vehicle/status" -> Ismart.Got(200, """{"code":3}"""); else -> null } }
        assertEquals(Trouble.OFFLINE, trouble { read() })
        // The car asleep, or without the value: MG's marks for it are no temperatures
        assertNull(Ismart.reading(JSONObject(status(87, 0)).getJSONObject("data"))); assertNull(Ismart.reading(JSONObject(status(-128, 0)).getJSONObject("data"))); assertNull(Ismart.reading(null))
    }

    /** The phone app has opened the account: its session is not taken back before 15 min, except by hand. */
    @Test fun theSessionIsNotFoughtFor() {
        account(); mg(); read()
        var closed = true
        val phone = { path: String -> if (path == "vehicle/status/cache" && closed) { closed = false; Ismart.Got(401, """{"code":401}""") } else null }
        mg(phone)
        assertEquals(Trouble.TAKEN, trouble { read() })
        assertEquals("no sign-in", listOf("vehicle/status/cache"), paths)
        mg(phone); assertEquals(Trouble.TAKEN, trouble { read() }); assertEquals(emptyList<String>(), paths)
        signedIn(min = 16); near(21f, read().tempC); assertEquals(listOf("oauth/token", "vehicle/status/cache"), paths)
        closed = true; mg(phone); near(21f, read(byHand = true).tempC)
        assertEquals(listOf("vehicle/status/cache", "oauth/token", "vehicle/status/cache"), paths)
    }

    /** A wrong password is not tried again by itself before a day: MG would lock the account. */
    @Test fun aRefusalIsNotTriedAgain() {
        val refused = { path: String -> if (path == "oauth/token") Ismart.Got(400, """{"code":1001,"message":"wrong"}""") else null }
        account(); mg(refused)
        assertEquals(Trouble.REFUSED, trouble { read() }); assertEquals(1, sent.size)
        repeat(3) { assertEquals(Trouble.REFUSED, trouble { read() }) }
        signedIn(min = 23 * 60); assertEquals(Trouble.REFUSED, trouble { read() }); assertEquals("nothing sent", 1, sent.size)
        signedIn(min = 25 * 60); trouble { read() }; assertEquals("once a day", 2, sent.size)
        // Typed again: at once
        assertTrue(Ismart.edit(c, password = "abd")); mg(); near(21f, read().tempC)
    }

    /** A failure of the server is no refusal: an hour later, then taken for one; a page in place of an answer counts for nothing. */
    @Test fun aFailureIsNotARefusal() {
        account(); mg { if (it == "oauth/token") Ismart.Got(500, """{"code":500}""") else null }
        assertEquals(Trouble.OFFLINE, trouble { read() })
        signedIn(min = 50); assertEquals(Trouble.OFFLINE, trouble { read() }); assertEquals(1, sent.size)
        signedIn(min = 61); assertEquals(Trouble.REFUSED, trouble { read() }); assertEquals(2, sent.size)
        account(); mg { if (it == "oauth/token") Ismart.Got(502, "<html>Bad gateway</html>") else null }
        assertEquals(Trouble.OFFLINE, trouble { read() })
        mg(); near(21f, read().tempC)
    }

    @Test fun anotherAccountTypedMeanwhile() {
        account()
        mg { if (it == "oauth/token") { Ismart.edit(c, user = "other@example.com"); null } else null }
        read()
        assertEquals("other@example.com" to "", Ismart.account(c).let { it.user to it.token })
    }

    @Test fun phoneNumbers() {
        for ((typed, code, number) in listOf(Triple("+447700900000", "44", "7700900000"), Triple("+44 (0)7700 900000", "44", "7700900000"), Triple("+353 871234567", "353", "871234567"),
            Triple("+353871234567", "353", "871234567"), Triple("+15551234567", "1", "5551234567"))) assertEquals(typed, code to number, Ismart.phone(typed))
        assertNull("without its country", Ismart.phone("0612345678")); assertFalse(Ismart.valid("0612345678")); assertTrue(Ismart.valid("driver@example.com"))
        Ismart.edit(c, user = "+44 7700 900000", password = "abc"); mg(); read()
        val form = opened(sent.first())
        assertTrue(form, "username=7700900000" in form && "countryCode=44" in form && "loginType=1" in form)
    }

    /** Encrypted in the settings, in no backup, kept when one is restored; nothing kept when this car cannot encrypt. */
    @Test fun theAccountStaysInThisCar() {
        account(); mg(); read()
        prefs.cabinTempSource = Source.ISMART.id; prefs.cabinHaEntity = "sensor.mg4_inside"
        val kept = prefs.raw.all.values.joinToString("\n")
        for (secret in listOf("driver", "example.com", hash("SHA-1", "abc"), "token-1", "TESTVIN")) assertFalse(secret, secret in kept)
        assertEquals("Account(eu)", Ismart.account(c).toString())
        for (k in listOf("cabin_temp_source", "cabin_ha_entity", "cabin_ha_name", "cabin_ble_mac", "cabin_ble_name", "cabin_ismart")) {
            assertTrue(k, Profiles.classified(k)); assertFalse("the car's, not a driver's: $k", Profiles.isPersonal(k))
        }
        val box = prefs.cabinIsmart
        for (withToken in listOf(false, true)) {
            val saved = SettingsBackup.build(c, SettingsBackup.Options(history = false, haToken = withToken), "1.9.3")
            assertTrue("cabin_temp_source" in saved && "sensor.mg4_inside" in saved)
            assertFalse("cabin_ismart" in saved || box!!.take(24) in saved)
            assertTrue(SettingsBackup.restore(c, JSONObject(saved)))
            assertEquals("this car's account stays", box, prefs.cabinIsmart)
        }
        Ismart.forget(c); assertFalse(Ismart.account(c).ready); assertFalse(prefs.raw.contains("cabin_ismart"))
        SecretBox.key = { throw java.security.KeyStoreException() }
        assertFalse(Ismart.edit(c, user = "driver@example.com")); assertNull(prefs.cabinIsmart)
    }

    // ── What is shown ──

    private fun step() = runBlocking { CabinTemp.step(c) }

    @Test fun offByDefault() {
        BleThermometer.listen = { _, _, _ -> error("nothing is read") }; Ismart.exchange = { error("nothing is asked") }
        assertEquals(Source.OFF, CabinTemp.source(c))
        assertNull(CabinTemp.label(c)); assertNull(step())
    }

    /** Read at its own pace, kept while the source fails, a dash once too old: never another temperature. */
    @Test fun theLastReadingThenADash() {
        var searches = 0; var on = true
        BleThermometer.listen = { _, _, heard -> if (!on) null else { searches++; heard(announce(mine, at23)); {} } }
        prefs.cabinTempSource = Source.BLE.id; prefs.cabinBleMac = mine; CabinTemp.changed()
        assertEquals("before the first one", "—", CabinTemp.label(c))
        assertEquals(60_000L, step()); assertEquals("23°", CabinTemp.label(c))
        assertTrue("not before its time", step()!! in 1..60_000L); assertEquals(1, searches)
        CabinTemp.refresh(); step(); assertEquals("asked by hand", 2, searches)
        // Bluetooth switched off: looked at again soon, the last reading stays while it is recent
        on = false; ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
        assertEquals(15_000L, step()); assertEquals(Trouble.NO_BLUETOOTH, CabinTemp.state.value.trouble); assertEquals("23°", CabinTemp.label(c))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(9)); assertEquals("—", CabinTemp.label(c))
        // Switched on again: read again without a restart
        on = true; assertEquals(60_000L, step()); assertEquals("23°", CabinTemp.label(c)); assertEquals(Trouble.NONE, CabinTemp.state.value.trouble)
        // Another source: the former one's reading is not its own
        prefs.cabinTempSource = Source.HA.id; assertEquals("—", CabinTemp.label(c))
    }

    /** The settings changed while it was read: the value is nobody's. */
    @Test fun aReadingOfTheFormerSource() {
        BleThermometer.listen = { _, _, heard -> prefs.cabinTempSource = Source.HA.id; CabinTemp.changed(); heard(announce(mine, at23)); {} }
        prefs.cabinTempSource = Source.BLE.id; prefs.cabinBleMac = mine; CabinTemp.changed()
        step()
        assertEquals(CabinTemp.State(), CabinTemp.state.value); assertEquals("—", CabinTemp.label(c))
    }

    /** A server out of reach is left alone longer and longer; what costs nothing to look at keeps its pace. */
    @Test fun thePauses() {
        val min = 60_000L
        assertEquals(listOf(1, 5, 15, 15).map { it * min }, (0..3).map { CabinTemp.pauseAfter(Source.ISMART, Trouble.OFFLINE, it) })
        assertEquals(min, CabinTemp.pauseAfter(Source.HA, Trouble.NO_VALUE, 9)); assertEquals(min, CabinTemp.pauseAfter(Source.BLE, Trouble.SILENT, 9))
        assertEquals(Trouble.NO_VALUE, CabinTemp.why(java.io.IOException("HTTP 404"))); assertEquals(Trouble.OFFLINE, CabinTemp.why(java.io.IOException("HTTP 500")))
    }

    /** The compatibility report: the source and how it goes, nothing of the account. */
    @Test fun theReport() {
        account(); mg(); prefs.cabinTempSource = Source.ISMART.id; CabinTemp.changed(); step()
        val line = CabinTemp.report(c)
        assertTrue(line, line.startsWith("ISMART (") && line.endsWith("NONE"))
        assertFalse(line, "driver" in line || "TESTVIN" in line)
    }
}
