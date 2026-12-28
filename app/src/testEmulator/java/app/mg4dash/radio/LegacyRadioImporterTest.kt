package app.mg4dash.radio

import app.mg4dash.radio.store.LegacyRadioImporter
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
}
