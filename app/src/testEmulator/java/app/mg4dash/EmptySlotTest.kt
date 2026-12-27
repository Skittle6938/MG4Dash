package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.system.Prefs
import app.mg4dash.ui.CardsEditor
import app.mg4dash.ui.ConnectionRow
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.HomeSlots.Fill
import app.mg4dash.ui.HomeSlots.Layout
import app.mg4dash.ui.HomeSlots.Refusal
import app.mg4dash.ui.HomeSlots.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** #267: swipeable frameless Empty card (repeatable across slots) and PANORAMA_TOP layout. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class EmptySlotTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())

    @Before fun clean() {
        prefs.raw.edit().clear().putBoolean("trip_default", true).commit()
    }

    @Test fun emptyCardIsRepeatableAndBackwardCompatible() {
        var c = HomeSlots.defaults(Layout.PANORAMA_TOP)
        assertEquals("t=map,consumption,shortcuts;bl=energy;bc=hourly,daily;br=trip,power,phone", c.encode())

        // Add EMPTY to two slots without stealing it from the first
        val r1 = HomeSlots.toggle(c, "t", Card.EMPTY)
        assertNull(r1.refused)
        assertTrue(Card.EMPTY in r1.config.cards("t"))
        val r2 = HomeSlots.toggle(r1.config, "bl", Card.EMPTY)
        assertNull(r2.refused)
        assertTrue("EMPTY stays in t", Card.EMPTY in r2.config.cards("t"))
        assertTrue("EMPTY also added to bl", Card.EMPTY in r2.config.cards("bl"))

        // Round-trips cleanly through encode/decode/load/save
        HomeSlots.save(prefs, r2.config)
        val loaded = HomeSlots.load(prefs, Layout.PANORAMA_TOP)
        assertEquals(r2.config, loaded)

        // Legacy stored "tl=empty" decodes directly as Fill.Cards(listOf(Card.EMPTY))
        val legacy = HomeSlots.decode(Layout.FULL, "tl=empty;tc=map;tr=media;bl=energy;bc=hourly;br=trip")
        assertEquals(Fill.Cards(listOf(Card.EMPTY)), legacy.fill("tl"))

        // Removing the only card (EMPTY alone) is refused
        assertEquals(Refusal.KEEP_ONE, HomeSlots.toggle(legacy, "tl", Card.EMPTY).refused)

        // Connection bar is allowed on every slot including EMPTY-only
        assertTrue(HomeSlots.canHoldConnections(legacy, "tl"))
        assertEquals("tl", HomeSlots.connectionsSlot("tl", legacy))

        // PANORAMA_TOP accepts big cards (incl. EMPTY) and rejects narrow cards & media
        assertFalse(HomeSlots.mediaFits(Size.PANORAMA))
        assertEquals(Refusal.TOO_BIG, HomeSlots.toggle(c, "t", Card.ENERGY).refused)
        assertEquals(Refusal.TOO_BIG, HomeSlots.toggle(c, "t", Card.CLIMATE).refused)
        assertEquals(Refusal.TOO_BIG, HomeSlots.toggle(c, "t", Card.CAR).refused)
    }

    @Test fun panoramaTopEmptyHasNoFrameNoDotsKeepsConnectionsAndSwipes() {
        for (soft in listOf(false, true)) {
            prefs.raw.edit()
                .clear()
                .putBoolean("trip_default", true)
                .putBoolean("vertical_dock", true)
                .putBoolean("connection_icons", true)
                .putBoolean("panel_soft", soft)
                .putInt("panel_outline", 1) // solid border on all real cards
                .putString("home_layout", Layout.PANORAMA_TOP.key)
                .putString("conn_slot_panorama_top", "t")
                .putString("slots_panorama_top", "t=empty,map;bl=empty,energy;bc=hourly,daily;br=trip,power,phone")
                .putString("slot_now_panorama_top_t", "empty")
                .putString("slot_now_panorama_top_bl", "empty")
                .commit()
            val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
            val act = ctl.get()
            fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            idle()

            val decor = act.window.decorView
            decor.measure(
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
            )
            decor.layout(0, 0, 1920, 720)
            idle()

            @Suppress("UNCHECKED_CAST")
            val frames = MainActivity::class.java.getDeclaredField("frames").apply { isAccessible = true }.get(act) as Map<String, MainActivity.SlotFrame>
            @Suppress("UNCHECKED_CAST")
            val panels = MainActivity::class.java.getDeclaredField("panels").apply { isAccessible = true }.get(act) as Map<Card, View>

            val top = frames.getValue("t")
            val bl = frames.getValue("bl")
            assertEquals(Card.EMPTY, top.shown)
            assertEquals(Card.EMPTY, bl.shown)
            assertNull("EMPTY must have no panel entry", panels[Card.EMPTY])
            assertEquals("map hidden when EMPTY shown", View.INVISIBLE, panels.getValue(Card.MAP).visibility)
            assertEquals("energy hidden when EMPTY shown", View.INVISIBLE, panels.getValue(Card.ENERGY).visibility)
            assertNull("soft=$soft: top box has no background frame", top.box.background)
            assertEquals("soft=$soft: top box has no elevation", 0f, top.box.elevation, 0.01f)
            assertNull("soft=$soft: bl box has no background frame", bl.box.background)
            assertEquals("soft=$soft: bl box has no elevation", 0f, bl.box.elevation, 0.01f)

            // Connection bar attached directly to top slot box
            val conn = (0 until top.box.childCount).map { top.box.getChildAt(it) }.firstOrNull { it is ConnectionRow }
            assertNotNull("soft=$soft: connection bar should stay visible on EMPTY slot", conn)
            assertEquals(View.VISIBLE, conn!!.visibility)

            // Zero pagination dots drawn on EMPTY slots
            val allTexts = mutableListOf<String>()
            fun walkTexts(v: View) {
                if (v is TextView && v.isShown) allTexts += v.text.toString()
                if (v is ViewGroup) for (i in 0 until v.childCount) walkTexts(v.getChildAt(i))
            }
            walkTexts(top.box)
            walkTexts(bl.box)
            assertFalse("no pagination dots on EMPTY slot", allTexts.any { it.contains("●") || it.contains("○") })

            // Swiping top moves to MAP without affecting bl
            top.box.onSwipe(1)
            idle()
            assertEquals(Card.MAP, top.shown)
            assertEquals(Card.EMPTY, bl.shown)
            assertEquals(View.VISIBLE, panels.getValue(Card.MAP).visibility)

            // Swiping top back returns to EMPTY
            top.box.onSwipe(1)
            idle()
            assertEquals(Card.EMPTY, top.shown)
            assertEquals(View.INVISIBLE, panels.getValue(Card.MAP).visibility)

            ctl.pause().stop().destroy()
        }
    }

    @Test fun cardsEditorOffersEmptyTileAndConnectionToggleOnEverySlot() {
        prefs.raw.edit()
            .putBoolean("vertical_dock", true)
            .putBoolean("connection_icons", true)
            .putString("home_layout", Layout.PANORAMA_TOP.key)
            .putString("slots_panorama_top", "t=empty,map;bl=empty,energy;bc=hourly,daily;br=trip,power,phone")
            .commit()
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val act = ctl.get()
        fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        idle()

        act.editCards()
        idle()
        assertTrue(CardsEditor.isOpen(act))

        val decor = act.window.decorView
        val scrolls = mutableListOf<ScrollView>()
        val texts = mutableListOf<String>()
        fun walk(v: View) {
            if (v is ScrollView) scrolls += v
            if (v is TextView) texts += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(decor)
        assertTrue("one scroll area per place", scrolls.size >= Layout.PANORAMA_TOP.slots.size)
        assertEquals("Empty tile offered on every slot", Layout.PANORAMA_TOP.slots.size, texts.count { it == act.getString(R.string.wc_empty) })
        assertEquals("Connection bar option offered on every slot", Layout.PANORAMA_TOP.slots.size, texts.count { it == act.getString(R.string.wc_conn) })

        CardsEditor.finish(act)
        idle()
        ctl.pause().stop().destroy()
    }
}
