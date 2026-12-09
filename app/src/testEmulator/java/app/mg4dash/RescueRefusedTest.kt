package app.mg4dash

import app.mg4dash.system.Rescue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 1.9.1 review: Replace (or back to MG4Dash) waits for its rescue, but a rescue that cannot be installed must not keep
 * MG4Dash off for good: refused 3 times over at least 10 minutes, the driver may go on, warned.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RescueRefusedTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test fun theRule() {
        val t = 1_800_000_000_000L
        assertFalse("too few", Rescue.withoutRescueAllowed(2, t, t + 60 * 60_000))
        assertFalse("too soon", Rescue.withoutRescueAllowed(5, t, t + 9 * 60_000))
        assertTrue(Rescue.withoutRescueAllowed(3, t, t + 10 * 60_000))
        assertFalse("never refused", Rescue.withoutRescueAllowed(3, 0, t))
    }

    @Test fun refusalsCountedThenForgotten() {
        val t = 1_800_000_000_000L
        assertFalse(Rescue.refused(ctx, t))
        assertFalse(Rescue.refused(ctx, t + 60_000))
        assertFalse("third, but within 10 min", Rescue.refused(ctx, t + 5 * 60_000))
        assertTrue("fourth, 10 min after the first", Rescue.refused(ctx, t + 10 * 60_000))
        Rescue.refusalsDone(ctx)
        assertFalse("started again", Rescue.refused(ctx, t + 11 * 60_000))
    }

    @Test fun theRefusalSaysWhyTheInstallFailed() {
        val wait = ctx.getString(R.string.st_replace_wait_rescue)
        Rescue.refusalsDone(ctx)
        assertEquals(wait, Rescue.refusalText(ctx))
        assertNull(Rescue.installError(ctx))
        app.mg4dash.system.Prefs(ctx).raw.edit().putString("rescue_install_error", "INSTALL_FAILED_INSUFFICIENT_STORAGE").commit()
        assertTrue(Rescue.refusalText(ctx).startsWith(wait))
        assertTrue(Rescue.refusalText(ctx).contains("INSUFFICIENT_STORAGE"))
        Rescue.refusalsDone(ctx)
        assertNull(Rescue.installError(ctx))
    }

    /** Review 09/12: an install that succeeds clears the earlier failure's reason. */
    @Test fun aSuccessfulInstallForgetsTheError() {
        app.mg4dash.system.Prefs(ctx).raw.edit().putString("rescue_install_error", "INSTALL_FAILED_INSUFFICIENT_STORAGE").commit()
        Rescue.Result().onReceive(ctx, android.content.Intent().putExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, android.content.pm.PackageInstaller.STATUS_SUCCESS))
        assertNull(Rescue.installError(ctx))
    }

    @Test fun aFailedInstallKeepsItsReason() {
        Rescue.refusalsDone(ctx)
        Rescue.Result().onReceive(ctx, android.content.Intent().putExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, android.content.pm.PackageInstaller.STATUS_FAILURE)
            .putExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE, "INSTALL_FAILED_INSUFFICIENT_STORAGE"))
        assertTrue(Rescue.installError(ctx)!!.contains("INSUFFICIENT_STORAGE"))
        Rescue.refusalsDone(ctx)
    }
}
