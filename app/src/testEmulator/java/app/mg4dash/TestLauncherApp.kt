package app.mg4dash

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import org.robolectric.TestLifecycleApplication
import java.lang.reflect.Method

/**
 * The tests' app, taken by Robolectric by its name ("Test" and the app's class): the screens a test leaves open end with it.
 * Robolectric leaves them alive: some 400 tests did, and their homes, following the car during the next tests of the same
 * process, asked to be built again in the middle of one, which failed at random (22/12, "synchronization barrier token").
 */
class TestLauncherApp : LauncherApp(), TestLifecycleApplication {
    private val alive = LinkedHashSet<Activity>()

    override fun onCreate() {
        registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) { alive += activity }
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) { alive -= activity }
        })
        super.onCreate()
    }

    override fun beforeTest(method: Method) {}
    override fun prepareTest(test: Any) {}

    /**
     * Their lifecycle, which stops what they follow, then every window. One taken down later (an old message, replaced by the
     * next test's) with a drawing still asked for gives back its barrier by number, and Robolectric starts the numbers again at
     * each test: it was the barrier of the screen under test.
     */
    override fun afterTest(method: Method) {
        for (a in alive.toList()) {
            val life = (a as? LifecycleOwner)?.lifecycle as? LifecycleRegistry ?: continue
            if (life.currentState.isAtLeast(Lifecycle.State.CREATED)) life.currentState = Lifecycle.State.DESTROYED
        }
        alive.clear()
        val type = Class.forName("android.view.WindowManagerGlobal")
        val windows = type.getMethod("getInstance").invoke(null)
        val views = (type.getDeclaredField("mViews").apply { isAccessible = true }.get(windows) as List<*>).toList()
        val remove = type.getMethod("removeView", View::class.java, Boolean::class.javaPrimitiveType)
        // The latest first: a window over a screen before it
        for (v in views.asReversed()) try { remove.invoke(windows, v, true) } catch (_: Exception) {}
        app.mg4dash.system.Projection.resetForTest()
    }
}
