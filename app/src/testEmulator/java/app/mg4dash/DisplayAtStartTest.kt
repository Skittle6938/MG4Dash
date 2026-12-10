package app.mg4dash

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.mg4dash.car.CarBridge
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** #203: MG4Dash turns the screen on at startup only when it had turned it off itself. */
@RunWith(RobolectricTestRunner::class)
class DisplayAtStartTest {
    private val p = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("mg4launcher", Context.MODE_PRIVATE)

    @Test fun freshStartLeavesTheScreenAlone() {
        p.edit().clear().commit()
        assertFalse(CarBridge.restoreDisplayAtStart(p))
    }

    @Test fun turnedOffByDashThenRelaunched() {
        p.edit().clear().commit()
        CarBridge.markDisplayOff(p, true)
        assertTrue(CarBridge.restoreDisplayAtStart(p))
        CarBridge.markDisplayOff(p, false)
        assertFalse(CarBridge.restoreDisplayAtStart(p))
    }

    @Test fun noUnconditionalOnAtConnection() {
        val src = File("src/main/java/app/mg4dash/car/CarBridge.kt").readText()
        assertTrue(src.contains("if (restoreDisplayAtStart(rangePrefs())) setDisplay(true)"))
        assertFalse(src.contains("displayChecked = true; setDisplay(true)"))
    }
}
