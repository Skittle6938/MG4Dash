package app.mg4dash.media

import android.content.Context
import android.media.session.MediaController
import android.os.Handler
import android.os.SystemClock
import android.view.KeyEvent
import app.mg4dash.BuildConfig
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Automatic source selection, fixed-source restoration (#199), DiAuto hybrid prompt recovery,
 * startup playback sequence (#36 / #133), and READY-off playback recording extracted from `MediaHub`.
 */
internal class SourcePolicyEngine(
    private val main: Handler,
    private val io: CoroutineScope,
    private val host: Host,
) {
    interface Host {
        val appContext: Context?
        val current: MediaController?
        val sourcePkg: String?
        val pinnedPkg: String?
        val browserControllers: Map<String, MediaController>
        val lastCandidates: List<MediaController>
        val carPlay: Boolean
        val nowAvailable: Boolean
        fun setCarPlay(v: Boolean)
        fun setSourcePkg(pkg: String?)
        fun setPinnedPkg(pkg: String?)
        fun prefs(): Prefs?
        fun availableSources(): List<String>
        fun otherAppShown(): Boolean
        fun isPlaying(c: MediaController): Boolean
        fun realPlaying(): Boolean
        fun playingState(): Boolean
        fun effectiveSource(): String?
        fun reevaluate()
        fun activateSource(pkg: String, playIntegratedRadio: Boolean = true): Boolean
        fun setPlaying(want: Boolean, why: String, pkg: String? = null)
    }

    /** Phone projecting according to AllGo (reread every 5 s): false = none; null = unknown. */
    @Volatile var projectionLive: Boolean? = null
    /** Phone connected over Bluetooth audio (A2DP); false: its player is no longer offered (#36). */
    @Volatile var btLive: Boolean? = null
    /** DiAuto or an equivalent app (Headunit Revived) in session: its projection screen is open. */
    @Volatile var appProjecting: Boolean = false
    @Volatile var usbMounted: Boolean? = null
    /** The car's last source at power-on was CarPlay (50 to 56) or Android Auto (70): it may connect late (#106). */
    @Volatile var projectionLastAtStart: Boolean = false

    /** Android Auto / CarPlay (AllGo), DiAuto or equivalent in session. */
    val projecting: Boolean get() = projectionLive == true || appProjecting

    val startedAt: Long = SystemClock.uptimeMillis()
    @Volatile var autoSwitchAt: Long = 0L
    private var autoTarget: String? = null
    private var autoTries = 0

    private val seenSince = mutableMapOf<String, Long>()
    private val goneSince = mutableMapOf<String, Long>()
    private var goneToProjectionLogged = false

    /** The fixed source replaced without the driver (#199), and its replacement; null: none, or the driver chose since. */
    @Volatile private var fixedLost: String? = null
    @Volatile private var fixedReplacedBy: String? = null
    /** When Android Auto last had the phone (uptime ms; 0: not since start). */
    @Volatile private var projectionSeenAt: Long = 0L

    internal sealed interface BootArmState {
        data object Unstarted : BootArmState
        data class WaitingForUse(val seq: StartupSequence, val waitedAt: Long) : BootArmState
        data class Armed(val seq: StartupSequence, val startedAt: Long) : BootArmState
        data object GivenUp : BootArmState
    }

    internal sealed interface PromptRecoveryState {
        data object Idle : PromptRecoveryState
        data class Monitoring(
            val from: String,
            val at: Long,
            val wasPlaying: Boolean,
            val quietTicks: Int = 0,
            val soundingTicks: Int = 0,
        ) : PromptRecoveryState
    }

    /** Car source before an app (DiAuto) took it for an announcement, and since when. */
    @Volatile
    internal var promptRecovery: PromptRecoveryState = PromptRecoveryState.Idle
        private set

    var promptFrom: String?
        get() = (promptRecovery as? PromptRecoveryState.Monitoring)?.from
        set(value) {
            if (value == null) {
                promptRecovery = PromptRecoveryState.Idle
            } else {
                val cur = promptRecovery as? PromptRecoveryState.Monitoring
                promptRecovery = cur?.copy(from = value) ?: PromptRecoveryState.Monitoring(
                    from = value,
                    at = SystemClock.uptimeMillis(),
                    wasPlaying = false,
                )
            }
        }

    val playingAt = ConcurrentHashMap<String, Long>()

    private var diAutoBtReadAt = 0L
    private var diAutoBt = false
    @Volatile private var resumeBtUntil = 0L

    /** The driver's last source choice (swipe, menu) and when; given back once if the radio retakes the source (#36). */
    @Volatile var userPick: String? = null
    @Volatile var userPickAt: Long = 0L
    @Volatile var userPickRetried: Boolean = false

    // ── Startup sequence (#36 / #133) ────────────────────────────────────────
    val carStart: Boolean = isCarStart(SystemClock.elapsedRealtime())
    @Volatile
    internal var bootArm: BootArmState = BootArmState.Unstarted
        private set
    val seq: StartupSequence?
        get() = when (val s = bootArm) {
            is BootArmState.WaitingForUse -> s.seq
            is BootArmState.Armed -> s.seq
            BootArmState.Unstarted, BootArmState.GivenUp -> null
        }
    private var stepping = false
    private var soundConfigured = false
    private var silence: PauseSilence? = null
    @Volatile private var userAt: Long? = null

    /** A car start still waiting for the car in use: the startup sound waits too ([app.mg4dash.sound.SoundTrigger]). */
    val waitingForUse: Boolean get() = bootArm is BootArmState.WaitingForUse

    // ── State at last stop ("As at switch-off") ──────────────────────────────
    private var lastReady: Boolean? = null
    private val readyPause = ReadyPause()
    private val pauseOutlived = Runnable {
        val p = host.prefs() ?: return@Runnable
        if (!p.lastPlaying && System.currentTimeMillis() - p.lastPlayingAt >= StartupSequence.SHUTDOWN_PAUSE_MS) {
            p.aliveAt = System.currentTimeMillis()
        }
    }

    fun clearAutoTarget() {
        autoTarget = null
    }

    fun remember(pkg: String) {
        val p = host.prefs() ?: return
        val h = listOf(pkg) + p.sourceHistory.filter { it != pkg }
        if (h != p.sourceHistory) {
            p.sourceHistory = h.take(6)
            Log.i(TAG, "source history: ${h.take(6)}")
        }
    }

    fun setFixedLost(lost: String?, by: String?) {
        if (lost != null) Log.i(TAG, "fixed source $lost replaced by $by: it comes back when it is there again")
        fixedLost = lost
        fixedReplacedBy = by
    }

    fun onUserPick(pkg: String) {
        userPick = pkg
        userPickAt = SystemClock.uptimeMillis()
        userPickRetried = false
        setFixedLost(null, null)
        promptRecovery = PromptRecoveryState.Idle
    }

    fun resumeOnBluetooth() {
        resumeBtUntil = SystemClock.uptimeMillis() + 15_000
    }

    fun noteDiAutoPrompt(src: String, prev: String?) {
        val now = SystemClock.uptimeMillis()
        val wasPlaying = prev != null && now - (playingAt[prev] ?: 0L) < 3_000
        promptRecovery = if (prev != null) {
            PromptRecoveryState.Monitoring(from = prev, at = now, wasPlaying = wasPlaying)
        } else {
            PromptRecoveryState.Idle
        }
        Log.i(TAG, "$src took the car source from $prev (music over Bluetooth: ${musicOverBluetooth(src)}, was playing: $wasPlaying)")
    }

    fun userAction(why: String) {
        readyPause.driverActed()
        val cur = bootArm
        val s = seq
        if (s == null || s.done) return
        userAt = SystemClock.uptimeMillis()
        Log.i(TAG, "startup sequence: driver's action ($why)")
        // Before READY: the driver's choice is the startup, kept as it is (25/11)
        if (cur is BootArmState.WaitingForUse) main.post { arm("driver's action: $why", byDriver = true) }
    }

    fun onReevaluateTick() {
        if (seq?.done == false) {
            main.post {
                host.prefs()?.let { recordPlayback(it) }
                seqStep()
            }
        }
    }

    fun connectionCut(pkg: String) = main.post {
        userAction("Android Auto button")
        val p = host.prefs() ?: return@post
        if (host.sourcePkg != pkg && host.current?.packageName != pkg) return@post
        setFixedLost(null, null)
        val avail = host.availableSources()
        replacement(fallbackOrder(p.startSource, p), pkg, avail, host.carPlay)
            ?.let { autoSwitch(it, "$pkg cut", play = host.playingState()) }
    }

    fun autoSource() {
        val p = host.prefs() ?: return
        if (BuildConfig.MOCK) return
        val mode = p.startSource
        val now = SystemClock.uptimeMillis()
        val avail = host.availableSources()
        for (pkg in listOf(RADIO, BT, USB, AA_MBS)) {
            if (pkg in avail) { seenSince.getOrPut(pkg) { now }; goneSince.remove(pkg) }
            else { goneSince.getOrPut(pkg) { now }; seenSince.remove(pkg) }
        }
        fun stable(pkg: String) = (seenSince[pkg]?.let { now - it >= 5_000 } == true) && !(pkg == AA_MBS && host.carPlay)
        recordPlayback(p)
        for (pkg in CAR_SOURCES) if (host.browserControllers[pkg]?.let { host.isPlaying(it) } == true) playingAt[pkg] = now
        if (SaicMedia.last?.playing == true) playingAt[USB] = now
        ProjectionRelay.watchAaPlayers(now, host.browserControllers[AA_MBS]) { host.reevaluate() }
        if (projecting) projectionSeenAt = now
        restoreAfterPrompt(now)
        // Type 70 held by another app (DiAuto) while AllGo has no phone: the real source is that app's player
        if (host.sourcePkg == AA_MBS && projectionLive == false) {
            (host.current?.packageName?.takeIf { host.otherAppShown() }
                ?: host.lastCandidates.firstOrNull { WheelInterceptController.handlesWheelKeys(it.packageName) }?.packageName)
                ?.let { host.setSourcePkg(it) }
        }
        seqStep()
        if (seq?.done == false) return
        val cur = host.sourcePkg ?: return
        if (now - autoSwitchAt < 10_000 || now - startedAt < 5_000) return
        val curGone = goneSince[cur]?.let { now - it >= goneAfter(cur, ProjectionRelay.isAndroidAuto(cur)) } == true
        val order = fallbackOrder(mode, p)
        val toProjection = curGone && (cur == BT || cur == USB) && (projecting || host.carPlay && AA_MBS in avail)
        if (toProjection && !goneToProjectionLogged) {
            goneToProjectionLogged = true
            Log.i(TAG, "$cur gone: the phone's projection has the audio, no automatic source")
        }
        if (!curGone) goneToProjectionLogged = false
        if (toProjection) return
        if (curGone) carSourceUnderAa(cur, playingAt, avail, now, ProjectionRelay.aaMediaAt, ProjectionRelay.aaUsagesRead)?.let { (pkg, play) ->
            Log.i(TAG, "$cur gone: Android Auto had no music of its own, back to $pkg (${if (play) "playing" else "paused"})")
            autoSwitch(pkg, "$cur gone, $pkg under it", play = play)
            return
        }
        if (curGone && !toProjection) {
            Log.i(TAG, "$cur gone: mode $mode, order $order, available $avail")
            replacement(order, cur, avail, host.carPlay)?.let {
                if (mode >= 2 && cur == order.first()) setFixedLost(cur, it)
                autoSwitch(it, "$cur gone", play = host.playingState())
            }
            return
        }
        val shown = host.pinnedPkg ?: cur
        if (fixedLost != null && shown != fixedReplacedBy) setFixedLost(null, null)
        val lost = fixedLost
        if (lost != null && fixedSourceBack(
                mode, order.first(), lost, fixedReplacedBy, shown, stable(lost),
                btBackAllowed(projecting, now, projectionSeenAt),
            )
        ) {
            Log.i(TAG, "$lost back: the fixed source, replaced by $shown without the driver")
            setFixedLost(null, null)
            autoSwitch(lost, "$lost back, the fixed source", play = host.playingState())
            return
        }
        if (mode >= 1) return
        if (cur !in CAR_SOURCES) return
        if (now - userPickAt < USER_PICK_MS) return
        betterSource(order, cur) {
            stable(it) && !(it == BT && !btBackAllowed(projecting, now, projectionSeenAt))
        }?.let { autoSwitch(it, "$it back", play = host.playingState()) }
    }

    private fun autoSwitch(pkg: String, why: String, play: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (pkg == autoTarget && autoTries >= 3 && now - autoSwitchAt < 120_000) return
        if (pkg != autoTarget || now - autoSwitchAt >= 120_000) { autoTarget = pkg; autoTries = 0 }
        autoTries++
        autoSwitchAt = now
        Log.i(TAG, "automatic source: $pkg ($why)")
        host.setPinnedPkg(pkg)
        main.post { host.reevaluate() }
        if (pkg == AA_MBS) {
            if (play) host.browserControllers[AA_MBS]?.let {
                ProjectionRelay.aaControl(host.appContext, it, ProjectionRelay.AA_CMD_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY)
            }
            return
        }
        host.activateSource(pkg)
        main.postDelayed({
            host.browserControllers[pkg]?.let { c ->
                if (play && !host.isPlaying(c)) c.transportControls.play()
                else if (!play && host.isPlaying(c)) {
                    Log.i(TAG, "$pkg started by itself: paused, as before")
                    c.transportControls.pause()
                }
            }
        }, 1500)
    }

    private fun restoreAfterPrompt(now: Long) {
        val mon = promptRecovery as? PromptRecoveryState.Monitoring ?: return
        val app = host.sourcePkg
        if (app == null || !WheelInterceptController.handlesWheelKeys(app) || now - mon.at > 10 * 60_000) {
            promptRecovery = PromptRecoveryState.Idle
            return
        }
        if (!musicOverBluetooth(app)) {
            promptRecovery = PromptRecoveryState.Idle
            return
        }
        if (now - mon.at < 2_000) return
        if (appSounding(app)) {
            val nextSounding = mon.soundingTicks + 1
            if (nextSounding > 25) {
                Log.i(TAG, "$app playing for a while: music, source kept")
                promptRecovery = PromptRecoveryState.Idle
            } else {
                promptRecovery = mon.copy(quietTicks = 0, soundingTicks = nextSounding)
            }
            return
        }
        val nextQuiet = mon.quietTicks + 1
        if (nextQuiet < 2) {
            promptRecovery = mon.copy(quietTicks = nextQuiet, soundingTicks = 0)
            return
        }
        promptRecovery = PromptRecoveryState.Idle
        Log.i(TAG, "announcement from $app over: car source back to ${mon.from} (${if (mon.wasPlaying) "was playing" else "was paused, no play"})")
        autoSwitch(mon.from, "announcement over", play = mon.wasPlaying)
    }

    fun musicOverBluetooth(pkg: String): Boolean = try {
        File("/data/user/0/$pkg/shared_prefs/settings.xml").readText()
            .contains("name=\"music-via-bluetooth-v5\" value=\"true\"")
    } catch (_: Throwable) { false }

    private fun appSounding(pkg: String): Boolean = try {
        val ctx = host.appContext ?: throw IllegalStateException("no context")
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val pids = am.runningAppProcesses.orEmpty()
            .filter { it.processName == pkg || it.processName.startsWith("$pkg:") }
            .map { it.pid }
            .toSet()
        val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        pids.isNotEmpty() && audio.activePlaybackConfigurations.any { cfg ->
            val pid = cfg.javaClass.getMethod("getClientPid").invoke(cfg) as Int
            val state = cfg.javaClass.getMethod("getPlayerState").invoke(cfg) as Int
            pid in pids && state == 2
        }
    } catch (e: Throwable) {
        Log.w(TAG, "$pkg players unreadable: ${(e.cause ?: e).message}")
        true
    }

    fun btSource(): Boolean = app.mg4dash.system.BtAudio.phoneConnected() && (!projecting || diAutoOverBluetooth())

    private fun diAutoOverBluetooth(): Boolean {
        if (!appProjecting) return false
        val now = SystemClock.uptimeMillis()
        if (diAutoBtReadAt == 0L || now - diAutoBtReadAt > 10_000) {
            diAutoBtReadAt = now
            diAutoBt = listOf("com.drivehub.diauto.mg4", "app.mg4aa", "com.allgo.app.androidauto")
                .any { musicOverBluetooth(it) }
        }
        return diAutoBt
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun btConnected(): Boolean? = try {
        android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.getProfileConnectionState(11) ==
            android.bluetooth.BluetoothAdapter.STATE_CONNECTED
    } catch (_: Exception) { null }

    private fun appProjection(ctx: Context): Boolean = try {
        app.mg4dash.system.RunningTasks.snapshot(ctx, maxAgeMs = 800L).any { t ->
            listOfNotNull(t.baseActivity, t.topActivity).any { isProjectionScreen(it.className) }
        }
    } catch (_: Exception) { false }

    fun readUsbMounted(ctx: Context): Boolean = try {
        (ctx.getSystemService(Context.STORAGE_SERVICE) as android.os.storage.StorageManager).storageVolumes
            .any { it.isRemovable && it.state == android.os.Environment.MEDIA_MOUNTED }
    } catch (_: Exception) { false }

    fun watchProjection(ctx: Context) {
        io.launch {
            while (true) {
                val raw = app.mg4dash.system.Projection.session(ctx, publish = false)
                val s = if (raw is app.mg4dash.system.Projection.Session.Read && raw.target != null &&
                    app.mg4dash.system.ConnectionToggle.isOff(ctx, raw.target.packageName)
                ) app.mg4dash.system.Projection.Session.Read(null) else raw
                app.mg4dash.system.Projection.publish(s)
                val live = (s as? app.mg4dash.system.Projection.Session.Read)?.let { it.target != null }
                if (projectionLive == true && live == false) {
                    io.launch { delay(3_000); app.mg4dash.system.BtAudio.connectMusic(ctx) }
                }
                if (s is app.mg4dash.system.Projection.Session.Read && s.target != null) {
                    host.setCarPlay(s.target == app.mg4dash.system.Apps.CARPLAY)
                }
                if (live != projectionLive) {
                    Log.i(TAG, "projection: ${if (live == null) "unknown" else if (live) "phone connected" else "no phone"}")
                    projectionLive = live
                    main.post { host.reevaluate() }
                }
                val proj = appProjection(ctx)
                if (proj != appProjecting) {
                    Log.i(TAG, "Android Auto app (DiAuto…): ${if (proj) "phone connected" else "no phone"}")
                    appProjecting = proj
                    main.post { host.reevaluate() }
                }
                val bt = btConnected()
                if (bt != btLive) {
                    Log.i(TAG, "bluetooth audio: ${if (bt == null) "unknown" else if (bt) "phone connected" else "no phone"}")
                    btLive = bt
                    main.post { host.reevaluate() }
                    if (bt == true && SystemClock.uptimeMillis() < resumeBtUntil) {
                        resumeBtUntil = 0L
                        main.postDelayed({
                            if (host.sourcePkg == BT || host.pinnedPkg == BT) {
                                host.browserControllers[BT]?.takeIf { !host.isPlaying(it) }?.let {
                                    Log.i(TAG, "bluetooth back: play")
                                    it.transportControls.play()
                                }
                            }
                        }, 1_500)
                    }
                }
                ProjectionRelay.latestAaUsages = ProjectionRelay.aaUsages(host.appContext)
                usbMounted = readUsbMounted(ctx)
                host.prefs()?.let { watchStop(it) }
                main.post { autoSource() }
                delay(1_000)
            }
        }
    }

    // ── Startup Sequence ─────────────────────────────────────────────────────

    fun startSequence() {
        val p = host.prefs() ?: return
        if (!carStart || BuildConfig.MOCK) {
            Log.i(TAG, "no startup sequence (${if (BuildConfig.MOCK) "mock" else "MG4Dash restarted while the car was on"})")
            return
        }
        val want = startWanted(p)
        val mode = when (p.startSource) {
            0 -> StartupSequence.Mode.Auto(fallbackOrder(0, p))
            1 -> StartupSequence.Mode.Car
            else -> StartupSequence.Mode.Fixed(fallbackOrder(p.startSource, p).first())
        }
        userAt = null
        val pendingSeq = StartupSequence(mode, want, RADIO)
        soundConfigured = host.appContext?.let { app.mg4dash.sound.SoundTrigger.bootSoundConfigured(it) } == true
        app.mg4dash.sound.SoundTrigger.holdFocusAfterBoot = soundConfigured && !want
        Log.i(
            TAG,
            "startup sequence: source $mode, ${if (want) "play" else "pause"} (setting ${p.startPlayback}, " +
                "last ${p.lastPlaying}, before ${p.playingBefore}, frozen at READY off ${p.stopFrozen})",
        )
        waitForUse(pendingSeq)
    }

    private fun startWanted(p: Prefs) = when (p.startPlayback) {
        1 -> false
        2 -> true
        else -> StartupSequence.lastState(
            p.stopFrozen.takeIf { it >= 0 }?.let { it == 1 },
            p.lastPlaying,
            p.lastPlayingAt,
            p.playingBefore,
            p.aliveAt,
        )
    }

    private fun arm(why: String, byDriver: Boolean = false) {
        val waiting = bootArm as? BootArmState.WaitingForUse ?: return
        val now = SystemClock.uptimeMillis()
        bootArm = BootArmState.Armed(seq = waiting.seq, startedAt = now)
        Log.i(TAG, "car in use ($why): startup sequence armed")
        if (byDriver) {
            userAt = now
            app.mg4dash.sound.SoundTrigger.useGivenUp()
        } else {
            host.appContext?.let { app.mg4dash.sound.SoundTrigger.useStarted(it) }
        }
        seqStep()
    }

    private fun waitForUse(pendingSeq: StartupSequence) {
        val ctx = host.appContext ?: return
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        bootArm = BootArmState.WaitingForUse(seq = pendingSeq, waitedAt = SystemClock.uptimeMillis())
        io.launch {
            var logged = false
            while (bootArm is BootArmState.WaitingForUse) {
                if (SystemClock.uptimeMillis() - startedAt > USE_WAIT_MS) {
                    main.post {
                        if (bootArm !is BootArmState.WaitingForUse) return@post
                        bootArm = BootArmState.GivenUp
                        app.mg4dash.sound.SoundTrigger.useGivenUp()
                        Log.i(TAG, "car never in use within 5 min: no startup sequence, no startup sound (#133)")
                    }
                    return@launch
                }
                val interactive = try { pm.isInteractive } catch (_: Exception) { true }
                val ready = if (interactive) try { app.mg4dash.car.ReadyState.ready() } catch (_: Exception) { null } else null
                if (carInUse(interactive, ready)) {
                    main.post { arm("READY") }
                    return@launch
                }
                if (!logged) {
                    logged = true
                    Log.i(TAG, "startup sequence waits for the car in use (screen ${if (interactive) "on" else "off"}, READY $ready)")
                }
                delay(1_000)
            }
        }
    }

    private fun phoneDecides(pkg: String?): Boolean =
        ProjectionRelay.isAndroidAuto(pkg) || WheelInterceptController.handlesWheelKeys(pkg)

    fun seqStep() {
        val state = bootArm as? BootArmState.Armed ?: return
        val s = state.seq
        if (s.done || stepping) return
        val seqT0 = state.startedAt
        stepping = true
        try {
            val up = SystemClock.uptimeMillis()
            val snd = app.mg4dash.sound.SoundTrigger
            val shown = MediaHub.now.value.packageName
            val input = StartupSequence.Input(
                now = up - seqT0,
                soundExpected = soundConfigured || snd.bootSoundExpected,
                soundBusy = if (soundConfigured && !snd.bootSoundExpected) true else snd.bootSoundBusy(up),
                soundEndAt = snd.bootSoundUntil.takeIf { snd.bootSoundExpected && it != 0L && up >= it }?.let { it - seqT0 },
                available = host.availableSources().filterNot { it == AA_MBS && host.carPlay },
                carSource = host.effectiveSource(),
                projectionLast = projectionLastAtStart,
                playing = host.nowAvailable && host.realPlaying() && !phoneDecides(shown) && !phoneDecides(host.sourcePkg),
                userAt = userAt?.let { maxOf(0L, it - seqT0) },
                phoneDecides = { phoneDecides(it) || WheelInterceptController.handlesWheelKeys(host.sourcePkg) },
            )
            for (a in s.step(input)) when (a) {
                is StartupSequence.Action.Switch -> {
                    if (!s.wantPlay && !phoneDecides(a.pkg) && a.pkg in CAR_SOURCES) {
                        host.appContext?.let {
                            app.mg4dash.sound.SoundTrigger.silenceForPause(it)
                            silence = PauseSilence(up, app.mg4dash.sound.SoundTrigger.SILENCE_MAX_MS)
                        }
                    }
                    seqSwitch(a.pkg)
                    s.fixedTarget?.takeIf { it != a.pkg && a.pkg in CAR_SOURCES }?.let { setFixedLost(it, a.pkg) }
                }
                StartupSequence.Action.Play -> host.setPlaying(true, "startup", s.target)
                StartupSequence.Action.Pause -> {
                    host.setPlaying(false, "startup", s.target)
                    if (soundConfigured) main.postDelayed({ app.mg4dash.sound.SoundTrigger.releaseBootFocus() }, 1_000)
                }
            }
            silence?.let { w ->
                val playingNow = host.nowAvailable && host.realPlaying()
                if (s.done || w.over(SystemClock.uptimeMillis(), playingNow)) {
                    app.mg4dash.sound.SoundTrigger.endSilence(if (s.done) "sequence over" else if (playingNow) "time" else "paused")
                    silence = null
                }
            }
            if (s.done) Log.i(TAG, "startup sequence over: ${s.endedBy} (source ${s.target})")
        } finally {
            stepping = false
        }
    }

    private fun seqSwitch(pkg: String) {
        Log.i(TAG, "startup source: $pkg (car on ${host.effectiveSource()})")
        host.setPinnedPkg(pkg)
        autoTarget = null
        autoSwitchAt = SystemClock.uptimeMillis()
        main.post { host.reevaluate() }
        if (pkg in CAR_SOURCES) host.activateSource(pkg)
    }

    fun recordPlayback(p: Prefs) {
        if (!host.nowAvailable) return
        val playing = host.realPlaying()
        if (playing == p.lastPlaying) return
        p.playingBefore = p.lastPlaying
        p.lastPlaying = playing
        p.lastPlayingAt = System.currentTimeMillis()
        main.removeCallbacks(pauseOutlived)
        if (!playing) main.postDelayed(pauseOutlived, StartupSequence.SHUTDOWN_PAUSE_MS)
    }

    private fun watchStop(p: Prefs) {
        val r = try { app.mg4dash.car.ReadyState.ready() } catch (_: Exception) { null } ?: return
        if (r && p.stopFrozen != -1) p.stopFrozen = -1
        if (lastReady == true && !r && app.mg4dash.car.ReadyState.inPark() != false) {
            p.stopFrozen = if (p.lastPlaying) 1 else 0
            Log.i(TAG, "car out of READY in P: playback state kept as ${if (p.lastPlaying) "playing" else "paused"}")
        }
        lastReady = r
        val inCall = host.appContext?.let { try { app.mg4dash.ui.Fullscreen.inCall(it) } catch (_: Exception) { false } } == true
        when (readyPause.step(p.pauseOutOfReady, r, host.nowAvailable && MediaHub.now.value.playing, inCall, p.startPlayback)) {
            ReadyPause.Do.PAUSE -> main.post { host.setPlaying(false, "car out of READY") }
            ReadyPause.Do.RESUME -> main.post { host.setPlaying(true, "READY again after its pause") }
            null -> {}
        }
    }

    companion object {
        private const val TAG = "Media"
        private const val RADIO = "com.saicmotor.radio"
        private const val BT = "com.android.bluetooth"
        private const val USB = "com.saicmotor.media"
        private const val AA_MBS = ProjectionRelay.AA_MBS
        private const val RECENT_CAR_MS = 60_000L
        const val USER_PICK_MS = 3_000L

        internal val CAR_SOURCES = listOf(RADIO, BT, USB)
        internal const val AA_GONE_MS = 15_000L
        internal const val PROJECTION_GRACE_MS = 5 * 60_000L
        internal const val USE_WAIT_MS = 5 * 60_000L

        internal fun fallbackOrder(mode: Int, p: Prefs): List<String> = when (StartSource.of(mode)) {
            StartSource.AUTO -> (p.sourceHistory + RADIO).distinct()
            StartSource.CAR, StartSource.RADIO -> listOf(RADIO)
            StartSource.BT -> listOf(BT, RADIO)
            StartSource.USB -> listOf(USB, RADIO)
            StartSource.PROJECTION -> listOf(AA_MBS, RADIO)
        }

        internal fun fixedSourceBack(
            mode: Int,
            target: String,
            lost: String?,
            replacedBy: String?,
            shown: String?,
            lostStable: Boolean,
            btAllowed: Boolean = true,
        ): Boolean =
            mode >= 2 && lost != null && lost == target && replacedBy != null && shown == replacedBy && lostStable &&
                !(lost == BT && !btAllowed)

        internal fun goneAfter(pkg: String, androidAuto: Boolean): Long =
            if (androidAuto) AA_GONE_MS else 1_000L

        internal fun btBackAllowed(projecting: Boolean, now: Long, seenAt: Long): Boolean =
            !projecting && (seenAt <= 0L || now - seenAt >= PROJECTION_GRACE_MS)

        internal fun carSourceUnderAa(
            cur: String,
            playedAt: Map<String, Long>,
            avail: List<String>,
            now: Long,
            aaMediaAt: Long?,
            usagesRead: Boolean,
        ): Pair<String, Boolean>? {
            if (cur != AA_MBS) return null
            val (pkg, at) = listOf(USB, BT).filter { it in avail }
                .mapNotNull { p -> playedAt[p]?.takeIf { it <= now }?.let { p to it } }
                .maxByOrNull { it.second } ?: return null
            val recent = now - at <= RECENT_CAR_MS
            val under = if (usagesRead) aaMediaAt == null || aaMediaAt < at else recent
            return if (under) pkg to recent else null
        }

        internal fun replacement(order: List<String>, cur: String, avail: List<String>, carPlay: Boolean): String? =
            order.firstOrNull { it != cur && it in avail && (it in CAR_SOURCES || it == AA_MBS && !carPlay) }

        internal fun betterSource(order: List<String>, cur: String, ready: (String) -> Boolean): String? {
            val target = order.firstOrNull(ready) ?: return null
            if (target == cur) return null
            val curRank = order.indexOf(cur)
            return target.takeIf { curRank >= 0 && order.indexOf(it) < curRank }
        }

        internal fun isProjectionScreen(className: String): Boolean =
            className.endsWith(".AapProjectionActivity") || className == "com.allgo.app.androidauto.ProjectionActivity"

        internal fun isCarStart(elapsedMs: Long): Boolean = elapsedMs < 5 * 60_000

        internal fun carInUse(interactive: Boolean, ready: Boolean?): Boolean = interactive && ready == true

        internal fun usbHeldBySound(soundRecent: Boolean, usbMounted: Boolean): Boolean = soundRecent && !usbMounted

        internal fun radioTakesBack(src: String?, pick: String?, sinceMs: Long, retried: Boolean): Boolean =
            src == RADIO && pick != null && pick != RADIO && pick in CAR_SOURCES && sinceMs in 0 until USER_PICK_MS && !retried
    }
}
