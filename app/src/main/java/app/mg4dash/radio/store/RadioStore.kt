package app.mg4dash.radio.store

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.mg4dash.radio.model.DabAnnouncementFlags
import app.mg4dash.radio.model.DabStation
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RadioStation
import app.mg4dash.radio.model.RdsFlags
import app.mg4dash.system.Log

/**
 * Persistent storage for the integrated MG4Dash radio engine:
 * SQLite (`mg4dash_radio.db`) for station lists, favorites, DAB logos and slideshows;
 * SharedPreferences (`mg4dash_radio`) for active band, last tuned stations, custom names,
 * favorite order, RDS/DAB settings, and multi-city follow tables.
 */
class RadioStore(context: Context) {
    private val appContext = context.applicationContext ?: context
    val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val dbHelper = DbHelper(appContext)

    companion object {
        private const val TAG = "RadioStore"
        const val PREFS_NAME = "mg4dash_radio"
        const val DB_NAME = "mg4dash_radio.db"
        private const val DB_VERSION = 1

        private const val KEY_BAND = "band"
        private const val KEY_FM_KHZ = "fm_khz"
        private const val KEY_AM_KHZ = "am_khz"
        private const val KEY_FAV_ONLY = "fav_only"
        private const val KEY_RDS_CONFIG = "rds_config"
        private const val KEY_DAB_ANNOUNCE = "dab_announce"
        private const val KEY_DAB_CURRENT_SID = "dab_cur_sid"
        private const val KEY_DAB_CURRENT_EID = "dab_cur_eid"
        private const val KEY_DAB_CURRENT_IDX = "dab_cur_idx"
        private const val KEY_DAB_CURRENT_CH = "dab_cur_ch"
        private const val KEY_DAB_CURRENT_NAME = "dab_cur_name"
        private const val KEY_DAB_CURRENT_ENS = "dab_cur_ens"
        private const val KEY_DAB_CURRENT_PTY = "dab_cur_pty"
        private const val KEY_DAB_CURRENT_TYPE = "dab_cur_type"

        const val KEY_FM_NAME_PREFIX = "rd_fm_name_"
        const val KEY_FM_CUSTOM_NAME_PREFIX = "rd_fm_custom_"
        const val KEY_AM_NAME_PREFIX = "rd_am_name_"
        const val KEY_FAV_ORDER_PREFIX = "rd_fav_order_"
        const val KEY_FAV_DAB_PREFIX = "rd_fav_dab_"
        const val KEY_FAV_PI_PREFIX = "rd_fav_pi_"
        const val KEY_FAV_AT_PREFIX = "rd_fav_at_"
        const val KEY_FM_HIDDEN = "rd_fm_hidden"
        const val KEY_AM_HIDDEN = "rd_am_hidden"
        const val KEY_LEGACY_MIGRATED = "legacy_migrated"
        const val KEY_PLACEHOLDER_FM_PS = "fm_placeholder_ps"

        @Volatile private var instance: RadioStore? = null

        fun get(context: Context): RadioStore =
            instance ?: synchronized(this) {
                instance ?: RadioStore(context).also { instance = it }
            }

        internal fun resetForTest() {
            synchronized(this) { instance = null }
        }
    }

    var band: Int
        get() = prefs.getInt(KEY_BAND, RadioBands.DAB)
        set(v) { prefs.edit().putInt(KEY_BAND, v).apply() }

    var fmChannelKhz: Int
        get() = prefs.getInt(KEY_FM_KHZ, RadioBands.FM_MIN_KHZ)
        set(v) { if (v > 0) prefs.edit().putInt(KEY_FM_KHZ, v).apply() }

    var amChannelKhz: Int
        get() = prefs.getInt(KEY_AM_KHZ, RadioBands.AM_MIN_KHZ)
        set(v) { if (v > 0) prefs.edit().putInt(KEY_AM_KHZ, v).apply() }

    var favOnly: Boolean
        get() = prefs.getBoolean(KEY_FAV_ONLY, true)
        set(v) { prefs.edit().putBoolean(KEY_FAV_ONLY, v).apply() }

    var rdsConfig: Int
        get() = prefs.getInt(KEY_RDS_CONFIG, RdsFlags.DEFAULT)
        set(v) { prefs.edit().putInt(KEY_RDS_CONFIG, v).apply() }

