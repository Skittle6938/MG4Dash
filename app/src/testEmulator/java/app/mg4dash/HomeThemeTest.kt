package app.mg4dash

import android.app.Activity
import android.os.Looper
import app.mg4dash.car.CarProps
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Themes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** Day / night followed by the home left in front, Standard and Simple: it used to be the Standard one's alone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class HomeThemeTest {
    private val asked = mutableListOf<Activity>()

    private fun lights(on: Boolean) {
        CarProps.setIntArea(Themes.SIDE_LIGHTS, 0, if (on) 3 else 0, "test")
        CarProps.setIntArea(Themes.DAY_NIGHT, 0x1000000, if (on) 3 else 1, "test")
    }
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    @Before fun start() {
        Themes.resetNight(); Themes.readyForTest = true; Themes.recreateForTest = { asked += it }
    }
    @After fun end() { Themes.recreateForTest = null; Themes.readyForTest = null; Themes.resetNight(); lights(false) }

    private fun home(style: Int): MainActivity {
        Prefs(RuntimeEnvironment.getApplication()).raw.edit().clear().putInt("theme_mode", 0).putBoolean("night_by_sun", false)
            .putInt("home_style", style).putBoolean("tutorial_seen", true).commit()
        return Robolectric.buildActivity(MainActivity::class.java).setup().get()
    }

    private fun followsTheLights(style: Int) {
        lights(on = true)
        val a = home(style); assertEquals(style, a.let { Prefs(it).homeStyle })
        pass(6_000)
        assertEquals("style $style, nothing changed", emptyList<Activity>(), asked)
        assertFalse(Themes.isLight(a))
        // A short tunnel's length is not enough, then the change holds: built again once
        lights(on = false); pass(21_000)
        assertEquals("style $style, lights off", listOf<Activity>(a), asked)
    }
    @Test fun standardFollowsTheLights() = followsTheLights(0)
    @Test fun simpleFollowsTheLights() = followsTheLights(1)

    /** A start by day: built dark until the car answers, then light without leaving the home. */
    private fun lightOnceTheCarAnswers(style: Int) {
        lights(on = false); Themes.readyForTest = false
        val a = home(style); assertFalse(Themes.isLight(a)); pass(1_000)
        assertEquals(emptyList<Activity>(), asked.toList())
        Themes.readyForTest = true; pass(6_000)
        assertEquals("style $style", a, asked.firstOrNull())
    }
    @Test fun standardLightOnceTheCarAnswers() = lightOnceTheCarAnswers(0)
    @Test fun simpleLightOnceTheCarAnswers() = lightOnceTheCarAnswers(1)
}
