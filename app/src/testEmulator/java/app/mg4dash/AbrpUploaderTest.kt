package app.mg4dash

import android.content.Context
import android.location.Location
import android.net.TrafficStats
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.energy.AbrpSchedule
import app.mg4dash.energy.AbrpSample
import app.mg4dash.energy.AbrpTelemetry
import app.mg4dash.energy.AbrpUploader
import app.mg4dash.map.LocationRepo
import app.mg4dash.settings.AbrpWindow
import app.mg4dash.system.DataUsage
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import kotlinx.coroutines.flow.MutableStateFlow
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AbrpUploaderTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)
    private lateinit var beforeState: app.mg4dash.car.VehicleState

    @Before
    fun setUp() {
        beforeState = CarBridge.state.value
        AbrpUploader.resetForTest()
        prefs.raw.edit().clear().commit()
        TrueSocStore.forTests(false)
        CarBridge.testState { it.copy(batteryPercent = 72, socPrecise = 72.4f, speedKmh = 50f, outsideTemp = 18.5f, rangeKm = 280, odometerKm = 12345, chargeStatus = 0, chargeCableConnected = false) }
    }

    @After
    fun tearDown() {
        AbrpUploader.resetForTest()
        TrueSocStore.forTests(false)
        prefs.raw.edit().clear().commit()
        CarBridge.testState { beforeState }
    }

    private fun fakeConnection(
        code: Int,
        body: String = "",
        errorBody: String = "",
        ioError: IOException? = null,
        onRequest: (URL, String?, Int) -> Unit = { _, _, _ -> },
    ): (URL) -> HttpURLConnection = { url ->
        object : HttpURLConnection(url) {
            override fun connect() {}
            override fun disconnect() {}
            override fun usingProxy(): Boolean = false
            override fun getOutputStream() = ByteArrayOutputStream()
            override fun getResponseCode(): Int {
                onRequest(url, getRequestProperty("Authorization"), TrafficStats.getThreadStatsTag())
                if (ioError != null) throw ioError
                return code
            }
            override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
            override fun getErrorStream() = ByteArrayInputStream(errorBody.toByteArray())
        }
    }

    // ── AbrpTelemetry ──

    @Test
    fun jsonFormatsAndOmitsNullOrNonFiniteFields() {
        val sample = AbrpSample(
            utc = 1_750_000_000L,
            soc = 72.46,
            powerKw = -11.004,
            speedKmh = Double.NaN,
            lat = 48.8584129,
            lon = 2.2945111,
            elevation = 35.4,
            heading = null,
            isCharging = true,
            isParked = true,
            extTempC = 18.0,
            battTempC = null,
            estBatteryRangeKm = 280.6,
            odometerKm = 12345.0,
            soh = 96.44,
            capacityKwh = 61.0,
        )
        val raw = AbrpTelemetry.json(sample)
        val j = JSONObject(raw)
        assertEquals(1_750_000_000L, j.getLong("utc"))
        assertEquals(72.5, j.getDouble("soc"), 1e-9)
        assertEquals("-11", raw.substringAfter("\"power\":").substringBefore(","))
        assertFalse(j.has("speed"))
        assertEquals(48.858413, j.getDouble("lat"), 1e-9)
        assertEquals(2.294511, j.getDouble("lon"), 1e-9)
        assertEquals(35, j.getInt("elevation"))
        assertFalse(j.has("heading"))
        assertTrue(j.getBoolean("is_charging"))
        assertTrue(j.getBoolean("is_parked"))
        assertEquals("18", raw.substringAfter("\"ext_temp\":").substringBefore(","))
        assertFalse(j.has("batt_temp"))
        assertEquals(281, j.getInt("est_battery_range"))
        assertEquals("12345", raw.substringAfter("\"odometer\":").substringBefore(","))
        assertEquals(96.4, j.getDouble("soh"), 1e-9)
        assertEquals("61", raw.substringAfter("\"capacity\":").substringBefore("}"))
    }

    @Test
    fun worthSendingRequiresFiniteSocInRange() {
        assertTrue(AbrpTelemetry.worthSending(AbrpSample(utc = 1L, soc = 0.0)))
        assertTrue(AbrpTelemetry.worthSending(AbrpSample(utc = 1L, soc = 55.5)))
        assertTrue(AbrpTelemetry.worthSending(AbrpSample(utc = 1L, soc = 100.0)))
        assertFalse(AbrpTelemetry.worthSending(AbrpSample(utc = 1L, soc = null)))
        assertFalse(AbrpTelemetry.worthSending(AbrpSample(utc = 1L, soc = -0.1)))
        assertFalse(AbrpTelemetry.worthSending(AbrpSample(utc = 1L, soc = 100.1)))
        assertFalse(AbrpTelemetry.worthSending(AbrpSample(utc = 1L, soc = Double.NaN)))
        assertFalse(AbrpTelemetry.worthSending(AbrpSample(utc = 1L, soc = Double.POSITIVE_INFINITY)))
    }

    @Test
    fun withoutPositionStripsGpsFieldsAndKeepsValidJson() {
        val sample = AbrpSample(
            utc = 1_750_000_000L,
            soc = 60.0,
            lat = 48.8584,
            lon = 2.2945,
            elevation = 35.0,
            heading = 120.0,
            odometerKm = 1000.0,
        )
        val redacted = AbrpTelemetry.withoutPosition(AbrpTelemetry.json(sample))
        val j = JSONObject(redacted)
        assertFalse(j.has("lat"))
        assertFalse(j.has("lon"))
        assertFalse(j.has("elevation"))
        assertFalse(j.has("heading"))
        assertEquals(60, j.getInt("soc"))
        assertEquals(1000, j.getInt("odometer"))

        val trailing = AbrpTelemetry.withoutPosition("""{"utc":1,"soc":60,"lat":48.8,"lon":2.2}""")
        val jt = JSONObject(trailing)
        assertFalse(jt.has("lat"))
        assertFalse(jt.has("lon"))
        assertEquals(60, jt.getInt("soc"))
    }

    @Test
    fun isChargingRulesHandleRegenV2lFinishedAndFallback() {
        assertEquals(false, AbrpTelemetry.isCharging(plugged = false, powerKw = -35.0))
        assertEquals(true, AbrpTelemetry.isCharging(plugged = true, powerKw = -7.2))
        assertEquals(false, AbrpTelemetry.isCharging(plugged = true, powerKw = -0.1))
        assertEquals(false, AbrpTelemetry.isCharging(plugged = true, powerKw = 0.0, chargeStatus = 2))
        assertEquals(false, AbrpTelemetry.isCharging(plugged = true, powerKw = -5.0, chargeStatus = 13))
        assertEquals(false, AbrpTelemetry.isCharging(plugged = true, powerKw = null, chargeStatus = 11))
        assertEquals(true, AbrpTelemetry.isCharging(plugged = true, powerKw = null, chargeStatus = 1))
        assertEquals(true, AbrpTelemetry.isCharging(plugged = true, powerKw = null, chargeStatus = 10))
        assertEquals(true, AbrpTelemetry.isCharging(plugged = true, powerKw = null, chargeStatus = 12))
        assertEquals(false, AbrpTelemetry.isCharging(plugged = true, powerKw = null, chargeStatus = 7))
        assertEquals(true, AbrpTelemetry.isCharging(plugged = true, powerKw = null, chargeStatus = null, chargeCtrl = 1))
        assertEquals(false, AbrpTelemetry.isCharging(plugged = true, powerKw = null, chargeStatus = null, chargeCtrl = 2))
        assertNull(AbrpTelemetry.isCharging(plugged = null, powerKw = -10.0))
    }

    // ── AbrpSchedule ──

    @Test
    fun scheduleIntervalsAndBackoff() {
        val parked = AbrpSample(utc = 1L, soc = 50.0, speedKmh = 0.0, isParked = true, isCharging = false)
        val charging = parked.copy(isCharging = true)
        val driving = parked.copy(speedKmh = 50.0, isParked = false)
        val unparkedStopped = parked.copy(speedKmh = 0.0, isParked = false)
        assertEquals(AbrpSchedule.PARKED_MS, AbrpSchedule.intervalMs(parked, failures = 0))
        assertEquals(AbrpSchedule.CHARGING_MS, AbrpSchedule.intervalMs(charging, failures = 0))
        assertEquals(AbrpSchedule.DRIVING_MS, AbrpSchedule.intervalMs(driving, failures = 0))
        assertEquals(AbrpSchedule.DRIVING_MS, AbrpSchedule.intervalMs(unparkedStopped, failures = 0))
        assertEquals(AbrpSchedule.BACKOFF_MS, AbrpSchedule.intervalMs(driving, failures = 3))
        assertEquals(AbrpSchedule.PARKED_MS, AbrpSchedule.intervalMs(parked, failures = 5))
        assertEquals(0L, AbrpSchedule.jitterMs(-1.0))
        assertEquals(AbrpSchedule.MAX_JITTER_MS, AbrpSchedule.jitterMs(2.0))
    }

    // ── AbrpUploader.send & outcomes ──

    @Test
    fun sendTagsSocketSetsAuthEncodesParamsAndRedactsLogs() {
        var seenUrl: URL? = null
        var seenAuth: String? = null
        var seenTag = 0
        AbrpUploader.openConnection = fakeConnection(200, body = """{"status":"ok"}""") { url, auth, tag ->
            seenUrl = url; seenAuth = auth; seenTag = tag
        }
        val secretToken = "tok-super-secret-123"
        val secretKey = "key-super-secret-456"
        val sampleJson = AbrpTelemetry.json(AbrpSample(utc = 1_750_000_000L, soc = 71.2, lat = 48.858412, lon = 2.294511))
        val (outcome, detail) = AbrpUploader.send(secretKey, secretToken, sampleJson, updateScheduleState = true)
        assertEquals(AbrpUploader.Outcome.ACCEPTED, outcome)
        assertEquals("", detail)
        assertEquals("APIKEY $secretKey", seenAuth)
        assertEquals(DataUsage.ABRP_TAG, seenTag)
        val query = seenUrl!!.query
        assertTrue(query.contains("token="))
        assertTrue(query.contains("tlm="))
        assertEquals(secretToken, URLDecoder.decode(query.substringAfter("token=").substringBefore("&"), "UTF-8"))
        assertEquals(sampleJson, URLDecoder.decode(query.substringAfter("tlm="), "UTF-8"))

        val logs = Log.snapshot().joinToString("\n")
        assertFalse("token leaked", logs.contains(secretToken))
        assertFalse("api key leaked", logs.contains(secretKey))
        assertFalse("lat leaked", logs.contains("48.858412"))
        assertFalse("lon leaked", logs.contains("2.294511"))
    }

    @Test
    fun sendMapsRefusedErrorBodyRateLimitAndOffline() {
        AbrpUploader.openConnection = fakeConnection(400, errorBody = """{"status":"error","error":"bad token"}""")
        assertEquals(AbrpUploader.Outcome.REFUSED, AbrpUploader.send("k", "t", "{}").first)

        AbrpUploader.openConnection = fakeConnection(200, body = """{"status":"error","result":"invalid"}""")
        assertEquals(AbrpUploader.Outcome.REFUSED, AbrpUploader.send("k", "t", "{}").first)

        AbrpUploader.openConnection = fakeConnection(200, body = "")
        assertEquals(AbrpUploader.Outcome.REFUSED, AbrpUploader.send("k", "t", "{}").first)

        AbrpUploader.openConnection = fakeConnection(200, body = "<html>captive portal</html>")
        assertEquals(AbrpUploader.Outcome.REFUSED, AbrpUploader.send("k", "t", "{}").first)

        AbrpUploader.openConnection = fakeConnection(429, errorBody = "rate limit")
        assertEquals(AbrpUploader.Outcome.RATE_LIMITED, AbrpUploader.send("k", "t", "{}").first)

        AbrpUploader.openConnection = fakeConnection(200, ioError = IOException("offline"))
        assertEquals(AbrpUploader.Outcome.NO_INTERNET, AbrpUploader.send("k", "t", "{}").first)

        var badKeyCalled = false
        AbrpUploader.openConnection = fakeConnection(200, body = """{"status":"ok"}""") { _, _, _ -> badKeyCalled = true }
        val badKey = "bad\nkey-secret-value"
        assertEquals(AbrpUploader.Outcome.REFUSED, AbrpUploader.send(badKey, "t", "{}").first)
        assertFalse("invalid key must not open connection", badKeyCalled)
        assertFalse("invalid key must not leak in logs", Log.snapshot().joinToString("\n").contains("key-secret-value"))
    }

    @Test
    fun syncRestartsWhenCredentialsChangeAndSkips2019WithoutFix() {
        prefs.abrpEnabled = true
        prefs.abrpToken = "tok-1"
        AbrpUploader.start(ctx)
        val genField = AbrpUploader::class.java.getDeclaredField("runGeneration").apply { isAccessible = true }
        val g1 = genField.getInt(AbrpUploader)
        prefs.abrpToken = "tok-2"
        AbrpUploader.sync(ctx)
        val g2 = genField.getInt(AbrpUploader)
        assertTrue("changing token must restart with new generation", g2 > g1)
        prefs.abrpApiKey = "personal-key-1"
        AbrpUploader.sync(ctx)
        assertTrue("changing API key must restart with new generation", genField.getInt(AbrpUploader) > g2)

        var sent = false
        AbrpUploader.openConnection = fakeConnection(200, body = """{"status":"ok"}""") { _, _, _ -> sent = true }
        AbrpUploader.sampleReader = { AbrpSample(utc = 1_546_300_800L, soc = 60.0) }
        AbrpUploader.tickOnce(genField.getInt(AbrpUploader))
        assertFalse("must not send 2019 utc", sent)
    }

    @Test
    fun bodyReadIoErrorMapsToNoInternet() {
        AbrpUploader.openConnection = { url ->
            object : HttpURLConnection(url) {
                override fun connect() {}
                override fun disconnect() {}
                override fun usingProxy() = false
                override fun getOutputStream() = ByteArrayOutputStream()
                override fun getResponseCode() = 200
                override fun getInputStream() = object : java.io.InputStream() {
                    override fun read(): Int = throw IOException("truncated")
                }
            }
        }
        assertEquals(AbrpUploader.Outcome.NO_INTERNET, AbrpUploader.send("k", "t", "{}").first)
    }

    @Test
    fun sendHandlesOpenConnectionErrorsLongJsonAnd3xxReadErrors() {
        AbrpUploader.openConnection = { throw IOException("socket factory") }
        assertEquals(AbrpUploader.Outcome.NO_INTERNET, AbrpUploader.send("k", "t", "{}").first)

        AbrpUploader.openConnection = { throw IllegalArgumentException("bad url") }
        assertEquals(AbrpUploader.Outcome.REFUSED, AbrpUploader.send("k", "t", "{}").first)

        val longOk = """{"status":"ok","pad":"${"a".repeat(250)}"}"""
        AbrpUploader.openConnection = fakeConnection(200, body = longOk)
        assertEquals(AbrpUploader.Outcome.ACCEPTED, AbrpUploader.send("k", "t", "{}").first)

        AbrpUploader.openConnection = { url ->
            object : HttpURLConnection(url) {
                override fun connect() {}
                override fun disconnect() {}
                override fun usingProxy() = false
                override fun getOutputStream() = ByteArrayOutputStream()
                override fun getResponseCode() = 302
                override fun getInputStream() = object : java.io.InputStream() {
                    override fun read(): Int = throw IOException("redirect stream")
                }
            }
        }
        assertEquals(AbrpUploader.Outcome.REFUSED, AbrpUploader.send("k", "t", "{}").first)
    }

    @Test
    fun carPropsAreaKeySeparatesGlobalAreas() {
        assertTrue(CarProps.areaKey(CarProps.EV_BATTERY_AVG_TEMP, 0x1000000) != CarProps.areaKey(CarProps.EV_BATTERY_AVG_TEMP, 0))
    }

    @Test
    fun testChecksTokenAndChargeBeforeSending() {
        assertEquals(AbrpUploader.Outcome.NO_TOKEN, AbrpUploader.test(ctx, "   ", "").first)

        AbrpUploader.sampleReader = { AbrpSample(utc = 1L, soc = null) }
        assertEquals(AbrpUploader.Outcome.NO_CHARGE, AbrpUploader.test(ctx, "tok", "").first)

        AbrpUploader.sampleReader = { AbrpSample(utc = 1_546_300_800L, soc = 80.0) }
        val (clockOutcome, clockDetail) = AbrpUploader.test(ctx, "tok", "")
        assertEquals(AbrpUploader.Outcome.REFUSED, clockOutcome)
        assertEquals("clock not set", clockDetail)

        var called = false
        AbrpUploader.sampleReader = { AbrpSample(utc = 1_750_000_000L, soc = 80.0) }
        AbrpUploader.openConnection = fakeConnection(200, body = """{"status":"ok"}""") { _, auth, _ ->
            called = true
            assertEquals("APIKEY ${AbrpUploader.DEFAULT_API_KEY}", auth)
        }
        assertEquals(AbrpUploader.Outcome.ACCEPTED, AbrpUploader.test(ctx, "tok", "").first)
        assertTrue(called)
    }

    // ── AbrpUploader.read & freshness ──

    @Test
    fun readUsesTrueSocBmsPowerAndCapacity() {
        val trueTable = FloatArray(21) { (it * 5).let { p -> (p - 2).coerceAtLeast(0).toFloat() } }
        TrueSocStore.forTests(onValue = true, t = trueTable)
        prefs.batteryKwh = 58.5f
        CarProps.start(ctx)
        CarBridge.testState { it.copy(batteryPercent = 50, socPrecise = 50.0f, speedKmh = 36f, outsideTemp = 12.5f, rangeKm = 210, odometerKm = 8000, chargeStatus = 0, chargeCableConnected = false) }
        AbrpUploader.clockMs = { 1_750_000_000_000L }

        val sample = AbrpUploader.read(ctx)
        assertEquals(1_750_000_000L, sample.utc)
        assertEquals(48.0, sample.soc!!, 0.2)
        // Mock BMS_PACK_VOL=352.4 V * BMS_PACK_CRNT=35.2 A = 12.404 kW
        assertEquals(352.4 * 35.2 / 1000.0, sample.powerKw!!, 0.01)
        assertEquals(36.0, sample.speedKmh!!, 0.01)
        assertEquals(12.5, sample.extTempC!!, 0.01)
        assertNull("pack temp is not exposed by the MG4 infotainment (#286)", sample.battTempC)
        assertFalse("batt_temp must be omitted from ABRP payload (#286)", JSONObject(AbrpTelemetry.json(sample)).has("batt_temp"))
        assertEquals(210.0, sample.estBatteryRangeKm!!, 0.01)
        assertEquals(8000.0, sample.odometerKm!!, 0.01)
        assertEquals(58.5, sample.capacityKwh!!, 0.01)
    }

    @Test
    fun freshLocationRejectsStaleFixesAndUtcFallsBackFrom2019() {
        val stale = Location("fused").apply {
            latitude = 48.0; longitude = 2.0; time = 1_750_000_000_000L; elapsedRealtimeNanos = 1_000_000_000L
        }
        assertNull(AbrpUploader.freshLocation(stale, nowWallMs = 1_750_000_000_000L, nowElapsedNs = 120_000_000_000L))

        val fresh = Location("fused").apply {
            latitude = 48.5; longitude = 2.5; time = 1_750_000_010_000L; elapsedRealtimeNanos = 100_000_000_000L
        }
        assertNotNull(AbrpUploader.freshLocation(fresh, nowWallMs = 1_750_000_015_000L, nowElapsedNs = 120_000_000_000L))

        // Wall clock stuck in 2019 uses GPS fix time when fresh
        val flowField = LocationRepo::class.java.getDeclaredField("_location").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = flowField.get(LocationRepo) as MutableStateFlow<Location?>
        val prev = flow.value
        try {
            val nowNs = android.os.SystemClock.elapsedRealtimeNanos()
            flow.value = Location("fused").apply {
                latitude = 48.5; longitude = 2.5; time = 1_750_000_000_000L; elapsedRealtimeNanos = nowNs
            }
            AbrpUploader.clockMs = { 1_546_300_800_000L } // 2019-01-01
            val s = AbrpUploader.read(ctx)
            assertEquals(1_750_000_000L, s.utc)
        } finally {
            flow.value = prev
        }
    }

    // ── Maintenance guard & stop ──

    @Test
    fun maintenancePreventsStartingAndStopBlocksLateSend() {
        prefs.abrpEnabled = true
        prefs.abrpToken = "tok"
        prefs.valetMode = true
        AbrpUploader.start(ctx)
        val tickField = AbrpUploader::class.java.getDeclaredField("tick").apply { isAccessible = true }
        assertNull("must not start in maintenance mode", tickField.get(AbrpUploader))

        prefs.valetMode = false
        AbrpUploader.start(ctx)
        assertNotNull(tickField.get(AbrpUploader))
        val genField = AbrpUploader::class.java.getDeclaredField("runGeneration").apply { isAccessible = true }
        val gen = genField.getInt(AbrpUploader)
        AbrpUploader.stop()
        assertNull(tickField.get(AbrpUploader))
        var called = false
        AbrpUploader.openConnection = fakeConnection(200) { _, _, _ -> called = true }
        assertEquals(AbrpUploader.Outcome.REFUSED, AbrpUploader.send("k", "t", "{}", updateScheduleState = true, expectedGen = gen).first)
        assertFalse("stopped upload must not hit the network", called)
    }

    // ── AbrpWindow USB parsing ──

    @Test
    fun parseUsbLinesHandlesBomCommentsSpacesAndOptionalKey() {
        assertEquals("tok123" to null, AbrpWindow.parseUsbLines(listOf("\uFEFFtok123")))
        assertEquals(
            "tok123" to "key456",
            AbrpWindow.parseUsbLines(listOf("", "  # comment", "line with spaces", "\uFEFF  tok123  ", "  key456\t", "ignored"))
        )
        assertEquals(null to null, AbrpWindow.parseUsbLines(listOf("# only comment", "   ", "has space", "bad\u0007ctrl", "nonéascii")))
    }
}
