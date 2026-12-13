package app.mg4dash.radar

import java.io.File

/**
 * France's own list of fixed speed cameras (Ministère de l'Intérieur, data.gouv.fr, Licence Ouverte), a second source
 * beside OpenStreetMap, off by default: OSM misses some of them. One CSV for the whole country (about 3,300 cameras,
 * 170 kB): number, type, date, speed (VMA), latitude, longitude; no direction.
 *
 * Merged with OSM's cameras without counting one twice: an official camera within [SAME_M] of an OSM one of a
 * compatible kind ([compatible]) is that camera, OSM's kept (its direction, kind and section), the official speed
 * taken when OSM has none. An official camera alone is put on the nearest road (its position may be rounded to
 * 100 m) and checks both ways. As for OSM, only zones are shown, never the exact position.
 */
object OfficialRadars {
    private const val TAG = "Radar"
    /** The dataset on data.gouv.fr ("Liste des radars fixes en France"): its latest CSV is looked up through the API. */
    const val DATASET = "6712583387af110196942793"
    const val API = "https://www.data.gouv.fr/api/1/datasets/$DATASET/"
    const val FILE = "fr_official.csv"
    const val CHECKED = "fr_official.checked"
    /** Looked for a newer file once a month (the list changes about once a year). */
    const val CHECK_EVERY_MS = 30L * 86_400_000L
    /** An official camera and an OSM one this close, of a compatible kind, are the same camera. */
    const val SAME_M = 150.0
    /** An official camera alone is put on a road at most this far (its position rounded to 0.001° is up to ~80 m off). */
    const val SNAP_M = 150.0
    /** Ids of the official cameras: negative, never an OSM node's. */
    fun id(number: Long) = -number

    class Official(val number: Long, val type: String, val lat: Double, val lon: Double, val vma: Int?)

    /** The kind of a type of the list (ETVM: average speed, one point only; ETPN level crossing as a red light). */
    fun kind(type: String): CamKind? = when (type.trim().uppercase()) {
        "ETF", "ETT", "ETU" -> CamKind.FIXED
        "ETD" -> CamKind.DISCRIMINANT
        "ETVM" -> CamKind.SECTION
        "ETFR", "ETPN" -> CamKind.RED_LIGHT
        else -> null
    }

    /** Decimals of a coordinate as written ("+48.85599": 5). */
    internal fun decimals(s: String): Int = s.trim().substringAfter('.', "").length

    /**
     * The cameras of the CSV ([text], ";" separated, a header line). Left out: unknown types, unreadable lines, and
     * positions given with fewer than 3 decimals (to 1 km or worse).
     */
    fun parse(text: String): List<Official> {
        val out = ArrayList<Official>()
        for ((i, line) in text.lineSequence().withIndex()) {
            if (i == 0 || line.isBlank()) continue
            val p = line.split(';')
            if (p.size < 6) continue
            val number = p[0].trim().toLongOrNull() ?: continue
            val type = p[1].trim()
            if (kind(type) == null) continue
            if (decimals(p[4]) < 3 || decimals(p[5]) < 3) continue
            val lat = p[4].trim().toDoubleOrNull() ?: continue
            val lon = p[5].trim().toDoubleOrNull() ?: continue
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
            out += Official(number, type, lat, lon, p[3].trim().toIntOrNull()?.takeIf { it in 5..200 })
        }
        return out
    }

    /** Speed cameras together, red lights and level crossings together. */
    fun compatible(a: CamKind, b: CamKind): Boolean = (a == CamKind.RED_LIGHT) == (b == CamKind.RED_LIGHT)

    /** Counts of one merge, for the log. */
    data class Merge(val cameras: List<Camera>, val official: Int, val merged: Int, val added: Int)

