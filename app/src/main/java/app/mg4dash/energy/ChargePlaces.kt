package app.mg4dash.energy

import app.mg4dash.radar.Overpass
import app.mg4dash.radar.RadarHttp
import app.mg4dash.system.DataUsage
import app.mg4dash.system.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Where a charge took place (owner Q4, 01/12/2026), from its position at plugging in:
 * 1. a place the driver already named, within [NEAR_M] (a session renamed there: "Maison", "Travail");
 * 2. the nearest charging station on OpenStreetMap, within [NEAR_M] (Overpass: its name, else its operator);
 * 3. the street address (Nominatim, as the weather's town);
 * 4. nothing: the session is then named by its kind and date.
 * Only the position is sent, once per session.
 */
object ChargePlaces {
    private const val TAG = "ChargePlaces"
    const val NEAR_M = 150.0

    private fun near(s: ChargeSession, lat: Double, lon: Double) =
        s.lat != null && s.lon != null && ChargeSession.metres(lat, lon, s.lat, s.lon) <= NEAR_M

    /** The name the driver gave to a session near there, the most recent first. */
    fun namedNear(sessions: List<ChargeSession>, lat: Double?, lon: Double?, except: Long = -1): String? {
        if (lat == null || lon == null) return null
        return sessions.filter { it.id != except && !it.name.isNullOrBlank() && near(it, lat, lon) }.maxByOrNull { it.start }?.name
    }

    /** The last price used near there for the same kind of charge (owner: proposed again the next time). */
    fun lastPriceNear(sessions: List<ChargeSession>, lat: Double?, lon: Double?, kind: ChargeKind, except: Long = -1): ChargeSession? {
        if (lat == null || lon == null || kind == ChargeKind.V2L) return null
        return sessions.filter { it.id != except && it.kind == kind && near(it, lat, lon) && (it.price != null || it.paid != null || it.free) }
            .maxByOrNull { it.start }
    }

    /** The last session at the same place (within [NEAR_M]) of the same kind: the dashed comparison (owner Q3). */
    fun previousAt(sessions: List<ChargeSession>, s: ChargeSession): ChargeSession? {
        val lat = s.lat ?: return null; val lon = s.lon ?: return null
        return sessions.filter { it.id != s.id && it.kind == s.kind && it.start < s.start && near(it, lat, lon) }.maxByOrNull { it.start }
    }

    // ── OpenStreetMap ──

    /** Overpass query: the charging stations around the position. */
    internal fun stationQuery(lat: Double, lon: Double): String = String.format(Locale.US,
        "[out:json][timeout:15];nwr(around:%.0f,%.6f,%.6f)[amenity=charging_station];out tags center 10;", NEAR_M, lat, lon)

    /** The nearest station's name in an Overpass answer: its name, else its operator, brand or network. */
    internal fun stationName(json: String, lat: Double, lon: Double): String? {
        val els = JSONObject(json).optJSONArray("elements") ?: return null
        var best: Pair<Double, String>? = null
        for (i in 0 until els.length()) {
            val e = els.getJSONObject(i)
            val tags = e.optJSONObject("tags") ?: continue
            val name = listOf("name", "operator", "brand", "network").map { tags.optString(it).trim() }.firstOrNull { it.isNotEmpty() } ?: continue
            val c = e.optJSONObject("center")
            val la = if (e.has("lat")) e.optDouble("lat") else c?.optDouble("lat") ?: continue
            val lo = if (e.has("lon")) e.optDouble("lon") else c?.optDouble("lon") ?: continue
            val d = ChargeSession.metres(lat, lon, la, lo)
            if (best == null || d < best.first) best = d to name
        }
        return best?.second
    }

    /** The street address in a Nominatim answer: "road, town" (or the most precise parts there are). */
    internal fun addressOf(json: String): String? {
        val a = JSONObject(json).optJSONObject("address") ?: return null
        val road = listOf("road", "pedestrian", "square", "suburb", "neighbourhood").map { a.optString(it).trim() }.firstOrNull { it.isNotEmpty() }
        val town = listOf("city", "town", "village", "municipality").map { a.optString(it).trim() }.firstOrNull { it.isNotEmpty() }
        return listOfNotNull(road, town).distinct().joinToString(", ").takeIf { it.isNotEmpty() }
    }

    /** The nearest station's name, or null (none, or no network: [Lookup.failed]). */
    class Lookup(val station: String?, val address: String?, val failed: Boolean)

    /** Network: off the main thread. */
    fun lookup(lat: Double, lon: Double): Lookup = DataUsage.tag(DataUsage.Use.OTHER) {
        var failed = false
        val station = try { station(lat, lon) } catch (e: Exception) { Log.w(TAG, "station: ${e.message}"); failed = true; null }
        val address = if (station != null) null else try { address(lat, lon) } catch (e: Exception) { Log.w(TAG, "address: ${e.message}"); failed = true; null }
        Lookup(station, address, failed && station == null && address == null)
    }

    private fun station(lat: Double, lon: Double): String? {
        val body = ("data=" + URLEncoder.encode(stationQuery(lat, lon), "UTF-8")).toByteArray()
        var lastError: Exception? = null
        for (server in Overpass.order(Overpass.region(lat, lon)).take(3)) {
            try {
                val url = URL(server)
                val text = if (RadarHttp.tls13) {
                    val r = RadarHttp.post(url, body, "application/x-www-form-urlencoded", Overpass.USER_AGENT, null, 10_000, 20_000)
                    if (r.code != 200) { lastError = java.io.IOException("HTTP ${r.code}"); continue }
                    r.body.toString(Charsets.UTF_8)
                } else {
                    val c = url.openConnection() as HttpURLConnection
                    c.connectTimeout = 10_000; c.readTimeout = 20_000; c.requestMethod = "POST"; c.doOutput = true
                    c.setRequestProperty("User-Agent", Overpass.USER_AGENT)
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    try {
                        c.outputStream.use { it.write(body) }
                        if (c.responseCode != 200) { lastError = java.io.IOException("HTTP ${c.responseCode}"); continue }
                        c.inputStream.bufferedReader().use { it.readText() }
                    } finally { c.disconnect() }
                }
                return stationName(text, lat, lon)
            } catch (e: Exception) { lastError = e }
        }
        throw lastError ?: java.io.IOException("no server")
    }

    private fun address(lat: Double, lon: Double): String? {
        val url = String.format(Locale.US, "https://nominatim.openstreetmap.org/reverse?format=json&lat=%.5f&lon=%.5f&zoom=17&accept-language=%s",
            lat, lon, Locale.getDefault().language)
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "MG4Dash (github.com/Skittle6938/MG4Dash)")
        return try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            addressOf(c.inputStream.bufferedReader().use { it.readText() })
        } finally { c.disconnect() }
    }
}
