package app.mg4dash.radio.store

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.os.IBinder
import android.os.Parcel
import android.util.Xml
import app.mg4dash.radio.bridge.BridgeInstall
import app.mg4dash.radio.core.ClusterOverlay
import app.mg4dash.radio.model.DabStation
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RadioStation
import app.mg4dash.system.Log
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * One-shot importer for migrating existing radio favorites, stations, preferences and logos:
 * 1) From standalone `com.saicmotor.radio` / MG4Radio data directory (`/data/data/com.saicmotor.radio`),
 *    accessible on A9 and _P where MG4Radio was installed.
 * 2) From stock `_P` `com.saicmotor.service.radio` (`IRadioAppService` Binder, SWI68/SWI133/DBI68/SWI165)
 *    before MG4Dash replaces it with its `_P` bridge, with Room SQLite fallback on SWI133.
 *
 * Uses synchronous `.commit()` before marking [RadioStore.legacyMigrated] so a subsequent package
 * replacement or process restart never loses migrated user favorites.
 */
object LegacyRadioImporter {
    private const val TAG = "RadioImport"
    private const val LEGACY_DATA = "/data/data/com.saicmotor.radio"
    private const val STOCK_P_DATA = "/data/data/com.saicmotor.service.radio"
    private const val STOCK_P_ACTION = "com.saicmotor.service.radio.radioservice"
    private const val STOCK_P_DESCRIPTOR = "com.saicmotor.sdk.radio.IRadioAppService"

    // Exact IRadioAppService transaction codes (verified in BridgeTable.FUNCTIONS)
    private const val TX_GET_COLLECTION_LIST = 7
    private const val TX_GET_CURRENT_RADIO_INFO = 19
    private const val TX_GET_RADIO_LIST = 22

    // SAIC stock RadioType constants
    private const val SAIC_TYPE_AM = 1
    private const val SAIC_TYPE_FM = 2
    private const val SAIC_TYPE_COLLECTION = 3
    private const val SAIC_TYPE_DAB = 4

    data class Report(
        val imported: Boolean,
        val analogFavorites: Int = 0,
        val dabFavorites: Int = 0,
        val preScanned: Int = 0,
        val dabStations: Int = 0,
        val dabLogos: Int = 0,
        val prefsKeys: Int = 0,
        val fmLogosCopied: Int = 0,
        val hadError: Boolean = false,
    )

    @Synchronized
    fun importIfNeeded(context: Context, store: RadioStore, legacyDir: File = File(LEGACY_DATA)): Report {
        if (store.legacyMigrated) return Report(false)
        val report = importFrom(context, store, legacyDir)
        if (report.imported && !report.hadError) {
            store.setLegacyMigratedSync(true)
        }
        return report
    }

    internal fun importFrom(context: Context, store: RadioStore, legacyDir: File): Report {
        if (!legacyDir.exists() || !legacyDir.canRead()) {
            Log.i(TAG, "legacy dir unavailable (${legacyDir.path})")
            return Report(false, hadError = legacyDir.exists())
        }
        var analogFavs = 0
        var dabFavs = 0
        var preScanned = 0
        var dabStations = 0
        var dabLogos = 0
        var prefsCount = 0
        var fmLogos = 0

        var anyError = false
        val dbFile = File(legacyDir, "databases/RadioDatabase")
        if (dbFile.exists()) {
            if (!dbFile.isFile || !dbFile.canRead()) {
                anyError = true
                Log.w(TAG, "legacy DB exists but is unreadable: ${dbFile.path}")
            } else {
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
                    anyError = true
                    Log.w(TAG, "legacy DB import failed: ${e.message}")
                } finally {
                    try { db?.close() } catch (_: Exception) {}
                }
            }
        }