    /**
     * OSM's cameras [osm] (empty when that source is off) and the official [official] ones (those of the area) as one
     * list: an official camera matching an OSM one gives that one its speed when it has none; the others are put on
     * the nearest of [roads] (left out when none is within [SNAP_M]) and added, both ways.
     */
    fun merge(osm: Collection<Camera>, official: Collection<Official>, roads: Collection<Road>): Merge {
        val out = LinkedHashMap<Long, Camera>()
        osm.forEach { out[it.id] = it }
        var merged = 0; var added = 0
        for (o in official) {
            val k = kind(o.type) ?: continue
            val twin = osm.filter { compatible(it.kind, k) }.map { it to Geo.dist(it.lat, it.lon, o.lat, o.lon) }
                .filter { it.second <= SAME_M }.minByOrNull { it.second }?.first
            if (twin != null) {
                merged++
                if (twin.maxspeed == null && o.vma != null) out[twin.id] = Camera(twin.id, twin.lat, twin.lon, twin.kind, o.vma, twin.bearing)
                continue
            }
            val (lat, lon) = snap(o.lat, o.lon, roads) ?: continue
            // An average-speed camera alone: one point, no section known, so announced as a fixed camera
            val shown = if (k == CamKind.SECTION) CamKind.FIXED else k
            out[id(o.number)] = Camera(id(o.number), lat, lon, shown, o.vma, null)
            added++
        }
        return Merge(out.values.toList(), official.size, merged, added)
    }

    /** The point of [roads] nearest to [lat], [lon], if within [SNAP_M]. */
    internal fun snap(lat: Double, lon: Double, roads: Collection<Road>): Pair<Double, Double>? {
        var best: Pair<Double, Double>? = null; var bestD = SNAP_M
        for (r in roads) for (i in 0 until r.nodes.size - 1) {
            val (d, t) = Geo.toSegment(lat, lon, r.lat[i], r.lon[i], r.lat[i + 1], r.lon[i + 1])
            if (d <= bestD) { bestD = d; best = (r.lat[i] + (r.lat[i + 1] - r.lat[i]) * t) to (r.lon[i] + (r.lon[i + 1] - r.lon[i]) * t) }
        }
        return best
    }

    // ── On disk (filesDir/radar) ──

    @Volatile private var cached: Pair<Long, List<Official>>? = null

    /** The list kept on the car (read once per file version), empty when none was downloaded yet. */
    fun load(base: File): List<Official> {
        val f = File(RadarData.dir(base), FILE)
        if (!f.isFile) return emptyList()
        cached?.takeIf { it.first == f.lastModified() }?.let { return it.second }
        val list = try { parse(f.readText(Charsets.UTF_8)) } catch (e: Exception) { app.mg4dash.system.Log.w(TAG, "official list unreadable: ${e.message}"); emptyList() }
        cached = f.lastModified() to list
        return list
    }

    /** Those of [all] within the box [s], [w], [n], [e] (degrees). */
    fun inBox(all: List<Official>, s: Double, w: Double, n: Double, e: Double) = all.filter { it.lat in s..n && it.lon in w..e }

    fun checkedAt(base: File): Long = File(RadarData.dir(base), CHECKED).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: 0L

    fun due(base: File, now: Long): Boolean = !File(RadarData.dir(base), FILE).isFile || now - checkedAt(base) >= CHECK_EVERY_MS

    /** The latest CSV of the dataset in the API's answer [json]: its URL (null when none). */
    fun latestCsv(json: String): String? {
        val res = org.json.JSONObject(json).optJSONArray("resources") ?: return null
        var best: String? = null; var bestAt = ""
        for (i in 0 until res.length()) {
            val r = res.getJSONObject(i)
            if (!r.optString("format").equals("csv", ignoreCase = true)) continue
            val at = r.optString("last_modified")
            if (best == null || at > bestAt) { best = r.optString("url").takeIf { it.startsWith("https://") }; bestAt = at }
        }
        return best
    }

    /** The CSV as published (Windows-1252), kept in UTF-8; true when it holds cameras. A failure leaves the old file. */
    fun store(base: File, raw: ByteArray, now: Long): Boolean {
        val text = String(raw, charset("windows-1252"))
        val n = parse(text).size
        if (n < 100) { app.mg4dash.system.Log.w(TAG, "official list: only $n cameras read, old file kept"); return false }
        val f = File(RadarData.dir(base), FILE)
        val tmp = File(f.path + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        markChecked(base, now)
        app.mg4dash.system.Log.i(TAG, "official list: $n cameras kept")
        return true
    }

    fun markChecked(base: File, now: Long) = app.mg4dash.system.FileWrites.write(File(RadarData.dir(base), CHECKED), now.toString())
}
