package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Looper
import android.view.View
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Prefs
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.MediaStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** A station logo on the right of the media card and the connection bar placed on that card (#230). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class MediaLogoBarTest {
    /** A wide see-through logo (letters), as the one in #230. */
    private fun wideLogo(): Bitmap = Bitmap.createBitmap(398, 258, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b); val p = Paint(); p.color = 0xFFE00D1D.toInt()
        c.drawRect(0f, 0f, 120f, 258f, p); c.drawRect(140f, 0f, 260f, 40f, p); c.drawRect(180f, 0f, 220f, 258f, p); c.drawRect(278f, 0f, 318f, 258f, p); c.drawRect(278f, 218f, 398f, 258f, p)
    }

    private class Shown(val box: RectF, val bar: RectF?, val frame: View, val shot: Bitmap)

    /** Home in [layout] with the media in [slot], the bar there or not; the logo's box and the bar's, both in the logo's frame. */
    private fun home(layout: HomeSlots.Layout, slots: String, slot: String, bar: Boolean): Shown {
        val app = RuntimeEnvironment.getApplication()
        val prefs = Prefs(app)
        prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", 1)
            .putInt("home_style", 0).putString("home_layout", layout.key).putString("slots_${layout.key}", slots).commit()
        HomeSlots.setConnectionsChoice(prefs, layout, if (bar) slot else HomeSlots.CONN_NONE)
        val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>).value = MediaHub.NowPlaying(available = true,
            packageName = "com.saicmotor.radio", source = "Radio FM", title = "Radio Fictive", artist = "FM 98.20", radioText = "Le direct",
            playing = true, analog = true, art = wideLogo(), artLogo = true)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
        repeat(4) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        val ms = MainActivity::class.java.getDeclaredField("mediaStyle").apply { isAccessible = true }.get(a) as MediaStyle
        val row = MainActivity::class.java.getDeclaredField("connections").apply { isAccessible = true }.get(a) as View?
        val frame = (a.findViewById<View>(R.id.mediaTitle).parent as View).parent as View
        val fa = IntArray(2).also { frame.getLocationInWindow(it) }
        val barBox = row?.takeIf { it.parent != null && it.width > 0 }?.let { r ->
            val ra = IntArray(2).also { r.getLocationInWindow(it) }
            RectF((ra[0] - fa[0]).toFloat(), (ra[1] - fa[1]).toFloat(), (ra[0] - fa[0] + r.width).toFloat(), (ra[1] - fa[1] + r.height).toFloat())
        }
        val card = a.findViewById<View>(R.id.mediaCard)
        val ca = IntArray(2).also { card.getLocationInWindow(it) }
        // The card's place with the bar in it (the bar sits in the place, over the card)
        val shot = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        val place = Bitmap.createBitmap(shot, ca[0], ca[1], card.width, card.height)
        val out = Shown(RectF(ms.logoBox!!), barBox, frame, place)
        a.finish()
        return out
    }

    private val cases = listOf(
        Triple(HomeSlots.Layout.FULL, "tl=climate;tc=energy,consumption;tr=media;bl=power;bc=hourly,daily;br=trip,phone", "tr"),
        Triple(HomeSlots.Layout.MAP, "tl=hourly,daily;tc=energy,trip,power,phone;r=map,consumption,shortcuts;bl=climate;bc=media", "bc"),
    )

    @Test fun theLogoStartsBelowTheBarOnTheMediaCard() {
        for ((layout, slots, slot) in cases) {
            val free = home(layout, slots, slot, bar = false)
            val withBar = home(layout, slots, slot, bar = true)
            val bar = withBar.bar!!
            val tag = layout.key
            assertTrue("bar and logo share the right side ($tag)", bar.right > free.box.left && bar.left < free.box.right && bar.bottom > free.box.top)
            assertTrue("logo below the bar ($tag): ${withBar.box} / $bar", withBar.box.top >= bar.bottom)
            // Same margin to the right edge as to the bar, never past the card
            assertEquals("right margin = gap below the bar ($tag)", withBar.box.top - bar.bottom, withBar.frame.width - withBar.box.right, 4f)
            assertTrue("inside the card ($tag)", withBar.box.bottom <= withBar.frame.height)
            // Without the bar: as before, at the top right
            assertEquals("no bar: top unchanged ($tag)", free.box.top, free.frame.width - free.box.right, 1.5f)
        }
    }

    @Test fun barElsewhereLeavesTheLogoAlone() {
        val (layout, slots, _) = cases[0]
        val free = home(layout, slots, "tr", bar = false)
        val other = home(layout, slots, "tl", bar = true)
        assertEquals(free.box, other.box)
    }

    /** The media card with the bar and a wide logo, then without the bar (to compare). */
    @org.junit.experimental.categories.Category(Screenshot::class)
    @Test fun shots() {
        for ((layout, slots, slot) in cases) for (bar in listOf(true, false)) {
            val s = home(layout, slots, slot, bar)
            File(File("build/screenshots").apply { mkdirs() }, "media_logo_bar_${layout.key}_${if (bar) "bar" else "nobar"}.png").outputStream().use {
                s.shot.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }
}
