package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Prefs
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Layout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * The media card on the radio (29/11, owner), in every place that can hold it, in every layout, Grand affichage's
 * included: either the frequency under the RDS name is shown and nothing is cut, or it is hidden and it would not have
 * fitted. The normal medium, tall, large and wide places show it, as in 1.8.1-beta3.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class MediaRadioFitTest {
    private val radio = MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "FM",
        title = "RADIO NOVA", artist = "FM 101.50", playing = true, analog = true,
        radioText = "Nova Classics : Massive Attack, Unfinished Sympathy, le grand mix du dimanche")

    private fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }

    private fun bottom(v: View) = IntArray(2).also { v.getLocationInWindow(it) }[1] + v.height
    private fun top(v: View) = IntArray(2).also { v.getLocationInWindow(it) }[1]

    private fun shown(v: View): List<View> = if (!v.isShown || v.width == 0 || v.height == 0) emptyList()
        else listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { shown(v.getChildAt(it)) } else emptyList()

    private val seen = mutableListOf<String>()

    private fun check(layout: Layout, big: Boolean): List<String> {
        val bad = mutableListOf<String>()
        val ctx = RuntimeEnvironment.getApplication()
        for (slot in layout.slots.filter { HomeSlots.mediaFits(it.size) }) {
            val prefs = Prefs(ctx)
            prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true)
                .putInt("home_style", if (big) Prefs.STYLE_BIG else 0)
                .putString(if (big) "home_layout_big" else "home_layout", layout.key).commit()
            val cfg = HomeSlots.setKind(HomeSlots.defaults(layout), slot.id, HomeSlots.Kind.MEDIA).config
            HomeSlots.save(prefs, cfg)
            val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
            val act = ctl.get()
            idle()
            MainActivity::class.java.getDeclaredMethod("renderMedia", MediaHub.NowPlaying::class.java).apply { isAccessible = true }.invoke(act, radio)
            idle()
            val card = act.findViewById<View>(R.id.mediaCard)
            if (!card.isShown) { ctl.pause().stop().destroy(); continue }
            // Every control in sight in full: the play button, previous and next never cut by the place's edge
            for (id in listOf(R.id.mediaPlay, R.id.mediaPrev, R.id.mediaNext)) {
                val v = act.findViewById<View>(id)
                val r = android.graphics.Rect()
                val seen = v.getGlobalVisibleRect(r)
                if (!seen || r.height() < v.height - 1) bad += "${layout.key}/${slot.id}${if (big) " (big)" else ""}: ${act.resources.getResourceEntryName(id)} cut (${r.height()} of ${v.height} px)"
            }
            val name = "${layout.key}/${slot.id}${if (big) " (big)" else ""} ${slot.size}"
            val artist = act.findViewById<android.widget.TextView>(R.id.mediaArtist)
            val column = artist.parent as ViewGroup
            if (artist.isShown) {
                seen += "$name: frequency shown"
            } else {
                // Hidden: what still shows plus the frequency line is more than the column's room
                artist.visibility = View.VISIBLE
                artist.measure(View.MeasureSpec.makeMeasureSpec(column.width - column.paddingLeft - column.paddingRight, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
                artist.visibility = View.GONE
                var need = column.paddingTop + column.paddingBottom + artist.measuredHeight
                for (i in 0 until column.childCount) {
                    val v = column.getChildAt(i)
                    val lp = v.layoutParams as android.widget.LinearLayout.LayoutParams
                    if (v.visibility != View.GONE && lp.weight == 0f) need += v.height + lp.topMargin + lp.bottomMargin
                }
                if (need <= column.height) bad += "$name: frequency hidden though it fits ($need of ${column.height} px)"
                seen += "$name: frequency hidden ($need px needed, ${column.height} px of room)"
            }
            if (!big && slot.size != HomeSlots.Size.SMALL && !artist.isShown) bad += "$name: the frequency must show here, as in beta3"
            ctl.pause().stop().destroy()
        }
        return bad
    }

    @Test fun radioFitsEveryPlace() {
        val bad = Layout.of(big = false).flatMap { check(it, false) }
        println(seen.joinToString("\n"))
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun radioFitsEveryBigPlace() {
        val bad = Layout.of(big = true).flatMap { check(it, true) }
        println(seen.joinToString("\n"))
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @org.junit.experimental.categories.Category(Screenshot::class)
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun shotBigRight() {
        val ctx = RuntimeEnvironment.getApplication()
        for ((layout, id) in listOf(Layout.of(big = true).first { it.key == "big_right" } to "tl", Layout.of(big = true).first { it.key == "big_right" } to "bl")) {
            val prefs = Prefs(ctx)
            prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("home_style", Prefs.STYLE_BIG).putString("home_layout_big", layout.key).commit()
            HomeSlots.save(prefs, HomeSlots.setKind(HomeSlots.defaults(layout), id, HomeSlots.Kind.MEDIA).config)
            val ctl = Robolectric.buildActivity(MainActivity::class.java).setup(); val act = ctl.get(); idle()
            MainActivity::class.java.getDeclaredMethod("renderMedia", MediaHub.NowPlaying::class.java).apply { isAccessible = true }.invoke(act, radio); idle()
            val root = act.window.decorView
            val bmp = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888).also { root.draw(android.graphics.Canvas(it)) }
            java.io.File(java.io.File("build/screenshots").apply { mkdirs() }, "radio_big_right_$id.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            ctl.pause().stop().destroy()
        }
    }
}
