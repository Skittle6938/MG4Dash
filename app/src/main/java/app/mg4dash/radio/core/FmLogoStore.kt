package app.mg4dash.radio.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.LruCache
import app.mg4dash.system.DataUsage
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
 * Station logo downloader and persistent cache backed by the FM-DX database (ITU folders)
 * with SVG rendering via [Svg] + [SvgRenderer]. Directly respects `Prefs.fmLogosDownload`
 * and tags network traffic under [DataUsage.Use.MG4RADIO].
 */
class FmLogoStore private constructor(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val cacheDir = File(appContext.filesDir, "fm_logos").apply { mkdirs() }
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "mg4-fm-logos").apply { isDaemon = true } }
    private val memory = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 10L).toInt().coerceIn(12 * 1024 * 1024, 24 * 1024 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }
    private val piPrefs = appContext.getSharedPreferences("mg4dash_radio", Context.MODE_PRIVATE)
    private val piByFreq = ConcurrentHashMap<Int, Int>()
    private val indexLock = Any()
    @Volatile private var fileIndex: Map<String, File> = emptyMap()
    private val negativeMem = ConcurrentHashMap.newKeySet<String>()
    private val decoding = ConcurrentHashMap.newKeySet<String>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val missedAt = ConcurrentHashMap<String, Long>()
    private val dabKnownPiCache = ConcurrentHashMap<String, Int>()
    @Volatile var stamp: Long = 0L
        private set
    @Volatile var resetSeq: Long = 0L
        private set
    @Volatile var onUpdated: (() -> Unit)? = null

    init {
        reloadPiMap()
        io.execute { rebuildFileIndex() }
    }

    /** Atomically swaps the in-memory hex->File index on the background I/O thread so UI lookups never hit disk. */
    fun rebuildFileIndex() {
        val fresh = HashMap<String, File>()
        val ccPref = app.mg4dash.system.FmCountry.resolved(appContext)
        cacheDir.listFiles()?.forEach { f ->
            if (!f.isFile || f.length() <= 0L || f.name.endsWith(".tmp")) return@forEach
            val hex = hexFromFileName(f.name) ?: return@forEach
            val prev = fresh[hex]
            if (prev == null || (ccPref.length == 2 && f.name.startsWith("${ccPref}_", ignoreCase = true) && !prev.name.startsWith("${ccPref}_", ignoreCase = true))) {
                fresh[hex] = f
            }
        }
        synchronized(indexLock) {
            fileIndex = fresh
        }
        negativeMem.clear()
        if (fresh.isNotEmpty()) {
            stamp = System.currentTimeMillis()
            onUpdated?.invoke()
        }
    }

    private fun putFileIndex(hex: String, f: File) {
        synchronized(indexLock) {
            val copy = HashMap(fileIndex)
            copy[hex] = f
            fileIndex = copy
        }
    }

    private fun removeFileIndexIfSame(hex: String, f: File) {
        synchronized(indexLock) {
            if (fileIndex[hex] == f) {
                val copy = HashMap(fileIndex)
                copy.remove(hex)
                fileIndex = copy
            }
        }
    }

    private fun hexFromFileName(name: String): String? {
        val ext = EXTS.firstOrNull { name.endsWith(it, ignoreCase = true) } ?: return null
        val stem = name.substring(0, name.length - ext.length)
        val hex = stem.substringAfterLast('_').uppercase(Locale.ROOT)
        return if (hex.length == 4 && hex.toIntOrNull(16) != null) hex else null
    }

    /** Evicts RAM/negative/miss caches and re-indexes for the active country so changing country or enabling logos retries immediately. */
    fun retryMissed() {
        memory.evictAll()
        missedAt.clear()
        negativeMem.clear()
        resetSeq++
        io.execute { rebuildFileIndex() }
    }

    /** Re-reads persisted frequency->PI mappings (e.g. right after legacy radio import or backup restore). */
    fun reloadPiMap() {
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
        private const val MAX_DOWNLOAD_BYTES = 1024 * 1024
        private const val LOGO_TARGET_PX = 192
        private val EXTS = arrayOf(".png", ".svg", ".jpg", ".webp")

        /** ISO-2 country code -> FM-DX ITU folder code (exact parity with MG4Radio FmLogo.java). */
        val ITU: Map<String, String> = mapOf(
            "FR" to "F", "DE" to "D", "IT" to "I", "ES" to "E", "GB" to "G",
            "NL" to "HOL", "BE" to "BEL", "CH" to "SUI", "AT" to "AUT", "PT" to "POR",
            "LU" to "LUX", "TR" to "TUR", "CZ" to "CZE", "PL" to "POL", "SE" to "S",
            "NO" to "NOR", "DK" to "DNK", "FI" to "FIN", "IE" to "IRL", "SK" to "SVK",
            "HU" to "HNG", "SI" to "SVN", "HR" to "HRV", "GR" to "GRC", "RO" to "ROU",
            "BG" to "BUL", "MC" to "MCO", "AD" to "AND", "ID" to "INS",
        )

        fun fmdxDir(countryCode: String): String {
            val cc = countryCode.trim().uppercase(Locale.ROOT)
            val itu = ITU[cc] ?: cc
            return "$BASE_URL$itu/"
        }

        fun fmdxUrl(countryCode: String, pi: Int, ext: String = ".png"): String =
            "${fmdxDir(countryCode)}${FmLogoBrands.piHex(pi)}$ext"

        @Volatile private var instance: FmLogoStore? = null
        fun get(context: Context): FmLogoStore =
            instance ?: synchronized(this) {
                instance ?: FmLogoStore(context).also { instance = it }
            }
    }

    fun rememberPi(khz: Int, pi: Int) {
        if (khz > 0 && pi > 0) {
            val code = pi and 0xFFFF
            val prev = piByFreq.put(khz, code)
            if (prev != code) {
                val serialized = piByFreq.entries.joinToString(",") { "${it.key}=${FmLogoBrands.piHex(it.value)}" }
                piPrefs.edit().putString("rd_fm_pi_map", serialized).apply()
                if (hasLogo(khz, code) || (prev != null && prev > 0 && hasLogo(khz, prev))) {
                    stamp = System.currentTimeMillis()
                    onUpdated?.invoke()
                }
            }
        }
    }

    fun piForFreq(khz: Int): Int = piByFreq[khz] ?: 0

    fun piMap(): Map<Int, String> = piByFreq.entries.associate { it.key to FmLogoBrands.piHex(it.value) }

    fun forChannel(khz: Int): Bitmap? {
        val pi = piByFreq[khz] ?: return null
        return forPi(pi)
    }

    private fun resolveKnownDabPi(name: String): Int {
        if (name.isEmpty()) return 0
        dabKnownPiCache[name]?.let { return it }
        var resolved = FmLogoBrands.knownPi(name) ?: 0
        if (resolved == 0) {
            for (prefix in LocalName.prefixes(name)) {
                val kp = FmLogoBrands.KNOWN_FR_PI[prefix]
                if (kp != null && kp > 0) {
                    resolved = kp
                    break
                }
            }
        }
        if (dabKnownPiCache.size >= 512) dabKnownPiCache.clear()
        dabKnownPiCache[name] = resolved
        return resolved
    }

    fun forDab(serviceId: Long, name: String): Bitmap? {
        val pi = (serviceId and 0xFFFFL).toInt()
        if (pi > 0) forPi(pi)?.let { return it }
        val known = resolveKnownDabPi(name)
        if (known > 0) forPi(known)?.let { return it }
        return null
    }

    /**
     * Resolves the best PI candidate for a DAB+ service:
     * tests the service's own 16-bit `sidPi` FIRST (correct across all countries), and only falls back
     * to the curated French brand table (`FmLogoBrands.knownPi`) if `sidPi` is absent or returns 404.
     */
    fun requestDabLogo(serviceId: Long, name: String, countryCode: String) {
        val sidPi = (serviceId and 0xFFFFL).toInt()
        val known = resolveKnownDabPi(name).takeIf { it > 0 }
        if (sidPi > 0) {
            requestLogo(sidPi, countryCode, fallbackPi = known?.takeIf { it != sidPi })
        } else if (known != null) {
            requestLogo(known, countryCode)
        }
    }

    fun hasLogo(khz: Int, pi: Int): Boolean {
        val code = if (pi > 0) pi else piByFreq[khz] ?: return false
        val hex = FmLogoBrands.piHex(code)
        return memory.get(hex) != null || fileIndex.containsKey(hex)
    }

    /** Non-blocking RAM lookup; schedules async disk decode on the background I/O thread if cached on disk. */
    fun forPi(pi: Int): Bitmap? {
        if (pi <= 0) return null
        val hex = FmLogoBrands.piHex(pi)
        memory.get(hex)?.let { if (!it.isRecycled) return it }
        if (hex in negativeMem) return null
        val f = fileIndex[hex] ?: return null
        if (decoding.add(hex)) {
            io.execute {
                try {
                    val bmp = decodeFile(f)
                    if (bmp != null) {
                        memory.put(hex, bmp)
                        stamp = System.currentTimeMillis()
                        onUpdated?.invoke()
                    } else {
                        negativeMem.add(hex)
                    }
                } catch (_: Throwable) {
                    negativeMem.add(hex)
                } finally {
                    decoding.remove(hex)
                }
            }
        }
        return null
    }

    /** Queues an asynchronous fetch for [pi] in the current reception country if enabled. */
    fun requestLogo(pi: Int, countryCode: String, fallbackPi: Int? = null) {
        if (pi <= 0) return
        val cc = countryCode.trim().uppercase(Locale.ROOT)
        if (cc.length != 2) return
        if (!Prefs(appContext).fmLogosDownload) return
        val hex = FmLogoBrands.piHex(pi)
        val cacheKey = "${cc}_$hex"
        val now = System.currentTimeMillis()
        val miss = missedAt[cacheKey]
        if (miss != null && now - miss < RETRY_MISS_MS) {
            if (fallbackPi != null && fallbackPi > 0 && fallbackPi != pi) requestLogo(fallbackPi, cc)
            return
        }
        if (!inFlight.add(cacheKey)) return
        io.execute {
            try {
                val existing = findCacheFile(hex, cc)
                if (existing != null) {
                    putFileIndex(hex, existing)
                    negativeMem.remove(hex)
                    if (System.currentTimeMillis() - existing.lastModified() < REVALIDATE_MS) {
                        if (memory.get(hex) == null) {
                            decodeFile(existing)?.let { bmp ->
                                memory.put(hex, bmp)
                                stamp = System.currentTimeMillis()
                                onUpdated?.invoke()
                            }
                        }
                        return@execute
                    }
                }
                val res = DataUsage.tag(DataUsage.Use.MG4RADIO) { fetch(cc, hex) }
                if (res.bitmap != null) {
                    memory.put(hex, res.bitmap)
                    negativeMem.remove(hex)
                    File(cacheDir, "${cc}_$hex.png").takeIf { it.isFile }?.let { putFileIndex(hex, it) }
                    stamp = System.currentTimeMillis()
                    trimCache()
                    onUpdated?.invoke()
                } else if (res.notFound) {
                    missedAt[cacheKey] = System.currentTimeMillis()
                    if (fallbackPi != null && fallbackPi > 0 && fallbackPi != pi) {
                        requestLogo(fallbackPi, cc)
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "fetch $cc/$hex: ${t.message}")
            } finally {
                inFlight.remove(cacheKey)
            }
        }
    }

    fun cacheStats(): Pair<Int, Long> {
        val files = cacheDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: emptyList()
        return files.size to files.sumOf { it.length() }
    }

    fun clearCache() {
        memory.evictAll()
        synchronized(indexLock) { fileIndex = emptyMap() }
        negativeMem.clear()
        missedAt.clear()
        resetSeq++
        stamp = System.currentTimeMillis()
        onUpdated?.invoke()
        io.execute {
            cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
            synchronized(indexLock) { fileIndex = emptyMap() }
        }
    }

    private fun findCacheFile(hex: String, cc: String?): File? {
        if (cc != null && cc.length == 2) {
            for (ext in EXTS) {
                val f = File(cacheDir, "${cc}_$hex$ext")
                if (f.isFile && f.length() > 0) return f
            }
        }
        val files = cacheDir.listFiles() ?: return null
        for (ext in EXTS) {
            val plain = File(cacheDir, "$hex$ext")
            if (plain.isFile && plain.length() > 0) return plain
        }
        return files.firstOrNull { f ->
            f.isFile && f.length() > 0 && !f.name.endsWith(".tmp") &&
                EXTS.any { f.name.endsWith("_$hex$it", ignoreCase = true) }
        }
    }

    private class FetchResult(val bitmap: Bitmap?, val notFound: Boolean)

    private fun fetch(cc: String, hex: String): FetchResult {
        var allNotFound = true
        for (ext in EXTS) {
            val url = "${fmdxDir(cc)}$hex$ext"
            val (bytes, status) = httpGet(url)
            if (bytes == null) {
                if (status != 404 && status != 410 && status != 403) allNotFound = false
                continue
            }
            val bmp = decodeBytes(bytes, ext) ?: continue
            val normalized = square(bmp, LOGO_TARGET_PX)
            if (normalized !== bmp) bmp.recycle()
            try {
                // Save atomically as PNG so SVGs are never re-parsed on every launch.
                val out = File(cacheDir, "${cc}_$hex.png")
                val tmp = File(cacheDir, "${cc}_$hex.png.tmp")
                FileOutputStream(tmp).use { fos ->
                    normalized.compress(Bitmap.CompressFormat.PNG, 100, fos)
                }
                if (tmp.renameTo(out)) {
                    for (oldExt in EXTS) {
                        if (oldExt != ".png") File(cacheDir, "${cc}_$hex$oldExt").takeIf { it.exists() }?.delete()
                    }
                } else {
                    tmp.delete()
                }
            } catch (_: Exception) {}
            return FetchResult(normalized, false)
        }
        return FetchResult(null, allNotFound)
    }

    private fun httpGet(urlStr: String): Pair<ByteArray?, Int> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "MG4Dash-Radio")
            }
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) return null to code
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_DOWNLOAD_BYTES) return null to code
                    out.write(buf, 0, n)
                }
                out.toByteArray() to code
            }
        } catch (_: Throwable) {
            null to -1
        } finally {
            conn?.disconnect()
        }
    }

    private fun decodeFile(f: File): Bitmap? = try {
        val bytes = f.readBytes()
        val ext = if (f.name.endsWith(".svg", ignoreCase = true)) ".svg" else ".png"
        val bmp = decodeBytes(bytes, ext) ?: return null
        if (bmp.width > LOGO_TARGET_PX || bmp.height > LOGO_TARGET_PX) {
            val scaled = square(bmp, LOGO_TARGET_PX)
            if (scaled !== bmp) bmp.recycle()
            scaled
        } else bmp
    } catch (_: Throwable) {
        null
    }

    private fun decodeBytes(bytes: ByteArray, ext: String): Bitmap? = try {
        if (ext == ".svg") {
            SvgRenderer.render(bytes, LOGO_TARGET_PX)
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > LOGO_TARGET_PX * 2 || bounds.outHeight / sample > LOGO_TARGET_PX * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }
    } catch (_: Throwable) {
        null
    }

    private fun square(src: Bitmap, maxSide: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxSide && h <= maxSide && w == h) return src
        val k = minOf(maxSide.toFloat() / maxOf(1, w), maxSide.toFloat() / maxOf(1, h), 1f)
        val dw = maxOf(1, Math.round(w * k))
        val dh = maxOf(1, Math.round(h * k))
        val side = maxOf(dw, dh).coerceAtMost(maxSide)
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val left = (side - dw) / 2f
        val top = (side - dh) / 2f
        c.drawBitmap(src, null, android.graphics.RectF(left, top, left + dw, top + dh), null)
        return out
    }

    private fun trimCache() {
        val files = cacheDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_CACHE_BYTES) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= MAX_CACHE_BYTES) break
            val len = f.length()
            if (f.delete()) {
                total -= len
                hexFromFileName(f.name)?.let { removeFileIndexIfSame(it, f) }
            }
        }
    }
}
