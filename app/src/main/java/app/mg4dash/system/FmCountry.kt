package app.mg4dash.system

import android.content.Context
import android.location.Location
import android.provider.Settings
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * The FM reception country for Radio Dash's station logos (#210): Settings.Global [KEY], ISO 3166-1 alpha-2.
 * Chosen by hand, or found from the position: the country code of the OpenStreetMap reverse geocoding the weather
 * already asks for (no borders in the APK). Written only when it changes, never periodically, never in maintenance,
 * and only when Radio Dash is installed. An automatic change needs two answers in a row: no flapping at a border.
 */
object FmCountry {
    private const val TAG = "FmCountry"
    const val KEY = "mg4dash_fm_country"
    private const val MANUAL = "fm_country_manual"
    private const val DETECTED = "fm_country_detected"
    private const val PENDING = "fm_country_pending"
    private const val AT_LAT = "fm_country_lat"
    private const val AT_LON = "fm_country_lon"
    /** Its own request only after this move since the last answer (the weather's come every 5 km when it is used). */
    const val LOOKUP_KM = 50
    private const val RETRY_MS = 10 * 60_000L

    /** What a new answer leads to: the value to write (null: nothing) and the candidate kept for the next answer. */
    data class Step(val write: String?, val pending: String?)

    /** [current]: the key now; [pending]: the candidate of the previous answer; [detected]: this answer; [manual]: the user's choice. */
    fun step(current: String?, pending: String?, detected: String?, manual: String?): Step {
        if (!manual.isNullOrEmpty()) return Step(manual.takeIf { it != current }, null)
        val d = iso(detected) ?: return Step(null, pending)   // unknown: the value stays
        return when {
            d == current -> Step(null, null)
            current.isNullOrEmpty() -> Step(d, null)          // the first value is written at once
            pending == d -> Step(d, null)                     // the same country twice in a row
            else -> Step(null, d)
        }
    }

