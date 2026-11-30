package app.mg4dash

import android.content.ComponentName
import android.os.Looper
import app.mg4dash.media.MediaHub
import app.mg4dash.media.MediaHub.Tap
import app.mg4dash.system.Prefs
import app.mg4dash.system.WebViewer
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Layout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** #36 (30/11): a touch on the media card opens what plays; MG4Dash's web app shows its page, never Radio Dash. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class MediaTapTest {
    private val radioApp = ComponentName("com.saicmotor.radio", "com.saicmotor.radio.Main")
    private val media = ComponentName("com.saicmotor.media", "com.saicmotor.media.Main")
    private val aa = ComponentName("com.allgo.app.androidauto", "com.allgo.app.androidauto.Main")
    private val spotify = ComponentName("com.spotify.music", "com.spotify.music.Main")

    @Test fun whatATouchOpens() {
        fun t(radio: Boolean, usb: Boolean, pkg: String?, owner: ComponentName?) = MediaHub.tapTarget(radio, usb, pkg, owner)
        assertEquals("web app", Tap.Web, t(false, false, WebViewer.PKG, null))
        assertEquals("radio", Tap.Open(radioApp), t(true, false, "com.saicmotor.radio", radioApp))
        assertEquals("radio, no app found: the radio still", Tap.Radio, t(true, false, null, null))
        assertEquals("USB", Tap.Open(media), t(false, true, null, media))
        assertEquals("USB without its app: nothing", Tap.Nothing, t(false, true, null, null))
        assertEquals("Bluetooth", Tap.Open(media), t(false, false, "com.android.bluetooth", media))
        assertEquals("Android Auto", Tap.Open(aa), t(false, false, "com.allgo.remoteui.mediabrowserservice", aa))
        assertEquals("an app with a launch intent", Tap.Open(spotify), t(false, false, "com.spotify.music", spotify))
        assertEquals("an app without one: nothing, not the radio", Tap.Nothing, t(false, false, "com.example.player", null))
        assertEquals("no source at all: the radio as before", Tap.Radio, t(false, false, null, null))
    }

    private fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }

    @Test fun theWebCardComesToTheFront() {
        val ctx = RuntimeEnvironment.getApplication()
        val layout = Layout.of(big = false).first { it.key == "full" }
        val prefs = Prefs(ctx)
        prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putString("home_layout", layout.key).commit()
        // tc: the map first, then the web app
        val d = HomeSlots.defaults(layout)
        val fills = layout.slots.associate { s ->
            s.id to if (s.id == "tc") HomeSlots.Fill.Cards(listOf(HomeSlots.Card.MAP, HomeSlots.Card.WEB))
                else when (val f = d.fill(s.id)) { is HomeSlots.Fill.Cards -> HomeSlots.Fill.Cards(f.cards - HomeSlots.Card.WEB); else -> f }
        }
        HomeSlots.save(prefs, HomeSlots.Config(layout, fills))
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get(); idle()
        fun shownIn(slot: String): Any? {
            val frames = MainActivity::class.java.getDeclaredField("frames").apply { isAccessible = true }.get(a) as Map<*, *>
            val f = frames[slot] ?: return null
            return f.javaClass.getMethod("getShown").invoke(f)
        }
        val before = shownIn("tc")
        a.showWebPage(); idle()
        assertEquals("was $before", HomeSlots.Card.WEB, shownIn("tc"))
        // Again: nothing changes
        a.showWebPage(); idle()
        assertEquals(HomeSlots.Card.WEB, shownIn("tc"))
    }
}
