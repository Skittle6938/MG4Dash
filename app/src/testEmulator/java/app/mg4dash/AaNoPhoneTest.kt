package app.mg4dash

import app.mg4dash.media.MediaHub
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 14/12: Android Auto kept as a source while its players play music, whatever AllGo's "active device" says. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AaNoPhoneTest {
    private val now = 1_000_000L

    @Test fun allGoSaysNoPhoneAndNoMusic() = assertTrue(MediaHub.aaNoPhone(false, 0L, now))

    @Test fun musicPlayingKeepsTheSource() {
        // 14/12 07:04: AllGo said no phone, its player played music (usage 1)
        assertFalse(MediaHub.aaNoPhone(false, now, now))
        assertFalse(MediaHub.aaNoPhone(false, now - 14_999, now))
    }

    @Test fun fifteenSecondsWithoutMusicBackToAllGo() =
        assertTrue(MediaHub.aaNoPhone(false, now - MediaHub.AA_MUSIC_HOLD_MS, now))

    @Test fun aPhoneOrAnUnknownAnswerIsNeverNoPhone() {
        assertFalse(MediaHub.aaNoPhone(true, 0L, now))
        assertFalse(MediaHub.aaNoPhone(null, 0L, now))
    }

    /**
     * DiAuto (or an equivalent app) holding the car's source 70 while AllGo has no phone: its sound is not an AllGo
     * player's, so nothing counts as Android Auto music and AllGo's "no phone" stands (the source alone never counts).
     */
    @Test fun sourceSeventyHeldByAnotherAppIsNoMusic() = assertTrue(MediaHub.aaNoPhone(false, 0L, now))
}
