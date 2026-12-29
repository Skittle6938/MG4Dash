package app.mg4dash.system

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import org.json.JSONObject
import java.io.File

/**
 * Pictures of the driver's own (03/12, branch images-fond): one for the startup screen, one for home in the dark look
 * and one in the light look, chosen among the pictures of the USB stick. Each is copied into MG4Dash, cropped to the
 * screen's shape and size (filling it, centred, never stretched), and follows the profile. A picture no profile uses any
 * more is deleted. The startup screen shows before the car's unlock, when the settings cannot be read yet: the last
 * profile's picture is named in a file of the storage readable then ([SPLASH_NOW]), with the pictures themselves.
 */
object Backgrounds {
    private const val TAG = "Backgrounds"
    enum class Kind(val key: String) { SPLASH("bg_splash"), HOME_DARK("bg_home_dark"), HOME_LIGHT("bg_home_light") }
    /** The widgets' background opacity (%) over a home picture. */
    const val KEY_OPACITY = "bg_opacity"
    const val OPACITY_DEFAULT = 50
    val OPACITIES = listOf(0, 25, 50, 75, 100)
    /** The picture of the startup screen, for the boot: its file's name, or nothing. */
    private const val SPLASH_NOW = "splash_now"
    private val IMAGE = Regex(""".+\.(jpe?g|png|webp)$""", RegexOption.IGNORE_CASE)
    /** A stick's file bigger than this is not a picture to read (a film, an archive renamed). */
    const val SOURCE_MAX = 40L * 1024 * 1024

    /** The pictures kept, in the storage readable before the unlock (the startup screen). */
    fun dir(c: Context): File = File(c.createDeviceProtectedStorageContext().filesDir, "backgrounds")

    private fun prefs(c: Context) = Prefs(c).raw

    /** The screen's real size in pixels, landscape (1920 × 720 on the car). */
    fun screen(c: Context): Pair<Int, Int> {
        val p = android.graphics.Point()
        @Suppress("DEPRECATION")
        (c.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealSize(p)
        return maxOf(p.x, p.y) to minOf(p.x, p.y)
    }

    /** The picture chosen for [kind] in the current profile, if it is there. */
    fun file(c: Context, kind: Kind): File? = prefs(c).getString(kind.key, null)?.takeIf { it.isNotEmpty() }
        ?.let { File(dir(c), it) }?.takeIf { it.isFile }

    /** Home's picture for the [light] or dark look. */
    fun home(c: Context, light: Boolean): File? = file(c, if (light) Kind.HOME_LIGHT else Kind.HOME_DARK)

    fun opacity(c: Context): Int = prefs(c).getInt(KEY_OPACITY, OPACITY_DEFAULT).coerceIn(0, 100)
    fun setOpacity(c: Context, pct: Int) { prefs(c).edit().putInt(KEY_OPACITY, pct.coerceIn(0, 100)).apply() }

    /**
     * The pictures of the stick (its root and its MG4Dash folder), and of Download/MG4Dash in the car's memory (where
     * a refused stick's files go), by name, each once.
     */
    fun onStick(c: Context): List<File> = (UsbExport.readDirs(c) + listOfNotNull(UsbExport.internalDir())).flatMap { d ->
        d.listFiles { f -> f.isFile && IMAGE.matches(f.name) && f.length() in 1..SOURCE_MAX && !f.name.startsWith(".") }?.toList().orEmpty()
    }.distinctBy { it.name to it.length() }.sortedBy { it.name.lowercase() }

    // ── Choosing ──

    /**
     * [src] made [kind]'s picture of the current profile: cropped to the screen and copied. Off the main thread.
     * False if it cannot be read as a picture.
     */
    fun choose(c: Context, kind: Kind, src: File): Boolean {
        val (w, h) = screen(c)
        val bmp = cover(src, w, h) ?: return false.also { Log.w(TAG, "${src.name}: not a picture") }
        val d = dir(c).apply { mkdirs() }
        val f = File(d, "${kind.name.lowercase()}_${System.currentTimeMillis()}.jpg")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
        prefs(c).edit().putString(kind.key, f.name).commit()
        Log.i(TAG, "${kind.key}: ${src.name} → ${f.name} (${w}x$h, ${f.length() / 1024} KB)")
        tidy(c)
        return true
    }

    /** [kind] back to MG4Dash's own (the logo, the plain colours): its picture deleted when no profile uses it. */
    fun clear(c: Context, kind: Kind) {
        prefs(c).edit().remove(kind.key).commit()
        Log.i(TAG, "${kind.key}: MG4Dash's own")
        tidy(c)
    }

    /** After a choice, a profile switch or a restore: the startup screen's file named, the unused pictures deleted. */
    fun tidy(c: Context) {
        try {
            val d = dir(c).apply { mkdirs() }
            FileWrites.write(File(d, SPLASH_NOW), prefs(c).getString(Kind.SPLASH.key, null) ?: "")
            val used = used(c)
            d.listFiles()?.filter { it.isFile && it.name != SPLASH_NOW && it.name !in used }?.forEach {
                if (it.delete()) Log.i(TAG, "deleted ${it.name}: no profile uses it")
            }
        } catch (e: Exception) { Log.w(TAG, "tidy: ${e.message}") }
    }

    /**
     * The pictures' names in the settings and in every profile's own copy of them; not the copy of the profile shown
     * (its settings are the live ones, the copy only rewritten at the next switch), unless its settings are pending.
     */
    internal fun used(c: Context): Set<String> {
        val keys = Kind.entries.map { it.key }
        val out = keys.mapNotNull { prefs(c).getString(it, null) }.toMutableSet()
        // The copies are read by Profiles, which keeps its own keys
        Profiles.savedCopies(c).forEach { out += namesIn(it, keys) }
        return out.filter { it.isNotEmpty() }.toSet()
    }

    /** The values of [keys] in a profile's copy of its settings ({key: [type, value]}). */
    internal fun namesIn(data: String, keys: List<String>): List<String> = try {
        val j = JSONObject(data)
        keys.mapNotNull { k -> j.optJSONArray(k)?.optString(1)?.takeIf { it.isNotEmpty() } }
    } catch (_: Exception) { emptyList() }

    // ── The startup screen ──

    /** The startup screen's picture, readable before the unlock: the last profile's, if any. */
    fun splash(c: Context): File? = try {
        val d = dir(c)
        File(d, SPLASH_NOW).takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }?.let { File(d, it) }?.takeIf { it.isFile }
    } catch (_: Exception) { null }

