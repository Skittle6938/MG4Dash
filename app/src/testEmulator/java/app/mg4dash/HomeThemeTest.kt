package app.mg4dash

import android.app.Activity
import android.os.Looper
import app.mg4dash.car.CarProps
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Themes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
    private val open = mutableListOf<org.robolectric.android.controller.ActivityController<MainActivity>>()
    @After fun end() {
        // Left running, a home follows the song in the next tests, with this one's files (LyricsCardTest)
        open.forEach { try { it.pause().stop().destroy() } catch (_: Exception) {} }
        Themes.recreateForTest = null; Themes.readyForTest = null; Themes.resetNight(); lights(false)
    }

    private fun home(style: Int): MainActivity = homeController(style).get()
    private fun homeController(style: Int): org.robolectric.android.controller.ActivityController<MainActivity> {
        Prefs(RuntimeEnvironment.getApplication()).raw.edit().clear().putInt("theme_mode", 0).putBoolean("night_by_sun", false)
            .putInt("home_style", style).putBoolean("tutorial_seen", true).putBoolean("tutorial_shortcuts_seen", true).commit()
        return Robolectric.buildActivity(MainActivity::class.java).setup().also { open += it }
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
        assertEquals("style $style", listOf<Activity>(a), asked)
    }
    /** The look changed while home was away: built again once when it comes back, not by each watcher. */
    private fun builtOnceComingBack(style: Int) {
        lights(on = true)
        val home = homeController(style); val a = home.get(); pass(6_000)
        home.pause().stop(); val was = Themes.isLight(a)
        Prefs(a).raw.edit().putInt("theme_mode", if (was) 1 else 2).commit()
        assertNotEquals("the look did change", was, Themes.isLight(a))
        home.start().resume()
        assertEquals("style $style", listOf<Activity>(a), asked)
    }
    @Test fun standardBuiltOnceComingBack() = builtOnceComingBack(0)
    @Test fun simpleBuiltOnceComingBack() = builtOnceComingBack(1)

    /** A panel drawn in home's window is not taken away: the change waits for it to close. */
    @Test fun aPanelOverHomeHoldsTheChange() {
        lights(on = true)
        val a = home(1); pass(6_000)
        app.mg4dash.ui.Tutorial.show(a)
        lights(on = false); pass(21_000)
        assertEquals(emptyList<Activity>(), asked.toList())
        a.findViewById<android.view.ViewGroup>(android.R.id.content).let { it.removeViewAt(it.childCount - 1) }
        pass(6_000)
        assertEquals(listOf<Activity>(a), asked)
    }

    @Test fun theAppsDrawerFollowsTheLights() {
        home(1); asked.clear(); lights(on = true); pass(21_000); asked.clear()
        val a = Robolectric.buildActivity(app.mg4dash.apps.AppsActivity::class.java).setup().get(); pass(6_000)
        assertEquals(emptyList<Activity>(), asked.toList())
        lights(on = false); pass(21_000)
        assertEquals(1, asked.count { it === a })
    }

    @Test fun standardLightOnceTheCarAnswers() = lightOnceTheCarAnswers(0)
    @Test fun simpleLightOnceTheCarAnswers() = lightOnceTheCarAnswers(1)
}
