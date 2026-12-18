package app.mg4dash.cards

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import app.mg4dash.MainActivity
import app.mg4dash.Pictures
import app.mg4dash.R
import app.mg4dash.media.LyricsChoices
import app.mg4dash.media.LyricsRepo
import app.mg4dash.media.MediaHub
import app.mg4dash.pages.SoundActivity
import app.mg4dash.system.Prefs
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.SimpleHome
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** The media card's lyrics button: when it is there, what it looks up, where it sits on each home. No network. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class MediaLyricsTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() { clean() }
    @After fun tearDown() { clean() }
    private fun clean() {
        now(MediaHub.NowPlaying()); LyricsRepo.answer.value = null; MediaHub.lyricsCardShown = false
        memory().clear(); app.filesDir.resolve("lyrics").deleteRecursively()
        LyricsRepo.start(app); LyricsChoices.clear()
    }

    @Suppress("UNCHECKED_CAST")
    private fun memory() = LyricsRepo::class.java.getDeclaredField("memory").apply { isAccessible = true }.get(LyricsRepo) as MutableMap<String, *>
    @Suppress("UNCHECKED_CAST")
    private fun now(v: MediaHub.NowPlaying) { (MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }.get(MediaHub) as MutableStateFlow<MediaHub.NowPlaying>).value = v }

    private fun song(title: String, positionMs: Long = 21_000, art: Bitmap? = null) = MediaHub.NowPlaying(available = true, packageName = "test.player", source = "Spotify",
        title = title, artist = "Study Artist", playing = true, durationMs = 180_000, positionMs = positionMs, art = art)

    private fun cache(title: String, synced: Boolean = true, instrumental: Boolean = false) {
        val name = MessageDigest.getInstance("SHA-256").digest(LyricsRepo.key("Study Artist", title).toByteArray()).joinToString("") { "%02x".format(it) }
        // Placeholder lines, not real lyrics
        val lrc = (0 until 16).joinToString("\n") { i -> String.format("[00:%02d.00]Placeholder lyric line number %d", i * 4, i + 1) }
        File(File(app.filesDir, "lyrics").apply { mkdirs() }, "$name.json").writeText(JSONObject().apply {
            put("artistName", "Study Artist"); put("trackName", title); put("instrumental", instrumental)
            put("syncedLyrics", if (synced && !instrumental) lrc else JSONObject.NULL); put("plainLyrics", if (!synced && !instrumental) "Placeholder plain line" else JSONObject.NULL)
        }.toString())
    }

    private fun idle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS); Thread.sleep(5) }
    }

    private fun home(on: Boolean, style: Int = 0, layout: HomeSlots.Layout = HomeSlots.Layout.FULL, theme: Int = 1, slots: String? = null): MainActivity {
        val e = Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", theme)
            .putInt("home_style", style).putString(if (style == Prefs.STYLE_BIG) "home_layout_big" else "home_layout", layout.key)
        if (slots != null) e.putString("slots_${layout.key}", slots)
        e.commit()
        Prefs(app).mediaLyricsButton = on
        // No request leaves the test: Wi-Fi only, without a Wi-Fi
        LyricsCardPrefs(app).wifiOnly = true
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        idle(100); layout(a)
        val end = System.currentTimeMillis() + 2000
        while (System.currentTimeMillis() < end && (!on || LyricsRepo.answer.value == null)) idle(50)
        idle(100); layout(a); idle(100); layout(a)
        return a
    }
    private fun layout(a: MainActivity) {
        val r = a.window.decorView
        r.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); r.layout(0, 0, 1920, 720)
    }
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun button(a: MainActivity) = all(a.window.decorView).filterIsInstance<ImageButton>().singleOrNull { it.contentDescription == a.getString(R.string.wc_lyrics) }
    private fun seen(a: MainActivity) = button(a)?.isShown == true
    private fun search(a: MainActivity): kotlinx.coroutines.Job? {
        val ml = MainActivity::class.java.getDeclaredField("mediaLyrics").apply { isAccessible = true }.get(a)
        return MediaLyrics::class.java.getDeclaredField("search").apply { isAccessible = true }.get(ml) as kotlinx.coroutines.Job?
    }

    @Test fun offNothingIsShownNorLookedUp() {
        cache("Song A"); now(song("Song A"))
        val a = home(false)
        assertFalse(seen(a)); assertNull("not even the cache", LyricsRepo.answer.value); assertNull(search(a))
        a.finish()
    }

    @Test fun shownOnceFoundThenFollowsTheSong() {
        cache("Song A"); cache("Song P", synced = false); cache("Song I", instrumental = true)
        now(song("Song A"))
        val a = home(true)
        assertTrue("found", seen(a))
        // Another song: gone at once while it is looked for, still gone when nothing allows or finds it
        now(song("Song B")); idle(100); assertFalse("searching", seen(a))
        idle(1500); assertFalse("no allowed network", seen(a))
        now(song("Song P")); idle(1500); assertTrue("plain lyrics too", seen(a))
        now(song("Song I")); idle(1500); assertFalse("instrumental", seen(a))
        now(song("Song A")); idle(1500); assertTrue(seen(a))
        now(MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "DAB", title = "FIP", artist = "11B", playing = true))
        idle(1500); assertFalse("radio", seen(a)); assertNull(search(a))
        a.finish()
    }

    @Test fun aSongIsLookedUpOnceAndNotWhileAnotherDoes() {
        val k = LyricsRepo.key("Study Artist", "Song N")
        LyricsRepo.answer.value = LyricsRepo.Answer(k, null)
        now(song("Song N"))
        val a = home(true)
        repeat(3) { now(song("Song N", 30_000L + it * 1000)); idle(50); assertFalse("already answered: not found", search(a)?.isActive == true) }
        assertFalse(seen(a))
        // The Lyrics card searches: the button waits for its answer
        MediaHub.lyricsCardShown = true
        now(song("Song C")); idle(1300); assertNull(search(a)); assertFalse(seen(a))
        LyricsRepo.answer.value = LyricsRepo.Answer(LyricsRepo.key("Study Artist", "Song C"), LyricsRepo.Track("c", "Study Artist", "Song C", listOf(0L to "Placeholder"), null))
        idle(50); assertTrue("the card's answer", seen(a))
        a.finish()
    }

    @Test fun aTouchOpensTheKaraokeOfTheSong() {
        cache("Song A"); now(song("Song A"))
        val a = home(true)
        button(a)!!.performClick(); idle(400)
        assertTrue(MediaHub.karaokeShown)
        val d = ShadowDialog.getLatestDialog()
        assertTrue(d.isShowing)
        assertTrue("its title", all(d.window!!.decorView).any { it is TextView && it.text.toString() == "Song A" })
        val reel = all(d.window!!.decorView).filterIsInstance<LyricsReel>().single()
        assertEquals(View.VISIBLE, reel.visibility); assertTrue(reel.shownLines().any { it.startsWith("Placeholder lyric line") })
        val arrows = all(d.window!!.decorView).filterIsInstance<LyricsShift>().single()
        arrows.getChildAt(2).performClick()
        assertEquals(500L, kotlin.math.abs(LyricsChoices.shiftMs("Study Artist", "Song A")))
        d.window!!.decorView.let { v ->
            v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); v.layout(0, 0, 1920, 720); idle(500); save(v, "karaoke")
        }
        d.dismiss(); idle(50); assertFalse(MediaHub.karaokeShown)
        a.finish()
    }

    @Test fun theOptionTurnedOnShowsItAtOnce() {
        cache("Song A"); now(song("Song A"))
        val a = home(false)
        a.mediaOptions(); idle(300)
        val row = all(ShadowDialog.getLatestDialog().window!!.decorView).filterIsInstance<TextView>().first { it.text.toString() == a.getString(R.string.st_media_lyrics) }
        assertTrue(row.isShown)
        ShadowDialog.getLatestDialog().dismiss()
        Prefs(app).mediaLyricsButton = true; now(song("Song A", 22_000)); idle(1500); layout(a)
        assertTrue(seen(a))
        a.finish()
    }

    /** The Simple home: a long press on the card opens the options, on play / pause still the Sound page. */
    @Test fun simpleHomeLongPresses() {
        now(song("Song A"))
        val a = home(false, style = 1)
        val sh = MainActivity::class.java.getDeclaredField("simple").apply { isAccessible = true }.get(a)
        fun view(n: String) = SimpleHome::class.java.getDeclaredField(n).apply { isAccessible = true }.get(sh) as View
        ShadowDialog.reset(); while (shadowOf(a).nextStartedActivity != null) { }
        assertTrue(view("mediaPlay").performLongClick())
        assertEquals(SoundActivity::class.java.name, shadowOf(a).nextStartedActivity?.component?.className)
        assertNull("no options from play", ShadowDialog.getLatestDialog())
        var v: View? = view("mediaTitle")
        while (v != null && !v.isLongClickable) v = v.parent as? View
        assertTrue(v!!.performLongClick()); idle(300)
        assertTrue(all(ShadowDialog.getLatestDialog().window!!.decorView).any { it is TextView && it.text.toString() == a.getString(R.string.st_media_lyrics) })
        assertNull("no page opened", shadowOf(a).nextStartedActivity)
        ShadowDialog.getLatestDialog().dismiss(); a.finish()
    }

    /** On every home and place: shown with the room for it, and over no text nor button. */
    @Test fun overNothingOnEveryHome() {
        val cover = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).also { b -> Canvas(b).drawColor(0xFFE8E2D0.toInt()) }
        val shown = ArrayList<String>()
        fun check(name: String, style: Int, l: HomeSlots.Layout, theme: Int, slots: String? = null) {
            for (art in listOf(cover, null)) {
                val t = "A song title long enough to reach the other side of the card and wrap"
                cache(t); LyricsRepo.answer.value = null; now(song(t, art = art))
                val a = home(true, style, l, theme, slots)
                val btn = button(a) ?: run { a.finish(); return }   // no media card in this layout by default
                val card = btn.parent as ViewGroup
                if (btn.isShown) {
                    shown += name
                    val b = Rect().also { btn.getGlobalVisibleRect(it) }
                    // Scaled up on Grand affichage
                    assertEquals("$name whole", btn.layoutParams.width to btn.layoutParams.height, b.width() to b.height()); assertTrue(b.width() >= 72)
                    for (v in all(card)) if (v !== btn && v.isShown && (v is TextView || v.isClickable) && v.width > 0) {
                        val r = Rect().also { v.getGlobalVisibleRect(it) }
                        assertFalse("$name ${if (art == null) "bare" else "cover"}: over ${(v as? TextView)?.text ?: v}", Rect.intersects(b, r))
                    }
                }
                save(a.window.decorView, "$name-${if (art == null) "bare" else "cover"}")
                a.finish()
            }
        }
        check("full", 0, HomeSlots.Layout.FULL, 1); check("full-light", 0, HomeSlots.Layout.FULL, 2)
        check("simple", 1, HomeSlots.Layout.FULL, 1)
        HomeSlots.Layout.entries.filter { it != HomeSlots.Layout.FULL }.forEach { l ->
            check((if (l.big) "big-" else "std-") + l.key, if (l.big) Prefs.STYLE_BIG else 0, l, 1)
        }
        println("lyrics button shown on: $shown")
        assertTrue("$shown", "full" in shown && "simple" in shown && shown.any { it.startsWith("big-") })
    }

    private fun save(v: View, name: String) {
        if (!Pictures.wanted) return
        val b = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File(File("build/screenshots").apply { mkdirs() }, "media_lyrics_$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
