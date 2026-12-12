package app.mg4dash

import app.mg4dash.car.CarProps
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Themes
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #212: Android's night mode (held by the car's own display setting) only counts before the car answers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "night")
class ThemeNightTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    /** A position where the sun is at its highest (day) or lowest (night) right now. */
    private fun sunAt(day: Boolean) {
        val utcHours = (System.currentTimeMillis() % 86_400_000L) / 3_600_000.0
        var lon = ((if (day) 12.0 else 0.0) - utcHours) * 15.0
        while (lon > 180) lon -= 360.0
        while (lon < -180) lon += 360.0
        val f = app.mg4dash.map.LocationRepo::class.java.getDeclaredField("_location").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (f.get(app.mg4dash.map.LocationRepo) as kotlinx.coroutines.flow.MutableStateFlow<android.location.Location?>).value =
            android.location.Location("test").apply { latitude = 45.0; longitude = lon }
    }

    private fun car(side: Int, dayNight: Int) {
        CarProps.setIntArea(Themes.SIDE_LIGHTS, 0, side, "test")
        CarProps.setIntArea(Themes.DAY_NIGHT, 0x1000000, dayNight, "test")
    }

    @Before fun start() {
        Prefs(ctx).raw.edit().clear().putInt("theme_mode", 0).putBoolean("night_by_sun", true).commit()
        Themes.resetNight(); Themes.readyForTest = true
    }
    @After fun end() { Themes.readyForTest = null; Themes.resetNight() }

    @Test fun androidNightIgnoredOnceTheCarAnswers() {
        sunAt(day = true); car(0, 1)
        assertFalse("car ready, Android at night, lights off, sun up: light", Themes.isNight(ctx))
        assertTrue(Themes.isLight(ctx))
    }

    @Test fun androidNightAHintBeforeTheCarAnswers() {
        Themes.readyForTest = false
        sunAt(day = true); car(0, 1)
        assertTrue("car not ready, Android at night: dark", Themes.isNight(ctx))
    }

    @Test fun lightsOnDark() {
        sunAt(day = true); car(3, 1)
        assertTrue("side lights on: dark", Themes.isNight(ctx))
    }

    @Test fun sunsetWithTheOptionDark() {
        sunAt(day = false); car(0, 1)
        assertTrue("sun down, option on: dark", Themes.isNight(ctx))
        Themes.resetNight()
        Prefs(ctx).nightBySun = false
        assertFalse("sun down, option off, lights off: light", Themes.isNight(ctx))
    }

    @Test fun reportLine() {
        sunAt(day = true); car(0, 1)
        val line = Themes.nightReport(ctx)
        assertTrue(line, line.startsWith("android night, side lights 0, day/night mode ") && line.endsWith("sun day → light"))
    }
}
