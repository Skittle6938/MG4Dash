package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import app.mg4dash.system.Firmware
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

/** The volume bar in MG4Dash's style over the car's (18/12). */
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

    @Test fun kinds() {
        assertEquals(Kind.MEDIA, VolumeBar.kind(0, 1, null)); assertEquals(Kind.PHONE, VolumeBar.kind(1, 2, null)); assertEquals(Kind.RINGTONE, VolumeBar.kind(3, 6, null))
        assertEquals(Kind.GUIDANCE, VolumeBar.kind(2, 12, null)); assertEquals(Kind.VOICE, VolumeBar.kind(2, 11, Kind.GUIDANCE)); assertEquals(Kind.VOICE, VolumeBar.kind(2, 16, null))
        assertEquals("its usage unknown: as before", Kind.GUIDANCE, VolumeBar.kind(2, -1, Kind.GUIDANCE)); assertEquals(Kind.VOICE, VolumeBar.kind(2, -1, Kind.MEDIA))
        assertNull(VolumeBar.kind(-1, 1, Kind.MEDIA))
    }

    /** Never alone on the screen: gone with the car's bar, or when it did not come. */
    @Test fun goesWithTheCarsBar() {
        assertFalse("not listed yet", VolumeBar.over(listed = false, seen = false, since = 350)); assertTrue("never came", VolumeBar.over(false, false, 700))
        assertFalse(VolumeBar.over(listed = true, seen = true, since = 10_000)); assertTrue("closed early by a touch", VolumeBar.over(false, true, 400))
        assertEquals(120L, VolumeBar.nextLook(seen = false, since = 350, closing = false)); assertEquals(1_000L, VolumeBar.nextLook(true, 400, false))
        assertEquals(380L, VolumeBar.nextLook(true, 2_500, false)); assertEquals(120L, VolumeBar.nextLook(true, 2_900, false)); assertEquals(120L, VolumeBar.nextLook(true, 400, closing = true))
    }

    /** Only over the bar measured. */
    @Test fun onlyTheMeasuredSystemUi() {
        assertTrue(VolumeBar.fits(Firmware.Family.A9, "A9_Systemui_V1.0.0.222"))
        for (v in listOf("A9_Systemui_V1.0.0.223", "A9_Systemui_V1.0.0.22", null)) assertFalse("$v", VolumeBar.fits(Firmware.Family.A9, v))
        assertFalse(VolumeBar.fits(Firmware.Family.LEGACY, "A9_Systemui_V1.0.0.222"))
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

    /** The car's thumb under ours: measured at level 6 of 32, 495. */
    @Test fun theThumbOverTheCars() {
        assertEquals(495f, VolumePanel.thumbX(Shown(Kind.MEDIA, 6, 32)), 1f)
        assertEquals(VolumePanel.TRACK_L, VolumePanel.thumbX(Shown(Kind.MEDIA, 0, 32)), 0f); assertEquals(VolumePanel.TRACK_R, VolumePanel.thumbX(Shown(Kind.PHONE, 40, 32)), 0f)
    }

    /** Opaque everywhere in every look (the car's bar is under it), all its states saved. */
    @Test fun opaqueInEveryLook() {
        val dir = File("build/screenshots/volume").apply { mkdirs() }
        for (style in 1..2) for (light in listOf(false, true)) {
            look(light, style)
            val states = listOf(Shown(Kind.MEDIA, 12, 32), Shown(Kind.GUIDANCE, 8, 32), Shown(Kind.PHONE, 20, 32), Shown(Kind.RINGTONE, 16, 32), Shown(Kind.VOICE, 32, 32), Shown(Kind.MEDIA, 0, 32))
            val sheet = Bitmap.createBitmap(VolumePanel.W, states.size * 200, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF808080.toInt()) }
            states.forEachIndexed { i, s ->
                val b = draw(s); Canvas(sheet).drawBitmap(b, 0f, i * 200f, null)
                val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
                assertTrue("style $style light $light $s", px.all { Color.alpha(it) == 255 })
            }
            assertNotEquals("the track shows", sheet.getPixel(1500, 120), sheet.getPixel(1500, 60))
            assertNotEquals("the level shows", sheet.getPixel(300, 120), sheet.getPixel(1500, 120))
            sheet.compress(Bitmap.CompressFormat.PNG, 100, File(dir, "${if (style == 2) "soft" else "classic"}_${if (light) "light" else "dark"}.png").outputStream())
        }
    }

    /** On by default, one choice for the car. */
    @Test fun setting() {
        assertTrue(Prefs(c).volumeBar); assertTrue("volume_bar" in app.mg4dash.system.Profiles.SHARED)
    }
}