        // SharedPreferences: RadioStorage + RADIO_RDS_INFO + radio_dash
        val spDir = File(legacyDir, "shared_prefs")
        val storageXml = File(spDir, "com.saicmotor.radio.RadioStorage.xml")
        if (storageXml.exists()) {
            if (!storageXml.isFile || !storageXml.canRead()) {
                anyError = true
            } else {
                val (map, xmlErr) = parseSharedPrefsXmlChecked(storageXml)
                if (xmlErr) anyError = true
                (map["radio_band"] as? Int)?.let { b ->
                    if (b in setOf(RadioBands.AM, RadioBands.FM, RadioBands.DAB)) { store.band = b; prefsCount++ }
                }
                (map["radio_channel_fm"] as? Int)?.let { khz ->
                    if (khz in 64_000..108_000) { store.fmChannelKhz = khz; prefsCount++ }
                }
                (map["radio_channel_am"] as? Int)?.let { khz ->
                    if (khz in 520..1_710) { store.amChannelKhz = khz; prefsCount++ }
                }
                (map["radio_dab_station"] as? String)?.takeIf { it.isNotBlank() }?.let { rawJson ->
                    parseDabStationJson(rawJson)?.let { st ->
                        if (store.getCurrentDab() == null) store.setCurrentDab(st)
                        prefsCount++
                    }
                }
            }
        }
        val rdsXml = File(spDir, "RADIO_RDS_INFO.xml")
        if (rdsXml.exists()) {
            if (!rdsXml.isFile || !rdsXml.canRead()) {
                anyError = true
            } else {
                val (map, xmlErr) = parseSharedPrefsXmlChecked(rdsXml)
                if (xmlErr) anyError = true
                (map["RDS_CONFIG_INFO"] as? Int)?.let { if (it >= 0) { store.rdsConfig = it; prefsCount++ } }
                (map["DAB_ANNOUNCEMENT_INFO"] as? Int)?.let { if (it >= 0) { store.dabAnnouncements = it; prefsCount++ } }
            }
        }
        val dashXml = File(spDir, "radio_dash.xml")
        if (dashXml.exists()) {
            if (!dashXml.isFile || !dashXml.canRead()) {
                anyError = true
            } else {
                val (map, xmlErr) = parseSharedPrefsXmlChecked(dashXml)
                if (xmlErr) anyError = true
                val ed = store.prefs.edit()
                var fmFoundRaw = ""
                var amFoundRaw = ""
                for ((k, v) in map) {
                    if (k.contains("cluster", ignoreCase = true)) continue
                    when (v) {
                        is Boolean -> {
                            when (k) {
                                "rd_fav_only" -> store.favOnly = v
                                "rd_bridge_on" -> if (!v) BridgeInstall.restoreOnPref(context, false)
                                else -> ed.putBoolean(k, v)
                            }
                            prefsCount++
                        }
                        is Int -> { ed.putInt(k, v); prefsCount++ }
                        is Long -> { ed.putLong(k, v); prefsCount++ }
                        is String -> {
                            if (k.startsWith("rd_fm_name_") || k.startsWith("rd_am_name_") ||
                                k.startsWith("rd_fav_order_") || k.startsWith("rd_fav_dab_") ||
                                k.startsWith("rd_fav_pi_") || k.startsWith("rd_fav_at_") ||
                                k.startsWith("rd_fm_pi") || k.startsWith("rd_pi_") ||
                                k == "rd_fm_found" || k == "rd_am_found" ||
                                k == "rd_fm_hidden" || k == "rd_am_hidden") {
                                ed.putString(k, v)
                                if (k == "rd_fm_found") fmFoundRaw = v
                                if (k == "rd_am_found") amFoundRaw = v
                                prefsCount++
                            }
                        }
                    }
                }
                ed.commit()
                if (fmFoundRaw.isNotBlank()) {
                    val hiddenFm = store.hiddenChannels(RadioBands.FM)
                    val favFm = store.getFavorites(RadioBands.FM).map { it.channelNumber }.toSet()
                    val merged = LinkedHashMap<Int, RadioStation>()
                    for (st in store.getPreScanned(RadioBands.FM)) {
                        if (st.channelNumber !in hiddenFm || st.channelNumber in favFm) merged[st.channelNumber] = st
                    }
                    for (khz in parseFoundKhz(fmFoundRaw, 64_000..RadioBands.FM_MAX_KHZ)) {
                        if (khz !in hiddenFm || khz in favFm) {
                            merged.putIfAbsent(khz, RadioStation(khz, 0, RadioBands.FM, store.fmName(khz)))
                        }
                    }
                    if (merged.isNotEmpty()) {
                        store.replacePreScanned(RadioBands.FM, merged.values.sortedBy { it.channelNumber })
                        preScanned = maxOf(preScanned, merged.size)
                    }
                }
                if (amFoundRaw.isNotBlank()) {
                    val hiddenAm = store.hiddenChannels(RadioBands.AM)
                    val favAm = store.getFavorites(RadioBands.AM).map { it.channelNumber }.toSet()
                    val merged = LinkedHashMap<Int, RadioStation>()
                    for (st in store.getPreScanned(RadioBands.AM)) {
                        if (st.channelNumber !in hiddenAm || st.channelNumber in favAm) merged[st.channelNumber] = st
                    }
                    for (khz in parseFoundKhz(amFoundRaw, RadioBands.AM_MIN_KHZ..RadioBands.AM_MAX_KHZ)) {
                        if (khz !in hiddenAm || khz in favAm) {
                            merged.putIfAbsent(khz, RadioStation(khz, 0, RadioBands.AM, store.amName(khz)))
                        }
                    }
                    if (merged.isNotEmpty()) {
                        store.replacePreScanned(RadioBands.AM, merged.values.sortedBy { it.channelNumber })
                        preScanned += merged.size
                    }
                }
            }
        }

