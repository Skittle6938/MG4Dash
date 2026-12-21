package app.mg4dash.climate

import android.util.Base64
import app.mg4dash.system.DataUsage
import app.mg4dash.system.Log
import app.mg4dash.system.WifiFirst
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-Kotlin SAIC MG iSMART v1/v2.1 Gateway client (protocol from saic-python-client-ng) for reading
 * the vehicle's built-in interior cabin temperature sensor (`basicVehicleStatus.interiorTemperature`),
 * which SAIC's T-Box uploads to iSMART but does not expose to the head unit's local VHAL or HVAC SDK.
 *
 * Uses `/vehicle/status/cache` first (no car wake, zero 12 V impact) and only calls live `/vehicle/status`
 * with `event-id` polling when explicitly requested (user tap / test).
 */
object SaicIsmartClient {
    private const val TAG = "CabinIsmart"
    private const val TENANT_ID = "459771"
    private const val DEVICE_APP_ID = "com.saicmotor.europecar"
    private const val USER_AGENT = "Europe/2.1.0 (iPad; iOS 18.5; Scale/2.00)"
    private const val CONNECT_MS = 8_000
    private const val READ_MS = 10_000
    private const val EVENT_POLL_RETRIES = 6
    private const val EVENT_POLL_DELAY_MS = 3_000L

    /** SAIC sentinel values returned when the interior thermistor is asleep or invalid. */
    private const val SENTINEL_INVALID_HIGH = 87
    private const val SENTINEL_NO_DATA = -128

    enum class Region(val id: String, val baseUri: String, val label: String) {
        EU("eu", "https://gateway-mg-eu.soimt.com/api.app/v1/", "EU / UK"),
        AU("au", "https://gateway-mg-au.soimt.com/api.app/v1/", "Australia / NZ"),
        TR("tr", "https://gateway-mg-tr.soimt.com/api.app/v1/", "TR"),
        BR("br", "https://gateway-mg-br.soimt.com/api.app/v1/", "LATAM / BR");

        companion object {
            fun byId(id: String?): Region = values().firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: EU
        }
    }

    data class Config(
        val region: Region,
        val username: String,
        val password: String,
        val vin: String = "",
        val countryCode: String = "",
    )

    data class AuthToken(val accessToken: String, val expiresAtMs: Long)

    data class StatusResult(
        val interiorTempC: Float?,
        val statusTimeSec: Long?,
        val vin: String,
        val token: AuthToken,
    )

    class AuthException(msg: String) : Exception(msg)
    class ApiException(msg: String, val code: Int = -1) : Exception(msg)

    /** Validates SAIC `interiorTemperature`, filtering known sleep/invalid sentinels (87, -128) and implausible readings. */
    fun parseInteriorTemp(raw: Int?): Float? {
        if (raw == null || raw == SENTINEL_INVALID_HIGH || raw == SENTINEL_NO_DATA) return null
        return raw.toFloat().takeIf { it in BleCabinTemp.MIN_VALID_C..BleCabinTemp.MAX_VALID_C }
    }

    /** Logs in to SAIC iSMART and returns an access token + expiry timestamp (epoch ms). */
    fun login(cfg: Config): AuthToken {
        val nowSec = System.currentTimeMillis() / 1000L
        val deviceId = "simulator*********************************************" + nowSec + "###" + DEVICE_APP_ID
        val user = cfg.username.trim()
        val isEmail = "@" in user
        val form = linkedMapOf(
            "grant_type" to "password",
            "username" to user,
            "password" to SaicCrypto.sha1Hex(cfg.password),
            "scope" to "all",
            "deviceId" to deviceId,
            "deviceType" to "0",
            "language" to "EN",
        )
        if (isEmail) {
            form["loginType"] = "2"
        } else {
            val (cc, phone) = splitPhone(user, cfg.countryCode)
            form["username"] = phone
            form["loginType"] = "1"
            form["countryCode"] = cc
        }
        val body = form.entries.joinToString("&") { (k, v) ->
            URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
        }
        val basicClient = String(charArrayOf('s', 'w', 'o', 'r', 'd', ':', 's', 'w', 'o', 'r', 'd', '_', 's', 'e', 'c', 'r', 'e', 't'))
        val authHeader = "Basic " + Base64.encodeToString(basicClient.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val resp = execute(
            cfg = cfg,
            method = "POST",
            pathWithQuery = "oauth/token",
            contentType = "application/x-www-form-urlencoded",
            body = body,
            token = "",
            extraHeaders = mapOf("Authorization" to authHeader),
        )
        val data = resp.json.optJSONObject("data") ?: throw AuthException("Missing login data")
        val access = data.optString("access_token", "")
        val expiresIn = data.optLong("expires_in", 0L)
        if (access.isBlank() || expiresIn <= 0L) throw AuthException("Empty access token")
        return AuthToken(access, System.currentTimeMillis() + expiresIn * 1000L)
    }

    /** Fetches the first active VIN associated with the account. */
    fun fetchFirstVin(cfg: Config, token: String): String {
        val resp = execute(cfg, "GET", "vehicle/list", "application/json", "", token)
        val list = resp.json.optJSONObject("data")?.optJSONArray("vinList")
            ?: throw ApiException("No vehicles on account")
        var fallback = ""
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val v = item.optString("vin", "").trim()
            if (v.isBlank()) continue
            if (fallback.isEmpty()) fallback = v
            if (item.optBoolean("isCurrentVehicle", false)) return v
        }
        if (fallback.isEmpty()) throw ApiException("No VIN found on account")
        return fallback
    }

