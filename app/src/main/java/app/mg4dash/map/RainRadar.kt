package app.mg4dash.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.util.Log
import app.mg4dash.system.DataUsage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/**
 * Rain radar over the OpenStreetMap map (#200), off by default. RainViewer's public radar: free for personal use, its
 * credit shown on the map, zoom 7 at most (one 256 px tile covers about 300 km, scaled up: a few tiles per view).
 * Kept in RAM only (nothing written), fetched only while the option is on and the map shown, every [REFRESH_MS]
 * (RainViewer refreshes every 5 min), counted as weather in the data counter, nothing in maintenance mode.
 */
class RainRadar(private val context: Context) : Overlay() {

    data class Frame(val host: String, val path: String, val time: Long)
    data class Tile(val x: Int, val y: Int)

    companion object {
        private const val TAG = "RainRadar"
        const val API = "https://api.rainviewer.com/public/weather-maps.json"
        /** RainViewer's highest zoom level. */
        const val Z = 7
        const val REFRESH_MS = 10 * 60_000L
        private const val TICK_MS = 30_000L
        /** A new radar frame to ask for: none yet, or the last one older than [REFRESH_MS] (or the clock moved back). */
        internal fun due(frameAt: Long, now: Long): Boolean = frameAt == 0L || now - frameAt !in 0 until REFRESH_MS

        /** After [failures] failed lists in a row: the wait before the next one, doubling from [TICK_MS] up to [REFRESH_MS]. */
        internal fun backoff(failures: Int): Long =
            if (failures <= 0) 0L else (TICK_MS shl (failures - 1).coerceAtMost(8)).coerceAtMost(REFRESH_MS)
        /** Tiles kept in RAM (256 × 256, 256 kB each at most). */
        const val MAX_TILES = 12
        /** Opacity of the rain over the map (0-255). */
        const val ALPHA = 160
        private const val MAX_BYTES = 300_000

        /** The latest past frame of RainViewer's list, or null. */
        internal fun frame(json: String): Frame? {
            val o = JSONObject(json)
            val host = o.optString("host").takeIf { it.startsWith("https://") } ?: return null
            val past = o.optJSONObject("radar")?.optJSONArray("past") ?: return null
            if (past.length() == 0) return null
            val last = past.getJSONObject(past.length() - 1)
            val path = last.optString("path").takeIf { it.startsWith("/") } ?: return null
            return Frame(host, path, last.optLong("time") * 1000)
        }

        /** A 256 px tile, colour scheme 2 (universal blue), smoothed, snow in its own colours. */
        internal fun tileUrl(f: Frame, t: Tile): String = "${f.host}${f.path}/256/$Z/${t.x}/${t.y}/2/1_1.png"

        private val N = 1 shl Z
        internal fun x(lon: Double): Int = floor((lon + 180) / 360 * N).toInt().coerceIn(0, N - 1)
        internal fun y(lat: Double): Int {
            val r = Math.toRadians(lat.coerceIn(-85.05, 85.05))
            return floor((1 - ln(tan(r) + 1 / Math.cos(r)) / PI) / 2 * N).toInt().coerceIn(0, N - 1)
        }
        internal fun lon(x: Int): Double = x.toDouble() / N * 360 - 180
        internal fun lat(y: Int): Double = Math.toDegrees(atan(sinh(PI * (1 - 2.0 * y / N))))

        /** The tiles covering a view, [MAX_TILES] at most (the map's zoom keeps it far below). */
        internal fun tiles(north: Double, south: Double, west: Double, east: Double): List<Tile> {
            val xs = if (west <= east) x(west)..x(east) else 0 until N
            val out = ArrayList<Tile>()
            for (yy in y(north)..y(south)) for (xx in xs) { out += Tile(xx, yy); if (out.size >= MAX_TILES) return out }
            return out
        }
    }

