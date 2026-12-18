package app.mg4dash

import android.content.Context
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.ui.Dock
import app.mg4dash.ui.HeroHome
import app.mg4dash.ui.HomeSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Default 3-zone Hero view: slim left dock order, Grand affichage round-trip, profile keys, media duration, and gear labels. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class HeroHomeTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(c)

    @Before fun clean() {
        prefs.raw.edit().clear().commit()
    }

    @Test fun slimDockOrderMatchesMockupAndMapIsToggleable() {
        assertEquals(
            listOf(R.string.dock_home, R.string.dock_map, R.string.dock_music, R.string.dock_apps, R.string.dock_climate, R.string.dock_settings),
            Dock.slimOrder(showMap = true),
        )
        assertEquals(
            listOf(R.string.dock_home, R.string.dock_music, R.string.dock_apps, R.string.dock_climate, R.string.dock_settings),
            Dock.slimOrder(showMap = false),
        )
    }

    @Test fun slimDockActiveOnlyWhenVerticalAndNotBig() {
        prefs.verticalDock = true
        prefs.dockSlim = true
        prefs.homeStyle = Prefs.STYLE_HERO
        assertTrue(Dock.slim(c))

        prefs.homeStyle = Prefs.STYLE_BIG
        assertFalse("Grand affichage uses its own enlarged bar", Dock.slim(c))

        prefs.homeStyle = Prefs.STYLE_HERO
        prefs.verticalDock = false
        assertFalse("Bottom bar is never slim", Dock.slim(c))
    }

    @Test fun toggleBigRoundTripsHeroStyle() {
        prefs.homeStyle = Prefs.STYLE_HERO
        HomeSlots.toggleBig(prefs)
        assertEquals(Prefs.STYLE_BIG, prefs.homeStyle)
        HomeSlots.toggleBig(prefs)
        assertEquals(Prefs.STYLE_HERO, prefs.homeStyle)
    }

    @Test fun heroSettingsClassifiedAsPersonal() {
        assertTrue(Profiles.isPersonal("dock_slim"))
        assertTrue(Profiles.isPersonal("dock_show_map"))
        val defaults = Profiles.firstInstall()
        assertEquals(Prefs.STYLE_HERO, defaults.getJSONArray("home_style").getInt(1))
        assertEquals(true, defaults.getJSONArray("dock_slim").getBoolean(1))
        assertEquals(true, defaults.getJSONArray("dock_show_map").getBoolean(1))
        assertEquals(true, defaults.getJSONArray("panel_none").getBoolean(1))
    }

    @Test fun heroGearLabelsAndMediaDurationsFormatCleanly() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        val hero = HeroHome(activity)
        assertEquals(c.getString(R.string.hero_gear_p), hero.gearLabel(1))
        assertEquals(c.getString(R.string.hero_gear_r), hero.gearLabel(2))
        assertEquals(c.getString(R.string.hero_gear_n), hero.gearLabel(3))
        assertEquals(c.getString(R.string.hero_gear_d), hero.gearLabel(4))
        assertEquals("—", hero.gearLabel(null))
        assertEquals("—", hero.gearLabel(0))
        assertEquals("00:00", HeroHome.formatDuration(0L))
        assertEquals("01:42", HeroHome.formatDuration(102_000L))
        assertEquals("03:54", HeroHome.formatDuration(234_000L))
    }
}
