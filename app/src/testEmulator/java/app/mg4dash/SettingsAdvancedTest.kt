package app.mg4dash

import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.radar.RadarRepo
import app.mg4dash.radar.RadarWarner
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.Rows
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.SwitchView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

/** Settings' Advanced switch, the rows of its Car tab that open the cards' windows, and the alerter's own switch. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class SettingsAdvancedTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)
    @After fun stop() { RadarRepo.stop() }

    private fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS) }
    private fun views(v: View): Sequence<View> = sequenceOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).asSequence().flatMap { views(g.getChildAt(it)) } } ?: emptySequence())
    private fun settings(intent: android.content.Intent = android.content.Intent()) =
        Robolectric.buildActivity(SettingsActivity::class.java, intent).setup().get().also { idle() }
    private fun text(root: View, s: String) = views(root).filterIsInstance<TextView>().first { it.text.toString() == s }
    private fun row(v: View): View { var r = v; while (r.tag != Rows.TAG_ROW) r = r.parent as View; return r }
    private fun rowOrNull(v: View): View? { var r: View? = v; while (r != null && r.tag != Rows.TAG_ROW) r = r.parent as? View; return r }
    private fun dialogTexts() = views(ShadowDialog.getLatestDialog().window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()

    @Test fun theCountersSayWhatEachTabHides() {
        prefs.raw.edit().clear().putBoolean("settings_advanced", false).commit()
        val a = settings()
        assertEquals("Home", 4, a.hiddenIn(SettingsActivity.TAB_HOME))
        assertEquals("Look", 3, a.hiddenIn(SettingsActivity.TAB_LOOK))
        assertEquals("Car", 0, a.hiddenIn(SettingsActivity.TAB_CAR))
        // The web engine, SAIC's debug log and the USB phone kick: only on the head units that have/offer them
        val engine = if (app.mg4dash.system.WebEngine.installed(a) || app.mg4dash.system.WebEngine.possible(a)) 1 else 0
        val saic = if (app.mg4dash.system.SaicLog.available()) 1 else 0
        val usbKick = if (!app.mg4dash.ui.Dock.isMg4Link(a)) 1 else 0
        assertEquals("System", 12 + engine + saic + usbKick, a.hiddenIn(SettingsActivity.TAB_SYSTEM))
        val root = a.window.decorView
        assertTrue(text(root, "4 hidden here").isShown)
        assertFalse("a hidden setting", text(root, a.getString(R.string.st_cards_offered)).isShown)
        views(root).first { it.tag == "settings_advanced" }.performClick(); idle()
        assertTrue("kept", prefs.settingsAdvanced)
        assertTrue("shown", text(root, a.getString(R.string.st_cards_offered)).isShown)
        assertTrue("no counter left", views(root).filterIsInstance<TextView>().none { it.text.contains("hidden here") })
        (0..3).forEach { assertEquals(0, a.hiddenIn(it)) }
    }

    /** No divider doubled nor left alone by the rows hidden. */
    @Test fun dividersOnlyBetweenRowsInSight() {
        for (advanced in listOf(false, true)) {
            prefs.raw.edit().clear().putBoolean("settings_advanced", advanced).commit()
            val groups = views(settings().window.decorView).filterIsInstance<ViewGroup>().filter { g -> (0 until g.childCount).any { g.getChildAt(it).tag == "mg4dash.divider" } }
            for (g in groups) {
                val seen = (0 until g.childCount).map { g.getChildAt(it) }.filter { it.visibility != View.GONE }
                seen.forEachIndexed { i, v -> if (v.tag == "mg4dash.divider") {
                    assertEquals("a row before", Rows.TAG_ROW, seen.getOrNull(i - 1)?.tag)
                    assertTrue("something after", i + 1 < seen.size && seen[i + 1].tag != "mg4dash.divider")
                } }
            }
        }
    }

    /** Off on a new install, on for an older version's settings and for each of its profiles; then each profile its own. */
    @Test fun advancedOffOnANewInstallOnAfterAnUpdate() {
        prefs.raw.edit().clear().commit()
        LauncherApp.firstInstallDefaults(prefs.raw)
        assertFalse("new install", prefs.settingsAdvanced)
        assertFalse("new install, the alerter", prefs.radarOn)

        prefs.raw.edit().clear().putBoolean("defaults_v1", true).putInt("home_style", 0).commit()
        LauncherApp.firstInstallDefaults(prefs.raw)
        assertTrue("updated: nothing disappears", prefs.settingsAdvanced)
        val main = Profiles.current(ctx)
        val fresh = Profiles.create(ctx, "Second", fromCurrent = false).first!!
        val copy = Profiles.create(ctx, "Third", fromCurrent = true).first!!
        Profiles.switchTo(ctx, copy.id, "test"); assertTrue("a copy of an older profile", prefs.settingsAdvanced)
        Profiles.switchTo(ctx, fresh.id, "test"); assertFalse("from the defaults", prefs.settingsAdvanced)
        prefs.settingsAdvanced = true
        Profiles.switchTo(ctx, main.id, "test"); prefs.settingsAdvanced = false
        Profiles.switchTo(ctx, fresh.id, "test"); assertTrue("each its own", prefs.settingsAdvanced)
        Profiles.switchTo(ctx, main.id, "test"); assertFalse("each its own", prefs.settingsAdvanced)
    }

    /** Little space left is said in both modes. */
    @Test fun theStorageWarningStaysInSight() {
        for (advanced in listOf(false, true)) {
            prefs.raw.edit().clear().putBoolean("settings_advanced", advanced).commit()
            val warning = views(settings().window.decorView).first { it.tag == "storage_low" }
            var p: View? = warning.parent as? View
            while (p != null && p !is android.widget.ScrollView) { assertEquals("not in a hidden block", View.VISIBLE, p.visibility); p = p.parent as? View }
        }
    }

    /** Each row of the Car tab opens its card's own window, and says what is set once it closed. */
    @Test fun carRowsOpenTheirWindow() {
        prefs.raw.edit().clear().putBoolean("settings_advanced", false).commit()
        val a = settings(android.content.Intent().putExtra(SettingsActivity.EXTRA_TAB, SettingsActivity.TAB_CAR))
        // "Climate" can also label the dock and the Home tab's page layout selector.
        val root = views(a.window.decorView).filterIsInstance<android.widget.ScrollView>().first { it.isShown }
        for ((name, inside) in listOf(
            R.string.wc_kind_climate to R.string.temp_cal_title, R.string.st_tab_windows to R.string.wc_enable, R.string.wh_title to R.string.wh_climate_long,
            R.string.du_radars to R.string.rp_thresholds, R.string.st_energy_charging to R.string.chg_record, R.string.vh_battery to R.string.en_battery_model,
            R.string.st_media to R.string.st_start_source, R.string.st_weather to R.string.st_wx_city)) {
            row(text(root, a.getString(name))).performClick(); idle()
            val shown = dialogTexts()
            assertTrue("« ${a.getString(name)} » opens: $shown", shown.any { it.equals(a.getString(inside), ignoreCase = true) })
            ShadowDialog.getLatestDialog().dismiss(); idle()
        }
        row(text(root, "Home Assistant")).performClick(); idle()
        assertTrue(dialogTexts().contains(a.getString(R.string.st_ha_set_url)))
        prefs.haUrl = "http://ha.test:8123"; prefs.haToken = "t"
        ShadowDialog.getLatestDialog().dismiss(); idle()
        assertTrue("its line follows", text(root, a.getString(R.string.st_ha_url, "http://ha.test:8123")).isShown)
        val abrpRow = row(text(root, "ABRP"))
        assertTrue("ABRP starts not set up", text(abrpRow, a.getString(R.string.sm_ha_none)).isShown)
        abrpRow.performClick(); idle()
        assertTrue(dialogTexts().contains(a.getString(R.string.abrp_token)))
        prefs.abrpToken = "tok"; prefs.abrpEnabled = true
        ShadowDialog.getLatestDialog().dismiss(); idle()
        assertTrue("ABRP line follows", text(abrpRow, a.getString(R.string.st_on)).isShown)
    }

    @Test fun the4gAlertOpensItsWindow() {
        prefs.raw.edit().clear().commit()
        settings(android.content.Intent().putExtra(SettingsActivity.EXTRA_OPEN, SettingsActivity.OPEN_DATA))
        assertEquals(SettingsActivity.TAB_SYSTEM, prefs.raw.getInt("settings_tab", -1))
        assertTrue(dialogTexts().contains(ctx.getString(R.string.du_tab)))
    }

    /** The five-tab version's saved tab: Screen, Look, General, System, Windows. */
    @Test fun theSavedTabFollows() {
        for ((old, new) in listOf(0 to 0, 1 to 1, 2 to 3, 3 to 3, 4 to 2)) {
            prefs.raw.edit().clear().putBoolean("settings_tabs_v2", true).putBoolean("settings_tabs_v3", true).putBoolean("settings_tabs_v4", true)
                .putBoolean("settings_tabs_v5", true).putInt("settings_tab", old).commit()
            settings()
            assertEquals("old tab $old", new, prefs.raw.getInt("settings_tab", -1))
        }
    }

    // ── The alerter ──

    private fun place(card: Boolean, style: Int = 0) {
        prefs.raw.edit().clear().putInt("home_style", style).commit()
        val c = HomeSlots.load(prefs, HomeSlots.layoutOf(prefs), emptySet())
        val slot = c.fills.entries.first { (_, f) -> f is HomeSlots.Fill.Cards }.key
        if (card) HomeSlots.save(prefs, c.with(slot, HomeSlots.Fill.Cards(c.cards(slot) + HomeSlots.Card.RADAR)))
    }

    @Test fun theAlerterStaysAsItWasAfterTheUpdate() {
        place(card = true)
        assertTrue("its card in a place", prefs.radarOn)
        RadarWarner.sync(ctx)
        assertTrue(RadarRepo.running); assertTrue("settled", prefs.raw.contains("radar_on"))
        place(card = false)
        assertFalse("no card", prefs.radarOn)
        RadarWarner.sync(ctx)
        assertFalse(RadarRepo.running); assertFalse("the card may be in another home's layout", prefs.raw.contains("radar_on"))
        place(card = true, style = 1)
        assertFalse("the Simple home had no alerter", prefs.radarOn)
    }

    @Test fun theAlerterNoLongerFollowsItsCard() {
        place(card = false)
        RadarWarner.set(ctx, true)
        assertTrue("on without a card", RadarRepo.running)
        prefs.valetMode = true
        RadarWarner.sync(ctx); assertFalse("off in maintenance mode", RadarRepo.running)
        prefs.valetMode = false
        RadarWarner.sync(ctx); assertTrue(RadarRepo.running)
        RadarWarner.set(ctx, false); assertFalse(RadarRepo.running)
    }

    @Test fun theSettingsSwitchAndTheTileDriveIt() {
        place(card = false)
        val a = settings(android.content.Intent().putExtra(SettingsActivity.EXTRA_TAB, SettingsActivity.TAB_CAR))
        val line = row(text(a.window.decorView, a.getString(R.string.du_radars)))
        val area = views(line).first { it is SwitchView }.parent as View
        area.performClick(); idle()
        assertTrue("the switch turns it on", prefs.radarOn && RadarRepo.running)
        val on = ShortcutTiles.read(a, ShortcutTiles.Tile.RADAR)
        assertNotNull(on)
        ShortcutTiles.act(a, ShortcutTiles.Tile.RADAR, on); idle()
        assertFalse("its tile turns it off", prefs.radarOn || RadarRepo.running)
    }

    // ── The "i" ──

    /** A touch well beside the "i", still within 76 px, opens its text and leaves the row's switch alone. */
    @Config(qualifiers = "fr-w1920dp-h720dp-land-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun theHelpTakesTouchesAroundIt() {
        prefs.raw.edit().clear().putBoolean("settings_advanced", true).commit()
        val a = settings(android.content.Intent().putExtra(SettingsActivity.EXTRA_TAB, SettingsActivity.TAB_SYSTEM))
        // A row with a switch whose explanation is too long for its line: the "i" is shown
        val info = views(a.window.decorView).filterIsInstance<TextView>()
            .first { it.text.toString() == "i" && it.isShown && rowOrNull(it)?.let { r -> views(r).any { v -> v is SwitchView } } == true }
        val line = row(info) as ViewGroup
        val switch = views(line).filterIsInstance<SwitchView>().first()
        val r = android.graphics.Rect(0, 0, info.width, info.height).also { line.offsetDescendantRectToMyCoords(info, it) }
        val before = switch.on
        val dialogs = ShadowDialog.getShownDialogs().size
        fun touch(x: Float, y: Float) {
            val t = android.os.SystemClock.uptimeMillis()
            line.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
            line.dispatchTouchEvent(MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, x, y, 0))
            idle()
        }
        touch(r.exactCenterX() + 34f, r.exactCenterY())
        assertEquals("its text opens", dialogs + 1, ShadowDialog.getShownDialogs().size)
        assertEquals("not toggled", before, switch.on)
        ShadowDialog.getLatestDialog().dismiss(); idle()
        // Further away, the row itself
        touch(r.exactCenterX() + 60f, r.exactCenterY())
        assertEquals("no text", dialogs + 1, ShadowDialog.getShownDialogs().size)
        assertEquals("toggled", !before, switch.on)
    }
}
