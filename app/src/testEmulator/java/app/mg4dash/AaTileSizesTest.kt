package app.mg4dash

import android.os.Looper
import android.view.View
import app.mg4dash.system.Prefs
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Layout
import app.mg4dash.ui.ProjectionTileCard
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Every size the Android Auto card can have on the 1920 × 720 screen (29/11, for the tile contract with MG4Link):
 * the card alone in each place of each layout, Grand affichage's included, its surface measured in pixels. Written to
 * build/aa_tile_sizes.txt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class AaTileSizesTest {
    private fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }

    private fun find(v: View): ProjectionTileCard? = v as? ProjectionTileCard
        ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }

    @Test fun everyPlaceSize() {
        val ctx = RuntimeEnvironment.getApplication()
        val lines = mutableListOf<String>()
        for (big in listOf(false, true)) for (layout in Layout.of(big)) for (slot in layout.slots) {
            if (!HomeSlots.fits(HomeSlots.Card.AA, slot.size)) continue
            val prefs = Prefs(ctx)
            prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true)
                .putInt("home_style", if (big) Prefs.STYLE_BIG else 0)
                .putString(if (big) "home_layout_big" else "home_layout", layout.key).commit()
            val d = HomeSlots.defaults(layout)
            // The AA card alone in this place, taken out of the others
            val fills = layout.slots.associate { s ->
                s.id to if (s.id == slot.id) HomeSlots.Fill.Cards(listOf(HomeSlots.Card.AA))
                    else when (val f = d.fill(s.id)) { is HomeSlots.Fill.Cards -> HomeSlots.Fill.Cards(f.cards - HomeSlots.Card.AA); else -> f }
            }
            HomeSlots.save(prefs, HomeSlots.Config(layout, fills))
            val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
            idle()
            val card = find(ctl.get().window.decorView)
            val surface = (card as? android.view.ViewGroup)?.getChildAt(0)
            lines += "${if (big) "grand affichage" else "normal"} | ${layout.key} | ${slot.id} (${slot.size}) | " +
                (if (surface != null && surface.isShown) "${surface.width}x${surface.height}" else "not shown")
            ctl.pause().stop().destroy()
        }
        File("build").mkdirs()
        File("build/aa_tile_sizes.txt").writeText(lines.joinToString("\n"))
        assertTrue(lines.joinToString("\n"), lines.none { it.endsWith("not shown") })
    }
}
