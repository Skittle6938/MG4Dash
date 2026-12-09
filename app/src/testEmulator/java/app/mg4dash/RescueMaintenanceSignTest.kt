package app.mg4dash

import app.mg4dash.system.Log
import app.mg4dash.system.Rescue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Audit A1, app side: a start in maintenance mode draws no home, so it never gives MG4Dash Rescue a sign of life (the
 * rescue took it for a repaired home and marked the repair "recompiled" while SAIC home stayed in front).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RescueMaintenanceSignTest {
    @Test fun aStartInMaintenanceModeGivesNoSignOfLife() {
        val app = RuntimeEnvironment.getApplication() as LauncherApp
        val quiet = Log.quiet
        try {
            val before = Rescue.aliveAsked
            app.startMaintenance()
            assertEquals("signs of life asked by a maintenance start (steps ${LauncherApp.MAINTENANCE_START})", before, Rescue.aliveAsked)
        } finally {
            Log.quiet = quiet
        }
    }
}
