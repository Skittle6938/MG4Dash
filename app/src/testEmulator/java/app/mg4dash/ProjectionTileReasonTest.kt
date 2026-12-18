package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Binder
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Why the Android Auto card has no picture (#164, 03/12): the reason MG4Link adds at the end of its callback and of
 * ATTACH's answer (read only when present), the face's line for each, and an older MG4Link's whole main picture never
 * shown cut. Pictures of the face in build/screenshots/aa_reason/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ProjectionTileReasonTest {
    @Before fun noWordYet() { ProjectionTileCard.linkShowing = false }
    private val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    /** A fake MG4Link answering ATTACH with [answer], then [reason] when not null (an older MG4Link: nothing). */
    private class FakeTile(val answer: Int, val reason: Int?) : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface(ProjectionTileCard.DESCRIPTOR)
            reply?.writeInt(if (code == ProjectionTileCard.ATTACH) answer else 0)
            if (code == ProjectionTileCard.ATTACH && reason != null) reply?.writeInt(reason)
            return true
        }
    }

    private fun field(c: ProjectionTileCard, n: String) = ProjectionTileCard::class.java.getDeclaredField(n).apply { isAccessible = true }
    private fun surface(c: ProjectionTileCard) = c.getChildAt(0) as SurfaceView
    private fun face(c: ProjectionTileCard) = (c.getChildAt(1) as FrameLayout).getChildAt(0) as ViewGroup
    private fun line(c: ProjectionTileCard) = face(c).getChildAt(2) as TextView

    private fun card(w: Int, h: Int, tile: FakeTile): ProjectionTileCard {
        val c = HomeCards.create(Card.AA, activity) as ProjectionTileCard
        c.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        c.layout(0, 0, w, h)
        field(c, "service").set(c, tile)
        shadowOf(surface(c)).fakeSurfaceHolder.callbacks.toList().forEach { (it as SurfaceHolder.Callback).surfaceCreated(surface(c).holder) }
        idle(10)
        return c
    }

    private fun callback(c: ProjectionTileCard, vararg ints: Int) {
        val data = Parcel.obtain().apply { writeInterfaceToken(ProjectionTileCard.CLIENT_DESCRIPTOR); ints.forEach { writeInt(it) }; setDataPosition(0) }
        (field(c, "client").get(c) as Binder).transact(ProjectionTileCard.CLIENT_STATE, data, null, Binder.FLAG_ONEWAY)
        data.recycle()
        idle(10)
    }

    private fun text(id: Int) = activity.getString(id)

    @Test fun reasonValues() {
        assertEquals(0, ProjectionTileCard.REASON_NONE)
        assertEquals(1, ProjectionTileCard.REASON_CLUSTER)
        assertEquals(2, ProjectionTileCard.REASON_OFF)
        assertEquals(3, ProjectionTileCard.REASON_NO_MAP)
    }

    /** The int after the others, only when it is there; an unknown value counts as none. */
    @Test fun reasonReadOnlyWhenPresent() {
        fun read(vararg ints: Int): Int? {
            val p = Parcel.obtain(); ints.forEach { p.writeInt(it) }; p.setDataPosition(0)
            repeat(ints.size.coerceAtMost(3)) { p.readInt() }
            return ProjectionTileCard.readReason(p).also { p.recycle() }
        }
        assertEquals("older MG4Link: nothing after the height", null, read(0, 0, 0))
        assertEquals(0, read(0, 0, 0, 0))
        assertEquals(1, read(0, 0, 0, 1))
        assertEquals(3, read(0, 0, 0, 3))
        assertEquals("unknown: none", 0, read(0, 0, 0, 7))
        assertEquals("negative: none", 0, read(0, 0, 0, -1))
    }

    @Test fun eachReasonItsLine() {
        assertEquals(R.string.aa_tile_waiting, ProjectionTileCard.reasonText(0))
        assertEquals(R.string.aa_tile_cluster, ProjectionTileCard.reasonText(1))
        assertEquals(R.string.aa_tile_off, ProjectionTileCard.reasonText(2))
        assertEquals(R.string.aa_tile_no_map, ProjectionTileCard.reasonText(3))
        assertEquals(R.string.aa_tile_waiting, ProjectionTileCard.reasonText(9))
        assertTrue(text(R.string.aa_tile_cluster).contains("Autre appli"))
        assertTrue(text(R.string.aa_tile_off).contains("Carte supplémentaire"))
    }

    /** ATTACH's answer with a reason, and without (an older MG4Link): the face and its line. */
    @Test fun reasonInAttachAnswer() {
        val c = card(595, 410, FakeTile(0, 1))
        assertEquals(Look.FACE, c.look)
        assertEquals(text(R.string.aa_tile_cluster), line(c).text)
        val old = card(595, 410, FakeTile(0, null))
        assertEquals(Look.FACE, old.look)
        assertEquals(text(R.string.aa_tile_waiting), line(old).text)
        val shown = card(595, 410, FakeTile(1, 0))
        assertEquals(Look.PICTURE, shown.look)
    }

    /** The callback with a reason, and without; a picture coming back puts the usual line back. */
    @Test fun reasonInCallback() {
        val c = card(595, 410, FakeTile(0, null))
        callback(c, 0, 0, 0, 2)
        assertEquals(Look.FACE, c.look)
        assertEquals(text(R.string.aa_tile_off), line(c).text)
        callback(c, 0, 0, 0, 3)
        assertEquals(text(R.string.aa_tile_no_map), line(c).text)
        callback(c, 1, 595, 410, 0)
        assertEquals(Look.PICTURE, c.look)
        assertEquals(text(R.string.aa_tile_waiting), line(c).text)
        callback(c, 0, 0, 0)
        assertEquals("older MG4Link: the usual line", text(R.string.aa_tile_waiting), line(c).text)
    }

    /** An older MG4Link's whole main picture (a codec frame, not the card's size): the face, never the cut picture. */
    @Test fun mainPictureNeverShownCut() {
        assertTrue(ProjectionTileCard.mainPicture(1280, 720, 595, 410))
        assertTrue(ProjectionTileCard.mainPicture(1920, 1080, 595, 696))
        assertTrue(ProjectionTileCard.mainPicture(720, 1280, 595, 696))
        assertFalse("the extra map at the card's size", ProjectionTileCard.mainPicture(595, 410, 595, 410))
        assertFalse("the previous card's map while the phone reconnects", ProjectionTileCard.mainPicture(594, 273, 595, 410))
        assertFalse("no size", ProjectionTileCard.mainPicture(0, 0, 595, 410))
        val c = card(595, 410, FakeTile(0, null))
        callback(c, 1, 1280, 720)
        assertEquals(Look.FACE, c.look)
        assertEquals(text(R.string.aa_tile_no_map), line(c).text)
        callback(c, 1, 595, 410)
        assertEquals(Look.PICTURE, c.look)
    }

    /**
     * A MG4Link with reasons, the phone reconnecting at a new size: its map of the previous size, even 1280 × 720 (no
     * size known yet), stays shown; never the message.
     */
    @Test fun previousSizeMapShownWithReasons() {
        val c = card(595, 410, FakeTile(0, 0))
        callback(c, 1, 1280, 720, 0)
        assertEquals(Look.PICTURE, c.look)
        callback(c, 1, 594, 273, 0)
        assertEquals(Look.PICTURE, c.look)
        assertEquals(text(R.string.aa_tile_waiting), line(c).text)
    }

    /** Every line fits in the smallest card and the others, in every language, without any faded edge. */
    @Test fun linesFitTheCards() {
        val sizes = listOf(594 to 273, 595 to 410, 595 to 696, 878 to 336, 1201 to 410)
        val out = File("build/screenshots/aa_reason").apply { mkdirs() }
        for (lang in listOf("fr", "en", "de", "es", "it", "nl", "tr", "cs", "el")) {
            org.robolectric.RuntimeEnvironment.setQualifiers("$lang-w1920dp-h720dp-land-mdpi")
            val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
            for (reason in 1..3) for ((w, h) in sizes) {
                val c = HomeCards.create(Card.AA, a) as ProjectionTileCard
                c.state(false, 0, 0, reason)
                c.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                c.layout(0, 0, w, h)
                val f = face(c)
                val last = f.getChildAt(f.childCount - 1)
                assertTrue("$lang reason $reason in ${w}x$h: line ends at ${last.bottom} of ${f.height}", f.getChildAt(0).top >= 0 && last.bottom <= f.height)
                assertFalse(last.isVerticalFadingEdgeEnabled)
                if (lang == "fr" || lang == "de") {
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    c.draw(Canvas(bmp))
                    File(out, "${lang}_r${reason}_${w}x$h.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
        }
    }
}
