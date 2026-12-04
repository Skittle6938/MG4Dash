package app.mg4dash

import android.os.Looper
import app.mg4dash.system.WheelPress
import app.mg4dash.system.WheelShortcuts
import app.mg4dash.system.WheelSide
import app.mg4dash.ui.PopupLeds
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The drawing over the climate pop-up kept ready only when a "*" (left or right alike) is set to the pop-up in
 * MG4Dash (04/12, owner), set up and removed at once when that setting changes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PopupArmedTest {
    private val c get() = RuntimeEnvironment.getApplication()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @After fun clear() {
        WheelSide.values().forEach { WheelShortcuts.clear(c, it) }
        idle()
    }

    @Test fun none() {
        assertFalse(PopupLeds.armed(c))
        PopupLeds.sync(c); idle()
        assertFalse(PopupLeds.listening)
    }

    @Test fun leftOnly() {
        WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP); idle()
        assertTrue(PopupLeds.armed(c))
        assertTrue(PopupLeds.listening)
    }

    @Test fun rightOnly() {
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP); idle()
        assertTrue(PopupLeds.armed(c))
        assertTrue(PopupLeds.listening)
    }

    @Test fun otherShortcutsDoNotArm() {
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, "page/ENERGY")
        WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.LONG, WheelShortcuts.OPEN); idle()
        assertFalse(PopupLeds.armed(c))
        assertFalse(PopupLeds.listening)
    }

    @Test fun changedLive() {
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP); idle()
        assertTrue(PopupLeds.listening)
        // Moved to the left: still armed
        WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP)
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, null); idle()
        assertTrue(PopupLeds.listening)
        // Removed: nothing kept ready
        WheelShortcuts.clear(c, WheelSide.LEFT); idle()
        assertFalse(PopupLeds.listening)
    }

    /**
     * 04/12, on the car: the wheel's function never came as an event, so nothing was drawn. A "*" press alone must
     * bring the drawing while the pop-up is open, and take it away when it closes.
     */
    @Test fun drawnWithoutPropertyEvents() {
        WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP); idle()
        assertTrue(PopupLeds.listening)
        try {
            app.mg4dash.car.CarProps.setMock(app.mg4dash.car.CarProps.SWC_FUNCTION, 2)
            PopupLeds.starPressed(c)
            val until = System.currentTimeMillis() + 3_000
            while (!PopupLeds.drawingShown && System.currentTimeMillis() < until) {
                Thread.sleep(20); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            }
            assertTrue("drawn after a star press, no event", PopupLeds.drawingShown)
            app.mg4dash.car.CarProps.setMock(app.mg4dash.car.CarProps.SWC_FUNCTION, 0)
            PopupLeds.starPressed(c)
            val gone = System.currentTimeMillis() + 3_000
            while (PopupLeds.drawingShown && System.currentTimeMillis() < gone) {
                Thread.sleep(20); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            }
            assertFalse("gone with the pop-up", PopupLeds.drawingShown)
        } finally { app.mg4dash.car.CarProps.setMock(app.mg4dash.car.CarProps.SWC_FUNCTION, null) }
    }
}
