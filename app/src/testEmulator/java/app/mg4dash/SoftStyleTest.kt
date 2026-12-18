package app.mg4dash

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.ui.Soft
import app.mg4dash.ui.Themes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.random.Random

/** The Soft style (18/12): when it applies, its colours' contrasts, its words, and Classic left as it was. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class SoftStyleTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)

    @Before fun clean() {
        listOf("mg4launcher", Profiles.FILE).forEach { ctx.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
    }

    // ── When ──

    @Test fun withoutAChoiceItFollowsTheHome() {
        assertFalse("Standard", prefs.softStyle)
        prefs.homeStyle = Prefs.STYLE_BIG; assertFalse("Grand affichage", prefs.softStyle)
        val before = Themes.signature(ctx)
        prefs.homeStyle = 1; assertTrue("Simple", prefs.softStyle)
        assertNotEquals("the screens are drawn again", before, Themes.signature(ctx))
        prefs.homeStyle = 0; assertFalse("back to Standard", prefs.softStyle)
        assertFalse("nothing written", prefs.raw.contains("theme_style"))
    }

    @Test fun aChoiceStaysWhateverTheHome() {
        for ((choice, soft) in listOf(1 to false, 2 to true)) {
            prefs.themeStyle = choice
            for (home in listOf(0, 1, Prefs.STYLE_BIG)) { prefs.homeStyle = home; assertEquals("style $choice, home $home", soft, prefs.softStyle) }
        }
    }

    @Test fun eachProfileHasItsOwn() {
        prefs.themeStyle = 2
        val a = Profiles.current(ctx)
        val (b, _) = Profiles.create(ctx, "Second", fromCurrent = false)
        Profiles.switchTo(ctx, b!!.id, "test")
        assertEquals(0, prefs.themeStyle)
        Profiles.switchTo(ctx, a.id, "test")
        assertEquals(2, prefs.themeStyle)
    }

    // ── Colours ──

    private class Tones(val lit: Int, val onLit: Int, val idle: Int, val panel: Int, val texts: List<Int>, val heat: Int, val onHeat: Int, val action: Int, val outline: Int, val barIcon: Int, val barLit: Int)
    private fun tones(light: Boolean, bg: Int, accent: Int): Tones {
        prefs.raw.edit().putInt("theme_mode", if (light) 2 else 1).putInt("theme_bg", bg).putInt("theme_accent", accent).putInt("theme_style", 2).commit()
        val c = Themes.themed(ctx)
        fun col(attr: Int) = TypedValue().also { assertTrue(c.theme.resolveAttribute(attr, it, true)) }.data
        return Tones(col(R.attr.mgLit), col(R.attr.mgOnLit), col(R.attr.mgButtonIdle), col(R.attr.mgPanel), listOf(R.attr.mgTextValue, R.attr.mgTextSub).map(::col),
            col(R.attr.mgHeatLit), col(R.attr.mgOnHeat), col(R.attr.mgAction), col(R.attr.mgOutline), col(R.attr.mgBarIcon), col(R.attr.mgBarLit))
    }

    /** Every button colour on every background: lit against off 3:1, the words on lit 4.5:1. */
    @Test fun presetsAreReadable() {
        val worst = mutableListOf<String>()
        for (light in listOf(false, true)) for (bg in Themes.BACKGROUNDS.indices) for (accent in Themes.ACCENTS.indices) {
            if (bg != 1 && accent != Themes.DEFAULT_ACCENT && bg != accent) continue
            val t = tones(light, bg, accent); val at = "light $light, background $bg, colour $accent"
            if (SoftTones.contrast(t.lit, t.idle) < 3) worst += "$at: lit / off ${SoftTones.contrast(t.lit, t.idle)}"
            if (SoftTones.contrast(t.lit, t.onLit) < 4.5) worst += "$at: words on lit ${SoftTones.contrast(t.lit, t.onLit)}"
            t.texts.forEach { if (SoftTones.contrast(it, t.panel) < 4.5) worst += "$at: text on the panel ${SoftTones.contrast(it, t.panel)}" }
            // The owner's own colours for heating: 4.43 and 4.49
            if (SoftTones.contrast(t.heat, t.onHeat) < 4.4) worst += "$at: heating ${SoftTones.contrast(t.heat, t.onHeat)}"
            val cell = androidx.core.graphics.ColorUtils.compositeColors(t.barLit, t.panel or (0xFF shl 24))
            if (SoftTones.contrast(t.barIcon, cell) < 3) worst += "$at: the bar's icon ${SoftTones.contrast(t.barIcon, cell)}"
            assertEquals("no outline", 0, Color.alpha(t.outline))
        }
        assertTrue(worst.joinToString("\n"), worst.isEmpty())
    }

    /** The ready-made tones are the ones the rule gives, and the rule holds for any colour. */
    @Test fun anyButtonColourIsReadable() {
        for (light in listOf(false, true)) {
            for (accent in Themes.ACCENTS.indices) tones(light, 1, accent).let { assertEquals("light $light, colour $accent", SoftTones.lit(it.action, light), it.lit) }
            val t = tones(light, 1, 0); val random = Random(1218)
            repeat(3000) {
                val c = random.nextInt() or (0xFF shl 24); val lit = SoftTones.lit(c, light); val name = String.format("#%06X light %s", c and 0xFFFFFF, light)
                assertTrue("$name: lit / off", SoftTones.contrast(lit, t.idle) >= 3)
                assertTrue("$name: words on lit", SoftTones.contrast(lit, t.onLit) >= 4.5)
            }
        }
    }

    /** The default colours asked for, to a few units. */
    @Test fun theOwnersColours() {
        fun near(name: String, asked: Int, got: Int) = assertTrue("$name ${Integer.toHexString(got)}",
            listOf(Color.red(asked) - Color.red(got), Color.green(asked) - Color.green(got), Color.blue(asked) - Color.blue(got)).all { it in -6..6 })
        tones(false, 1, 23).let { near("panel", 0x15181C, it.panel); near("off", 0x262B32, it.idle); near("lit", 0x347A9E, it.lit) }
        tones(true, 1, 23).let { near("panel", 0xF9FAFB, it.panel); near("off", 0xE8EBEF, it.idle); near("lit", 0x2B7EA6, it.lit) }
    }

    /** Classic: what the shared resources gave before the style existed. */
    @Test fun classicKeepsItsLook() {
        for (mode in 1..2) {
            prefs.raw.edit().putInt("theme_mode", mode).commit()
            val c = Themes.themed(ctx)
            assertFalse(Soft.on(c))
            fun col(attr: Int) = TypedValue().also { c.theme.resolveAttribute(attr, it, true) }.data
            for ((new, old) in listOf(R.attr.mgOutline to R.attr.mgPanelBorder, R.attr.mgLit to R.attr.mgSelectTint, R.attr.mgOnLit to R.attr.mgSelect, R.attr.mgLitLine to R.attr.mgSelect,
                R.attr.mgBarIcon to R.attr.mgAction, R.attr.mgBarLit to R.attr.mgActionTint, R.attr.mgPlay to R.attr.mgAction, R.attr.mgIcon to R.attr.mgTextValue, R.attr.mgOff to R.attr.mgTextSub,
                R.attr.mgRootStart to R.attr.mgBgBottom)) assertEquals(c.resources.getResourceEntryName(new), col(old), col(new))
            for ((attr, color) in listOf(R.attr.mgCold to R.color.accent_cold, R.attr.mgHeat to R.color.accent_heat, R.attr.mgEnergy to R.color.accent_energy))
                assertEquals(c.resources.getResourceEntryName(attr), c.getColor(color), col(attr))
            assertEquals(5, Soft.lit(c, 5)); assertEquals(7, Soft.onLit(c, 7))
        }
    }

    /** In light, a button straight on the page takes the panels' white; Classic and dark keep their background. */
    @Test fun buttonsOnThePageStandOut() {
        for ((style, light, changed) in listOf(Triple(2, true, true), Triple(2, false, false), Triple(1, true, false))) {
            prefs.raw.edit().putInt("theme_mode", if (light) 2 else 1).putInt("theme_style", style).commit()
            val c = Themes.themed(ctx); val v = android.widget.TextView(c).apply { setBackgroundResource(R.drawable.bg_chip) }; val before = v.background
            Soft.onPage(v)
            assertEquals("style $style, light $light", changed, v.background !== before)
            assertEquals(Themes.color(c, if (changed) R.color.panel else R.color.button_idle), Soft.idleOnPage(c))
        }
    }

    /** What is on is seen: the Simple home's and the Climate page's power button, its icon against its background. */
    @Test fun thePowerIconShowsOnItsLitBackground() {
        for (mode in 1..2) {
            prefs.raw.edit().clear().putInt("theme_mode", mode).putInt("home_style", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
            for (cls in listOf(MainActivity::class.java, app.mg4dash.pages.ClimateActivity::class.java)) {
                val a = org.robolectric.Robolectric.buildActivity(cls).setup().get()
                // On, whatever the tests before in this process left
                (app.mg4dash.car.CarBridge::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(app.mg4dash.car.CarBridge) as app.mg4dash.car.StateCell)
                    .flow.let { it.value = it.value.copy(connected = true, hvacOn = true) }
                repeat(3) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(250, java.util.concurrent.TimeUnit.MILLISECONDS) }
                val icon = org.robolectric.Shadows.shadowOf(a.getDrawable(R.drawable.ic_power)).createdFromResId
                fun all(v: android.view.View): List<android.view.View> = listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
                val power = all(a.window.decorView).filterIsInstance<android.widget.ImageView>().filter { it.drawable != null && org.robolectric.Shadows.shadowOf(it.drawable).createdFromResId == icon }
                assertEquals("${cls.simpleName}", 1, power.size)
                val lit = Themes.color(a, R.color.on_lit)
                if (cls == MainActivity::class.java) {
                    // The Simple home's button holds its icon, tinted by the button's state
                    assertTrue("on in the simulator", (power[0].parent as android.view.View).isSelected)
                    assertEquals("look $mode", lit, power[0].imageTintList!!.getColorForState(intArrayOf(android.R.attr.state_enabled, android.R.attr.state_selected), 0))
                } else {
                    assertTrue("on in the simulator", power[0].isSelected)
                    assertEquals("look $mode", android.graphics.PorterDuffColorFilter(lit, android.graphics.PorterDuff.Mode.SRC_ATOP), power[0].colorFilter)
                }
            }
        }
    }

    // ── Words ──

    @Test fun capitalsBecomeASentence() {
        fun check(locale: String, vararg pairs: Pair<String, String>) = pairs.forEach { (from, to) -> assertEquals(to, Soft.sentence(from, Locale.forLanguageTag(locale))) }
        check("en", "CHARGE LIMIT" to "Charge limit", "AUTO" to "AUTO", "A/C" to "A/C", "ECO" to "ECO", "MORE" to "More", "BLUETOOTH" to "Bluetooth", "ANDROID AUTO" to "Android Auto",
            "START V2L" to "Start V2L", "Already small" to "Already small", "23 °C" to "23 °C", "AC CURRENT" to "AC current")
        check("fr", "ÉNERGIE DEPUIS LE DÉPART" to "Énergie depuis le départ", "THÈME" to "Thème")
        check("de", "LIMIT FÜR DEN LADESTROM" to "Limit für den Ladestrom")
        check("tr", "ISITMA İPTAL" to "Isıtma iptal")
    }

    /** No text of the app is lengthened or shortened by it (the layout counts on the same length), in any language. */
    @Test fun everyTextKeepsItsLength() {
        val ids = R.string::class.java.fields.map { it.getInt(null) }
        for (language in app.mg4dash.system.AppLanguage.CODES) {
            RuntimeEnvironment.setQualifiers("$language-w1920dp-h720dp-land-mdpi")
            val r = ctx.resources; val locale = r.configuration.locales[0]
            for (id in ids) { val s = r.getString(id); assertEquals("$language ${r.getResourceEntryName(id)}", s.length, Soft.sentence(s, locale).length) }
        }
    }

    /** Greek capitals carry no accent: a title put in small letters gets them back (#237). */
    @Test fun greekTitlesKeepTheirAccents() {
        val el = Locale("el")
        assertEquals("Όριο φόρτισης", Soft.sentence("ΟΡΙΟ ΦΟΡΤΙΣΗΣ", el)); assertEquals("V2L · Εξωτερική πρίζα", Soft.sentence("V2L · ΕΞΩΤΕΡΙΚΗ ΠΡΙΖΑ", el))
        RuntimeEnvironment.setQualifiers("el-w1920dp-h720dp-land-mdpi")
        val r = RuntimeEnvironment.getApplication().resources
        val bad = mutableSetOf<String>()
        for (f in R.string::class.java.fields) {
            val from = r.getString(f.getInt(null)); val to = Soft.sentence(from, el)
            if (to == from) continue
            for (w in Regex("[\\u0370-\\u03ff]+").findAll(to).map { it.value.lowercase(el) })
                if (Regex("ου|ει|οι|αι|υι|αυ|ευ|[αεηιουω]").findAll(w).count() > 1 && w.none { it in "άέήίόύώΐΰ" }) bad += w
        }
        assertEquals(emptySet<String>(), bad)
    }
}
