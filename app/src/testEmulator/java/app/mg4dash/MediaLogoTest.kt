package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadata
import android.os.Looper
import android.view.View
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Prefs
import app.mg4dash.ui.MediaStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** FM station logos sent by Radio Dash (#210): never taken for a blank thumbnail, shown like any cover. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class MediaLogoTest {
    private fun plain(colour: Int) = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }
    private fun md(art: Bitmap?, kind: String?) = MediaMetadata.Builder().apply {
        putString(MediaMetadata.METADATA_KEY_TITLE, "FM 87.80")
        art?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
        kind?.let { putString(MediaHub.ART_KIND, it) }
    }.build()

    @Test fun aOneColourLogoIsKeptOnlyWhenMarkedAsALogo() {
        val (logo, isLogo) = MediaHub.sessionArt(md(plain(Color.WHITE), "logo"))
        assertNotNull(logo); assertTrue(isLogo)
        val (thumb, notLogo) = MediaHub.sessionArt(md(plain(Color.WHITE), null))
        assertNull("blank Bluetooth thumbnail (#36)", thumb); assertFalse(notLogo)
        val (cover, coverLogo) = MediaHub.sessionArt(md(plain(Color.WHITE), "cover"))
        assertNull(cover); assertFalse(coverLogo)
    }

    @Test fun theLogoFlagGoesWithThePicture() {
        val logo = plain(Color.RED)
        val before = MediaHub.NowPlaying(available = true, art = logo, artLogo = true)
        // The session publishes metadata without a picture
        val (none, noneLogo) = MediaHub.sessionArt(md(null, "logo"))
        assertNull(none); assertFalse(noneLogo)
        assertEquals(null to false, MediaHub.keptArt(none, noneLogo, before, sameTrack = false))
        // Same station still: the logo stays, still a logo
        val kept = MediaHub.keptArt(none, noneLogo, before, sameTrack = true)
        assertSame(logo, kept.first); assertTrue(kept.second)
        // A new cover replaces it: no longer a logo
        val cover = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        assertEquals(cover to false, MediaHub.keptArt(cover, false, before, sameTrack = true))
    }

    @Test fun seeThroughPartsTakeTheBackground() {
        val logo = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).apply { setPixel(5, 5, Color.RED) }
        val out = MediaStyle.onBackground(logo, Color.BLUE)
        assertEquals(Color.BLUE, out.getPixel(0, 0))
        assertEquals(Color.RED, out.getPixel(5, 5))
        assertSame("once per logo", out, MediaStyle.onBackground(logo, Color.BLUE))
    }

    /** RTL's shape (1991 × 1288) in a 320 square with see-through margins, a marker in each corner of the visible part. */
    private fun rtlLike(): Bitmap = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b); val p = Paint()
        val h = 320 * 1288 / 1991; val top = (320 - h) / 2
        p.color = 0xFFE00D1D.toInt(); c.drawRect(0f, top.toFloat(), 320f, (top + h).toFloat(), p)
        p.color = Color.GREEN
        for ((x, y) in listOf(0 to top, 300 to top, 0 to top + h - 20, 300 to top + h - 20)) c.drawRect(x.toFloat(), y.toFloat(), x + 20f, y + 20f, p)
    }

    @Test fun aLogoLosesItsEmptyMarginsAndIsNeverCropped() {
        val src = rtlLike()
        val logo = MediaStyle.logo(src, Color.BLACK)
        assertEquals(320, logo.art.width); assertEquals(320 * 1288 / 1991, logo.art.height)
        assertNull("no see-through part left: no background put behind", logo.edge)
        assertSame("once per logo", logo, MediaStyle.logo(src, Color.BLACK))
        // A see-through letter: the background goes behind it, and the button colour comes from the logo, not the background
        val letters = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888).apply { for (x in 10 until 30) for (y in 5 until 45) setPixel(x, y, 0xFFE00D1D.toInt()) }
        val l = MediaStyle.logo(letters, 0xFF06090F.toInt())
        assertEquals(20, l.art.width); assertEquals(40, l.art.height)
        val hollow = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888).apply { for (x in 0 until 60) for (y in 0 until 60) if (x < 6 || y < 6 || x > 53 || y > 53) setPixel(x, y, Color.RED) }
        val hl = MediaStyle.logo(hollow, 0xFF06090F.toInt())
        assertEquals(0xFF06090F.toInt(), hl.edge); assertEquals(0xFF06090F.toInt(), hl.art.getPixel(30, 30))
    }

    @Test fun buttonColourFromALogoStaysReadable() {
        // White background logo with a red mark: the button takes the red, lifted (as for covers), never the white
        val logo = plain(Color.WHITE).apply { for (x in 20 until 80) for (y in 20 until 80) setPixel(x, y, 0xFFB00020.toInt()) }
        val vivid = MediaStyle.vividColor(MediaStyle.onBackground(logo, Color.BLACK))!!
        val hsv = FloatArray(3).also { Color.colorToHSV(vivid, it) }
        assertTrue(hsv[0] < 20f || hsv[0] > 340f); assertTrue(hsv[1] >= .65f && hsv[2] >= .85f)
        // Black, white or grey only (a see-through monochrome logo on the dark background): no colour, the theme's accent
        val grey = Bitmap.createBitmap(60, 20, Bitmap.Config.ARGB_8888).apply { for (x in 0 until 30) for (y in 0 until 20) setPixel(x, y, Color.WHITE) }
        assertNull(MediaStyle.vividColor(MediaStyle.onBackground(grey, 0xFF0B0E14.toInt())))
    }

    /** A wide see-through logo on the home media card, dark and light: build/screenshots/media_logo_<theme>.png. */
    @Test fun wideSeeThroughLogoOnTheMediaCard() {
        val logo = rtlLike()
        val app = RuntimeEnvironment.getApplication()
        for ((theme, look) in listOf(1 to "dark", 2 to "light")) {
            Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", theme).commit()
            val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            (f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>).value = MediaHub.NowPlaying(available = true,
                packageName = "com.saicmotor.radio", source = "Radio FM", title = "RADIO", artist = "FM 98.20", art = logo, artLogo = true,
                playing = true, analog = true)
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            val root = a.window.decorView
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1920, 720)
            val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bmp))
            File(File("build/screenshots").apply { mkdirs() }, "media_logo_$look.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            // The logo's red is on the screen: the logo is shown, not dropped as blank
            var red = 0
            for (x in 0 until 1920 step 4) for (y in 0 until 720 step 4) bmp.getPixel(x, y).let { if (Color.red(it) > 180 && Color.green(it) < 60 && Color.blue(it) < 80) red++ }
            assertTrue("logo shown ($look)", red > 200)
            // The whole logo: its four corner markers are on the screen (no band cropped off)
            val greens = mutableListOf<Pair<Int, Int>>()
            for (x in 0 until 1920 step 2) for (y in 0 until 720 step 2) bmp.getPixel(x, y).let { if (Color.green(it) > 180 && Color.red(it) < 80 && Color.blue(it) < 80) greens += x to y }
            assertTrue("markers ($look)", greens.size > 8)
            val xs = greens.map { it.first }; val ys = greens.map { it.second }
            val midX = (xs.min() + xs.max()) / 2; val midY = (ys.min() + ys.max()) / 2
            assertEquals("four corners ($look)", 4, greens.map { (it.first < midX) to (it.second < midY) }.toSet().size)
            a.finish()
        }
    }
}
