package app.mg4dash

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.car.CarWindows
import app.mg4dash.car.CarWindows.Win
import app.mg4dash.settings.WindowCalibration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

/** Calibration of the windows without a sensor (29/11): their own times, the wizard, its safeties. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class WindowCalibrationTest {
    private val sent = mutableListOf<Pair<Win, Int>>()
    private var driver: Float? = 0f
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Before fun fakeCar() {
        CarWindows.init(ctx); CarWindows.reset()
        CarWindows.testWorker = Handler(Looper.getMainLooper())
        CarWindows.testSend = { w, v -> sent += w to v; true }
        CarWindows.testDriver = { driver }
        WindowCalibration.off = { it() }
        app.mg4dash.system.Prefs(ctx).raw.edit().clear().commit()
    }

    @After fun realCar() { CarWindows.testWorker = null; CarWindows.testSend = null; CarWindows.testDriver = null }

    private fun run(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    @Test fun calibratedTimesReplaceTheCourse() {
        assertNull(CarWindows.calibration(Win.REAR_LEFT, ctx))
        assertEquals(CarWindows.COURSE_DEFAULT_MS, CarWindows.courseFor(Win.REAR_LEFT, true, ctx))
        CarWindows.setCalibration(ctx, Win.REAR_LEFT, 4_100, 4_600)
        assertEquals(4_600L to 5_100L, CarWindows.calibration(Win.REAR_LEFT, ctx))
        assertEquals(4_600L, CarWindows.courseFor(Win.REAR_LEFT, true, ctx))
        assertEquals(5_100L, CarWindows.courseFor(Win.REAR_LEFT, false, ctx))
        // The others keep the common time
        assertEquals(CarWindows.COURSE_DEFAULT_MS, CarWindows.courseFor(Win.REAR_RIGHT, false, ctx))
        CarWindows.clearCalibrations(ctx)
        assertNull(CarWindows.calibration(Win.REAR_LEFT, ctx))
    }

    @Test fun closeAllHoldsEachWindowItsOwnTime() {
        CarWindows.setCalibration(ctx, Win.REAR_LEFT, 2_500, 3_500)   // up held 4 s
        CarWindows.all(open = false, origin = "test")
        run(3_000)
        val heldAt3s = sent.filter { it.first == Win.REAR_LEFT }
        assertTrue("rear left still held at 3 s", heldAt3s.last().second == CarWindows.UP)
        run(1_000)
        assertEquals("its turn comes 0.54 s after the press: still held at 4 s", CarWindows.UP, sent.last { it.first == Win.REAR_LEFT }.second)
        run(1_000)
        assertEquals("rear left stopped after its 4 s", CarWindows.STOP, sent.last { it.first == Win.REAR_LEFT }.second)
    }

    private fun texts(v: View): List<TextView> = if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else listOfNotNull(v as? TextView)

    private fun wizard(): Pair<android.app.Activity, () -> TextView> {
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        WindowCalibration.show(a, Win.REAR_RIGHT, "Arrière droite") {}
        run(400)
        val d = ShadowDialog.getLatestDialog()
        assertNotNull(d)
        val labels = listOf(R.string.wcal_closed, R.string.wcal_start_down, R.string.wcal_bottom, R.string.wcal_start_up, R.string.wcal_top, R.string.wcal_save).map { a.getString(it) }
        return a to { texts(d.window!!.decorView).first { it.text.toString() in labels } }
    }

    @Test fun wizardMeasuresDownAndUp() {
        val (a, big) = wizard()
        assertEquals(a.getString(R.string.wcal_closed), big().text)
        assertEquals("closing: held up", CarWindows.UP, sent.last { it.first == Win.REAR_RIGHT }.second)
        big().performClick(); run(300)
        assertEquals(CarWindows.STOP, sent.last { it.first == Win.REAR_RIGHT }.second)
        big().performClick(); run(300)                     // start down
        assertEquals(a.getString(R.string.wcal_bottom), big().text)
        run(4_000)
        assertEquals(CarWindows.DOWN, sent.last { it.first == Win.REAR_RIGHT }.second)
        big().performClick(); run(300)                     // at the bottom
        big().performClick(); run(300)                     // start up
        run(5_000)
        big().performClick(); run(300)                     // at the top
        assertEquals(a.getString(R.string.wcal_save), big().text)
        big().performClick(); run(300)
        val (down, up) = CarWindows.calibration(Win.REAR_RIGHT, ctx)!!
        assertTrue("down $down", down in 4_700L..5_100L)
        assertTrue("up $up", up in 5_700L..6_100L)
    }

    /** 10/12 : no lever condition; SWI181's unreadable lever had blocked it (#198). Here the lever reads as unknown. */
    @Test fun startsWhateverTheLever() {
        wizard()
        assertEquals("closing: held up", CarWindows.UP, sent.last { it.first == Win.REAR_RIGHT }.second)
    }

    @Test fun aWindowSwitchStopsIt() {
        val (_, big) = wizard()
        big().performClick(); run(300)
        big().performClick(); run(600)                      // going down
        driver = .3f; run(700)                               // the driver's window moved: a switch was used
        assertEquals(CarWindows.STOP, sent.last { it.first == Win.REAR_RIGHT }.second)
        val before = sent.size; run(1_000)
        assertTrue("no more commands", sent.drop(before).none { it.first == Win.REAR_RIGHT && it.second == CarWindows.DOWN })
    }
}
