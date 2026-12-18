package app.mg4dash

import app.mg4dash.shortcuts.HaConfirmActivity
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.Prefs
import app.mg4dash.system.WheelPress
import app.mg4dash.system.WheelShortcuts
import app.mg4dash.system.WheelSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A Home Assistant command marked "ask first" opens its big confirmation window instead of being sent (28/11). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HaConfirmTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = Prefs(app).apply { raw.edit().clear().commit(); haUrl = "http://ha.test:8123"; haToken = "t" }
    private val garage = Shortcuts.Slot.Ha("cover.garage", "Garage")

    @Test fun markedCommandAsksFirst() {
        Shortcuts.runHa(app, garage.copy(ask = true))
        val started = shadowOf(app).nextStartedActivity
        assertEquals(HaConfirmActivity::class.java.name, started.component?.className)
        assertEquals("cover.garage", started.getStringExtra(HaConfirmActivity.EXTRA_ENTITY))
        assertEquals("Garage", started.getStringExtra(HaConfirmActivity.EXTRA_LABEL))
    }

    /** Its shortcut and wheel key say so. */
    @Test fun markedInTheShortcutLists() {
        val label = WheelShortcuts.label(app, garage.copy(ask = true).encode())
        assertTrue(label, label.endsWith(app.getString(R.string.ha_confirm_short)))
    }

    @Test fun otherCommandsGoAtOnce() {
        Shortcuts.runHa(app, garage.copy(ask = false))
        Shortcuts.runHa(app, Shortcuts.Slot.Ha("script.lights", "Lights"))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    /** 18/12: the same command asks on one shortcut and not on another, whichever is changed. */
    @Test fun eachShortcutItsOwn() {
        fun screen() = Shortcuts.asksFirst(prefs, Shortcuts.get(prefs, 100) as Shortcuts.Slot.Ha)
        fun star(p: WheelPress) = Shortcuts.asksFirst(prefs, Shortcuts.Slot.Ha.decode(WheelShortcuts.action(app, WheelSide.LEFT, p))!!)
        Shortcuts.set(prefs, 100, garage.copy(ask = false))
        WheelShortcuts.set(app, WheelSide.LEFT, WheelPress.DOUBLE, garage.copy(ask = true).encode())
        WheelShortcuts.set(app, WheelSide.LEFT, WheelPress.LONG, garage.copy(ask = false).encode())
        assertEquals(listOf(false, true, false), listOf(screen(), star(WheelPress.DOUBLE), star(WheelPress.LONG)))
        Shortcuts.set(prefs, 100, garage.copy(ask = true)); WheelShortcuts.set(app, WheelSide.LEFT, WheelPress.DOUBLE, garage.copy(ask = false).encode())
        assertEquals(listOf(true, false, false), listOf(screen(), star(WheelPress.DOUBLE), star(WheelPress.LONG)))
        assertEquals("Garage", (Shortcuts.get(prefs, 100) as Shortcuts.Slot.Ha).label)
    }

    /** Shortcuts kept before: as they were, until each is chosen again. */
    @Test fun theOldListIsStillFollowed() {
        prefs.raw.edit().putStringSet("ha_confirm", setOf(garage.entityId)).putString("sc_0", "ha|cover.garage|Garage")
            .putString("sc_1", "ha|cover.garage|Gar|age").putString("sc_2", "ha|script.lights|Lights").commit()
        fun asks(i: Int) = Shortcuts.asksFirst(prefs, Shortcuts.get(prefs, i) as Shortcuts.Slot.Ha)
        assertEquals(listOf(true, true, false), (0..2).map { asks(it) })
        Shortcuts.set(prefs, 0, garage.copy(ask = false))
        assertEquals(listOf(false, true, false), (0..2).map { asks(it) })
        assertEquals("Gar|age", (Shortcuts.get(prefs, 1) as Shortcuts.Slot.Ha).label)
    }
}
