package app.mg4dash

import android.os.Looper
import android.view.View
import app.mg4dash.map.NavRepo
import app.mg4dash.ui.NavCard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** Maps' stops on the guidance card (13/12): MG4Link's "route_stops" contract, and what each place shows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class NavStopsTest {
    /** The contract's own example (MG4Link, NAVIGATION_UPDATE extra "route_stops"). */
    private val example = """{"v":1,"stops":[{"leg_meters":120000,"leg_seconds":4200,"arrival_percent":12,"destination":false,"name":"Aire A","address":"A6, km 100","charge":{"departure_percent":70,"charge_seconds":1500,"max_power_kw":150}},{"leg_meters":90000,"leg_seconds":3300,"arrival_percent":20,"destination":true,"name":"Lieu B","address":"Rue C"}]}"""

    @After fun clock() { NavCard.clock = { System.currentTimeMillis() } }

    @Test fun theContractsExample() {
        val s = NavRepo.parseStops(example)
        assertEquals(2, s.size)
        assertEquals(NavRepo.Stop(120000, 4200, 12, false, "Aire A", "A6, km 100", NavRepo.Charge(70, 1500, 150)), s[0])
        assertEquals(NavRepo.Stop(90000, 3300, 20, true, "Lieu B", "Rue C", null), s[1])
    }

    @Test fun missingFieldsAndOtherVersions() {
        val s = NavRepo.parseStops("""{"v":1,"stops":[{"destination":true},{"leg_meters":-5,"arrival_percent":140,"name":" ","charge":{}}]}""")
        assertEquals(NavRepo.Stop(null, null, null, true, null, null, null), s[0])
        assertEquals(NavRepo.Stop(null, null, null, false, null, null, NavRepo.Charge(null, null, null)), s[1])
        assertTrue("blank: today's card", NavRepo.parseStops("").isEmpty())
        assertTrue(NavRepo.parseStops(null).isEmpty())
        assertTrue("another version", NavRepo.parseStops("""{"v":2,"stops":[{"destination":true}]}""").isEmpty())
        assertTrue("unreadable", NavRepo.parseStops("{stops").isEmpty())
    }

    @Test fun fromTheBroadcast() {
        val b = android.os.Bundle().apply { putInt("distance_meters", 450); putString("route_stops", example) }
        assertEquals(2, NavRepo.fromExtras(b).stops.size)
        assertTrue(NavRepo.fromExtras(android.os.Bundle()).stops.isEmpty())
    }

    @Test fun whichStops() {
        val l = listOf("c1", "c2", "c3", "d")
        assertEquals(listOf("c1"), NavCard.pick(l, 0) { it == "d" })
        assertEquals(listOf("d"), NavCard.pick(listOf("d"), 0) { it == "d" })
        assertEquals(listOf("c1", "d"), NavCard.pick(l, 2) { it == "d" })
        assertEquals(l, NavCard.pick(l, Int.MAX_VALUE) { it == "d" })
        assertEquals(listOf("c1", "d"), NavCard.pick(listOf("c1", "d"), 2) { it == "d" })
    }

    private val nav = NavRepo.Nav(450, 40, "Avenue de la République", NavRepo.Turn.ROUNDABOUT, "", 2, 2, 180, 312000, 13500L, "17:42")
    private val four = listOf(
        NavRepo.Stop(120000, 4200, 18, false, "Aire Nord", null, NavRepo.Charge(70, 1500, 150)),
        NavRepo.Stop(98000, 3300, 24, false, "Aire Plateau", null, NavRepo.Charge(65, 1320, 150)),
        NavRepo.Stop(105000, 3600, 22, false, "Aire Vallée", null, NavRepo.Charge(60, 1200, 120)),
        NavRepo.Stop(87000, 3000, 31, true, null, null, null))

    private fun texts(form: NavCard.Form, w: Int, h: Int, stops: List<NavRepo.Stop>): Pair<List<String>, NavCard> {
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
        val card = NavCard(act).apply { this.form = form; show(nav, 31, stops) }
        card.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        card.layout(0, 0, w, h)
        val out = ArrayList<String>()
        fun walk(v: View, top: Int) {
            if (v.visibility != View.VISIBLE) return
            if (v is android.widget.TextView) { out += v.text.toString(); assertTrue("${v.text} below the card", top + v.bottom <= h) }
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), top + v.top)
        }
        walk(card, 0)
        return out to card
    }

    @Test fun eachPlace() {
        NavCard.clock = { java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 13); set(java.util.Calendar.MINUTE, 57) }.timeInMillis }
        val (tall, tc) = texts(NavCard.Form.TALL, 595, 696, four)
        assertTrue(tall.containsAll(listOf("Aire Nord", "Aire Plateau", "Aire Vallée", "Destination")))
        assertFalse("every stop shown: nothing to open", tc.isClickable)

        val (medium, mc) = texts(NavCard.Form.MEDIUM, 594, 410, four)
        assertTrue(medium.containsAll(listOf("450 m", "Aire Nord", "2 autres étapes", "Destination", "31 %")))
        assertFalse("Aire Plateau" in medium)
        assertTrue("charge 25 min" in medium)
        assertTrue("a touch opens the route", mc.isClickable)

        val (small, sc) = texts(NavCard.Form.SMALL, 594, 274, four)
        assertTrue(small.containsAll(listOf("450 m", "Aire Nord", "18 %  →  70 %")))
        assertFalse("Destination" in small)
        assertTrue(sc.isClickable)

        val (wide, _) = texts(NavCard.Form.WIDE, 1197, 410, four)
        assertFalse("the wide place stays as before", "Aire Nord" in wide)

        val (none, nc) = texts(NavCard.Form.MEDIUM, 594, 410, emptyList())
        assertFalse("no forecast: the card as before", "Destination" in none)
        assertFalse(nc.isClickable)
    }

    @Test fun oneHiddenStop() {
        val (medium, _) = texts(NavCard.Form.MEDIUM, 594, 410, four.drop(1))
        assertTrue("1 autre étape" in medium)
    }
    /** #216: the tall place's guidance grows into the height the stops leave; many stops keep today's size. */
    @Test fun tallPlaceSizesTheGuidanceByTheStops() {
        val all = Int.MAX_VALUE
        assertEquals(NavCard.Tier.BIG to all, NavCard.tallFor(696f, 1))
        assertEquals(NavCard.Tier.BIG to all, NavCard.tallFor(696f, 2))
        assertEquals(NavCard.Tier.LARGE to all, NavCard.tallFor(696f, 4))
        val (tier, limit) = NavCard.tallFor(696f, 7)
        assertEquals(NavCard.Tier.COMPACT, tier)
        assertTrue("some stops left out for \"⋯ N more\"", limit in 1 until 7)
        // Fewer stops never give a smaller guidance
        for (h in listOf(516f, 696f)) for (n in 1..8) assertTrue(NavCard.tallFor(h, n).first >= NavCard.tallFor(h, n + 1).first)
    }

    /** #216: with many stops, the destination's row stays inside the tall place (it was cut at the bottom). */
    @Test fun tallPlaceKeepsTheDestinationInside() {
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
        val charge = NavRepo.Stop(90000, 3000, 25, false, "Aire", null, NavRepo.Charge(60, 1200, 150))
        val dest = NavRepo.Stop(4000, 600, 31, true, "Destination", null, null)
        val nav = NavRepo.Nav(2400, 40, "N13", NavRepo.Turn.ROUNDABOUT, "", 2, 2, 180, 312000, 13500L, "23:03")
        val card = NavCard(act).apply { form = NavCard.Form.TALL; show(nav, 31, List(6) { charge } + dest) }
        card.measure(View.MeasureSpec.makeMeasureSpec(595, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(696, View.MeasureSpec.EXACTLY))
        card.layout(0, 0, 595, 696)
        fun texts(v: View): List<android.widget.TextView> = (v as? android.widget.TextView)?.let { listOf(it) }
            ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { texts(g.getChildAt(it)) } }.orEmpty()
        val d = texts(card).last { it.text.toString() == "Destination" }
        val at = IntArray(2); d.getLocationInWindow(at); val top = IntArray(2); card.getLocationInWindow(top)
        assertTrue("destination inside", at[1] - top[1] + d.height <= 696)
    }
}
