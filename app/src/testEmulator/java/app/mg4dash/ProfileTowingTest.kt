package app.mg4dash

import android.content.Context
import app.mg4dash.car.TowingMode
import app.mg4dash.system.PresetField
import app.mg4dash.system.ProfileCategory
import app.mg4dash.system.ProfileVehicle
import app.mg4dash.system.Profiles
import app.mg4dash.system.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Profiles and towing mode (#214): while it is on, or not read yet, the lane keeping mode and the collision warning
 * it writes are held with their own settings; every other aid applies. Turned off from the tile, the current
 * profile's are sent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-land")
class ProfileTowingTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val sent = mutableListOf<Pair<PresetField, Int>>()

    @Before fun clean() {
        c.getSharedPreferences(Profiles.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        Prefs(c).raw.edit().clear().commit()
        Profiles.list(c)
        ProfileVehicle.sendHook = { f, v -> sent += f to v; false }
        ProfileVehicle.TOWING_GAP_MS = 0
    }

    @After fun forget() { TowingMode.setForTest(null); ProfileVehicle.sendHook = null; ProfileVehicle.TOWING_GAP_MS = 500 }

    @Test fun heldWhileTowingOrUnread() {
        for (f in ProfileVehicle.TOWING_HELD) {
            assertFalse("$f while towing", ProfileVehicle.applies(f, towing = true))
            assertFalse("$f towing not read yet", ProfileVehicle.applies(f, towing = null))
            assertTrue("$f without towing", ProfileVehicle.applies(f, towing = false))
        }
        for (f in PresetField.values().filter { it !in ProfileVehicle.TOWING_HELD }) assertTrue("$f always", ProfileVehicle.applies(f, towing = true))
        assertEquals(setOf(PresetField.CRUISE, PresetField.LANE, PresetField.FCW), ProfileVehicle.TOWING_CUT)
    }

    @Test fun towingReadFromTheCar() {
        TowingMode.setForTest(0, rda = false)
        TowingMode.stateForTest = true; assertEquals(true, ProfileVehicle.towingNow())
        TowingMode.stateForTest = false; assertEquals(false, ProfileVehicle.towingNow())
        TowingMode.setForTest(1); TowingMode.stateForTest = true
        assertEquals("not offered on this car: off", false, ProfileVehicle.towingNow())
    }

    @Test fun towingUnreadIsWaitedForUnlessTheCarLacksIt() {
        assertNull("list unknown yet: waited for", ProfileVehicle.unread(null))
        assertNull("listed, not read yet: waited for", ProfileVehicle.unread(true))
        assertEquals("not on this car: off", false, ProfileVehicle.unread(false))
    }

    private fun profile(values: Map<PresetField, Int>): String {
        val id = Profiles.create(c, "Remorque", false).first!!.id
        Profiles.enable(c, id, ProfileCategory.AIDS, true)
        Profiles.saveValues(c, id, ProfileCategory.AIDS, values)
        return id
    }

    @Test fun profileAidsSentInOrderWhenTowingEnds() {
        val id = profile(mapOf(PresetField.FCW to 2, PresetField.LANE to 3, PresetField.SIGNS to 1, PresetField.FCW_SENSITIVITY to 1))
        ProfileVehicle.sendTowingAids(c, id) { true }
        val fields = sent.map { it.first }
        assertTrue("$fields", PresetField.LANE in fields && PresetField.FCW in fields)
        assertTrue("lane mode first, warning before its sensitivity: $fields", fields.indexOf(PresetField.LANE) < fields.indexOf(PresetField.FCW) &&
            fields.indexOf(PresetField.FCW) < fields.indexOf(PresetField.FCW_SENSITIVITY))
        assertFalse("only the held aids: $fields", PresetField.SIGNS in fields)
    }

    @Test fun settingsOfAnAidOffNotSent() {
        val id = profile(mapOf(PresetField.FCW to 0, PresetField.FCW_SENSITIVITY to 1))
        ProfileVehicle.sendTowingAids(c, id) { true }
        assertEquals(listOf(PresetField.FCW to 0), sent)
    }

    @Test fun nothingOnceTheProfileIsNoLongerCurrent() {
        val id = profile(mapOf(PresetField.LANE to 3))
        ProfileVehicle.sendTowingAids(c, id) { false }
        assertTrue(sent.isEmpty())
    }

    @Test fun startWaitForTheReading() {
        fun run(reads: List<Boolean?>, still: Boolean = true): Pair<Boolean, Int> {
            var i = 0; var slept = 0
            val r = ProfileVehicle.awaitTowing({ reads.getOrElse(i++) { null } }, { still }, waitMs = 6, stepMs = 2) { slept++ }
            return r to slept
        }
        assertEquals("read off after a while: sent", true to 2, run(listOf(null, null, false)))
        assertEquals("read on: kept for the tile", false to 1, run(listOf(null, true)))
        assertEquals("never read: sent at the end of the wait, as before", true to 3, run(emptyList()))
        assertEquals("profile no longer current: nothing", false to 0, run(listOf(false), still = false))
    }
}
