package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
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

/** Edit mode: in every place, every widget and option can be reached (they scroll when the place is too short). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class EditModeReachTest {
    private fun scrolls(v: View, out: MutableList<ScrollView> = mutableListOf()): List<ScrollView> {
        if (v is ScrollView) out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) scrolls(v.getChildAt(i), out)
        return out
    }

    @Test fun everyOptionReachableInEveryPlace() {
        // The map and the web app ticked together in places of each size: the most options at once
        val specs = mapOf(
            Layout.FULL to "tl=climate;tc=map,web,consumption;tr=media;bl=energy;bc=hourly,daily;br=trip,power,phone",
            Layout.MAP_CENTER to "tl=hourly,daily;bl=climate;c=map,web;tr=media;br=energy,trip,power,phone",
            Layout.SQUARE_LEFT to "g=map,web,shortcuts;tr=climate;br=energy,trip,power,phone,hourly,daily",
            Layout.BAND_TOP to "w=map,web;tr=climate;bl=energy;bc=hourly,daily;br=trip,power,phone",
        )
        val sp = RuntimeEnvironment.getApplication().getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE)
        for ((layout, spec) in specs) {
            sp.edit().clear().putBoolean("vertical_dock", true).putString("home_layout", layout.key).putString("slots_" + layout.key, spec).commit()
            val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
            val act = ctl.get()
            repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            act.editCards()
            repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            val list = scrolls(act.window.decorView)
            assertTrue("${layout.key}: a scroll area per place", list.size >= layout.slots.size)
            list.forEach { s ->
                val content = s.getChildAt(0)
                s.scrollTo(0, content.height)
                // The end of the options is in sight once scrolled
                assertTrue("${layout.key}: options reachable (${content.height} in ${s.height}, scrolled ${s.scrollY})",
                    content.height <= s.height || s.scrollY + s.height >= content.height - 1)
                assertTrue("${layout.key}: its bar shown when it scrolls", content.height <= s.height || s.isVerticalScrollBarEnabled)
            }
            ctl.pause().stop().destroy()
        }
    }

    /** The home key closes the edit mode as Done does (29/11); an intent that opens it does not. */
    @Test fun homeKeyClosesIt() {
        val sp = RuntimeEnvironment.getApplication().getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE)
        sp.edit().clear().putBoolean("vertical_dock", true).putString("home_layout", Layout.FULL.key).commit()
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val act = ctl.get()
        fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        idle(); act.editCards(); idle()
        assertTrue("open", app.mg4dash.ui.CardsEditor.isOpen(act))
        ctl.newIntent(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)); idle()
        assertTrue("closed by the home key", !app.mg4dash.ui.CardsEditor.isOpen(act))
        ctl.newIntent(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
            .putExtra(app.mg4dash.ui.CardsEditor.EXTRA_EDIT, true)); idle()
        assertTrue("opened by its intent", app.mg4dash.ui.CardsEditor.isOpen(act))
        ctl.pause().stop().destroy()
    }

    /** Grand affichage: the same in its seven layouts, enlarged (shorter places, every card offered everywhere). */
    @Test fun everyOptionReachableInEveryBigPlace() {
        val sp = RuntimeEnvironment.getApplication().getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE)
        for (layout in Layout.of(big = true)) {
            // The map and the web app ticked with the defaults: the most options at once
            val spec = app.mg4dash.ui.HomeSlots.defaults(layout).let { d ->
                val first = layout.slots.first { d.fill(it.id) is app.mg4dash.ui.HomeSlots.Fill.Cards }.id
                val cards = (d.cards(first) + listOf(app.mg4dash.ui.HomeSlots.Card.MAP, app.mg4dash.ui.HomeSlots.Card.WEB)).distinct()
                layout.slots.joinToString(";") { s -> s.id + "=" + when {
                    s.id == first -> cards.joinToString(",") { it.id }
                    d.fill(s.id) is app.mg4dash.ui.HomeSlots.Fill.Media -> "media"
                    else -> d.cards(s.id).filter { it !in cards }.joinToString(",") { it.id }
                } }
            }
            sp.edit().clear().putBoolean("vertical_dock", true).putInt("home_style", app.mg4dash.system.Prefs.STYLE_BIG)
                .putString("home_layout_big", layout.key).putString("slots_" + layout.key, spec).commit()
            val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
            val act = ctl.get()
            repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            act.editCards()
            repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            val list = scrolls(act.window.decorView)
            assertTrue("${layout.key}: a scroll area per place", list.size >= layout.slots.size)
            list.forEach { s ->
                val content = s.getChildAt(0)
                s.scrollTo(0, content.height)
                assertTrue("${layout.key}: options reachable (${content.height} in ${s.height}, scrolled ${s.scrollY})",
                    content.height <= s.height || s.scrollY + s.height >= content.height - 1)
                assertTrue("${layout.key}: its bar shown when it scrolls", content.height <= s.height || s.isVerticalScrollBarEnabled)
            }
            ctl.pause().stop().destroy()
        }
    }
}
