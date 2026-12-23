package app.mg4dash

import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.system.SettingsBackup
import app.mg4dash.ui.HomeSlots.Card
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The map card rests and wakes as the web app and the apps (14/11): no more two fingers to move it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MapWakeTest {
    @Test fun theMapWaitsForATouchLikeTheWebApp() {
        assertTrue("web app", MainActivity.restsUntilTouched(Card.WEB))
        assertTrue("map or app of the App card", MainActivity.restsUntilTouched(Card.MAP))
        Card.values().filter { it != Card.WEB && it != Card.MAP }.forEach {
            assertFalse("$it: swiped and touched at once", MainActivity.restsUntilTouched(it))
        }
        assertFalse(MainActivity.restsUntilTouched(null))
    }

    @Test fun directTouchSkipsRestAndFollowsProfilesAndBackup() {
        assertFalse("map direct", MainActivity.restsUntilTouched(Card.MAP, direct = true))
        assertFalse("web direct", MainActivity.restsUntilTouched(Card.WEB, direct = true))
        val c = RuntimeEnvironment.getApplication()
        assertFalse("map default off", Prefs(c).mapDirectTouch)
        assertFalse("web default off", Prefs(c).webDirectTouch)
        for (key in listOf("map_direct_touch", "web_direct_touch")) {
            assertTrue("$key is personal", Profiles.isPersonal(key))
            assertTrue("$key in backup", SettingsBackup.inScope(key, SettingsBackup.Options()))
        }
    }
}