    var dabAnnouncements: Int
        get() = prefs.getInt(KEY_DAB_ANNOUNCE, DabAnnouncementFlags.DEFAULT)
        set(v) { prefs.edit().putInt(KEY_DAB_ANNOUNCE, v).apply() }

    var legacyMigrated: Boolean
        get() = prefs.getBoolean(KEY_LEGACY_MIGRATED, false)
        set(v) { prefs.edit().putBoolean(KEY_LEGACY_MIGRATED, v).apply() }

    var placeholderFmPs: String?
        get() = prefs.getString(KEY_PLACEHOLDER_FM_PS, null)?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf { it.isNotEmpty() }
        set(v) {
            val clean = v?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf { it.isNotEmpty() }
            val e = prefs.edit()
            if (clean == null) e.remove(KEY_PLACEHOLDER_FM_PS) else e.putString(KEY_PLACEHOLDER_FM_PS, clean)
            e.apply()
        }

    /** Synchronously commits [KEY_LEGACY_MIGRATED] (and flushes any prior prefs writes to disk). */
    fun setLegacyMigratedSync(v: Boolean): Boolean =
        prefs.edit().putBoolean(KEY_LEGACY_MIGRATED, v).commit()

    /** Flushes all pending SharedPreferences edits to disk synchronously. */
    fun flushPrefsSync(): Boolean = prefs.edit().commit()

    fun currentChannel(band: Int): Int = when (band) {
        RadioBands.AM -> amChannelKhz
        else -> fmChannelKhz
    }

    fun setCurrentChannel(band: Int, khz: Int) {
        if (khz <= 0) return
        if (band == RadioBands.AM) amChannelKhz = khz else fmChannelKhz = khz
    }

    fun getCurrentDab(): DabStation? {
        val sid = prefs.getLong(KEY_DAB_CURRENT_SID, 0L)
        if (sid <= 0L) return null
        return DabStation(
            pty = prefs.getInt(KEY_DAB_CURRENT_PTY, 0),
            serviceName = prefs.getString(KEY_DAB_CURRENT_NAME, "").orEmpty(),
            serviceId = sid,
            ensembleName = prefs.getString(KEY_DAB_CURRENT_ENS, "").orEmpty(),
            ensembleId = prefs.getInt(KEY_DAB_CURRENT_EID, 0),
            frequencyIndex = prefs.getInt(KEY_DAB_CURRENT_IDX, 0),
            type = prefs.getInt(KEY_DAB_CURRENT_TYPE, 0),
            frequencyChannel = prefs.getInt(KEY_DAB_CURRENT_CH, 0),
        )
    }

    fun setCurrentDab(st: DabStation?) {
        val e = prefs.edit()
        if (st == null || st.serviceId <= 0L) {
            e.remove(KEY_DAB_CURRENT_SID)
        } else {
            e.putLong(KEY_DAB_CURRENT_SID, st.serviceId)
                .putInt(KEY_DAB_CURRENT_EID, st.ensembleId)
                .putInt(KEY_DAB_CURRENT_IDX, st.frequencyIndex)
                .putInt(KEY_DAB_CURRENT_CH, st.frequencyChannel)
                .putString(KEY_DAB_CURRENT_NAME, st.serviceName)
                .putString(KEY_DAB_CURRENT_ENS, st.ensembleName)
                .putInt(KEY_DAB_CURRENT_PTY, st.pty)
                .putInt(KEY_DAB_CURRENT_TYPE, st.type)
        }
        e.apply()
    }

    fun fmName(khz: Int): String = prefs.getString("$KEY_FM_NAME_PREFIX$khz", "").orEmpty().trim()
    fun setFmName(khz: Int, name: String) {
        if (khz <= 0) return
        val n = name.trim()
        if (n.isEmpty()) prefs.edit().remove("$KEY_FM_NAME_PREFIX$khz").apply()
        else if (n != fmName(khz)) prefs.edit().putString("$KEY_FM_NAME_PREFIX$khz", n).apply()
    }

    fun isFmNameCustom(khz: Int): Boolean =
        khz > 0 && prefs.getBoolean("$KEY_FM_CUSTOM_NAME_PREFIX$khz", false)

