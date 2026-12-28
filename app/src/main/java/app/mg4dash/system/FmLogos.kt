package app.mg4dash.system

import android.content.Context
import android.provider.Settings

/**
 * The FM station logos Radio Dash downloads (#210, contract logos-fm/plan-commun.md section 9), Settings.Global:
 * [KEY_DOWNLOAD] "0" / "1" written by MG4Dash when the owner turns the download off or on (only on a change);
 * [KEY_CACHE] "count;bytes" written by Radio Dash; [KEY_CLEAR] the time in ms of a request to clear its cache.
 */
object FmLogos {
    private const val TAG = "FmLogos"
    const val KEY_DOWNLOAD = "mg4dash_fm_logos"
    const val KEY_CACHE = "radiodash_fm_logo_cache"
    const val KEY_CLEAR = "mg4dash_fm_logo_clear"

    /** "count;bytes", both whole and not negative; anything else (absent, damaged) is null. */
    fun parseCache(s: String?): Pair<Int, Long>? {
        val parts = s?.trim()?.split(';') ?: return null
        if (parts.size != 2) return null
        val n = parts[0].trim().toIntOrNull() ?: return null
        val b = parts[1].trim().toLongOrNull() ?: return null
        return if (n < 0 || b < 0) null else n to b
    }

    fun cache(c: Context): Pair<Int, Long>? =
        app.mg4dash.radio.core.FmLogoStore.get(c).cacheStats().takeIf { it.first > 0 || it.second > 0L }
            ?: parseCache(try { Settings.Global.getString(c.contentResolver, KEY_CACHE) } catch (_: Exception) { null })

    /** The owner's choice; written to Settings.Global only when it changes, never in maintenance mode. */
    fun setDownload(c: Context, on: Boolean, put: (String, String) -> Unit = { k, v -> Settings.Global.putString(c.contentResolver, k, v) }) {
        val p = Prefs(c)
        if (p.fmLogosDownload == on) return
        p.fmLogosDownload = on
        if (Maintenance.blocks(c, TAG)) return
        try { put(KEY_DOWNLOAD, if (on) "1" else "0"); Log.i(TAG, "download ${if (on) "on" else "off"}") } catch (t: Throwable) { Log.w(TAG, "not written: $t") }
    }

    /** Clears the integrated FM logo cache (and writes the key for compatibility). */
    fun clear(c: Context, now: Long = System.currentTimeMillis(), put: (String, String) -> Unit = { k, v -> Settings.Global.putString(c.contentResolver, k, v) }) {
        if (Maintenance.blocks(c, TAG)) return
        runCatching { app.mg4dash.radio.core.FmLogoStore.get(c).clearCache() }
        try { put(KEY_CLEAR, now.toString()); Log.i(TAG, "clear asked") } catch (t: Throwable) { Log.w(TAG, "clear not written: $t") }
    }
}
