package app.mg4dash

import app.mg4dash.system.PhoneProfile
import app.mg4dash.system.Profiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The profile applied at the car's start (#169): the last used by default, none, or one chosen; a phone still switches. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StartProfileTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test fun choicesAndDefault() {
        Profiles.list(ctx)
        assertEquals(Profiles.START_LAST, Profiles.startChoice(ctx))
        val (b, _) = Profiles.create(ctx, "Bea", fromCurrent = true)
        val list = Profiles.list(ctx); val current = Profiles.current(ctx).id
        assertEquals(current, Profiles.startTarget(Profiles.START_LAST, list, current))
        assertNull(Profiles.startTarget(Profiles.START_NONE, list, current))
        assertEquals(b!!.id, Profiles.startTarget(b.id, list, current))
        Profiles.setStartChoice(ctx, b.id)
        assertEquals(b.id, Profiles.startChoice(ctx))
    }

    @Test fun deletedProfileBackToLastUsed() {
        Profiles.list(ctx)
        val (b, _) = Profiles.create(ctx, "Theo", fromCurrent = true)
        Profiles.setStartChoice(ctx, b!!.id)
        Profiles.delete(ctx, b.id)
        assertEquals(Profiles.START_LAST, Profiles.startChoice(ctx))
        // A stored id of a profile no longer there: the last used too
        val current = Profiles.current(ctx).id
        assertEquals(current, Profiles.startTarget("gone", Profiles.list(ctx), current))
    }

    @Test fun onlyAtANewStartOfTheCar() {
        assertTrue("first boot seen", Profiles.newBoot(ctx, 41))
        assertFalse("MG4Dash restarted in the same boot", Profiles.newBoot(ctx, 41))
        assertTrue("the car started again", Profiles.newBoot(ctx, 42))
        assertFalse("counter unknown", Profiles.newBoot(ctx, null))
    }

    @Test fun phoneStillWinsAfterTheStartProfile() {
        Profiles.list(ctx)
        val (b, _) = Profiles.create(ctx, "Phone", fromCurrent = true)
        Profiles.setPhone(ctx, b!!.id, "AA:BB:CC:DD:EE:FF", enabled = true)
        Profiles.manualThisStart = false
        Profiles.switchTo(ctx, Profiles.current(ctx).id, Profiles.START)
        assertFalse("the start's profile is not a choice by hand", Profiles.manualThisStart)
        assertEquals(b.id, PhoneProfile.choose(Profiles.list(ctx), Profiles.current(ctx).id, listOf("AA:BB:CC:DD:EE:FF"), Profiles.manualThisStart, decided = false))
    }
}
