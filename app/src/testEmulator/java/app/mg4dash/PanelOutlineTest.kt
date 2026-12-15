package app.mg4dash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.system.SettingsBackup
import app.mg4dash.ui.FadeOutline
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Home panel outline: faded, full or none, the old two-choice setting read as it was. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28])
class PanelOutlineTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(c)

    @Before fun clear() { prefs.raw.edit().clear().commit() }

    @Test fun theOldSettingKept() {
        assertEquals("faded by default", 0, prefs.panelOutline)
        prefs.raw.edit().putBoolean("panel_fade", false).commit()
        assertEquals("full, as chosen before", 1, prefs.panelOutline)
        prefs.raw.edit().putBoolean("panel_fade", true).commit()
        assertEquals(0, prefs.panelOutline)
    }

    @Test fun eachChoiceReadBack() {
        for (v in listOf(2, 1, 0, 2)) { prefs.panelOutline = v; assertEquals(v, prefs.panelOutline) }
    }

    @Test fun followsTheProfile() {
        assertTrue("panel_none" in Profiles.PERSONAL)
        assertTrue("panel_fade" in Profiles.PERSONAL)
    }

    @Test fun savedAndRestoredAndAnOldBackupReadRight() {
        prefs.panelOutline = 2
        val saved = JSONObject(SettingsBackup.build(c, SettingsBackup.Options(), "1.9.2"))
        prefs.panelOutline = 1
        SettingsBackup.restore(c, saved)
        assertEquals(2, prefs.panelOutline)
        // A backup made before "None": only panel_fade, read as it was then
        val old = JSONObject(saved.toString())
        old.getJSONObject("settings").remove("panel_none")
        old.getJSONObject("settings").put("panel_fade", false)
        SettingsBackup.restore(c, old)
        assertEquals(1, prefs.panelOutline)
    }

    private fun painted(d: android.graphics.drawable.Drawable): Int {
        val b = Bitmap.createBitmap(200, 120, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, 200, 120); d.draw(Canvas(b))
        val px = IntArray(200 * 120); b.getPixels(px, 0, 200, 0, 0, 200, 120)
        return px.count { it ushr 24 != 0 }
    }

    @Test fun noneDrawsNoLineButKeepsTheFill() {
        assertTrue("an outline", painted(FadeOutline(1f, 0xFFA0AEC0.toInt())) > 0)
        assertEquals("none: nothing", 0, painted(FadeOutline(1f, 0xFFA0AEC0.toInt(), stroke = false)))
        // Over a home picture: the card's fill only, no brighter edge
        val fill = 0x80000000.toInt()
        val b = Bitmap.createBitmap(200, 120, Bitmap.Config.ARGB_8888)
        FadeOutline(1f, 0xFFFFFFFF.toInt(), fill = fill, stroke = false).apply { setBounds(0, 0, 200, 120) }.draw(Canvas(b))
        assertEquals(fill, b.getPixel(1, 60))
        assertEquals(fill, b.getPixel(100, 60))
    }
}
