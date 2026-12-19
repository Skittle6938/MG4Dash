package app.mg4dash

import android.os.Looper
import android.widget.TextView
import app.mg4dash.media.LyricsRepo
import app.mg4dash.media.MediaHub
import app.mg4dash.ui.LyricsOverlay
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** The floating pill drops the last song's lines as soon as the title changes (26/11), also while paused. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class LyricsOverlayTitleTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    private fun cache(artist: String, title: String) {
        val key = LyricsRepo.key(artist, title)
        val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        File(File(ctx.filesDir, "lyrics").apply { mkdirs() }, "$name.json").writeText(JSONObject().apply {
            put("artistName", artist); put("trackName", title); put("plainLyrics", JSONObject.NULL)
            put("syncedLyrics", "[00:00.00]Placeholder first line\n[00:30.00]Placeholder second line")
        }.toString())
    }

    private fun setNow(v: MediaHub.NowPlaying) {
        val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>).value = v
    }

    private fun idle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS); Thread.sleep(5) }
    }

    private fun shown(): String =
        (LyricsOverlay::class.java.getDeclaredField("activeTextView").apply { isAccessible = true }.get(LyricsOverlay) as TextView).text.toString()

    @After fun tearDown() { LyricsOverlay.stop(); setNow(MediaHub.NowPlaying()) }

    private fun view(name: String) = LyricsOverlay::class.java.getDeclaredField(name).apply { isAccessible = true }.get(LyricsOverlay) as android.view.View

    /** Day / night or the style changed while the pill floats over another app: the open pill follows, its lines kept. */
    @Test fun followsTheThemeWhileOpen() {
        ShadowSettings.setCanDrawOverlays(true)
        val sp = app.mg4dash.system.Prefs(ctx).raw
        fun look(mode: Int, style: Int) { sp.edit().putInt("theme_mode", mode).putInt("theme_style", style).commit(); app.mg4dash.ui.Themes.publish(ctx); idle(50) }
        fun check(what: String) {
            val c = app.mg4dash.ui.Themes.themed(ctx, big = false)
            fun col(r: Int) = app.mg4dash.ui.Themes.color(c, r)
            assertEquals("$what: line", col(R.color.text_value), (view("activeTextView") as TextView).currentTextColor)
            assertEquals("$what: cross", col(R.color.text_value), (view("closeView") as TextView).currentTextColor)
            val g = view("rootView").background as android.graphics.drawable.GradientDrawable
            assertEquals("$what: background", col(R.color.panel_raised), g.color!!.defaultColor)
            assertEquals("$what: corners", if (app.mg4dash.ui.Soft.on(c)) app.mg4dash.ui.Soft.TILE.toFloat() else 20f, g.cornerRadius)
        }
        look(1, 1)
        assertTrue(LyricsOverlay.show(ctx)); LyricsOverlay.update("A line", "The next"); idle(50)
        val root = view("rootView"); check("dark"); val dark = (view("activeTextView") as TextView).currentTextColor
        look(2, 1); check("light")
        org.junit.Assert.assertNotEquals(dark, (view("activeTextView") as TextView).currentTextColor)
        look(2, 2); check("light, Soft"); look(1, 1); check("dark again")
        org.junit.Assert.assertSame("same window", root, view("rootView"))
        LyricsOverlay.stop(); look(2, 1) // nothing open: nothing to do
        sp.edit().remove("theme_mode").remove("theme_style").commit()
    }

    @Test fun anotherTitleClearsTheLastSongsLines() {
        ShadowSettings.setCanDrawOverlays(true)
        cache("Pill Artist", "First Song")
        setNow(MediaHub.NowPlaying(available = true, packageName = "test.player", title = "First Song", artist = "Pill Artist",
            playing = true, durationMs = 120_000, positionMs = 1_000))
        assertTrue(LyricsOverlay.show(ctx))
        idle(800)
        assertEquals("Placeholder first line", shown())
        // The next song arrives paused: the old line goes at once
        setNow(MediaHub.NowPlaying(available = true, packageName = "test.player", title = "Second Song", artist = "Pill Artist",
            playing = false, durationMs = 120_000, positionMs = 0))
        idle(300)
        assertEquals(ctx.getString(R.string.ly_overlay_searching), shown())
    }
}
