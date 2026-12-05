package app.mg4dash

import android.os.Looper
import android.view.View
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Toasts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** Messages readable while driving (05/12): our theme whoever calls, opaque, 26 sp, 4 s or 6 s, one at a time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class ToastsTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Before fun clean() { Prefs(ctx).raw.edit().clear().commit(); Toasts.clear() }

    @org.junit.After fun noWindowLeft() = Toasts.clear()

    private fun shown(text: String): android.widget.TextView { Toasts.show(ctx, text); return Toasts.sent.last() }

    private fun background(v: View) = (v.background as android.graphics.drawable.GradientDrawable).color!!.defaultColor

    @Test fun lightThemeFromTheApplication() {
        Prefs(ctx).raw.edit().putInt("theme_mode", 2).commit()
        val tv = shown("clair")
        val themed = Themes.themed(ctx)
        assertEquals(Themes.color(themed, R.color.text_value), tv.currentTextColor)
        assertEquals(0xFF, background(tv) ushr 24)
        // Dark text on a light background
        assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(tv.currentTextColor, background(tv)) >= 4.5)
    }

    @Test fun darkThemeOpaque() {
        Prefs(ctx).raw.edit().putInt("theme_mode", 1).commit()
        val tv = shown("sombre")
        assertEquals(0xFF, background(tv) ushr 24)
        assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(tv.currentTextColor, background(tv)) >= 4.5)
    }

    @Test fun bigTextWrapped() {
        val tv = shown("taille")
        assertEquals(26f, tv.textSize, 0.5f)
        assertEquals(1920 * 7 / 10, tv.maxWidth)
    }

    @Test fun durations() {
        assertEquals(4_000L, Toasts.durationMs(false))
        assertEquals(6_000L, Toasts.durationMs(true))
    }

    @Test fun newMessageReplacesAndLeavesInTime() {
        val looper = shadowOf(Looper.getMainLooper())
        val first = shown("un")
        assertTrue(Toasts.shown === first)
        val second = shown("deux"); val t0 = android.os.SystemClock.uptimeMillis()
        assertTrue("the first one left", Toasts.shown === second)
        // The fade-in's frames move the test clock: measured from the message's own start
        looper.idleFor(t0 + 3_900 - android.os.SystemClock.uptimeMillis(), TimeUnit.MILLISECONDS)
        assertTrue(Toasts.shown === second)
        looper.idleFor(200, TimeUnit.MILLISECONDS)
        assertTrue(Toasts.shown == null)
    }
}
