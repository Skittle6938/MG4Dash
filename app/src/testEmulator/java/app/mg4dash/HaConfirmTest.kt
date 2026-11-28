package app.mg4dash

import app.mg4dash.shortcuts.HaConfirmActivity
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.Prefs
import app.mg4dash.system.WheelShortcuts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        Shortcuts.setAsksFirst(prefs, garage.entityId, true)
        assertTrue(Shortcuts.asksFirst(prefs, garage.entityId))
        Shortcuts.runHa(app, garage)
        val started = shadowOf(app).nextStartedActivity
        assertEquals(HaConfirmActivity::class.java.name, started.component?.className)
        assertEquals("cover.garage", started.getStringExtra(HaConfirmActivity.EXTRA_ENTITY))
        assertEquals("Garage", started.getStringExtra(HaConfirmActivity.EXTRA_LABEL))
    }

    /** Its shortcut and wheel key say so. */
    @Test fun markedInTheShortcutLists() {
        Shortcuts.setAsksFirst(prefs, garage.entityId, true)
        val label = WheelShortcuts.label(app, garage.encode())
        assertTrue(label, label.endsWith(app.getString(R.string.ha_confirm_short)))
    }

    @Test fun otherCommandsGoAtOnce() {
        Shortcuts.setAsksFirst(prefs, garage.entityId, true)
        Shortcuts.setAsksFirst(prefs, garage.entityId, false)
        assertFalse(Shortcuts.asksFirst(prefs, garage.entityId))
        Shortcuts.runHa(app, Shortcuts.Slot.Ha("script.lights", "Lights"))
        assertNull(shadowOf(app).nextStartedActivity)
    }
}
