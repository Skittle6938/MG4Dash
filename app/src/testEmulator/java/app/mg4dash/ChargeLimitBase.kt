package app.mg4dash

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.TextView
import app.mg4dash.SimpleHomeBench.all
import app.mg4dash.SimpleHomeBench.at
import app.mg4dash.SimpleHomeBench.shown
import app.mg4dash.car.CarProps
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.energy.SharedBattery
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.system.Firmware
import app.mg4dash.system.Firmware.Gen
import app.mg4dash.system.Prefs
import app.mg4dash.ui.LimitBar
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.ShortcutTiles.Tile
import app.mg4dash.ui.ShortcutsPanel
import app.mg4dash.ui.SimplePages.Page
import app.mg4dash.ui.Themes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

/** What the charge limit's tests share (#250): the battery, the limit the car has, the pages that show it. */
abstract class ChargeLimitBase {
    protected val c: Context get() = RuntimeEnvironment.getApplication()
    protected val prefs get() = Prefs(c)
    protected val bench = SimpleHomeBench
    protected val opened = ArrayList<ActivityController<out Activity>>()
    private val carBefore = bench.car.value

    protected fun firmware(gen: Gen?) = Firmware::class.java.getDeclaredField("cached").apply { isAccessible = true }.set(Firmware, gen)
    /** The battery shared with MG4Link (kWh), null: not known yet. The preferences cleared, it stays. */
    protected fun battery(kwh: Int?) { Settings.Global.putString(c.contentResolver, SharedBattery.KEY, kwh?.let { "$it;auto;dash" }) }
    /** The limit the car has, none being chosen in MG4Dash. */
    protected fun car(percent: Int) { ChargeLimit.forget(); CarProps.setInt(CarProps.CHRG_TRGT_SOC, CarProps.targetSocCode(percent), "test") }

    @Before fun fresh() { prefs.raw.edit().clear().commit(); battery(null); ShortcutTiles.forgetHolds(); car(100) }
    @After fun back() {
        // Closed first: an Energy page still open would be built again without its limit
        close()
        Themes.recreateForTest = null
        firmware(null); battery(null); ShortcutTiles.forgetHolds(); car(100)
        bench.reset(); bench.car.value = carBefore
    }
    protected fun close() {
        ShortcutsPanel.close(now = true)
        ShadowDialog.getLatestDialog()?.dismiss(); ShadowDialog.reset()
        opened.forEach { it.pause().stop().destroy() }; opened.clear()
    }

    protected fun waitFor(what: String, cond: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!cond() && System.currentTimeMillis() < until) { shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS); Thread.sleep(10) }
        assertTrue(what, cond())
    }

    /** The Simple home, [tiles] being its shortcuts. */
    protected fun home(vararg tiles: Tile, edit: SharedPreferences.Editor.() -> Unit = {}): MainActivity =
        bench.open { tiles.forEachIndexed { n, t -> putString("sc_${100 + n}", "menu|${t.id}") }; edit() }.also { opened += bench.last }
    /** The Simple home on its Energy page; a cable in: the charge in its middle. */
    protected fun energyHome(plugged: Boolean, edit: SharedPreferences.Editor.() -> Unit = {}): MainActivity {
        bench.reset()
        if (plugged) bench.car.value = bench.car.value.copy(chargeStatus = 7)
        return home { putInt("simple_start", Page.ENERGY.ordinal); edit() }
    }
    /** The batteries the home shows, from the left. */
    protected fun bars(a: MainActivity): List<LimitBar> = shown(a.window.decorView).filterIsInstance<LimitBar>().sortedBy { at(it).left }

    protected fun energy(simple: Boolean = false, side: Boolean = true, style: Int = 2): EnergyActivity {
        prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).putBoolean("vertical_dock", side).putInt("theme_mode", 1).putInt("theme_style", style).commit()
        prefs.homeStyle = if (simple) Prefs.STYLE_SIMPLE else Prefs.STYLE_STANDARD
        val a = Robolectric.buildActivity(EnergyActivity::class.java).setup().visible().also { opened += it }.get()
        settle(a)
        assertEquals(simple, a.simple)
        return a
    }
    protected fun settle(a: Activity) = repeat(3) { bench.idle(1); ClimatePageBench.layout(a.window.decorView) }
    protected fun field(a: Any, name: String): Any? {
        val target = if (a is EnergyActivity) {
            (a.javaClass.getDeclaredField("controller\$delegate").apply { isAccessible = true }.get(a) as Lazy<*>).value!!
        } else a
        return target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    }

    /** The complete page's limit: its title, what it says beside it, the button that opens its values. */
    protected class Limit(val title: TextView, val note: TextView, val button: TextView) {
        val value get() = button.text.toString().substringBefore("  ▾")
    }
    protected fun limitOf(a: EnergyActivity): Limit? {
        val title = field(a, "limitTitle") as TextView? ?: return null
        return Limit(title, field(a, "limitNote") as TextView, field(a, "limitValue") as TextView)
    }
    /** [button] opens the window of the values: all of them, nothing sent yet; [percent] chosen there. */
    protected fun choose(button: View, percent: Int) {
        val before = ChargeLimit.read()
        button.performClick(); bench.idle()
        val window = ShadowDialog.getLatestDialog()
        val rows = all(window.window!!.decorView).filterIsInstance<TextView>().filter { Regex("\\d+ %").matches(it.text) }
        assertEquals((40..100 step 10).map { "$it %" }, rows.map { it.text.toString() })
        assertEquals("nothing sent yet", before, ChargeLimit.read())
        (rows.single { it.text.toString() == "$percent %" }.parent as View).performClick(); bench.idle()
        assertFalse("closed", window.isShowing)
    }
}