    // ── Pictures ──

    /**
     * [src] filling [w] × [h]: scaled to cover it, centred, what is beyond cut, never stretched. Read at a lower
     * resolution when much bigger (a photo of 6000 px).
     */
    internal fun cover(src: File, w: Int, h: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.absolutePath, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= w && o.outHeight / (sample * 2) >= h) sample *= 2
        val full = BitmapFactory.decodeFile(src.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(full, crop(full.width, full.height, w, h), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        full.recycle()
        return out
    }

    /** The part of a [sw] × [sh] picture that fills a [w] × [h] frame: the frame's shape, centred. */
    internal fun crop(sw: Int, sh: Int, w: Int, h: Int): Rect =
        if (sw.toLong() * h > sh.toLong() * w) {
            val cw = (sh.toLong() * w / h).toInt(); val x = (sw - cw) / 2
            Rect(x, 0, x + cw, sh)
        } else {
            val ch = (sw.toLong() * h / w).toInt(); val y = (sh - ch) / 2
            Rect(0, y, sw, y + ch)
        }

    /** A picture filling whatever it is drawn on, centred, never stretched (home's background). */
    class Cover(private val bmp: Bitmap) : Drawable() {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val srcRect = Rect()
        override fun draw(c: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val sw = bmp.width; val sh = bmp.height; val w = b.width(); val h = b.height()
            if (sw.toLong() * h > sh.toLong() * w) {
                val cw = (sh.toLong() * w / h).toInt(); val x = (sw - cw) / 2
                srcRect.set(x, 0, x + cw, sh)
            } else {
                val ch = (sw.toLong() * h / w).toInt(); val y = (sh - ch) / 2
                srcRect.set(0, y, sw, y + ch)
            }
            c.drawBitmap(bmp, srcRect, b, paint)
        }
        override fun setAlpha(a: Int) { paint.alpha = a }
        override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
        @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.OPAQUE
    }

    private var cachedHomePath: String? = null
    private var cachedHomeMtime = -1L
    private var cachedHomeBmp: Bitmap? = null

    /** Home's background for the look shown, or null (the theme's colours). Cached in memory across Activity recreates. */
    fun homeDrawable(c: Context, light: Boolean): Drawable? = home(c, light)?.let { f ->
        val path = f.absolutePath
        val mtime = f.lastModified()
        val cached = synchronized(this) {
            if (cachedHomePath == path && cachedHomeMtime == mtime && cachedHomeBmp?.isRecycled == false) cachedHomeBmp else null
        }
        val bmp = cached ?: BitmapFactory.decodeFile(path)?.also {
            synchronized(this) { cachedHomePath = path; cachedHomeMtime = mtime; cachedHomeBmp = it }
        }
        bmp?.let { Cover(it) }
    }

    // ── The settings backup ──

    /** Every picture a profile uses, for the backup: name → bytes. */
    fun forBackup(c: Context): Map<String, ByteArray> = used(c).mapNotNull { n ->
        File(dir(c), n).takeIf { it.isFile }?.let { n to it.readBytes() }
    }.toMap()

    /** Pictures of a backup put back (a name of ours only), before its settings. */
    fun restore(c: Context, files: Map<String, ByteArray>) {
        val d = dir(c).apply { mkdirs() }
        files.forEach { (n, bytes) ->
            if (!Regex("""^[a-z_]+_\d+\.jpg$""").matches(n)) return@forEach
            try { File(d, n).writeBytes(bytes) } catch (e: Exception) { Log.w(TAG, "restore $n: ${e.message}") }
        }
    }
}
