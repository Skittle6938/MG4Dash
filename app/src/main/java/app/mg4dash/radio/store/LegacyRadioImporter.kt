package app.mg4dash.radio.store

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Xml
import app.mg4dash.radio.model.DabStation
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RadioStation
import app.mg4dash.system.Log
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileInputStream

/**
 * Best-effort one-shot importer from the legacy standalone `com.saicmotor.radio` / MG4Radio data
 * directory (accessible on the car because both apps share `android.uid.system`).
 * Imports SQLite tables, SharedPreferences, and cached FM logos once.
 */
object LegacyRadioImporter {
    private const val TAG = "RadioImport"
    private const val LEGACY_DATA = "/data/data/com.saicmotor.radio"

    data class Report(
        val imported: Boolean,
        val analogFavorites: Int = 0,
        val dabFavorites: Int = 0,
        val preScanned: Int = 0,
        val dabStations: Int = 0,
        val dabLogos: Int = 0,
        val prefsKeys: Int = 0,
        val fmLogosCopied: Int = 0,
    )

    fun importIfNeeded(context: Context, store: RadioStore, legacyDir: File = File(LEGACY_DATA)): Report {
        if (store.legacyMigrated) return Report(false)
        val report = importFrom(context, store, legacyDir)
        store.legacyMigrated = true
        return report
    }

