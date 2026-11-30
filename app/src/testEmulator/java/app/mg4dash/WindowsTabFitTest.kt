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
 * The Windows tab made denser (30/11, owner): each window's down and up times on one line, both steppers whole, in every
 * language at 1920 × 720 with the wide bar; a switch and its value on one row, the value never flipping the switch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class WindowsTabFitTest {
    private fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }

    private fun open(): SettingsActivity {
        Prefs(RuntimeEnvironment.getApplication()).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("wide_bar", true)
            .putBoolean("tutorial_shortcuts_seen", true).commit()
        val i = Intent(RuntimeEnvironment.getApplication(), SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_TAB, 4)
        return Robolectric.buildActivity(SettingsActivity::class.java, i).setup().get().also { idle() }
    }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private fun rect(v: View) = IntArray(2).also { v.getLocationOnScreen(it) }.let { Rect(it[0], it[1], it[0] + v.width, it[1] + v.height) }

    @Test fun timesOnOneLineInEveryLanguage() {
        val bad = mutableListOf<String>()
        for (lang in listOf("en", "fr", "de", "es", "it", "nl", "tr", "cs")) {
            RuntimeEnvironment.setQualifiers("$lang-w1920dp-h720dp-land-mdpi")
            val a = open()
            val lines = all(a.window.decorView).filter { it.tag == "wcal_times" }.map { it as LinearLayout }
            if (lines.size != 3) bad += "$lang: ${lines.size} lines of times"
            for (line in lines) {
                val box = rect(line)
                // label, stepper, label, stepper
                val steppers = (0 until line.childCount).map { line.getChildAt(it) }.filter { it !is TextView }.map { it as LinearLayout }
                if (steppers.size != 2) { bad += "$lang: ${steppers.size} steppers"; continue }
                val tops = steppers.map { rect(it).centerY() }
                if (Math.abs(tops[0] - tops[1]) > 2) bad += "$lang: not on the same line"
                for (st in steppers) for (k in 0 until st.childCount) {
                    val c = st.getChildAt(k); val r = rect(c)
                    val full = if (k == 1) c.width >= c.measuredWidth else c.width == c.layoutParams.width
                    if (!full || r.left < box.left || r.right > box.right) bad += "$lang: ${(c as? TextView)?.text} cut (${c.width} of ${c.layoutParams.width})"
                }
                val labels = (0 until line.childCount).map { line.getChildAt(it) }.filterIsInstance<TextView>()
                labels.forEach { if (it.layout != null && it.layout.getEllipsisCount(0) > 0) bad += "$lang: « ${it.text} » shortened" }
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun theValueNeverFlipsItsSwitch() {
        val a = open()
        val p = Prefs(a)
        val before = p.raw.getBoolean("win_autoclose_speed_on", true)
        val title = all(a.window.decorView).filterIsInstance<TextView>().first { it.text == a.getString(R.string.wc_speed) }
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
