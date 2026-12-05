package app.mg4dash

import android.content.Context
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.ui.Themes
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The buttons' default colour is Sky (5/12): for whoever never chose one; a colour chosen, royal blue included, stays. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class DefaultAccentTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val settings get() = ctx.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE)

    @Before fun clean() {
        listOf("mg4launcher", "mg4_sound_triggers", Profiles.FILE).forEach { ctx.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
    }

    private fun action(c: Context): Int {
        val a = Themes.themed(c).obtainStyledAttributes(intArrayOf(R.attr.mgAction))
        try { return a.getColor(0, 0) } finally { a.recycle() }
    }

    @Test fun skyIsTheDefault() {
        assertEquals(23, Themes.DEFAULT_ACCENT)
        assertEquals(Themes.DEFAULT_ACCENT, Prefs(ctx).themeAccent)
        assertEquals(Themes.accentDots(ctx)[Themes.DEFAULT_ACCENT], action(ctx))
        // Royal blue still offered first, at its place
        assertEquals(R.style.MgAccent_Blue, Themes.ACCENTS[0])
    }

    @Test fun updateWithoutAChoiceTakesTheNewDefault() {
        // An install from before, buttons never chosen: no key, other settings there
        settings.edit().putInt("theme_bg", 2).putBoolean("defaults_v1", true).commit()
        assertEquals(Themes.DEFAULT_ACCENT, Prefs(ctx).themeAccent)
    }

    @Test fun aChosenColourStaysRoyalBlueIncluded() {
        Prefs(ctx).themeAccent = 0
        assertEquals(0, Prefs(ctx).themeAccent)
        assertEquals(Themes.accentDots(ctx)[0], action(ctx))
        Prefs(ctx).themeAccent = 1
        assertEquals(1, Prefs(ctx).themeAccent)
    }

    @Test fun newProfileGetsTheDefaultAndTheOldKeepsItsChoice() {
        Prefs(ctx).themeAccent = 0
        val a = Profiles.current(ctx)
        val (b, _) = Profiles.create(ctx, "Sophie", fromCurrent = false)
        Profiles.switchTo(ctx, b!!.id, "test")
        assertEquals(Themes.DEFAULT_ACCENT, Prefs(ctx).themeAccent)
        Profiles.switchTo(ctx, a.id, "test")
        assertEquals(0, Prefs(ctx).themeAccent)
    }

    @Test fun anUnknownIndexFallsBackToTheDefault() {
        settings.edit().putInt("theme_accent", 99).commit()
        assertEquals(Themes.accentDots(ctx)[Themes.DEFAULT_ACCENT], action(ctx))
    }
}
