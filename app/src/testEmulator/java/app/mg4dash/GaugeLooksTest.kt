package app.mg4dash

import androidx.core.graphics.ColorUtils
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.ui.DriftGaugeThemes
import app.mg4dash.ui.DriftGaugeThemes.ResolvedTheme
import app.mg4dash.ui.Gauge
import app.mg4dash.ui.GaugeLook
import app.mg4dash.ui.GaugePart
import app.mg4dash.ui.ColourTheme
import app.mg4dash.ui.GaugeSet
import app.mg4dash.ui.Strip
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The gauges and their look: kept, always readable, the drive mode changing one colour only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GaugeLooksTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())
    private val set get() = GaugeSet(prefs)
    private val modes = listOf(DriftGaugeThemes.MODE_ECO, DriftGaugeThemes.MODE_NORMAL, DriftGaugeThemes.MODE_SPORT, DriftGaugeThemes.MODE_SNOW, DriftGaugeThemes.MODE_CUSTOM)

    @Before fun fresh() { prefs.raw.edit().clear().commit() }

    @Test fun nothingUntilChosen() {
        assertFalse(set.on); assertFalse(set.onTyres); assertEquals(listOf(Gauge.ARC), set.gauges); assertEquals(Gauge.ARC, set.now); assertEquals(GaugeLook(), set.look)
        assertTrue("looking saves nothing", prefs.raw.all.isEmpty())
    }

    /** The gauges chosen, the one shown and their look stay, off and on again too. */
    @Test fun whatIsChosenStays() {
        set.gauges = listOf(Gauge.WAVES, Gauge.BATTERY, Gauge.DRIFT); set.look = GaugeLook().with(ColourTheme.VIOLET)
        assertFalse("chosen, still off", set.on)
        assertEquals("in their own order", listOf(Gauge.WAVES, Gauge.DRIFT, Gauge.BATTERY), set.gauges); assertEquals(Gauge.WAVES, set.now)
        set.now = Gauge.BATTERY; for (on in listOf(true, false, true)) { set.on = on; assertEquals(Gauge.BATTERY, set.now); assertEquals(ColourTheme.VIOLET, set.look.theme); assertEquals(3, set.gauges.size) }
        set.gauges -= Gauge.BATTERY; assertEquals("no longer ticked: the first of the others", Gauge.WAVES, set.now)
        set.gauges = emptyList(); assertEquals("never none", listOf(Gauge.WAVES, Gauge.DRIFT), set.gauges)
        // Turned on or chosen, a gauge is seen, whatever the tab was left on
        for (seen in listOf<() -> Unit>({ set.on = true }, { set.now = Gauge.WAVES })) { set.onTyres = true; seen(); assertFalse(set.onTyres) }
        // All of it comes back at once
        val was = set.all; set.on = false; set.gauges = listOf(Gauge.ORB); set.now = Gauge.ORB; set.look = GaugeLook()
        set.all = was; assertEquals(was, set.all)
    }

    /** Saved by another version: a gauge that is not known is left aside, and the first one is there when none is left. */
    @Test fun aGaugeNotKnown() {
        assertNull(Gauge.of("later"))
        fun saved(all: String) = prefs.raw.edit().clear().putString("gauge_set", all).putString("gauge_other_now", "later").putString("gauge_look", "set=6;later.set=4").commit()
        saved("later"); assertEquals(listOf(Gauge.ARC), set.gauges); assertEquals(Gauge.ARC, set.now); assertEquals(ColourTheme.AMBER, set.look.themeOf(Gauge.ARC))
        saved("later,waves,battery"); assertEquals(listOf(Gauge.WAVES, Gauge.BATTERY), set.gauges); assertEquals(Gauge.WAVES, set.now)
    }

    private fun lit(t: ResolvedTheme) = t.copy(accent = 0, cruise = 0, boost = 0, needleGlow = 0)

    /** The drive mode gives the lit power its colour and changes nothing else, the waves' left as it is; each of the five can be told apart in every theme. */
    @Test fun theDriveModeChangesOneColour() {
        for (g in Gauge.entries - Gauge.WAVES) for (c in ColourTheme.entries) {
            val look = GaugeLook().with(c); val normal = look.theme(g, DriftGaugeThemes.MODE_NORMAL)
            assertEquals("not known yet: Normal", normal, look.theme(g, null))
            for (m in modes) assertEquals("$g $c $m", lit(normal), lit(look.theme(g, m)))
            fun shown(l: GaugeLook, m: Int) = l.theme(g, m).cruise
            for (i in modes.indices) for (j in 0 until i) assertTrue("$g $c: ${modes[i]} and ${modes[j]} told apart", listOf(16, 8, 0).sumOf { b -> kotlin.math.abs((shown(look, modes[i]) shr b and 255) - (shown(look, modes[j]) shr b and 255)) } > 70)
            for (m in modes) { val own = look.with(GaugePart.ofMode(m), 0xFFB8FF00.toInt()); for (o in modes) assertEquals("$g $c $m $o", if (o == m) 0xFFB8FF00.toInt() else shown(look, o), shown(own, o)) }
        }
    }

    @Test fun everyPartIsSeenAndKept() {
        for (g in listOf(Gauge.ARC, Gauge.DRIFT)) for (part in GaugePart.entries - GaugePart.STRIP - GaugePart.PEAK) {
            val mode = if (part in GaugePart.MODES) modes.first { GaugePart.ofMode(it) == part } else 3
            val before = GaugeLook().theme(g, mode)
            val value = when (part) {
                GaugePart.THEME -> ColourTheme.AMBER.id
                else -> 0xFF9B5CFF.toInt()
            }
            val look = GaugeLook().with(part, value)
            assertNotEquals("$g $part changes nothing", before, look.theme(g, mode))
            set.look = look; assertEquals("$part: kept when it can be chosen", if (part == GaugePart.THEME) look else GaugeLook(), set.look)
            assertEquals("as drawn again", before, look.with(part, null).theme(g, mode))
        }
        // Another theme for all leaves a gauge its own
        val own = GaugeLook().with(Gauge.DRIFT, ColourTheme.VIOLET).with(ColourTheme.AMBER)
        assertEquals(ColourTheme.AMBER, own.theme); assertEquals(ColourTheme.VIOLET, own.themeOf(Gauge.DRIFT)); assertEquals(ColourTheme.AMBER, own.themeOf(Gauge.BATTERY))
    }

    /** The theme of one gauge: on it alone, over the theme of all, and back to it. */
    @Test fun oneGaugeAlone() {
        for (g in Gauge.entries) for (c in ColourTheme.entries) {
            val all = GaugeLook().with(c)
            for (t in ColourTheme.entries) {
                val its = all.with(g, t); assertEquals(its, GaugeLook.decode(its.encode())); assertEquals(all, its.with(g, null)); assertEquals(t, its.themeOf(g))
                for (o in Gauge.entries) assertEquals("$g $c $t: $o", (if (o == g) GaugeLook().with(t) else all).theme(o, 4), its.theme(o, 4))
            }
        }
    }

    /** By what they are about, a group after the other: in the settings and when swiped, whatever order they were saved in. */
    @Test fun sortedByType() {
        assertEquals(listOf(Gauge.ARC, Gauge.WAVES, Gauge.LIVE, Gauge.ORB, Gauge.DRIFT, Gauge.CONSUMPTION, Gauge.HISTORY, Gauge.BATTERY), Gauge.entries.toList())
        assertEquals(Gauge.entries.toList(), Gauge.entries.sortedBy { it.group })
        prefs.raw.edit().putString("gauge_set", "drift,battery,live").putString("gauge_other_now", "battery").putBoolean("gauge_other_on", true).commit()
        assertEquals("the ticks stay", listOf(Gauge.LIVE, Gauge.DRIFT, Gauge.BATTERY), set.gauges); assertEquals("and what is shown", Gauge.BATTERY, set.now)
    }

    /** The small graph of one gauge: on it alone, beside its theme and not lost with it; one it cannot have is left aside. */
    @Test fun aSmallGraphOfItsOwn() {
        assertEquals(listOf(Gauge.LIVE, Gauge.ORB), Gauge.entries.filter { GaugeLook().stripOf(it) != Strip.OFF })
        for (g in Gauge.entries) for (s in g.strips) {
            val look = GaugeLook().with(ColourTheme.AMBER).with(g, ColourTheme.VIOLET).with(g, s)
            assertEquals(look, GaugeLook.decode(look.encode())); assertEquals(s, look.stripOf(g)); assertEquals(s, look.theme(g, 3).strip); assertEquals(ColourTheme.VIOLET, look.themeOf(g))
            assertEquals("the theme goes, it stays", s, look.with(g, null).stripOf(g)); for (o in Gauge.entries - g) assertEquals(o.strip, look.stripOf(o))
            assertEquals("as it came: nothing kept", GaugeLook(), GaugeLook().with(g, s).with(g, g.strip))
        }
        for (g in Gauge.entries) {
            val look = GaugeLook().withPeak(g, true); assertEquals(listOf(g), Gauge.entries.filter { look.theme(it, 3).peak }); assertEquals(look, GaugeLook.decode(look.encode())); assertEquals(g.strip, look.stripOf(g)); assertEquals(GaugeLook(), look.withPeak(g, false))
        }
        assertEquals(GaugeLook(), GaugeLook.decode("peak=1;arc.peak=2")); assertEquals("arc.strip=3", GaugeLook().with(Gauge.ARC, Strip.BATTERY).encode())
        assertEquals(GaugeLook(), GaugeLook.decode("strip=1;history.strip=2;arc.strip=9;later.strip=1")); assertEquals(Strip.entries.size, Strip.entries.map { it.id }.toSet().size)
    }

    private fun readable(t: ResolvedTheme, at: String) {
        fun read(c: Int, on: Int) = ColorUtils.calculateContrast(c or (0xFF shl 24), on or (0xFF shl 24))
        for (c in listOf(t.textHero, t.textSub)) assertTrue(at, read(c, t.wellTop) >= 4.5)
        for (c in listOf(t.accent, t.cruise, t.boost, t.redline, t.regen, t.hv, t.needleCore)) assertTrue(at, read(c, t.wellTop) >= 3.0)
    }

    /** Whatever Random gives, and whatever is picked by hand: black on black is lightened, white on white darkened. */
    @Test fun alwaysReadable() {
        for (g in Gauge.entries) for (c in ColourTheme.entries) for (m in modes) readable(GaugeLook().with(c).theme(g, m), "$g $c $m")
        val picks = listOf(0xFFF2F7FF, 0xFFF3EAD3, 0xFFFFE600, 0xFFFF2A44, 0xFF9B5CFF, 0xFF8EEAFF, 0xFF00E676, 0xFFB8FF00, 0xFF000000, 0xFF0000FF, 0xFFFFFFFF, 0xFF7F7F7F).map { it.toInt() }
        for (g in listOf(Gauge.ARC, Gauge.DRIFT, Gauge.WAVES)) for (back in picks) for (ink in picks) for (m in modes) {
            val inks = GaugePart.COLOURS.associateWith { ink }
            readable(GaugeLook(inks + (GaugePart.BACKGROUND to back)).theme(g, m), "$g back ${Integer.toHexString(back)} ink ${Integer.toHexString(ink)}")
        }
    }

    private fun apart(a: Tone, b: Tone) = kotlin.math.abs((a.h - b.h + 540) % 360 - 180)

    /** A theme is itself whatever the drive mode, on the battery too, and the regeneration's colour is never taken for it. */
    @Test fun aThemeStaysItself() {
        val signs = (ColourTheme.entries - ColourTheme.ORIGINAL).associateWith { Tone.of(it.parts.getValue(GaugePart.NORMAL)) }
        for ((t, sign) in signs) {
            assertTrue("$t: a real colour", sign.c > 0.15)
            for (o in signs.keys - t) assertTrue("$t and $o", apart(sign, signs.getValue(o)) > 45)
            for (m in modes) { val its = Tone.of(t.parts.getValue(GaugePart.ofMode(m))); if (its.c > 0.08) assertTrue("$t $m: ${apart(its, sign)}", apart(its, sign) < 50) }
            assertTrue("$t: regeneration", apart(Tone.of(t.parts.getValue(GaugePart.REGEN)), sign) > 60)
            for (m in modes) assertEquals("$t $m", t.parts.getValue(GaugePart.NORMAL), GaugeLook().with(t).theme(Gauge.BATTERY, m).charge)
        }
        for (m in modes) GaugeLook().theme(Gauge.BATTERY, m).let { assertEquals("Original: green", it.regen, it.charge) }
    }

    /** By day a colour is a darker one, neither brown nor grey, and what is written is nearly black. */
    @Test fun stillAColourByDay() {
        for (page in listOf(0xFFFFFFFF, 0xFFF8FAFC, 0xFFE4E7EC)) for (c in ColourTheme.entries) for (g in Gauge.entries) {
            val night = GaugeLook().with(c).theme(g, 3); val day = DriftGaugeThemes.onPage(night, page.toInt()); val at = "$c $g ${page.toString(16)}"
            for ((was, now) in listOf(night.cruise to day.cruise, night.redline to day.redline, night.regen to day.regen, night.charge to day.charge)) {
                val a = Tone.of(was); val b = Tone.of(now)
                assertTrue("$at: ${Integer.toHexString(was)} ${Integer.toHexString(now)} ${b.c}", b.c > 0.095 && apart(a, b) < 32 && b.l > 0.5)
            }
            // The captions of Arcade keep a trace of pink
            assertTrue("$at: ink", Tone.of(day.textHero).c < 0.05 && Tone.of(day.textHero).l < 0.42); assertTrue("$at: captions", Tone.of(day.textSub).c < 0.08)
        }
    }

    /** Lighter or darker, it comes back as it was; white, black and the strongest ones too. */
    @Test fun tones() {
        for (c in listOf(0xFFFFFFFF, 0xFF000000, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFF00, 0xFF339DFF, 0xFFFFB020, 0xFF7F7F7F).map { it.toInt() }) {
            val back = Tone.of(c).colour
            for (s in listOf(16, 8, 0)) assertTrue("${Integer.toHexString(c)} ${Integer.toHexString(back)}", kotlin.math.abs((c shr s and 255) - (back shr s and 255)) <= 1)
            assertEquals(0xFFFFFFFF.toInt(), Tone.of(c).at(1.0).colour); assertEquals(0xFF000000.toInt(), Tone.of(c).at(0.0).colour)
        }
        val blue = 0xFF339DFF.toInt(); val red = 0xFFFF3B5C.toInt(); assertEquals(blue, DriftGaugeThemes.vivid(blue, red, 0f)); assertEquals(red, DriftGaugeThemes.vivid(blue, red, 1f))
        for (k in 1..9) assertTrue("never through grey", Tone.of(DriftGaugeThemes.vivid(blue, red, k / 10f)).c > 0.12)
    }

    /** A gauge has no background of its own: on each of the app's, dark or light, what is written is read and what is not lit is seen. */
    @Test fun readableOnEveryBackground() {
        val ctx = RuntimeEnvironment.getApplication()
        fun read(c: Int, on: Int) = ColorUtils.calculateContrast(c or (0xFF shl 24), on)
        var at = 0
        val pages = (Themes.BACKGROUNDS + Themes.BACKGROUNDS_LIGHT).map { style ->
            // The card's colour, over the page's
            val a = ctx.resources.newTheme().apply { applyStyle(style, true) }.obtainStyledAttributes(intArrayOf(R.attr.mgPanel, R.attr.mgBgBottom).sortedArray().also { at = it.indexOf(R.attr.mgPanel) })
            try { androidx.core.graphics.ColorUtils.compositeColors(a.getColor(at, 0), a.getColor(1 - at, 0) or (0xFF shl 24)) } finally { a.recycle() }
        }
        assertEquals(48, pages.size); assertTrue("each its own", pages.toSet().size > 40)
        for (page in pages) for (g in Gauge.entries) for (c in ColourTheme.entries) for (m in modes) {
            val t = DriftGaugeThemes.onPage(GaugeLook().with(c).theme(g, m), page); val at = "$g $c $m on ${Integer.toHexString(page)}"
            for (w in listOf(t.textHero, t.textSub)) assertTrue("$at: written", read(w, page) >= 4.5)
            for (w in listOf(t.cruise, t.redline, t.regen, t.needleCore)) assertTrue("$at: lit", read(w, page) >= 3.0)
            assertTrue("$at: not lit ${read(t.trackOff, page)}", read(t.trackOff, page) >= 1.25)
        }
    }

    @Test fun savedTextAndProfiles() {
        val look = GaugeLook().with(ColourTheme.AMBER).with(Gauge.BATTERY, ColourTheme.VIOLET).with(Gauge.HISTORY, ColourTheme.ORIGINAL)
        assertEquals(look, GaugeLook.decode(look.encode()))
        assertEquals("what another version adds is left aside", GaugeLook().with(Gauge.ORB, ColourTheme.EMERALD), GaugeLook.decode("red=4;new=3;needle=5;m3=8;fx=1;ndl=x;orb.regen=2;orb.needle=1;orb.set=3;round.set=4;arc.set=99;later.red=1;.red=2;;"))
        assertEquals(GaugeLook(), GaugeLook.decode(null)); assertEquals("and a set not known", ColourTheme.ORIGINAL, GaugeLook.decode("set=99").theme)
        prefs.raw.edit().putString("gauge_set", "arc,later,orb").commit(); assertEquals(listOf(Gauge.ARC, Gauge.ORB), set.gauges)
        set.all = GaugeSet.Saved(true, listOf(Gauge.ARC, Gauge.ORB), Gauge.ORB, look)
        val keys = prefs.raw.all.keys
        for (key in keys) assertTrue("$key: they follow the driver", Profiles.classified(key) && Profiles.isPersonal(key))
        assertEquals(setOf("gauge_set", "gauge_look", "gauge_other_on", "gauge_other_now", "gauge_on_tyres"), keys)
        for (ids in listOf(Gauge.entries.map { it.id }, ColourTheme.entries.map { it.id }, GaugePart.entries.map { it.key })) assertEquals("ids saved", ids.size, ids.toSet().size)
        assertFalse("each dial has a name of its own", Gauge.entries.groupBy { it.nameRes }.any { it.value.size > 1 })
    }
}
