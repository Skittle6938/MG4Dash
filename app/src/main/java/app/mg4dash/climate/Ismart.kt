package app.mg4dash.climate

import android.content.Context
import android.util.Base64
import app.mg4dash.R
import app.mg4dash.system.DataUsage
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.SecretBox
import app.mg4dash.system.WifiFirst
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The car as MG iSMART knows it: what its own box sends to MG for the phone app. It is where this car's inside
 * temperature can be read, its screen never gets it (idea from #251).
 *
 * Nothing official: these are the phone app's requests, as worked out by saic-python-client-ng (MIT, notice in
 * licenses/saic-python-client-ng-MIT.txt). MG can close this door any day; the temperature then has no value, that is all.
 *
 * Kept of the account: its name, the SHA-1 that MG asks for in place of the password, and the session. In one text
 * encrypted by [SecretBox], left out of the saved settings, and nothing of it ever written to the log.
 */
object Ismart {
    private const val TAG = "Ismart"

    /** An account belongs to one region, and each region has its server. */
    enum class Region(val id: String, private vararg val countries: String) {
        EU("eu"), AU("au", "AU", "NZ"), TR("tr", "TR"), BR("br", "BR");

        val server get() = "https://gateway-mg-$id.soimt.com/api.app/v1/"
        fun label(c: Context) = if (countries.isEmpty()) c.getString(R.string.cabin_europe) else countries.joinToString(", ") { Locale("", it).displayCountry }

        companion object { fun of(id: String) = values().firstOrNull { it.id == id } ?: EU }
    }

    /** [password]: its SHA-1. [signedAt]: the last sign-in, [refused]: how many MG has refused in a row since one worked. */
    data class Account(
        val region: Region = Region.EU, val user: String = "", val password: String = "",
        val token: String = "", val tokenEnd: Long = 0, val signedAt: Long = 0, val refused: Int = 0,
        val vin: String = "", val car: String = "",
    ) {
        val ready get() = user.isNotEmpty() && password.isNotEmpty()
        fun sameAs(o: Account) = region == o.region && user == o.user && password == o.password
        /** Nothing of it in a log line, even by mistake. */
        override fun toString() = "Account(${region.id})"
    }

    data class Car(val vin: String, val name: String)

    /** MG has ended the session: the same account was opened elsewhere, the phone app most of the time. */
    private class Closed : CabinTemp.Failed(CabinTemp.Trouble.TAKEN)

    private const val MIN = 60_000L
    /**
     * An account has one session at a time: signing in here closes the phone app's, and the other way round. By itself
     * MG4Dash signs in again only after 15 min, not to take it back all the time; after a refusal 1 h later, then once
     * a day: a wrong password tried again and again would lock the account. Asked by hand, at once.
     */
    private val SIGN_IN_AGAIN_MS = longArrayOf(15 * MIN, 60 * MIN, 24 * 60 * MIN)
    /** A session about to end is not used any more. */
    private const val SESSION_MARGIN_MS = MIN
    private const val DAY_S = 86_400L
    /** MG's copy of the car's state is good enough when it is this recent; if older, the car is asked. */
    private const val FRESH_MS = 5 * MIN
    /** The car answers through MG some seconds after it is asked. */
    private const val ASK_CAR_TIMES = 7
    /** Shorter in the tests. */
    internal var askCarEveryMs = 3_000L

    // ---- The account

    /** The account kept, an empty one when there is none (or when it cannot be read any more). */
    @Synchronized fun account(c: Context): Account {
        val text = Prefs(c).cabinIsmart?.let(SecretBox::open) ?: return Account()
        return try {
            val o = JSONObject(text)
            Account(Region.of(o.optString("region")), o.optString("user"), o.optString("password"), o.optString("token"), o.optLong("tokenEnd"),
                o.optLong("signedAt"), o.optInt("refused"), o.optString("vin"), o.optString("car"))
        } catch (_: JSONException) { Account() }
    }

    /** False when this car cannot encrypt: nothing is kept then. */
    @Synchronized private fun keep(c: Context, a: Account): Boolean {
        val o = JSONObject().put("region", a.region.id).put("user", a.user).put("password", a.password).put("token", a.token).put("tokenEnd", a.tokenEnd)
            .put("signedAt", a.signedAt).put("refused", a.refused).put("vin", a.vin).put("car", a.car)
        Prefs(c).cabinIsmart = SecretBox.close(o.toString()) ?: return false
        return true
    }

