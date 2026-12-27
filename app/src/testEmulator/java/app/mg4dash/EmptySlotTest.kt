package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.system.Prefs
import app.mg4dash.ui.CardsEditor
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.HomeSlots.Fill
import app.mg4dash.ui.HomeSlots.Kind
import app.mg4dash.ui.HomeSlots.Layout
import app.mg4dash.ui.HomeSlots.Refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** #267: individual home screen places left empty to keep the background visible. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class EmptySlotTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())

    @Before fun clean() {
        prefs.raw.edit().clear().putBoolean("trip_default", true).commit()
    }

    @Test fun emptySlotModelRulesAndRoundTrip() {
        var c = HomeSlots.defaults(Layout.FULL)
        for (slot in listOf("tl", "tc", "tr", "bl", "bc")) {
            val ch = HomeSlots.setKind(c, slot, Kind.EMPTY)
            assertNull("$slot should allow EMPTY", ch.refused)
            assertEquals(Fill.Empty, ch.config.fill(slot))
            assertEquals(Kind.EMPTY, HomeSlots.kindOf(ch.config.fill(slot)))
            c = ch.config
        }
        // Last non-empty place cannot become empty
        val refused = HomeSlots.setKind(c, "br", Kind.EMPTY)
        assertEquals(Refusal.KEEP_ONE_SLOT, refused.refused)
        assertEquals(c, refused.config)

        // Encodes as "empty" and survives decode + load
        val encoded = c.encode()
        assertTrue(encoded, encoded.contains("tl=empty"))
        assertEquals(c, HomeSlots.decode(Layout.FULL, encoded))
        HomeSlots.save(prefs, c)
        assertEquals(c, HomeSlots.load(prefs, Layout.FULL))

        // Blank/missing entries still auto-fill (not treated as intentional empty)
        val blank = HomeSlots.load(prefs.also {
            it.raw.edit().putString("slots_full", "tl=;tc=map;tr=media;bl=energy;bc=hourly;br=trip").commit()
        }, Layout.FULL)
        assertTrue(blank.fill("tl") is Fill.Cards)
        assertTrue(blank.cards("tl").isNotEmpty())

        // All-empty stored string is repaired so at least one place stays used
        prefs.raw.edit().putString("slots_full", "tl=empty;tc=empty;tr=empty;bl=empty;bc=empty;br=empty").commit()
        val repaired = HomeSlots.load(prefs, Layout.FULL)
        assertTrue(repaired.layout.slots.any { repaired.fill(it.id) != Fill.Empty })

        // Toggling a card into an empty slot refuses with EMPTY_SLOT
        val tog = HomeSlots.toggle(c, "tl", Card.CLIMATE)
        assertEquals(Refusal.EMPTY_SLOT, tog.refused)
        assertEquals(c, tog.config)

        // Empty -> Cards assigns an available card
        val back = HomeSlots.setKind(c, "tl", Kind.CARDS)
        assertNull(back.refused)
        assertTrue(back.config.fill("tl") is Fill.Cards)
        assertTrue(back.config.cards("tl").isNotEmpty())

        // Empty <-> Media swap leaves the former media place empty
        val withMedia = HomeSlots.defaults(Layout.FULL)
        val emptyTc = HomeSlots.setKind(withMedia, "tc", Kind.EMPTY).config
        val movedMedia = HomeSlots.setKind(emptyTc, "tc", Kind.MEDIA)
        assertNull(movedMedia.refused)
        assertEquals(Fill.Media, movedMedia.config.fill("tc"))
        assertEquals(Fill.Empty, movedMedia.config.fill("tr"))

        // Media -> Empty works directly
        val mediaEmpty = HomeSlots.setKind(withMedia, "tr", Kind.EMPTY)
        assertNull(mediaEmpty.refused)
        assertEquals(Fill.Empty, mediaEmpty.config.fill("tr"))
        assertNull(mediaEmpty.config.slotOf(Fill.Media))
    }

    @Test fun emptySlotCannotHoldConnectionBar() {
        val c = HomeSlots.setKind(HomeSlots.defaults(Layout.FULL), "tl", Kind.EMPTY).config
        assertFalse(HomeSlots.canHoldConnections(c, "tl"))
        assertTrue(HomeSlots.canHoldConnections(c, "bc"))
        // Choice pointing at an empty slot falls back cleanly to weather ("bc")
        assertEquals("bc", HomeSlots.connectionsSlot("tl", c))
    }

    @Test fun mainActivityAndEditorHandleEmptyTopRow() {
        prefs.raw.edit()
            .putBoolean("vertical_dock", true)
            .putString("home_layout", Layout.FULL.key)
            .putString("slots_full", "tl=empty;tc=empty;tr=empty;bl=energy;bc=hourly,daily;br=trip,power,phone")
            .commit()
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val act = ctl.get()
        fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        idle()

        // Measure/layout explicitly so slot boxes have real bounds
        val decor = act.window.decorView
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
        )
        decor.layout(0, 0, 1920, 720)
        idle()

        @Suppress("UNCHECKED_CAST")
        val frames = MainActivity::class.java.getDeclaredField("frames").apply { isAccessible = true }.get(act) as Map<String, MainActivity.SlotFrame>
        for (id in listOf("tl", "tc", "tr")) {
            val f = frames.getValue(id)
            assertEquals(Fill.Empty, f.fill)
            assertEquals("$id should have no card views", 0, f.box.childCount)
            assertTrue("$id should keep layout bounds (${f.box.width}x${f.box.height})", f.box.width > 0 && f.box.height > 0)
        }
        for (id in listOf("bl", "bc", "br")) {
            val f = frames.getValue(id)
            assertTrue("$id should contain cards", f.box.childCount > 0)
        }

        // Open edit mode and check every slot has a ScrollView and empty label is shown
        act.editCards()
        idle()
        assertTrue(CardsEditor.isOpen(act))
        val scrolls = mutableListOf<ScrollView>()
        val texts = mutableListOf<String>()
        fun walk(v: View) {
            if (v is ScrollView) scrolls += v
            if (v is TextView) texts += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(decor)
        assertTrue("one scroll area per place", scrolls.size >= Layout.FULL.slots.size)
        assertTrue(texts.contains(act.getString(R.string.wc_empty_title)))

        // Switch a slot back to Cards and verify MainActivity updates
        val updated = HomeSlots.setKind(HomeSlots.load(prefs, Layout.FULL), "tl", Kind.CARDS).config
        HomeSlots.save(prefs, updated)
        CardsEditor.finish(act)
        idle()
        assertTrue("tl should now hold a card", frames.getValue("tl").box.childCount > 0)

        ctl.pause().stop().destroy()
    }

    @Test fun emptyingConnectionBarSlotRestoresCardTopPadding() {
        prefs.raw.edit()
            .putBoolean("vertical_dock", true)
            .putBoolean("connection_icons", true)
            .putString("home_layout", Layout.FULL.key)
            .putString("conn_slot_full", "bl")
            .putString("slots_full", "tl=climate;tc=map;tr=media;bl=energy;bc=hourly,daily;br=trip,power,phone")
            .commit()
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val act = ctl.get()
        fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        idle()

        @Suppress("UNCHECKED_CAST")
        val panels = MainActivity::class.java.getDeclaredField("panels").apply { isAccessible = true }.get(act) as Map<Card, View>
        val energy = panels.getValue(Card.ENERGY)
        val padWithBar = energy.paddingTop

        // Open edit mode, confirm connection bar option is hidden on an empty slot after switching bl -> EMPTY
        val configAfter = HomeSlots.setKind(HomeSlots.load(prefs, Layout.FULL), "bl", Kind.EMPTY).config
        val movedEnergy = HomeSlots.toggle(configAfter, "br", Card.ENERGY).config
        HomeSlots.save(prefs, movedEnergy)
        act.editCards()
        idle()
        val decor = act.window.decorView
        val texts = mutableListOf<String>()
        fun walk(v: View) {
            if (v is TextView) texts += v.text.toString()
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(decor)
        assertEquals("connection option hidden on empty bl slot", Layout.FULL.slots.size - 1, texts.count { it == act.getString(R.string.wc_conn) })
        // Energy moved to br (no connection bar), bl is empty: energy top padding must be restored
        CardsEditor.finish(act)
        idle()
        assertTrue("energy top padding ($padWithBar -> ${energy.paddingTop}) should be restored", energy.paddingTop < padWithBar)

        ctl.pause().stop().destroy()
    }
}
