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
        // Not marked before the profile is applied: MG4Dash restarted while waiting tries again (05/12)
        assertTrue("still to apply", Profiles.newBoot(ctx, 41))
        Profiles.markBoot(ctx, 41)
        assertFalse("MG4Dash restarted in the same boot", Profiles.newBoot(ctx, 41))
        assertTrue("the car started again", Profiles.newBoot(ctx, 42))
        assertFalse("counter unknown", Profiles.newBoot(ctx, null))
    }

    private fun bootCount(n: Int) = android.provider.Settings.Global.putInt(ctx.contentResolver, android.provider.Settings.Global.BOOT_COUNT, n)
    private val looper get() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())

    /** 05/12, owner: applied before the car link was up, the driving mode was lost. Now it waits for the link. */
    @Test fun waitsForTheCarLinkThenApplies() {
        Profiles.list(ctx)
        val (b, _) = Profiles.create(ctx, "Start", fromCurrent = true)
        Profiles.setStartChoice(ctx, b!!.id)
        Profiles.manualThisStart = false
        bootCount(500)
        var ready = false
        Profiles.applyAtStart(ctx, { ready })
        looper.idleFor(java.time.Duration.ofSeconds(5))
        assertTrue("waiting: a phone comes after it", Profiles.startPending)
        assertFalse("not applied yet", Profiles.current(ctx).id == b.id)
        assertTrue("not marked while waiting", Profiles.newBoot(ctx, 500))
        ready = true
        looper.idleFor(java.time.Duration.ofMillis(300))
        assertFalse(Profiles.startPending)
        assertEquals(b.id, Profiles.current(ctx).id)
        assertFalse("marked once applied", Profiles.newBoot(ctx, 500))
        // MG4Dash restarted in the same start: nothing again
        Profiles.applyAtStart(ctx, { true }); looper.idle()
        assertFalse(Profiles.startPending)
    }

    @Test fun appliedAnywayAfterAMinute() {
        Profiles.list(ctx)
        val (b, _) = Profiles.create(ctx, "Late", fromCurrent = true)
        Profiles.setStartChoice(ctx, b!!.id)
        Profiles.manualThisStart = false
        bootCount(600)
        Profiles.applyAtStart(ctx, { false })
        looper.idleFor(java.time.Duration.ofSeconds(59))
        assertTrue(Profiles.startPending)
        looper.idleFor(java.time.Duration.ofSeconds(2))
        assertFalse(Profiles.startPending)
        assertEquals(b.id, Profiles.current(ctx).id)
        assertFalse(Profiles.newBoot(ctx, 600))
    }

    /** A profile chosen by hand while waiting (a star): that choice stays, the start profile is skipped. */
    @Test fun choiceByHandWhileWaitingStays() {
        Profiles.list(ctx)
        val (b, _) = Profiles.create(ctx, "Start2", fromCurrent = true)
        val (h, _) = Profiles.create(ctx, "Hand", fromCurrent = true)
        Profiles.setStartChoice(ctx, b!!.id)
        Profiles.manualThisStart = false
        bootCount(700)
        var ready = false
        Profiles.applyAtStart(ctx, { ready })
        looper.idleFor(java.time.Duration.ofSeconds(3))
        Profiles.switchTo(ctx, h!!.id, "menu")
        ready = true
        looper.idleFor(java.time.Duration.ofMillis(300))
        assertEquals(h.id, Profiles.current(ctx).id)
        assertFalse(Profiles.startPending)
    }

    /** The phone connecting while the start profile waits: its check waits too, then a phone of another profile wins. */
    @Test fun phoneConnectingWhileWaiting() {
        Profiles.list(ctx)
        val (b, _) = Profiles.create(ctx, "Start3", fromCurrent = true)
        val (p, _) = Profiles.create(ctx, "Phone3", fromCurrent = true)
        Profiles.setPhone(ctx, p!!.id, "AA:BB:CC:DD:EE:01", enabled = true)
        Profiles.setStartChoice(ctx, b!!.id)
        Profiles.manualThisStart = false
        bootCount(800)
        var ready = false
        Profiles.applyAtStart(ctx, { ready })
        looper.idleFor(java.time.Duration.ofSeconds(2))
        // During the wait: the phone's check steps aside (no profile switched, not decided)
        PhoneProfile.check(ctx, "Bluetooth")
        assertFalse(Profiles.current(ctx).id == p.id)
        ready = true
        looper.idleFor(java.time.Duration.ofMillis(300))
        assertEquals(b.id, Profiles.current(ctx).id)
        // Then the phone of another profile still wins
        assertEquals(p.id, PhoneProfile.choose(Profiles.list(ctx), Profiles.current(ctx).id, listOf("AA:BB:CC:DD:EE:01"), Profiles.manualThisStart, decided = false))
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
