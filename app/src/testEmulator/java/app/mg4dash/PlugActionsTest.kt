package app.mg4dash

import android.content.Context
import app.mg4dash.energy.PlugActions
import app.mg4dash.system.Prefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #29: Energy page and switch-off on plugging in, both off by default; only a real plugging in counts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PlugActionsTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()

    @Test fun offByDefault() {
        val p = Prefs(c); p.raw.edit().clear().commit()
        assertFalse(p.plugEnergyPage); assertFalse(p.plugPowerOff)
    }

    @Test fun onlyARealPlugging() {
        assertTrue("charger", PlugActions.pluggedIn(0, 1))
        assertTrue("waiting to charge", PlugActions.pluggedIn(0, 2))
        assertTrue("V2L adapter", PlugActions.pluggedIn(0, 11))
        assertFalse("already plugged at start", PlugActions.pluggedIn(null, 1))
        assertFalse("still plugged", PlugActions.pluggedIn(1, 1))
        assertFalse("unplugged", PlugActions.pluggedIn(1, 0))
        assertFalse("nothing", PlugActions.pluggedIn(0, 0))
    }

    @Test fun slowChargerOnly() {
        assertTrue(PlugActions.slowCharger(1, 2, 0))
        assertFalse("fast charger", PlugActions.slowCharger(1, 0, 2))
        assertFalse("AC gun not reported", PlugActions.slowCharger(1, null, null))
        assertFalse("V2L adapter", PlugActions.slowCharger(11, 2, 0))
        assertFalse("discharging", PlugActions.slowCharger(13, 2, 0))
    }
}