    /**
     * Fetches the cabin temperature using [cachedToken] (re-logging in if missing/expired/401).
     * When [forceLive] is false, queries `/vehicle/status/cache` (never wakes the car);
     * when [forceLive] is true, runs live `/vehicle/status` with `event-id` polling.
     */
    fun fetchCabinTemp(cfg: Config, cachedToken: AuthToken?, forceLive: Boolean): StatusResult {
        var auth = cachedToken?.takeIf { it.accessToken.isNotBlank() && it.expiresAtMs > System.currentTimeMillis() + 60_000L }
            ?: login(cfg)
        return try {
            readStatusWithAuth(cfg, auth, forceLive)
        } catch (_: AuthException) {
            auth = login(cfg)
            readStatusWithAuth(cfg, auth, forceLive)
        }
    }

    private fun readStatusWithAuth(cfg: Config, auth: AuthToken, forceLive: Boolean): StatusResult {
        val vin = cfg.vin.trim().uppercase(Locale.US).ifEmpty { fetchFirstVin(cfg, auth.accessToken) }
        val vinHash = SaicCrypto.sha256Hex(vin)
        val json = if (!forceLive) {
            execute(cfg, "GET", "vehicle/status/cache?vin=$vinHash&vehStatusReqType=2", "application/json", "", auth.accessToken).json
        } else {
            fetchLiveStatus(cfg, auth.accessToken, vinHash)
        }
        val data = json.optJSONObject("data")
        val basic = data?.optJSONObject("basicVehicleStatus")
        val rawTemp = if (basic != null && basic.has("interiorTemperature") && !basic.isNull("interiorTemperature"))
            basic.optInt("interiorTemperature", SENTINEL_NO_DATA) else null
        val statusTime = data?.optLong("statusTime", 0L)?.takeIf { it > 0L }
        return StatusResult(
            interiorTempC = parseInteriorTemp(rawTemp),
            statusTimeSec = statusTime,
            vin = vin,
            token = auth,
        )
    }

    private fun fetchLiveStatus(cfg: Config, token: String, vinHash: String): JSONObject {
        var eventId = "0"
        val path = "vehicle/status?vin=$vinHash&vehStatusReqType=2"
        for (attempt in 0..EVENT_POLL_RETRIES) {
            val resp = execute(cfg, "GET", path, "application/json", "", token, mapOf("event-id" to eventId))
            val code = resp.json.optInt("code", -1)
            if (code == 401 || code == 403) throw AuthException("Session expired")
            if (code in intArrayOf(2, 3, 7)) throw ApiException(resp.json.optString("message", "Status error"), code)
            if (code == 0 && resp.json.has("data") && !resp.json.isNull("data")) return resp.json
            val nextEvent = resp.eventId?.takeIf { it.isNotBlank() && it != "0" }
            if (nextEvent != null) eventId = nextEvent
            else if (eventId == "0") {
                throw ApiException(resp.json.optString("message", "Status error"), code)
            }
            if (attempt < EVENT_POLL_RETRIES) Thread.sleep(EVENT_POLL_DELAY_MS)
        }
        throw ApiException("Timed out waiting for car telemetry")
    }

    private data class RawResp(val json: JSONObject, val eventId: String?)

