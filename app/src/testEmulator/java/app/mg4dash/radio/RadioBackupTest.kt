package app.mg4dash.radio

import app.mg4dash.radio.bridge.BridgeInstall
import app.mg4dash.radio.core.ClusterOverlay
import app.mg4dash.radio.core.DabFallback
import app.mg4dash.radio.model.DabAnnouncementFlags
import app.mg4dash.radio.model.DabStation
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RadioStation
import app.mg4dash.radio.model.RdsFlags
import app.mg4dash.radio.store.RadioStore
import app.mg4dash.system.SettingsBackup
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RadioBackupTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        RadioStore.resetForTest()
        ctx.getSharedPreferences(RadioStore.PREFS_NAME, 0).edit().clear().commit()
    }

    @Test fun backupAndRestoreRoundTripsAllRadioDataAndSettings() {
        val store = RadioStore.get(ctx)
        store.band = RadioBands.DAB
        store.fmChannelKhz = 99300
        store.amChannelKhz = 864
        store.favOnly = false
        store.rdsConfig = RdsFlags.AF or RdsFlags.TA
        store.dabAnnouncements = DabAnnouncementFlags.ALARM or DabAnnouncementFlags.NEWS
        store.setAmName(864, "France Bleu")
        store.setFmName(99300, "NRJ")
        store.saveFavoriteOrder(RadioBands.FM, listOf(102700L, 99300L))
        store.addFavorite(RadioStation(99300, 0, RadioBands.FM, "NRJ"))
        store.addFavorite(RadioStation(102700, 0, RadioBands.FM, "RTL"))
        store.addFavorite(RadioStation(864, 0, RadioBands.AM, "France Bleu"))
        store.replacePreScanned(RadioBands.FM, listOf(RadioStation(99300, 0, RadioBands.FM, "NRJ")))
        store.addDabFavorite(DabStation(10, "FRANCE INTER", 0xF201L, "M1", 0xF001, 12, 1, 195936))
        store.replaceDabStations(listOf(DabStation(10, "FRANCE INTER", 0xF201L, "M1", 0xF001, 12, 1, 195936)))
        DabFallback.setOn(ctx, true)
        ClusterOverlay.setOn(ctx, true)
        ClusterOverlay.setFadeOn(ctx, true)
        BridgeInstall.restoreOnPref(ctx, false)

        val jsonText = SettingsBackup.build(ctx, SettingsBackup.Options(history = true, haToken = false), "1.9.3")
        val json = JSONObject(jsonText)
        assertTrue("backup contains radio object", json.has("radio"))

        // Wipe local radio state completely (cluster returns to default false)
        RadioStore.resetForTest()
        ctx.getSharedPreferences(RadioStore.PREFS_NAME, 0).edit().clear().commit()
        ctx.deleteDatabase("mg4dash_radio.db")
        DabFallback.setOn(ctx, false)
        android.provider.Settings.Global.putString(ctx.contentResolver, app.mg4dash.radio.core.ClusterPolicy.PREF_KEY, null)
        assertFalse("Cluster overlay must default to false", ClusterOverlay.isOn(ctx))
        ClusterOverlay.setFadeOn(ctx, false)
        BridgeInstall.restoreOnPref(ctx, true)

        assertTrue(SettingsBackup.restore(ctx, json))

        val restored = RadioStore.get(ctx)
        assertEquals(RadioBands.DAB, restored.band)
        assertEquals(99300, restored.fmChannelKhz)
        assertEquals(864, restored.amChannelKhz)
        assertFalse(restored.favOnly)
        assertEquals(RdsFlags.AF or RdsFlags.TA, restored.rdsConfig)
        assertEquals(DabAnnouncementFlags.ALARM or DabAnnouncementFlags.NEWS, restored.dabAnnouncements)
        assertEquals("France Bleu", restored.amName(864))
        assertEquals("NRJ", restored.fmName(99300))
        assertEquals(listOf(102700L, 99300L), restored.favoriteOrder(RadioBands.FM))
        assertEquals(2, restored.getFavorites(RadioBands.FM).size)
        assertEquals(1, restored.getFavorites(RadioBands.AM).size)
        assertEquals(1, restored.getPreScanned(RadioBands.FM).size)
        assertEquals(1, restored.getDabFavorites().size)
        assertEquals(0xF201L, restored.getDabFavorites()[0].serviceId)
        assertEquals(1, restored.getDabStations().size)
        assertTrue(DabFallback.isOn(ctx))
        assertTrue(ClusterOverlay.isOn(ctx))
        assertTrue(ClusterOverlay.isFadeOn(ctx))
        assertTrue("BridgeInstall must always stay enabled after restore", BridgeInstall.isOn(ctx))
        assertTrue("restored installs skip legacy importer", restored.legacyMigrated)
    }

    @Test fun restoreKeepsClusterOffWhenFalseOrAbsent() {
        // Pre-enable cluster locally, then restore a backup with cluster_art=false and one without cluster_art
        ClusterOverlay.setOn(ctx, true)
        assertTrue(ClusterOverlay.isOn(ctx))

        val withFalse = JSONObject(SettingsBackup.build(ctx, SettingsBackup.Options(history = false, haToken = false), "1.9.3"))
        withFalse.getJSONObject("radio").put("cluster_art", false)
        assertTrue(SettingsBackup.restore(ctx, withFalse))
        assertFalse("cluster_art=false must disable cluster overlay", ClusterOverlay.isOn(ctx))

        ClusterOverlay.setOn(ctx, true)
        val withoutKey = JSONObject(SettingsBackup.build(ctx, SettingsBackup.Options(history = false, haToken = false), "1.9.3"))
        withoutKey.getJSONObject("radio").remove("cluster_art")
        assertTrue(SettingsBackup.restore(ctx, withoutKey))
        assertFalse("absent cluster_art must default to false", ClusterOverlay.isOn(ctx))
    }
}
