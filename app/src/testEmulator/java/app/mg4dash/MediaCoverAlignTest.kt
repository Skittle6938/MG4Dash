package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import app.mg4dash.system.Prefs
import app.mg4dash.ui.MediaStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Wide DAB+ covers align to the top of the media card (above text & buttons), not the bottom. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class MediaCoverAlignTest {
    private fun solidBitmap(w: Int, h: Int, color: Int): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun <T> field(obj: Any, name: String): T =
        obj.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(obj) as T

    @Test fun landscapeDabCoverAlignsTopInSimpleMediaCard() {
        val prefs = Prefs(RuntimeEnvironment.getApplication())
        prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).commit()
        prefs.homeStyle = Prefs.STYLE_SIMPLE
        val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        try {
            val a = ctrl.get()
            SimpleHomeBench.layout(a)
            val simpleHome = field<Any>(a, "simple")
            val ms = field<MediaStyle>(simpleHome, "mediaStyle")
            val frame = field<FrameLayout>(ms, "frame")
            val picture = field<ImageView>(ms, "picture")
            val fade = field<View>(ms, "fade")

            // 4:3 DAB+ slideshow cover (320x240) inside square Simple media card
            val dabCover = solidBitmap(320, 240, 0xFF336699.toInt())
            ms.update(dabCover, radio = true, logo = false)
            SimpleHomeBench.layout(a)

            assertEquals(ImageView.ScaleType.MATRIX, picture.scaleType)
            val vals = FloatArray(9)
            picture.imageMatrix.getValues(vals)
            // Aligned at top (dy == 0), filling card width (dx == 0)
            assertEquals("aligned at top", 0f, vals[Matrix.MTRANS_Y], 0.5f)
            assertEquals("aligned left-to-right", 0f, vals[Matrix.MTRANS_X], 0.5f)
            assertTrue("scaled to card width", frame.width > 0 && vals[Matrix.MSCALE_X] > 1f)

            val lp = fade.layoutParams as FrameLayout.LayoutParams
            assertEquals(View.VISIBLE, fade.visibility)
            assertEquals(Gravity.TOP, lp.gravity)
            assertEquals(GradientDrawable.Orientation.BOTTOM_TOP, (fade.background as GradientDrawable).orientation)
            assertTrue("bottom fade sits inside cover bottom", lp.topMargin > 0 && lp.height > 0)
        } finally {
            ctrl.pause().stop().destroy()
        }
    }

    @Test fun squareCoverStaysRightAlignedInWideFullCard() {
        val prefs = Prefs(RuntimeEnvironment.getApplication())
        prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).commit()
        prefs.homeStyle = Prefs.STYLE_STANDARD
        val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        try {
            val a = ctrl.get()
            SimpleHomeBench.layout(a)
            val ms = field<MediaStyle>(a, "mediaStyle")
            val frame = field<FrameLayout>(ms, "frame")
            val picture = field<ImageView>(ms, "picture")
            val fade = field<View>(ms, "fade")
            // Ensure wide frame
            if (frame.width > frame.height) {
                val square = solidBitmap(300, 300, 0xFF884422.toInt())
                ms.update(square, radio = false, logo = false)
                SimpleHomeBench.layout(a)

                assertEquals(ImageView.ScaleType.MATRIX, picture.scaleType)
                val vals = FloatArray(9)
                picture.imageMatrix.getValues(vals)
                assertEquals("aligned at top", 0f, vals[Matrix.MTRANS_Y], 0.5f)
                assertTrue("aligned to right edge", vals[Matrix.MTRANS_X] > 0f)
                val lp = fade.layoutParams as FrameLayout.LayoutParams
                assertEquals(View.VISIBLE, fade.visibility)
                assertEquals(Gravity.START, lp.gravity)
                assertEquals(GradientDrawable.Orientation.LEFT_RIGHT, (fade.background as GradientDrawable).orientation)
            }
        } finally {
            ctrl.pause().stop().destroy()
        }
    }
}