    private fun execute(
        cfg: Config,
        method: String,
        pathWithQuery: String,
        contentType: String,
        body: String,
        token: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): RawResp = DataUsage.tag(DataUsage.Use.OTHER) {
        val base = cfg.region.baseUri
        val fullUrl = base + pathWithQuery.trimStart('/')
        val requestPath = "/" + pathWithQuery.trimStart('/')
        val ts = System.currentTimeMillis().toString()
        val encrypted = SaicCrypto.prepareRequest(
            requestPath = requestPath,
            timestampMs = ts,
            region = cfg.region.id,
            tenantId = TENANT_ID,
            contentType = contentType,
            body = body,
            userToken = token,
        )
        val url = URL(fullUrl)
        val c = WifiFirst.open(url)
        try {
            c.requestMethod = method
            c.connectTimeout = CONNECT_MS
            c.readTimeout = READ_MS
            c.useCaches = false
            c.setRequestProperty("User-Agent", USER_AGENT)
            encrypted.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            extraHeaders.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (method == "POST" || encrypted.body.isNotEmpty()) {
                c.doOutput = true
                val bytes = encrypted.body.toByteArray(Charsets.UTF_8)
                c.setRequestProperty("Content-Length", bytes.size.toString())
                c.outputStream.use { it.write(bytes) }
            }
            val httpCode = c.responseCode
            val stream = if (httpCode in 200..299) c.inputStream else (c.errorStream ?: c.inputStream)
            val rawBytes = readStream(stream, c.contentEncoding)
            val rawText = String(rawBytes, Charsets.UTF_8).trim()
            if (httpCode == 401 || httpCode == 403) throw AuthException("HTTP $httpCode")
            val decoded = if (httpCode in 200..299 && rawText.isNotEmpty()) {
                val appDate = c.getHeaderField("APP-SEND-DATE")
                val origType = c.getHeaderField("ORIGINAL-CONTENT-TYPE")
                if (!appDate.isNullOrBlank() && !origType.isNullOrBlank()) {
                    SaicCrypto.decryptResponse(rawText, appDate, origType) ?: rawText
                } else rawText
            } else rawText
            val json = try { JSONObject(decoded) } catch (e: Exception) {
                throw ApiException("HTTP $httpCode: non-JSON response", httpCode)
            }
            val code = json.optInt("code", -1)
            if (code == 401 || code == 403) throw AuthException(json.optString("message", "Unauthorized"))
            val eventId = c.getHeaderField("event-id")
            if (code != 0 && eventId.isNullOrBlank() && extraHeaders["event-id"].isNullOrBlank()) {
                throw ApiException(json.optString("message", "SAIC error $code"), code)
            }
            RawResp(json, eventId)
        } catch (e: java.io.IOException) {
            WifiFirst.recheck()
            throw e
        } finally {
            c.disconnect()
        }
    }

    private fun readStream(stream: java.io.InputStream?, encoding: String?): ByteArray {
        if (stream == null) return ByteArray(0)
        val src = if (encoding.equals("gzip", ignoreCase = true)) GZIPInputStream(stream) else stream
        return src.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }

    internal fun splitPhone(raw: String, explicitCc: String): Pair<String, String> {
        val trimmed = raw.trim()
        if (explicitCc.isNotBlank()) {
            return explicitCc.trim().trimStart('+') to trimmed.replace(" ", "").replace("-", "").trimStart('+')
        }
        // Allow explicit space/hyphen separation after "+CC" (e.g. "+353 871234567" or "+44 7700900000")
        if (trimmed.startsWith("+")) {
            val sep = trimmed.indexOfFirst { it == ' ' || it == '-' }
            if (sep in 2..4) {
                val cc = trimmed.substring(1, sep)
                val rest = trimmed.substring(sep + 1).replace(" ", "").replace("-", "")
                if (cc.all(Char::isDigit) && rest.isNotEmpty()) return cc to rest
            }
        }
        val cleaned = trimmed.replace(" ", "").replace("-", "")
        if (cleaned.startsWith("+") && cleaned.length > 4) {
            val digits = cleaned.substring(1)
            val ccLen = when {
                digits.startsWith("1") || digits.startsWith("7") -> 1
                digits.length > 5 && digits.take(2) in setOf("35", "37", "38", "42", "50", "59", "85", "88", "96", "97", "99") -> 3
                else -> 2
            }
            return digits.substring(0, ccLen) to digits.substring(ccLen)
        }
        return "" to cleaned
    }

    /** Cryptographic envelope matching SAIC's iSMART mobile app gateway (`saic-python-client-ng/net/crypto.py`). */
    internal object SaicCrypto {
        data class Prepared(val body: String, val headers: Map<String, String>)

        fun md5Hex(s: String): String = digestHex("MD5", s)
        fun sha1Hex(s: String): String = digestHex("SHA-1", s)
        fun sha256Hex(s: String): String = digestHex("SHA-256", s)

        private fun digestHex(alg: String, s: String): String {
            val md = MessageDigest.getInstance(alg)
            return toHex(md.digest(s.toByteArray(Charsets.UTF_8)))
        }

