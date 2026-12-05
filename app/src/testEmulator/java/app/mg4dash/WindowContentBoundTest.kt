package app.mg4dash

import android.app.Activity
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Fullscreen
import app.mg4dash.ui.Windows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** A window's content keeps within its room, so its buttons stay in sight (25/11: long release notes hid Install). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class WindowContentBoundTest {
    private val notes = (1..300).joinToString("\n") { "Line $it of the release notes" }

    private fun measuredHeight(v: View): Int {
        v.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        return v.measuredHeight
    }

    @Test fun longContentIsBounded() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val room = 400
        val ownScroll = ScrollView(a).apply { addView(TextView(a).apply { text = notes }) }
        assertTrue("a content that scrolls by itself", measuredHeight(Rows.scrolling(a, ownScroll, room)) <= room)
        assertTrue("a plain content", measuredHeight(Rows.scrolling(a, TextView(a).apply { text = notes }, room)) <= room)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun helpReplacesExplanationsFromTheSecondLine() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        a.setTheme(R.style.Theme_MG4Launcher)
        Fullscreen.applyDecor(a.window.decorView, true)
        val detail = "The full explanation is available through the information button."
        var changes = 0
        val title = "A setting"
        val row = Rows.rowWithHelp(a, title, detail, null) { changes++ }
        fun texts(v: View): Sequence<TextView> = sequence {
            if (v is TextView) yield(v)
            else if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(texts(v.getChildAt(i)))
        }
        val label = texts(row).first { it.text == title }
        val description = texts(row).first { it.text == detail }
        val info = texts(row).first { it.contentDescription == a.getString(R.string.st_info_about, title) }
        fun layout(width: Int) {
            row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            row.layout(0, 0, row.measuredWidth, row.measuredHeight)
        }
        layout(1000)
        assertEquals(1, description.lineCount)
        assertEquals(View.VISIBLE, description.visibility)
        assertEquals(View.INVISIBLE, info.visibility)
        layout(420)
        assertEquals(2, description.lineCount)
        assertEquals(View.GONE, description.visibility)
        assertEquals(View.VISIBLE, info.visibility)
        assertEquals(label.currentTextColor, info.currentTextColor)
        assertEquals(label.textSize, info.textSize, 0f)
        assertEquals(label.top + label.baseline, info.top + info.baseline)
        assertTrue("the badge follows the text, not the edge of the row", info.left - label.right in 0..4)
        assertEquals(0, (description.parent as View).height)
        info.performClick()
        assertEquals(0, changes)
        val dialog = ShadowDialog.getLatestDialog()
        val window = dialog.window!!
        val message = texts(window.decorView).first { it.text == detail }
        assertEquals(24f, message.textSize / message.resources.displayMetrics.scaledDensity, .01f)
        val hideBars = View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN
        assertEquals(hideBars, window.decorView.systemUiVisibility and hideBars)
        dialog.dismiss()
        assertFalse(dialog.isShowing)
        layout(1000)
        assertEquals(View.VISIBLE, description.visibility)
        assertEquals(View.INVISIBLE, info.visibility)
    }

    /** MG4Dash's notes (their own ScrollView), Radio Dash's and AirLink's (a message): Install whole, with its margin. */
    @Test fun installButtonWholeInTheWindow() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        a.setTheme(R.style.Theme_MG4Launcher)
        for (own in listOf(true, false)) for (limit in listOf(720, 640, 560)) {
            val content: View = if (own) ScrollView(a).apply { addView(TextView(a).apply { text = notes }) } else Windows.message(a, notes)
            val install = Rows.actionButton(a, "Install") {}
            val d = Windows.show(a, "MG4Dash 1.7.4-beta21", content, widthDp = 1100, buttons = listOf(install))
            shadowOf(Looper.getMainLooper()).idle()
            val decor = d.window!!.decorView
            // The window manager's passes at this height
            repeat(2) {
                decor.measure(View.MeasureSpec.makeMeasureSpec(1100, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST))
                decor.layout(0, 0, decor.measuredWidth, decor.measuredHeight)
                shadowOf(Looper.getMainLooper()).idle()
            }
            val at = IntArray(2); install.getLocationInWindow(at)
            val bottom = at[1] + install.height
            assertTrue("own=$own limit=$limit: window ${decor.measuredHeight}", decor.measuredHeight <= limit)
            assertTrue("own=$own limit=$limit: Install full height (${install.height})", install.height >= 56)
            assertTrue("own=$own limit=$limit: Install bottom $bottom keeps its margin in ${decor.measuredHeight}", bottom <= decor.measuredHeight - 20)
            d.dismiss()
        }
    }
}