    /** Typed in the settings. A new account in every way: the former one's session, refusals and car are forgotten. */
    @Synchronized fun edit(c: Context, region: Region? = null, user: String? = null, password: String? = null): Boolean {
        val a = account(c)
        return keep(c, Account(region ?: a.region, user?.trim() ?: a.user, password?.let { hash("SHA-1", it) } ?: a.password))
    }

    @Synchronized fun choose(c: Context, car: Car) = keep(c, account(c).copy(vin = car.vin, car = car.name))

    @Synchronized fun forget(c: Context) { Prefs(c).cabinIsmart = null }

    /** Something learnt about [of], unless the owner has typed another account meanwhile. */
    @Synchronized private fun note(c: Context, of: Account, what: (Account) -> Account): Account {
        val now = account(c)
        return if (now.sameAs(of)) what(now).also { keep(c, it) } else what(of)
    }

    /** An e-mail address, or a phone number with its country's code: MG asks for the two apart. */
    fun valid(user: String) = '@' in user || phone(user) != null

    /** Country codes of two digits. Those starting with 1 or 7 have one, all the others three. */
    private val TWO_DIGITS = ("20 27 30 31 32 33 34 36 39 40 41 43 44 45 46 47 48 49 51 52 53 54 55 56 57 58 60 61 62 63 64 65 66 " +
        "81 82 84 86 90 91 92 93 94 95 98").split(' ')

    /** "+44 7700 900000" in two, the country's code and the number; null when it does not start with a code. */
    internal fun phone(typed: String): Pair<String, String>? {
        val t = typed.trim().replace("(0)", "")
        if (!t.startsWith("+")) return null
        val digits = t.filter(Char::isDigit)
        val first = t.drop(1).takeWhile(Char::isDigit)
        val size = when {
            first.length in 1..3 -> first.length    // the code typed apart
            digits.startsWith("1") || digits.startsWith("7") -> 1
            digits.take(2) in TWO_DIGITS -> 2
            else -> 3
        }
        return if (digits.length < size + 4) null else digits.take(size) to digits.drop(size)
    }

    // ---- What is asked

    /**
     * The inside temperature: MG's copy of the car's last state when it is recent, otherwise the car's own answer (it is
     * awake, this screen is on); failing that, the copy as long as it can still be shown.
     */
    internal suspend fun read(c: Context, byHand: Boolean): CabinTemp.Reading = withContext(Dispatchers.IO) {
        signedIn(c, byHand) { a ->
            val vin = a.vin.ifEmpty {
                val car = listed(a).firstOrNull() ?: throw CabinTemp.Failed(CabinTemp.Trouble.NO_VALUE)
                note(c, a) { it.copy(vin = car.vin, car = car.name) }.vin
            }
            val about = "?vin=${hash("SHA-256", vin)}&vehStatusReqType=2"
            val copy = reading(ask(a, "vehicle/status/cache$about").data)
            if (copy != null && copy.ageMs < FRESH_MS) return@signedIn copy
            var why: IOException = CabinTemp.Failed(CabinTemp.Trouble.NO_VALUE)
            val now = try { reading(askCar(a, "vehicle/status$about")) } catch (e: Closed) { throw e } catch (e: IOException) { why = e; null }
            now ?: copy?.takeIf { it.usable } ?: throw why
        }
    }

    /** The cars of the account, the one it is set to first. */
    suspend fun cars(c: Context): List<Car> = withContext(Dispatchers.IO) { signedIn(c, byHand = true) { listed(it) } }

    private fun listed(a: Account): List<Car> {
        val list = ask(a, "vehicle/list").data?.optJSONArray("vinList") ?: return emptyList()
        return (0 until list.length()).mapNotNull { list.optJSONObject(it) }.sortedByDescending { it.optBoolean("isCurrentVehicle") }
            .map { o -> Car(o.text("vin"), o.text("name").ifEmpty { o.text("modelName") }) }.filter { it.vin.isNotEmpty() }
    }

    internal fun reading(data: JSONObject?, now: Long = System.currentTimeMillis()): CabinTemp.Reading? {
        val state = (data ?: return null).optJSONObject("basicVehicleStatus") ?: return null
        val t = CabinTemp.plausible(state.optDouble("interiorTemperature").toFloat()) ?: return null
        // In seconds; some answers have it in milliseconds
        val at = data.optLong("statusTime").let { if (it < 10_000_000_000L) it * 1000 else it }
        return CabinTemp.Reading(t, CabinTemp.measured(if (at > 0) at else now, now), CabinTemp.Source.ISMART)
    }

