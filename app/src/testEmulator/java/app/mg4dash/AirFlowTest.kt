package app.mg4dash

import android.view.View
import app.mg4dash.showroom.AirFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #272: smooth phase integration and visibility/power pause for Climate's AirFlow animation. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AirFlowTest {
    @Test fun phaseIntegrationClampsHiccupsAndNeverJumpsOnSpeedChange() {
        val p0 = 0.25f
        val stepNormal = AirFlow.phaseStep(40L, 0.5f)
        val p1 = AirFlow.advancePhase(p0, stepNormal, 1.0f)
        assertTrue("phase advances forward", p1 > p0 && p1 - p0 < 0.05f)

        // Speed change only changes the delta, never teleports the existing phase
        val stepFast = AirFlow.phaseStep(40L, 1.0f)
        val p2 = AirFlow.advancePhase(p1, stepFast, 1.0f)
        assertTrue("faster fan advances more per frame without jumping", (p2 - p1) > (p1 - p0) && (p2 - p1) < 0.05f)

        // Long stall (e.g. 5 s hiccup) is clamped to MAX_DT_MS (80 ms)
        val stepClamped = AirFlow.phaseStep(5_000L, 1.0f)
        val step80 = AirFlow.phaseStep(80L, 1.0f)
        assertEquals(step80, stepClamped, 1e-6f)

        // Wraps cleanly into [0, 1)
        val wrapped = AirFlow.advancePhase(0.99f, step80, 1.0f)
        assertTrue("wrapped in [0, 1): $wrapped", wrapped >= 0f && wrapped < 1f)

        // Negative dt is clamped to 0
        assertEquals(0f, AirFlow.phaseStep(-100L, 1.0f), 1e-6f)
    }

    @Test fun pausesWhenHiddenOrOffAndResumesWhenVisible() {
        val controller = Robolectric.buildActivity(app.mg4dash.pages.ClimateActivity::class.java).setup().visible()
        val a = controller.get()
        try {
            val page = (app.mg4dash.pages.ClimateActivity::class.java.getDeclaredField("controller\$delegate")
                .apply { isAccessible = true }.get(a) as Lazy<*>).value!!
            val air = page.javaClass.getDeclaredField("air").apply { isAccessible = true }.get(page) as AirFlow

            air.power = 0f
            assertFalse("paused when HVAC is off", air.shouldRun(800, 300))

            air.power = 0.6f
            assertTrue("runs when attached, visible, sized, and HVAC on (attached=${air.isAttachedToWindow}, shown=${air.isShown}, winVis=${air.windowVisibility})", air.shouldRun(800, 300))

            air.visibility = View.GONE
            assertFalse("paused when hidden", air.shouldRun(800, 300))

            air.visibility = View.VISIBLE
            assertTrue("resumes when visible again", air.shouldRun(800, 300))
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
