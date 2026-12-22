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
 * The four tabs (18/12): every setting of the old layout is in one of them, exactly once (none lost, none twice),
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
        R.string.st_sound_boot_trigger, R.string.st_lang_formats, R.string.st_own_keyboard, R.string.bg_home_dark, R.string.bg_home_light, R.string.bg_splash,
        R.string.du_tab, R.string.st_tab_windows, R.string.wh_title, R.string.du_radars, R.string.st_check_updates, R.string.st_replace, R.string.st_valet, R.string.st_update_auto, R.string.st_update_beta,
        R.string.un_button, R.string.bk_save, R.string.bk_restore, R.string.bk_history, R.string.bk_token, R.string.st_compat_run, R.string.st_log,
        R.string.st_adb_start, R.string.cabin_title,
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

    /** A choice said inside a row's line (22/12): « non » and not « nON », and the names keep their capital: « USB », « CarPlay ». */
    @Test fun aChoiceInsideALineIsWellWritten() {
        val fine = setOf("kWh", "iSMART")
        for (language in AppLanguage.CODES) {
            RuntimeEnvironment.setQualifiers("$language-w1920dp-h720dp-land-mdpi")
            for ((seats, source, model) in listOf(Triple(0, 3, "ecmwf_ifs025"), Triple(1, 4, "meteofrance_seamless"), Triple(2, 5, ""))) {
                prefs.raw.edit().clear().putBoolean("vertical_dock", true).putInt("heated_seats", seats).putInt("start_source", source).putString("weather_model", model).commit()
                val c = Robolectric.buildActivity(SettingsActivity::class.java, android.content.Intent().putExtra(SettingsActivity.EXTRA_TAB, SettingsActivity.TAB_CAR)).setup().also { idle() }
                val lines = texts(c.get().window.decorView)
                val words = lines.flatMap { it.split(' ', '\u00a0', '\u202f') }
                assertEquals("$language: a capital after a small letter", emptyList<String>(), words.filter { Regex("^\\p{Ll}\\p{Lu}").containsMatchIn(it) && it !in fine })
                val name = listOf("Bluetooth", "USB", "CarPlay / Android Auto")[source - 3]
                assertTrue("$language: $name in ${lines.joinToString(" | ")}", lines.any { name in it })
                if (model == "meteofrance_seamless") assertTrue("$language: Météo-France", lines.any { "Météo-France" in it })
                c.pause().stop().destroy()
            }
        }
        prefs.raw.edit().clear().commit()
    }

    /** Startup sound: its switch on the row, the file, the test and the volume in the window the row opens. */
    @Test fun startupSoundHasItsWindow() {
        prefs.raw.edit().clear().putBoolean("vertical_dock", true).commit()
        val ctx = RuntimeEnvironment.getApplication()
        app.mg4dash.sound.SoundTriggerSettings.setBootTriggerEnabled(ctx, false)
        val a = Robolectric.buildActivity(SettingsActivity::class.java, android.content.Intent().putExtra(SettingsActivity.EXTRA_TAB, SettingsActivity.TAB_LOOK)).setup().get().also { idle() }
        fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
        var row: View = all(a.window.decorView).first { (it as? TextView)?.text?.toString() == a.getString(R.string.st_sound_boot_trigger) }
        while (row.tag != Rows.TAG_ROW) row = row.parent as View
        (all(row).first { it is SwitchView }.parent as View).performClick(); idle()
        assertTrue("on", app.mg4dash.sound.SoundTriggerSettings.isBootTriggerEnabled(ctx))
        row.performClick(); idle()
        val shown = texts(ShadowDialog.getLatestDialog().window!!.decorView)
        for (id in listOf(R.string.st_sound_pick_file, R.string.st_sound_test, R.string.st_sound_volume)) assertTrue(a.getString(id), a.getString(id) in shown)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun allSettingsTabsAreReadableAtTwentySixSpInEveryLanguage() {
        fun views(v: View): Sequence<View> = sequence {
            if (v.visibility != View.VISIBLE) return@sequence
            yield(v)
            if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i)))
        }
        val labels = listOf(R.string.st_tab_home, R.string.st_tab_look, R.string.st_tab_car, R.string.st_tab_system)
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
                if (tab.height != (64 * a.resources.displayMetrics.density).toInt() || tab.width < 164 * a.resources.displayMetrics.density) problems += "$language: tab ${tab.text} is ${tab.width} x ${tab.height}"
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
                    // A row's summary, the notes and the counter: 24, everything else 26 or more
                    val least = if (field.currentTextColor == app.mg4dash.ui.Themes.color(a, R.color.text_sub)) 24 else 26
                    if (field.textSize < least * a.resources.displayMetrics.scaledDensity - .1f) problems += "$label below $least sp"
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
                    val title = a.getString(R.string.st_home_replace)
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
                    assertEquals("a window's text at the page's size", 26f * density, detail.textSize, .1f)
                    dialog.dismiss()
                }
            }
            controller.pause().stop().destroy()
        }
        assertTrue(problems.distinct().joinToString("\n"), problems.isEmpty())
    }

    /** A tab saved before the five tabs opens the same settings (Vehicle and 4G data: System, where General went). */
    @Test fun savedTabsFollow() {
        for ((old, new) in listOf(0 to 0, 1 to 1, 2 to 3, 3 to 3, 4 to 3)) {
            prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("settings_tabs_v2", true).putBoolean("settings_tabs_v3", true)
                .putInt("settings_tab", old).commit()
            Robolectric.buildActivity(SettingsActivity::class.java).setup().get(); idle()
            assertEquals("old tab $old", new, prefs.raw.getInt("settings_tab", -1))
        }
    }

    /** The Media and sound tab gone (28/11): a saved Media opens Screen, the later tabs stay the same tabs. */
    @Test fun savedTabsFollowWithoutMedia() {
        for ((old, new) in listOf(0 to 0, 1 to 1, 2 to 0, 3 to 3, 4 to 3, 5 to 2)) {
            prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("settings_tabs_v2", true).putBoolean("settings_tabs_v3", true)
                .putBoolean("settings_tabs_v4", true).putInt("settings_tab", old).commit()
            Robolectric.buildActivity(SettingsActivity::class.java).setup().get(); idle()
            assertEquals("old tab $old", new, prefs.raw.getInt("settings_tab", -1))
        }
    }

    /** Each tab, in simple and in Advanced, dark and light: as the driver sees it, then the whole page on a tall screen. */
    @org.junit.experimental.categories.Category(Screenshot::class)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun shots() {
        val names = listOf("home", "look", "car", "system")
        for ((style, styleName) in listOf(1 to "classic", 2 to "soft")) for (height in listOf(720, 1500)) for ((theme, look) in listOf(1 to "dark", 2 to "light")) for (advanced in listOf(false, true)) for (t in names.indices) {
            if (height == 1500 && theme == 2) continue
            RuntimeEnvironment.setQualifiers("en-w1920dp-h${height}dp-land-mdpi")
            prefs.raw.edit().clear().putBoolean("vertical_dock", true).putInt("theme_mode", theme).putInt("theme_style", style).putBoolean("settings_advanced", advanced).commit()
            val a = Robolectric.buildActivity(SettingsActivity::class.java, android.content.Intent().putExtra(SettingsActivity.EXTRA_TAB, t)).setup().get().also { idle() }
            val root = a.window.decorView
            val bmp = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888).also { root.draw(android.graphics.Canvas(it)) }
            val name = "${names[t]}_${if (advanced) "advanced" else "simple"}_${styleName}_$look${if (height == 720) "" else "_whole"}.png"
            java.io.File(java.io.File("build/screenshots/tabs").apply { mkdirs() }, name).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** The windows the Car and System rows open, at the page's text size. */
    @org.junit.experimental.categories.Category(Screenshot::class)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun windowShots() {
        for ((style, styleName) in listOf(1 to "classic", 2 to "soft")) for ((theme, look) in listOf(1 to "dark", 2 to "light")) windows(style, theme, "${styleName}_$look")
    }

    private fun windows(style: Int, theme: Int, suffix: String) {
        RuntimeEnvironment.setQualifiers("en-w1920dp-h720dp-land-mdpi")
        prefs.raw.edit().clear().putBoolean("vertical_dock", true).putInt("theme_mode", theme).putInt("theme_style", style).commit()
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get().also { idle() }
        fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
        val rows = listOf("climate" to a.getString(R.string.wc_kind_climate), "windows" to a.getString(R.string.st_tab_windows), "cabin_temp" to a.getString(R.string.cabin_title), "wheel" to a.getString(R.string.wh_title),
            "radar" to a.getString(R.string.du_radars), "energy" to a.getString(R.string.st_energy_charging), "battery" to a.getString(R.string.vh_battery),
            "media" to a.getString(R.string.st_media_radio), "weather" to a.getString(R.string.st_weather), "ha" to "Home Assistant",
            "formats" to a.getString(R.string.st_lang_formats), "data" to a.getString(R.string.du_tab), "sound" to a.getString(R.string.st_sound_boot_trigger))
        for ((name, label) in rows) {
            var row: View = all(a.window.decorView).first { (it as? TextView)?.text?.toString() == label }
            while (row.tag != Rows.TAG_ROW) row = row.parent as View
            row.performClick(); idle()
            val d = ShadowDialog.getLatestDialog(); val root = d.window!!.decorView
            val bmp = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888).also { root.draw(android.graphics.Canvas(it)) }
            java.io.File(java.io.File("build/screenshots/tabs").apply { mkdirs() }, "window_${name}_$suffix.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue("$name fits the screen: ${root.width} x ${root.height}", root.width <= 1920 && root.height <= 720)
            d.dismiss(); idle()
        }
    }
}