    /** Asks the car itself: MG gives a number to the question, asked again with it until the car has answered. */
    private suspend fun askCar(a: Account, path: String): JSONObject {
        var event = "0"
        repeat(ASK_CAR_TIMES) { n ->
            if (n > 0) delay(askCarEveryMs)
            val r = ask(a, path, event)
            r.data?.let { if (r.code == 0) return it }
            event = r.event.ifEmpty { event }
            if (r.code in listOf(2, 3, 7) || event == "0") { Log.i(TAG, "the car was not asked (code ${r.code})"); throw IOException() }
        }
        Log.i(TAG, "the car did not answer")
        throw IOException()
    }

    // ---- The session

    private val signing = Mutex()

    /** [ask] with an open session; opened again once when MG has closed it. */
    private suspend fun <T> signedIn(c: Context, byHand: Boolean, ask: suspend (Account) -> T): T {
        val a = account(c)
        if (!a.ready) throw CabinTemp.Failed(CabinTemp.Trouble.NOT_SET)
        if (a.open) try { return ask(a) } catch (_: Closed) { note(c, a) { if (it.token == a.token) it.copy(token = "") else it } }
        // One at a time: the second sign-in would close the session of the first
        return ask(signing.withLock { account(c).takeIf { it.sameAs(a) && it.open } ?: signIn(c, a, byHand) })
    }

    private val Account.open get() = token.isNotEmpty() && tokenEnd - System.currentTimeMillis() > SESSION_MARGIN_MS

