package app.mg4dash.radio.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.TrafficStats
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * FM & DAB+ station logo fetcher and disk cache (10 MB cap, 30-day revalidation).
 * Uses community FM-DX logo collection (`https://tef.noobish.eu/logos/<cc>/<PI>.png|.svg|.webp|.jpg`)
 * with SVG rendering via [Svg]. Directly respects `Prefs.fmLogosDownload` and tags network traffic
 * for MG4Dash's DataUsage counter.
 */
class FmLogoStore(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val cacheDir = File(appContext.cacheDir, "fm_logos").apply { mkdirs() }
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "mg4-fm-logos").apply { isDaemon = true }
    }
    private val memory = ConcurrentHashMap<String, Bitmap>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val missedAt = ConcurrentHashMap<String, Long>()
    private val piByFreq = ConcurrentHashMap<Int, Int>()
    private val piPrefs = appContext.getSharedPreferences("mg4dash_radio", Context.MODE_PRIVATE)
    @Volatile var stamp: Long = System.currentTimeMillis()
        private set
    @Volatile var onUpdated: (() -> Unit)? = null

    init {
        val raw = piPrefs.getString("rd_fm_pi_map", "").orEmpty()
        if (raw.isNotEmpty()) {
            for (entry in raw.split(',')) {
                val p = entry.split('=')
                if (p.size == 2) {
                    val khz = p[0].toIntOrNull()
                    val pi = p[1].toIntOrNull(16)
                    if (khz != null && pi != null && khz > 0 && pi > 0) piByFreq[khz] = pi
                }
            }
        }
    }

    companion object {
        private const val TAG = "FmLogoStore"
        private const val BASE_URL = "https://tef.noobish.eu/logos/"
        private const val MAX_CACHE_BYTES = 10L * 1024L * 1024L
        private const val REVALIDATE_MS = 30L * 24L * 60L * 60L * 1000L
        private const val RETRY_MISS_MS = 6L * 60L * 60L * 1000L
        private const val MAX_DOWNLOAD_BYTES = 512 * 1024
        private const val STATS_TAG = 0x4D47344C // "MG4L"
        private val EXTS = arrayOf(".png", ".webp", ".jpg", ".svg")

        @Volatile private var instance: FmLogoStore? = null
        fun get(context: Context): FmLogoStore =
            instance ?: synchronized(this) {
                instance ?: FmLogoStore(context).also { instance = it }
            }
    }

    fun rememberPi(khz: Int, pi: Int) {
        if (khz > 0 && pi > 0) {
            val code = pi and 0xFFFF
            if (piByFreq.put(khz, code) != code) {
                val serialized = piByFreq.entries.joinToString(",") { "${it.key}=${FmLogoBrands.piHex(it.value)}" }
                piPrefs.edit().putString("rd_fm_pi_map", serialized).apply()
            }
        }
    }

    fun piForFreq(khz: Int): Int = piByFreq[khz] ?: 0

    fun piMap(): Map<Int, String> = piByFreq.entries.associate { it.key to FmLogoBrands.piHex(it.value) }

    fun forChannel(khz: Int): Bitmap? {
        val pi = piByFreq[khz] ?: return null
        return forPi(pi)
    }

    fun forDab(serviceId: Long, name: String): Bitmap? {
        val pi = (serviceId and 0xFFFFL).toInt()
        if (pi > 0) forPi(pi)?.let { return it }
        val known = FmLogoBrands.knownPi(name)
        if (known != null) forPi(known)?.let { return it }
        for (prefix in LocalName.prefixes(name)) {
            FmLogoBrands.knownPi(prefix)?.let { kp -> forPi(kp)?.let { return it } }
        }
        return null
    }

    fun hasLogo(khz: Int, pi: Int): Boolean {
        val code = if (pi > 0) pi else piByFreq[khz] ?: return false
        val hex = FmLogoBrands.piHex(code)
        return memory.containsKey(hex) || findCacheFile(hex) != null
    }

    fun forPi(pi: Int): Bitmap? {
        if (pi <= 0) return null
        val hex = FmLogoBrands.piHex(pi)
        memory[hex]?.let { if (!it.isRecycled) return it }
        val f = findCacheFile(hex) ?: return null
        return decodeFile(f)?.also { memory[hex] = it }
    }

    /** Queues an asynchronous fetch for [pi] in the current reception country if enabled. */
    fun requestLogo(pi: Int, countryCode: String) {
        if (pi <= 0) return
        val cc = countryCode.trim().uppercase(Locale.ROOT)
        if (cc.length != 2) return
        if (!Prefs(appContext).fmLogosDownload) return
        val hex = FmLogoBrands.piHex(pi)
        val existing = findCacheFile(hex)
        val now = System.currentTimeMillis()
        if (existing != null && now - existing.lastModified() < REVALIDATE_MS) return
        val miss = missedAt[hex]
        if (miss != null && now - miss < RETRY_MISS_MS) return
        if (!inFlight.add(hex)) return
        io.execute {
            try {
                TrafficStats.setThreadStatsTag(STATS_TAG)
                val downloaded = fetch(cc, hex)
                if (downloaded != null) {
                    memory[hex] = downloaded
                    stamp = System.currentTimeMillis()
                    trimCache()
                    onUpdated?.invoke()
                } else {
                    missedAt[hex] = System.currentTimeMillis()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "fetch $cc/$hex: ${t.message}")
            } finally {
                TrafficStats.clearThreadStatsTag()
                inFlight.remove(hex)
            }
        }
    }

    fun cacheStats(): Pair<Int, Long> {
        val files = cacheDir.listFiles()?.filter { it.isFile } ?: emptyList()
        return files.size to files.sumOf { it.length() }
    }

    fun clearCache() {
        memory.clear()
        missedAt.clear()
        cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
        stamp = System.currentTimeMillis()
        onUpdated?.invoke()
    }

    private fun findCacheFile(hex: String): File? {
        for (ext in EXTS) {
            val f = File(cacheDir, "$hex$ext")
            if (f.isFile && f.length() > 0) return f
        }
        return null
    }

    private fun fetch(cc: String, hex: String): Bitmap? {
        val folder = cc.lowercase(Locale.ROOT)
        for (ext in EXTS) {
            val url = "$BASE_URL$folder/$hex$ext"
            val bytes = httpGet(url) ?: continue
            val bmp = decodeBytes(bytes, ext) ?: continue
            try {
                val out = File(cacheDir, "$hex$ext")
                FileOutputStream(out).use { it.write(bytes) }
            } catch (_: Exception) {}
            return bmp
        }
        return null
    }

    private fun httpGet(urlStr: String): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 8_000
                instanceFollowRedirects = true
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    if (out.size() + n > MAX_DOWNLOAD_BYTES) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun decodeFile(file: File): Bitmap? = try {
        val bytes = file.readBytes()
        val ext = if (file.name.endsWith(".svg", ignoreCase = true)) ".svg" else ".png"
        decodeBytes(bytes, ext)
    } catch (_: Throwable) { null }

    private fun decodeBytes(bytes: ByteArray, ext: String): Bitmap? = try {
        if (ext.equals(".svg", ignoreCase = true)) {
            SvgRenderer.render(bytes, 256)
        } else {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    } catch (_: Throwable) { null }

    private fun trimCache() {
        val files = cacheDir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= MAX_CACHE_BYTES) break
            val len = f.length()
            if (f.delete()) total -= len
        }
    }
}