    internal fun importFrom(context: Context, store: RadioStore, legacyDir: File): Report {
        if (!legacyDir.exists() || !legacyDir.canRead()) {
            Log.i(TAG, "legacy dir unavailable (${legacyDir.path})")
            return Report(false)
        }
        var analogFavs = 0
        var dabFavs = 0
        var preScanned = 0
        var dabStations = 0
        var dabLogos = 0
        var prefsCount = 0
        var fmLogos = 0

        val dbFile = File(legacyDir, "databases/RadioDatabase")
        if (dbFile.isFile && dbFile.canRead()) {
            var db: SQLiteDatabase? = null
            try {
                db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                // Analog favorites
                if (tableExists(db, "favorite_table")) {
                    db.rawQuery("SELECT channel_number, sub_channel, band, program_service FROM favorite_table", null).use { c ->
                        while (c.moveToNext()) {
                            store.addFavorite(RadioStation(c.getInt(0), c.getInt(1), c.getInt(2), c.getString(3).orEmpty()))
                            analogFavs++
                        }
                    }
                }
                // Pre-scanned FM/AM
                if (tableExists(db, "pre_scanned_table")) {
                    val fm = ArrayList<RadioStation>()
                    val am = ArrayList<RadioStation>()
                    db.rawQuery("SELECT channel_number, sub_channel, band, program_service FROM pre_scanned_table", null).use { c ->
                        while (c.moveToNext()) {
                            val st = RadioStation(c.getInt(0), c.getInt(1), c.getInt(2), c.getString(3).orEmpty())
                            if (st.band == RadioBands.AM) am.add(st) else fm.add(st)
                            preScanned++
                        }
                    }
                    if (fm.isNotEmpty()) store.replacePreScanned(RadioBands.FM, fm)
                    if (am.isNotEmpty()) store.replacePreScanned(RadioBands.AM, am)
                }
                // DAB favorites
                if (tableExists(db, "dab_favorite_list_table")) {
                    db.rawQuery("SELECT pty, service_name, ensemble_name, ensemble_id, frequency_index, frequency_channel, type, service_id FROM dab_favorite_list_table", null).use { c ->
                        while (c.moveToNext()) {
                            store.addDabFavorite(
                                DabStation(c.getInt(0), c.getString(1).orEmpty(), c.getLong(7), c.getString(2).orEmpty(), c.getInt(3), c.getInt(4), c.getInt(6), c.getInt(5))
                            )
                            dabFavs++
                        }
                    }
                }
                // DAB station list
                if (tableExists(db, "dab_station_list_table")) {
                    val list = ArrayList<DabStation>()
                    db.rawQuery("SELECT pty, service_name, ensemble_name, ensemble_id, frequency_index, frequency_channel, type, service_id FROM dab_station_list_table", null).use { c ->
                        while (c.moveToNext()) {
                            list.add(DabStation(c.getInt(0), c.getString(1).orEmpty(), c.getLong(7), c.getString(2).orEmpty(), c.getInt(3), c.getInt(4), c.getInt(6), c.getInt(5)))
                        }
                    }
                    if (list.isNotEmpty()) {
                        store.replaceDabStations(list)
                        dabStations = list.size
                    }
                }
                // Current DAB station
                if (tableExists(db, "dab_current_station_table")) {
                    db.rawQuery("SELECT pty, service_name, ensemble_name, ensemble_id, frequency_index, frequency_channel, type, service_id FROM dab_current_station_table LIMIT 1", null).use { c ->
                        if (c.moveToFirst()) {
                            store.setCurrentDab(
                                DabStation(c.getInt(0), c.getString(1).orEmpty(), c.getLong(7), c.getString(2).orEmpty(), c.getInt(3), c.getInt(4), c.getInt(6), c.getInt(5))
                            )
                        }
                    }
                }
                // DAB logos
                if (tableExists(db, "dab_logo_info_list_table")) {
                    db.rawQuery("SELECT logo_service_id, logo_ensemble_id, logo_buffer FROM dab_logo_info_list_table", null).use { c ->
                        while (c.moveToNext()) {
                            val blob = c.getBlob(2)
                            if (blob != null && blob.isNotEmpty()) {
                                store.saveDabLogo(c.getLong(0), c.getInt(1), blob)
                                dabLogos++
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "legacy DB import failed: ${e.message}")
            } finally {
                try { db?.close() } catch (_: Exception) {}
            }
        }

        // SharedPreferences: RadioStorage + radio_dash
        val spDir = File(legacyDir, "shared_prefs")
        val storageXml = File(spDir, "com.saicmotor.radio.RadioStorage.xml")
        if (storageXml.isFile && storageXml.canRead()) {
            val map = parseSharedPrefsXml(storageXml)
            (map["radio_band"] as? Int)?.let { store.band = it; prefsCount++ }
            (map["radio_channel_fm"] as? Int)?.let { if (it > 0) { store.fmChannelKhz = it; prefsCount++ } }
            (map["radio_channel_am"] as? Int)?.let { if (it > 0) { store.amChannelKhz = it; prefsCount++ } }
        }
        val dashXml = File(spDir, "radio_dash.xml")
        if (dashXml.isFile && dashXml.canRead()) {
            val map = parseSharedPrefsXml(dashXml)
            val ed = store.prefs.edit()
            for ((k, v) in map) {
                when (v) {
                    is Boolean -> {
                        if (k == "rd_fav_only") store.favOnly = v else ed.putBoolean(k, v)
                        prefsCount++
                    }
                    is Int -> { ed.putInt(k, v); prefsCount++ }
                    is Long -> { ed.putLong(k, v); prefsCount++ }
                    is String -> {
                        if (k.startsWith("rd_fm_name_") || k.startsWith("rd_am_name_") ||
                            k.startsWith("rd_fav_order_") || k.startsWith("rd_fav_dab_") ||
                            k.startsWith("rd_fm_pi") || k.startsWith("rd_pi_")) {
                            ed.putString(k, v)
                            prefsCount++
                        }
                    }
                }
            }
            ed.apply()
        }

        // FM logo cache files (if present)
        val srcLogos = File(legacyDir, "cache/fm_logos")
        val dstLogos = File(context.cacheDir, "fm_logos")
        if (srcLogos.isDirectory && srcLogos.canRead()) {
            dstLogos.mkdirs()
            srcLogos.listFiles()?.forEach { f ->
                if (f.isFile && f.canRead()) {
                    try {
                        val out = File(dstLogos, f.name)
                        if (!out.exists()) {
                            f.copyTo(out, overwrite = false)
                            fmLogos++
                        }
                    } catch (_: Exception) {}
                }
            }
        }

        val r = Report(true, analogFavs, dabFavs, preScanned, dabStations, dabLogos, prefsCount, fmLogos)
        Log.i(TAG, "legacy import done: $r")
        return r
    }

    private fun tableExists(db: SQLiteDatabase, name: String): Boolean =
        db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name))
            .use { it.moveToFirst() }

    /** Minimal parser for Android SharedPreferences XML files. */
    internal fun parseSharedPrefsXml(file: File): Map<String, Any> {
        val out = HashMap<String, Any>()
        try {
            FileInputStream(file).use { fis ->
                val p = Xml.newPullParser()
                p.setInput(fis, "UTF-8")
                var ev = p.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG) {
                        val name = p.getAttributeValue(null, "name")
                        if (name != null) {
                            when (p.name) {
                                "boolean" -> p.getAttributeValue(null, "value")?.let { out[name] = it.toBoolean() }
                                "int" -> p.getAttributeValue(null, "value")?.toIntOrNull()?.let { out[name] = it }
                                "long" -> p.getAttributeValue(null, "value")?.toLongOrNull()?.let { out[name] = it }
                                "string" -> {
                                    val txt = p.nextText()
                                    if (txt != null) out[name] = txt
                                }
                            }
                        }
                    }
                    ev = p.next()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "parse prefs ${file.name}: ${e.message}")
        }
        return out
    }
}
