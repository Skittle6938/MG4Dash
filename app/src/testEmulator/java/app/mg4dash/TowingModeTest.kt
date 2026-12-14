package app.mg4dash

import app.mg4dash.car.TowingMode
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.ShortcutTiles.Tile as T
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Towing mode tile (#214), with the stock settings app's rules. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class TowingModeTest {
    @After fun forget() = TowingMode.setForTest(null)

    @Test fun configByte() {
        assertEquals(0, TowingMode.fromBytes(byteArrayOf(0)))
        assertEquals(1, TowingMode.fromBytes(byteArrayOf(1, 7)))
        assertEquals(255, TowingMode.fromBytes(byteArrayOf(-1)))
        assertNull(TowingMode.fromBytes(byteArrayOf()))
        assertNull(TowingMode.fromBytes(null))
    }

    @Test fun offeredOnlyWithParkingSensors() {
        TowingMode.setForTest(null); assertTrue("unknown: shown, CarAdapter's default 0", TowingMode.offered())
        TowingMode.setForTest(1); assertFalse(TowingMode.offered())
        TowingMode.setForTest(2); assertFalse("any other value: hidden", TowingMode.offered())
        TowingMode.setForTest(0); assertTrue(TowingMode.offered())
    }

    @Test fun rdaBytesAsTheStockApp() {
        for (b in listOf(0, 1, 3, 4, 14)) assertTrue("$b", TowingMode.rdaFitted(byteArrayOf(b.toByte())))
        for (b in listOf(2, 5, -1)) assertFalse("$b", TowingMode.rdaFitted(byteArrayOf(b.toByte())))
        assertFalse(TowingMode.rdaFitted(null))
    }

    @Test fun stateAsTheStockSwitch() {
        assertEquals(true, TowingMode.on(pdc = 0, rda = null, hasRda = false))
        assertEquals(false, TowingMode.on(pdc = 1, rda = null, hasRda = false))
        assertNull(TowingMode.on(pdc = null, rda = 1, hasRda = true))
        assertEquals("RDA not read: PDC alone", true, TowingMode.on(pdc = 0, rda = null, hasRda = true))
        // RDA read 0 = on: not towing; 1 or 2 = off
        assertEquals(false, TowingMode.on(pdc = 0, rda = 0, hasRda = true))
        assertEquals(true, TowingMode.on(pdc = 0, rda = 1, hasRda = true))
        assertEquals(true, TowingMode.on(pdc = 0, rda = 2, hasRda = true))
        assertEquals(false, TowingMode.on(pdc = 1, rda = 2, hasRda = true))
    }

    @Test fun writesInTheStockOrder() {
        assertEquals(listOf(TowingMode.PDC to 0), TowingMode.writes(on = true, hasRda = false))
        assertEquals(listOf(TowingMode.PDC to 1), TowingMode.writes(on = false, hasRda = false))
        assertEquals(listOf(TowingMode.RDA to 1, TowingMode.PDC to 0), TowingMode.writes(on = true, hasRda = true))
        assertEquals(listOf(TowingMode.RDA to 2, TowingMode.PDC to 1), TowingMode.writes(on = false, hasRda = true))
    }

    @Test fun oldSdkSwitchSaysTheState() {
        // SWI68/165: the towing switch (signal 2128) is the mode; PDC off alone is not
        assertEquals(true, TowingMode.legacyOn(switch = 1, byPdc = false))
        assertEquals(false, TowingMode.legacyOn(switch = 0, byPdc = true))
        assertEquals("switch unread: PDC and RDA", true, TowingMode.legacyOn(switch = null, byPdc = true))
        assertNull(TowingMode.legacyOn(switch = null, byPdc = null))
    }

    @Test fun oldSdkSetsOnlyTheSwitch() {
        // SWI68/165: the car's own towing switch alone; the car switches off PDC, RDA and the aids itself
        val ctx = RuntimeEnvironment.getApplication()
        val set = mutableListOf<Boolean>()
        TowingMode.legacyForTest = true
        TowingMode.switchForTest = { set += it; true }
        assertTrue(TowingMode.set(ctx, true))
        TowingMode.switchForTest = { set += it; false }
        assertFalse("switch refused", TowingMode.set(ctx, false))
        assertEquals(listOf(true, false), set)
    }

    @Test fun lockedWithATrailerTheCarHandles() {
        assertTrue(TowingMode.locked(1, 1))
        assertFalse(TowingMode.locked(0, 1))
        assertFalse(TowingMode.locked(1, 0))
        assertFalse(TowingMode.locked(null, null))
    }

    @Test fun tile() {
        val ctx = RuntimeEnvironment.getApplication()
        TowingMode.setForTest(1)
        assertFalse("no parking sensors: not offered", ShortcutTiles.read(ctx, ShortcutTiles.Tile.TOWING).available)
        TowingMode.setForTest(0, rda = false)
        assertFalse("PDC unread: not offered", ShortcutTiles.read(ctx, ShortcutTiles.Tile.TOWING).available)
        val on = ShortcutTiles.flipped(ctx, ShortcutTiles.Tile.TOWING, ShortcutTiles.Shown("Désactivé", false))!!
        assertTrue(on.inverted)
        assertTrue(ShortcutTiles.lit(ShortcutTiles.Tile.TOWING, on))
        assertEquals("Mode remorque", ctx.getString(ShortcutTiles.Tile.TOWING.label))
    }

    @Test fun towingTileInEveryProfile() {
        assertEquals(listOf(T.FOG, T.ESP, T.TOWING), ShortcutTiles.withTowing(listOf(T.FOG, T.ESP), towing = true))
        assertEquals("kept at its place in this profile", listOf(T.TOWING, T.FOG), ShortcutTiles.withTowing(listOf(T.TOWING, T.FOG), towing = true))
        assertEquals("removed in another profile: gone from all", listOf(T.FOG), ShortcutTiles.withTowing(listOf(T.TOWING, T.FOG), towing = false))
        val prefs = app.mg4dash.system.Prefs(RuntimeEnvironment.getApplication())
        ShortcutTiles.choose(prefs, listOf(T.FOG, T.TOWING))
        assertTrue(prefs.towingTile)
        prefs.shortcutTiles = listOf("esp")   // as another profile's own list
        assertEquals(listOf(T.ESP, T.TOWING), ShortcutTiles.chosen(prefs))
        ShortcutTiles.choose(prefs, listOf(T.ESP))
        assertFalse(prefs.towingTile)
    }
}
