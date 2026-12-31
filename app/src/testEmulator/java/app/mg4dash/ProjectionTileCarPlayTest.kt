package app.mg4dash

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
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
import app.mg4dash.system.Apps
import app.mg4dash.system.Projection
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.ProjectionTileCard
import app.mg4dash.ui.ProjectionTileCard.Look
import app.mg4dash.ui.ProjectionTileEndpoint
import app.mg4dash.ui.ProjectionTileEndpointPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * CarPlay (MG4Play) secondary-map tile support in [ProjectionTileCard]:
 * frozen wire constants, attach parcel for both descriptors, pure endpoint selection policy,
 * live endpoint switching, stale callback / stale connection rejection, and CarPlay face/reasons.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ProjectionTileCarPlayTest {
    private val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
    private val app get() = RuntimeEnvironment.getApplication()
    private fun idle(ms: Long = 20L) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    @Before fun setUp() {
        ProjectionTileCard.linkShowing = false
        Projection.resetForTest()
    }

    @After fun tearDown() {
        ProjectionTileCard.linkShowing = false
        Projection.resetForTest()
    }

    private class FakeTile(
        val expectedDescriptor: String,
        var answer: Int = 0,
        var reason: Int? = null,
    ) : Binder() {
        val attached = mutableListOf<Pair<Int, Int>>()
        var detached = 0
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface(expectedDescriptor)
            if (code == ProjectionTileCard.ATTACH) {
                if (data.readInt() != 0) android.view.Surface.CREATOR.createFromParcel(data)
                data.readStrongBinder()
                attached += data.readInt() to data.readInt()
                reply?.writeInt(answer)
                reason?.let { reply?.writeInt(it) }
            } else {
                detached++
                reply?.writeInt(0)
            }
            return true
        }
    }

    private fun field(c: ProjectionTileCard, n: String) =
        ProjectionTileCard::class.java.getDeclaredField(n).apply { isAccessible = true }

    private fun surface(c: ProjectionTileCard) = c.getChildAt(0) as SurfaceView
    private fun face(c: ProjectionTileCard) = (c.getChildAt(1) as FrameLayout).getChildAt(0) as ViewGroup
    private fun title(c: ProjectionTileCard) = face(c).getChildAt(1) as TextView
    private fun line(c: ProjectionTileCard) = face(c).getChildAt(2) as TextView
    private fun holderCallbacks(c: ProjectionTileCard): List<SurfaceHolder.Callback> =
        shadowOf(surface(c)).fakeSurfaceHolder.callbacks.toList()

    private fun lay(c: ProjectionTileCard, w: Int = 595, h: Int = 410) {
        c.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        c.layout(0, 0, w, h)
    }

    private fun registerTileService(ep: ProjectionTileEndpoint, binder: Binder? = null): ComponentName {
        val cn = ComponentName(ep.packageName, "${ep.packageName}.ProjectionTileService")
        val pm = shadowOf(app.packageManager)
        val info = ServiceInfo().apply {
            packageName = cn.packageName
            name = cn.className
            exported = true
        }
        pm.addOrUpdateService(info)
        pm.addIntentFilterForService(cn, IntentFilter(ep.action))
        if (binder != null) {
            shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(
                Intent(ep.action).setPackage(ep.packageName),
                cn,
                binder,
            )
        }
        return cn
    }

    private fun sendCallback(
        c: ProjectionTileCard,
        descriptor: String,
        showing: Int,
        w: Int,
        h: Int,
        reason: Int? = null,
        runLooper: Boolean = true,
    ) {
        val client = field(c, "client").get(c) as Binder
        val data = Parcel.obtain().apply {
            writeInterfaceToken(descriptor)
            writeInt(showing)
            writeInt(w)
            writeInt(h)
            if (reason != null) writeInt(reason)
            setDataPosition(0)
        }
        client.transact(ProjectionTileCard.CLIENT_STATE, data, null, Binder.FLAG_ONEWAY)
        data.recycle()
        if (runLooper) idle()
    }

    // 1. Frozen CarPlay wire constants
    @Test fun carPlayConstantsMatchFrozenContract() {
        assertEquals("com.allgo.carplay.service", ProjectionTileCard.CARPLAY_PACKAGE)
        assertEquals("com.allgo.carplay.service.PROJECTION_TILE", ProjectionTileCard.CARPLAY_ACTION)
        assertEquals("com.allgo.carplay.service.IProjectionTile", ProjectionTileCard.CARPLAY_DESCRIPTOR)
        assertEquals("com.allgo.carplay.service.IProjectionTileClient", ProjectionTileCard.CARPLAY_CLIENT_DESCRIPTOR)
        assertEquals(ProjectionTileCard.CARPLAY_PACKAGE, ProjectionTileEndpoint.CARPLAY.packageName)
        assertEquals(ProjectionTileCard.CARPLAY_ACTION, ProjectionTileEndpoint.CARPLAY.action)
        assertEquals(ProjectionTileCard.CARPLAY_DESCRIPTOR, ProjectionTileEndpoint.CARPLAY.descriptor)
        assertEquals(ProjectionTileCard.CARPLAY_CLIENT_DESCRIPTOR, ProjectionTileEndpoint.CARPLAY.clientDescriptor)
    }

    // 2. ATTACH parcel for both Android Auto and CarPlay descriptors
    @Test fun attachParcelForBothDescriptors() {
        for (descriptor in listOf(ProjectionTileCard.DESCRIPTOR, ProjectionTileCard.CARPLAY_DESCRIPTOR)) {
            val binder = Binder()
            val data = Parcel.obtain()
            ProjectionTileCard.attachParcel(data, null, binder, 595, 410, descriptor)
            data.setDataPosition(0)
            data.enforceInterface(descriptor)
            assertEquals(0, data.readInt())
            assertEquals(binder, data.readStrongBinder())
            assertEquals(595, data.readInt())
            assertEquals(410, data.readInt())
            assertEquals(0, data.dataAvail())
            data.recycle()

            val texture = android.graphics.SurfaceTexture(0)
            val surface = android.view.Surface(texture)
            val withSurface = Parcel.obtain()
            ProjectionTileCard.attachParcel(withSurface, surface, binder, 879, 336, descriptor)
            withSurface.setDataPosition(0)
            withSurface.enforceInterface(descriptor)
            assertEquals(1, withSurface.readInt())
            android.view.Surface.CREATOR.createFromParcel(withSurface)
            assertEquals(binder, withSurface.readStrongBinder())
            assertEquals(879, withSurface.readInt())
            assertEquals(336, withSurface.readInt())
            assertEquals(0, withSurface.dataAvail())
            withSurface.recycle(); surface.release(); texture.release()
        }
    }

    // 3. Pure endpoint selection policy
    @Test fun endpointSelectionPolicy() {
        // CarPlay active + MG4Play installed -> CarPlay
        assertEquals(
            ProjectionTileEndpoint.CARPLAY,
            ProjectionTileEndpointPolicy.select(Projection.Kind.CARPLAY, carPlayTileAvailable = true, androidAutoTileAvailable = true),
        )
        assertEquals(
            ProjectionTileEndpoint.CARPLAY,
            ProjectionTileEndpointPolicy.select(Projection.Kind.CARPLAY, carPlayTileAvailable = true, androidAutoTileAvailable = false),
        )
        // CarPlay active + stock AllGo without tile service -> fallback to Android Auto (MG4Link)
        assertEquals(
            ProjectionTileEndpoint.ANDROID_AUTO,
            ProjectionTileEndpointPolicy.select(Projection.Kind.CARPLAY, carPlayTileAvailable = false, androidAutoTileAvailable = true),
        )
        assertEquals(
            ProjectionTileEndpoint.ANDROID_AUTO,
            ProjectionTileEndpointPolicy.select(Projection.Kind.CARPLAY, carPlayTileAvailable = false, androidAutoTileAvailable = false),
        )
        // Android Auto active -> MG4Link
        assertEquals(
            ProjectionTileEndpoint.ANDROID_AUTO,
            ProjectionTileEndpointPolicy.select(Projection.Kind.ANDROID_AUTO, carPlayTileAvailable = true, androidAutoTileAvailable = true),
        )
        assertEquals(
            ProjectionTileEndpoint.ANDROID_AUTO,
            ProjectionTileEndpointPolicy.select(Projection.Kind.ANDROID_AUTO, carPlayTileAvailable = true, androidAutoTileAvailable = false),
        )
        // Neither active + only MG4Play installed -> MG4Play even while waiting
        assertEquals(
            ProjectionTileEndpoint.CARPLAY,
            ProjectionTileEndpointPolicy.select(Projection.Kind.NONE, carPlayTileAvailable = true, androidAutoTileAvailable = false),
        )
        // Neither active + MG4Link installed (alone or with MG4Play) -> MG4Link
        assertEquals(
            ProjectionTileEndpoint.ANDROID_AUTO,
            ProjectionTileEndpointPolicy.select(Projection.Kind.NONE, carPlayTileAvailable = true, androidAutoTileAvailable = true),
        )
        assertEquals(
            ProjectionTileEndpoint.ANDROID_AUTO,
            ProjectionTileEndpointPolicy.select(Projection.Kind.NONE, carPlayTileAvailable = false, androidAutoTileAvailable = true),
        )
        // Neither active + neither installed -> Android Auto default fallback
        assertEquals(
            ProjectionTileEndpoint.ANDROID_AUTO,
            ProjectionTileEndpointPolicy.select(Projection.Kind.NONE, carPlayTileAvailable = false, androidAutoTileAvailable = false),
        )
    }

    // 4. Live switching from Android Auto (MG4Link) to CarPlay (MG4Play) and back
    @Test fun switchesLiveBetweenAndroidAutoAndCarPlay() {
        val aaTile = FakeTile(ProjectionTileCard.DESCRIPTOR, answer = 1)
        val cpTile = FakeTile(ProjectionTileCard.CARPLAY_DESCRIPTOR, answer = 0)
        registerTileService(ProjectionTileEndpoint.ANDROID_AUTO, aaTile)
        registerTileService(ProjectionTileEndpoint.CARPLAY, cpTile)

        val c = HomeCards.create(Card.AA, activity) as ProjectionTileCard
        lay(c, 595, 410)
        holderCallbacks(c).forEach { it.surfaceCreated(surface(c).holder) }
        c.shown(true); idle()

        assertEquals(ProjectionTileEndpoint.ANDROID_AUTO, c.endpoint)
        assertEquals(listOf(595 to 410), aaTile.attached)
        assertEquals(Look.PICTURE, c.look)

        // Driver connects iPhone -> CarPlay becomes active
        Projection.publish(Projection.Session.Read(Apps.CARPLAY))
        idle()

        assertEquals(ProjectionTileEndpoint.CARPLAY, c.endpoint)
        assertEquals("MG4Link detached cleanly", 1, aaTile.detached)
        assertEquals("MG4Play attached with card size", listOf(595 to 410), cpTile.attached)
        assertEquals(activity.getString(R.string.dock_cp), title(c).text.toString())
        assertEquals(activity.getString(R.string.cp_tile_waiting), line(c).text.toString())
        assertEquals(Look.FACE, c.look)

        // MG4Play sends CB_STATE showing=1 with CarPlay client descriptor
        sendCallback(c, ProjectionTileCard.CARPLAY_CLIENT_DESCRIPTOR, 1, 595, 410, ProjectionTileCard.REASON_NONE)
        assertEquals(Look.PICTURE, c.look)

        // Driver switches back to Android Auto
        Projection.publish(Projection.Session.Read(Apps.ANDROID_AUTO))
        idle()

        assertEquals(ProjectionTileEndpoint.ANDROID_AUTO, c.endpoint)
        assertEquals("MG4Play detached cleanly", 1, cpTile.detached)
        assertEquals("MG4Link re-attached", 2, aaTile.attached.size)
        assertEquals(activity.getString(R.string.wc_aa), title(c).text.toString())
        assertEquals(Look.PICTURE, c.look)

        c.shown(false)
    }

    // 5. Stale callbacks from previous descriptor and stale queued callbacks are ignored after switching
    @Test fun staleCallbacksAndStaleConnectionsIgnoredAfterSwitch() {
        val aaTile = FakeTile(ProjectionTileCard.DESCRIPTOR, answer = 0)
        val cpTile = FakeTile(ProjectionTileCard.CARPLAY_DESCRIPTOR, answer = 0)
        val aaCn = registerTileService(ProjectionTileEndpoint.ANDROID_AUTO, aaTile)
        registerTileService(ProjectionTileEndpoint.CARPLAY, cpTile)

        val c = HomeCards.create(Card.AA, activity) as ProjectionTileCard
        lay(c, 595, 410)
        holderCallbacks(c).forEach { it.surfaceCreated(surface(c).holder) }
        c.shown(true); idle()
        assertEquals(ProjectionTileEndpoint.ANDROID_AUTO, c.endpoint)

        // Queue an Android Auto callback on the main looper BEFORE switching to CarPlay
        val oldAaClient = field(c, "client").get(c) as Binder
        sendCallback(c, ProjectionTileCard.CLIENT_DESCRIPTOR, 1, 595, 410, runLooper = false)

        // Switch to CarPlay before that queued Runnable executes
        Projection.publish(Projection.Session.Read(Apps.CARPLAY))
        idle()

        assertEquals(ProjectionTileEndpoint.CARPLAY, c.endpoint)
        assertEquals("queued AA callback from before switch ignored", Look.FACE, c.look)

        // A late Android Auto callback arriving after the switch with old descriptor is rejected
        sendCallback(c, ProjectionTileCard.CLIENT_DESCRIPTOR, 1, 595, 410)
        assertEquals("old descriptor callback rejected", Look.FACE, c.look)

        // A late one-way callback delivered to the OLD Binder token after switching to CarPlay and even back to AA is ignored
        sendCallback(c, ProjectionTileCard.CARPLAY_CLIENT_DESCRIPTOR, 1, 595, 410, ProjectionTileCard.REASON_NONE)
        assertEquals(Look.PICTURE, c.look)
        val cpClientBeforeSwitch = field(c, "client").get(c) as Binder
        val staleData = Parcel.obtain().apply {
            writeInterfaceToken(ProjectionTileCard.CLIENT_DESCRIPTOR); writeInt(0); writeInt(0); writeInt(0); setDataPosition(0)
        }
        oldAaClient.transact(ProjectionTileCard.CLIENT_STATE, staleData, null, Binder.FLAG_ONEWAY)
        staleData.recycle()
        idle()
        assertEquals("stale old-binder AA callback does not blank CarPlay", Look.PICTURE, c.look)

        // A stale ServiceConnection disconnect/death from the old AA package is ignored
        val conn = field(c, "connection").get(c) as ServiceConnection
        conn.onServiceDisconnected(aaCn)
        conn.onBindingDied(aaCn)
        assertEquals("stale AA connection callbacks do not disturb CarPlay", Look.PICTURE, c.look)

        // Even after switching away from CarPlay and back to CarPlay, an in-flight callback on the previous CarPlay Binder token is ignored
        Projection.publish(Projection.Session.Read(Apps.ANDROID_AUTO)); idle()
        Projection.publish(Projection.Session.Read(Apps.CARPLAY)); idle()
        sendCallback(c, ProjectionTileCard.CARPLAY_CLIENT_DESCRIPTOR, 1, 595, 410, ProjectionTileCard.REASON_NONE)
        assertEquals(Look.PICTURE, c.look)
        val staleCpData = Parcel.obtain().apply {
            writeInterfaceToken(ProjectionTileCard.CARPLAY_CLIENT_DESCRIPTOR); writeInt(0); writeInt(0); writeInt(0); setDataPosition(0)
        }
        cpClientBeforeSwitch.transact(ProjectionTileCard.CLIENT_STATE, staleCpData, null, Binder.FLAG_ONEWAY)
        staleCpData.recycle()
        idle()
        assertEquals("stale previous-generation CarPlay binder callback does not blank fresh CarPlay session", Look.PICTURE, c.look)

        c.shown(false)
    }

    // 6. Bonus: only MG4Play installed targets MG4Play even while waiting (Projection.Kind.NONE)
    @Test fun onlyMg4PlayInstalledTargetsCarPlayWhileWaiting() {
        val cpTile = FakeTile(ProjectionTileCard.CARPLAY_DESCRIPTOR, answer = 0)
        registerTileService(ProjectionTileEndpoint.CARPLAY, cpTile)

        val c = HomeCards.create(Card.AA, activity) as ProjectionTileCard
        lay(c, 595, 410)
        holderCallbacks(c).forEach { it.surfaceCreated(surface(c).holder) }
        c.shown(true); idle()

        assertEquals(ProjectionTileEndpoint.CARPLAY, c.endpoint)
        assertEquals(listOf(595 to 410), cpTile.attached)
        assertEquals(activity.getString(R.string.dock_cp), title(c).text.toString())
        assertEquals(activity.getString(R.string.cp_tile_waiting), line(c).text.toString())
        c.shown(false)
    }

    // 7. CarPlay reasons, bind refused message, and no false mainPicture rejection on CarPlay
    @Test fun carPlayReasonsAndNoFalseMainPictureGuard() {
        val cpTile = FakeTile(ProjectionTileCard.CARPLAY_DESCRIPTOR, answer = 0, reason = ProjectionTileCard.REASON_CLUSTER)
        registerTileService(ProjectionTileEndpoint.CARPLAY, cpTile)
        Projection.publish(Projection.Session.Read(Apps.CARPLAY))

        val c = HomeCards.create(Card.AA, activity) as ProjectionTileCard
        lay(c, 595, 410)
        holderCallbacks(c).forEach { it.surfaceCreated(surface(c).holder) }
        c.shown(true); idle()

        assertEquals(Look.FACE, c.look)
        assertEquals(activity.getString(R.string.cp_tile_cluster), line(c).text.toString())

        sendCallback(c, ProjectionTileCard.CARPLAY_CLIENT_DESCRIPTOR, 0, 0, 0, ProjectionTileCard.REASON_OFF)
        assertEquals(activity.getString(R.string.cp_tile_off), line(c).text.toString())

        sendCallback(c, ProjectionTileCard.CARPLAY_CLIENT_DESCRIPTOR, 0, 0, 0, ProjectionTileCard.REASON_NO_MAP)
        assertEquals(activity.getString(R.string.cp_tile_no_map), line(c).text.toString())

        // Standard 800x480 frame without optional 4th reason int must NOT trigger legacy MG4Link mainPicture rejection
        sendCallback(c, ProjectionTileCard.CARPLAY_CLIENT_DESCRIPTOR, 1, 800, 480, reason = null)
        assertEquals(Look.PICTURE, c.look)

        c.shown(false)

        // Bind refused on CarPlay shows cp_tile_needs
        shadowOf(app).declareActionUnbindable(ProjectionTileCard.CARPLAY_ACTION)
        val c2 = HomeCards.create(Card.AA, activity) as ProjectionTileCard
        c2.shown(true)
        assertEquals(Look.FACE, c2.look)
        assertEquals(activity.getString(R.string.cp_tile_needs), line(c2).text.toString())
        c2.shown(false)
    }

    // 8. Projection observable state ignores Session.Unknown and notifies only on real changes
    @Test fun projectionObservableStateAndListeners() {
        val seen = mutableListOf<Projection.Kind>()
        val listener: (Projection.Kind) -> Unit = { seen += it }
        Projection.addListener(listener)

        Projection.publish(Projection.Session.Read(Apps.CARPLAY))
        Projection.publish(Projection.Session.Read(Apps.CARPLAY))
        Projection.publish(Projection.Session.Unknown)
        assertEquals(Projection.Kind.CARPLAY, Projection.active)

        Projection.publish(Projection.Session.Read(Apps.ANDROID_AUTO))
        Projection.publish(Projection.Session.Read(null))
        Projection.removeListener(listener)
        Projection.publish(Projection.Session.Read(Apps.CARPLAY))

        assertEquals(listOf(Projection.Kind.CARPLAY, Projection.Kind.ANDROID_AUTO, Projection.Kind.NONE), seen)
        assertFalse(seen.size > 3)
    }
}
