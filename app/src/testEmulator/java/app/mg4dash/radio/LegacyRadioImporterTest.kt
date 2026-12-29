package app.mg4dash.radio

import android.database.sqlite.SQLiteDatabase
import app.mg4dash.radio.store.LegacyRadioImporter
import app.mg4dash.radio.store.RadioStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LegacyRadioImporterTest {

    @org.junit.Before fun resetStore() {
        val ctx = RuntimeEnvironment.getApplication()
        RadioStore.resetForTest()
        ctx.getSharedPreferences(RadioStore.PREFS_NAME, 0).edit().clear().commit()
        ctx.deleteDatabase(RadioStore.DB_NAME)
        app.mg4dash.radio.bridge.BridgeInstall.restoreOnPref(ctx, true)
    }

    @Test fun parsesSharedPrefsXmlCorrectly() {
        val f = File.createTempFile("legacy_prefs", ".xml")
        try {
            f.writeText(
                """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
                <map>
                    <int name="radio_band" value="4" />
                    <int name="radio_channel_fm" value="99300" />
                    <boolean name="rd_fav_only" value="false" />
                    <string name="rd_fm_name_99300">NRJ</string>
                </map>""".trimIndent()
            )
            val parsed = LegacyRadioImporter.parseSharedPrefsXml(f)
            assertEquals(4, parsed["radio_band"])
            assertEquals(99300, parsed["radio_channel_fm"])
            assertEquals(false, parsed["rd_fav_only"])
            assertEquals("NRJ", parsed["rd_fm_name_99300"])
        } finally {
            f.delete()
        }
    }

    @Test fun importsDbFiltersSentinelsAndCopiesFilesFmLogos() {
        val ctx = RuntimeEnvironment.getApplication()
        RadioStore.resetForTest()
        ctx.getSharedPreferences(RadioStore.PREFS_NAME, 0).edit().clear().commit()
        ctx.deleteDatabase("mg4dash_radio.db")
        val store = RadioStore.get(ctx)

        val dir = java.nio.file.Files.createTempDirectory("legacy_radio").toFile()
        try {
            val dbFile = File(dir, "databases/RadioDatabase").apply { parentFile?.mkdirs() }
            val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
            db.execSQL("CREATE TABLE favorite_table (channel_number INTEGER, sub_channel INTEGER, band INTEGER, program_service TEXT);")
            db.execSQL("INSERT INTO favorite_table VALUES (99300, 0, 1, 'NRJ');")
            db.execSQL("INSERT INTO favorite_table VALUES (255, 0, 1, 'BAD');") // sentinel ignored
            db.execSQL("CREATE TABLE dab_station_list_table (pty INTEGER, service_name TEXT, ensemble_name TEXT, ensemble_id INTEGER, frequency_index INTEGER, frequency_channel INTEGER, type INTEGER, service_id INTEGER);")
            db.execSQL("INSERT INTO dab_station_list_table VALUES (0, '', 'M1', 1, 12, 195936, 0, -1);") // ensemble header ignored
            db.execSQL("INSERT INTO dab_station_list_table VALUES (10, 'FRANCE INTER', 'M1', 1, 12, 195936, 1, 61953);")
            db.close()

            val spDir = File(dir, "shared_prefs").apply { mkdirs() }
            File(spDir, "com.saicmotor.radio.RadioStorage.xml").writeText(
                "<map><int name=\"radio_band\" value=\"255\"/><int name=\"radio_channel_fm\" value=\"99300\"/></map>"
            )
            File(spDir, "RADIO_RDS_INFO.xml").writeText(
                "<map><int name=\"RDS_CONFIG_INFO\" value=\"12\"/><int name=\"DAB_ANNOUNCEMENT_INFO\" value=\"3\"/></map>"
            )
            File(spDir, "radio_dash.xml").writeText(
                "<map><boolean name=\"rd_fav_only\" value=\"false\"/><boolean name=\"radiodash_cluster_art\" value=\"true\"/></map>"
            )

            // Even if legacy MG4Radio previously enabled cluster art in Settings.Global,
            // migration must keep cluster display disabled by default.
            app.mg4dash.radio.core.ClusterOverlay.setOn(ctx, true)
            assertTrue(app.mg4dash.radio.core.ClusterOverlay.isOn(ctx))

            val logosDir = File(dir, "files/fm_logos").apply { mkdirs() }
            File(logosDir, "FR_F220.png").writeBytes(byteArrayOf(1, 2, 3, 4))
            File(logosDir, "index").writeText("99300=FR_F220\n")

            val rep = LegacyRadioImporter.importFrom(ctx, store, dir)
            assertTrue(rep.imported)
            assertEquals(1, rep.analogFavorites)
            assertEquals(1, rep.dabStations)
            assertEquals(1, rep.fmLogosCopied)
            assertEquals(99300, store.fmChannelKhz)
            assertEquals(12, store.rdsConfig)
            assertEquals(3, store.dabAnnouncements)
            org.junit.Assert.assertFalse("Cluster overlay must stay disabled after legacy migration", app.mg4dash.radio.core.ClusterOverlay.isOn(ctx))
            org.junit.Assert.assertFalse(store.prefs.contains("radiodash_cluster_art"))
            assertTrue(store.prefs.getString("rd_fm_pi_map", "").orEmpty().contains("99300=F220"))
            assertTrue(File(ctx.filesDir, "fm_logos/FR_F220.png").isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun corruptedXmlPreventsLegacyMigratedAndBlocksStandaloneUninstall() {
        val ctx = RuntimeEnvironment.getApplication()
        RadioStore.resetForTest()
        ctx.getSharedPreferences(RadioStore.PREFS_NAME, 0).edit().clear().commit()
        val store = RadioStore.get(ctx)

        val dir = java.nio.file.Files.createTempDirectory("legacy_radio_corrupt").toFile()
        try {
            val spDir = File(dir, "shared_prefs").apply { mkdirs() }
            File(spDir, "radio_dash.xml").writeText("<map><unclosed>")

            val rep = LegacyRadioImporter.importIfNeeded(ctx, store, dir)
            org.junit.Assert.assertFalse("Corrupted XML must not report successful import", rep.imported)
            assertTrue("Corrupted XML must flag hadError", rep.hadError)
            org.junit.Assert.assertFalse("legacyMigrated must stay false on error", store.legacyMigrated)

            // Verify BridgeInstall.removeStandaloneRadioOnP refuses to uninstall standalone MG4Radio on import failure
            val fakePm = ctx.packageManager
            val shadowPm = org.robolectric.Shadows.shadowOf(fakePm)
            val pi = android.content.pm.PackageInfo().apply {
                packageName = app.mg4dash.radio.bridge.BridgeInstall.A9_PKG
                applicationInfo = android.content.pm.ApplicationInfo().apply {
                    packageName = app.mg4dash.radio.bridge.BridgeInstall.A9_PKG
                    flags = 0 // non-system standalone MG4Radio on _P
                }
            }
            shadowPm.installPackage(pi)
            var uninstalled = false
            val err = app.mg4dash.radio.bridge.BridgeInstall.removeStandaloneRadioOnP(
                c = ctx,
                pm = fakePm,
                store = store,
                importer = { rep },
                uninstaller = { uninstalled = true; null },
            )
            org.junit.Assert.assertNotNull("Failed import must abort standalone removal", err)
            org.junit.Assert.assertFalse("Standalone MG4Radio must NEVER be uninstalled when import fails", uninstalled)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun importsFavoritesAndStationsFromStockPServiceBinder() {
        val ctx = RuntimeEnvironment.getApplication()
        RadioStore.resetForTest()
        ctx.getSharedPreferences(RadioStore.PREFS_NAME, 0).edit().clear().commit()
        ctx.deleteDatabase("mg4dash_radio.db")
        val store = RadioStore.get(ctx)

        fun writeBean(p: android.os.Parcel, type: Int, khz: Int, name: String, fav: Boolean, sid: Long = 0L, eid: Int = 0, idx: Int = 0, ens: String = "") {
            p.writeByte(1) // mRadioEnable
            p.writeString(name) // mRadioName
            p.writeByte(0) // mIsRds
            p.writeString(null) // mRadioCover
            p.writeInt(khz) // mFrequencyKhz
            p.writeInt(type) // mRadioType (1=AM, 2=FM, 4=DAB)
            p.writeInt(1) // mRadioState
            p.writeByte(if (fav) 1 else 0) // mIsCollection
            p.writeString(null) // mSubStationName
            p.writeInt(0) // mRssi
            p.writeInt(eid) // mEnsembleId
            p.writeLong(sid) // mServiceId
            p.writeInt(10) // mPty
            p.writeInt(0) // mSecondaryServiceId
            p.writeInt(idx) // mFrequencyIndex
            p.writeCharArray(if (type == 4) name.toCharArray() else CharArray(0)) // mServiceName
            p.writeCharArray(if (type == 4) ens.toCharArray() else CharArray(0)) // mEnsembleName
            p.writeCharArray(CharArray(0)) // mDlPlus
            p.writeCharArray(CharArray(0)) // mDlsText
            p.writeByte(0) // mIsTitle
            p.writeInt(0) // mDabSlideShow
            p.writeInt(0) // mSubRadios
            p.writeString(null) // mRadioMetadata
        }

        val fakeBinder = object : android.os.Binder() {
            override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
                data.enforceInterface("com.saicmotor.sdk.radio.IRadioAppService")
                reply!!.writeNoException()
                when (code) {
                    7 -> { // getCollectionList(type)
                        val t = data.readInt()
                        if (t == 3) {
                            reply.writeInt(3)
                            reply.writeInt(1); writeBean(reply, 2, 99300, "NRJ", true)
                            reply.writeInt(1); writeBean(reply, 4, 195936, "FRANCE INTER", true, sid = 0xF201L, eid = 0xF001, idx = 12, ens = "M1")
                            reply.writeInt(1); writeBean(reply, 1, 864, "AM 864", true)
                        } else reply.writeInt(0)
                    }
                    22 -> { // getRadioList(type)
                        when (data.readInt()) {
                            2 -> {
                                reply.writeInt(2)
                                reply.writeInt(1); writeBean(reply, 2, 99300, "NRJ", true)
                                reply.writeInt(1); writeBean(reply, 2, 102700, "RTL", false)
                            }
                            4 -> {
                                reply.writeInt(1)
                                reply.writeInt(1); writeBean(reply, 4, 195936, "FRANCE INTER", true, sid = 0xF201L, eid = 0xF001, idx = 12, ens = "M1")
                            }
                            else -> reply.writeInt(0)
                        }
                    }
                    19 -> { // getCurrentRadioInfo()
                        reply.writeInt(1)
                        writeBean(reply, 2, 102700, "RTL", false)
                    }
                    else -> reply.writeInt(0)
                }
                return true
            }
        }

        val rep = LegacyRadioImporter.importFromStockPBinder(ctx, fakeBinder, store)
        assertTrue(rep.imported)
        org.junit.Assert.assertFalse(rep.hadError)
        assertEquals(2, rep.analogFavorites)
        assertEquals(1, rep.dabFavorites)
        assertEquals(2, rep.preScanned)
        assertEquals(1, rep.dabStations)
        assertEquals(app.mg4dash.radio.model.RadioBands.FM, store.band)
        assertEquals(102700, store.fmChannelKhz)
        assertEquals("NRJ", store.getFavorites(app.mg4dash.radio.model.RadioBands.FM).first().programService)
        assertEquals(0xF201L, store.getDabFavorites().first().serviceId)
        assertEquals("AM 864", store.getFavorites(app.mg4dash.radio.model.RadioBands.AM).first().programService)
    }

    @Test fun stockPDbFallbackParsesSwi133RoomSchemaAndRejectsUnknownSchema() {
        val ctx = RuntimeEnvironment.getApplication()
        val store = RadioStore.get(ctx)
        val root = File(ctx.cacheDir, "stock_p_swi133_${System.nanoTime()}").apply { mkdirs() }
        val dbDir = File(root, "databases").apply { mkdirs() }
        val dbFile = File(dbDir, "radio_database.db")
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        db.execSQL("CREATE TABLE RadioFavorite (selector BLOB, programInfo BLOB, type INTEGER, primaryId_type INTEGER, primaryId_value INTEGER)")
        db.execSQL("INSERT INTO RadioFavorite VALUES (NULL, NULL, 2, 1, 99900)")
        db.execSQL("INSERT INTO RadioFavorite VALUES (NULL, NULL, 1, 1, 864)")
        db.execSQL("CREATE TABLE DabRadioFavorite (dabRadioInfo BLOB, primaryId_serviceId INTEGER, primaryId_ensembleId INTEGER)")
        db.execSQL("INSERT INTO DabRadioFavorite VALUES (NULL, ${0xF201}, ${0xF001})")
        db.close()

        val rep = LegacyRadioImporter.importFromStockPDbFallback(ctx, store, root)
        assertTrue(rep.imported)
        org.junit.Assert.assertFalse(rep.hadError)
        assertEquals(2, rep.analogFavorites)
        assertEquals(1, rep.dabFavorites)
        assertTrue(store.getFavorites(app.mg4dash.radio.model.RadioBands.FM).any { it.channelNumber == 99900 })
        assertTrue(store.getFavorites(app.mg4dash.radio.model.RadioBands.AM).any { it.channelNumber == 864 })
        assertTrue(store.getDabFavorites().any { it.serviceId == 0xF201L && it.ensembleId == 0xF001 })

        // Unrecognized DB schema must fail (hadError=true, imported=false) so legacyMigrated is NEVER set falsely
        val badRoot = File(ctx.cacheDir, "stock_p_unknown_${System.nanoTime()}").apply { mkdirs() }
        val badDbFile = File(File(badRoot, "databases").apply { mkdirs() }, "radio_room.db")
        val badDb = SQLiteDatabase.openOrCreateDatabase(badDbFile, null)
        badDb.execSQL("CREATE TABLE room_master_table (id INTEGER, identity_hash TEXT)")
        badDb.close()
        val badRep = LegacyRadioImporter.importFromStockPDbFallback(ctx, store, badRoot)
        org.junit.Assert.assertFalse("Unrecognized DB must not report imported=true", badRep.imported)
        assertTrue("Unrecognized DB must report hadError=true", badRep.hadError)
    }

    @Test fun zeroByteXmlFlagsErrorAndDoesNotMarkMigrated() {
        val ctx = RuntimeEnvironment.getApplication()
        val store = RadioStore.get(ctx)
        val root = File(ctx.cacheDir, "legacy_zero_xml_${System.nanoTime()}").apply { mkdirs() }
        val sp = File(root, "shared_prefs").apply { mkdirs() }
        File(sp, "radio_dash.xml").writeBytes(ByteArray(0))

        val rep = LegacyRadioImporter.importIfNeeded(ctx, store, root)
        org.junit.Assert.assertFalse(rep.imported)
        assertTrue(rep.hadError)
        org.junit.Assert.assertFalse(store.legacyMigrated)
    }

    @Test fun stockPBinderSucceedsWhenCollection3FailsButPerBandFallbackWorks() {
        val ctx = RuntimeEnvironment.getApplication()
        val store = RadioStore.get(ctx)
        fun writeBean(p: android.os.Parcel, type: Int, khz: Int, name: String) {
            p.writeByte(1); p.writeString(name); p.writeByte(1); p.writeString(""); p.writeInt(khz)
            p.writeInt(type); p.writeInt(1); p.writeByte(1); p.writeString(""); p.writeInt(0)
            p.writeInt(0); p.writeLong(0L); p.writeInt(0); p.writeInt(0); p.writeInt(0)
            p.writeCharArray(name.toCharArray()); p.writeCharArray(CharArray(0))
            p.writeCharArray(CharArray(0)); p.writeCharArray(CharArray(0))
            p.writeByte(0); p.writeInt(0); p.writeInt(0); p.writeParcelable(null, 0)
        }
        val binder = object : android.os.Binder() {
            override fun onTransact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int): Boolean {
                data.enforceInterface("com.saicmotor.sdk.radio.IRadioAppService")
                if (code == 7) {
                    val t = data.readInt()
                    if (t == 3) return false // combined collection fails on some builds
                    reply!!.writeNoException()
                    if (t == 2) {
                        reply.writeInt(1); reply.writeInt(1); writeBean(reply, 2, 101500, "NOVA")
                    } else reply.writeInt(0)
                    return true
                }
                reply!!.writeNoException()
                reply.writeInt(0)
                return true
            }
        }
        val rep = LegacyRadioImporter.importFromStockPBinder(ctx, binder, store)
        assertTrue(rep.imported)
        org.junit.Assert.assertFalse("Per-band fallback succeeded so anyError must stay false", rep.hadError)
        assertEquals(1, rep.analogFavorites)
    }

    @Test fun importsDabJsonFoundHiddenBridgeOffMultiEnsembleAndMetaFiles() {
        val ctx = RuntimeEnvironment.getApplication()
        val store = RadioStore.get(ctx)
        // Pre-seed existing PI map and pre_scanned_table to verify merge (not overwrite) + hidden filtering
        store.prefs.edit().putString("rd_fm_pi_map", "91400=F202").commit()
        store.replacePreScanned(
            app.mg4dash.radio.model.RadioBands.FM,
            listOf(
                app.mg4dash.radio.model.RadioStation(91400, 0, app.mg4dash.radio.model.RadioBands.FM, "CULTURE"),
                app.mg4dash.radio.model.RadioStation(107700, 0, app.mg4dash.radio.model.RadioBands.FM, "107.7"),
            ),
        )
        app.mg4dash.radio.bridge.BridgeInstall.restoreOnPref(ctx, true)

        val root = File(ctx.cacheDir, "legacy_full_${System.nanoTime()}").apply { mkdirs() }
        val sp = File(root, "shared_prefs").apply { mkdirs() }
        // Real SAIC RadioDabStation Gson format uses m-prefixed field names
        File(sp, "com.saicmotor.radio.RadioStorage.xml").writeText(
            """
            <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
            <map>
                <int name="radio_band" value="4" />
                <string name="radio_dab_station">{"mServiceId":61953,"mServiceName":"FRANCE INTER","mEnsembleName":"M1","mEnsembleId":61441,"mFrequencyIndex":12,"mFrequencyChannel":195936,"mPty":10,"mType":1}</string>
            </map>
            """.trimIndent()
        )
        // Real MG4Radio DabCodes format uses multi-line `;`-delimited records
        File(sp, "radio_dash.xml").writeText(
            """
            <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
            <map>
                <boolean name="rd_bridge_on" value="false" />
                <string name="rd_fm_found">88200,99300,107700</string>
                <string name="rd_am_found">864,1206</string>
                <string name="rd_fm_hidden">107700</string>
                <string name="rd_am_hidden">585</string>
                <string name="rd_fav_dab_61953">61984;10;61442;25;1;216928;NRJ;M2&#10;61969;10;61442;25;1;216928;RTL;M2</string>
                <int name="rd_fav_pi_99300" value="61984" />
                <int name="rd_fav_at_99300" value="100300" />
            </map>
            """.trimIndent()
        )
        val logos = File(root, "files/fm_logos").apply { mkdirs() }
        File(logos, "index").writeText("99300=FR_F220\n")
        File(logos, "names").writeText("FR_F220=NRJ\n")
        File(logos, "seen").writeText("99300=29400000\n")
        File(logos, "F220.png").writeBytes(byteArrayOf(1, 2, 3))
        File(logos, "FR_F201.png").writeBytes(byteArrayOf(4, 5, 6))

        val rep = LegacyRadioImporter.importIfNeeded(ctx, store, root)
        assertTrue(rep.imported)
        org.junit.Assert.assertFalse(rep.hadError)
        assertEquals(61953L, store.getCurrentDab()?.serviceId)
        assertEquals("FRANCE INTER", store.getCurrentDab()?.serviceName)
        org.junit.Assert.assertFalse("rd_bridge_on=false must carry over to BridgeInstall", app.mg4dash.radio.bridge.BridgeInstall.isOn(ctx))
        // rd_fm_found merged with existing 91400, while hidden 107700 is excluded
        assertEquals(setOf(88200, 91400, 99300), store.getPreScanned(app.mg4dash.radio.model.RadioBands.FM).map { it.channelNumber }.toSet())
        assertEquals(setOf(864, 1206), store.getPreScanned(app.mg4dash.radio.model.RadioBands.AM).map { it.channelNumber }.toSet())
        assertEquals(setOf(107700), store.hiddenChannels(app.mg4dash.radio.model.RadioBands.FM))
        assertEquals(setOf(585), store.hiddenChannels(app.mg4dash.radio.model.RadioBands.AM))
        assertEquals(setOf(61984L, 61969L), store.dabFavCodes(61953L))
        store.rememberDabFavCode(61953L, 77777L)
        assertEquals(setOf(61984L, 61969L, 77777L), store.dabFavCodes(61953L))
        assertTrue("Existing MG4Radio DabCodes lines preserved", store.prefs.getString("rd_fav_dab_61953", "").orEmpty().contains(";NRJ;M2"))
        assertEquals(61984, store.fmFavPi(99300))
        assertEquals(100300, store.fmFavAt(99300))
        val mergedPi = store.prefs.getString("rd_fm_pi_map", "").orEmpty()
        assertTrue("Existing PI entry preserved: $mergedPi", "91400=F202" in mergedPi)
        assertTrue("Imported PI entry added: $mergedPi", "99300=F220" in mergedPi)
        assertTrue("Logos copied from fm_logos", rep.fmLogosCopied >= 2)
        assertTrue("names metadata file copied", File(ctx.filesDir, "fm_logos/names").isFile)
        assertTrue("seen metadata file copied", File(ctx.filesDir, "fm_logos/seen").isFile)

        // Multi-ensemble DAB+ favorites: same serviceId on two different ensembles are both preserved
        store.addDabFavorite(app.mg4dash.radio.model.DabStation(10, "INTER", 0xF201L, "M1-Paris", 0xF001, 12, 1, 195936))
        store.addDabFavorite(app.mg4dash.radio.model.DabStation(10, "INTER", 0xF201L, "M1-Lyon", 0xF002, 20, 1, 209936))
        assertEquals(2, store.getDabFavorites().count { it.serviceId == 0xF201L })
        store.removeDabFavorite(0xF201L, 0xF002)
        assertEquals(1, store.getDabFavorites().count { it.serviceId == 0xF201L })
        assertEquals(0xF001, store.getDabFavorites().first { it.serviceId == 0xF201L }.ensembleId)
        // Reset bridge pref for subsequent tests
        app.mg4dash.radio.bridge.BridgeInstall.restoreOnPref(ctx, true)
    }
}
