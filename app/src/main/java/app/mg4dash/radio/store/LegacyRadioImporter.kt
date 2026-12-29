package app.mg4dash.radio.store

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Xml
import app.mg4dash.radio.core.ClusterOverlay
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

    @Synchronized
    fun importIfNeeded(context: Context, store: RadioStore, legacyDir: File = File(LEGACY_DATA)): Report {
        if (store.legacyMigrated) return Report(false)
        val report = importFrom(context, store, legacyDir)
        if (report.imported) store.legacyMigrated = true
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

        var dbError = false
        val dbFile = File(legacyDir, "databases/RadioDatabase")
        if (dbFile.isFile && dbFile.canRead()) {
            var db: SQLiteDatabase? = null
            try {
                db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                // Analog favorites
                if (tableExists(db, "favorite_table")) {
                    db.rawQuery("SELECT channel_number, sub_channel, band, program_service FROM favorite_table", null).use { c ->
                        while (c.moveToNext()) {
                            val khz = c.getInt(0)
                            val band = c.getInt(2)
                            if (khz > 0 && khz != 255 && band != 255) {
                                store.addFavorite(RadioStation(khz, c.getInt(1), band, c.getString(3).orEmpty()))
                                analogFavs++
                            }
                        }
                    }
                }
                // Pre-scanned FM/AM
                if (tableExists(db, "pre_scanned_table")) {
                    val fm = ArrayList<RadioStation>()
                    val am = ArrayList<RadioStation>()
                    db.rawQuery("SELECT channel_number, sub_channel, band, program_service FROM pre_scanned_table", null).use { c ->
                        while (c.moveToNext()) {
                            val khz = c.getInt(0)
                            val band = c.getInt(2)
                            if (khz <= 0 || khz == 255 || band == 255) continue
                            val st = RadioStation(khz, c.getInt(1), band, c.getString(3).orEmpty())
                            if (st.band == RadioBands.AM) am.add(st) else fm.add(st)
                            preScanned++
                        }
                    }
                    if (fm.isNotEmpty()) store.replacePreScanned(RadioBands.FM, fm)
                    if (am.isNotEmpty()) store.replacePreScanned(RadioBands.AM, am)
                }
                // DAB favorites
                if (tableExists(db, "dab_favorite_list_table")) {
                    db.rawQuery("SELECT pty, service_name, ensemble_name, ensemble_id, frequency_index, frequency_channel, type, service_id FROM dab_favorite_list_table WHERE service_id > 0 AND type != 0", null).use { c ->
                        while (c.moveToNext()) {
                            store.addDabFavorite(
                                DabStation(c.getInt(0), c.getString(1).orEmpty(), c.getLong(7), c.getString(2).orEmpty(), c.getInt(3), c.getInt(4), c.getInt(6), c.getInt(5))
                            )
                            dabFavs++
                        }
                    }
                }
                // DAB station list (filter out SAIC ensemble header rows: service_id = -1, type = 0)
                if (tableExists(db, "dab_station_list_table")) {
                    val list = ArrayList<DabStation>()
                    db.rawQuery("SELECT pty, service_name, ensemble_name, ensemble_id, frequency_index, frequency_channel, type, service_id FROM dab_station_list_table WHERE service_id > 0 AND type != 0", null).use { c ->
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
                dbError = true
                Log.w(TAG, "legacy DB import failed: ${e.message}")
            } finally {
                try { db?.close() } catch (_: Exception) {}
            }
        }

        // SharedPreferences: RadioStorage + RADIO_RDS_INFO + radio_dash
        val spDir = File(legacyDir, "shared_prefs")
        val storageXml = File(spDir, "com.saicmotor.radio.RadioStorage.xml")
        if (storageXml.isFile && storageXml.canRead()) {
            val map = parseSharedPrefsXml(storageXml)
            (map["radio_band"] as? Int)?.let { b ->
                if (b in setOf(RadioBands.AM, RadioBands.FM, RadioBands.DAB)) { store.band = b; prefsCount++ }
            }
            (map["radio_channel_fm"] as? Int)?.let { khz ->
                if (khz in 64_000..108_000) { store.fmChannelKhz = khz; prefsCount++ }
            }
            (map["radio_channel_am"] as? Int)?.let { khz ->
                if (khz in 520..1_710) { store.amChannelKhz = khz; prefsCount++ }
            }
        }
        val rdsXml = File(spDir, "RADIO_RDS_INFO.xml")
        if (rdsXml.isFile && rdsXml.canRead()) {
            val map = parseSharedPrefsXml(rdsXml)
            (map["RDS_CONFIG_INFO"] as? Int)?.let { if (it >= 0) { store.rdsConfig = it; prefsCount++ } }
            (map["DAB_ANNOUNCEMENT_INFO"] as? Int)?.let { if (it >= 0) { store.dabAnnouncements = it; prefsCount++ } }
        }
        val dashXml = File(spDir, "radio_dash.xml")
        if (dashXml.isFile && dashXml.canRead()) {
            val map = parseSharedPrefsXml(dashXml)
            val ed = store.prefs.edit()
            for ((k, v) in map) {
                if (k.contains("cluster", ignoreCase = true)) continue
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

        // FM logo files (MG4Radio stores them in files/fm_logos/<CC>_<PI>.png + index)
        val srcLogos = File(legacyDir, "files/fm_logos").takeIf { it.isDirectory && it.canRead() }
            ?: File(legacyDir, "cache/fm_logos")
        val dstLogos = File(context.filesDir, "fm_logos")
        if (srcLogos.isDirectory && srcLogos.canRead()) {
            dstLogos.mkdirs()
            val piEntries = ArrayList<String>()
            val indexFile = File(srcLogos, "index")
            if (indexFile.isFile && indexFile.canRead()) {
                try {
                    indexFile.readLines().forEach { line ->
                        // Format: "<khz>=<CC>_<PI>" or "<khz> <CC>_<PI>"
                        val sep = if ('=' in line) '=' else if (':' in line) ':' else ' '
                        val parts = line.split(sep, limit = 2)
                        if (parts.size == 2) {
                            val khz = parts[0].trim().toIntOrNull()
                            val piHex = parts[1].trim().substringAfterLast('_').uppercase()
                            if (khz != null && khz > 0 && piHex.length == 4 && piHex.toIntOrNull(16) != null) {
                                piEntries.add("$khz=$piHex")
                            }
                        }
                    }
                    if (piEntries.isNotEmpty()) {
                        store.prefs.edit().putString("rd_fm_pi_map", piEntries.joinToString(",")).apply()
                    }
                } catch (_: Exception) {}
            }
            srcLogos.listFiles()?.forEach { f ->
                if (f.isFile && f.canRead() && (f.name.endsWith(".png", true) || f.name.endsWith(".jpg", true) || f.name.endsWith(".webp", true))) {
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

        if (!dbError) {
            // Keep cluster artwork disabled by default when migrating from MG4Radio
            // (until MG4Control is updated); users can still re-enable it manually in Settings -> Cluster.
            runCatching { ClusterOverlay.setOn(context, false) }
        }

        val r = Report(!dbError, analogFavs, dabFavs, preScanned, dabStations, dabLogos, prefsCount, fmLogos)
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
