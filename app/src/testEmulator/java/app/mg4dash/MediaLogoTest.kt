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
import app.mg4dash.ui.Themes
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

    @Test fun aDabStationKeepsItsPictureWhenTheRadioTextChanges() {
        val radio = "com.saicmotor.radio"
        val before = MediaHub.NowPlaying(available = true, packageName = radio, title = "STATION", artist = "Song A", art = plain(Color.RED), artLogo = true)
        assertTrue(MediaHub.samePicture(radio, false, before, "STATION", "Song B", "STATION|Song A"))
        assertFalse("another station", MediaHub.samePicture(radio, false, before, "OTHER", "Song B", "STATION|Song A"))
        assertFalse("FM keeps the track rule", MediaHub.samePicture(radio, true, before.copy(analog = true), "STATION", "Song B", "STATION|Song A"))
        assertFalse("from another source", MediaHub.samePicture(radio, false, before.copy(packageName = "x"), "STATION", "Song B", null))
        assertTrue("same track elsewhere", MediaHub.samePicture("x", false, before, "T", "A", "T|A"))
        assertFalse(MediaHub.samePicture("x", false, before, "T", "B", "T|A"))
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
        assertEquals("see-through: the panel shows", Color.TRANSPARENT, hl.edge); assertEquals(0, Color.alpha(hl.art.getPixel(30, 30)))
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

    /** Home render with [now]; the media card's bounds on the screen. */
    private fun home(theme: Int, now: MediaHub.NowPlaying): Pair<Bitmap, android.graphics.Rect> {
        val app = RuntimeEnvironment.getApplication()
        Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", theme).commit()
        val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>).value = now
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
        val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val card = a.findViewById<View>(R.id.mediaCard)
        val at = IntArray(2); card.getLocationInWindow(at)
        a.finish()
        return bmp to android.graphics.Rect(at[0], at[1], at[0] + card.width, at[1] + card.height)
    }

    /** Size C (always 70 %) on the right, centred above the buttons, the card as without a picture (11/12). */
    @Test fun logoIsSizeCAtTheTopRightUnderNoText() {
        val square = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).also { b -> Canvas(b).drawCircle(150f, 150f, 148f, Paint().apply { color = 0xFF1E88E5.toInt() }) }
        val opaque = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF6A1B9A.toInt()) }
        val app = RuntimeEnvironment.getApplication()
        for ((theme, look) in listOf(1 to "dark", 2 to "light")) for ((name, logo) in listOf("wide" to seeThroughLetters(), "square" to square, "opaque" to opaque)) {
            Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", theme).commit()
            val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            (f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>).value = MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio",
                source = "Radio FM", title = "Radio Fictive", artist = "FM 98.20", radioText = "Le direct", playing = true, analog = true, art = logo, artLogo = true)
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            val root = a.window.decorView
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1920, 720)
            repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            val ms = MainActivity::class.java.getDeclaredField("mediaStyle").apply { isAccessible = true }.get(a) as MediaStyle
            val card = a.findViewById<View>(R.id.mediaCard)
            val big = card.width to card.height
            for ((size, wide) in listOf(big to true, (big.first * 2 / 3 to big.second) to false)) {
                fun place() {
                    card.measure(View.MeasureSpec.makeMeasureSpec(size.first, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(size.second, View.MeasureSpec.EXACTLY))
                    card.layout(0, 0, size.first, size.second)
                }
                place(); shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS); place()
                val shot = Bitmap.createBitmap(size.first, size.second, Bitmap.Config.ARGB_8888)
                Canvas(shot).apply { drawColor(if (theme == 2) 0xFFE9EDF2.toInt() else 0xFF06090F.toInt()); card.draw(this) }
                File(File("build/screenshots").apply { mkdirs() }, "media_logo_c_${look}_${name}_${if (wide) "wide" else "narrow"}.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
                val box = ms.logoBox!!
                val frame = (a.findViewById<View>(R.id.mediaTitle).parent as View).parent as View
                val inset = 3f
                val fw = frame.width - 2 * inset; val fh = frame.height - 2 * inset
                val fit = minOf(fw / logo.width, fh / logo.height)
                val tag = "$look $name ${if (wide) "wide" else "narrow"}"
                assertEquals("always 50 % ($tag)", MediaStyle.LOGO_SCALE, maxOf(box.width() / fw, box.height() / fh), 0.01f)
                assertEquals("as far from the right edge as from the top ($tag)", box.top, frame.width - box.right, 1.5f)
                val ta = IntArray(2); a.findViewById<View>(R.id.mediaTitle).getLocationInWindow(ta); val fa0 = IntArray(2); frame.getLocationInWindow(fa0)
                assertEquals("top right, the card's text margin from the top ($tag)", (ta[0] - fa0[0]).toFloat(), box.top, 1.5f)
                // The same whatever the texts: a long name, no RDS text
                val before = android.graphics.RectF(box)
                a.findViewById<android.widget.TextView>(R.id.mediaTitle).text = "Une station au nom vraiment très long pour voir"
                ms.radioLines(true, "")
                place(); shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS); place()
                assertEquals("same box with other texts ($tag)", before, ms.logoBox)
                a.findViewById<android.widget.TextView>(R.id.mediaTitle).text = "Radio Fictive"
                ms.radioLines(true, "Le direct")
            }
            // Texts in the theme's colours (12/12)
            assertEquals("title ($look)", Themes.color(a, R.color.text_value), a.findViewById<android.widget.TextView>(R.id.mediaTitle).currentTextColor)
            a.finish()
        }
    }

    /** The texts' places, colours and the darkening of a card showing [now]. */
    private data class Look(val title: Int, val sub: Int, val rds: Int, val titleColour: Int, val rdsColour: Int, val shade: Int, val alpha: Int, val value: Int,
        val subColour: Int = 0, val subSize: Float = 0f, val titleSize: Float = 0f, val scale: android.widget.ImageView.ScaleType? = null, val logoBox: android.graphics.RectF? = null)
    private fun look(theme: Int, now: MediaHub.NowPlaying, style: Int = 0): Look {
        val app = RuntimeEnvironment.getApplication()
        Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", theme).putInt("fm_logo_style", style).commit()
        val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>).value = now
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        val title = a.findViewById<android.widget.TextView>(R.id.mediaTitle)
        val column = title.parent as android.view.ViewGroup
        val sub = column.getChildAt(column.indexOfChild(title) + 1)
        val rds = column.getChildAt(column.indexOfChild(title) + 2) as android.widget.TextView
        fun y(v: View) = IntArray(2).also { v.getLocationInWindow(it) }[1]
        val ms = MainActivity::class.java.getDeclaredField("mediaStyle").apply { isAccessible = true }.get(a) as MediaStyle
        val shade = MediaStyle::class.java.getDeclaredField("shade").apply { isAccessible = true }.get(ms) as View
        val picture = MediaStyle::class.java.getDeclaredField("picture").apply { isAccessible = true }.get(ms) as android.widget.ImageView
        val out = Look(y(title), y(sub), y(rds), title.currentTextColor, rds.currentTextColor, shade.visibility, picture.imageAlpha, Themes.color(a, R.color.text_value),
            (sub as? android.widget.TextView)?.currentTextColor ?: 0, (sub as? android.widget.TextView)?.textSize ?: 0f, title.textSize, picture.scaleType, ms.logoBox?.let { android.graphics.RectF(it) })
        a.finish()
        return out
    }

    /** An FM logo (12/12): texts placed as on a DAB picture, in the theme's colours; only the logo toned down. */
    @Test fun logoTextsSitAsOnADabPicture() {
        val cover = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF7A5C3A.toInt()) }
        for ((theme, name) in listOf(1 to "dark", 2 to "light")) {
            val base = MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "Radio FM", title = "Radio Fictive",
                artist = "FM 98.20", radioText = "Le direct", playing = true, analog = true)
            val logo = look(theme, base.copy(art = seeThroughLetters(), artLogo = true))
            val dab = look(theme, base.copy(art = cover, artLogo = false))
            assertEquals("title as on a picture ($name)", dab.title, logo.title)
            assertEquals("frequency as on a picture ($name)", dab.sub, logo.sub)
            assertEquals("RDS line as on a picture ($name)", dab.rds, logo.rds)
            assertEquals("title in the theme's colour ($name)", logo.value, logo.titleColour)
            assertEquals("RDS as the title ($name)", logo.titleColour, logo.rdsColour)
            assertEquals("no darkening with a logo ($name)", View.GONE, logo.shade)
            assertEquals("logo toned down ($name)", MediaStyle.LOGO_ALPHA, logo.alpha)
            // DAB picture unchanged: white title, light grey RDS, darkening, full picture
            assertEquals("DAB title ($name)", Color.WHITE, dab.titleColour)
            assertEquals("DAB RDS ($name)", 0xFFE6E6E6.toInt(), dab.rdsColour)
            assertEquals("DAB darkening ($name)", View.VISIBLE, dab.shade)
            assertEquals("DAB picture ($name)", 255, dab.alpha)
            // Without a logo: the no-picture look, unchanged
            val bare = look(theme, base)
            assertEquals("no logo, no darkening ($name)", View.GONE, bare.shade)
            assertEquals("no logo, full alpha ($name)", 255, bare.alpha)
        }
    }

    /** The watermark layout (12/12): the logo on black as in Radio Dash, then exactly as a DAB picture. */
    @Test fun watermarkLayout() {
        val app = RuntimeEnvironment.getApplication()
        for ((theme, name) in listOf(1 to "dark", 2 to "light")) {
            val base = MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "Radio FM", title = "Radio Fictive",
                artist = "FM 98.20", radioText = "Le direct", playing = true, analog = true, art = seeThroughLetters(), artLogo = true)
            val right = look(theme, base)
            Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", theme).putInt("fm_logo_style", 1).commit()
            val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            (f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>).value = base
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            val root = a.window.decorView
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1920, 720)
            repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            val ms = MainActivity::class.java.getDeclaredField("mediaStyle").apply { isAccessible = true }.get(a) as MediaStyle
            val picture = MediaStyle::class.java.getDeclaredField("picture").apply { isAccessible = true }.get(ms) as android.widget.ImageView
            val title = a.findViewById<android.widget.TextView>(R.id.mediaTitle)
            val frame = (title.parent as View).parent as View
            val shade = MediaStyle::class.java.getDeclaredField("shade").apply { isAccessible = true }.get(ms) as View
            val bg = (frame.background as? android.graphics.drawable.ColorDrawable)?.color
            assertEquals("opaque ($name)", 255, picture.imageAlpha)
            assertEquals("on black as in Radio Dash ($name)", 0xFF0B0E14.toInt(), MediaStyle.solidBehind(seeThroughLetters()))
            assertEquals("placed by matrix ($name)", android.widget.ImageView.ScaleType.MATRIX, picture.scaleType)
            val v = FloatArray(9).also { picture.imageMatrix.getValues(it) }
            val dw = picture.drawable.intrinsicWidth * v[android.graphics.Matrix.MSCALE_X]
            assertEquals("centred in the height ($name)", (picture.height - picture.drawable.intrinsicHeight * v[android.graphics.Matrix.MSCALE_Y]) / 2, v[android.graphics.Matrix.MTRANS_Y], 0.5f)
            assertEquals("aligned right ($name)", picture.width.toFloat(), v[android.graphics.Matrix.MTRANS_X] + dw, 1f)
            assertEquals("dark bottom ($name)", View.VISIBLE, shade.visibility)
            assertEquals("black around the logo ($name)", 0xFF0B0E14.toInt(), bg)
            val veilView = MediaStyle::class.java.getDeclaredField("fade").apply { isAccessible = true }.get(ms) as View
            assertEquals("left veil ($name)", View.VISIBLE, veilView.visibility)
            assertEquals("veil from the left edge ($name)", 0, (veilView.layoutParams as android.widget.FrameLayout.LayoutParams).leftMargin)
            assertEquals("veil width ($name)", Math.round(picture.width * MediaStyle.WATERMARK_VEIL).toFloat(), veilView.layoutParams.width.toFloat(), 1.5f)
            assertEquals("veil colours ($name)", listOf(0xC0000000.toInt(), 0x44000000, 0), (veilView.background as android.graphics.drawable.GradientDrawable).colors!!.toList())
            assertEquals("texts as with a picture ($name)", right.title, IntArray(2).also { title.getLocationInWindow(it) }[1])
            assertEquals("white title ($name)", Color.WHITE, title.currentTextColor)
            val shot = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
            Canvas(shot).apply { (frame.parent as View).draw(this) }
            File(File("build/screenshots").apply { mkdirs() }, "media_logo_watermark_$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
            a.finish()
        }
        Prefs(app).raw.edit().remove("fm_logo_style").commit()
    }

    /** Watermark with a wide, a tall and a square logo (12/12): always on the right edge, centred in the height; opaque ones extended and faded as a DAB picture. */
    @Test fun watermarkShapes() {
        val app = RuntimeEnvironment.getApplication()
        fun logo(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b); val p = Paint()
            p.color = 0xFFFFFFFF.toInt(); c.drawRect(0f, 0f, w * 0.6f, h.toFloat(), p)
            p.color = 0xFFE6007E.toInt(); c.drawRect(w * 0.6f, 0f, w.toFloat(), h.toFloat(), p)
        }
        Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", 1).putInt("fm_logo_style", 1).commit()
        val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>
        fun now(art: Bitmap) = MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "Radio FM", title = "Radio Fictive",
            artist = "FM 98.20", radioText = "Le direct", playing = true, analog = true, art = art, artLogo = true)
        flow.value = now(logo(600, 150))
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = a.window.decorView
        fun settle() {
            repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1920, 720)
            repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        }
        val ms = MainActivity::class.java.getDeclaredField("mediaStyle").apply { isAccessible = true }.get(a) as MediaStyle
        val picture = MediaStyle::class.java.getDeclaredField("picture").apply { isAccessible = true }.get(ms) as android.widget.ImageView
        val fade = MediaStyle::class.java.getDeclaredField("fade").apply { isAccessible = true }.get(ms) as View
        for ((name, art) in listOf("wide" to logo(600, 150), "tall" to logo(150, 400), "square" to logo(320, 320))) {
            flow.value = now(art)
            settle()
            val v = FloatArray(9).also { picture.imageMatrix.getValues(it) }
            val k = v[android.graphics.Matrix.MSCALE_X]
            val dw = picture.drawable.intrinsicWidth * k; val dh = picture.drawable.intrinsicHeight * k
            assertEquals("matrix ($name)", android.widget.ImageView.ScaleType.MATRIX, picture.scaleType)
            assertEquals("centred in the height ($name)", (picture.height - dh) / 2, v[android.graphics.Matrix.MTRANS_Y], 0.5f)
            assertEquals("right edge ($name)", picture.width.toFloat(), v[android.graphics.Matrix.MTRANS_X] + dw, 1f)
            assertTrue("largest that fits ($name)", Math.abs(dw - picture.width) < 1.5f || Math.abs(dh - picture.height) < 1.5f)
            val ext = ((picture.parent as View).background as android.graphics.drawable.ColorDrawable).color
            assertTrue("opaque logo extended in its left edge's colour, white ($name): ${Integer.toHexString(ext)}", Color.red(ext) > 240 && Color.green(ext) > 240 && Color.blue(ext) > 240)
            // Opaque: the DAB picture's fade (2/5 of the image, from its left edge), no veil
            if (dw < picture.width - 1) {
                assertEquals("DAB fade ($name)", View.VISIBLE, fade.visibility)
                assertEquals("fade 2/5 ($name)", (Math.round(dw) * 2 / 5).toFloat(), fade.layoutParams.width.toFloat(), 1.5f)
                assertTrue("no veil ($name)", (fade.background as android.graphics.drawable.GradientDrawable).colors!![0] == ext)
            }
            val frame = picture.parent as View
            val shot = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
            Canvas(shot).apply { (frame.parent as View).draw(this) }
            File(File("build/screenshots").apply { mkdirs() }, "media_logo_watermark_$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        a.finish()
        Prefs(app).raw.edit().remove("fm_logo_style").commit()
    }

    /** The cached DAB picture, loaded in the background, never covers a logo that arrived meanwhile. */
    @Test fun cachedDabArtNeverCoversALogo() {
        val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>
        val base = MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "DAB+", title = "FIP", artist = "6A", playing = true)
        val cached = plainPicture(); val logo = seeThroughLetters()
        flow.value = base.copy(art = logo, artLogo = true)
        MediaHub.applyCachedDabArt("FIP", cached)
        assertTrue("logo kept", flow.value.art === logo && flow.value.artLogo)
        flow.value = base
        MediaHub.applyCachedDabArt("FIP", cached)
        assertTrue("no image yet: the cached one", flow.value.art === cached && !flow.value.artLogo)
        flow.value = base.copy(title = "Autre")
        MediaHub.applyCachedDabArt("FIP", cached)
        assertNull("another station", flow.value.art)
    }

    /** A DAB+ station's downloaded logo (art_kind = logo, contract section 10): both layouts as in FM; a slideshow as before. */
    @Test fun dabLogoAsFm() {
        for (style in listOf(0, 1)) for ((theme, name) in listOf(1 to "dark", 2 to "light")) {
            val fm = MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "Radio FM", title = "Radio Fictive",
                artist = "FM 98.20", radioText = "Le direct", playing = true, analog = true, art = seeThroughLetters(), artLogo = true)
            val dab = fm.copy(source = "DAB+", artist = "11B", analog = false)
            val f = look(theme, fm, style); val d = look(theme, dab, style)
            val tag = "style $style $name"
            println("DABTEXT $tag fm sub=${Integer.toHexString(f.subColour)}/${f.subSize} rds=${Integer.toHexString(f.rdsColour)} | dab sub=${Integer.toHexString(d.subColour)}/${d.subSize} rds=${Integer.toHexString(d.rdsColour)}")
            // The second line (FM frequency vs DAB ensemble) is styled apart: the title sits a little higher in DAB+ (reported)
            println("DABPLACE $tag fm title=${f.title} dab title=${d.title}")
            assertEquals("title colour ($tag)", f.titleColour, d.titleColour)
            assertEquals("title size ($tag)", f.titleSize, d.titleSize, 0.1f)
            assertEquals("RDS colour ($tag)", f.rdsColour, d.rdsColour)
            assertEquals("darkening ($tag)", f.shade, d.shade)
            assertEquals("opacity ($tag)", f.alpha, d.alpha)
            assertEquals("placement ($tag)", f.scale, d.scale)
            assertEquals("logo box ($tag)", f.logoBox, d.logoBox)
            // A slideshow picture (no art_kind): the usual DAB treatment
            val slide = look(theme, dab.copy(art = plainPicture(), artLogo = false), style)
            assertEquals("slideshow darkened ($tag)", View.VISIBLE, slide.shade)
            assertEquals("slideshow opaque ($tag)", 255, slide.alpha)
            assertEquals("slideshow as a picture ($tag)", android.widget.ImageView.ScaleType.FIT_END, slide.scale)
            assertEquals("slideshow white title ($tag)", Color.WHITE, slide.titleColour)
        }
    }

    /** A slideshow-like picture: opaque, varied (not blank). */
    private fun plainPicture(): Bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b); val p = Paint(); c.drawColor(0xFF3050A0.toInt()); p.color = 0xFFE0C020.toInt(); c.drawRect(60f, 40f, 260f, 200f, p)
    }

    /** On the right, a see-through logo on its own tile of Radio Dash's background (12/12); opaque logos as before; FM and DAB+ alike. */
    @Test fun seeThroughLogoOnATile() {
        fun letters(colour: Int) = Bitmap.createBitmap(300, 120, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b); val p = Paint(); p.color = colour; c.drawRect(0f, 20f, 80f, 100f, p); c.drawRect(110f, 20f, 190f, 100f, p); c.drawRect(220f, 20f, 300f, 100f, p)
        }
        val opaque = Bitmap.createBitmap(300, 120, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFFE00D1D.toInt()) }
        for ((case, theme, art, tile) in listOf(
                listOf("white logo, light theme", 2, letters(Color.WHITE), 0xFF0B0E14.toInt()),
                listOf("dark logo, dark theme", 1, letters(0xFF101418.toInt()), Color.WHITE),
                listOf("opaque logo", 2, opaque, null))) {
            for (analog in listOf(true, false)) {
                val app = RuntimeEnvironment.getApplication()
                Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", theme as Int).commit()
                val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                (f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>).value = MediaHub.NowPlaying(available = true,
                    packageName = "com.saicmotor.radio", source = if (analog) "Radio FM" else "DAB+", title = "Radio Fictive", artist = if (analog) "FM 98.20" else "11B",
                    radioText = "Le direct", playing = true, analog = analog, art = art as Bitmap, artLogo = true)
                val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
                repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
                val root = a.window.decorView
                root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, 1920, 720)
                repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
                val ms = MainActivity::class.java.getDeclaredField("mediaStyle").apply { isAccessible = true }.get(a) as MediaStyle
                val picture = MediaStyle::class.java.getDeclaredField("picture").apply { isAccessible = true }.get(ms) as android.widget.ImageView
                val shown = (picture.drawable as android.graphics.drawable.BitmapDrawable).bitmap
                val tag = "$case ${if (analog) "FM" else "DAB+"}"
                if (tile == null) assertTrue("opaque logo unchanged ($tag)", shown.width == 300 && shown.height == 120)
                else {
                    assertTrue("on a tile around the trimmed 300 x 80 logo ($tag): ${shown.width}x${shown.height}", shown.width > 300 && shown.height > 80)
                    assertEquals("tile colour ($tag)", tile, shown.getPixel(shown.width / 2, 4))
                    assertEquals("rounded corner ($tag)", 0, Color.alpha(shown.getPixel(0, 0)))
                }
                val frame = picture.parent as View
                assertEquals("still 50 % ($tag)", MediaStyle.LOGO_SCALE, maxOf(ms.logoBox!!.width() / (frame.width - 6f), ms.logoBox!!.height() / (frame.height - 6f)), 0.01f)
                if (case == "white logo, light theme" && analog) {
                    val card = a.findViewById<View>(R.id.mediaCard)
                    val shot = Bitmap.createBitmap(card.width, card.height, Bitmap.Config.ARGB_8888)
                    Canvas(shot).apply { drawColor(0xFFE9EDF2.toInt()); card.draw(this) }
                    File(File("build/screenshots").apply { mkdirs() }, "media_logo_tile_white_light.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                a.finish()
            }
        }
    }

    /** A solid logo with rounded corners (Voltage-like) is solid; its corners take its left edge's colour (12/12). */
    @Test fun roundedSolidLogoIsSolid() {
        // 320 px red square, corners of radius 56 px see-through: about 5 % of the samples, as Voltage's file
        val rounded = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888).also { b ->
            Canvas(b).drawRoundRect(0f, 0f, 320f, 320f, 56f, 56f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD0101C.toInt() })
        }
        assertTrue("rounded square solid", !MediaStyle.hasTransparency(rounded))
        assertTrue("see-through letters stay see-through", MediaStyle.hasTransparency(seeThroughLetters()))
        fun near(a: Int, b: Int) = Math.abs(Color.red(a) - Color.red(b)) <= 3 && Math.abs(Color.green(a) - Color.green(b)) <= 3 && Math.abs(Color.blue(a) - Color.blue(b)) <= 3
        assertTrue("edge colour from its opaque pixels", near(0xFFD0101C.toInt(), MediaStyle.opaqueEdge(rounded)))
        val app = RuntimeEnvironment.getApplication()
        Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", 1).putInt("fm_logo_style", 1).commit()
        val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>).value = MediaHub.NowPlaying(available = true,
            packageName = "com.saicmotor.radio", source = "Radio FM", title = "Voltage", artist = "FM 96.90", playing = true, analog = true, art = rounded, artLogo = true)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        val ms = MainActivity::class.java.getDeclaredField("mediaStyle").apply { isAccessible = true }.get(a) as MediaStyle
        val picture = MediaStyle::class.java.getDeclaredField("picture").apply { isAccessible = true }.get(ms) as android.widget.ImageView
        val bg = ((picture.parent as View).background as android.graphics.drawable.ColorDrawable).color
        assertTrue("left of the card red, not black: ${Integer.toHexString(bg)}", near(0xFFD0101C.toInt(), bg))
        val shown = (picture.drawable as android.graphics.drawable.BitmapDrawable).bitmap
        assertTrue("corner filled with the edge colour: ${Integer.toHexString(shown.getPixel(0, 0))}", near(0xFFD0101C.toInt(), shown.getPixel(0, 0)))
        a.finish()
        Prefs(app).raw.edit().remove("fm_logo_style").commit()
    }

    /** See-through red letters, RTL-like, filling the picture edge to edge. */
    private fun seeThroughLetters(): Bitmap = Bitmap.createBitmap(398, 258, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b); val p = Paint(); p.color = 0xFFE00D1D.toInt()
        c.drawRect(0f, 0f, 120f, 258f, p); c.drawRect(140f, 0f, 260f, 40f, p); c.drawRect(180f, 0f, 220f, 258f, p); c.drawRect(278f, 0f, 318f, 258f, p); c.drawRect(278f, 218f, 398f, 258f, p)
    }

    /** A see-through logo keeps the card's outline exactly as with no picture; an opaque one is a cover. */
    @Test fun seeThroughLogoKeepsTheCardOutline() {
        for ((theme, look) in listOf(1 to "dark", 2 to "light")) {
            val base = MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "Radio FM", title = "RTL", artist = "FM 104.30", playing = true, analog = true)
            val (bare, r) = home(theme, base)
            val (logo, r2) = home(theme, base.copy(art = seeThroughLetters(), artLogo = true))
            File(File("build/screenshots").apply { mkdirs() }, "media_logo_outline_$look.png").outputStream().use {
                Bitmap.createBitmap(logo, r2.left, r2.top, r2.width(), r2.height()).compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertEquals(r, r2)
            // The outline's line: one pixel in from each side, sampled all round
            var differ = 0; var n = 0
            fun same(x: Int, y: Int) { n++; if (bare.getPixel(x, y) != logo.getPixel(x, y)) differ++ }
            for (x in r.left + 20 until r.right - 20 step 6) { same(x, r.top + 1); same(x, r.bottom - 2) }
            for (y in r.top + 20 until r.bottom - 20 step 6) { same(r.left + 1, y); same(r.right - 2, y) }
            assertEquals("outline as without a picture ($look)", 0, differ)
            // And the logo is drawn: its red inside the card
            var red = 0
            for (x in r.left until r.right step 4) for (y in r.top until r.bottom step 4) logo.getPixel(x, y).let { if (Color.red(it) > 150 && Color.green(it) < 60) red++ }
            assertTrue("logo drawn ($look)", red > 100)
            // An opaque logo: no longer a cover (11/12), set smaller on the panel, the outline kept as well
            val opaque = Bitmap.createBitmap(398, 258, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2050C0.toInt()) }
            val (cover, _) = home(theme, base.copy(art = opaque, artLogo = true))
            var moved = 0
            for (x in r.left + 20 until r.right - 20 step 6) { if (bare.getPixel(x, r.top + 1) != cover.getPixel(x, r.top + 1)) moved++; if (bare.getPixel(x, r.bottom - 2) != cover.getPixel(x, r.bottom - 2)) moved++ }
            assertEquals("opaque logo inside the outline ($look)", 0, moved)
        }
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
