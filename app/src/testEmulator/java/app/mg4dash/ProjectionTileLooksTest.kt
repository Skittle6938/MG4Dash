package app.mg4dash

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.drawable.ColorDrawable
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import app.mg4dash.cards.HomeCards
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.ProjectionTileCard
import app.mg4dash.ui.ProjectionTileCard.Look
import app.mg4dash.ui.Themes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

/**
 * The Android Auto card's three looks (29/11): PICTURE (nothing over the surface), WAIT (an opaque cover) and FACE (the
 * cover with Android Auto's icon, name and line), chosen by MG4Link's last word only; the card's own DETACH never shows
 * the face. Each test checks the look after every step.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProjectionTileLooksTest {
    private val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
    private val app get() = RuntimeEnvironment.getApplication()
    private val cn = ComponentName(ProjectionTileCard.PACKAGE, "Tile")
    private val intent get() = Intent(ProjectionTileCard.ACTION).setPackage(ProjectionTileCard.PACKAGE)
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    @Before fun noWordYet() { ProjectionTileCard.linkShowing = false }

    /** A fake MG4Link: its answer to ATTACH, every ATTACH's size and the DETACH count. */
    private class FakeTile(var answer: Int = 1) : Binder() {
        val attached = mutableListOf<Pair<Int, Int>>()
        var detached = 0
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface(ProjectionTileCard.DESCRIPTOR)
            if (code == ProjectionTileCard.ATTACH) {
                if (data.readInt() != 0) android.view.Surface.CREATOR.createFromParcel(data)
                data.readStrongBinder()
                attached += data.readInt() to data.readInt()
                reply?.writeInt(answer)
            } else { detached++; reply?.writeInt(0) }
            return true
        }
    }

    private fun field(c: ProjectionTileCard, n: String) = ProjectionTileCard::class.java.getDeclaredField(n).apply { isAccessible = true }
    private fun surface(c: ProjectionTileCard) = c.getChildAt(0) as SurfaceView
    private fun cover(c: ProjectionTileCard) = c.getChildAt(1) as FrameLayout
    private fun face(c: ProjectionTileCard) = cover(c).getChildAt(0)
    private fun holder(c: ProjectionTileCard): List<SurfaceHolder.Callback> = shadowOf(surface(c)).fakeSurfaceHolder.callbacks.toList()
    private fun created(c: ProjectionTileCard) = holder(c).forEach { it.surfaceCreated(surface(c).holder) }
    private fun destroyed(c: ProjectionTileCard) = holder(c).forEach { it.surfaceDestroyed(surface(c).holder) }

    /** The look, checked against what the views show. */
    private fun look(c: ProjectionTileCard): Look {
        val l = c.look
        assertEquals(l != Look.PICTURE, cover(c).visibility == View.VISIBLE)
        assertEquals(l == Look.FACE, face(c).visibility == View.VISIBLE)
        return l
    }

    /** A new card out of any window, laid out at 587 × 696, its surface created. */
    private fun newCard(): ProjectionTileCard {
        val c = HomeCards.create(Card.AA, activity) as ProjectionTileCard
        c.measure(View.MeasureSpec.makeMeasureSpec(587, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(696, View.MeasureSpec.EXACTLY))
        c.layout(0, 0, 587, 696)
        return c
    }

    /** MG4Link's service, bound by the card when it shows. */
    private fun serve(tile: IBinder) = shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(intent, cn, tile)

    private fun attachDirectly(c: ProjectionTileCard, tile: FakeTile) {
        field(c, "service").set(c, tile)
        created(c)
    }

    private fun callback(c: ProjectionTileCard, showing: Int) {
        val client = field(c, "client").get(c) as Binder
        val data = Parcel.obtain().apply { writeInterfaceToken(ProjectionTileCard.CLIENT_DESCRIPTOR); writeInt(showing); writeInt(587); writeInt(696); setDataPosition(0) }
        client.transact(ProjectionTileCard.CLIENT_STATE, data, null, Binder.FLAG_ONEWAY)
        data.recycle()
        idle(5)
    }

    /** A card showing MG4Link's picture through the real binding. */
    private fun pictureCard(tile: FakeTile): ProjectionTileCard {
        serve(tile)
        val c = newCard(); created(c)
        c.shown(true); idle(10)
        assertEquals(Look.PICTURE, look(c))
        return c
    }

    // 1
    @Test fun coverAboveTheSurfaceOpaque() {
        val c = newCard()
        assertTrue(c.indexOfChild(cover(c)) > c.indexOfChild(surface(c)))
        val lp = cover(c).layoutParams
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, lp.width); assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, lp.height)
        assertEquals(587 to 696, cover(c).width to cover(c).height)
        val ground = (cover(c).background as ColorDrawable).color
        assertEquals(255, android.graphics.Color.alpha(ground))
        assertEquals(Themes.color(activity, R.color.panel) or 0xFF000000.toInt(), ground)
    }

    // 2
    @Test fun firstCardNoPictureFace() {
        val c = newCard()
        assertEquals(Look.FACE, look(c))
        attachDirectly(c, FakeTile(answer = 0))
        assertEquals(Look.FACE, look(c))
    }

    // 3
    @Test fun answerOnePictureAtOnce() {
        val c = newCard()
        attachDirectly(c, FakeTile(answer = 1))
        assertEquals(Look.PICTURE, look(c))
    }

    // 4
    @Test fun answerZeroThenCallbacks() {
        val c = newCard()
        attachDirectly(c, FakeTile(answer = 0)); assertEquals(Look.FACE, look(c))
        callback(c, 1); assertEquals(Look.PICTURE, look(c))
        callback(c, 0); assertEquals(Look.FACE, look(c))
    }

    // 5
    @Test fun backToHomeNoFace() {
        val tile = FakeTile(answer = 1)
        val c = pictureCard(tile)
        c.shown(false); assertEquals(1, tile.detached); assertEquals(Look.PICTURE, look(c))
        c.shown(true); assertEquals("before the service connects", Look.WAIT, look(c))
        idle(10); assertEquals(Look.PICTURE, look(c))
    }

    // 6
    @Test fun homeBuiltAgainNoFace() {
        val tile = FakeTile(answer = 1)
        val a = pictureCard(tile)
        a.shown(false); assertEquals(Look.PICTURE, look(a))
        val b = newCard(); assertEquals(Look.WAIT, look(b))
        created(b); assertEquals(Look.WAIT, look(b))
        b.shown(true); assertEquals(Look.WAIT, look(b))
        idle(10); assertEquals(Look.PICTURE, look(b))
    }

    // 7
    @Test fun phoneGoneWhileAwayFaceAtOnce() {
        val tile = FakeTile(answer = 1)
        val c = pictureCard(tile)
        c.shown(false); assertEquals(Look.PICTURE, look(c))
        tile.answer = 0
        c.shown(true); assertEquals(Look.WAIT, look(c))
        idle(10); assertEquals("at once, not after the wait", Look.FACE, look(c))
    }

    // 8
    @Test fun noAnswerFaceAfterTheWait() {
        val c = pictureCard(FakeTile(answer = 1))
        c.shown(false); assertEquals(Look.PICTURE, look(c))
        // Its surface not there again: the service connects but nothing is attached, no word comes
        destroyed(c)
        c.shown(true); assertEquals(Look.WAIT, look(c))
        idle(ProjectionTileCard.WAIT_MS - 100); assertEquals(Look.WAIT, look(c))
        idle(200); assertEquals(Look.FACE, look(c))
        assertFalse(ProjectionTileCard.linkShowing)
        assertEquals(Look.FACE, look(newCard()))
    }

    // 9
    @Test fun hiddenDuringTheWait() {
        val c = pictureCard(FakeTile(answer = 1))
        c.shown(false)
        destroyed(c)
        c.shown(true); assertEquals(Look.WAIT, look(c))
        c.shown(false); assertEquals(Look.WAIT, look(c))
        idle(ProjectionTileCard.WAIT_MS + 500)
        assertTrue(ProjectionTileCard.linkShowing); assertEquals(Look.WAIT, look(c))
        c.shown(true); assertEquals(Look.WAIT, look(c))
        c.shown(false)
    }

    // 10
    @Test fun resizedInPlaceNoCover() {
        val tile = FakeTile(answer = 1)
        val c = newCard(); attachDirectly(c, tile); assertEquals(Look.PICTURE, look(c))
        c.measure(View.MeasureSpec.makeMeasureSpec(595, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(410, View.MeasureSpec.EXACTLY))
        c.layout(0, 0, 595, 410)
        c.resized(595, 410); assertEquals(Look.PICTURE, look(c))
        idle(ProjectionTileCard.RESIZE_MS + 50)
        assertEquals(1, tile.detached); assertEquals(2, tile.attached.size)
        assertEquals(Look.PICTURE, look(c))
    }

    // 11
    @Test fun movedNoFace() {
        val tile = FakeTile(answer = 1)
        val c = newCard(); attachDirectly(c, tile); assertEquals(Look.PICTURE, look(c))
        destroyed(c); assertEquals(1, tile.detached); assertEquals(Look.PICTURE, look(c))
        created(c); assertEquals(2, tile.attached.size); assertEquals(Look.PICTURE, look(c))
    }

    // 12
    @Test fun serviceDiesFaceThenPicture() {
        val tile = FakeTile(answer = 1)
        val c = pictureCard(tile)
        (field(c, "connection").get(c) as ServiceConnection).onBindingDied(cn)
        assertEquals(Look.FACE, look(c))
        idle(ProjectionTileCard.REBIND_MS + 100)
        assertEquals(Look.PICTURE, look(c))
        c.shown(false)
    }

    // 13
    @Test fun lateCallbackIgnored() {
        val c = pictureCard(FakeTile(answer = 1))
        c.shown(false)
        callback(c, 0)
        assertTrue(ProjectionTileCard.linkShowing); assertEquals(Look.PICTURE, look(c))
        destroyed(c)
        c.shown(true); assertEquals(Look.WAIT, look(c))
        c.shown(false)
    }

    // 14
    @Test fun bindRefusedFaceWithNeeds() {
        ProjectionTileCard.linkShowing = true
        shadowOf(app).declareActionUnbindable(ProjectionTileCard.ACTION)
        val c = newCard(); assertEquals(Look.WAIT, look(c))
        c.shown(true)
        assertEquals(Look.FACE, look(c))
        fun texts(v: View): List<String> = if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else listOfNotNull((v as? TextView)?.text?.toString())
        assertTrue(texts(face(c)).contains(activity.getString(R.string.aa_tile_needs)))
        assertNotEquals(Look.PICTURE, c.look)
    }
}
