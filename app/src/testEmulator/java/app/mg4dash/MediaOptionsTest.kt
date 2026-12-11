package app.mg4dash

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.system.FmLogos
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
import java.io.File
import java.util.concurrent.TimeUnit

/** The media card's options by category (12/12, owner), with Radio Dash: its radio and FM station logos. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class MediaOptionsTest {
    private fun texts(v: View): List<String> = when (v) {
        is TextView -> if (v.isShown) listOf(v.text.toString()) else emptyList()
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun open(cache: String?): Pair<MainActivity, View> {
        val app = RuntimeEnvironment.getApplication()
        Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", 1).commit()
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = "com.saicmotor.radio"
            applicationInfo = ApplicationInfo().apply { packageName = "com.saicmotor.radio"; metaData = android.os.Bundle().apply { putString("radiodash.version", "1.6.5") } }
        })
        Settings.Global.putString(app.contentResolver, FmLogos.KEY_CACHE, cache)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.mediaOptions()
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS) }
        val w = ShadowDialog.getLatestDialog().window!!
        val dv = w.decorView
        dv.measure(View.MeasureSpec.makeMeasureSpec(w.attributes.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(a.window.decorView.height, View.MeasureSpec.AT_MOST))
        dv.layout(0, 0, dv.measuredWidth, dv.measuredHeight)
        return a to dv
    }

    @Test fun byCategoryWithTheKeptLogos() {
        val (a, dv) = open("12;184320")
        val bmp = Bitmap.createBitmap(dv.measuredWidth, dv.measuredHeight, Bitmap.Config.ARGB_8888)
        dv.draw(Canvas(bmp))
        File(File("build/screenshots").apply { mkdirs() }, "media_options_dark.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val t = texts(dv)
        for (s in listOf(R.string.st_media_cat_playback, R.string.st_media_cat_display, R.string.st_media_cat_radio, R.string.st_media_cat_logos,
                R.string.st_fm_logo_layout, R.string.st_fm_logos_download, R.string.st_fm_logos_clear))
            assertTrue(a.getString(s), t.any { it.equals(a.getString(s), ignoreCase = true) || it.startsWith(a.getString(s)) })
        assertTrue("kept line: $t", t.any { it.startsWith("Logos gardés : 12, ") })
        // The categories in order
        val order = listOf(R.string.st_media_cat_playback, R.string.st_media_cat_display, R.string.st_media_cat_radio, R.string.st_media_cat_logos)
            .map { s -> t.indexOfFirst { it.equals(a.getString(s), ignoreCase = true) } }
        assertEquals(order.sorted(), order)
        a.finish()
    }

    @Test fun keptLineHiddenWithoutRadioDashsKey() {
        val (a, dv) = open(null)
        assertFalse(texts(dv).any { it.startsWith("Logos gardés") })
        a.finish()
    }
}
