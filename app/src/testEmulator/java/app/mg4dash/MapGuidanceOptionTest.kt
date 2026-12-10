package app.mg4dash

import android.os.Looper
import android.view.View
import app.mg4dash.map.NavRepo
import app.mg4dash.system.Prefs
import app.mg4dash.ui.NavBanner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** The OpenStreetMap map's "Guidance panel" option (10/12, owner): on by default, off hides the panel, kept on restart. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class MapGuidanceOptionTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val route = NavRepo.Nav(300, 25, "Rue de Rivoli", 4, "Turn right", 2, null, null, 12400, 1260L, "17:42")

    @After fun noRoute() = NavRepo.setForTest(null)

    @Test fun onByDefault() = assertTrue(Prefs(ctx).mapGuidance)

    @Test fun theRule() {
        assertEquals(route, NavBanner.shown(route, mapShown = true, enabled = true))
        assertNull(NavBanner.shown(route, mapShown = true, enabled = false))
        assertNull(NavBanner.shown(route, mapShown = false, enabled = true))
        assertNull(NavBanner.shown(null, mapShown = true, enabled = true))
    }

    private fun banner(): View {
        ctx.getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE).edit()
            .putInt("home_style", 2).putBoolean("tutorial_shortcuts_seen", true).commit()
        NavRepo.setForTest(route)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        return MainActivity::class.java.getDeclaredField("navBanner").apply { isAccessible = true }.get(a) as View
    }

    @Test fun shownThenHiddenThenKeptHidden() {
        assertEquals("on by default: the panel shows the route", View.VISIBLE, banner().visibility)
        Prefs(ctx).mapGuidance = false
        assertEquals("off: no panel over the map", View.GONE, banner().visibility)
        // A new start reads the setting again
        assertEquals(false, Prefs(ctx).mapGuidance)
        Prefs(ctx).mapGuidance = true
        assertEquals("back on", View.VISIBLE, banner().visibility)
    }
}
