package app.mg4dash.energy

import android.content.Context
import android.location.Location
import android.os.SystemClock
import app.mg4dash.BuildConfig
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.ReadyState
import app.mg4dash.car.VehicleState
import app.mg4dash.map.LocationRepo
import app.mg4dash.system.DataUsage
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Sends the car's live state to ABRP (A Better Routeplanner) over the car's own internet (the
 * T-box), so iPhone / CarPlay users who do not install MG4Link can still send live data to ABRP.
 *
 * Off unless the user turns it on and enters the token ABRP gives for the car. A reading that
 * cannot be sent is dropped, never queued: a backlog sent in one go after a dead zone would eat
 * the T-box's monthly data. How often it sends depends on what the car is doing, see
 * [AbrpSchedule].
 */
object AbrpUploader {
    private const val TAG = "ABRP"
    private const val TICK_MS = 5_000L
    private const val TIMEOUT_MS = 8_000
    private const val HTTP_TOO_MANY_REQUESTS = 429
    private const val MIN_VALID_WALL_MS = 1_700_000_000_000L
    private const val MIN_VALID_WALL_SEC = MIN_VALID_WALL_MS / 1000L
    private const val LOCATION_MAX_AGE_MS = 60_000L
    private const val LOCATION_MAX_AGE_NS = LOCATION_MAX_AGE_MS * 1_000_000L
    private const val BODY_MAX_CHARS = 200
    private const val BODY_DRAIN_MAX_CHARS = 4_096
    private val ACTIVE_CHARGE_STATES = setOf(1, 3, 10, 12)

    /** Shared ABRP "Telemetry-Only" API key (free, from abetterrouteplanner.com/resources/api). */
    const val DEFAULT_API_KEY = "7278aff7-d840-4a1e-a2c8-86676efd5e77"

    fun effectiveApiKey(prefs: Prefs): String = prefs.abrpApiKey.trim().ifEmpty { DEFAULT_API_KEY }

    internal fun isHeaderSafe(value: String): Boolean =
        value.isNotEmpty() && value.all { it in '\u0021'..'\u007E' }

    /** What happened to one reading. */
    enum class Outcome { ACCEPTED, REFUSED, RATE_LIMITED, NO_INTERNET, NO_CHARGE, NO_TOKEN }

    @Volatile private var app: Context? = null
    @Volatile private var running = false
    @Volatile private var runGeneration = 0
    private val scheduleLock = Any()
    private var executor: ScheduledExecutorService? = null
    private var tick: ScheduledFuture<*>? = null
    private var activeToken = ""
    private var activeApiKey = ""
    private var lastSentAt = 0L
    private var lastPluggedProbeAt = 0L
    private var lastIntervalMs = AbrpSchedule.DRIVING_MS
    private var jitterMs = 0L
    private var failures = 0
    private var reportedFirstSuccess = false

    /** Test hooks. */
    internal var openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
    internal var sampleReader: ((Context) -> AbrpSample)? = null
    internal var clockMs: () -> Long = { System.currentTimeMillis() }
    internal var elapsedMs: () -> Long = { SystemClock.elapsedRealtime() }

