package app.mg4dash.props

import android.os.Handler
import app.mg4dash.brightness.SmartBrightness
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** D3: a brightness correction is learnt in the profile that was active when the driver let the slider go. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BrightnessProps {
    private val c = RuntimeEnvironment.getApplication()
    private val worker: Handler by lazy {
        val f = SmartBrightness::class.java.getDeclaredField("worker\$delegate").apply { isAccessible = true }
        (f.get(SmartBrightness) as Lazy<*>).value as Handler
    }
    private fun idle(ms: Long) { shadowOf(worker.looper).idleFor(Duration.ofMillis(ms)); shadowOf(android.os.Looper.getMainLooper()).idle() }
    private fun clearCurve() = Prefs(c).raw.edit().remove(SmartBrightness.curveKey(c)).commit()

    @Test fun learntInTheProfileOfTheRelease() = runBlocking<Unit> {
        val a = Profiles.current(c)
        val b = Profiles.create(c, "B", fromCurrent = false).first!!
        checkAll(Props.config(500), Arb.int(0, 255), Arb.long(0, 2 * SmartBrightness.STABLE_MS)) { v, switchAfter ->
            Profiles.switchTo(c, b.id, "test"); clearCurve(); Profiles.switchTo(c, a.id, "test"); clearCurve()
            SmartBrightness.userSet(c, v, final = true)
            idle(switchAfter)
            Profiles.switchTo(c, b.id, "test")
            idle(2 * SmartBrightness.STABLE_MS)
            val inB = SmartBrightness.curve(c).points.size
            Profiles.switchTo(c, a.id, "test")
            assertTrue("released at $v in A, switched to B ${switchAfter} ms later: B learnt $inB point(s)", inB == 0)
        }
    }
}
