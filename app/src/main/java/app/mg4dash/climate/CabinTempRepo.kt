package app.mg4dash.climate

import android.content.Context
import app.mg4dash.BuildConfig
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Live cabin (interior) temperature repository for the Simple dash header.
 *
 * The MG4 head unit does not expose the vehicle's interior thermistor over VHAL or the SAIC HVAC SDK;
 * only the T-Box reports it to MG iSMART. CabinTempRepo reads real cabin temperature from whichever
 * source the driver configures — MG iSMART, a Home Assistant sensor entity, or a passive Bluetooth LE
 * thermometer — and NEVER falls back to outdoor temperature or weather forecast. When unconfigured,
 * offline, or stale, [shown] emits null so the UI displays "—".
 */
object CabinTempRepo {
    private const val TAG = "CabinTemp"

    private const val HA_POLL_MS = 60_000L
    private const val ISMART_CACHE_POLL_MS = 5 * 60_000L
    private const val RETRY_MS = 60_000L
    internal const val STALE_BLE_MS = 5 * 60_000L
    internal const val STALE_REMOTE_MS = 30 * 60_000L

    /** SAIC iSMART invalid / sleep sentinels that also leak into Home Assistant MQTT sensors. */
    private const val SAIC_SENTINEL_HIGH = 87f
    private const val SAIC_SENTINEL_LOW = -128f

    enum class Source(val id: Int) {
        NONE(0),
        ISMART(1),
        HA(2),
        BLE(3),
        OUTSIDE(4),
        WEATHER(5);

        companion object {
            fun of(id: Int): Source = values().firstOrNull { it.id == id } ?: NONE
        }
    }

    data class Reading(
        val tempC: Float,
        val updatedAt: Long,
        val source: Source,
    )

    data class HaEntity(
        val entityId: String,
        val friendlyName: String,
        val currentC: Float?,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _reading = MutableStateFlow<Reading?>(null)
    val reading: StateFlow<Reading?> = _reading

    /** Current valid cabin temperature, expiring to null once stale (checked every 60 s). Never falls back to outdoor temp. */
    val shown: StateFlow<Reading?> = combine(
        _reading,
        flow { while (true) { emit(Unit); delay(60_000L) } },
    ) { r, _ ->
        freshOrNull(r, System.currentTimeMillis())
    }.stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)

    private var appCtx: Context? = null
    private var pollJob: Job? = null

    internal fun freshOrNull(r: Reading?, nowMs: Long): Reading? {
        if (r == null || !r.tempC.isFinite()) return null
        val maxAge = if (r.source == Source.BLE) STALE_BLE_MS else STALE_REMOTE_MS
        val age = nowMs - r.updatedAt
        // Allow small positive clock skew (up to 2 min) between the head unit and SAIC / HA servers
        return if (age in -120_000L..maxAge) r else null
    }

    fun start(context: Context) {
        if (app.mg4dash.system.Maintenance.blocks(context, "CabinTempRepo")) return
        val app = context.applicationContext
        appCtx = app
        if (BuildConfig.MOCK) {
            if (Prefs(app).raw.getBoolean("mock_offline", false)) {
                _reading.value = null
                return
            }
            // Mock cabin temp (21 °C): clearly distinct from outsideTemp (14 °C) and climate setpoint (22 °C)
            _reading.value = Reading(21.0f, System.currentTimeMillis(), Source.BLE)
            return
        }
        reconfigure(app)
    }

    /** Applies the currently saved source settings, restarting polling or BLE scanning immediately. */
    fun reconfigure(context: Context) {
        val app = context.applicationContext
        appCtx = app
        pollJob?.cancel()
        pollJob = null
        BleCabinTemp.stop()
        if (BuildConfig.MOCK) return

        val prefs = Prefs(app)
        when (Source.of(prefs.cabinTempSource)) {
            Source.NONE, Source.OUTSIDE, Source.WEATHER -> {
                _reading.value = null
            }
            Source.BLE -> {
                if (_reading.value?.source != Source.BLE) _reading.value = null
                BleCabinTemp.start(app, prefs.cabinBleMac) { sample ->
                    _reading.value = Reading(sample.tempC, sample.seenAt, Source.BLE)
                }
            }
            Source.HA -> {
                if (_reading.value?.source != Source.HA) _reading.value = null
                pollJob = scope.launch {
                    while (true) {
                        val ok = fetchHaOnce(app)
                        delay(if (ok) HA_POLL_MS else RETRY_MS)
                    }
                }
            }
            Source.ISMART -> {
                if (_reading.value?.source != Source.ISMART) _reading.value = null
                pollJob = scope.launch {
                    while (true) {
                        val ok = fetchIsmartOnce(app, forceLive = false)
                        delay(if (ok) ISMART_CACHE_POLL_MS else RETRY_MS)
                    }
                }
            }
        }
    }