    private val bitmaps = LinkedHashMap<Tile, Bitmap>(16, 0.75f, true)
    @Volatile private var frame: Frame? = null
    @Volatile private var frameAt = 0L
    /** Failed lists in a row, and when the next may go (review 12/12: no new try every 30 s on a dead network). */
    @Volatile private var failures = 0
    @Volatile private var retryAt = 0L
    private var scope: CoroutineScope? = null
    private var loop: Job? = null
    private var fetching: Job? = null
    private var mapView: MapView? = null
    /** The credit and the radar's time, shown under the map while the radar is on. */
    var onCredit: ((String?) -> Unit)? = null

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = ALPHA }
    private val p1 = Point(); private val p2 = Point(); private val dst = Rect()

    /** Starts fetching for [map] (the option on, the map shown); [stop] ends it and frees the tiles. */
    fun start(map: MapView) {
        if (loop?.isActive == true) return
        mapView = map
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
        // A frame kept from before the pause: its credit again, the tiles the view now needs
        frame?.takeIf { !due(frameAt, System.currentTimeMillis()) }?.let { f -> map.post { onCredit?.invoke(credit(f)) }; map.post { moved() } }
        loop = s.launch {
            // Checked every [TICK_MS]: a map shown again gets its radar soon, a hidden one asks nothing
            while (isActive) {
                val now = System.currentTimeMillis()
                if (due(frameAt, now) && now >= retryAt && map.isShown && !app.mg4dash.system.Maintenance.blocks(context, TAG)) refresh(map)
                delay(TICK_MS)
            }
        }
    }

    /**
     * Stops fetching. [free] (the option off): the tiles and the frame dropped. Otherwise (the map paused, back on the
     * home screen) they stay, so the next [start] within [REFRESH_MS] asks nothing again (review 12/12).
     */
    fun stop(free: Boolean = true) {
        scope?.cancel()
        scope = null; loop = null; fetching = null; mapView = null
        if (!free) return
        synchronized(bitmaps) { bitmaps.clear() }
        frame = null; frameAt = 0L; failures = 0; retryAt = 0L
        onCredit?.invoke(null)
    }

    /** The map moved or zoomed: the tiles now in view, if missing. */
    fun moved() {
        val m = mapView ?: return
        val s = scope ?: return
        if (frame == null || fetching?.isActive == true || !m.isShown) return
        fetching = s.launch { fetchMissing(m) }
    }

    private suspend fun refresh(map: MapView) {
        val f = try { frame(get(API)) } catch (e: Exception) { Log.w(TAG, "list: ${e.message}"); null }
        // Stopped while the request ran (review 12/12): its answer is dropped, no credit shown with the radar off
        if (!kotlinx.coroutines.currentCoroutineContext().isActive) return
        if (f == null) { failures++; retryAt = System.currentTimeMillis() + backoff(failures); return }
        failures = 0; retryAt = 0L
        if (f.path != frame?.path) synchronized(bitmaps) { bitmaps.clear() }
        frame = f; frameAt = System.currentTimeMillis()
        map.post { if (scope != null) onCredit?.invoke(credit(f)) }
        fetchMissing(map)
    }

    private fun credit(f: Frame): String = "RainViewer · " +
        android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(f.time))

    private suspend fun fetchMissing(map: MapView) {
        val f = frame ?: return
        val box = kotlinx.coroutines.withContext(Dispatchers.Main) { map.boundingBox }
        for (t in tiles(box.latNorth, box.latSouth, box.lonWest, box.lonEast)) {
            if (synchronized(bitmaps) { bitmaps.containsKey(t) }) continue
            val b = try { bytes(tileUrl(f, t))?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } } catch (e: Exception) { Log.w(TAG, "tile: ${e.message}"); null } ?: continue
            if (frame?.path != f.path) return
            synchronized(bitmaps) {
                bitmaps[t] = b
                while (bitmaps.size > MAX_TILES) bitmaps.remove(bitmaps.keys.first())
            }
            map.postInvalidate()
        }
    }

    private fun get(url: String): String = String(bytes(url) ?: throw IllegalStateException("empty"))

    private fun bytes(url: String): ByteArray? = DataUsage.tag(DataUsage.Use.WEATHER) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000; c.readTimeout = 15000
            c.setRequestProperty("User-Agent", "MG4Dash")
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            c.inputStream.use { i ->
                val out = java.io.ByteArrayOutputStream()
                val b = ByteArray(16_384)
                while (true) { val n = i.read(b); if (n < 0) break; out.write(b, 0, n); if (out.size() > MAX_BYTES) return@tag null }
                out.toByteArray()
            }
        } finally { c.disconnect() }
    }

    override fun draw(c: Canvas, map: MapView, shadow: Boolean) {
        if (shadow) return
        val pj = map.projection
        val shown = synchronized(bitmaps) { bitmaps.entries.map { it.key to it.value } }
        for ((t, b) in shown) {
            pj.toPixels(GeoPoint(lat(t.y), lon(t.x)), p1)
            pj.toPixels(GeoPoint(lat(t.y + 1), lon(t.x + 1)), p2)
            dst.set(minOf(p1.x, p2.x), minOf(p1.y, p2.y), maxOf(p1.x, p2.x), maxOf(p1.y, p2.y))
            if (dst.width() > 0 && dst.height() > 0) c.drawBitmap(b, null, dst, paint)
        }
    }
}
