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
    private var radioListener: ((Boolean) -> Unit)? = null
    private var linkListener: ((Boolean) -> Unit)? = null
    private var dashFlow = MutableStateFlow<Updater.State>(Updater.State.Idle)
    private var linkBusy = false
    private lateinit var radioApk: File
    private lateinit var linkApk: File
    private lateinit var dashApk: File

    private val radioItem = Item(Target.RADIO, "MG4Radio", Updater.Release("1.6.6", "https://example.com/r.apk", 1_000_000L, ""))
    private val linkItem = Item(Target.LINK, "MG4Link", Updater.Release("2.3.2", "https://example.com/l.apk", 2_000_000L, ""))
    private val dashItem = Item(Target.DASH, "MG4Dash", Updater.Release("1.9.4", "https://example.com/d.apk", 3_000_000L, ""))

    @Before fun setUp() {
        log.clear()
        radioListener = null
        linkListener = null
        linkBusy = false
        dashFlow = MutableStateFlow(Updater.State.Idle)
        UpdateAll.resetIfFinished()
        UpdateAll.installTimeoutMs = 2_000L
        UpdateAll.allowed = { true }
        UpdateAll.errorMessage = { _, e -> e?.message ?: "error" }
        UpdateAll.valetMessage = { "valet" }
        UpdateAll.busyMessage = { "busy" }
        UpdateAll.background = { it() }
        UpdateAll.getRadioListener = { radioListener }
        UpdateAll.setRadioListener = { radioListener = it }
        UpdateAll.getLinkListener = { linkListener }
        UpdateAll.setLinkListener = { linkListener = it }
        UpdateAll.beginLink = { if (linkBusy) false else { linkBusy = true; log += "link:begin"; true } }
        UpdateAll.endLink = { linkBusy = false; log += "link:end" }
        radioApk = File(ctx.cacheDir, "fake_radio.apk").apply { writeText("radio") }
        linkApk = File(ctx.cacheDir, "fake_link.apk").apply { writeText("link") }
        dashApk = File(ctx.cacheDir, "fake_dash.apk").apply { writeText("dash") }
        UpdateAll.downloadRadio = { _, r, p -> log += "radio:dl:${r.version}"; p(50); radioApk }
        UpdateAll.installRadio = { _, _, v -> log += "radio:install:$v"; radioListener?.invoke(true) }
        UpdateAll.downloadLink = { _, r, p -> log += "link:dl:${r.version}"; p(50); linkApk }
        UpdateAll.installLink = { _, _, v -> log += "link:install:$v"; linkBusy = false; linkListener?.invoke(true) }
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
        UpdateAll.getRadioListener = { app.mg4dash.system.RadioDashUpdater.listener }
        UpdateAll.setRadioListener = { app.mg4dash.system.RadioDashUpdater.listener = it }
        UpdateAll.getLinkListener = { app.mg4dash.system.AirlinkUpdater.listener }
        UpdateAll.setLinkListener = { app.mg4dash.system.AirlinkUpdater.listener = it }
        UpdateAll.beginLink = { app.mg4dash.system.AirlinkUpdater.begin() }
        UpdateAll.endLink = { app.mg4dash.system.AirlinkUpdater.end() }
        UpdateAll.downloadRadio = { c, r, p -> app.mg4dash.system.RadioDashUpdater.download(c, r, p) }
        UpdateAll.installRadio = { c, f, v -> app.mg4dash.system.RadioDashUpdater.install(c, f, v) }
        UpdateAll.downloadLink = { c, r, p -> app.mg4dash.system.AirlinkUpdater.download(c, r, p) }
        UpdateAll.installLink = { c, f, v -> app.mg4dash.system.AirlinkUpdater.install(c, f, v) }
        UpdateAll.downloadDash = { c, r, p -> Updater.download(c, r, progress = p) }
        UpdateAll.startDash = { c, r, f -> Updater.startLocal(c, r, f) }
        UpdateAll.dashState = { Updater.state }
        UpdateAll.allowed = { app.mg4dash.system.InstallGate.allowed(it) }
    }

    @Test fun strictOrderRadioLinkDash() {
        val ordered = UpdateAll.order(listOf(dashItem, linkItem, radioItem, dashItem))
        assertEquals(listOf(Target.RADIO, Target.LINK, Target.DASH), ordered.map { it.target })
    }

    @Test fun allThreeRunInStrictOrderWithDashLast() {
        val prevRadio = { ok: Boolean -> log += "prevRadio:$ok" }
        val prevLink = { ok: Boolean -> log += "prevLink:$ok" }
        radioListener = prevRadio
        linkListener = prevLink

        assertTrue(UpdateAll.start(ctx, listOf(dashItem, linkItem, radioItem)))
        assertEquals(
            listOf(
                "radio:dl:1.6.6",
                "link:begin",
                "link:dl:2.3.2",
                "dash:dl:1.9.4",
                "radio:install:1.6.6",
                "prevRadio:true",
                "link:install:2.3.2",
                "prevLink:true",
                "dash:start:1.9.4",
            ),
            log,
        )
        assertEquals(Status.Done, UpdateAll.status.value)
        assertFalse("radioApk deleted after install", radioApk.exists())
        assertFalse("linkApk deleted after install", linkApk.exists())
        assertTrue(radioListener === prevRadio)
        assertTrue(linkListener === prevLink)
    }

    @Test fun radioFailureStopsBeforeLinkAndDash() {
        UpdateAll.installRadio = { _, _, v -> log += "radio:install:$v"; radioListener?.invoke(false) }

        assertTrue(UpdateAll.start(ctx, listOf(dashItem, linkItem, radioItem)))
        assertEquals(
            listOf(
                "radio:dl:1.6.6",
                "link:begin",
                "link:dl:2.3.2",
                "dash:dl:1.9.4",
                "radio:install:1.6.6",
                "link:end",
            ),
            log,
        )
        assertTrue("radioApk kept on failed install", radioApk.exists())
        assertFalse(linkBusy)
        val status = UpdateAll.status.value as Status.Failed
        assertEquals(Target.RADIO, status.item.target)
    }

    @Test fun dashDownloadFailureInstallsNothingAndReleasesLinkLock() {
        UpdateAll.downloadDash = { _, _, _ -> log += "dash:dl:fail"; throw java.io.IOException("no wifi") }

        assertTrue(UpdateAll.start(ctx, listOf(dashItem, linkItem, radioItem)))
        assertEquals(listOf("radio:dl:1.6.6", "link:begin", "link:dl:2.3.2", "dash:dl:fail", "link:end"), log)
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
    }

    @Test fun runningAndFailedStatusesTrackPerItemStates() {
        val observed = mutableListOf<Status>()
        UpdateAll.downloadRadio = { _, _, p ->
            observed += UpdateAll.status.value
            p(50)
            observed += UpdateAll.status.value
            radioApk
        }
        UpdateAll.installRadio = { _, _, _ ->
            observed += UpdateAll.status.value
            radioListener?.invoke(true)
        }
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

        assertTrue(UpdateAll.start(ctx, listOf(dashItem, linkItem, radioItem)))

        val running = observed.filterIsInstance<Status.Running>()
        // During radio download at 50%: LINK and DASH are Queued
        val radio50 = running.first { it.current.target == Target.RADIO && it.step == UpdateAll.Step.DOWNLOADING && it.pct == 50 }
        assertEquals(UpdateAll.ItemState.Downloading(50), radio50.items[Target.RADIO])
        assertEquals(UpdateAll.ItemState.Queued, radio50.items[Target.LINK])
        assertEquals(UpdateAll.ItemState.Queued, radio50.items[Target.DASH])
        assertEquals("1.6.6", radio50.versions[Target.RADIO])
        assertEquals("2.3.2", radio50.versions[Target.LINK])
        assertEquals("1.9.4", radio50.versions[Target.DASH])

        // During link download at 42%: RADIO is Downloaded, LINK Downloading(42), DASH Queued
        val link42 = running.first { it.current.target == Target.LINK && it.step == UpdateAll.Step.DOWNLOADING && it.pct == 42 }
        assertEquals(UpdateAll.ItemState.Downloaded, link42.items[Target.RADIO])
        assertEquals(UpdateAll.ItemState.Downloading(42), link42.items[Target.LINK])
        assertEquals(UpdateAll.ItemState.Queued, link42.items[Target.DASH])

        // During link install: RADIO is Done, LINK is Installing, DASH is Downloaded
        val linkInstall = running.first { it.current.target == Target.LINK && it.step == UpdateAll.Step.INSTALLING }
        assertEquals(UpdateAll.ItemState.Done, linkInstall.items[Target.RADIO])
        assertEquals(UpdateAll.ItemState.Installing, linkInstall.items[Target.LINK])
        assertEquals(UpdateAll.ItemState.Downloaded, linkInstall.items[Target.DASH])

        // Final Failed status records per-item states and versions too
        val failed = UpdateAll.status.value as Status.Failed
        assertEquals(Target.LINK, failed.item.target)
        assertEquals(UpdateAll.ItemState.Done, failed.items[Target.RADIO])
        assertTrue(failed.items[Target.LINK] is UpdateAll.ItemState.Failed)
        assertEquals(UpdateAll.ItemState.Downloaded, failed.items[Target.DASH])
        assertEquals("1.6.6", failed.versions[Target.RADIO])
        assertEquals("2.3.2", failed.versions[Target.LINK])
        assertEquals("1.9.4", failed.versions[Target.DASH])
    }
}
