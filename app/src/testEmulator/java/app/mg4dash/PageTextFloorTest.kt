package app.mg4dash

import android.widget.LinearLayout
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The pages' 20 sp floor (04/12): texts built on them take it at once, and the Energy page's legend keeps its lines
 * from one refresh to the next (they were built again at 18 sp, then enlarged: the figures blinked).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class PageTextFloorTest {
    @Test fun textsBuiltOnAPageTakeItsFloor() {
        val a = Robolectric.buildActivity(app.mg4dash.pages.EnergyActivity::class.java).setup().get()
        val kit = app.mg4dash.ui.Kit(a)
        assertEquals(20f, kit.text("x", 14f).textSize / a.resources.displayMetrics.scaledDensity, .01f)
        assertEquals("larger stays", 28f, kit.text("x", 28f).textSize / a.resources.displayMetrics.scaledDensity, .01f)
        assertEquals(20f, app.mg4dash.ui.MinText.at(a, 15f), 0f)
    }

    @Test fun legendKeptBetweenRefreshes() {
        val a = Robolectric.buildActivity(app.mg4dash.pages.EnergyActivity::class.java).setup().get()
        val page = (a.javaClass.getDeclaredField("controller\$delegate").apply { isAccessible = true }.get(a) as Lazy<*>).value!!
        val render = page.javaClass.getDeclaredMethod("renderConsumption", FloatArray::class.java).apply { isAccessible = true }
        val legend = page.javaClass.getDeclaredField("legend").apply { isAccessible = true }.get(page) as LinearLayout
        render.invoke(page, floatArrayOf(18f, 2f, 1f, 3f, 0f))
        val first = (0 until legend.childCount).map { legend.getChildAt(it) }
        val figure = (first[0] as LinearLayout).getChildAt(2) as TextView
        render.invoke(page, floatArrayOf(18.4f, 2.1f, 1f, 3.2f, 0f))
        assertEquals(first, (0 until legend.childCount).map { legend.getChildAt(it) })
        assertSame(figure, (legend.getChildAt(0) as LinearLayout).getChildAt(2))
        assertTrue(figure.text.startsWith("12,1") || figure.text.startsWith("12.1"))
        assertEquals(20f, figure.textSize / a.resources.displayMetrics.scaledDensity, .01f)
    }
}
