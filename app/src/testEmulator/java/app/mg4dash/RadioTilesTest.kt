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

    @After fun reset() { Radios.testState = null; Radios.testLinks = null }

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
        assertTrue(Radios.cuts(c, Radios.Kind.WIFI).isEmpty())
        Radios.testLinks = Radios.Links(phone = true, projection = true)
        assertEquals(listOf(c.getString(R.string.sc_cut_phone), c.getString(R.string.sc_cut_projection)), Radios.cuts(c, Radios.Kind.BLUETOOTH))
        assertEquals(listOf(c.getString(R.string.sc_cut_projection_wifi)), Radios.cuts(c, Radios.Kind.WIFI))
    }

    @Test fun longPressPages() {
        assertEquals(android.provider.Settings.ACTION_WIFI_SETTINGS, ShortcutTiles.settingsAction(Tile.WIFI))
        assertEquals(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS, ShortcutTiles.settingsAction(Tile.BLUETOOTH))
        assertEquals(null, ShortcutTiles.settingsAction(Tile.FOG))
    }
}