        fun hmacSha256Hex(key: String, msg: String): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            return toHex(mac.doFinal(msg.toByteArray(Charsets.UTF_8)))
        }

        fun aesCbcEncryptHex(plain: String, keyHex: String, ivHex: String): String {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(fromHex(keyHex), "AES"), IvParameterSpec(fromHex(ivHex)))
            return toHex(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
        }

        fun aesCbcDecryptHex(cipherHex: String, keyHex: String, ivHex: String): String {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(fromHex(keyHex), "AES"), IvParameterSpec(fromHex(ivHex)))
            return String(cipher.doFinal(fromHex(cipherHex)), Charsets.UTF_8)
        }

        fun normalizeContentType(ct: String?): String = when {
            ct == null -> "application/json"
            "multipart" in ct -> "multipart/form-data"
            "x-www-form-urlencoded" in ct -> "application/x-www-form-urlencoded"
            else -> "application/json"
        }

        fun verificationString(
            requestPath: String,
            timestampMs: String,
            tenantId: String,
            contentType: String,
            requestContent: String,
            userToken: String,
        ): String {
            val keyPart1 = md5Hex(requestPath + tenantId + userToken + "app")
            val encryptKey = md5Hex(keyPart1 + timestampMs + "1" + contentType)
            val encryptIv = md5Hex(timestampMs)
            val encReq = if (requestContent.isNotEmpty()) aesCbcEncryptHex(requestContent, encryptKey, encryptIv) else ""
            val value = requestPath + tenantId + userToken + "app" + timestampMs + "1" + contentType + encReq
            val hmacKey = md5Hex(encryptKey + timestampMs)
            return if (hmacKey.isNotEmpty()) hmacSha256Hex(hmacKey, value) else ""
        }

        fun prepareRequest(
            requestPath: String,
            timestampMs: String,
            region: String,
            tenantId: String,
            contentType: String,
            body: String,
            userToken: String,
        ): Prepared {
            val trimmed = body.trim()
            val modCt = if (trimmed.isNotEmpty()) normalizeContentType(contentType) else (contentType.ifBlank { "application/json" })
            val outBody = if (trimmed.isNotEmpty()) {
                val keyHex = md5Hex(md5Hex(requestPath + tenantId + userToken + "app") + timestampMs + "1" + modCt)
                val ivHex = md5Hex(timestampMs)
                aesCbcEncryptHex(trimmed, keyHex, ivHex)
            } else ""
            val headers = linkedMapOf(
                "Content-Type" to "$modCt;charset=utf-8",
                "Accept" to "application/json",
                "Accept-Encoding" to "gzip",
                "REGION" to region,
                "APP-SEND-DATE" to timestampMs,
                "APP-CONTENT-ENCRYPTED" to "1",
                "tenant-id" to tenantId,
                "User-Type" to "app",
                "APP-LANGUAGE-TYPE" to "en",
                "APP-VERIFICATION-STRING" to verificationString(requestPath, timestampMs, tenantId, modCt, trimmed, userToken),
                "ORIGINAL-CONTENT-TYPE" to modCt,
            )
            if (userToken.isNotBlank()) headers["blade-auth"] = userToken
            return Prepared(outBody, headers)
        }

        fun decryptResponse(cipherHex: String, appSendDate: String, originalContentType: String): String? {
            val clean = cipherHex.trim()
            if (clean.isEmpty()) return null
            return try {
                val keyHex = md5Hex(appSendDate + "1" + originalContentType)
                val ivHex = md5Hex(appSendDate)
                aesCbcDecryptHex(clean, keyHex, ivHex)
            } catch (e: Exception) {
                Log.w(TAG, "decrypt response failed: ${e.message}")
                null
            }
        }

        private fun toHex(bytes: ByteArray): String {
            val chars = CharArray(bytes.size * 2)
            val hex = "0123456789abcdef"
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                chars[i * 2] = hex[v ushr 4]
                chars[i * 2 + 1] = hex[v and 0x0F]
            }
            return String(chars)
        }

        private fun fromHex(hex: String): ByteArray {
            val len = hex.length
            require(len % 2 == 0) { "Odd hex length: $len" }
            val out = ByteArray(len / 2)
            var i = 0
            while (i < len) {
                val hi = Character.digit(hex[i], 16)
                val lo = Character.digit(hex[i + 1], 16)
                require(hi >= 0 && lo >= 0) { "Invalid hex character at $i" }
                out[i / 2] = ((hi shl 4) + lo).toByte()
                i += 2
            }
            return out
        }
    }
}
