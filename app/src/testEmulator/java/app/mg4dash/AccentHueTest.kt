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
}