    fun iso(code: String?): String? = code?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }

    fun manual(c: Context): String = Prefs(c).raw.getString(MANUAL, "") ?: ""
    fun detected(c: Context): String? = Prefs(c).raw.getString(DETECTED, null)
    fun current(c: Context): String? = try { Settings.Global.getString(c.contentResolver, KEY) } catch (_: Throwable) { null }

    /** Best available ISO-2 country for station logos: manual/global -> GPS-detected -> cellular network ISO. */
    fun resolved(c: Context): String {
        iso(current(c))?.let { return it }
        iso(detected(c))?.let { return it }
        val net = try {
            (c.getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager)?.networkCountryIso
        } catch (_: Throwable) { null }
        return iso(net).orEmpty()
    }

    /** The user's choice ("" = automatic): written at once. Back to automatic, the value stays until the next answer. */
    fun setManual(c: Context, iso: String) {
        val m = iso(iso) ?: ""
        // Back to automatic: the last country found counts as the first of the two answers
        Prefs(c).raw.edit().putString(MANUAL, m).putString(PENDING, if (m.isEmpty()) detected(c) else null).apply()
        if (m.isNotEmpty()) apply(c, step(current(c), null, null, m), byUser = true)
    }

    /** An answer of the reverse geocoding at a real position: its country code, maybe missing (at sea, no answer field). */
    fun answer(c: Context, lat: Double, lon: Double, code: String?) {
        if (!radioInstalled(c) || Maintenance.blocks(c, TAG) || !valid(lat, lon)) return
        val sp = Prefs(c).raw
        val found = iso(code)
        val oldPending = sp.getString(PENDING, null)
        val next = step(current(c), oldPending, found, manual(c))
        val oldDetected = sp.getString(DETECTED, null)
        val close = sp.contains(AT_LAT) && sp.contains(AT_LON) && run {
            val d = FloatArray(1)
            Location.distanceBetween(sp.getFloat(AT_LAT, 0f).toDouble(), sp.getFloat(AT_LON, 0f).toDouble(), lat, lon, d)
            d[0] < 20_000f
        }
        val unchanged = found == oldDetected && next.pending == oldPending && close
        if (!unchanged) {
            val e = sp.edit().putFloat(AT_LAT, lat.toFloat()).putFloat(AT_LON, lon.toFloat())
            if (found != null) e.putString(DETECTED, found)
            e.putString(PENDING, next.pending)
            e.apply()
        }
        val w = next.write ?: return
        if (Maintenance.blocks(c, TAG)) return
        try { Settings.Global.putString(c.contentResolver, KEY, w); Log.i(TAG, "written $w") } catch (t: Throwable) { Log.w(TAG, "not written: $t") }
    }

    private fun apply(c: Context, s: Step, byUser: Boolean) {
        Prefs(c).raw.edit().putString(PENDING, s.pending).apply()
        val w = s.write ?: return
        if (!byUser && Maintenance.blocks(c, TAG)) return
        try { Settings.Global.putString(c.contentResolver, KEY, w); Log.i(TAG, "written $w") } catch (t: Throwable) { Log.w(TAG, "not written: $t") }
    }

    private fun valid(lat: Double, lon: Double) = lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

    /** Whether a fresh fix calls for a request of our own: no value yet, or a long way from the last answer. */
    fun needsLookup(keyEmpty: Boolean, manual: Boolean, lastLat: Double?, lastLon: Double?, lat: Double, lon: Double): Boolean {
        if (manual || !valid(lat, lon)) return false
        if (keyEmpty || lastLat == null || lastLon == null) return true
        val d = FloatArray(1); Location.distanceBetween(lastLat, lastLon, lat, lon, d)
        return d[0] > LOOKUP_KM * 1000f
    }

    /** Integrated radio is always present (replaced in tests). */
    internal var radioInstalled: (Context) -> Boolean = { true }

    @Volatile private var triedAt = 0L
    /** Last full check (settings, Radio Dash installed): positions come every second, the check runs every [CHECK_MS]. */
    @Volatile private var checkedAt = 0L
    internal const val CHECK_MS = 30_000L

    /** Whether a position at [now] is checked, the last check at [checkedAt] (0: none yet). */
    internal fun checkDue(checkedAt: Long, now: Long) = checkedAt == 0L || now - checkedAt !in 0 until CHECK_MS

    /** A fresh position from the receiver (never the last known one at start: the car may have moved while off). */
    fun onLocation(c: Context, loc: Location) {
        if (!loc.hasAccuracy() || loc.accuracy > 2000f) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (triedAt != 0L && now - triedAt < RETRY_MS) return
        // Review 12/12: no settings or PackageManager read at each GPS fix
        if (!checkDue(checkedAt, now)) return
        checkedAt = now
        val sp = Prefs(c).raw
        val last = if (sp.contains(AT_LAT)) sp.getFloat(AT_LAT, 0f).toDouble() to sp.getFloat(AT_LON, 0f).toDouble() else null
        if (!needsLookup(current(c).isNullOrEmpty(), manual(c).isNotEmpty(), last?.first, last?.second, loc.latitude, loc.longitude)) return
        if (!radioInstalled(c) || Maintenance.blocks(c, TAG)) return
        triedAt = now
        val lat = loc.latitude; val lon = loc.longitude
        Thread({ DataUsage.tag(DataUsage.Use.WEATHER) { lookup(c, lat, lon) } }, TAG).start()
    }

    /** Country level reverse geocoding: only the position, as the weather's city request already sends. */
    private fun lookup(c: Context, lat: Double, lon: Double) {
        try {
            val url = String.format(Locale.US, "https://nominatim.openstreetmap.org/reverse?format=json&lat=%.2f&lon=%.2f&zoom=3", lat, lon)
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000; conn.readTimeout = 8000
            conn.setRequestProperty("User-Agent", "MG4Dash (github.com/Skittle6938/MG4Dash)")
            val body = try { if (conn.responseCode != 200) return; conn.inputStream.bufferedReader().use { it.readText() } } finally { conn.disconnect() }
            answer(c, lat, lon, JSONObject(body).optJSONObject("address")?.optString("country_code"))
        } catch (e: Exception) { Log.w(TAG, "lookup: ${e.message}") }
    }

    /** Every country's code with its name in MG4Dash's language, sorted by name. */
    fun countries(): List<Pair<String, String>> = Locale.getISOCountries().map { it to Locale("", it).displayCountry }.sortedBy { it.second.lowercase() }
    fun name(iso: String?): String? = iso(iso)?.let { Locale("", it).displayCountry }
}
