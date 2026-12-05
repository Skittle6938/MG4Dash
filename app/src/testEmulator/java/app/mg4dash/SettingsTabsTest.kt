package app.mg4dash

import android.graphics.drawable.LayerDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.AppLanguage
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Rows
import app.mg4dash.ui.SwitchView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

/**
 * The five tabs (24/11): every setting of the old layout is in one of them, exactly once (none lost, none twice),
 * and a tab saved before opens the same settings.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class SettingsTabsTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())
    private fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS) }
    private fun texts(v: View): List<String> = if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else listOfNotNull((v as? TextView)?.text?.toString()?.trim())

    /** The settings of the old Home, Appearance, Vehicle, 4G data and System tabs still in the Settings page. */
    private val settings = listOf(
        R.string.ly_edit, R.string.st_cards_offered, R.string.tu_show, R.string.st_bar, R.string.st_wide_bar, R.string.st_shortcuts_menu,
        R.string.st_theme_mode, R.string.st_night_sun, R.string.st_panel_outline,
        R.string.st_theme_bg, R.string.st_theme_accent,
        R.string.st_sound_boot_trigger, R.string.st_sound_volume, R.string.st_lang_formats_desc, R.string.st_own_keyboard,
        R.string.du_last30, R.string.du_detail_open, R.string.st_replace, R.string.st_valet, R.string.st_update_auto, R.string.st_update_beta,
        R.string.un_button, R.string.bk_save, R.string.bk_restore, R.string.bk_history, R.string.bk_token, R.string.st_compat_run, R.string.st_log,
        R.string.st_adb_start,
    )

    @Test fun everySettingOnce() {
        prefs.raw.edit().clear().putBoolean("vertical_dock", true).putInt("theme_mode", 1).commit()
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get().also { idle() }
        val all = texts(a.window.decorView)
        for (id in settings) {
            val label = a.getString(id, "").substringBefore("%").trimEnd(' ', ':', ' ', ' ', '…', '›')
            assertEquals("« $label » once", 1, all.count { it == label || it.startsWith(label) && (it.length - label.length) <= 3 })
        }
    }

    /** Startup sound (29/11): the file, its test and its volume only shown once it is on. */
    @Test fun startupSoundOptionsOnlyWhenOn() {
        prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("settings_tabs_v2", true).putBoolean("settings_tabs_v3", true)
            .putBoolean("settings_tabs_v4", true).putBoolean("settings_tabs_v5", true).putInt("settings_tab", SettingsActivity.TAB_DATA).commit()
        app.mg4dash.sound.SoundTriggerSettings.setBootTriggerEnabled(RuntimeEnvironment.getApplication(), false)
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get().also { idle() }
        fun find(v: View, t: String): TextView? = if (v is ViewGroup) (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it), t) }
            else (v as? TextView)?.takeIf { it.text.toString().trim() == t }
        val volume = find(a.window.decorView, a.getString(R.string.st_sound_volume))!!
        val switch = find(a.window.decorView, a.getString(R.string.st_sound_boot_trigger))!!
        assertEquals("off: hidden", false, volume.isShown)
        var row: View = switch
        while (!row.hasOnClickListeners()) row = row.parent as View
        row.performClick(); idle()
        assertEquals("on: shown", true, volume.isShown)
        row.performClick(); idle()
        assertEquals("off again: hidden", false, volume.isShown)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun allSettingsTabsAreReadableAtTwentySixSpInEveryLanguage() {
        fun views(v: View): Sequence<View> = sequence {
            if (v.visibility != View.VISIBLE) return@sequence
            yield(v)
            if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i)))
        }
        val labels = listOf(R.string.st_tab_screen, R.string.st_tab_look, R.string.st_tab_general,
            R.string.st_tab_system, R.string.st_tab_windows)
        val problems = mutableListOf<String>()
        for (language in AppLanguage.CODES) {
            RuntimeEnvironment.setQualifiers("$language-w1920dp-h720dp-land-mdpi")
            prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("wide_bar", true).commit()
            val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
            val a = controller.get()
            idle()
            val root = a.window.decorView
            for (id in labels) {
                val tab = views(root).filterIsInstance<TextView>().first { it.text == a.getString(id) && it.isClickable }
                tab.performClick()
                idle()
                val banner = (tab.parent as View).parent as View
                val page = views(root).filterIsInstance<ScrollView>().first()
                for (switch in views(page).filterIsInstance<SwitchView>()) {
                    val density = switch.resources.displayMetrics.density
                    if (switch.width != (Rows.SWITCH_WIDTH_DP * density).toInt() ||
                        switch.height != (Rows.CONTROL_DP * density).toInt()) {
                        problems += "$language, ${a.getString(id)}: a switch has a different size"
                    }
                }
                for (field in (views(banner) + views(page)).filterIsInstance<TextView>()) {
                    if (field.text.isBlank()) continue
                    val layout = field.layout
                    val label = "$language, ${a.getString(id)}: « ${field.text.toString().take(45)} »"
                    if (field.textSize < 26 * a.resources.displayMetrics.scaledDensity - .1f) problems += "$label below 26 sp"
                    if (field.width == 0 || field.height == 0 || layout == null) {
                        problems += "$label has no room"
                    } else if (layout.height > field.height - field.compoundPaddingTop - field.compoundPaddingBottom + 1) {
                        problems += "$label cut vertically"
                    } else if (field.ellipsize == null && (0 until layout.lineCount).any {
                            layout.getLineMax(it) > field.width - field.compoundPaddingStart - field.compoundPaddingEnd + 1
                        }) {
                        problems += "$label cut horizontally"
                    }
                }
                val body = page.getChildAt(0)
                page.scrollTo(0, body.bottom)
                assertTrue("end of tab $language/${a.getString(id)} is reachable", page.scrollY + page.height >= body.bottom)
                if (id == R.string.st_tab_system) {
                    val title = a.getString(R.string.st_home)
                    val info = views(page).filterIsInstance<TextView>().first {
                        it.contentDescription == a.getString(R.string.st_info_about, title)
                    }
                    val density = a.resources.displayMetrics.density
                    assertEquals(28.6f * density, info.textSize, .1f)
                    val ring = (info.background as LayerDrawable).apply {
                        setBounds(0, 0, info.width, info.height)
                    }.getDrawable(0).bounds
                    assertTrue("info ring is visible", ring.width() > 0)
                    assertEquals("info ring is circular", ring.width(), ring.height())
                    val label = (info.parent as ViewGroup).getChildAt(0) as TextView
                    assertEquals("info stays on the label's baseline", label.top + label.baseline, info.top + info.baseline)
                    assertEquals("info follows the label's color", label.currentTextColor, info.currentTextColor)
                    info.performClick()
                    val dialog = ShadowDialog.getLatestDialog()
                    val detail = views(dialog.window!!.decorView).filterIsInstance<TextView>().first {
                        it.text.startsWith(a.getString(R.string.st_home_desc))
                    }
                    assertEquals(24f * density, detail.textSize, .1f)
                    dialog.dismiss()
                }
            }
            controller.pause().stop().destroy()
        }
        assertTrue(problems.distinct().joinToString("\n"), problems.isEmpty())
    }

    /** A tab saved before the five tabs opens the same settings (Vehicle and 4G data: General, now the third tab). */
    @Test fun savedTabsFollow() {
        for ((old, new) in listOf(0 to 0, 1 to 1, 2 to 2, 3 to 2, 4 to 3)) {
            prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("settings_tabs_v2", true).putBoolean("settings_tabs_v3", true)
                .putInt("settings_tab", old).commit()
            Robolectric.buildActivity(SettingsActivity::class.java).setup().get(); idle()
            assertEquals("old tab $old", new, prefs.raw.getInt("settings_tab", -1))
        }
    }

    /** The Media and sound tab gone (28/11): a saved Media opens Screen, the later tabs stay the same tabs. */
    @Test fun savedTabsFollowWithoutMedia() {
        for ((old, new) in listOf(0 to 0, 1 to 1, 2 to 0, 3 to 2, 4 to 3, 5 to 4)) {
            prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("settings_tabs_v2", true).putBoolean("settings_tabs_v3", true)
                .putBoolean("settings_tabs_v4", true).putInt("settings_tab", old).commit()
            Robolectric.buildActivity(SettingsActivity::class.java).setup().get(); idle()
            assertEquals("old tab $old", new, prefs.raw.getInt("settings_tab", -1))
        }
    }

    /** Each tab in dark and light, as the driver sees it (the page scrolls when a column is taller than the screen). */
    @org.junit.experimental.categories.Category(Screenshot::class)
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun shots() {
        for ((theme, look) in listOf(1 to "dark", 2 to "light")) for (t in 0..4) {
            prefs.raw.edit().clear().putBoolean("vertical_dock", true).putInt("theme_mode", theme).putBoolean("settings_tabs_v2", true)
                .putBoolean("settings_tabs_v3", true).putBoolean("settings_tabs_v4", true).putBoolean("settings_tabs_v5", true).putInt("settings_tab", t).commit()
            val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get().also { idle() }
            val root = a.window.decorView
            val bmp = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888).also { root.draw(android.graphics.Canvas(it)) }
            java.io.File(java.io.File("build/screenshots/tabs").apply { mkdirs() }, "tab${t}_$look.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