    fun setFmCustomName(khz: Int, name: String) {
        if (khz <= 0) return
        val n = name.trim()
        val e = prefs.edit()
        if (n.isEmpty()) {
            e.remove("$KEY_FM_CUSTOM_NAME_PREFIX$khz")
            e.remove("$KEY_FM_NAME_PREFIX$khz")
        } else {
            e.putBoolean("$KEY_FM_CUSTOM_NAME_PREFIX$khz", true)
            e.putString("$KEY_FM_NAME_PREFIX$khz", n)
        }
        e.apply()
    }

    /** Removes every persisted FM station name matching [placeholderNorm] unless [keepFreq] keeps it (e.g. valid PI). */
    fun clearFmNamesMatching(placeholderNorm: String, keepFreq: (Int) -> Boolean) {
        val norm = placeholderNorm.trim().lowercase(java.util.Locale.ROOT)
        if (norm.isEmpty()) return
        val toRemove = prefs.all.entries.mapNotNull { (k, v) ->
            if (!k.startsWith(KEY_FM_NAME_PREFIX)) return@mapNotNull null
            val khz = k.removePrefix(KEY_FM_NAME_PREFIX).toIntOrNull() ?: return@mapNotNull null
            if (isFmNameCustom(khz)) return@mapNotNull null
            val str = (v as? String)?.trim()?.lowercase(java.util.Locale.ROOT) ?: return@mapNotNull null
            if (str == norm && !keepFreq(khz)) k else null
        }
        if (toRemove.isNotEmpty()) {
            val e = prefs.edit()
            toRemove.forEach { e.remove(it) }
            e.apply()
        }
    }

    fun amName(khz: Int): String = prefs.getString("$KEY_AM_NAME_PREFIX$khz", "").orEmpty().trim()
    fun setAmName(khz: Int, name: String) {
        if (khz <= 0) return
        val n = name.trim()
        if (n.isEmpty()) prefs.edit().remove("$KEY_AM_NAME_PREFIX$khz").apply()
        else prefs.edit().putString("$KEY_AM_NAME_PREFIX$khz", n).apply()
    }

    fun favoriteOrder(band: Int): List<Long> {
        val raw = prefs.getString("$KEY_FAV_ORDER_PREFIX$band", "").orEmpty().trim()
        if (raw.isEmpty()) return emptyList()
        return raw.split(',').mapNotNull { it.trim().toLongOrNull() }
    }

    fun saveFavoriteOrder(band: Int, keys: List<Long>) {
        prefs.edit().putString("$KEY_FAV_ORDER_PREFIX$band", keys.joinToString(",")).apply()
    }

