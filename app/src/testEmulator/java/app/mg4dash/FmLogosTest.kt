package app.mg4dash

import android.provider.Settings
import app.mg4dash.system.FmLogos
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #210, 12/12: the FM logos' options and their Settings.Global contract with Radio Dash. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FmLogosTest {
    private val c get() = RuntimeEnvironment.getApplication()

    @Test fun defaults() {
        Prefs(c).raw.edit().clear().commit()
        assertEquals("logo on the right", 0, Prefs(c).fmLogoStyle)
        assertTrue("download on", Prefs(c).fmLogosDownload)
    }

    @Test fun downloadWrittenOnlyOnAChange() {
        Prefs(c).raw.edit().clear().commit()
        val writes = mutableListOf<Pair<String, String>>()
        val put = { k: String, v: String -> writes += k to v; Unit }
        FmLogos.setDownload(c, true, put)
        assertEquals("unchanged: nothing written", emptyList<Pair<String, String>>(), writes)
        FmLogos.setDownload(c, false, put)
        FmLogos.setDownload(c, false, put)
        FmLogos.setDownload(c, true, put)
        assertEquals(listOf(FmLogos.KEY_DOWNLOAD to "0", FmLogos.KEY_DOWNLOAD to "1"), writes)
    }

    @Test fun clearWritesTheTime() {
        val writes = mutableListOf<Pair<String, String>>()
        FmLogos.clear(c, 1_765_500_000_000L) { k, v -> writes += k to v }
        assertEquals(listOf(FmLogos.KEY_CLEAR to "1765500000000"), writes)
    }

    @Test fun cacheReadIncludingDamagedValues() {
        assertEquals(12 to 184320L, FmLogos.parseCache("12;184320"))
        assertEquals(0 to 0L, FmLogos.parseCache("0;0"))
        assertEquals(3 to 10L, FmLogos.parseCache(" 3 ; 10 "))
        for (bad in listOf(null, "", "12", "12;", ";5", "a;b", "12;184320;1", "-1;5", "5;-1", "1.5;3", "99999999999;1"))
            assertNull("'$bad'", FmLogos.parseCache(bad))
    }

    @Test fun lineHiddenWhenAbsent() {
        Settings.Global.putString(c.contentResolver, FmLogos.KEY_CACHE, null)
        assertNull(FmLogos.cache(c))
        Settings.Global.putString(c.contentResolver, FmLogos.KEY_CACHE, "12;184320")
        assertEquals(12 to 184320L, FmLogos.cache(c))
        Settings.Global.putString(c.contentResolver, FmLogos.KEY_CACHE, "abîmé")
        assertNull(FmLogos.cache(c))
    }
}