    /** Triggers an immediate refresh from the active source (live iSMART poll when using iSMART). */
    fun refreshNow(context: Context, onDone: ((Reading?) -> Unit)? = null) {
        val app = context.applicationContext
        appCtx = app
        if (BuildConfig.MOCK) {
            onDone?.invoke(_reading.value)
            return
        }
        val src = Source.of(Prefs(app).cabinTempSource)
        when (src) {
            Source.NONE, Source.OUTSIDE, Source.WEATHER -> onDone?.invoke(null)
            Source.BLE -> {
                BleCabinTemp.start(app, Prefs(app).cabinBleMac) { sample ->
                    _reading.value = Reading(sample.tempC, sample.seenAt, Source.BLE)
                }
                onDone?.invoke(freshOrNull(_reading.value, System.currentTimeMillis()))
            }
            Source.HA -> scope.launch {
                fetchHaOnce(app)
                onDone?.invoke(freshOrNull(_reading.value, System.currentTimeMillis()))
            }
            Source.ISMART -> scope.launch {
                fetchIsmartOnce(app, forceLive = true)
                onDone?.invoke(freshOrNull(_reading.value, System.currentTimeMillis()))
            }
        }
    }

    private fun fetchHaOnce(context: Context): Boolean {
        val prefs = Prefs(context)
        val entity = prefs.cabinHaEntity.trim()
        if (!prefs.haConfigured || entity.isEmpty()) return false
        return try {
            val raw = Shortcuts.request(prefs, "GET", "/api/states/" + URLEncoder.encode(entity, "UTF-8"), null)
            val tempC = parseHaTemp(raw) ?: return false
            _reading.value = Reading(tempC, System.currentTimeMillis(), Source.HA)
            true
        } catch (e: Exception) {
            Log.w(TAG, "HA $entity: ${e.message}")
            false
        }
    }

    private fun fetchIsmartOnce(context: Context, forceLive: Boolean): Boolean {
        val prefs = Prefs(context)
        val user = prefs.cabinIsmartUser.trim()
        val pass = prefs.cabinIsmartPass
        if (user.isEmpty() || pass.isEmpty()) return false
        val cfg = SaicIsmartClient.Config(
            region = SaicIsmartClient.Region.byId(prefs.cabinIsmartRegion),
            username = user,
            password = pass,
            vin = prefs.cabinIsmartVin.trim(),
        )
        val cached = prefs.cabinIsmartToken.takeIf { it.isNotBlank() }?.let {
            SaicIsmartClient.AuthToken(it, prefs.cabinIsmartTokenExp)
        }
        return try {
            var res = SaicIsmartClient.fetchCabinTemp(cfg, cached, forceLive)
            val now = System.currentTimeMillis()
            fun toEpochMs(raw: Long?): Long = when {
                raw == null || raw <= 0L -> now
                raw < 10_000_000_000L -> raw * 1000L
                else -> raw
            }
            var ts = toEpochMs(res.statusTimeSec)
            // If cached status is missing cabin temp or stale while the driver is in the car, request one live update
            if (!forceLive && (res.interiorTempC == null || now - ts > STALE_REMOTE_MS)) {
                res = SaicIsmartClient.fetchCabinTemp(cfg, res.token, forceLive = true)
                ts = toEpochMs(res.statusTimeSec)
            }
            if (res.token.accessToken != prefs.cabinIsmartToken) {
                prefs.cabinIsmartToken = res.token.accessToken
                prefs.cabinIsmartTokenExp = res.token.expiresAtMs
            }
            if (prefs.cabinIsmartVin.isBlank() && res.vin.isNotBlank()) {
                prefs.cabinIsmartVin = res.vin
            }
            val t = res.interiorTempC ?: return false
            _reading.value = Reading(t, ts, Source.ISMART)
            true
        } catch (e: Exception) {
            if (e is SaicIsmartClient.AuthException) {
                prefs.cabinIsmartToken = ""
                prefs.cabinIsmartTokenExp = 0L
            }
            Log.w(TAG, "iSMART fetch (live=$forceLive): ${e.message}")
            false
        }
    }

