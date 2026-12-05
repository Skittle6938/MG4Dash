package app.mg4dash

import app.mg4dash.system.Prefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The media card's option to hide the album art (#36, 05/12): off by default, kept once set. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MediaHideArtTest {
    @Test fun offByDefaultThenKept() {
        val p = Prefs(RuntimeEnvironment.getApplication())
        assertFalse(p.mediaHideArt)
        p.mediaHideArt = true
        assertTrue(Prefs(RuntimeEnvironment.getApplication()).mediaHideArt)
        p.mediaHideArt = false
    }
}
