package app.mg4dash

import app.mg4dash.system.Prefs
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.HomeSlots.Layout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** the owner 12/12: the trip card ("Energy use") out of a new install's home and Cards offered; updated installs keep it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr")
class TripDefaultTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)

    @Before fun clear() { prefs.raw.edit().clear().commit() }

    private fun install(updated: Boolean) { prefs.raw.edit().putBoolean("trip_default", updated).commit() }

    @Test fun newInstallWithoutIt() {
        install(updated = false)
        Layout.entries.forEach { l ->
            assertFalse("${l.key}: no trip card by default", Card.TRIP in HomeSlots.load(prefs, l, HomeSlots.switchedOff(prefs)).placed())
            HomeSlots.reset(prefs, l)
            assertFalse("${l.key}: nor after Default", Card.TRIP in HomeSlots.load(prefs, l).placed())
        }
        assertTrue("unticked in Cards offered", "trip" in prefs.cardsOff)
    }

    @Test fun updatedInstallKeepsIt() {
        install(updated = true)
        assertTrue(Card.TRIP in HomeSlots.load(prefs, Layout.FULL).placed())
        assertTrue(Card.TRIP in HomeSlots.load(prefs, Layout.MAP).placed())
        assertTrue("still ticked", prefs.cardsOff.isEmpty())
    }

    @Test fun aConfiguredHomeUnchanged() {
        install(updated = false)
        prefs.raw.edit().putString("slots_full", "tl=climate;tc=map;tr=media;bl=energy;bc=hourly;br=trip,power").commit()
        prefs.cardsOff = emptySet()
        assertTrue("a stored home keeps it", Card.TRIP in HomeSlots.load(prefs, Layout.FULL).placed())
    }

    @Test fun decidedOnce() {
        val first = prefs.tripByDefault
        assertEquals(first, Prefs(ctx).tripByDefault)
        assertTrue(prefs.raw.contains("trip_default"))
    }

    @Test fun newName() {
        assertEquals("Bilan conso", ctx.getString(R.string.wc_trip))
    }
}
