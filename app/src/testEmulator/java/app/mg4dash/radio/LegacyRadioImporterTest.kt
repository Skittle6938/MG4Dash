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
}