        // FM logo files (MG4Radio stores images in files/fm_logos/<CC>_<PI>.png + text files index/names/seen)
        val srcLogos = File(legacyDir, "files/fm_logos").takeIf { it.isDirectory && it.canRead() }
            ?: File(legacyDir, "cache/fm_logos")
        val dstLogos = File(context.filesDir, "fm_logos")
        if (srcLogos.isDirectory && srcLogos.canRead()) {
            dstLogos.mkdirs()
            val mergedPi = LinkedHashMap<Int, String>()
            val existingPi = store.prefs.getString("rd_fm_pi_map", "").orEmpty()
            if (existingPi.isNotBlank()) {
                for (entry in existingPi.split(',')) {
                    val parts = entry.split('=', limit = 2)
                    val khz = parts.getOrNull(0)?.trim()?.toIntOrNull()
                    val hex = parts.getOrNull(1)?.trim()?.uppercase()
                    if (khz != null && khz > 0 && hex != null && hex.length == 4 && hex.toIntOrNull(16) != null) {
                        mergedPi[khz] = hex
                    }
                }
            }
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
                                mergedPi.putIfAbsent(khz, piHex)
                            }
                        }
                    }
                    if (mergedPi.isNotEmpty()) {
                        val serialized = mergedPi.entries.joinToString(",") { "${it.key}=${it.value}" }
                        store.prefs.edit().putString("rd_fm_pi_map", serialized).commit()
                    }
                } catch (_: Exception) {}
            }
            // Copy MG4Radio's text metadata files (`names`, `seen`) when present as files
            for (metaName in listOf("names", "seen")) {
                val meta = File(srcLogos, metaName)
                if (meta.isFile && meta.canRead()) {
                    runCatching {
                        val out = File(dstLogos, metaName)
                        if (!out.exists()) meta.copyTo(out, overwrite = false)
                    }
                }
            }
            val countryPrefix = app.mg4dash.system.FmCountry.resolved(context)
            srcLogos.listFiles()?.forEach { f ->
                if (f.isFile && f.canRead() && !f.name.endsWith(".tmp") &&
                    (f.name.endsWith(".png", true) || f.name.endsWith(".jpg", true) ||
                        f.name.endsWith(".webp", true) || f.name.endsWith(".svg", true))) {
                    try {
                        val base = f.name
                        val dot = base.lastIndexOf('.')
                        val stem = if (dot > 0) base.substring(0, dot) else base
                        val targetName = if ('_' !in stem && stem.length == 4 && stem.toIntOrNull(16) != null &&
                            countryPrefix.length == 2) {
                            "${countryPrefix.uppercase()}_${stem.uppercase()}${base.substring(dot)}"
                        } else base
                        val out = File(dstLogos, targetName)
                        if (!out.exists()) {
                            f.copyTo(out, overwrite = false)
                            fmLogos++
                        }
                    } catch (_: Exception) {}
                }
            }
        }

        // Synchronously flush all RadioStore prefs to disk before any subsequent package removal.
        store.flushPrefsSync()

        if (!anyError) {
            // Keep cluster artwork disabled by default when migrating from MG4Radio
            // (until MG4Control is updated); users can still re-enable it manually in Settings -> Cluster.
            runCatching { ClusterOverlay.setOn(context, false) }
        }

        val r = Report(!anyError, analogFavs, dabFavs, preScanned, dabStations, dabLogos, prefsCount, fmLogos, anyError)
        Log.i(TAG, "legacy import done: $r")
        return r
    }

    /**
     * Imports favorites, scanned lists and current station from the stock `_P` SAIC radio service
     * (`com.saicmotor.service.radio`, `IRadioAppService` Binder) BEFORE MG4Dash installs its `_P` bridge.
     * Falls back to read-only SQLite inspection on SWI133 (shared system UID) if binding times out.
     * Must be called from a background thread (never main thread).
     */
    @Synchronized
    fun importFromStockPService(context: Context, store: RadioStore): Report {
        if (store.legacyMigrated) return Report(false)
        val app = context.applicationContext ?: context
        val latch = CountDownLatch(1)
        val binderRef = AtomicReference<IBinder?>(null)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                binderRef.set(service)
                latch.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {}
        }
        var bound = false
        val report = try {
            bound = app.bindService(
                Intent(STOCK_P_ACTION).setPackage(BridgeInstall.P_SERVICE),
                conn,
                Context.BIND_AUTO_CREATE,
            )
            if (bound && latch.await(5, TimeUnit.SECONDS)) {
                val b = binderRef.get()
                if (b != null) importFromStockPBinder(app, b, store)
                else Report(false, hadError = true)
            } else {
                Log.w(TAG, "stock _P radio service bind failed/timed out (bound=$bound); trying SWI133 DB fallback")
                importFromStockPDbFallback(app, store, File(STOCK_P_DATA))
            }
        } catch (t: Throwable) {
            Log.w(TAG, "stock _P import failed: ${t.message}")
            importFromStockPDbFallback(app, store, File(STOCK_P_DATA))
        } finally {
            if (bound) runCatching { app.unbindService(conn) }
        }
        if (report.imported && !report.hadError) {
            store.setLegacyMigratedSync(true)
        }
        return report
    }

    /** Parses stock `_P` favorites, station lists, and current station directly from an `IRadioAppService` Binder. */
    internal fun importFromStockPBinder(context: Context, binder: IBinder, store: RadioStore): Report {
        var analogFavs = 0
        var dabFavs = 0
        var preScanned = 0
        var dabStationsCount = 0
        var anyError = false

        fun queryList(tx: Int, typeArg: Int): Pair<List<StockPBean>, Boolean> {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeInterfaceToken(STOCK_P_DESCRIPTOR)
                data.writeInt(typeArg)
                if (!binder.transact(tx, data, reply, 0)) {
                    return emptyList<StockPBean>() to false
                }
                reply.readException()
                readRadioBeanList(reply) to true
            } catch (t: Throwable) {
                Log.w(TAG, "stock _P tx=$tx type=$typeArg failed: ${t.message}")
                emptyList<StockPBean>() to false
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        fun queryCurrent(): StockPBean? {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeInterfaceToken(STOCK_P_DESCRIPTOR)
                if (!binder.transact(TX_GET_CURRENT_RADIO_INFO, data, reply, 0)) return null
                reply.readException()
                if (reply.readInt() == 0) null else readRadioBean(reply).first
            } catch (t: Throwable) {
                Log.w(TAG, "stock _P getCurrentRadioInfo failed: ${t.message}")
                null
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        // 1) Favorites: try combined COLLECTION (3), plus per-band fallback (FM=2, DAB=4, AM=1)
        val (colBeans, colOk) = queryList(TX_GET_COLLECTION_LIST, SAIC_TYPE_COLLECTION)
        val favBeans = ArrayList<StockPBean>(colBeans)
        if (favBeans.isEmpty()) {
            val (fmFav, fmOk) = queryList(TX_GET_COLLECTION_LIST, SAIC_TYPE_FM)
            val (dabFav, dabOk) = queryList(TX_GET_COLLECTION_LIST, SAIC_TYPE_DAB)
            val (amFav, amOk) = queryList(TX_GET_COLLECTION_LIST, SAIC_TYPE_AM)
            favBeans.addAll(fmFav)
            favBeans.addAll(dabFav)
            favBeans.addAll(amFav)
            if (!colOk && !(fmOk && (dabOk || amOk))) anyError = true
        }
        val seenAnalogFavs = HashSet<Pair<Int, Int>>()
        val seenDabFavs = HashSet<Long>()
        for (b in favBeans) {
            when (b.radioType) {
                SAIC_TYPE_DAB -> if (b.serviceId > 0L && seenDabFavs.add(b.serviceId)) {
                    store.addDabFavorite(b.toDabStation())
                    dabFavs++
                }
                SAIC_TYPE_AM -> if (b.freqKhz in RadioBands.AM_MIN_KHZ..RadioBands.AM_MAX_KHZ && seenAnalogFavs.add(RadioBands.AM to b.freqKhz)) {
                    store.addFavorite(RadioStation(b.freqKhz, 0, RadioBands.AM, b.bestName))
                    if (b.bestName.isNotEmpty()) store.setAmName(b.freqKhz, b.bestName)
                    analogFavs++
                }
                SAIC_TYPE_FM -> if (b.freqKhz in 64_000..RadioBands.FM_MAX_KHZ && seenAnalogFavs.add(RadioBands.FM to b.freqKhz)) {
                    store.addFavorite(RadioStation(b.freqKhz, 0, RadioBands.FM, b.bestName))
                    if (b.bestName.isNotEmpty()) store.setFmName(b.freqKhz, b.bestName)
                    analogFavs++
                }
            }
        }

        // 2) Scanned lists (FM, AM, DAB)
        val (fmRaw, fmListOk) = queryList(TX_GET_RADIO_LIST, SAIC_TYPE_FM)
        if (!fmListOk) anyError = true
        val fmList = fmRaw
            .filter { it.freqKhz in 64_000..RadioBands.FM_MAX_KHZ }
            .distinctBy { it.freqKhz }
            .map { b ->
                if (b.bestName.isNotEmpty()) store.setFmName(b.freqKhz, b.bestName)
                RadioStation(b.freqKhz, 0, RadioBands.FM, b.bestName)
            }
        if (fmList.isNotEmpty()) {
            store.replacePreScanned(RadioBands.FM, fmList)
            preScanned += fmList.size
        }
        val (amRaw, _) = queryList(TX_GET_RADIO_LIST, SAIC_TYPE_AM)
        val amList = amRaw
            .filter { it.freqKhz in RadioBands.AM_MIN_KHZ..RadioBands.AM_MAX_KHZ }
            .distinctBy { it.freqKhz }
            .map { b ->
                if (b.bestName.isNotEmpty()) store.setAmName(b.freqKhz, b.bestName)
                RadioStation(b.freqKhz, 0, RadioBands.AM, b.bestName)
            }
        if (amList.isNotEmpty()) {
            store.replacePreScanned(RadioBands.AM, amList)
            preScanned += amList.size
        }
        val (dabRaw, _) = queryList(TX_GET_RADIO_LIST, SAIC_TYPE_DAB)
        val dabList = dabRaw
            .filter { it.serviceId > 0L }
            .distinctBy { it.serviceId }
            .map { it.toDabStation() }
        if (dabList.isNotEmpty()) {
            store.replaceDabStations(dabList)
            dabStationsCount = dabList.size
        }

        // 3) Current station & band
        queryCurrent()?.let { cur ->
            when (cur.radioType) {
                SAIC_TYPE_DAB -> if (cur.serviceId > 0L) {
                    store.band = RadioBands.DAB
                    store.setCurrentDab(cur.toDabStation())
                }
                SAIC_TYPE_AM -> if (cur.freqKhz in RadioBands.AM_MIN_KHZ..RadioBands.AM_MAX_KHZ) {
                    store.band = RadioBands.AM
                    store.amChannelKhz = cur.freqKhz
                }
                SAIC_TYPE_FM -> if (cur.freqKhz in 64_000..RadioBands.FM_MAX_KHZ) {
                    store.band = RadioBands.FM
                    store.fmChannelKhz = cur.freqKhz
                }
            }
        }

        store.flushPrefsSync()
        if (!anyError) {
            runCatching { ClusterOverlay.setOn(context, false) }
        }
        val r = Report(!anyError, analogFavs, dabFavs, preScanned, dabStationsCount, 0, 0, 0, anyError)
        Log.i(TAG, "stock _P Binder import done: $r")
        return r
    }

    /** Best-effort read-only Room SQLite fallback for SWI133 (shared system UID) when Binder is unavailable. */
    internal fun importFromStockPDbFallback(context: Context, store: RadioStore, stockDir: File): Report {
        val dbDir = File(stockDir, "databases")
        if (!dbDir.isDirectory || !dbDir.canRead()) return Report(false, hadError = true)
        val dbFile = dbDir.listFiles()?.firstOrNull { f ->
            f.isFile && f.canRead() && !f.name.endsWith("-journal") && !f.name.endsWith("-wal") && !f.name.endsWith("-shm") &&
                f.name.contains("radio", ignoreCase = true)
        } ?: return Report(false, hadError = true)
        var analogFavs = 0
        var dabFavs = 0
        var matchedTables = 0
        var anyError = false
        var db: SQLiteDatabase? = null
        try {
            db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            val tables = ArrayList<String>()
            db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c ->
                while (c.moveToNext()) tables.add(c.getString(0))
            }
            for (t in tables) {
                val tl = t.lowercase()
                if ("collection" !in tl && "favorite" !in tl && "radio" !in tl) continue
                val colMap = HashMap<String, String>()
                db.rawQuery("PRAGMA table_info($t)", null).use { c ->
                    while (c.moveToNext()) {
                        val real = c.getString(1)
                        colMap[real.lowercase()] = real
                    }
                }
                val cols = colMap.keys
                val hasFreq = "frequency" in cols || "frequency_khz" in cols || "channel_number" in cols || "primaryid_value" in cols
                val hasSid = "service_id" in cols || "serviceid" in cols || "primaryid_serviceid" in cols
                if (!hasFreq && !hasSid) continue
                val freqCol = listOf("frequency_khz", "frequency", "channel_number", "primaryid_value").firstOrNull { it in cols }?.let { colMap[it] }
                val typeCol = listOf("radio_type", "type", "band").firstOrNull { it in cols }?.let { colMap[it] }
                val nameCol = listOf("radio_name", "service_name", "program_service", "station_name", "name").firstOrNull { it in cols }?.let { colMap[it] }
                val sidCol = listOf("service_id", "serviceid", "primaryid_serviceid").firstOrNull { it in cols }?.let { colMap[it] }
                val eidCol = listOf("ensemble_id", "ensembleid", "primaryid_ensembleid").firstOrNull { it in cols }?.let { colMap[it] }
                val idxCol = listOf("frequency_index", "frequencyindex").firstOrNull { it in cols }?.let { colMap[it] }
                val ensCol = listOf("ensemble_name", "ensemblename").firstOrNull { it in cols }?.let { colMap[it] }
                val favCol = listOf("is_collection", "iscollection", "favorite").firstOrNull { it in cols }?.let { colMap[it] }
                val isFavTable = "collection" in tl || "favorite" in tl
                if (!isFavTable && favCol == null) continue
                matchedTables++
                db.rawQuery("SELECT * FROM $t", null).use { c ->
                    while (c.moveToNext()) {
                        val isFav = isFavTable || (favCol != null && c.getColumnIndex(favCol).takeIf { it >= 0 }?.let { c.getInt(it) != 0 } == true)
                        if (!isFav) continue
                        val sid = sidCol?.let { col -> c.getColumnIndex(col).takeIf { it >= 0 }?.let { c.getLong(it) } } ?: 0L
                        val rawFreq = freqCol?.let { col -> c.getColumnIndex(col).takeIf { it >= 0 }?.let { c.getLong(it).toInt() } } ?: 0
                        val rType = typeCol?.let { col -> c.getColumnIndex(col).takeIf { it >= 0 }?.let { c.getInt(it) } } ?: 0
                        val name = nameCol?.let { col -> c.getColumnIndex(col).takeIf { it >= 0 }?.let { c.getString(it) } }.orEmpty().trim()
                        val normFm = if (rawFreq in 6_400..10_800 && (rType == SAIC_TYPE_FM || rType == RadioBands.FM)) rawFreq * 10 else rawFreq
                        if ((rType == SAIC_TYPE_DAB || sid > 0L) && sid > 0L) {
                            val eid = eidCol?.let { col -> c.getColumnIndex(col).takeIf { it >= 0 }?.let { c.getInt(it) } } ?: 0
                            val fIdx = idxCol?.let { col -> c.getColumnIndex(col).takeIf { it >= 0 }?.let { c.getInt(it) } } ?: 0
                            val ens = ensCol?.let { col -> c.getColumnIndex(col).takeIf { it >= 0 }?.let { c.getString(it) } }.orEmpty().trim()
                            store.addDabFavorite(DabStation(0, name, sid, ens, eid, fIdx, 1, rawFreq))
                            dabFavs++
                        } else if (rawFreq in RadioBands.AM_MIN_KHZ..RadioBands.AM_MAX_KHZ) {
                            store.addFavorite(RadioStation(rawFreq, 0, RadioBands.AM, name))
                            if (name.isNotEmpty()) store.setAmName(rawFreq, name)
                            analogFavs++
                        } else if (normFm in 64_000..RadioBands.FM_MAX_KHZ) {
                            store.addFavorite(RadioStation(normFm, 0, RadioBands.FM, name))
                            if (name.isNotEmpty()) store.setFmName(normFm, name)
                            analogFavs++
                        }
                    }
                }
            }
            if (matchedTables == 0) {
                anyError = true
                Log.w(TAG, "stock _P DB fallback: no recognized favorite table in ${dbFile.name}")
            }
        } catch (t: Throwable) {
            anyError = true
            Log.w(TAG, "stock _P DB fallback failed: ${t.message}")
        } finally {
            try { db?.close() } catch (_: Throwable) {}
        }
        store.flushPrefsSync()
        if (!anyError) runCatching { ClusterOverlay.setOn(context, false) }
        return Report(!anyError, analogFavs, dabFavs, 0, 0, 0, 0, 0, anyError)
    }

    internal data class StockPBean(
        val radioName: String,
        val freqKhz: Int,
        val radioType: Int,
        val isCollection: Boolean,
        val ensembleId: Int,
        val serviceId: Long,
        val pty: Int,
        val frequencyIndex: Int,
        val serviceName: String,
        val ensembleName: String,
    ) {
        val bestName: String get() = serviceName.ifBlank { radioName }.trim()
        fun toDabStation(): DabStation = DabStation(
            pty = pty,
            serviceName = bestName,
            serviceId = serviceId,
            ensembleName = ensembleName.trim(),
            ensembleId = ensembleId,
            frequencyIndex = frequencyIndex,
            type = 1,
            frequencyChannel = freqKhz,
        )
    }

    internal fun readRadioBeanList(r: Parcel): List<StockPBean> {
        val count = r.readInt()
        if (count <= 0) return emptyList()
        val out = ArrayList<StockPBean>(count.coerceAtMost(256))
        for (i in 0 until count) {
            if (r.readInt() == 0) continue
            val (bean, canContinue) = readRadioBean(r)
            out.add(bean)
            if (!canContinue) break
        }
        return out
    }

    /** Exact reader matching `Saic.writeRadioBean` (SWI68 / SWI133 / DBI68 / SWI165 `RadioBean.writeToParcel`). */
    internal fun readRadioBean(r: Parcel): Pair<StockPBean, Boolean> {
        r.readByte()                                       // mRadioEnable
        val radioName = r.readString().orEmpty().trim()    // mRadioName
        r.readByte()                                       // mIsRds
        r.readString()                                     // mRadioCover
        val freqKhz = r.readInt()                          // mFrequencyKhz
        val radioType = r.readInt()                        // mRadioType (1=AM, 2=FM, 4=DAB)
        r.readInt()                                        // mRadioState
        val isCollection = r.readByte().toInt() != 0       // mIsCollection
        r.readString()                                     // mSubStationName
        r.readInt()                                        // mRssi
        val ensembleId = r.readInt()                       // mEnsembleId
        val serviceId = r.readLong()                       // mServiceId
        val pty = r.readInt()                              // mPty
        r.readInt()                                        // mSecondaryServiceId
        val frequencyIndex = r.readInt()                   // mFrequencyIndex
        val serviceName = charsToString(r.createCharArray())   // mServiceName
        val ensembleName = charsToString(r.createCharArray())  // mEnsembleName
        r.createCharArray()                                // mDlPlus
        r.createCharArray()                                // mDlsText
        r.readByte()                                       // mIsTitle
        val slides = r.readInt()                           // mDabSlideShow
        if (slides > 0) {
            for (i in 0 until slides) {
                if (r.readInt() != 0) Bitmap.CREATOR.createFromParcel(r).recycle()
            }
        }
        val subRadios = r.readInt()                        // mSubRadios
        var canContinue = true
        if (subRadios > 0) {
            // Stop advancing list safely if EPG sub-radios are attached rather than misaligning the Parcel.
            canContinue = false
        } else {
            // mRadioMetadata (Parcelable — null string in standard list/favorite beans; guard against
            // non-framework SAIC Parcelables so already-decoded fields are preserved instead of dropping the list).
            @Suppress("DEPRECATION")
            try {
                r.readParcelable<android.os.Parcelable>(ClassLoader.getSystemClassLoader())
            } catch (_: Throwable) {
                canContinue = false
            }
        }
        return StockPBean(
            radioName = radioName,
            freqKhz = freqKhz,
            radioType = radioType,
            isCollection = isCollection,
            ensembleId = ensembleId,
            serviceId = serviceId,
            pty = pty,
            frequencyIndex = frequencyIndex,
            serviceName = serviceName,
            ensembleName = ensembleName,
        ) to canContinue
    }

    private fun charsToString(arr: CharArray?): String =
        arr?.let { String(it).substringBefore('\u0000').trim() }.orEmpty()

    /**
     * Parses `radio_dab_station` JSON from `com.saicmotor.radio.RadioStorage.xml`.
     * Stock SAIC `RadioDabStation` uses `m`-prefixed Gson fields (`mServiceId`, `mServiceName`, …);
     * also supports camelCase and snake_case fallbacks.
     */
    internal fun parseDabStationJson(raw: String): DabStation? = try {
        val o = org.json.JSONObject(raw)
        fun optLongAny(vararg keys: String): Long {
            for (k in keys) if (o.has(k) && !o.isNull(k)) return o.optLong(k, 0L)
            return 0L
        }
        fun optIntAny(def: Int, vararg keys: String): Int {
            for (k in keys) if (o.has(k) && !o.isNull(k)) return o.optInt(k, def)
            return def
        }
        fun optStrAny(vararg keys: String): String {
            for (k in keys) if (o.has(k) && !o.isNull(k)) return o.optString(k, "").trim()
            return ""
        }
        val sid = optLongAny("mServiceId", "serviceId", "service_id")
        if (sid <= 0L) null
        else DabStation(
            pty = optIntAny(0, "mPty", "pty"),
            serviceName = optStrAny("mServiceName", "serviceName", "service_name"),
            serviceId = sid,
            ensembleName = optStrAny("mEnsembleName", "ensembleName", "ensemble_name"),
            ensembleId = optIntAny(0, "mEnsembleId", "ensembleId", "ensemble_id"),
            frequencyIndex = optIntAny(0, "mFrequencyIndex", "frequencyIndex", "frequency_index"),
            type = optIntAny(1, "mType", "type"),
            frequencyChannel = optIntAny(0, "mFrequencyChannel", "frequencyChannel", "frequency_channel"),
        )
    } catch (_: Throwable) {
        null
    }

    private fun parseFoundKhz(raw: String, range: IntRange): List<Int> =
        raw.split(',', ';', ' ')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in range }
            .distinct()
            .sorted()

    private fun tableExists(db: SQLiteDatabase, name: String): Boolean =
        db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name))
            .use { it.moveToFirst() }

    /** Minimal parser for Android SharedPreferences XML files (kept for direct test compatibility). */
    internal fun parseSharedPrefsXml(file: File): Map<String, Any> = parseSharedPrefsXmlChecked(file).first

    internal fun parseSharedPrefsXmlChecked(file: File): Pair<Map<String, Any>, Boolean> {
        val out = HashMap<String, Any>()
        var hadError = false
        var sawMapStart = false
        var sawMapEnd = false
        try {
            FileInputStream(file).use { fis ->
                val p = Xml.newPullParser()
                p.setInput(fis, "UTF-8")
                var ev = p.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG) {
                        if (p.name == "map") sawMapStart = true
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
                    } else if (ev == XmlPullParser.END_TAG && p.name == "map") {
                        sawMapEnd = true
                    }
                    ev = p.next()
                }
            }
            if (!sawMapStart || !sawMapEnd) {
                hadError = true
                Log.w(TAG, "parse prefs ${file.name}: empty or truncated XML (missing <map> / </map>)")
            }
        } catch (e: Exception) {
            hadError = true
            Log.w(TAG, "parse prefs ${file.name}: ${e.message}")
        }
        return out to hadError
    }
}
