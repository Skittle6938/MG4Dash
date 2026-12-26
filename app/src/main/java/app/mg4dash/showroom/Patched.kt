package app.mg4dash.showroom

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import org.json.JSONObject

/**
 * The showroom pictures shipped as another picture plus a patch (09/12, size pass, scripts/showroom_patches.py):
 * the right-hand drive's cabin is the left-hand drive's mirrored but for its dashboard, the spoiler variant is the
 * plain one but for the spoiler. showroom/patches.json says, per picture, its base, whether it is mirrored and where its
 * patch goes; the others are read as they are. A lossless picture (data: 3D positions, normals) is rebuilt bit for bit.
 */
object Patched {
    private const val DIR = "showroom/"

    /** [rows]: only the base's first rows (0: all of it). */
    internal data class Entry(val base: String, val mirror: Boolean, val patch: String?, val x: Int, val y: Int, val rows: Int = 0)

    @Volatile private var table: Map<String, Entry>? = null
    @Volatile private var files: Set<String>? = null

    internal fun table(context: Context): Map<String, Entry> = table ?: synchronized(this) {
        table ?: try {
            val j = JSONObject(context.assets.open(DIR + "patches.json").bufferedReader().use { it.readText() })
            j.keys().asSequence().associateWith { k ->
                val e = j.getJSONObject(k)
                Entry(e.getString("base"), e.optBoolean("mirror"), e.optString("patch").takeIf { it.isNotEmpty() }, e.optInt("x"), e.optInt("y"), e.optInt("rows"))
            }
        } catch (_: java.io.FileNotFoundException) { emptyMap() }.also { table = it }
    }

    /** Whether the showroom has [name] (as a file, or rebuilt from its base). */
    fun exists(context: Context, name: String): Boolean {
        if (name in table(context)) return true
        val list = files ?: synchronized(this) {
            files ?: (context.assets.list(DIR.trimEnd('/'))?.toSet() ?: emptySet()).also { files = it }
        }
        return name in list
    }

    /** [name] decoded with [opts] as if it were a file of its own; null when it cannot be read. */
    fun decode(context: Context, name: String, opts: BitmapFactory.Options? = null): Bitmap? {
        val e = table(context)[name] ?: return context.assets.open(DIR + name).use { BitmapFactory.decodeStream(it, null, opts) }
        val o = BitmapFactory.Options().apply {
            inPreferredConfig = opts?.inPreferredConfig ?: Bitmap.Config.ARGB_8888
            inPremultiplied = opts?.inPremultiplied ?: true
            inScaled = opts?.inScaled ?: true
            inMutable = true
        }
        var b = (if (e.rows > 0) top(context, e.base, e.rows, o) else decode(context, e.base, o)) ?: return null
        if (!b.isMutable) b = b.copy(b.config, true).also { b.recycle() }
        if (e.mirror) mirror(b)
        e.patch?.let { p ->
            val patch = context.assets.open(DIR + p).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
                inPreferredConfig = o.inPreferredConfig; inPremultiplied = o.inPremultiplied; inScaled = o.inScaled
            }) } ?: return b
            place(b, patch, e.x, e.y)
            patch.recycle()
        }
        return b
    }

    /** The first [rows] rows of the file [name] only (the rest is never decoded). */
    private fun top(context: Context, name: String, rows: Int, o: BitmapFactory.Options): Bitmap? =
        context.assets.open(DIR + name).use { s ->
            @Suppress("DEPRECATION")
            val d = android.graphics.BitmapRegionDecoder.newInstance(s, false) ?: return@use null
            try { d.decodeRegion(android.graphics.Rect(0, 0, d.width, rows.coerceAtMost(d.height)), o) } finally { d.recycle() }
        }

    /** Left and right swapped, row by row (no second picture in memory). */
    internal fun mirror(b: Bitmap) {
        val w = b.width
        val row = IntArray(w)
        for (y in 0 until b.height) {
            b.getPixels(row, 0, w, 0, y, w, 1)
            row.reverse()
            b.setPixels(row, 0, w, 0, y, w, 1)
        }
    }

    /** [patch] put in place over [b] at ([x], [y]), replacing its pixels (not blended). */
    private fun place(b: Bitmap, patch: Bitmap, x: Int, y: Int) {
        if (b.isPremultiplied) {
            Canvas(b).drawBitmap(patch, x.toFloat(), y.toFloat(), Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) })
        } else {
            // Not premultiplied (the data pictures): copied as they are, a canvas cannot draw there
            val px = IntArray(patch.width * patch.height)
            patch.getPixels(px, 0, patch.width, 0, 0, patch.width, patch.height)
            b.setPixels(px, 0, patch.width, x, y, patch.width, patch.height)
        }
    }
}
