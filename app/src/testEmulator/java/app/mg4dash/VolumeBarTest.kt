package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import app.mg4dash.system.Prefs
import app.mg4dash.ui.PopupLeds
import app.mg4dash.ui.VolumeBar
import app.mg4dash.ui.VolumeBar.Do
import app.mg4dash.ui.VolumePanel
import app.mg4dash.ui.VolumePanel.Kind
import app.mg4dash.ui.VolumePanel.Shown
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** MG4Dash's volume bar, the car's kept shut (18/12). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VolumeBarTest {
    private val c get() = RuntimeEnvironment.getApplication()
    @After fun back() { Prefs(c).raw.edit().clear().commit() }

    private fun look(light: Boolean, style: Int) { Prefs(c).raw.edit().putInt("theme_mode", if (light) 2 else 1).putInt("theme_style", style).commit() }
    private fun draw(s: Shown): Bitmap = Bitmap.createBitmap(VolumePanel.W, VolumePanel.H, Bitmap.Config.ARGB_8888).also { VolumePanel(c).draw(Canvas(it), s) }

    /** As SystemUI: opened by a key's change, followed by its own slider's, nothing for an app's. */
    @Test fun opensAsTheCarsBar() {
        for (f in listOf(1024, 4097)) { assertEquals(Do.OPEN, VolumeBar.onChange(f, drawn = false, camera = false)); assertEquals("360° camera", Do.NOTHING, VolumeBar.onChange(f, false, camera = true)) }
        assertEquals(Do.FOLLOW, VolumeBar.onChange(100, drawn = true, camera = false))
        assertEquals(Do.NOTHING, VolumeBar.onChange(100, drawn = false, camera = false))
        assertEquals("MG4Dash's own changes", Do.NOTHING, VolumeBar.onChange(0, drawn = false, camera = false))
    }

    /** Always one bar, never two: able, wanted, the overlay active, the car's bar seen empty. */
    @Test fun alwaysOneBar() {
        assertTrue(VolumeBar.draws(able = true, wanted = true, active = true, empty = false))
        assertFalse("the overlay not there yet: the car's", VolumeBar.draws(able = true, wanted = true, active = false, empty = false))
        assertTrue("switched off, or another home: until SystemUI's next start", VolumeBar.draws(able = true, wanted = false, active = false, empty = true))
        assertFalse(VolumeBar.draws(able = true, wanted = false, active = true, empty = false)); assertFalse(VolumeBar.draws(able = false, wanted = true, active = true, empty = true))
    }

    @Test fun kinds() {
        assertEquals(Kind.MEDIA, VolumeBar.kind(0, 1, null)); assertEquals(Kind.PHONE, VolumeBar.kind(1, 2, null)); assertEquals(Kind.RINGTONE, VolumeBar.kind(3, 6, null))
        assertEquals(Kind.GUIDANCE, VolumeBar.kind(2, 12, null)); assertEquals(Kind.VOICE, VolumeBar.kind(2, 11, Kind.GUIDANCE)); assertEquals(Kind.VOICE, VolumeBar.kind(2, 16, null))
        assertEquals("its usage unknown: as before", Kind.GUIDANCE, VolumeBar.kind(2, -1, Kind.GUIDANCE)); assertEquals(Kind.VOICE, VolumeBar.kind(2, -1, Kind.MEDIA))
        assertNull(VolumeBar.kind(-1, 1, Kind.MEDIA))
    }

    /** The older firmwares' SystemUI opens no bar over some screens. */
    @Test fun notOverTheScreensLeftAlone() {
        for (p in listOf("com.saicmotor.hmi.aroundview", "com.saicmotor.voicevui", "com.saicmotor.hmi.setupwizard")) assertTrue(p, VolumeBar.leftAlone(p, "x"))
        assertTrue(VolumeBar.leftAlone("com.saicmotor.hmi.btcall", "com.saicmotor.hmi.btcall.ECallActivity"))
        assertFalse(VolumeBar.leftAlone("com.saicmotor.hmi.btcall", "com.saicmotor.hmi.btcall.MainActivity")); assertFalse(VolumeBar.leftAlone(null, null))
    }

    @Test fun theCarsBarInTheWindowList() {
        val list = """
            Window #2 Window{d6bd15d u0 com.android.systemui}:
              mFrame=[20,12][100,60] last=[20,12][100,60]
            Window #3 Window{d5d2fd0 u0 VolumeDialogImpl}:
              mHasSurface=true isReadyForDisplay()=true mWindowRemovalAllowed=false
              mFrame=[0,0][1920,200] last=[0,0][1920,200]
            Window #4 Window{9afe141 u0 NavigationBar}:
        """.trimIndent().lines()
        assertArrayEquals(intArrayOf(0, 0, 1920, 200), PopupLeds.frameIn(list, "VolumeDialogImpl"))
        assertNull("MG4Dash's own window is not the car's", PopupLeds.frameIn(listOf("Window #0 Window{1 u0 MG4Dash volume bar}:", "mHasSurface=true", "mFrame=[0,0][1920,180] last="), "VolumeDialogImpl"))
    }

    /** The finger gives the level drawn under it, the ends beyond the track, never under the volume's least. */
    @Test fun theLevelUnderTheFinger() {
        for (max in listOf(7, 32, 40)) for (l in 0..max) assertEquals(l, VolumePanel.levelAt(VolumePanel.thumbX(Shown(Kind.MEDIA, l, max)), 0, max))
        assertEquals(0, VolumePanel.levelAt(60f, 0, 32)); assertEquals(1, VolumePanel.levelAt(60f, 1, 32)); assertEquals(32, VolumePanel.levelAt(1900f, 0, 32))
        assertEquals(1090f, VolumePanel.thumbX(Shown(Kind.MEDIA, 16, 32)), 0f); assertEquals(VolumePanel.TRACK_R, VolumePanel.thumbX(Shown(Kind.PHONE, 40, 32)), 0f)
    }

    /** A tap on the icon, the name or the number sets nothing (the number is at the loud end). */
    @Test fun onlyTheTrackTakesTheFinger() {
        for (x in listOf(0f, 70f, 200f, 370f, 1835f, 1870f, 1919f)) assertFalse("$x", VolumePanel.onTrack(x))
        for (x in listOf(400f, 420f, 1000f, 1760f, 1780f)) assertTrue("$x", VolumePanel.onTrack(x))
    }

    /** Every name in every language in its room, at 28 or a little less. */
    @Test fun namesFit() {
        val p = android.graphics.Paint().apply { typeface = android.graphics.Typeface.create("sans-serif-medium", 0); textSize = 28f }
        for (lang in listOf("en", "fr", "de", "es", "it", "nl", "tr", "cs", "el")) {
            val l = c.createConfigurationContext(android.content.res.Configuration(c.resources.configuration).apply { setLocale(java.util.Locale(lang)) })
            for (k in Kind.values()) assertTrue("$lang ${l.getString(k.label)} ${p.measureText(l.getString(k.label))}", p.measureText(l.getString(k.label)) <= VolumePanel.NAME_W)
        }
    }

    /** Opaque everywhere in every look, all its states saved. */
    @Test fun opaqueInEveryLook() {
        val dir = File("build/screenshots/volume").apply { mkdirs() }
        for (style in 1..2) for (light in listOf(false, true)) {
            look(light, style)
            val states = listOf(Shown(Kind.MEDIA, 12, 32), Shown(Kind.GUIDANCE, 8, 32), Shown(Kind.PHONE, 20, 32), Shown(Kind.RINGTONE, 16, 32), Shown(Kind.VOICE, 32, 32), Shown(Kind.MEDIA, 0, 32))
            val sheet = Bitmap.createBitmap(VolumePanel.W, states.size * 110, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF808080.toInt()) }
            states.forEachIndexed { i, s ->
                val b = draw(s); Canvas(sheet).drawBitmap(b, 0f, i * 110f, null)
                val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
                assertTrue("style $style light $light $s", px.all { Color.alpha(it) == 255 })
            }
            assertNotEquals("the track shows", sheet.getPixel(1500, 45), sheet.getPixel(1500, 20))
            assertNotEquals("the level shows", sheet.getPixel(500, 45), sheet.getPixel(1500, 45))
            sheet.compress(Bitmap.CompressFormat.PNG, 100, File(dir, "${if (style == 2) "soft" else "classic"}_${if (light) "light" else "dark"}.png").outputStream())
        }
    }

    /** On by default, one choice for the car. */
    @Test fun setting() {
        assertTrue(Prefs(c).volumeBar); assertTrue("volume_bar" in app.mg4dash.system.Profiles.SHARED)
    }
}
