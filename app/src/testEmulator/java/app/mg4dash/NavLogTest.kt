package app.mg4dash

import android.content.Context
import app.mg4dash.map.NavRepo
import app.mg4dash.system.Prefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #111: the roundabouts' log is written only in the diagnostic mode. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class NavLogTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()

    @Test fun onlyInTheDiagnosticMode() {
        assertFalse(NavRepo.logged(ctx))
        Prefs(ctx).raw.edit().putBoolean("diag_mode", true).commit()
        assertTrue(NavRepo.logged(ctx))
        Prefs(ctx).raw.edit().putBoolean("diag_mode", false).commit()
        assertFalse(NavRepo.logged(ctx))
    }
}
