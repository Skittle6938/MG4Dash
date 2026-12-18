package app.mg4dash

import android.content.Intent
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * The Windows tab made denser (30/11): each window on one line (name, down and up under their headings, its
 * button), all whole, in every language at 1920 × 720 with the wide bar; a switch and its value on one row, the value never flipping the switch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class WindowsTabFitTest {
    private fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }

    private fun open(before: (android.content.Context) -> Unit = {}): SettingsActivity {
        Prefs(RuntimeEnvironment.getApplication()).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("wide_bar", true)
            .putBoolean("tutorial_shortcuts_seen", true).commit()
        before(RuntimeEnvironment.getApplication())
        val i = Intent(RuntimeEnvironment.getApplication(), SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_TAB, SettingsActivity.TAB_CAR)
        return Robolectric.buildActivity(SettingsActivity::class.java, i).setup().get().also { a ->
            idle()
            var row: View = all(a.window.decorView).first { (it as? TextView)?.text?.toString() == a.getString(R.string.st_tab_windows) }
            while (!row.hasOnClickListeners()) row = row.parent as View
            row.performClick(); idle()
        }
    }

    /** The windows' window, opened from the Car tab. */
    private fun shown(): View = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private fun rect(v: View) = IntArray(2).also { v.getLocationOnScreen(it) }.let { Rect(it[0], it[1], it[0] + v.width, it[1] + v.height) }

    @Test fun oneLinePerWindowInEveryLanguage() {
        val bad = mutableListOf<String>()
        for (lang in listOf("en", "fr", "de", "es", "it", "nl", "tr", "cs", "el")) {
            RuntimeEnvironment.setQualifiers("$lang-w1920dp-h720dp-land-mdpi")
            val a = open { ctx ->
                // The widest values and both buttons: one window calibrated, one at 15.0 s each way
                app.mg4dash.car.CarWindows.setCalibration(ctx, app.mg4dash.car.CarWindows.Win.FRONT_RIGHT, 4_100, 4_600)
                app.mg4dash.car.CarWindows.setTime(ctx, app.mg4dash.car.CarWindows.Win.REAR_LEFT, true, 15_000)
                app.mg4dash.car.CarWindows.setTime(ctx, app.mg4dash.car.CarWindows.Win.REAR_LEFT, false, 15_000)
            }
            val views = all(shown())
            val heads = views.filter { it.tag == "wcal_heads" }.map { it as LinearLayout }
            val lines = views.filter { it.tag == "wcal_line" }.map { it as LinearLayout }
            if (heads.size != 1 || lines.size != 3) { bad += "$lang: ${heads.size} headings, ${lines.size} lines"; continue }
            val headings = (0 until heads[0].childCount).map { heads[0].getChildAt(it) }.filterIsInstance<TextView>()
            headings.forEach { if (it.lineCount != 1 || (it.layout?.getEllipsisCount(0) ?: 0) > 0 || it.layout.getLineWidth(0) > it.width) bad += "$lang: heading « ${it.text} » cut" }
            for (line in lines) {
                val box = rect(line)
                val kids = (0 until line.childCount).map { line.getChildAt(it) }
                if (kids.size != 4) { bad += "$lang: ${kids.size} parts on a line"; continue }
                val (name, down, up, button) = kids
                if ((name as TextView).lineCount > 2) bad += "$lang: « ${name.text} » on ${name.lineCount} lines"
                // Everything on the same line, inside it
                val centre = rect(down).centerY()
                listOf(up, button).forEach { if (Math.abs(rect(it).centerY() - centre) > 2) bad += "$lang: not on one line" }
                kids.forEach { val r = rect(it); if (r.left < box.left || r.right > box.right) bad += "$lang: ${(it as? TextView)?.text ?: it.javaClass.simpleName} outside its line" }
                // − value + whole and not squeezed
                for (st in listOf(down, up).map { it as LinearLayout }) for (k in 0 until st.childCount) {
                    val c = st.getChildAt(k) as TextView
                    val whole = if (k == 1) c.layout.getLineWidth(0) <= c.width - c.paddingLeft - c.paddingRight + 1 else c.width == c.layoutParams.width
                    if (!whole || rect(c).right > rect(st).right) bad += "$lang: « ${c.text} » cut (${c.width})"
                }
                // The button's word whole
                val b = button as TextView
                if (b.lineCount != 1 || b.layout.getLineWidth(0) > b.width - b.paddingLeft - b.paddingRight + 1) bad += "$lang: « ${b.text} » cut"
                // Columns under their headings
                listOf(down, up).zip(headings).forEach { (st, h) -> if (Math.abs(rect(st).centerX() - rect(h).centerX()) > 2) bad += "$lang: « ${h.text} » not over its column" }
            }
            if (lines.map { rect(it.getChildAt(3)).left }.distinct().size != 1) bad += "$lang: buttons not aligned"
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun theValueNeverFlipsItsSwitch() {
        val a = open()
        val p = Prefs(a)
        val before = p.raw.getBoolean("win_autoclose_speed_on", true)
        val title = all(shown()).filterIsInstance<TextView>().first { it.text == a.getString(R.string.wc_speed) }
        var row: View = title
        while (!row.hasOnClickListeners()) row = row.parent as View
        val plus = all(row).filterIsInstance<TextView>().first { it.text == "+" }
        val t = android.os.SystemClock.uptimeMillis()
        plus.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, 5f, 5f, 0))
        plus.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t + 50, android.view.MotionEvent.ACTION_UP, 5f, 5f, 0))
        idle()
        assertEquals("the switch kept", before, app.mg4dash.car.WindowAutoClose.settings(a).speedOn)
        assertEquals("one step of 5 km/h", 25, app.mg4dash.car.WindowAutoClose.settings(a).speedKmh)
        row.performClick(); idle()
        assertEquals("the row flips it", !before, app.mg4dash.car.WindowAutoClose.settings(a).speedOn)
        val stepper = plus.parent as View
        assertEquals(if (!before) 1f else 0.4f, stepper.alpha, 0.01f)
    }
}