    @Synchronized
    fun start(context: Context) {
        if (Maintenance.blocks(context, TAG)) {
            stop()
            return
        }
        val ctx = context.applicationContext
        app = ctx
        val prefs = Prefs(ctx)
        val token = prefs.abrpToken.trim()
        val apiKey = effectiveApiKey(prefs)
        if (!prefs.abrpEnabled || token.isEmpty()) {
            stop()
            return
        }
        ReadyState.init(ctx)
        if (tick != null) {
            if (token == activeToken && apiKey == activeApiKey) {
                synchronized(scheduleLock) { running = true }
                return
            }
            // Credentials changed at runtime: restart immediately with fresh backoff and generation.
            stop()
        }
        val gen = synchronized(scheduleLock) {
            activeToken = token
            activeApiKey = apiKey
            running = true
            lastSentAt = 0L
            lastPluggedProbeAt = 0L
            lastIntervalMs = AbrpSchedule.DRIVING_MS
            jitterMs = 0L
            failures = 0
            reportedFirstSuccess = false
            ++runGeneration
        }
        val exec = executor ?: Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "mg4dash-abrp").apply { isDaemon = true }
        }.also { executor = it }
        tick = exec.scheduleWithFixedDelay({ tickSafely(gen) }, TICK_MS, TICK_MS, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    fun sync(context: Context) {
        val prefs = Prefs(context.applicationContext)
        if (!Maintenance.blocks(context, TAG) && prefs.abrpEnabled && prefs.abrpToken.isNotBlank()) {
            start(context)
        } else {
            stop()
        }
    }

    @Synchronized
    fun stop() {
        synchronized(scheduleLock) {
            running = false
            activeToken = ""
            activeApiKey = ""
            runGeneration++
        }
        tick?.cancel(false)
        tick = null
        executor?.shutdownNow()
        executor = null
    }

    private fun tickSafely(gen: Int) {
        if (!running || gen != runGeneration) return
        try {
            tickOnce(gen)
        } catch (t: Throwable) {
            // Log only the class name: exception messages can contain the request URL, token, or API key.
            Log.w(TAG, "reading or sending failed: ${t.javaClass.simpleName}")
        }
    }

    internal fun tickOnce(gen: Int) {
        val context = app ?: return
        if (Maintenance.blocks(context, TAG)) return
        val prefs = Prefs(context)
        if (!prefs.abrpEnabled || gen != runGeneration) return

        val now = elapsedMs()
        // Fast-path before reading car properties: minimum cadence is DRIVING_MS,
        // and when parked we only wake early if the car leaves Park or begins charging.
        val (prevSentAt, prevIntervalMs, prevJitterMs, prevProbeAt, token, apiKey) = synchronized(scheduleLock) {
            if (!running || gen != runGeneration) return
            FastPathState(lastSentAt, lastIntervalMs, jitterMs, lastPluggedProbeAt, activeToken, activeApiKey)
        }
        if (token.isEmpty() || apiKey.isEmpty()) return
        if (prevSentAt != 0L) {
            val elapsed = now - prevSentAt
            if (elapsed in 0 until AbrpSchedule.DRIVING_MS) return
            if (prevIntervalMs >= AbrpSchedule.PARKED_MS && elapsed in 0 until (prevIntervalMs + prevJitterMs)) {
                val s = CarBridge.state.value
                val parked = runCatching { ReadyState.inPark() }.getOrNull()
                val plugged = s.chargeCableConnected ?: s.chargeStatus?.let { VehicleState.isPlugged(it) }
                val definitelyStillParked = parked == true ||
                    (parked == null && s.speedKmh?.let { kotlin.math.abs(it) <= 1f } == true)
                if (definitelyStillParked) {
                    if (plugged != true) return
                    val chargingHint = !VehicleState.isDischargeMode(s.chargeStatus) &&
                        (s.chargeStatus in ACTIVE_CHARGE_STATES || s.chargeCtrl == 1)
                    if (!chargingHint && prevProbeAt != 0L && (now - prevProbeAt) in 0 until AbrpSchedule.CHARGING_MS) {
                        return
                    }
                    synchronized(scheduleLock) {
                        if (gen == runGeneration) lastPluggedProbeAt = now
                    }
                }
            }
        }

        val sample = sampleReader?.invoke(context) ?: read(context)
        if (sample.utc < MIN_VALID_WALL_SEC) return
        val shouldSend = synchronized(scheduleLock) {
            if (!running || gen != runGeneration) return
            val interval = AbrpSchedule.intervalMs(sample, failures)
            lastIntervalMs = interval
            if (lastSentAt != 0L && now - lastSentAt in 0 until (interval + jitterMs)) return
            // A new offset for each reading: cars share one API key and its request rate limit.
            jitterMs = AbrpSchedule.jitterMs(kotlin.random.Random.nextDouble())
            if (!AbrpTelemetry.worthSending(sample)) return
            lastSentAt = now
            true
        }
        if (shouldSend) send(apiKey, token, AbrpTelemetry.json(sample), updateScheduleState = true, expectedGen = gen)
    }

    private data class FastPathState(
        val sentAt: Long,
        val intervalMs: Long,
        val jitterMs: Long,
        val probeAt: Long,
        val token: String,
        val apiKey: String,
    )

    /**
     * Sends one reading now with [token], for the settings' test button. Blocking: call it off the
     * main thread. Does not touch the schedule.
     */
    fun test(context: Context, token: String, apiKey: String): Pair<Outcome, String> {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) return Outcome.NO_TOKEN to ""
        val cleanKey = apiKey.trim().ifEmpty { DEFAULT_API_KEY }
        if (!isHeaderSafe(cleanKey)) return Outcome.REFUSED to "invalid API key"
        val ctx = context.applicationContext
        ReadyState.init(ctx)
        val sample = sampleReader?.invoke(ctx) ?: read(ctx)
        if (!AbrpTelemetry.worthSending(sample)) return Outcome.NO_CHARGE to ""
        if (sample.utc < MIN_VALID_WALL_SEC) return Outcome.REFUSED to "clock not set"
        return send(cleanKey, cleanToken, AbrpTelemetry.json(sample), updateScheduleState = false)
    }

    internal fun freshLocation(loc: Location?, nowWallMs: Long = clockMs(), nowElapsedNs: Long = SystemClock.elapsedRealtimeNanos()): Location? {
        if (loc == null) return null
        return when {
            loc.elapsedRealtimeNanos > 0L ->
                loc.takeIf { (nowElapsedNs - it.elapsedRealtimeNanos) in 0L..LOCATION_MAX_AGE_NS }
            loc.time > 0L ->
                loc.takeIf { kotlin.math.abs(nowWallMs - it.time) <= LOCATION_MAX_AGE_MS }
            else -> loc.takeIf { BuildConfig.MOCK }
        }
    }

    private fun readGlobalFloat(id: Int): Float? =
        CarProps.readFloatArea(id, 0x1000000)?.takeIf { it.isFinite() }
            ?: CarProps.readFloatArea(id, 0)?.takeIf { it.isFinite() }

    internal fun read(context: Context): AbrpSample {
        val s = CarBridge.state.value
        val wallMs = clockMs()
        val fix = freshLocation(LocationRepo.location.value, wallMs)
        val utcMs = if (wallMs < MIN_VALID_WALL_MS) {
            fix?.time?.takeIf { it >= MIN_VALID_WALL_MS } ?: wallMs
        } else {
            wallMs
        }
        val powerKw = run {
            val v = CarProps.getFloat(CarProps.BMS_PACK_VOL)?.takeIf { it in 100f..900f }
            val i = CarProps.getFloat(CarProps.BMS_PACK_CRNT)?.takeIf { it in -1000f..1000f }
            if (v != null && i != null) {
                (v.toDouble() * i.toDouble() / 1000.0).takeIf { it.isFinite() && kotlin.math.abs(it) <= 400.0 }
            } else {
                readGlobalFloat(CarProps.EV_INSTANTANEOUS_CHARGE_RATE)
                    ?.takeIf { it.isFinite() }
                    ?.let { -it.toDouble() / 1_000_000.0 }
                    ?.takeIf { kotlin.math.abs(it) <= 400.0 }
            }
        }
        val speedKmh = s.speedKmh?.takeIf { it.isFinite() }?.let { kotlin.math.abs(it).toDouble() }
            ?: fix?.takeIf { it.hasSpeed() }?.speed?.takeIf { it.isFinite() }?.let { kotlin.math.abs(it.toDouble()) * 3.6 }
        val plugged = s.chargeCableConnected ?: s.chargeStatus?.let { VehicleState.isPlugged(it) }
        val battTempC = readGlobalFloat(CarProps.EV_BATTERY_AVG_TEMP)
            ?.takeIf { it.isFinite() && it in -50f..120f }?.toDouble()
        val soh = runCatching { BatteryCapacity.health(context)?.percent }
            .getOrNull()?.takeIf { it.isFinite() && it in 1f..100f }?.toDouble()
        val capacityKwh = Prefs(context).batteryKwh.takeIf { it.isFinite() && it in 20f..120f }?.toDouble()
            ?: BatteryCapacity.modelNominal(context).toDouble()
        return AbrpSample(
            utc = utcMs / 1000L,
            soc = TrueSocStore.shown(s)?.takeIf { it.isFinite() }?.toDouble(),
            powerKw = powerKw,
            speedKmh = speedKmh,
            lat = fix?.latitude?.takeIf { it.isFinite() },
            lon = fix?.longitude?.takeIf { it.isFinite() },
            elevation = fix?.takeIf { it.hasAltitude() }?.altitude?.takeIf { it.isFinite() },
            heading = fix?.takeIf { it.hasBearing() }?.bearing?.takeIf { it.isFinite() }?.toDouble(),
            isCharging = AbrpTelemetry.isCharging(plugged, powerKw, s.chargeStatus, s.chargeCtrl),
            isParked = runCatching { ReadyState.inPark() }.getOrNull(),
            extTempC = s.outsideTemp?.takeIf { it.isFinite() && it in -60f..80f }?.toDouble(),
            battTempC = battTempC,
            estBatteryRangeKm = s.rangeKm?.takeIf { it >= 0 }?.toDouble(),
            odometerKm = s.odometerKm?.takeIf { it >= 0 }?.toDouble(),
            soh = soh,
            capacityKwh = capacityKwh,
        )
    }

    internal fun send(
        apiKey: String,
        token: String,
        tlm: String,
        updateScheduleState: Boolean = true,
        expectedGen: Int = -1,
    ): Pair<Outcome, String> =
        DataUsage.tag(DataUsage.Use.ABRP) { post(apiKey, token, tlm, updateScheduleState, expectedGen) }

    private fun readBounded(stream: InputStream, maxChars: Int = BODY_MAX_CHARS): String {
        val out = StringBuilder(minOf(maxChars, BODY_DRAIN_MAX_CHARS))
        val buf = CharArray(256)
        var drained = 0
        InputStreamReader(stream, Charsets.UTF_8).use { reader ->
            while (drained < BODY_DRAIN_MAX_CHARS) {
                val n = reader.read(buf)
                if (n < 0) break
                val room = maxChars - out.length
                if (room > 0) out.append(buf, 0, minOf(n, room))
                drained += n
            }
        }
        return out.toString()
    }

    private fun recordFailure(expectedGen: Int, updateScheduleState: Boolean, message: (Int) -> String) {
        if (!updateScheduleState) return
        synchronized(scheduleLock) {
            if (expectedGen == -1 || expectedGen == runGeneration) {
                failures++
                if (failures == 1 || failures % 60 == 0) Log.w(TAG, message(failures))
            }
        }
    }

    private fun post(
        apiKey: String,
        token: String,
        tlm: String,
        updateScheduleState: Boolean = true,
        expectedGen: Int = -1,
    ): Pair<Outcome, String> {
        if (expectedGen != -1) {
            synchronized(scheduleLock) {
                if (!running || expectedGen != runGeneration) return Outcome.REFUSED to "stopped"
            }
        }
        if (!isHeaderSafe(apiKey)) {
            recordFailure(expectedGen, updateScheduleState) { "invalid API key format" }
            return Outcome.REFUSED to "invalid API key"
        }
        try {
            val url = URL(
                AbrpTelemetry.API_URL +
                    "?token=" + URLEncoder.encode(token, "UTF-8") +
                    "&tlm=" + URLEncoder.encode(tlm, "UTF-8")
            )
            val connection = openConnection(url)
            connection.requestMethod = "POST"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Authorization", "APIKEY $apiKey")
            connection.setFixedLengthStreamingMode(0)
            connection.doOutput = true
            connection.outputStream.close()
            val code = connection.responseCode
            val body = when {
                code in 200..299 -> connection.inputStream?.let { readBounded(it, BODY_DRAIN_MAX_CHARS) }.orEmpty()
                code in 300..399 -> try { connection.inputStream?.let { readBounded(it, BODY_MAX_CHARS) }.orEmpty() } catch (_: IOException) { "" }
                else -> try { connection.errorStream?.let { readBounded(it, BODY_MAX_CHARS) }.orEmpty() } catch (_: IOException) { "" }
            }
            val apiError = if (code in 200..299) {
                try {
                    val j = JSONObject(body)
                    !j.optString("status").equals("ok", ignoreCase = true) || !j.isNull("error")
                } catch (_: Exception) {
                    true
                }
            } else {
                true
            }
            if (code in 200..299 && !apiError) {
                if (updateScheduleState) {
                    synchronized(scheduleLock) {
                        if (expectedGen == -1 || expectedGen == runGeneration) {
                            if (!reportedFirstSuccess || failures > 0) {
                                // Never log the token, API key, URL or GPS position.
                                Log.i(TAG, "telemetry accepted (${AbrpTelemetry.withoutPosition(tlm)})")
                            }
                            reportedFirstSuccess = true
                            failures = 0
                        }
                    }
                }
                return Outcome.ACCEPTED to ""
            } else {
                recordFailure(expectedGen, updateScheduleState) {
                    if (code == HTTP_TOO_MANY_REQUESTS) {
                        "rate limit of the API key reached (HTTP 429) - a personal telemetry key avoids it"
                    } else {
                        "ABRP refused the telemetry: HTTP $code"
                    }
                }
                return (if (code == HTTP_TOO_MANY_REQUESTS) Outcome.RATE_LIMITED else Outcome.REFUSED) to
                    "HTTP $code ${body.take(BODY_MAX_CHARS)}".trim()
            }
        } catch (e: IOException) {
            recordFailure(expectedGen, updateScheduleState) {
                "no internet for ABRP (${e.javaClass.simpleName}) - reading dropped"
            }
            return Outcome.NO_INTERNET to (e.message ?: e.javaClass.simpleName)
        } catch (e: IllegalArgumentException) {
            recordFailure(expectedGen, updateScheduleState) {
                "ABRP request rejected (${e.javaClass.simpleName})"
            }
            return Outcome.REFUSED to "invalid request"
        }
    }

    internal fun resetForTest() {
        stop()
        synchronized(scheduleLock) {
            lastSentAt = 0L
            lastPluggedProbeAt = 0L
            lastIntervalMs = AbrpSchedule.DRIVING_MS
            jitterMs = 0L
            failures = 0
            reportedFirstSuccess = false
        }
        openConnection = { it.openConnection() as HttpURLConnection }
        sampleReader = null
        clockMs = { System.currentTimeMillis() }
        elapsedMs = { SystemClock.elapsedRealtime() }
    }
}
