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
    private fun plain(colour: Int, size: Int = 200) = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }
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

    /**
     * MG4Radio 1.6.6: in DAB+ the station's logo comes as a cover, unmarked, on its background. On an almost black one, a
     * wide logo with a gap in its middle is a blank thumbnail for MG4Dash, and its background black bands to remove: MG4Radio
     * adds a little blue to the first and last lines and to one point (its LogoBack.asCover), and it is shown whole.
     */
    @Test fun aDabLogoSentAsACoverIsShownWhole() {
        val bare = plain(0xFF0B0E14.toInt(), 320).apply {
            for (y in 130 until 190) for (x in 10 until 310) if (x !in 140..180 && x / 12 % 2 == 0) setPixel(x, y, 0xFFE30613.toInt())
        }
        val frames = listOf(600 to 300, 900 to 400, 400 to 400)
        assertNull("without the retouch, not shown", MediaHub.sessionArt(md(bare, null)).first)
        assertTrue("nor whole", frames.all { (w, h) -> w == h || MediaStyle.cropBars(bare, w, h).height < 320 })
        val sent = bare.copy(Bitmap.Config.ARGB_8888, true).apply {
            for (x in 0 until 320) { setPixel(x, 0, 0xFF0B0E28.toInt()); setPixel(x, 319, 0xFF0B0E28.toInt()) }
            setPixel(80, 80, 0xFF0B0E24.toInt())
        }
        val (art, logo) = MediaHub.sessionArt(md(sent, null))
        assertSame(sent, art); assertFalse("a cover, large", logo)
        assertFalse(MediaStyle.isBlank(sent))
        frames.forEach { (w, h) -> assertSame("$w x $h", sent, MediaStyle.cropBars(sent, w, h)) }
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
        val logo = MediaStyle.logo(src)
        assertEquals(320, logo.art.width); assertEquals(320 * 1288 / 1991, logo.art.height)
        assertNull("green corner marks: not one colour all around, not a plate", logo.shape.plate)
        assertSame("once per logo", logo, MediaStyle.logo(src))
        val letters = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888).apply { for (x in 10 until 30) for (y in 5 until 45) setPixel(x, y, 0xFFE00D1D.toInt()) }
        val l = MediaStyle.logo(letters)
        assertEquals(20, l.art.width); assertEquals(40, l.art.height)
        // A hollow logo keeps its see-through middle: the panel shows there
        val hollow = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888).apply { for (x in 0 until 60) for (y in 0 until 60) if (x < 6 || y < 6 || x > 53 || y > 53) setPixel(x, y, Color.RED) }
        assertEquals(0, Color.alpha(MediaStyle.logo(hollow).art.getPixel(30, 30)))
    }

    /** The background chosen with LogoBack on the panel's colour (14/12): plate, the panel, white or almost black. */
    @Test fun backingKinds() {
        val panel = 0xFF0A1024.toInt()
        val plate = Bitmap.createBitmap(200, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFE00D1D.toInt()); for (x in 60 until 140) for (y in 40 until 80) setPixel(x, y, Color.WHITE) }
        assertEquals(MediaStyle.Companion.Backing.PLATE to 0xFFE00D1D.toInt(), MediaStyle.backing(MediaStyle.logo(plate), panel))
        assertEquals(MediaStyle.Companion.Backing.THEME to panel, MediaStyle.backing(MediaStyle.logo(seeThroughLetters()), panel))
        val navy = seeThroughLetters().apply { for (x in 0 until width) for (y in 0 until height) if (Color.alpha(getPixel(x, y)) > 0) setPixel(x, y, 0xFF1A2B5C.toInt()) }
        assertEquals(MediaStyle.Companion.Backing.SOLID to Color.WHITE, MediaStyle.backing(MediaStyle.logo(navy), panel))
        val white = seeThroughLetters().apply { for (x in 0 until width) for (y in 0 until height) if (Color.alpha(getPixel(x, y)) > 0) setPixel(x, y, Color.WHITE) }
        assertEquals(MediaStyle.Companion.Backing.SOLID to 0xFF0B0E14.toInt(), MediaStyle.backing(MediaStyle.logo(white), Color.WHITE))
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

    /** A home with [now] in the layout [style], dark (1) or light (2); its media card set out at 1920 x 720. */
    private class Card(val a: MainActivity, val ms: MediaStyle) {
        fun <T> field(name: String): T = MediaStyle::class.java.getDeclaredField(name).apply { isAccessible = true }.get(ms) as T
        val picture get() = field<android.widget.ImageView>("picture")
        val fade get() = field<View>("fade")
        val shade get() = field<View>("shade")
        val title get() = a.findViewById<android.widget.TextView>(R.id.mediaTitle)
        val frame get() = picture.parent as View
        val panel get() = a.findViewById<View>(R.id.mediaCard)
        fun colours(v: View) = (v.background as android.graphics.drawable.GradientDrawable).colors!!.toList()
        fun shot(name: String) {
            val card = panel
            val b = Bitmap.createBitmap(card.width, card.height, Bitmap.Config.ARGB_8888)
            Canvas(b).apply { drawColor(MediaStyle.panelColor(a)); card.draw(this) }
            File(File("build/screenshots").apply { mkdirs() }, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    private fun card(theme: Int, style: Int, now: MediaHub.NowPlaying): Card {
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
        return Card(a, MainActivity::class.java.getDeclaredField("mediaStyle").apply { isAccessible = true }.get(a) as MediaStyle)
    }
    private fun fm(art: Bitmap) = MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "Radio FM", title = "Radio Fictive",
        artist = "FM 98.20", radioText = "Le direct", playing = true, analog = true, art = art, artLogo = true)
    private fun recolour(b: Bitmap, c: Int) = b.copy(Bitmap.Config.ARGB_8888, true).apply {
        for (x in 0 until width) for (y in 0 until height) if (Color.alpha(getPixel(x, y)) > 0) setPixel(x, y, c) }
    private fun alphaOf(c: Int, rgb: Int) = (c shl 24) or (rgb and 0xFFFFFF)

    /** Watermark, a logo that shows on the panel (14/12): panel and outline as without a picture, veil and bottom in the panel's colour, theme texts. */
    @Test fun watermarkOnThePanel() {
        for ((theme, name) in listOf(1 to "dark", 2 to "light")) {
            val c = card(theme, 1, fm(seeThroughLetters()))
            val panel = MediaStyle.panelColor(c.a)
            assertNotNull("outline as without a picture ($name)", c.panel.background)
            assertEquals("no colour around the logo ($name)", Color.TRANSPARENT, (c.frame.background as android.graphics.drawable.ColorDrawable).color)
            assertEquals("opaque ($name)", 255, c.picture.imageAlpha)
            assertEquals("placed by matrix ($name)", android.widget.ImageView.ScaleType.MATRIX, c.picture.scaleType)
            val v = FloatArray(9).also { c.picture.imageMatrix.getValues(it) }
            val dw = c.picture.drawable.intrinsicWidth * v[android.graphics.Matrix.MSCALE_X]
            val dh = c.picture.drawable.intrinsicHeight * v[android.graphics.Matrix.MSCALE_Y]
            assertEquals("right edge ($name)", c.picture.width.toFloat(), v[android.graphics.Matrix.MTRANS_X] + dw, 1f)
            assertEquals("centred in the height ($name)", (c.picture.height - dh) / 2, v[android.graphics.Matrix.MTRANS_Y], 0.5f)
            assertTrue("largest size ($name)", Math.abs(dw - c.picture.width) < 1.5f || Math.abs(dh - c.picture.height) < 1.5f)
            assertEquals("inside the outline ($name)", 3, (c.picture.layoutParams as android.widget.FrameLayout.LayoutParams).leftMargin)
            assertEquals("veil in the panel's colour ($name)", listOf(alphaOf(0xC0, panel), alphaOf(0x44, panel), alphaOf(0, panel)), c.colours(c.fade))
            assertEquals("veil width ($name)", Math.round(c.picture.width * MediaStyle.WATERMARK_VEIL).toFloat(), c.fade.layoutParams.width.toFloat(), 1.5f)
            assertEquals("bottom in the panel's colour ($name)", listOf(alphaOf(0x22, panel), alphaOf(0x44, panel), alphaOf(0xC0, panel)), c.colours(c.shade))
            assertEquals("bottom shown ($name)", View.VISIBLE, c.shade.visibility)
            assertEquals("theme title ($name)", Themes.color(c.a, R.color.text_value), c.title.currentTextColor)
            c.shot("media_logo_watermark_panel_$name")
            c.a.finish()
        }
    }

    /** Watermark, a logo lost on the panel (14/12): the whole card white or almost black, veil and bottom in it. */
    @Test fun watermarkOnWhiteOrAlmostBlack() {
        // White letters on the light look: almost black card, white texts
        val b = card(2, 1, fm(recolour(seeThroughLetters(), Color.WHITE)))
        assertEquals(0xFF0B0E14.toInt(), (b.frame.background as android.graphics.drawable.ColorDrawable).color)
        assertEquals(listOf(0xC00B0E14.toInt(), 0x440B0E14, 0x000B0E14), b.colours(b.fade))
        assertEquals(listOf(0x220B0E14, 0x440B0E14, 0xC00B0E14.toInt()), b.colours(b.shade))
        assertEquals("white title", Color.WHITE, b.title.currentTextColor)
        b.shot("media_logo_watermark_black_light")
        b.a.finish()
        // Navy letters on the dark look: white card, the light look's dark texts
        val w = card(1, 1, fm(recolour(seeThroughLetters(), 0xFF1A2B5C.toInt())))
        assertEquals(Color.WHITE, (w.frame.background as android.graphics.drawable.ColorDrawable).color)
        assertEquals(listOf(0xC0FFFFFF.toInt(), 0x44FFFFFF, 0x00FFFFFF), w.colours(w.fade))
        assertEquals(listOf(0x22FFFFFF, 0x44FFFFFF, 0xC0FFFFFF.toInt()), w.colours(w.shade))
        val light = android.view.ContextThemeWrapper(w.a, R.style.Theme_MG4Launcher).apply { theme.applyStyle(Themes.BACKGROUNDS_LIGHT[0], true) }
        assertEquals("the light look's title on white", Themes.color(light, R.color.text_value), w.title.currentTextColor)
        assertTrue(androidx.core.graphics.ColorUtils.calculateLuminance(w.title.currentTextColor) < 0.1)
        w.shot("media_logo_watermark_white_dark")
        w.a.finish()
    }

    /** Watermark, plates of every shape (12/12, 14/12): right edge, centred, extended and faded in the plate's colour as a DAB picture. */
    @Test fun watermarkPlates() {
        val magenta = 0xFFE6007E.toInt()
        fun plate(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b); c.drawColor(magenta); c.drawRect(w * 0.25f, h * 0.25f, w * 0.75f, h * 0.75f, Paint().apply { color = Color.WHITE })
        }
        for ((theme, look) in listOf(1 to "dark", 2 to "light")) for ((name, art) in listOf("wide" to plate(600, 150), "tall" to plate(150, 400), "square" to plate(320, 320))) {
            val c = card(theme, 1, fm(art))
            val tag = "$look $name"
            val v = FloatArray(9).also { c.picture.imageMatrix.getValues(it) }
            val k = v[android.graphics.Matrix.MSCALE_X]
            val dw = c.picture.drawable.intrinsicWidth * k; val dh = c.picture.drawable.intrinsicHeight * k
            assertEquals("matrix ($tag)", android.widget.ImageView.ScaleType.MATRIX, c.picture.scaleType)
            assertEquals("centred in the height ($tag)", (c.picture.height - dh) / 2, v[android.graphics.Matrix.MTRANS_Y], 0.5f)
            assertEquals("right edge ($tag)", c.picture.width.toFloat(), v[android.graphics.Matrix.MTRANS_X] + dw, 1f)
            assertEquals("extended in the plate's colour ($tag)", magenta, (c.frame.background as android.graphics.drawable.ColorDrawable).color)
            if (dw < c.picture.width - 1) {
                assertEquals("DAB fade ($tag)", View.VISIBLE, c.fade.visibility)
                assertEquals("fade 2/5 ($tag)", (Math.round(dw) * 2 / 5).toFloat(), c.fade.layoutParams.width.toFloat(), 1.5f)
                assertEquals("fade in the plate's colour ($tag)", magenta, c.colours(c.fade)[0])
            }
            assertEquals("white title ($tag)", Color.WHITE, c.title.currentTextColor)
            assertEquals("dark bottom ($tag)", listOf(0x22000000, 0x44000000, 0xC0000000.toInt()), c.colours(c.shade))
            if (theme == 1) c.shot("media_logo_watermark_plate_$name")
            c.a.finish()
        }
        // A plate's barely rounded corners filled with its colour
        val soft = Bitmap.createBitmap(320, 200, Bitmap.Config.ARGB_8888).also { Canvas(it).drawRoundRect(0f, 0f, 320f, 200f, 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD0101C.toInt() }) }
        val c = card(1, 1, fm(soft))
        val shown = (c.picture.drawable as android.graphics.drawable.BitmapDrawable).bitmap
        assertEquals("corner filled", 0xFFD0101C.toInt(), shown.getPixel(0, 0))
        c.a.finish()
        Prefs(RuntimeEnvironment.getApplication()).raw.edit().remove("fm_logo_style").commit()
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
                listOf("opaque logo", 2, opaque, null),
                listOf("red logo, dark theme", 1, letters(0xFFE00D1D.toInt()), null))) {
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
                if (tile == null) assertTrue("no tile, the logo as it is ($tag)", shown.width == 300 && shown.height <= 120)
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
