package app.mg4dash

import android.app.Activity
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.system.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

/** The Greek labels corrected by their translator (#237), longer than the ones they replace: whole wherever they show. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "el-w1920dp-h720dp-land-mdpi")
class GreekLabelsTest {
    private val before = CarBridge.state.value
    @After fun end() = CarBridge.testState { before }

    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private val faults = mutableListOf<String>()

    private fun <T : Activity> check(cls: Class<T>, where: String, vararg ids: Int) {
        CarBridge.testState { it.copy(connected = true, driveMode = 3, steeringMode = 2, brakePedalMode = 0) }
        val a = Robolectric.buildActivity(cls).setup().get()
        repeat(6) { shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS) }
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); root.layout(0, 0, 1920, 720)
        for (id in ids) {
            val t = a.getString(id); val name = a.resources.getResourceEntryName(id)
            val shown = views(root).filterIsInstance<TextView>().filter { it.isShown && it.width > 0 && it.text.toString().contains(t, ignoreCase = true) }
            if (shown.isEmpty()) faults += "$where $name: not found"
            for (v in shown) {
                val l = v.layout; val s = v.text.toString()
                val broken = (1 until l.lineCount).any { i -> val e = l.getLineEnd(i - 1); e in 1 until s.length && !s[e - 1].isWhitespace() && !s[e].isWhitespace() }
                val cut = (0 until l.lineCount).any { l.getEllipsisCount(it) > 0 } || l.getLineEnd(l.lineCount - 1) < s.length ||
                    l.height > v.height - v.compoundPaddingTop - v.compoundPaddingBottom + 1 || v.paint.measureText(s) > (v.width - v.compoundPaddingLeft - v.compoundPaddingRight + 1) * l.lineCount
                println("FIT $where $name: ${v.textSize} px, ${v.paint.measureText(s).toInt()} in ${v.width}, ${l.lineCount} line(s)${if (broken || cut) " FAULT" else ""}")
                if (broken || cut) faults += "$where $name: ${v.paint.measureText(s)} in ${v.width}, ${l.lineCount} line(s)"
            }
        }
        a.finish()
    }

    @Test fun wholeOnThePagesAndCards() {
        val sp = Prefs(RuntimeEnvironment.getApplication()).raw
        for (vertical in listOf(true, false)) for (style in 1..2) {
            val w = "${if (vertical) "side" else "bottom"} bar, style $style,"
            fun set(home: Int) = sp.edit().clear().putInt("theme_mode", 1).putInt("theme_style", style).putBoolean("vertical_dock", vertical).putInt("home_style", home).putBoolean("tutorial_shortcuts_seen", true)
            set(0).commit()
            check(VehicleActivity::class.java, "$w vehicle", R.string.ps_hint, *(if (vertical) intArrayOf(R.string.sr_custom_only) else intArrayOf()))
            check(EnergyActivity::class.java, "$w energy", R.string.en_last_year)
            set(0).putString("home_layout", "full").putString("slots_full", "tl=climate;tc=map;tr=media;bl=energy;bc=consumption;br=trip").commit()
            Prefs(RuntimeEnvironment.getApplication()).consumptionPeriod = 2
            check(MainActivity::class.java, "$w small consumption card", R.string.en_last_year)
            set(Prefs.STYLE_BIG).putString("home_layout_big", "big_band_bottom").putString("slots_big_band_bottom", "tl=climate;tr=media;b=energy").commit()
            check(MainActivity::class.java, "$w climate quarter", R.string.big_more)
        }
        assertEquals(emptyList<String>(), faults)
    }
}
