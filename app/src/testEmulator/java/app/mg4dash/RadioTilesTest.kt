package app.mg4dash

import android.content.Context
import app.mg4dash.system.Radios
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.ShortcutTiles.Tile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #217: Wi-Fi and Bluetooth tiles in the shortcuts menu, and what switching them off says first. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-land")
class RadioTilesTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()

    @After fun reset() { Radios.testState = null; Radios.testLinks = null; Radios.testRefuse = false; app.mg4dash.ui.Toasts.clear() }

    @Test fun stateIconAndSwitch() {
        Radios.testState = mutableMapOf(Radios.Kind.WIFI to true, Radios.Kind.BLUETOOTH to false)
        val wifi = ShortcutTiles.read(c, Tile.WIFI)
        assertTrue(wifi.inverted); assertTrue(ShortcutTiles.lit(Tile.WIFI, wifi))
        assertEquals(R.drawable.ic_sc_wifi, ShortcutTiles.icon(Tile.WIFI, wifi))
        val bt = ShortcutTiles.read(c, Tile.BLUETOOTH)
        assertFalse(bt.inverted)
        assertEquals(R.drawable.ic_sc_bt_off, ShortcutTiles.icon(Tile.BLUETOOTH, bt))
        // A touch shows the new state at once and switches the radio
        val now = ShortcutTiles.act(c, Tile.WIFI, wifi)!!
        assertFalse(now.inverted)
        val until = System.currentTimeMillis() + 3_000
        while (Radios.testState!![Radios.Kind.WIFI] != false && System.currentTimeMillis() < until) Thread.sleep(20)
        assertEquals(false, Radios.testState!![Radios.Kind.WIFI])
    }

    @Test fun unreadableIsUnavailable() {
        Radios.testState = mutableMapOf()
        assertFalse(ShortcutTiles.read(c, Tile.BLUETOOTH).available)
    }

    @Test fun cutsSaidOnlyWhenSomethingIsConnected() {
        Radios.testLinks = Radios.Links(phone = false, projection = false)
        assertTrue(Radios.cuts(c, Radios.Kind.BLUETOOTH).isEmpty())
        Radios.testLinks = Radios.Links(phone = true, projection = true)
        assertEquals(listOf(c.getString(R.string.sc_cut_phone), c.getString(R.string.sc_cut_projection)), Radios.cuts(c, Radios.Kind.BLUETOOTH))
        // Wireless Android Auto and CarPlay go through the car's hotspot: the Wi-Fi switch cuts nothing of theirs
        assertTrue(Radios.cuts(c, Radios.Kind.WIFI).isEmpty())
    }

    private fun views(v: android.view.View): Sequence<android.view.View> = sequence {
        yield(v)
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i)))
    }
    private fun waitFor(cond: () -> Boolean) {
        val until = System.currentTimeMillis() + 3_000
        while (!cond() && System.currentTimeMillis() < until) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); Thread.sleep(20) }
    }

    @Test fun askedInTheMenuEvenOverAnotherApp() {
        // The menu over another app (Android Auto…): no Activity, the question in the menu's own window
        app.mg4dash.system.Prefs(c).shortcutTiles = listOf(Tile.BLUETOOTH.id)
        Radios.testState = mutableMapOf(Radios.Kind.BLUETOOTH to true)
        Radios.testLinks = Radios.Links(phone = true, projection = false)
        val decor = android.widget.FrameLayout(c)
        val panel = app.mg4dash.ui.ShortcutsPanel.Panel(c, null, decor)
        fun text(id: Int) = views(decor).filterIsInstance<android.widget.TextView>().firstOrNull { it.text == c.getString(id) }
        panel.touchForTest(Tile.BLUETOOTH, ShortcutTiles.read(c, Tile.BLUETOOTH))
        assertTrue("asked first", text(R.string.sc_bt_off_q) != null)
        Thread.sleep(200)
        assertEquals("not cut before the answer", true, Radios.testState!![Radios.Kind.BLUETOOTH])
        text(R.string.sc_turn_off)!!.performClick()
        waitFor { Radios.testState!![Radios.Kind.BLUETOOTH] == false }
        assertEquals(false, Radios.testState!![Radios.Kind.BLUETOOTH])
    }

    @Test fun androidRefusingIsSaid() {
        Radios.testState = mutableMapOf(Radios.Kind.WIFI to false)
        Radios.testRefuse = true
        ShortcutTiles.act(c, Tile.WIFI, ShortcutTiles.read(c, Tile.WIFI))
        waitFor { app.mg4dash.ui.Toasts.sent.isNotEmpty() }
        assertEquals(c.getString(R.string.sc_radio_refused), app.mg4dash.ui.Toasts.sent.last().text.toString())
    }

    @Test fun longPressPages() {
        assertEquals(android.provider.Settings.ACTION_WIFI_SETTINGS, ShortcutTiles.settingsAction(Tile.WIFI))
        assertEquals(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS, ShortcutTiles.settingsAction(Tile.BLUETOOTH))
        assertEquals(null, ShortcutTiles.settingsAction(Tile.FOG))
    }
}
