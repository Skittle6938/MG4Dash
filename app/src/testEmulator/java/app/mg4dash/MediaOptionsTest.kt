package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

/** The media card's options hold only media playback and Home media card display (Radio settings live in Radio). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class MediaOptionsTest {
    private fun texts(v: View): List<String> = when (v) {
        is TextView -> if (v.isShown) listOf(v.text.toString()) else emptyList()
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun open(): Pair<MainActivity, View> {
        val app = RuntimeEnvironment.getApplication()
        Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", 1).commit()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.mediaOptions()
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS) }
        val w = ShadowDialog.getLatestDialog().window!!
        val dv = w.decorView
        dv.measure(View.MeasureSpec.makeMeasureSpec(w.attributes.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(a.window.decorView.height, View.MeasureSpec.AT_MOST))
        dv.layout(0, 0, dv.measuredWidth, dv.measuredHeight)
        return a to dv
    }

    @Test fun keepsMediaPlaybackAndDisplayWithoutRadioDuplicates() {
        val (a, dv) = open()
        val t = texts(dv)
        for (s in listOf(
            R.string.st_media_cat_playback,
            R.string.st_media_cat_display,
            R.string.st_fm_logo_layout,
        )) {
            assertTrue(a.getString(s), t.any { it.equals(a.getString(s), ignoreCase = true) || it.startsWith(a.getString(s)) })
        }
        val order = listOf(R.string.st_media_cat_playback, R.string.st_media_cat_display)
            .map { s -> t.indexOfFirst { it.equals(a.getString(s), ignoreCase = true) } }
        assertEquals(order.sorted(), order)
        for (s in listOf(
            R.string.st_media_cat_radio,
            R.string.st_radio_bands,
            R.string.st_fm_country,
            R.string.st_fm_logos_download,
            R.string.st_fm_logos_clear,
        )) {
            assertFalse("Duplicate radio setting must not appear in Media options: ${a.getString(s)}", t.any { it.equals(a.getString(s), ignoreCase = true) })
        }
        a.finish()
    }
}
