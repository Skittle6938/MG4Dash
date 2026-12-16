package app.mg4dash

import android.app.Activity
import android.os.Looper
import app.mg4dash.system.Firmware
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Fullscreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** #215, older firmwares: SAIC's dock looked for after start, hidden again only when it is really on screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SaicDockStartTest {
    private val reader = Fullscreen.windowsReader
    private val dock = listOf(Fullscreen.Win("NavigationBar", "com.android.systemui", "NAVIGATION_BAR", "142x640@0,80"),
        Fullscreen.Win("StatusBar", "com.android.systemui", "STATUS_BAR", "1920x80@0,0"))

    private fun firmware(gen: Firmware.Gen?) = Firmware::class.java.getDeclaredField("cached").apply { isAccessible = true }.set(Firmware, gen)

    @Before fun legacy() {
        firmware(Firmware.Gen.SWI68)
        Prefs(RuntimeEnvironment.getApplication()).raw.edit().clear().commit()
    }

    @After fun reset() { Fullscreen.windowsReader = reader; firmware(null) }

    private fun focus(act: Activity, on: Boolean) {
        val root = act.window.decorView.rootView.parent
        root.javaClass.getMethod("windowFocusChanged", Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).invoke(root, on, true)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Restores done by one start check at +30 s with [windows] on screen and home [focused]. */
    private fun check(windows: List<Fullscreen.Win>, focused: Boolean): Int {
        Fullscreen.windowsReader = { windows }
        val act = Robolectric.buildActivity(Activity::class.java).setup().visible().get()
        focus(act, focused)
        val before = Fullscreen.restores
        Fullscreen.startCheck(act, 30_000L)
        val until = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < until) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        return Fullscreen.restores - before
    }

    @Test fun dockAbsentNothingMoves() = assertEquals(0, check(emptyList(), focused = true))

    @Test fun dockSeenAtThirtySecondsHiddenAgain() = assertTrue(check(dock, focused = true) > 0)

    @Test fun homeWithoutTheFocusNothing() = assertEquals(0, check(dock, focused = false))
}
