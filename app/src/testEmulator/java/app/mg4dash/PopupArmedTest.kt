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

/** MG4Dash draws over the climate pop-up only when a "*" (left or right alike) opens it from MG4Dash (04/12, owner). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PopupArmedTest {
    private val c get() = RuntimeEnvironment.getApplication()

    @After fun clear() {
        WheelSide.values().forEach { WheelShortcuts.clear(c, it) }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun none() = assertFalse(PopupLeds.armed(c))

    @Test fun leftOnly() {
        WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP)
        assertTrue(PopupLeds.armed(c))
    }

    @Test fun rightOnly() {
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP)
        assertTrue(PopupLeds.armed(c))
    }

    @Test fun otherShortcutsDoNot() {
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, "page/ENERGY")
        WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.LONG, WheelShortcuts.OPEN)
        assertFalse(PopupLeds.armed(c))
    }

    @Test fun changedLive() {
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP)
        WheelShortcuts.set(c, WheelSide.LEFT, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP)
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.SHORT, null)
        assertTrue(PopupLeds.armed(c))
        WheelShortcuts.clear(c, WheelSide.LEFT)
        assertFalse(PopupLeds.armed(c))
    }
}
