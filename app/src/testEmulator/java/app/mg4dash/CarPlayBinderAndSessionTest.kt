package app.mg4dash

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.DeadObjectException
import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import app.mg4dash.media.MediaHub
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import java.io.FileDescriptor

/**
 * CarPlay binder lifecycle recovery (cpService / cpBinding / DeadObjectException)
 * and freshest controller selection when AA_MBS exposes multiple sessions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarPlayBinderAndSessionTest {
    private val appContextField = MediaHub::class.java.getDeclaredField("appContext").apply { isAccessible = true }
    private var savedAppContext: Context? = null
    private var savedCpService: IBinder? = null
    private var savedCpBinding: Boolean = false

    private var bindCalls = 0
    private var unbindCalls = 0
    private lateinit var spyContext: ContextWrapper

    @Before
    fun setUp() {
        savedAppContext = appContextField.get(MediaHub) as Context?
        savedCpService = MediaHub.cpService
        savedCpBinding = MediaHub.cpBinding
        bindCalls = 0
        unbindCalls = 0
        spyContext = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean {
                bindCalls++
                return true
            }
            override fun unbindService(conn: ServiceConnection) {
                unbindCalls++
            }
        }
        appContextField.set(MediaHub, spyContext)
        MediaHub.cpService = null
        MediaHub.cpBinding = false
        MediaHub.cpNullAt = 0L
    }

    @After
    fun tearDown() {
        appContextField.set(MediaHub, savedAppContext)
        MediaHub.cpService = savedCpService
        MediaHub.cpBinding = savedCpBinding
        MediaHub.cpNullAt = 0L
    }

    private fun fakeBinder(alive: Boolean = true, onTransact: (Int, Parcel, Parcel?) -> Boolean = { _, _, _ -> true }): IBinder =
        object : IBinder {
            override fun getInterfaceDescriptor(): String = "com.allgo.carplay.service.ICarPlayService"
            override fun pingBinder(): Boolean = alive
            override fun isBinderAlive(): Boolean = alive
            override fun queryLocalInterface(descriptor: String): IInterface? = null
            override fun dump(fd: FileDescriptor, args: Array<out String>?) {}
            override fun dumpAsync(fd: FileDescriptor, args: Array<out String>?) {}
            override fun transact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = onTransact(code, data, reply)
            override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) {}
            override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int): Boolean = true
        }

    private fun controller(
        title: String? = null,
        state: Int? = null,
        updateTime: Long = 0L,
    ): MediaController {
        val c = Shadow.newInstanceOf(MediaController::class.java)
        val shadow = shadowOf(c)
        if (title != null) {
            shadow.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).build())
        }
        if (state != null) {
            shadow.setPlaybackState(PlaybackState.Builder().setState(state, 1_000L, 1.0f, updateTime).build())
        }
        return c
    }

    @Test
    fun cpConnectionResetsCpBindingOnConnectDisconnectDiedAndNull() {
        val comp = ComponentName("com.allgo.carplay.service", "com.allgo.carplay.service.CarPlayService")
        val binder = fakeBinder(alive = true)

        MediaHub.cpBinding = true
        MediaHub.cpConnection.onServiceConnected(comp, binder)
        assertSame(binder, MediaHub.cpService)
        assertFalse("cpBinding reset on connect", MediaHub.cpBinding)

        MediaHub.cpBinding = true
        MediaHub.cpConnection.onServiceDisconnected(comp)
        assertNull(MediaHub.cpService)
        assertFalse("cpBinding reset on disconnect", MediaHub.cpBinding)

        MediaHub.cpService = binder
        MediaHub.cpBinding = true
        MediaHub.cpConnection.onBindingDied(comp)
        assertNull(MediaHub.cpService)
        assertFalse("cpBinding reset on binding died", MediaHub.cpBinding)
        assertEquals(1, unbindCalls)

        MediaHub.cpService = binder
        MediaHub.cpBinding = true
        MediaHub.cpConnection.onNullBinding(comp)
        assertNull(MediaHub.cpService)
        assertFalse("cpBinding reset on null binding", MediaHub.cpBinding)
        assertEquals(2, unbindCalls)
    }

    @Test
    fun cpCallRecoversWhenBinderIsNotAlive() {
        MediaHub.cpService = fakeBinder(alive = false)
        MediaHub.cpBinding = false

        assertFalse(MediaHub.cpCall(4, 87, 2))
        assertNull("dead binder cleared", MediaHub.cpService)
        assertEquals("dead binder unbound", 1, unbindCalls)
        assertEquals("rebind triggered", 1, bindCalls)
        assertTrue("cpBinding set by rebind", MediaHub.cpBinding)
    }

    @Test
    fun cpCallRecoversOnDeadObjectException() {
        MediaHub.cpService = fakeBinder(alive = true) { _, _, _ -> throw DeadObjectException("process died") }
        MediaHub.cpBinding = false

        assertFalse(MediaHub.cpCall(4, 87, 2))
        assertNull("dead binder cleared after DeadObjectException", MediaHub.cpService)
        assertEquals("dead binder unbound", 1, unbindCalls)
        assertEquals("rebind triggered", 1, bindCalls)
        assertTrue("cpBinding set by rebind", MediaHub.cpBinding)
    }

    @Test
    fun pickBestControllerPrefersFreshestSessionByLastPositionUpdateTime() {
        val stalePlaying = controller(title = "Old Song", state = PlaybackState.STATE_PLAYING, updateTime = 1_000L)
        val freshPlaying = controller(title = "New Song", state = PlaybackState.STATE_PLAYING, updateTime = 5_000L)
        // Android 9 gives every playing session the time of the reading: their times tell nothing, Android's order does
        for ((first, second) in listOf(stalePlaying to freshPlaying, freshPlaying to stalePlaying))
            assertSame("the first of two playing, whatever their times", first, MediaHub.pickBestController(listOf(first, second)))
        assertSame("a playing one before a fresher paused one", stalePlaying, MediaHub.pickBestController(
            listOf(controller(title = "Paused", state = PlaybackState.STATE_PAUSED, updateTime = 9_000L), stalePlaying)))

        val stalePaused = controller(title = "Old Paused", state = PlaybackState.STATE_PAUSED, updateTime = 2_000L)
        val freshPaused = controller(title = "New Paused", state = PlaybackState.STATE_PAUSED, updateTime = 8_000L)
        assertSame(
            "freshest metadata controller wins when none playing",
            freshPaused,
            MediaHub.pickBestController(listOf(stalePaused, freshPaused)),
        )

        val staleStateOnly = controller(title = null, state = PlaybackState.STATE_PAUSED, updateTime = 3_000L)
        val freshStateOnly = controller(title = null, state = PlaybackState.STATE_PAUSED, updateTime = 9_000L)
        assertSame(
            "freshest playbackState-only controller wins",
            freshStateOnly,
            MediaHub.pickBestController(listOf(staleStateOnly, freshStateOnly)),
        )

        val empty1 = controller()
        val empty2 = controller()
        assertSame("fallback to first when none match", empty1, MediaHub.pickBestController(listOf(empty1, empty2)))
    }

    /** #245: only the radio is reconnected when it looks empty; the car's shared players are never cut. */
    @Test
    fun onlyTheRadioIsReconnectedWhenEmpty() {
        assertTrue(MediaHub.reconnectsWhenEmpty("com.saicmotor.radio"))
        for (pkg in listOf("com.allgo.remoteui.mediabrowserservice", "com.android.bluetooth", "com.saicmotor.media"))
            assertFalse(pkg, MediaHub.reconnectsWhenEmpty(pkg))
    }

    /** #245: #142's repair after a skip keeps the link to AllGo's player. */
    @Test
    fun skipRepairKeepsAllGosPlayer() {
        @Suppress("UNCHECKED_CAST")
        val browsers = MediaHub::class.java.getDeclaredField("browserControllers").apply { isAccessible = true }.get(MediaHub)
            as MutableMap<String, MediaController>
        val aa = "com.allgo.remoteui.mediabrowserservice"
        val c = android.media.session.MediaSession(RuntimeEnvironment.getApplication(), "allgo").controller
        val saved = browsers[aa]
        browsers[aa] = c
        try {
            MediaHub.repairAfterSkip()
            assertSame("still linked", c, browsers[aa])
        } finally { if (saved != null) browsers[aa] = saved else browsers.remove(aa) }
    }

    /** A null binding: no new bind at once (the CarPlay check runs every second), one a minute later. */
    @Test
    fun nullBindingNotRetriedEverySecond() {
        MediaHub.cpConnection.onNullBinding(ComponentName("com.allgo.carplay.service", "com.allgo.carplay.service.CarPlayService"))
        assertFalse(MediaHub.cpCall(4, 87, 2))
        assertEquals("no bind right after", 0, bindCalls)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(61))
        assertFalse(MediaHub.cpCall(4, 87, 2))
        assertEquals("bound again a minute later", 1, bindCalls)
    }
}
