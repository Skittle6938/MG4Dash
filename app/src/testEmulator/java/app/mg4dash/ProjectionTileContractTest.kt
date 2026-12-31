package app.mg4dash

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Looper
import android.os.Parcel
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import app.mg4dash.cards.HomeCards
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.ProjectionTileCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * The Android Auto tile's contract with MG4Link (29/11, final): its constants, ATTACH's exact parcel, the card's exact
 * size for every place, no scaling at all, when it attaches again, the card's face, the reconnection, the manifest.
 * Breaks if any of it changes: MG4Link's own tests check the other side.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProjectionTileContractTest {
    @org.junit.Before fun noWordYet() { ProjectionTileCard.linkShowing = false }
    private val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
    private val app get() = RuntimeEnvironment.getApplication()
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    /** A fake MG4Link: every ATTACH's size, the DETACH count, and its answer to ATTACH. */
    private class FakeTile(var answer: Int = 0) : Binder() {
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
    private fun face(c: ProjectionTileCard) = c.getChildAt(1)
    private fun holderCallbacks(c: ProjectionTileCard): List<SurfaceHolder.Callback> = shadowOf(surface(c)).fakeSurfaceHolder.callbacks.toList()

    /** A card out of any window (only the size laid out here counts), attached to [tile] at [w] × [h]. */
    private fun card(w: Int, h: Int, tile: FakeTile = FakeTile()): Pair<ProjectionTileCard, FakeTile> {
        val c = HomeCards.create(Card.AA, activity) as ProjectionTileCard
        lay(c, w, h)
        field(c, "service").set(c, tile)
        holderCallbacks(c).forEach { it.surfaceCreated(surface(c).holder) }
        return c to tile
    }

    private fun lay(c: ProjectionTileCard, w: Int, h: Int) {
        c.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        c.layout(0, 0, w, h)
    }

    private fun callback(c: ProjectionTileCard, showing: Int, w: Int, h: Int, descriptor: String = ProjectionTileCard.CLIENT_DESCRIPTOR) {
        val client = field(c, "client").get(c) as Binder
        val data = Parcel.obtain().apply { writeInterfaceToken(descriptor); writeInt(showing); writeInt(w); writeInt(h); setDataPosition(0) }
        client.transact(ProjectionTileCard.CLIENT_STATE, data, null, Binder.FLAG_ONEWAY)
        data.recycle()
        idle(10)
    }

    // 1. Constants
    @Test fun constants() {
        assertEquals("com.allgo.app.androidauto", ProjectionTileCard.PACKAGE)
        assertEquals("com.allgo.app.androidauto.PROJECTION_TILE", ProjectionTileCard.ACTION)
        assertEquals("com.allgo.app.androidauto.IProjectionTile", ProjectionTileCard.DESCRIPTOR)
        assertEquals("com.allgo.app.androidauto.IProjectionTileClient", ProjectionTileCard.CLIENT_DESCRIPTOR)
        assertEquals(1, ProjectionTileCard.ATTACH)
        assertEquals(2, ProjectionTileCard.DETACH)
        assertEquals(1, ProjectionTileCard.CLIENT_STATE)
        // Why there is no picture (#164): the int after the others, in the callback and in ATTACH's answer
        assertEquals(listOf(0, 1, 2, 3), listOf(ProjectionTileCard.REASON_NONE, ProjectionTileCard.REASON_CLUSTER,
            ProjectionTileCard.REASON_OFF, ProjectionTileCard.REASON_NO_MAP))
    }

    // 2. ATTACH's parcel, field by field, nothing else
    @Test fun attachParcelExactly() {
        val binder = Binder()
        val data = Parcel.obtain()
        ProjectionTileCard.attachParcel(data, null, binder, 587, 696)
        data.setDataPosition(0)
        data.enforceInterface(ProjectionTileCard.DESCRIPTOR)
        assertEquals("no surface", 0, data.readInt())
        assertEquals(binder, data.readStrongBinder())
        assertEquals(587, data.readInt())
        assertEquals(696, data.readInt())
        assertEquals("nothing after the height", 0, data.dataAvail())
        data.recycle()
    }

    @Test fun attachParcelWithASurface() {
        val texture = android.graphics.SurfaceTexture(0)
        val s = android.view.Surface(texture)
        val data = Parcel.obtain()
        ProjectionTileCard.attachParcel(data, s, Binder(), 595, 410)
        data.setDataPosition(0)
        data.enforceInterface(ProjectionTileCard.DESCRIPTOR)
        assertEquals("a surface", 1, data.readInt())
        android.view.Surface.CREATOR.createFromParcel(data)
        data.readStrongBinder()
        assertEquals(595, data.readInt()); assertEquals(410, data.readInt())
        assertEquals(0, data.dataAvail())
        data.recycle(); s.release(); texture.release()
    }

    // 3. The card's exact size for every place shape (AaTileSizesTest's eight forms)
    @Test fun attachSendsTheSurfaceSizeForEveryPlace() {
        val forms = listOf(595 to 410, 595 to 274, 595 to 696, 1202 to 696, 1202 to 411, 879 to 336, 879 to 688, 1773 to 336)
        for ((w, h) in forms) {
            val (c, tile) = card(w, h)
            assertEquals("$w x $h", listOf(w to h), tile.attached)
            assertEquals(w to h, surface(c).width to surface(c).height)
        }
    }

    // 4. No scaling, whatever MG4Link says
    @Test fun neverScaled() {
        val (c, _) = card(587, 696)
        for ((w, h) in listOf(606 to 720, 1280 to 720, 0 to 0, 300 to 400)) {
            callback(c, 1, w, h)
            lay(c, 587, 696)
            val lp = surface(c).layoutParams as FrameLayout.LayoutParams
            assertEquals(FrameLayout.LayoutParams.MATCH_PARENT, lp.width)
            assertEquals(FrameLayout.LayoutParams.MATCH_PARENT, lp.height)
            assertEquals(587 to 696, surface(c).width to surface(c).height)
            assertEquals(1f, surface(c).scaleX); assertEquals(1f, surface(c).scaleY)
            assertEquals(0f, surface(c).translationX); assertEquals(0f, surface(c).translationY)
        }
        assertFalse("no setFixedSize", File(source()).readText().contains("setFixedSize"))
    }

    private fun source() = listOf("src/main/java/app/mg4dash/ui/ProjectionTileCard.kt", "app/src/main/java/app/mg4dash/ui/ProjectionTileCard.kt").first { File(it).isFile }

    // 5. Attached again
    @Test fun surfaceCreatedAgainAttaches() {
        val (c, tile) = card(587, 696)
        holderCallbacks(c).forEach { it.surfaceDestroyed(surface(c).holder) }
        assertEquals("DETACH before the surface goes", 1, tile.detached)
        lay(c, 595, 410)
        holderCallbacks(c).forEach { it.surfaceCreated(surface(c).holder) }
        assertEquals(listOf(587 to 696, 595 to 410), tile.attached)
    }

    @Test fun resizedInPlaceOnceAfterTheWait() {
        val (c, tile) = card(587, 696)
        lay(c, 595, 410)
        repeat(3) { holderCallbacks(c).forEach { it.surfaceChanged(surface(c).holder, 0, 595, 410) } }
        idle(ProjectionTileCard.RESIZE_MS - 100)
        assertEquals("not before the wait", 1, tile.attached.size)
        idle(200)
        assertEquals(listOf(587 to 696, 595 to 410), tile.attached)
        assertEquals(1, tile.detached)
    }

    @Test fun sameSizeNothing() {
        val (c, tile) = card(587, 696)
        holderCallbacks(c).forEach { it.surfaceChanged(surface(c).holder, 0, 587, 696) }
        idle(ProjectionTileCard.RESIZE_MS + 100)
        assertEquals(1, tile.attached.size); assertEquals(0, tile.detached)
    }

    @Test fun callbackNeverAttaches() {
        val (c, tile) = card(587, 696)
        callback(c, 1, 606, 720); callback(c, 1, 1280, 720); callback(c, 0, 0, 0)
        idle(ProjectionTileCard.RESIZE_MS + 100)
        assertEquals(1, tile.attached.size); assertEquals(0, tile.detached)
    }

    @Test fun destroyedDuringTheWaitNothing() {
        val (c, tile) = card(587, 696)
        holderCallbacks(c).forEach { it.surfaceChanged(surface(c).holder, 0, 595, 410) }
        holderCallbacks(c).forEach { it.surfaceDestroyed(surface(c).holder) }
        idle(ProjectionTileCard.RESIZE_MS + 100)
        assertEquals(1, tile.attached.size); assertEquals(1, tile.detached)
    }

    // 6. The card's face
    @Test fun answerOneHidesTheFace() {
        val (c, _) = card(587, 696, FakeTile(answer = 1))
        assertEquals(View.GONE, face(c).visibility)
    }

    @Test fun answerZeroFaceUntilShowing() {
        val (c, _) = card(587, 696, FakeTile(answer = 0))
        assertEquals(View.VISIBLE, face(c).visibility)
        callback(c, 1, 587, 696); assertEquals(View.GONE, face(c).visibility)
        callback(c, 0, 0, 0); assertEquals(View.VISIBLE, face(c).visibility)
    }

    @Test fun wrongClientDescriptorIgnored() {
        val (c, _) = card(587, 696, FakeTile(answer = 0))
        callback(c, 1, 587, 696, descriptor = "something.else")
        assertEquals(View.VISIBLE, face(c).visibility)
    }

    // 7. Reconnection
    @Test fun bindingDiedBindsAgainAndAttaches() {
        val tile = FakeTile()
        val intent = Intent(ProjectionTileCard.ACTION).setPackage(ProjectionTileCard.PACKAGE)
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(intent, ComponentName(ProjectionTileCard.PACKAGE, "Tile"), tile)
        val c = HomeCards.create(Card.AA, activity) as ProjectionTileCard
        lay(c, 595, 410)
        holderCallbacks(c).forEach { it.surfaceCreated(surface(c).holder) }
        c.shown(true); idle(10)
        assertEquals(listOf(595 to 410), tile.attached)
        val conn = field(c, "connection").get(c) as ServiceConnection
        conn.onBindingDied(ComponentName(ProjectionTileCard.PACKAGE, "Tile"))
        idle(ProjectionTileCard.REBIND_MS - 200)
        assertEquals("not before the wait", 1, tile.attached.size)
        idle(400)
        assertEquals(listOf(595 to 410, 595 to 410), tile.attached)
        conn.onNullBinding(ComponentName(ProjectionTileCard.PACKAGE, "Tile"))
        idle(ProjectionTileCard.REBIND_MS + 200)
        assertEquals(3, tile.attached.size)
        c.shown(false)
    }

    // 8. Manifest
    @Test fun manifestDeclaresIt() {
        val manifest = File(listOf("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml").first { File(it).isFile }).readText()
        assertTrue(manifest.contains("""<uses-permission android:name="com.allgo.app.androidauto.permission.PROJECTION_TILE" />"""))
        val queries = manifest.substringAfter("<queries>", "").substringBefore("</queries>")
        assertTrue("queries: $queries", queries.contains("""<package android:name="com.allgo.app.androidauto" />"""))
        assertTrue("queries: $queries", queries.contains("""<package android:name="com.allgo.carplay.service" />"""))
    }
}
