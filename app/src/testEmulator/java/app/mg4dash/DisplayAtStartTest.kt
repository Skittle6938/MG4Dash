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
        CarBridge.markDisplayOff(p, true, boot = 3)
        assertTrue(CarBridge.restoreDisplayAtStart(p, boot = 3))
        CarBridge.markDisplayOff(p, false, boot = 3)
        assertFalse(CarBridge.restoreDisplayAtStart(p, boot = 3))
    }

    @Test fun onlyInTheSameBoot() {
        p.edit().clear().commit()
        CarBridge.markDisplayOff(p, true, boot = 7)
        assertTrue(CarBridge.restoreDisplayAtStart(p, boot = 7))
        assertFalse("the head unit restarted since", CarBridge.restoreDisplayAtStart(p, boot = 8))
    }

    @Test fun litBySomeoneElse() {
        p.edit().clear().commit()
        CarBridge.markDisplayOff(p, true, boot = 7)
        CarBridge.markDisplayOff(p, false, boot = 7)   // the screen-on broadcast
        assertFalse(CarBridge.restoreDisplayAtStart(p, boot = 7))
        val src = File("src/main/java/app/mg4dash/car/CarBridge.kt").readText()
        assertTrue(Regex("""markDisplayOff\(rangePrefs\(\), false\)\s*\n\s*if \(_state.value.hvacOn""").containsMatchIn(src))
    }

    @Test fun noUnconditionalOnAtConnection() {
        val src = File("src/main/java/app/mg4dash/car/CarBridge.kt").readText()
        assertTrue(src.contains("if (restoreDisplayAtStart(rangePrefs())) setDisplay(true)"))
        assertFalse(src.contains("displayChecked = true; setDisplay(true)"))
    }
}
