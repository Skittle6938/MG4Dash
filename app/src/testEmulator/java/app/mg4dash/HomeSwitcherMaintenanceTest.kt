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
}
