package app.mg4dash

import android.graphics.Rect
import android.view.View
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.WheelPill
import app.mg4dash.ui.TileDrawing
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The Climate page's buttons told by drawings, and the heated wheel's own button (#242). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ClimatePageTilesTest {
    private val bench = ClimatePageBench
    private val before = bench.flow.value
    @After fun clean() { bench.flow.value = before; CarLook(RuntimeEnvironment.getApplication()).rhd = null }

    private fun views(a: ClimateActivity) = bench.all(a.window.decorView)
    private fun of(a: ClimateActivity, id: Int) = views(a).filterIsInstance<TextView>().single { it.contentDescription == a.getString(id) }
    private fun at(v: View) = Rect().also { var x = v.translationX; var y = v.translationY; var p = v
        while (p.parent is View) { x += p.left; y += p.top; p = p.parent as View; x += p.translationX; y += p.translationY }
        it.set(Math.round(x), Math.round(y), Math.round(x) + v.width, Math.round(y) + v.height) }

    @Test fun drawnInEveryLanguageWithTheirMeaningKept() {
        for (lang in listOf("en", "fr", "de", "es", "it", "nl", "tr", "cs", "el")) {
            RuntimeEnvironment.setQualifiers("$lang-w1920dp-h720dp-land-mdpi")
            val c = bench.open(); val a = c.get()
            for (id in listOf(R.string.cl_def_front, R.string.cl_def_rear, R.string.cl_defrost_link, R.string.cl_eco_link, R.string.cl_air_outside, R.string.cl_windshield, R.string.cl_face, R.string.cl_feet))
                of(a, id).let { assertTrue("$lang: ${a.getString(id)}", it.foreground is TileDrawing); assertEquals("$lang: no word", "", it.text.toString()) }
            val words = views(a).filterIsInstance<TextView>().filter { it.isClickable && (it.text.toString() in listOf("A/C", "ECO") || it.text.startsWith(a.getString(R.string.chip_auto))) }
            assertEquals(lang, 3, words.size); assertEquals("$lang: one size", 1, words.map { it.textSize }.distinct().size)
            c.pause().stop().destroy()
        }
    }

    @Test fun theAirsDrawingFollowsTheCar() {
        val c = bench.open(); val a = c.get()
        for ((v, id) in listOf(0 to R.string.cl_air_recirc, 2 to R.string.cl_air_auto, 1 to R.string.cl_air_outside)) {
            bench.flow.value = bench.warm.copy(recirc = v); bench.layout(a.window.decorView)
            assertEquals(v == 2, of(a, id).isSelected)
        }
        c.pause().stop().destroy()
    }

    @Test fun outletsAlikeAndInLineWithTheSeatsSize() {
        for (rhd in listOf(false, true)) for (heated in listOf(false, true)) {
            val c = bench.open(heated = heated, rhd = rhd); val a = c.get()
            val r = listOf(R.string.cl_windshield, R.string.cl_face, R.string.cl_feet).map { at(of(a, it)) }
            assertEquals("one size", listOf(140 to 66), r.map { it.width() to it.height() }.distinct())
            assertEquals("in line", 1, r.map { it.left }.distinct().size)
            assertTrue("apart", r[0].bottom < r[1].top && r[1].bottom < r[2].top)
            c.pause().stop().destroy()
        }
    }

    @Test fun theWheelHasItsButtonOnlyWhenHeated() {
        for (rhd in listOf(false, true)) {
            val c = bench.open(rhd = rhd); val a = c.get()
            val pill = views(a).filterIsInstance<WheelPill>().single(); val touch = at(pill)
            assertTrue(pill.isShown && pill.on); assertEquals(a.getString(R.string.cl_wheel_heat), pill.contentDescription)
            assertEquals("at the hub, on the driver's side", if (rhd) 1260f else 736f, touch.exactCenterX(), 4f); assertEquals(316f, touch.exactCenterY(), 4f)
            bench.flow.value = bench.warm.copy(wheelHeat = 2); bench.layout(a.window.decorView)
            assertFalse("off", pill.on)
            // One touch, one change: the wheel under it does not take it too
            val root = a.window.decorView; val t = android.os.SystemClock.uptimeMillis()
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP))
                android.view.MotionEvent.obtain(t, t, action, touch.exactCenterX(), touch.exactCenterY(), 0).let { root.dispatchTouchEvent(it); it.recycle() }
            bench.layout(root)
            assertEquals("switched on once", 1, CarBridge.state.value.wheelHeat); assertTrue(pill.on)
            c.pause().stop().destroy()
        }
        val c = bench.open(heated = false)
        assertFalse(views(c.get()).filterIsInstance<WheelPill>().single().isShown)
        c.pause().stop().destroy()
    }
}
