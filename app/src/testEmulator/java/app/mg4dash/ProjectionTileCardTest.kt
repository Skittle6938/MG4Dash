package app.mg4dash

import android.os.Binder
import android.os.Looper
import android.os.Parcel
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.cards.HomeCards
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.ProjectionTileCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Android Auto card (MG4Link #82): a manual card in any place, MG4Link's picture or its own face. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr")
class ProjectionTileCardTest {
    @org.junit.Before fun noWordYet() { ProjectionTileCard.linkShowing = false }
    private val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()

    private fun texts(v: View): List<String> = if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else listOfNotNull((v as? TextView)?.takeIf { it.isShown }?.text?.toString())

    private fun card() = (HomeCards.create(Card.AA, activity) as ProjectionTileCard).also {
        activity.setContentView(it); it.place(app.mg4dash.cards.CardPlace(HomeSlots.Size.MEDIUM))
    }

    @Test fun manualCardInEveryPlace() {
        assertTrue(Card.AA.manual)
        HomeSlots.Size.entries.forEach { assertTrue(it.name, HomeSlots.fits(Card.AA, it)) }
    }

    @Test fun ownFaceUntilThePictureIsThere() {
        val c = card()
        assertTrue(texts(c).contains("Android Auto"))
        c.state(true, 1920, 720)
        assertTrue("picture shown: no face", texts(c).none { it == "Android Auto" })
        c.state(false, 1920, 720)
        assertTrue(texts(c).contains("Android Auto"))
    }

    /** MG4Link's one-way call: showing, width, height. */
    /** MG4Link's word while the card is attached (29/11: ignored when it is not). */
    @Test fun mg4linkSaysWhatIsShown() {
        val c = card()
        ProjectionTileCard::class.java.getDeclaredField("attached").apply { isAccessible = true }.setBoolean(c, true)
        val client = ProjectionTileCard::class.java.getDeclaredField("client").apply { isAccessible = true }.get(c) as Binder
        val data = Parcel.obtain().apply {
            writeInterfaceToken(ProjectionTileCard.CLIENT_DESCRIPTOR); writeInt(1); writeInt(1280); writeInt(480); setDataPosition(0)
        }
        assertTrue(client.transact(ProjectionTileCard.CLIENT_STATE, data, null, Binder.FLAG_ONEWAY))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(texts(c).none { it == "Android Auto" })
        data.recycle()
    }

    @Test fun noTileServiceSaysSo() {
        shadowOf(RuntimeEnvironmentApp.app).declareActionUnbindable(ProjectionTileCard.ACTION)
        val c = card()
        c.shown(true)
        assertTrue(texts(c).toString(), texts(c).contains(activity.getString(R.string.aa_tile_needs)))
        c.shown(false)
    }

    /** ATTACH (MG4Link 070b1829): the surface, our binder, then the tile's width and height in px. */
    @Test fun attachSendsTheTileSize() {
        val data = Parcel.obtain()
        ProjectionTileCard.attachParcel(data, null, Binder(), 640, 400)
        data.setDataPosition(0)
        data.enforceInterface(ProjectionTileCard.DESCRIPTOR)
        assertEquals(0, data.readInt())
        data.readStrongBinder()
        assertEquals(640, data.readInt()); assertEquals(400, data.readInt())
        data.recycle()
    }

    /** The picture is never resized nor cut (owner, 29/11): the surface always fills the card, whatever MG4Link says. */
    @Test fun surfaceAlwaysFillsTheCard() {
        val c = card()
        fun lay(): Pair<Int, Int> {
            c.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY))
            c.layout(0, 0, 600, 400)
            val s = c.getChildAt(0); return s.width to s.height
        }
        assertEquals(600 to 400, lay())
        c.state(true, 1920, 720); assertEquals(600 to 400, lay())
        c.state(true, 300, 400); assertEquals(600 to 400, lay())
    }

    /** MG4Link updated or force-stopped (29/11): the binding dies, the card binds again by itself. */
    @Test fun boundAgainWhenTheBindingDies() {
        val c = card()
        c.shown(true)
        val app = RuntimeEnvironmentApp.app
        assertEquals(1, shadowOf(app).boundServiceConnections.size)
        val conn = ProjectionTileCard::class.java.getDeclaredField("connection").apply { isAccessible = true }.get(c) as android.content.ServiceConnection
        conn.onBindingDied(android.content.ComponentName(ProjectionTileCard.PACKAGE, "x"))
        shadowOf(Looper.getMainLooper()).idleFor(ProjectionTileCard.REBIND_MS + 100, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals("bound again", 1, shadowOf(app).boundServiceConnections.size)
        c.shown(false)
    }

    /** A fake MG4Link: the sizes of every ATTACH, and DETACH counted. */
    private class FakeTile : Binder() {
        val attached = mutableListOf<Pair<Int, Int>>()
        var detached = 0
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface(ProjectionTileCard.DESCRIPTOR)
            if (code == ProjectionTileCard.ATTACH) {
                if (data.readInt() != 0) android.view.Surface.CREATOR.createFromParcel(data)
                data.readStrongBinder()
                attached += data.readInt() to data.readInt()
            } else detached++
            reply?.writeInt(0)
            return true
        }
    }

    private fun attachedCard(w: Int, h: Int): Pair<ProjectionTileCard, FakeTile> {
        // Out of a window: its size is only the one laid out here
        val c = HomeCards.create(Card.AA, activity) as ProjectionTileCard
        c.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        c.layout(0, 0, w, h)
        val tile = FakeTile()
        fun field(n: String) = ProjectionTileCard::class.java.getDeclaredField(n).apply { isAccessible = true }
        field("service").set(c, tile)
        field("ready").setBoolean(c, true)
        ProjectionTileCard::class.java.getDeclaredMethod("attach").apply { isAccessible = true }.invoke(c)
        return c to tile
    }

    private fun relayout(c: ProjectionTileCard, w: Int, h: Int) {
        c.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        c.layout(0, 0, w, h)
    }

    /** Resized in place (29/11): attached again once, with the new size, after the short wait. */
    @Test fun resizedInPlaceAttachedAgainOnce() {
        val (c, tile) = attachedCard(587, 696)
        assertEquals(listOf(587 to 696), tile.attached)
        relayout(c, 595, 410)
        c.resized(595, 410); c.resized(595, 410)
        shadowOf(Looper.getMainLooper()).idleFor(ProjectionTileCard.RESIZE_MS + 50, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals(listOf(587 to 696, 595 to 410), tile.attached)
        assertEquals(1, tile.detached)
    }

    @Test fun sameSizeDoesNothing() {
        val (c, tile) = attachedCard(587, 696)
        c.resized(587, 696)
        shadowOf(Looper.getMainLooper()).idleFor(ProjectionTileCard.RESIZE_MS + 50, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals(listOf(587 to 696), tile.attached)
        assertEquals(0, tile.detached)
    }

    /** MG4Link's callback with another size never attaches again: only the card's own size counts. */
    @Test fun callbackNeverAttachesAgain() {
        val (c, tile) = attachedCard(587, 696)
        c.state(true, 606, 720); c.state(true, 1280, 720)
        shadowOf(Looper.getMainLooper()).idleFor(ProjectionTileCard.RESIZE_MS + 50, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals(listOf(587 to 696), tile.attached)
        assertEquals(0, tile.detached)
    }

    @Test fun boundToMg4LinksTileService() {
        val c = card()
        c.shown(true)
        val bound = shadowOf(RuntimeEnvironmentApp.app).boundServiceConnections.size
        assertEquals(1, bound)
        c.shown(false)
        assertEquals(0, shadowOf(RuntimeEnvironmentApp.app).boundServiceConnections.size)
    }
}

private object RuntimeEnvironmentApp { val app: android.app.Application get() = org.robolectric.RuntimeEnvironment.getApplication() }
