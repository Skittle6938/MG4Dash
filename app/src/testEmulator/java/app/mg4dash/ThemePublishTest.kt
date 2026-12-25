package app.mg4dash

import app.mg4dash.system.Apps
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Themes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The theme Radio Dash reads: "bg,accent,light,vertical,0,wide,right,am,fog". Its bar follows MG4Dash's width and
 * side (Radio Dash #2), the 8th field turns its AM band on (off by default), the 9th says MG's fog light button is
 * hidden by the shortcuts menu (Radio Dash's left bar then takes the full height).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ThemePublishTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun prefs() = app.getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE)
    /** vertical, 0, wide, right */
    private fun bar(f: List<String>) = f.subList(3, 7)

    /** #132: the theme's real colours for MG4Dash Rescue's update screen, five #AARRGGBB. */
    @Test fun rescueScreenColours() {
        val c = Themes.rescueColors(app).split(",")
        assertEquals(5, c.size)
        c.forEach { assertTrue(it, Regex("#[0-9A-F]{8}").matches(it)) }
    }

    @Test fun narrowBarOnTheLeft() {
        prefs().edit().putBoolean("vertical_dock", true).putBoolean("wide_bar", false).putInt("bar_side", 1).commit()
        assertEquals(listOf("1", "0", "0", "0"), bar(Themes.published(app).split(",")))
    }

    @Test fun wideBarOnTheRight() {
        prefs().edit().putBoolean("vertical_dock", true).putBoolean("wide_bar", true).putInt("bar_side", 2).commit()
        val f = Themes.published(app).split(",")
        assertEquals(15, f.size)
        assertEquals(listOf("1", "0", "1", "1"), bar(f))
    }

    @Test fun amBandOffByDefault() {
        assertEquals("0", Themes.published(app).split(",")[7])
        prefs().edit().putBoolean("radio_dash_am", true).commit()
        assertEquals("1", Themes.published(app).split(",")[7])
    }

    @Test fun fogButtonHiddenWithTheShortcutsMenu() {
        prefs().edit().putBoolean("shortcuts_menu", false).commit()
        assertEquals("0", Themes.published(app).split(",")[8])
        prefs().edit().putBoolean("shortcuts_menu", true).commit()
        assertEquals("1", Themes.published(app).split(",")[8])
    }

    /** MG4Radio #5: the Android Auto button's choice for Radio Dash's bars (10th) and the other app (11th). */
    @Test fun projectionChoice() {
        prefs().edit().remove("dock_aa_target").commit()
        assertEquals(listOf("0", ""), Themes.published(app).split(",").subList(9, 11))
        prefs().edit().putString("dock_aa_target", Apps.CARPLAY.flattenToString()).commit()
        assertEquals(listOf("1", ""), Themes.published(app).split(",").subList(9, 11))
        prefs().edit().putString("dock_aa_target", "com.waze/.FreeMapAppActivity").commit()
        assertEquals(listOf("2", "com.waze/.FreeMapAppActivity"), Themes.published(app).split(",").subList(9, 11))
        prefs().edit().remove("dock_aa_target").commit()
    }

    /** The 12th field (Grand affichage, MG4Radio contract): 1 in the mode, 0 in the other styles, the 11th left as it was. */
    @Test fun bigDisplayTwelfth() {
        prefs().edit().putInt("home_style", 0).putString("dock_aa_target", "com.waze/.FreeMapAppActivity").commit()
        assertEquals(listOf("com.waze/.FreeMapAppActivity", "0"), Themes.published(app).split(",").subList(10, 12))
        prefs().edit().putInt("home_style", Prefs.STYLE_BIG).commit()
        assertEquals("1", Themes.published(app).split(",")[11])
        prefs().edit().putInt("home_style", 1).remove("dock_aa_target").commit()
        assertEquals(listOf("", "0"), Themes.published(app).split(",").subList(10, 12))
    }

    /** The 13th and 14th fields (Soft style and Simple home, for MG4Radio to match the sidebar style). */
    @Test fun softStyleAndSimpleHome() {
        // Explicit Classic on Standard home: soft=0, simple=0
        prefs().edit().putInt("home_style", Prefs.STYLE_STANDARD).putInt("theme_style", 1).commit()
        assertEquals(listOf("0", "0"), Themes.published(app).split(",").subList(12, 14))
        // Explicit Soft on Standard home: soft=1, simple=0
        prefs().edit().putInt("theme_style", 2).commit()
        assertEquals(listOf("1", "0"), Themes.published(app).split(",").subList(12, 14))
        // Explicit Classic on Simple home: soft=0, simple=1
        prefs().edit().putInt("home_style", Prefs.STYLE_SIMPLE).putInt("theme_style", 1).commit()
        assertEquals(listOf("0", "1"), Themes.published(app).split(",").subList(12, 14))
        // Default theme_style (0) follows home: Soft on Simple (1, 1), Classic on Standard (0, 0) and Big (0, 0)
        prefs().edit().putInt("theme_style", 0).putInt("home_style", Prefs.STYLE_SIMPLE).commit()
        assertEquals(listOf("1", "1"), Themes.published(app).split(",").subList(12, 14))
        prefs().edit().putInt("home_style", Prefs.STYLE_BIG).commit()
        assertEquals(listOf("0", "0"), Themes.published(app).split(",").subList(12, 14))
    }

    /** The 15th field (index 14): Radio layout (0 follow home, 1 simple, 2 full). */
    @Test fun radioLayoutFifteenth() {
        prefs().edit().remove("radio_layout").commit()
        assertEquals("0", Themes.published(app).split(",")[14])
        prefs().edit().putInt("radio_layout", 1).commit()
        assertEquals("1", Themes.published(app).split(",")[14])
        prefs().edit().putInt("radio_layout", 2).commit()
        assertEquals("2", Themes.published(app).split(",")[14])
        prefs().edit().putInt("radio_layout", 9).commit()
        assertEquals("2", Themes.published(app).split(",")[14])
        prefs().edit().putInt("radio_layout", -1).commit()
        assertEquals("0", Themes.published(app).split(",")[14])
    }
}
