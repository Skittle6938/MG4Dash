package app.mg4dash

import app.mg4dash.car.CarProps
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Themes
import org.junit.After
import org.junit.Assert.assertEquals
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

    /** The 3rd field of mg4dash_theme, read by Radio Dash and MG4Link: 1 light, 0 dark. */
    private fun published(): String {
        Themes.publish(ctx)
        return android.provider.Settings.Global.getString(ctx.contentResolver, "mg4dash_theme").split(',')[2]
    }
    private fun publishedBefore(light: Int) =
        android.provider.Settings.Global.putString(ctx.contentResolver, "mg4dash_theme", "0,23,$light,1,0,0,0,0,1,0,,0")

    @Test fun dayStartNeverPublishesDark() {
        publishedBefore(1); Themes.readyForTest = false
        sunAt(day = true); car(0, 1)
        assertFalse("our own screen waits in the dark (#64)", Themes.isLight(ctx))
        assertEquals("lights not read yet: the look published before", "1", published())
        Themes.readyForTest = true
        assertEquals("lights read, off: light", "1", published())
    }

    @Test fun nightStartPublishesDarkOnceTheLightsAreRead() {
        publishedBefore(1); Themes.readyForTest = false
        sunAt(day = true); car(3, 3)
        assertEquals("lights not read yet", "1", published())
        Themes.readyForTest = true
        assertEquals("lights on: dark at the first read", "0", published())
    }

    @Test fun theOtherFieldsFollowBeforeTheLightsAreRead() {
        publishedBefore(1); Themes.readyForTest = false
        Prefs(ctx).themeAccent = 5
        Themes.publish(ctx)
        assertEquals("5", android.provider.Settings.Global.getString(ctx.contentResolver, "mg4dash_theme").split(',')[1])
    }

    @Test fun forcedLookOrNothingPublishedBefore() {
        Themes.readyForTest = false
        android.provider.Settings.Global.putString(ctx.contentResolver, "mg4dash_theme", null)
        assertEquals("nothing published before: the look shown", "0", published())
        publishedBefore(1); Prefs(ctx).raw.edit().putInt("theme_mode", 1).commit()
        assertEquals("dark chosen: at once", "0", published())
        publishedBefore(0); Prefs(ctx).raw.edit().putInt("theme_mode", 2).commit()
        assertEquals("light chosen: at once", "1", published())
    }

    @Test fun reportLine() {
        sunAt(day = true); car(0, 1)
        val line = Themes.nightReport(ctx)
        assertTrue(line, line.startsWith("android night, side lights 0, day/night mode ") && line.endsWith("sun day → light"))
    }
}
