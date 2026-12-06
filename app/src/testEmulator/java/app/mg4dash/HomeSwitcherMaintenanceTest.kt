package app.mg4dash

import app.mg4dash.system.HomeSwitcher
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Maintenance mode (and the crash guard's): SAIC home comes back first, then each step runs whatever the others do. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HomeSwitcherMaintenanceTest {
    @Test fun maintenanceStepsGoOnPastAFailingOne() {
        val ran = ArrayList<String>()
        HomeSwitcher.afterStockHome(RuntimeEnvironment.getApplication(), false, listOf(
            "a" to { ran += "a" },
            "profiles" to { throw IllegalStateException("damaged profile") },
            "c" to { ran += "c" },
        ))
        assertEquals(listOf("a", "c"), ran)
    }

    /** The crash guard leaves the driver's own maintenance mode alone (06/12 review). */
    @Test fun crashGuardKeepsTheDriversMaintenance() {
        assertEquals(true, LauncherApp.fallsBack(3, maintenance = false, auto = false))
        assertEquals(false, LauncherApp.fallsBack(2, maintenance = false, auto = false))
        assertEquals("the driver's maintenance", false, LauncherApp.fallsBack(3, maintenance = true, auto = false))
        assertEquals("the guard's own maintenance", true, LauncherApp.fallsBack(3, maintenance = true, auto = true))
    }

    /** SAIC home opened before the maintenance steps, which may block or throw (06/12 review). */
    @Test fun saicHomeOpenedBeforeTheSteps() {
        val a = RuntimeEnvironment.getApplication()
        val shadow = org.robolectric.Shadows.shadowOf(a)
        shadow.clearNextStartedActivities()
        var openedFirst: Boolean? = null
        val ok = HomeSwitcher.switchToStock(a, auto = true, steps = listOf(
            "first" to { openedFirst = shadow.peekNextStartedActivity()?.hasCategory(android.content.Intent.CATEGORY_HOME) == true },
            "profiles" to { throw IllegalStateException("damaged profile") },
        ))
        assertEquals(true, ok)
        assertEquals(true, openedFirst)
        app.mg4dash.system.Prefs(a).valetMode = false
    }

    /** SAIC home put back by the rescue app: maintenance entered in full, then MG4Dash restarted light (06/12 review). */
    @Test fun rescueStockEntersMaintenanceAndRestartsLight() {
        val a = RuntimeEnvironment.getApplication()
        val ran = ArrayList<String>()
        app.mg4dash.system.Rescue.stockByRescue(a, steps = listOf("undo" to { ran += "undo" }), restart = { ran += "restart" })
        assertEquals(listOf("undo", "restart"), ran)
        assertEquals(true, app.mg4dash.system.Prefs(a).valetMode)
        assertEquals(false, app.mg4dash.system.Prefs(a).valetAuto)
        app.mg4dash.system.Prefs(a).valetMode = false
    }
}
