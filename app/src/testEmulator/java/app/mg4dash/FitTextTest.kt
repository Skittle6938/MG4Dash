package app.mg4dash

import android.text.TextPaint
import android.widget.TextView
import app.mg4dash.ui.FitText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Texts as big as their room allows (04/12): the largest size that holds, never under the minimum. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28])
class FitTextTest {
    @Test fun largestSizeThatHolds() {
        // Holds up to 15 px: from 20 sp at a scale of 1, the first size at or under 15
        assertEquals(15f, FitText.size(20f, 10f, 1f) { it <= 15f }, 0f)
        assertEquals("max when it holds", 20f, FitText.size(20f, 10f, 1f) { true }, 0f)
        assertEquals("never under the minimum", 10f, FitText.size(20f, 10f, 1f) { false }, 0f)
        assertEquals("in half steps", 17.5f, FitText.size(20f, 10f, 2f) { it <= 35.4f }, 0f)
    }

    @Test fun holdsOnItsLines() {
        val p = TextPaint().apply { textSize = 20f }
        val w = p.measureText("Freinage d'urgence").toInt() + 2
        assertTrue(FitText.holds("Freinage d'urgence", p, w, 1))
        assertFalse(FitText.holds("Freinage d'urgence automatique", p, w, 1))
        assertTrue(FitText.holds("Freinage d'urgence automatique", p, w, 2))
        // A word wider than the room is never held, whatever the lines
        assertFalse(FitText.holds("Notbremsassistenzsystemeinstellung", p, w, 3))
        // Two lines that hold in the width but not in a chip's height
        assertTrue(FitText.holds("Freinage d'urgence automatique", p, w, 2))
        assertFalse(FitText.holds("Freinage d'urgence automatique", p, w, 2, height = (p.fontSpacing * 1.5f).toInt()))
        // Two lines: the best split, "Od posledního" over "nabití"
        assertEquals(p.measureText("Od posledního"), FitText.twoLineWidth("Od posledního nabití", p), .01f)
    }

    @Test fun appliedToAView() {
        val v = TextView(RuntimeEnvironment.getApplication())
        FitText.apply(v, 20f, 12f)
        v.text = "Spurhalteassistent mit Lenkeingriff"
        v.measure(android.view.View.MeasureSpec.makeMeasureSpec(150, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(0, 0))
        v.layout(0, 0, 150, v.measuredHeight)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val sp = v.textSize / v.resources.displayMetrics.scaledDensity
        assertTrue("shrunk: $sp", sp < 20f && sp >= 12f)
        // Set again with other sizes: the new ones replace the old
        FitText.apply(v, 14f, 12f)
        v.text = "Lane"
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(14f, v.textSize / v.resources.displayMetrics.scaledDensity, .01f)
    }

    /** One line while it stays at a readable size, else two lines rather than tiny. */
    @Test fun twoLinesRatherThanTiny() {
        val ctx = RuntimeEnvironment.getApplication()
        fun lay(v: TextView, w: Int) {
            v.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(0, 0))
            v.layout(0, 0, w, v.measuredHeight)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        val short = TextView(ctx).apply { text = "Lane keeping" }
        FitText.apply(short, 17f, 13f, wrapBelow = 15f); lay(short, 400)
        assertEquals(1, short.maxLines)
        assertEquals(17f, short.textSize / short.resources.displayMetrics.scaledDensity, .01f)
        val long = TextView(ctx)
        FitText.apply(long, 17f, 13f, wrapBelow = 15f)
        long.text = "Mantenimiento de carril"
        val p = android.text.TextPaint(long.paint).apply { textSize = 15f * long.resources.displayMetrics.scaledDensity }
        lay(long, (p.measureText("Mantenimiento de carril") * .7f).toInt())
        assertEquals(2, long.maxLines)
        assertTrue(long.textSize / long.resources.displayMetrics.scaledDensity >= 13f)
    }

    /** Side by side at one size (#242): the smallest needed among those shown, again when one takes another's place. */
    @Test fun togetherAtOneSize() {
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val row = android.widget.LinearLayout(a)
        val (short, long, other) = listOf("A/C", "Spurhalteassistent", "ECO").map { t -> TextView(a).apply { text = t; FitText.apply(this, 30f, 12f) }.also { row.addView(it, android.widget.LinearLayout.LayoutParams(150, 60)) } }
        val all = listOf(short, long, other); long.visibility = android.view.View.GONE
        a.setContentView(row); FitText.together(all)
        fun settle() {
            row.measure(android.view.View.MeasureSpec.makeMeasureSpec(600, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(60, android.view.View.MeasureSpec.EXACTLY))
            row.layout(0, 0, 600, 60); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        fun sp(v: TextView) = v.textSize / v.resources.displayMetrics.scaledDensity
        settle()
        assertEquals("the hidden one does not count", listOf(30f, 30f), listOf(sp(short), sp(other)))
        other.visibility = android.view.View.GONE; long.visibility = android.view.View.VISIBLE; settle(); FitText.refit(short); settle()
        assertTrue("the long word's size", sp(long) < 30f); assertEquals(sp(long), sp(short), .01f)
        other.visibility = android.view.View.VISIBLE; long.visibility = android.view.View.GONE; settle(); FitText.refit(short); settle()
        assertEquals("large again", listOf(30f, 30f), listOf(sp(short), sp(other)))
    }
}