    /** Runs a live MG iSMART check using saved credentials, persisting token/VIN and updating [reading] on success. */
    fun testIsmart(context: Context): SaicIsmartClient.StatusResult {
        val app = context.applicationContext
        val prefs = Prefs(app)
        val user = prefs.cabinIsmartUser.trim()
        val pass = prefs.cabinIsmartPass
        require(user.isNotEmpty() && pass.isNotEmpty()) { "Missing account or password" }
        val cfg = SaicIsmartClient.Config(
            region = SaicIsmartClient.Region.byId(prefs.cabinIsmartRegion),
            username = user,
            password = pass,
            vin = prefs.cabinIsmartVin.trim(),
        )
        val cached = prefs.cabinIsmartToken.takeIf { it.isNotBlank() }?.let {
            SaicIsmartClient.AuthToken(it, prefs.cabinIsmartTokenExp)
        }
        return try {
            val res = SaicIsmartClient.fetchCabinTemp(cfg, cached, forceLive = true)
            prefs.cabinIsmartToken = res.token.accessToken
            prefs.cabinIsmartTokenExp = res.token.expiresAtMs
            if (prefs.cabinIsmartVin.isBlank() && res.vin.isNotBlank()) prefs.cabinIsmartVin = res.vin
            res.interiorTempC?.let { t ->
                val now = System.currentTimeMillis()
                val raw = res.statusTimeSec
                val ts = when {
                    raw == null || raw <= 0L -> now
                    raw < 10_000_000_000L -> raw * 1000L
                    else -> raw
                }
                _reading.value = Reading(t, ts, Source.ISMART)
            }
            res
        } catch (e: SaicIsmartClient.AuthException) {
            prefs.cabinIsmartToken = ""
            prefs.cabinIsmartTokenExp = 0L
            throw e
        }
    }

    internal fun setForTest(r: Reading?) {
        _reading.value = r
    }

    /** Lists Home Assistant temperature sensor entities for the Settings picker, cabin/interior sensors first. */
    fun fetchHaTempEntities(prefs: Prefs): List<HaEntity> {
        if (!prefs.haConfigured) return emptyList()
        val raw = Shortcuts.request(prefs, "GET", "/api/states", null)
        val arr = JSONArray(raw)
        val out = ArrayList<HaEntity>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("entity_id", "")
            if (!id.startsWith("sensor.")) continue
            val attrs = o.optJSONObject("attributes")
            val devClass = attrs?.optString("device_class", "") ?: ""
            val unit = attrs?.optString("unit_of_measurement", "") ?: ""
            val looksTemp = devClass.equals("temperature", ignoreCase = true) ||
                "°C" in unit || "°F" in unit || "temp" in id.lowercase(Locale.US)
            if (!looksTemp) continue
            val name = attrs?.optString("friendly_name", "")?.takeIf { it.isNotBlank() } ?: id
            out += HaEntity(id, name, parseHaStateObject(o))
        }
        return out.sortedWith(
            compareByDescending<HaEntity> { scoreHaEntity(it) }
                .thenBy { it.friendlyName.lowercase(Locale.US) }
        )
    }

    private fun scoreHaEntity(e: HaEntity): Int {
        val s = (e.entityId + " " + e.friendlyName).lowercase(Locale.US)
        var score = 0
        if ("interior" in s || "cabin" in s || "habitacle" in s || "inside" in s || "in_car" in s) score += 10
        if ("mg4" in s || "saic" in s || "car" in s || "vehicle" in s) score += 5
        if (e.currentC != null) score += 2
        return score
    }

    /** Parses a Home Assistant `/api/states/<entity>` JSON response into °C, filtering sentinels and bad states. */
    internal fun parseHaTemp(jsonText: String): Float? = try {
        parseHaStateObject(JSONObject(jsonText))
    } catch (_: Exception) {
        null
    }

    internal fun parseHaStateObject(o: JSONObject): Float? {
        val state = o.optString("state", "").trim()
        if (state.isEmpty() || state.equals("unavailable", true) || state.equals("unknown", true)) return null
        val raw = state.toFloatOrNull() ?: return null
        if (!raw.isFinite()) return null
        val unit = (o.optJSONObject("attributes")?.optString("unit_of_measurement", "") ?: "").uppercase(Locale.US)
        val tempC = if ('F' in unit && 'C' !in unit) {
            (raw - 32f) * 5f / 9f
        } else raw
        // Reject SAIC iSMART bogus sentinels (87 °C when asleep, -128 °C when missing) and implausible values
        if (kotlin.math.abs(tempC - SAIC_SENTINEL_HIGH) < 0.01f || kotlin.math.abs(tempC - SAIC_SENTINEL_LOW) < 0.01f) return null
        return tempC.takeIf { it in BleCabinTemp.MIN_VALID_C..BleCabinTemp.MAX_VALID_C }
    }
}
