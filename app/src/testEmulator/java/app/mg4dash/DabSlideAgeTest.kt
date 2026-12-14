package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import app.mg4dash.media.MediaHub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * No old DAB+ slideshow picture in the media card (14/12, as Radio Dash 1557143): a picture kept for the station goes
 * 5 minutes after it first arrived, even without a new publish; a logo stays; an old cached dab_<id>.jpg is not shown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DabSlideAgeTest {
    private fun picture(c: Int) = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(c); setPixel(10, 10, Color.WHITE) }
    @Suppress("UNCHECKED_CAST")
    private val flow get() = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>
    private val dab = MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "DAB+", title = "FIP", artist = "Song", playing = true)

    @Test fun aKeptSlideGoesAfterFiveMinutesALogoStays() {
        val slide = dab.copy(art = picture(Color.BLUE), artLogo = false)
        assertSame("4 min: kept", slide.art, MediaHub.keptArt(null, false, slide, sameTrack = true, slideAge = 4 * 60_000L).first)
        assertEquals("6 min: gone", null to false, MediaHub.keptArt(null, false, slide, sameTrack = true, slideAge = 6 * 60_000L))
        val logo = dab.copy(art = picture(Color.RED), artLogo = true)
        assertEquals("a logo stays", logo.art to true, MediaHub.keptArt(null, false, logo, sameTrack = true, slideAge = 60 * 60_000L))
        // A new picture is always shown
        val fresh = picture(Color.GREEN)
        assertEquals(fresh to false, MediaHub.keptArt(fresh, false, slide, sameTrack = true, slideAge = 6 * 60_000L))
    }

    @Test fun aSlideIsKnownByItsContent() {
        val clock = SystemClock.elapsedRealtime()
        val first = MediaHub.slideArrived(picture(Color.BLUE), clock)
        // The session makes a new bitmap at each publish: the same content keeps its first arrival
        assertEquals(first, MediaHub.slideArrived(picture(Color.BLUE), clock + 90_000))
        assertEquals(MediaHub.artSig(picture(Color.BLUE)), MediaHub.artSig(picture(Color.BLUE)))
        assertNotEquals(MediaHub.artSig(picture(Color.BLUE)), MediaHub.artSig(picture(Color.CYAN)))
        assertEquals("another picture: arrived now", clock + 120_000, MediaHub.slideArrived(picture(Color.CYAN), clock + 120_000))
    }

    @Test fun aKeptSlideGoesAtItsDeadlineWithoutANewPublish() {
        flow.value = dab
        val cached = picture(Color.MAGENTA)
        MediaHub.applyCachedDabArt("FIP", cached, ageMs = 4 * 60_000L)
        assertSame("4 min old: shown", cached, flow.value.art)
        shadowOf(Looper.getMainLooper()).idleFor(59, TimeUnit.SECONDS)
        assertSame("still under 5 min", cached, flow.value.art)
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
        assertNull("gone at 5 min, nothing published meanwhile", flow.value.art)
        assertTrue(!flow.value.artLogo)
        // A logo is never taken away
        val logo = picture(Color.YELLOW)
        flow.value = dab.copy(art = logo, artLogo = true)
        MediaHub.expireSlide(SystemClock.elapsedRealtime() + 60 * 60_000L)
        assertSame(logo, flow.value.art)
    }

    @Test fun anOldCachedDabPictureIsIgnored() {
        val f = File.createTempFile("dab_", ".jpg").apply { deleteOnExit() }
        f.outputStream().use { picture(Color.BLUE).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val now = System.currentTimeMillis()
        f.setLastModified(now - 6 * 60_000L)
        assertNull("6 min old", MediaHub.freshCachedArt(f, now))
        f.setLastModified(now - 4 * 60_000L)
        val fresh = MediaHub.freshCachedArt(f, now)
        assertNotNull("4 min old", fresh)
        assertTrue("its age", Math.abs(fresh!!.second - 4 * 60_000L) <= 1_000L)
        assertNull("no file", MediaHub.freshCachedArt(File(f.path + ".none"), now))
    }
}
