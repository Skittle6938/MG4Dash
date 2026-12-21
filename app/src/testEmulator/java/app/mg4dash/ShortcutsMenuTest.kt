package app.mg4dash

import app.mg4dash.car.CarBridge

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Kit
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.ShortcutTiles.Tile
import app.mg4dash.ui.ShortcutsPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Shortcuts menu: the setting and its default, the tiles chosen, the cycles of the drive mode and regeneration tiles. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ShortcutsMenuTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)

    @Before fun clear() { prefs.raw.edit().clear().commit() }

    @Test fun brightnessTileHidesAndRestoresTheBar() {
        val decor = FrameLayout(ctx)
        ShortcutsPanel.Panel(ctx, null, decor)
        fun views(v: View): Sequence<View> = sequence {
            yield(v)
            if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i)))
        }
        fun hasBar() = views(decor).any { it.javaClass.simpleName == "BrightnessBar" }
        fun text(id: Int) = views(decor).filterIsInstance<TextView>().first { it.text == ctx.getString(id) }
        val sheet = views(decor).first { it.isLongClickable }
        assertTrue(hasBar())
        sheet.performLongClick()
        assertFalse(hasBar())
        (text(R.string.br_title).parent as View).performClick()
        assertFalse(prefs.shortcutsBrightness)
        text(R.string.sc_done).performClick()
        assertFalse(hasBar())
        sheet.performLongClick()
        (text(R.string.br_title).parent as View).performClick()
        text(R.string.sc_done).performClick()
        assertTrue(hasBar())
    }

    /** Every tile can be chosen: the list scrolls when the screen is too short for it, and does not take the touches otherwise. */
    @Test @Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi") fun everyTileCanBeReached() {
        val decor = FrameLayout(ctx)
        val panel = ShortcutsPanel.Panel(ctx, null, decor)
        panel.setProgress(1f)
        fun views(v: View): Sequence<View> = sequence {
            yield(v)
            if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i)))
        }
        fun layout() { decor.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); decor.layout(0, 0, 1920, 720) }
        val scroll = views(decor).filterIsInstance<android.widget.ScrollView>().single()
        layout()
        assertFalse("the default tiles fit", scroll.canScrollVertically(1)); assertFalse(panel.scrollsAt(960f, 100f))
        assertEquals("as tall as its tiles", scroll.getChildAt(0).height, scroll.height)
        views(decor).first { it.isLongClickable }.performLongClick(); layout()
        assertTrue(panel.editMode); assertTrue(scroll.canScrollVertically(1)); assertTrue(panel.scrollsAt(960f, 300f))
        val sheet = scroll.parent as View
        assertTrue("within the screen", sheet.bottom <= 720 && scroll.bottom <= sheet.height - sheet.paddingBottom)
        // A slide between the tiles and on them
        fun slide(x: Float) {
            fun send(a: Int, y: Float, t: Long) = android.view.MotionEvent.obtain(0, t, a, x, y, 0).let { decor.dispatchTouchEvent(it); it.recycle() }
            send(android.view.MotionEvent.ACTION_DOWN, 600f, 0); for (i in 1..10) send(android.view.MotionEvent.ACTION_MOVE, 600f - i * 40, i * 16L)
            send(android.view.MotionEvent.ACTION_UP, 200f, 400)
        }
        val before = ShortcutTiles.chosen(prefs)
        slide(900f); assertTrue("scrolled", scroll.scrollY > 0)
        scroll.scrollTo(0, 10_000); assertFalse(scroll.canScrollVertically(1))
        assertEquals("nothing chosen by the slide", before, ShortcutTiles.chosen(prefs))
        // The last tile, wholly in view, is added by a touch; the list stays where it was
        val last = Tile.values().last()
        val tile = views(decor).filterIsInstance<TextView>().first { it.text == ctx.getString(last.label) }.parent as View
        val r = android.graphics.Rect(); assertTrue(tile.getGlobalVisibleRect(r)); assertEquals(tile.height, r.height())
        val y = scroll.scrollY; tile.performClick(); layout()
        assertTrue(last in ShortcutTiles.chosen(prefs)); assertEquals(y, scroll.scrollY)
    }

    @Test fun powerOffRequiresParkAndAValidNearZeroSpeed() {
        assertTrue(CarBridge.canPowerOff(true, 0f))
        assertTrue(CarBridge.canPowerOff(true, 1f))
        assertFalse(CarBridge.canPowerOff(false, 0f))
        assertFalse(CarBridge.canPowerOff(null, 0f))
        assertFalse(CarBridge.canPowerOff(true, null))
        assertFalse(CarBridge.canPowerOff(true, 1.1f))
        assertFalse(CarBridge.canPowerOff(true, -1f))
        assertFalse(CarBridge.canPowerOff(true, Float.NaN))
    }

    @Test fun menuOnByDefaultAndCornerGivenBack() {
        assertTrue(prefs.shortcutsMenu)
        assertEquals(20, Kit.fogSafeDp(ctx))
        prefs.shortcutsMenu = false
        // Off: the fog light button's corner is kept free as in the last release
        assertEquals(Kit.FOG_SAFE_DP, Kit.fogSafeDp(ctx))
    }

    @Test fun firstRowByDefault() {
        assertEquals(listOf(Tile.FOG, Tile.POWER, Tile.ESP, Tile.AIDS, Tile.DEFROST, Tile.MODE), ShortcutTiles.chosen(prefs))
    }

    @Test fun choiceKeptInOrderUnknownIdsSkipped() {
        ShortcutTiles.choose(prefs, listOf(Tile.BATTERY_HEAT, Tile.FOG))
        assertEquals(listOf(Tile.BATTERY_HEAT, Tile.FOG), ShortcutTiles.chosen(prefs))
        assertEquals(listOf(Tile.FOG), ShortcutTiles.order(listOf("future_tile", "fog", "fog")))
        assertEquals(emptyList<Tile>(), ShortcutTiles.order(emptyList()))
    }

    @Test fun addedAtTheEndOrRemoved() {
        val cur = listOf(Tile.FOG, Tile.ESP)
        assertEquals(listOf(Tile.FOG, Tile.ESP, Tile.V2L), ShortcutTiles.toggled(cur, Tile.V2L))
        assertEquals(listOf(Tile.ESP), ShortcutTiles.toggled(cur, Tile.FOG))
    }

    @Test fun stateTouchedHeldUntilConfirmed() {
        val on = ShortcutTiles.Shown("On", true)
        val off = ShortcutTiles.Shown("Off", false)
        val hold = on to 4_000L
        // The car still reads the old value: the state touched stays shown
        assertEquals(on to true, ShortcutTiles.held(off, hold, 1_000))
        // The car confirms it: the hold ends
        assertEquals(on to false, ShortcutTiles.held(on, hold, 1_500))
        // Not confirmed within the hold: the car's value comes back
        assertEquals(off to false, ShortcutTiles.held(off, hold, 4_000))
        assertEquals(off to false, ShortcutTiles.held(off, null, 0))
    }

    @Test fun quickTouchesStartFromTheStateShown() {
        val off = ShortcutTiles.Shown(ctx.getString(R.string.sc_off), false)
        val once = ShortcutTiles.flipped(ctx, Tile.FOG, off)!!
        assertEquals(ShortcutTiles.Shown(ctx.getString(R.string.sc_on), true), once)
        // A second touch before the car answers goes back to off
        assertEquals(off, ShortcutTiles.flipped(ctx, Tile.FOG, once))
        // ESP: inverted when off
        val espOn = ShortcutTiles.Shown(ctx.getString(R.string.sc_active), false)
        assertEquals(ShortcutTiles.Shown(ctx.getString(R.string.sc_inactive), true), ShortcutTiles.flipped(ctx, Tile.ESP, espOn))
        // Unknown state: nothing shown in advance
        assertEquals(null, ShortcutTiles.flipped(ctx, Tile.FOG, ShortcutTiles.Shown("", false, false)))
        // Drive mode from the mode shown: eco → normal → sport in three touches
        var m: Int? = 2
        val seen = (1..3).map { ShortcutTiles.nextDriveMode(m).also { m = it } }
        assertEquals(listOf(3, 4, 2), seen)
    }

    @Test fun rearFogNeedsAutoOrDippedBeam() {
        assertEquals(true, ShortcutTiles.fogAllowed(1, false))      // switch on Auto
        assertEquals(true, ShortcutTiles.fogAllowed(0, true))       // dipped beam on
        assertEquals(false, ShortcutTiles.fogAllowed(0, false))     // lights off: greyed
        assertEquals(null, ShortcutTiles.fogAllowed(null, null))    // car silent: usable
    }

    @Test fun whatIsOnIsLitInTheAccentColourEspActiveIncluded() {
        fun sh(state: String, inv: Boolean, level: Int? = null) = ShortcutTiles.Shown(state, inv, level = level)
        assertTrue("ESP active: lit (14/11)", ShortcutTiles.lit(Tile.ESP, sh("Active", false)))
        assertFalse("ESP off: not lit", ShortcutTiles.lit(Tile.ESP, sh("Off", true)))
        assertTrue("rear fog light on", ShortcutTiles.lit(Tile.FOG, sh("On", true)))
        assertFalse("rear fog light off", ShortcutTiles.lit(Tile.FOG, sh("Off", false)))
        assertTrue("doors locked", ShortcutTiles.lit(Tile.DOORS, sh("Locked", false)))
        assertTrue("aids all on", ShortcutTiles.lit(Tile.AIDS, sh("On", false, level = 2)))
        assertTrue("some aids on", ShortcutTiles.lit(Tile.AIDS, sh("Some off", true, level = 1)))
        assertFalse("aids all off", ShortcutTiles.lit(Tile.AIDS, sh("Off", true, level = 0)))
        assertFalse("drive mode: a level, never lit", ShortcutTiles.lit(Tile.MODE, sh("Sport", false, level = 4)))
        assertFalse("switch off: an action", ShortcutTiles.lit(Tile.POWER, sh("", false)))
        assertFalse("not read yet", ShortcutTiles.lit(Tile.ESP, null))
        assertFalse("greyed (lights off)", ShortcutTiles.lit(Tile.FOG, ShortcutTiles.Shown("Lights off", false, disabled = true)))
    }

    @Test fun theHomeKeyClosesTheMenu() {
        assertTrue(app.mg4dash.ui.ShortcutsPanel.closesOn("homekey"))
        assertTrue(app.mg4dash.ui.ShortcutsPanel.closesOn("recentapps"))
        assertFalse("a dialog of an app closing: the menu stays", app.mg4dash.ui.ShortcutsPanel.closesOn(null))
        assertFalse(app.mg4dash.ui.ShortcutsPanel.closesOn("dream"))
    }

    @Test fun rearFogStillOffAfterThePressSaysToTurnTheDippedBeamOn() {
        // #38, SWI69: with the parking lights only the car ignores the press; with the dipped beam it answers in 0.34 s
        assertTrue("still off: refused", ShortcutTiles.fogRefused(0))
        assertFalse("on: accepted", ShortcutTiles.fogRefused(1))
        assertFalse("unreadable: nothing said", ShortcutTiles.fogRefused(null))
        assertTrue("read again well after the car's answer", ShortcutTiles.FOG_CHECK_MS in 1_000L..2_000L)
    }

    @Test fun onlyAClearOneFingerSlideDownPullsTheMenu() {
        val d = 1f
        assertTrue(app.mg4dash.ui.ShortcutsPanel.isPull(10f, 60f, d, 1))
        // A widget's swipe (sideways), even starting at the top: never
        assertEquals(false, app.mg4dash.ui.ShortcutsPanel.isPull(80f, 60f, d, 1))
        assertEquals(false, app.mg4dash.ui.ShortcutsPanel.isPull(10f, 20f, d, 1))   // too short
        assertEquals(false, app.mg4dash.ui.ShortcutsPanel.isPull(0f, 200f, d, 2))   // two fingers (MG4Link)
        // #38, "capricious": a shorter slide, a little slanted, is enough
        assertTrue(app.mg4dash.ui.ShortcutsPanel.isPull(18f, 30f, d, 1))
        // Going down from the band: the widget under it does not get the move; sideways or up it does
        assertTrue(app.mg4dash.ui.ShortcutsPanel.headingDown(3f, 12f, 8))
        assertFalse(app.mg4dash.ui.ShortcutsPanel.headingDown(30f, 12f, 8))
        assertFalse(app.mg4dash.ui.ShortcutsPanel.headingDown(0f, -20f, 8))
        assertTrue("taller band on MG4Dash's screens than the strip over the apps",
            app.mg4dash.ui.ShortcutsPanel.SCREEN_EDGE_PX > app.mg4dash.ui.ShortcutsPanel.EDGE_PX)
    }

    @Test fun climateHeatingOrCooling() {
        assertEquals(true, ShortcutTiles.coolingFor(true, 20f, 28f, null))     // A/C on, set point below outside: cooling
        assertEquals(false, ShortcutTiles.coolingFor(true, 22f, 9f, null))     // set point above outside: heating
        assertEquals(false, ShortcutTiles.coolingFor(false, 20f, 28f, null))   // A/C off: heating
        assertEquals(true, ShortcutTiles.coolingFor(true, 21.8f, 22f, true))   // within 0.5 °C: as before (no flicker)
        assertEquals(true, ShortcutTiles.coolingFor(true, 22f, null, null))    // no outside temperature: the A/C decides
    }

    @Test fun driveModeAndRegenCycles() {
        assertEquals(3, ShortcutTiles.nextDriveMode(2))
        assertEquals(4, ShortcutTiles.nextDriveMode(3))
        assertEquals(2, ShortcutTiles.nextDriveMode(4))
        assertEquals(3, ShortcutTiles.nextDriveMode(6))   // snow → normal
        assertEquals(3, ShortcutTiles.nextDriveMode(null))
        assertEquals(1, ShortcutTiles.nextRegen(0))
        assertEquals(0, ShortcutTiles.nextRegen(3))
        assertEquals(1, ShortcutTiles.nextRegen(6))       // one pedal → level 1
    }

    /** Heated seat tiles (#162): "Off" or "Level n", lit above 0, the car's level icon, a touch steps it down. */
    @Test fun heatedSeatTiles() {
        val off = ShortcutTiles.seat(ctx, 0)
        assertEquals(ctx.getString(R.string.sc_off), off.state)
        assertFalse(ShortcutTiles.lit(Tile.SEAT_HEAT_L, off))
        assertEquals(R.drawable.ic_seat_heat_0, ShortcutTiles.icon(Tile.SEAT_HEAT_L, off))
        val three = ShortcutTiles.seat(ctx, 3)
        assertEquals(ctx.getString(R.string.level_n, 3), three.state)
        assertTrue(ShortcutTiles.lit(Tile.SEAT_HEAT_R, three))
        assertEquals(R.drawable.ic_seat_heat_3, ShortcutTiles.icon(Tile.SEAT_HEAT_R, three))
        assertFalse("unread", ShortcutTiles.seat(ctx, null).available)
        assertEquals(listOf(3, 2, 1, 0), listOf(0, 3, 2, 1).map(ShortcutTiles::nextSeatHeat))
        var shown = off
        val seen = (1..4).map { shown = ShortcutTiles.flipped(ctx, Tile.SEAT_HEAT_L, shown)!!; shown.level }
        assertEquals(listOf(3, 2, 1, 0), seen)
        assertFalse("not in the default row", ShortcutTiles.DEFAULT.any { it == Tile.SEAT_HEAT_L || it == Tile.SEAT_HEAT_R })
        assertEquals(listOf(Tile.SEAT_HEAT_R, Tile.FOG), ShortcutTiles.order(listOf("seat_heat_r", "fog")))
    }

    /** Heating tiles only on equipped cars (#162): the home buttons' setting decides. */
    @Test fun heatingTilesOnEquippedCarsOnly() {
        prefs.heatedSeats = 2
        for (t in listOf(Tile.SEAT_HEAT_L, Tile.SEAT_HEAT_R, Tile.WHEEL_HEAT)) assertFalse(t.id, ShortcutTiles.read(ctx, t).available)
        prefs.heatedSeats = 1
        assertTrue(CarBridge.heatingShown(ctx))
    }

    /** Big Display and Cut Android Auto tiles are removed from dropdown & shortcuts, safely filtered from saved prefs, and cut AA is restored. */
    @Test fun removedBigAndAndroidAutoTilesAbsentAndFiltered() {
        assertFalse(Tile.values().any { it.id == "big" || it.id == "aa" })
        prefs.shortcutTiles = listOf("fog", "big", "aa", "esp")
        assertEquals(listOf(Tile.FOG, Tile.ESP), ShortcutTiles.chosen(prefs))
        prefs.raw.edit().putString("sc_100", "menu|big").putString("sc_101", "menu|aa").commit()
        assertEquals(app.mg4dash.shortcuts.Shortcuts.Slot.Empty, app.mg4dash.shortcuts.Shortcuts.get(prefs, 100))
        assertEquals(app.mg4dash.shortcuts.Shortcuts.Slot.Empty, app.mg4dash.shortcuts.Shortcuts.get(prefs, 101))
        // Panel builds cleanly in normal and edit mode with legacy saved ids
        val decor = FrameLayout(ctx)
        val panel = ShortcutsPanel.Panel(ctx, null, decor)
        fun views(v: View): Sequence<View> = sequence {
            yield(v); if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i)))
        }
        views(decor).first { it.isLongClickable }.performLongClick()
        assertTrue(panel.editMode)
        // Safety restore: a package previously disabled by ConnectionToggle is re-enabled and connectionOff cleared
        val pkg = ctx.packageName
        ctx.packageManager.setApplicationEnabledSetting(pkg, android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, 0)
        prefs.connectionOff = pkg
        assertTrue(app.mg4dash.system.ConnectionToggle.isOff(ctx, pkg))
        app.mg4dash.system.ConnectionToggle.restore(ctx)
        assertFalse(app.mg4dash.system.ConnectionToggle.isOff(ctx, pkg))
        assertEquals(null, prefs.connectionOff)
    }
}
