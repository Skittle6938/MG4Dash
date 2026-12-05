package app.mg4dash

import android.util.TypedValue
import app.mg4dash.ui.Themes
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Each accent's selection colour is its action colour lighter or deeper, never another hue (05/12: the blue's was cyan). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AccentHueTest {
    private fun colour(style: Int, attr: Int): Int {
        val t = RuntimeEnvironment.getApplication().resources.newTheme().apply { applyStyle(style, true) }
        val tv = TypedValue(); check(t.resolveAttribute(attr, tv, true)); return tv.data
    }

    private fun hsl(c: Int) = FloatArray(3).also { androidx.core.graphics.ColorUtils.colorToHSL(c, it) }

    @Test fun selectionKeepsTheActionsHue() {
        val bad = (Themes.ACCENTS + Themes.ACCENTS_LIGHT).mapNotNull { style ->
            val a = hsl(colour(style, R.attr.mgAction)); val s = hsl(colour(style, R.attr.mgSelect))
            // Greys: no hue to keep
            if (a[1] < .1f || s[1] < .1f) return@mapNotNull null
            val gap = Math.abs(a[0] - s[0]).let { minOf(it, 360f - it) }
            if (gap >= 10f) "${RuntimeEnvironment.getApplication().resources.getResourceEntryName(style)}: $gap°" else null
        }
        assertTrue("hue gaps: $bad", bad.isEmpty())
    }

    /** Light look (05/12, owner): switches and menus in the buttons' colour, readable on the white panel (3:1 at least). */
    @Test fun lightSelectionReadableOnWhite() {
        val bad = Themes.ACCENTS_LIGHT.mapNotNull { style ->
            val c = androidx.core.graphics.ColorUtils.calculateContrast(colour(style, R.attr.mgSelect), 0xFFFFFFFF.toInt())
            if (c < 3.0) "${RuntimeEnvironment.getApplication().resources.getResourceEntryName(style)}: $c" else null
        }
        assertTrue("under 3:1: $bad", bad.isEmpty())
    }

    /** The buttons' colour dots show each accent as it is in the current mode, not always the dark look's. */
    @Test fun dotsFollowTheMode() {
        val c = RuntimeEnvironment.getApplication()
        val light = Themes.accentDots(c, light = true); val dark = Themes.accentDots(c, light = false)
        org.junit.Assert.assertEquals(Themes.ACCENTS.size, dark.size)
        org.junit.Assert.assertEquals(colour(Themes.ACCENTS_LIGHT[0], R.attr.mgAction), light[0])
        org.junit.Assert.assertEquals(colour(Themes.ACCENTS[0], R.attr.mgAction), dark[0])
        assertTrue("the light blue differs from the dark one", light[0] != dark[0])
    }
}
