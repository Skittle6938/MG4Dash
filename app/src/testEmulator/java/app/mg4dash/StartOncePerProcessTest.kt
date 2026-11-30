package app.mg4dash

import android.os.Looper
import app.mg4dash.energy.ConsumptionEstimator
import app.mg4dash.energy.EnergyLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The tests make a new app for every test in one JVM (30/11: the suite filled its 2 GB heap): what the app's start
 * sets up for the whole process is set up once, or replaces the previous one, never piled up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StartOncePerProcessTest {
    private val app get() = RuntimeEnvironment.getApplication() as LauncherApp

    private fun call(name: String, vararg args: Any) {
        val m = LauncherApp::class.java.declaredMethods.first { it.name == name }
        m.isAccessible = true
        m.invoke(app, *args)
    }

    private fun activeChildren(owner: Any): Int {
        val f = owner.javaClass.getDeclaredField("scope").apply { isAccessible = true }
        val job = (f.get(owner) as CoroutineScope).coroutineContext[Job]!!
        return job.children.count { it.isActive }
    }

    @Test fun crashHandlersNotChained() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        call("installCrashGuard")
        call("tellRescueWhenCodeDoesNotLoad", app.baseContext)
        call("installCrashGuard")
        assertSame("the same handler, not one more around it", before, Thread.getDefaultUncaughtExceptionHandler())
    }

    @Test fun oneConsumptionCollector() {
        ConsumptionEstimator.start(app)
        ConsumptionEstimator.start(app)
        ConsumptionEstimator.start(app)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, activeChildren(ConsumptionEstimator))
    }

    @Test fun oneEnergyLoggerPair() {
        EnergyLogger.start(app)
        EnergyLogger.start(app)
        assertEquals(2, activeChildren(EnergyLogger))
    }
}