    private fun signIn(c: Context, asked: Account, byHand: Boolean): Account {
        val a = account(c).takeIf { it.sameAs(asked) } ?: asked
        val now = System.currentTimeMillis()
        if (!byHand && now - a.signedAt in 0 until SIGN_IN_AGAIN_MS[a.refused.coerceIn(0, 2)]) throw CabinTemp.Failed(when (a.refused) {
            0 -> CabinTemp.Trouble.TAKEN
            1 -> CabinTemp.Trouble.OFFLINE
            else -> CabinTemp.Trouble.REFUSED
        })
        val phone = if ('@' in a.user) null else phone(a.user)
        val form = linkedMapOf("grant_type" to "password", "username" to (phone?.second ?: a.user), "password" to a.password, "scope" to "all",
            "deviceId" to "simulator*********************************************${now / 1000}###com.saicmotor.europecar", "deviceType" to "0", "language" to "EN",
            "loginType" to if (phone == null) "2" else "1")
        if (phone != null) form["countryCode"] = phone.first
        val r = call(a.region, "oauth/token", form = form.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" })
        val data = r.data
        val token = data?.text("access_token").orEmpty()
        if (data != null && token.isNotEmpty()) {
            val end = now + data.optLong("expires_in", DAY_S) * 1000
            return note(c, a) { it.copy(token = token, tokenEnd = end, signedAt = now, refused = 0) }
        }
        // Not MG's own answer (a server in between, a page in place of an answer): nothing was refused
        if (r.json == null && !r.closed) throw IOException("HTTP ${r.http}")
        // A failure on MG's side counts less than a refusal, but two in a row are taken for one
        val refused = if (r.http < 500) 2 else a.refused + 1
        Log.i(TAG, "sign-in refused (HTTP ${r.http}, code ${r.code}), $refused")
        note(c, a) { it.copy(token = "", signedAt = now, refused = refused) }
        throw CabinTemp.Failed(if (refused < 2 && !byHand) CabinTemp.Trouble.OFFLINE else CabinTemp.Trouble.REFUSED)
    }

    // ---- The requests

    /** [json]: null when the answer could not be read. */
    private class Answer(val http: Int, val json: JSONObject?, val event: String) {
        val code = json?.optInt("code", -1) ?: -1
        val data get() = json?.optJSONObject("data")
        val closed get() = listOf(401, 403).any { it == http || it == code }
    }

    /** What leaves and what comes back, as they travel. Replaced by the tests. */
    internal class Sent(val url: String, val headers: Map<String, String>, val body: String)
    internal class Got(val http: Int, val body: String, val headers: Map<String, String> = emptyMap())
    internal var exchange: (Sent) -> Got = ::overTheNet

    private const val TENANT = "459771"
    private const val JSON = "application/json"
    private const val FORM = "application/x-www-form-urlencoded"
    /** The phone app's own name at MG's, the same for everyone: no secret in it. */
    private const val APP_NAME = "sword:sword_secret"
    private const val SEALED_AT = "APP-SEND-DATE"
    private const val SEALED_TYPE = "ORIGINAL-CONTENT-TYPE"
    private const val EVENT = "event-id"

    private fun ask(a: Account, path: String, event: String = ""): Answer {
        val r = call(a.region, path, a.token, event)
        if (r.closed) throw Closed()
        if (r.json == null) throw IOException("HTTP ${r.http}")
        return r
    }

    private fun call(region: Region, path: String, token: String = "", event: String = "", form: String = ""): Answer {
        val at = System.currentTimeMillis().toString()
        val type = if (form.isEmpty()) JSON else FORM
        val sealed = seal(form, "/$path", token, type, at)
        val headers = linkedMapOf("User-Agent" to "Europe/2.1.0 (iPad; iOS 18.5; Scale/2.00)", "Accept" to JSON, "Content-Type" to "$type;charset=utf-8",
            SEALED_TYPE to type, SEALED_AT to at, "APP-CONTENT-ENCRYPTED" to "1", "APP-VERIFICATION-STRING" to sealed.signature,
            "REGION" to region.id, "tenant-id" to TENANT, "User-Type" to "app", "APP-LANGUAGE-TYPE" to "en")
        if (token.isNotEmpty()) headers["blade-auth"] = token else headers["Authorization"] = "Basic " + Base64.encodeToString(APP_NAME.toByteArray(), Base64.NO_WRAP)
        if (event.isNotEmpty()) headers[EVENT] = event
        val got = exchange(Sent(region.server + path, headers, sealed.body))
        val text = unseal(got.body, got.headers[SEALED_TYPE].orEmpty(), got.headers[SEALED_AT].orEmpty())
        return Answer(got.http, try { JSONObject(text) } catch (_: JSONException) { null }, got.headers[EVENT].orEmpty())
    }

    private fun overTheNet(r: Sent): Got = DataUsage.tag(DataUsage.Use.OTHER) {
        val c = WifiFirst.open(URL(r.url))
        try {
            c.connectTimeout = 8_000; c.readTimeout = 10_000; c.useCaches = false
            r.headers.forEach { (name, value) -> c.setRequestProperty(name, value) }
            if (r.body.isNotEmpty()) { c.requestMethod = "POST"; c.doOutput = true; c.outputStream.use { it.write(r.body.toByteArray()) } }
            val http = c.responseCode
            val body = (if (http in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            Got(http, body, listOf(SEALED_TYPE, SEALED_AT, EVENT).associateWith { c.getHeaderField(it).orEmpty() })
        } catch (e: IOException) {
            WifiFirst.recheck()
            throw e
        } finally { c.disconnect() }
    }

    // ---- The phone app's wrapping, on top of HTTPS: its keys come from the request itself, MG imposes all of it

    internal class Sealed(val body: String, val signature: String)

    /** [body] encrypted, and the signature of the whole request; [at]: when it leaves, in milliseconds. */
    internal fun seal(body: String, path: String, token: String, type: String, at: String, tenant: String = TENANT): Sealed {
        val who = path + tenant + token + "app"
        val key = hash("MD5", hash("MD5", who) + at + "1" + type)
        val sealed = if (body.isEmpty()) "" else hex(aes(Cipher.ENCRYPT_MODE, key, hash("MD5", at)).doFinal(body.toByteArray()))
        val sign = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(hash("MD5", key + at).toByteArray(), "HmacSHA256")) }
        return Sealed(sealed, hex(sign.doFinal((who + at + "1" + type + sealed).toByteArray())))
    }

    /** An answer in clear; as it came when it was not wrapped. */
    internal fun unseal(body: String, type: String, at: String): String = if (type.isEmpty() || at.isEmpty()) body else try {
        String(aes(Cipher.DECRYPT_MODE, hash("MD5", at + "1" + type), hash("MD5", at)).doFinal(bytes(body.trim())))
    } catch (_: Exception) { body }

    private fun aes(mode: Int, key: String, iv: String): Cipher {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")  // mobsf-ignore: cbc_kotlin_padding_oracle (imposed by MG's server, inside HTTPS)
        cipher.init(mode, SecretKeySpec(bytes(key), "AES"), IvParameterSpec(bytes(iv)))
        return cipher
    }

    private fun hash(kind: String, text: String) = hex(MessageDigest.getInstance(kind).digest(text.toByteArray()))
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun bytes(hex: String) = hex.chunked(2) { it.toString().toInt(16).toByte() }.toByteArray()

    /** Nothing for a null: Android would give the word "null". */
    private fun JSONObject.text(name: String) = if (isNull(name)) "" else optString(name)
}
