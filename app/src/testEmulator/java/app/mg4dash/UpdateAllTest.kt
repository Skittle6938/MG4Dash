package app.mg4dash

import app.mg4dash.system.Profiles
import app.mg4dash.system.SettingsBackup
import app.mg4dash.system.UpdateAll
import app.mg4dash.system.UpdateAll.Item
import app.mg4dash.system.UpdateAll.Status
import app.mg4dash.system.UpdateAll.Target
import app.mg4dash.system.Updater
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UpdateAllTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val log = mutableListOf<String>()
    private var linkListener: ((Boolean) -> Unit)? = null
    private var playListener: ((Boolean) -> Unit)? = null
    private var dashFlow = MutableStateFlow<Updater.State>(Updater.State.Idle)
    private var linkBusy = false
    private var playBusy = false
    private lateinit var linkApk: File
    private lateinit var playApk: File
    private lateinit var dashApk: File

    private val linkItem = Item(Target.LINK, "MG4Link", Updater.Release("2.3.2", "https://example.com/l.apk", 2_000_000L, ""))
    private val playItem = Item(Target.PLAY, "MG4Play", Updater.Release("0.1.0-beta1", "https://example.com/p.apk", 2_500_000L, ""))
    private val dashItem = Item(Target.DASH, "MG4Dash", Updater.Release("1.9.4", "https://example.com/d.apk", 3_000_000L, ""))

    @Before fun setUp() {
        log.clear()
        linkListener = null
        playListener = null
        linkBusy = false
        playBusy = false
        dashFlow = MutableStateFlow(Updater.State.Idle)
        UpdateAll.resetIfFinished()
        UpdateAll.installTimeoutMs = 2_000L
        UpdateAll.allowed = { true }
        UpdateAll.errorMessage = { _, e -> e?.message ?: "error" }
        UpdateAll.valetMessage = { "valet" }
        UpdateAll.busyMessage = { "busy" }
        UpdateAll.background = { it() }
        UpdateAll.getLinkListener = { linkListener }
        UpdateAll.setLinkListener = { linkListener = it }
        UpdateAll.beginLink = { if (linkBusy) false else { linkBusy = true; log += "link:begin"; true } }
        UpdateAll.endLink = { linkBusy = false; log += "link:end" }
        UpdateAll.getPlayListener = { playListener }
        UpdateAll.setPlayListener = { playListener = it }
        UpdateAll.beginPlay = { if (playBusy) false else { playBusy = true; log += "play:begin"; true } }
        UpdateAll.endPlay = { playBusy = false; log += "play:end" }
        linkApk = File(ctx.cacheDir, "fake_link.apk").apply { writeText("link") }
        playApk = File(ctx.cacheDir, "fake_play.apk").apply { writeText("play") }
        dashApk = File(ctx.cacheDir, "fake_dash.apk").apply { writeText("dash") }
        UpdateAll.downloadLink = { _, r, p -> log += "link:dl:${r.version}"; p(50); linkApk }
        UpdateAll.installLink = { _, _, v -> log += "link:install:$v"; linkBusy = false; linkListener?.invoke(true) }
        UpdateAll.downloadPlay = { _, r, p -> log += "play:dl:${r.version}"; p(50); playApk }
        UpdateAll.installPlay = { _, _, v -> log += "play:install:$v"; playBusy = false; playListener?.invoke(true) }
        UpdateAll.downloadDash = { _, r, p -> log += "dash:dl:${r.version}"; p(50); dashApk }
        UpdateAll.startDash = { _, r, _ ->
            log += "dash:start:${r.version}"
            dashFlow.value = Updater.State.Installing
            Thread {
                val deadline = System.currentTimeMillis() + 1_000L
                while (System.currentTimeMillis() < deadline) {
                    if (dashFlow.subscriptionCount.value > 0) break
                    Thread.sleep(5)
                }
                dashFlow.value = Updater.State.Idle
            }.start()
            true
        }
        UpdateAll.dashState = { dashFlow }
    }

    @After fun tearDown() {
        UpdateAll.resetIfFinished()
        UpdateAll.installTimeoutMs = 120_000L
        UpdateAll.background = { Thread(it, "update-all").start() }
        UpdateAll.getLinkListener = { app.mg4dash.system.AirlinkUpdater.listener }
        UpdateAll.setLinkListener = { app.mg4dash.system.AirlinkUpdater.listener = it }
        UpdateAll.beginLink = { app.mg4dash.system.AirlinkUpdater.begin() }
        UpdateAll.endLink = { app.mg4dash.system.AirlinkUpdater.end() }
        UpdateAll.downloadLink = { c, r, p -> app.mg4dash.system.AirlinkUpdater.download(c, r, p) }
        UpdateAll.installLink = { c, f, v -> app.mg4dash.system.AirlinkUpdater.install(c, f, v) }
        UpdateAll.getPlayListener = { app.mg4dash.system.Mg4PlayUpdater.listener }
        UpdateAll.setPlayListener = { app.mg4dash.system.Mg4PlayUpdater.listener = it }
        UpdateAll.beginPlay = { app.mg4dash.system.Mg4PlayUpdater.begin() }
        UpdateAll.endPlay = { app.mg4dash.system.Mg4PlayUpdater.end() }
        UpdateAll.downloadPlay = { c, r, p -> app.mg4dash.system.Mg4PlayUpdater.download(c, r, p) }
        UpdateAll.installPlay = { c, f, v -> app.mg4dash.system.Mg4PlayUpdater.install(c, f, v) }
        UpdateAll.downloadDash = { c, r, p -> Updater.download(c, r, progress = p) }
        UpdateAll.startDash = { c, r, f -> Updater.startLocal(c, r, f) }
        UpdateAll.dashState = { Updater.state }
        UpdateAll.allowed = { app.mg4dash.system.InstallGate.allowed(it) }
    }

    @Test fun strictOrderLinkDash() {
        val ordered = UpdateAll.order(listOf(dashItem, linkItem, dashItem))
        assertEquals(listOf(Target.LINK, Target.DASH), ordered.map { it.target })
    }

    @Test fun linkAndDashRunInStrictOrderWithDashLast() {
        val prevLink = { ok: Boolean -> log += "prevLink:$ok" }
        linkListener = prevLink

        assertTrue(UpdateAll.start(ctx, listOf(dashItem, linkItem)))
        assertEquals(
            listOf(
                "link:begin",
                "link:dl:2.3.2",
                "dash:dl:1.9.4",
                "link:install:2.3.2",
                "prevLink:true",
                "dash:start:1.9.4",
            ),
            log,
        )
        assertEquals(Status.Done, UpdateAll.status.value)
        assertFalse("linkApk deleted after install", linkApk.exists())
        assertTrue(linkListener === prevLink)
    }

    @Test fun dashDownloadFailureInstallsNothingAndReleasesLinkLock() {
        UpdateAll.downloadDash = { _, _, _ -> log += "dash:dl:fail"; throw java.io.IOException("no wifi") }

        assertTrue(UpdateAll.start(ctx, listOf(dashItem, linkItem)))
        assertEquals(listOf("link:begin", "link:dl:2.3.2", "dash:dl:fail", "link:end"), log)
        assertFalse(linkBusy)
        val status = UpdateAll.status.value as Status.Failed
        assertEquals(Target.DASH, status.item.target)
    }

    @Test fun linkDownloadFailureStopsBeforeDashAndReleasesLock() {
        UpdateAll.downloadLink = { _, _, _ -> log += "link:dl:fail"; throw java.io.IOException("boom") }

        assertTrue(UpdateAll.start(ctx, listOf(dashItem, linkItem)))
        assertEquals(listOf("link:begin", "link:dl:fail", "link:end"), log)
        assertFalse(linkBusy)
        val status = UpdateAll.status.value as Status.Failed
        assertEquals(Target.LINK, status.item.target)
    }

    @Test fun updNewAaIsRegisteredInProfilesAndBackup() {
        assertTrue("upd_new_aa in Profiles.SHARED", "upd_new_aa" in Profiles.SHARED)
        assertTrue("upd_new_aa in SettingsBackup.LOCAL", "upd_new_aa" in SettingsBackup.LOCAL)
        assertTrue("upd_new_play in Profiles.SHARED", "upd_new_play" in Profiles.SHARED)
        assertTrue("upd_new_play in SettingsBackup.LOCAL", "upd_new_play" in SettingsBackup.LOCAL)
    }

    @Test fun strictOrderLinkPlayDashAndThreeAppFlow() {
        val ordered = UpdateAll.order(listOf(dashItem, playItem, linkItem, playItem))
        assertEquals(listOf(Target.LINK, Target.PLAY, Target.DASH), ordered.map { it.target })

        assertTrue(UpdateAll.start(ctx, listOf(dashItem, playItem, linkItem)))
        assertEquals(
            listOf(
                "link:begin",
                "link:dl:2.3.2",
                "play:begin",
                "play:dl:0.1.0-beta1",
                "dash:dl:1.9.4",
                "link:install:2.3.2",
                "play:install:0.1.0-beta1",
                "dash:start:1.9.4",
            ),
            log,
        )
        assertEquals(Status.Done, UpdateAll.status.value)
        assertFalse("playApk deleted after install", playApk.exists())
    }

    @Test fun runningAndFailedStatusesTrackPerItemStates() {
        val observed = mutableListOf<Status>()
        UpdateAll.downloadLink = { _, _, p ->
            observed += UpdateAll.status.value
            p(42)
            observed += UpdateAll.status.value
            linkApk
        }
        UpdateAll.installLink = { _, _, _ ->
            observed += UpdateAll.status.value
            linkBusy = false
            linkListener?.invoke(false)
        }

        assertTrue(UpdateAll.start(ctx, listOf(dashItem, linkItem)))

        val running = observed.filterIsInstance<Status.Running>()
        val link42 = running.first { it.current.target == Target.LINK && it.step == UpdateAll.Step.DOWNLOADING && it.pct == 42 }
        assertEquals(UpdateAll.ItemState.Downloading(42), link42.items[Target.LINK])
        assertEquals(UpdateAll.ItemState.Queued, link42.items[Target.DASH])

        val linkInstall = running.first { it.current.target == Target.LINK && it.step == UpdateAll.Step.INSTALLING }
        assertEquals(UpdateAll.ItemState.Installing, linkInstall.items[Target.LINK])
        assertEquals(UpdateAll.ItemState.Downloaded, linkInstall.items[Target.DASH])

        val failed = UpdateAll.status.value as Status.Failed
        assertEquals(Target.LINK, failed.item.target)
        assertTrue(failed.items[Target.LINK] is UpdateAll.ItemState.Failed)
        assertEquals(UpdateAll.ItemState.Downloaded, failed.items[Target.DASH])
        assertEquals("2.3.2", failed.versions[Target.LINK])
        assertEquals("1.9.4", failed.versions[Target.DASH])
    }
}