    /**
     * Multi-city DAB+ follow codes (`rd_fav_dab_<sid>`): supports both MG4Radio's multi-line `;`-delimited
     * `DabCodes` format (`sid;pty;ensembleId;frequencyIndex;type;frequencyChannel;name;ensemble\n...`)
     * and compact comma-separated serviceId lists.
     */
    fun dabFavCodes(serviceId: Long): Set<Long> {
        if (serviceId <= 0L) return emptySet()
        val raw = prefs.getString("$KEY_FAV_DAB_PREFIX$serviceId", "").orEmpty().trim()
        if (raw.isEmpty()) return emptySet()
        val out = LinkedHashSet<Long>()
        for (line in raw.split('\n')) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (';' in trimmed) {
                val sidTok = trimmed.substringBefore(';').trim()
                val parsed = parseServiceIdToken(sidTok)
                if (parsed != null && parsed > 0L) out.add(parsed)
            } else {
                for (tok in trimmed.split(',')) {
                    val parsed = parseServiceIdToken(tok.trim())
                    if (parsed != null && parsed > 0L) out.add(parsed)
                }
            }
        }
        return out
    }

    private fun parseServiceIdToken(tok: String): Long? {
        if (tok.isEmpty()) return null
        return if (tok.startsWith("0x", true)) tok.substring(2).toLongOrNull(16)
        else tok.toLongOrNull() ?: tok.toLongOrNull(16)
    }

    fun rememberDabFavCode(primaryServiceId: Long, altServiceId: Long) {
        if (primaryServiceId <= 0L || altServiceId <= 0L || primaryServiceId == altServiceId) return
        if (altServiceId in dabFavCodes(primaryServiceId)) return
        val key = "$KEY_FAV_DAB_PREFIX$primaryServiceId"
        val existing = prefs.getString(key, "").orEmpty().trim()
        val updated = when {
            existing.isEmpty() -> altServiceId.toString()
            ';' in existing || '\n' in existing -> "$existing\n$altServiceId"
            else -> "$existing,$altServiceId"
        }
        prefs.edit().putString(key, updated).apply()
    }

    /** Multi-city FM favorite PI (`rd_fav_pi_<khz>`) & last followed frequency (`rd_fav_at_<khz>`). */
    fun fmFavPi(khz: Int): Int {
        if (khz <= 0) return 0
        val k = "$KEY_FAV_PI_PREFIX$khz"
        return try {
            prefs.getInt(k, 0)
        } catch (_: ClassCastException) {
            val s = prefs.getString(k, "").orEmpty().trim()
            s.toIntOrNull() ?: s.toIntOrNull(16) ?: 0
        }
    }

    fun setFmFavPi(khz: Int, pi: Int) {
        if (khz <= 0 || pi <= 0) return
        val code = pi and 0xFFFF
        if (fmFavPi(khz) != code) prefs.edit().putInt("$KEY_FAV_PI_PREFIX$khz", code).apply()
    }

    fun fmFavAt(khz: Int): Int {
        if (khz <= 0) return 0
        val k = "$KEY_FAV_AT_PREFIX$khz"
        return try {
            prefs.getInt(k, 0)
        } catch (_: ClassCastException) {
            prefs.getString(k, "").orEmpty().trim().toIntOrNull() ?: 0
        }
    }

    fun setFmFavAt(khz: Int, followedKhz: Int) {
        if (khz <= 0 || followedKhz <= 0) return
        if (fmFavAt(khz) != followedKhz) prefs.edit().putInt("$KEY_FAV_AT_PREFIX$khz", followedKhz).apply()
    }

    fun hiddenChannels(band: Int): Set<Int> {
        val key = if (band == RadioBands.AM) KEY_AM_HIDDEN else KEY_FM_HIDDEN
        val raw = prefs.getString(key, "").orEmpty().trim()
        if (raw.isEmpty()) return emptySet()
        return raw.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it > 0 }.toSet()
    }

    // ── SQLite queries ──────────────────────────────────────────────────────

    fun getFavorites(band: Int): List<RadioStation> = safeQuery(emptyList()) { db ->
        db.rawQuery(
            "SELECT channel_number, sub_channel, band, program_service FROM favorite_table WHERE band = ? ORDER BY channel_number, sub_channel",
            arrayOf(band.toString())
        ).use { c ->
            val out = ArrayList<RadioStation>(c.count)
            while (c.moveToNext()) {
                out.add(RadioStation(c.getInt(0), c.getInt(1), c.getInt(2), c.getString(3).orEmpty()))
            }
            out
        }
    }

    fun addFavorite(st: RadioStation) = safeExec { db ->
        val cv = ContentValues().apply {
            put("channel_number", st.channelNumber)
            put("sub_channel", st.subChannel)
            put("band", st.band)
            put("program_service", st.programService)
        }
        db.insertWithOnConflict("favorite_table", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun removeFavorite(channelNumber: Int, band: Int) = safeExec { db ->
        db.delete("favorite_table", "channel_number = ? AND band = ?", arrayOf(channelNumber.toString(), band.toString()))
    }

    fun updateFavoriteName(channelNumber: Int, band: Int, name: String) = safeExec { db ->
        val cv = ContentValues().apply { put("program_service", name) }
        db.update("favorite_table", cv, "channel_number = ? AND band = ?", arrayOf(channelNumber.toString(), band.toString()))
    }

    fun getPreScanned(band: Int): List<RadioStation> = safeQuery(emptyList()) { db ->
        db.rawQuery(
            "SELECT channel_number, sub_channel, band, program_service FROM pre_scanned_table WHERE band = ? ORDER BY channel_number, sub_channel",
            arrayOf(band.toString())
        ).use { c ->
            val out = ArrayList<RadioStation>(c.count)
            while (c.moveToNext()) {
                out.add(RadioStation(c.getInt(0), c.getInt(1), c.getInt(2), c.getString(3).orEmpty()))
            }
            out
        }
    }

    fun replacePreScanned(band: Int, stations: List<RadioStation>) = safeExec { db ->
        db.beginTransaction()
        try {
            db.delete("pre_scanned_table", "band = ?", arrayOf(band.toString()))
            for (st in stations) {
                val cv = ContentValues().apply {
                    put("channel_number", st.channelNumber)
                    put("sub_channel", st.subChannel)
                    put("band", band)
                    put("program_service", st.programService)
                }
                db.insertWithOnConflict("pre_scanned_table", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun upsertPreScanned(st: RadioStation) = safeExec { db ->
        val cv = ContentValues().apply {
            put("channel_number", st.channelNumber)
            put("sub_channel", st.subChannel)
            put("band", st.band)
            put("program_service", st.programService)
        }
        db.insertWithOnConflict("pre_scanned_table", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getDabFavorites(): List<DabStation> = safeQuery(emptyList()) { db ->
        db.rawQuery(
            "SELECT pty, service_name, ensemble_name, ensemble_id, frequency_index, frequency_channel, type, service_id FROM dab_favorite_list_table ORDER BY service_id",
            null
        ).use { c ->
            val out = ArrayList<DabStation>(c.count)
            while (c.moveToNext()) {
                out.add(
                    DabStation(
                        pty = c.getInt(0),
                        serviceName = c.getString(1).orEmpty(),
                        ensembleName = c.getString(2).orEmpty(),
                        ensembleId = c.getInt(3),
                        frequencyIndex = c.getInt(4),
                        frequencyChannel = c.getInt(5),
                        type = c.getInt(6),
                        serviceId = c.getLong(7),
                    )
                )
            }
            out
        }
    }

    fun addDabFavorite(st: DabStation) = safeExec { db ->
        db.beginTransaction()
        try {
            if (st.ensembleId > 0) {
                db.delete(
                    "dab_favorite_list_table",
                    "service_id = ? AND (ensemble_id = ? OR ensemble_id = 0)",
                    arrayOf(st.serviceId.toString(), st.ensembleId.toString()),
                )
            } else {
                db.delete("dab_favorite_list_table", "service_id = ?", arrayOf(st.serviceId.toString()))
            }
            db.insert("dab_favorite_list_table", null, dabValues(st))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun removeDabFavorite(serviceId: Long, ensembleId: Int = -1) = safeExec { db ->
        if (ensembleId > 0) {
            db.delete(
                "dab_favorite_list_table",
                "service_id = ? AND ensemble_id = ?",
                arrayOf(serviceId.toString(), ensembleId.toString()),
            )
        } else {
            db.delete("dab_favorite_list_table", "service_id = ?", arrayOf(serviceId.toString()))
        }
    }

    fun getDabStations(): List<DabStation> = safeQuery(emptyList()) { db ->
        db.rawQuery(
            "SELECT pty, service_name, ensemble_name, ensemble_id, frequency_index, frequency_channel, type, service_id FROM dab_station_list_table",
            null
        ).use { c ->
            val out = ArrayList<DabStation>(c.count)
            while (c.moveToNext()) {
                out.add(
                    DabStation(
                        pty = c.getInt(0),
                        serviceName = c.getString(1).orEmpty(),
                        ensembleName = c.getString(2).orEmpty(),
                        ensembleId = c.getInt(3),
                        frequencyIndex = c.getInt(4),
                        frequencyChannel = c.getInt(5),
                        type = c.getInt(6),
                        serviceId = c.getLong(7),
                    )
                )
            }
            out
        }
    }

    fun replaceDabStations(stations: List<DabStation>) = safeExec { db ->
        db.beginTransaction()
        try {
            db.delete("dab_station_list_table", null, null)
            for (st in stations) {
                db.insert("dab_station_list_table", null, dabValues(st))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun saveDabLogo(serviceId: Long, ensembleId: Int, buffer: ByteArray) = safeExec { db ->
        if (buffer.isEmpty()) return@safeExec
        db.beginTransaction()
        try {
            db.delete("dab_logo_info_list_table", "logo_service_id = ?", arrayOf(serviceId.toString()))
            val cv = ContentValues().apply {
                put("logo_service_id", serviceId)
                put("logo_ensemble_id", ensembleId)
                put("logo_buffer", buffer)
                put("logo_len", buffer.size)
            }
            db.insert("dab_logo_info_list_table", null, cv)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Atomically replaces all station and favorite tables from a backup snapshot. */
    fun replaceAllForRestore(
        fmFavorites: List<RadioStation>,
        amFavorites: List<RadioStation>,
        fmStations: List<RadioStation>,
        amStations: List<RadioStation>,
        dabFavorites: List<DabStation>,
        dabStations: List<DabStation>,
    ) = safeExec { db ->
        db.beginTransaction()
        try {
            db.delete("favorite_table", null, null)
            for (st in fmFavorites + amFavorites) {
                db.insertWithOnConflict("favorite_table", null, ContentValues().apply {
                    put("channel_number", st.channelNumber)
                    put("sub_channel", st.subChannel)
                    put("band", st.band)
                    put("program_service", st.programService)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.delete("pre_scanned_table", null, null)
            for (st in fmStations + amStations) {
                db.insertWithOnConflict("pre_scanned_table", null, ContentValues().apply {
                    put("channel_number", st.channelNumber)
                    put("sub_channel", st.subChannel)
                    put("band", st.band)
                    put("program_service", st.programService)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.delete("dab_favorite_list_table", null, null)
            for (st in dabFavorites) db.insert("dab_favorite_list_table", null, dabValues(st))
            db.delete("dab_station_list_table", null, null)
            for (st in dabStations) db.insert("dab_station_list_table", null, dabValues(st))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getDabLogo(serviceId: Long): ByteArray? = safeQuery(null) { db ->
        db.rawQuery(
            "SELECT logo_buffer FROM dab_logo_info_list_table WHERE logo_service_id = ? LIMIT 1",
            arrayOf(serviceId.toString())
        ).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }
    }

    fun getAllDabLogoServiceIds(): Set<Long> = safeQuery(emptySet()) { db ->
        db.rawQuery("SELECT logo_service_id FROM dab_logo_info_list_table", null).use { c ->
            val out = HashSet<Long>(c.count)
            while (c.moveToNext()) out.add(c.getLong(0))
            out
        }
    }

    private fun dabValues(st: DabStation) = ContentValues().apply {
        put("pty", st.pty)
        put("service_name", st.serviceName)
        put("ensemble_name", st.ensembleName)
        put("ensemble_id", st.ensembleId)
        put("frequency_index", st.frequencyIndex)
        put("frequency_channel", st.frequencyChannel)
        put("type", st.type)
        put("service_id", st.serviceId)
    }

    private fun <T> safeQuery(fallback: T, block: (SQLiteDatabase) -> T): T = try {
        block(dbHelper.readableDatabase)
    } catch (e: Exception) {
        Log.w(TAG, "query failed: ${e.message}")
        fallback
    }

    private fun safeExec(block: (SQLiteDatabase) -> Unit) {
        try {
            block(dbHelper.writableDatabase)
        } catch (e: Exception) {
            Log.w(TAG, "write failed: ${e.message}")
        }
    }

    private class DbHelper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE favorite_table (channel_number INTEGER NOT NULL, sub_channel INTEGER NOT NULL, band INTEGER NOT NULL, program_service TEXT, PRIMARY KEY (channel_number, sub_channel, band));")
            db.execSQL("CREATE TABLE pre_scanned_table (channel_number INTEGER NOT NULL, sub_channel INTEGER NOT NULL, band INTEGER NOT NULL, program_service TEXT, PRIMARY KEY (channel_number, sub_channel, band));")
            db.execSQL("CREATE TABLE dab_favorite_list_table (pty INTEGER NOT NULL, service_name TEXT, ensemble_name TEXT, ensemble_id INTEGER NOT NULL, frequency_index INTEGER NOT NULL, frequency_channel INTEGER NOT NULL, type INTEGER NOT NULL, service_id INTEGER NOT NULL);")
            db.execSQL("CREATE TABLE dab_station_list_table (pty INTEGER NOT NULL, service_name TEXT, ensemble_name TEXT, ensemble_id INTEGER NOT NULL, frequency_index INTEGER NOT NULL, frequency_channel INTEGER NOT NULL, type INTEGER NOT NULL, service_id INTEGER NOT NULL);")
            db.execSQL("CREATE TABLE dab_logo_info_list_table (logo_service_id INTEGER NOT NULL, logo_url TEXT, logo_buffer BLOB NOT NULL, logo_frequency_channel INTEGER, logo_len INTEGER NOT NULL, logo_width INTEGER, logo_heigth INTEGER, logo_ensemble_id INTEGER, logo_type TEXT);")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // Schema v1
        }
    }
}
