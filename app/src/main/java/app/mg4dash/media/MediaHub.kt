package app.mg4dash.media

import com.saicmotor.common.CommandParcelable as SaicCommand
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import app.mg4dash.BuildConfig
import app.mg4dash.system.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.net.URLDecoder

/**
 * Current player facade, whatever the source (integrated DAB/FM radio, Bluetooth, USB, Android Auto, CarPlay…).
 * Delegates projection Binder relay to [ProjectionRelay], automatic source & startup policy to [SourcePolicyEngine],
 * and steering-wheel interception to [WheelInterceptController].
 */
object MediaHub {
    private const val TAG = "Media"
    /** Text key Radio Dash puts in its metadata: "logo" when the picture is the FM station's logo (#210). */
    const val ART_KIND = "radiodash.art_kind"

    data class NowPlaying(
        val available: Boolean = false,
        val packageName: String? = null,
        val source: String = "",
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val art: Bitmap? = null,
        val playing: Boolean = false,
        val durationMs: Long = 0,
        val positionMs: Long = 0,
        /** The player's position step: 1000 when it reports whole seconds (AllGo), 0 when precise. */
        val positionStepMs: Long = 0,
        /**
         * The position as the player last reported it, before moving it on by the time since (-1: unknown).
         */
        val positionReportedMs: Long = -1,
        /** FM or AM radio: [artist] holds the frequency, if the title is the station name. */
        val analog: Boolean = false,
        /** RDS text of the FM station, sent by Radio Dash. */
        val radioText: String = "",
        /** Android Auto connected (its player has something to show): the AA chip is offered. */
        val androidAuto: Boolean = false,
        /** Android Auto is currently playing navigation guidance or assistant speech. */
        val androidAutoSpeaking: Boolean = false,
        /** [art] is a station logo sent by Radio Dash (#210): it may be one colour or see-through, and is never a cover. */
        val artLogo: Boolean = false,
    )

    private val _now = MutableStateFlow(NowPlaying())
    val now: StateFlow<NowPlaying> = _now

    private val main = Handler(Looper.getMainLooper())
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appContext: Context? = null
    private var manager: MediaSessionManager? = null
    private var current: MediaController? = null
    private var lastArtKey: String? = null
    @Volatile private var artTries = 0
    @Volatile private var lastArtUri: String? = null
    @Volatile private var artPending = false

    private val browserControllers = mutableMapOf<String, MediaController>()
    private val browsers = mutableMapOf<String, MediaBrowser>()
    private val watched = mutableSetOf<MediaSession.Token>()
    private val emptySince = mutableMapOf<String, Long>()
    @Volatile private var lastCandidates: List<MediaController> = emptyList()
    private val appsPlaying = mutableSetOf<String>()

    private val wheelController = WheelInterceptController(
        main = main,
        io = io,
        host = object : WheelInterceptController.Host {
            override val appContext: Context? get() = this@MediaHub.appContext
            override val current: MediaController? get() = this@MediaHub.current
            override val sourcePkg: String? get() = this@MediaHub.sourcePkg
            override val lastCandidates: List<MediaController> get() = this@MediaHub.lastCandidates
            override val browserControllers: Map<String, MediaController> get() = this@MediaHub.browserControllers
            override fun otherAppShown(): Boolean = this@MediaHub.otherAppShown()
            override fun isPlaying(c: MediaController): Boolean = this@MediaHub.isPlaying(c)
            override fun setPinnedPkg(pkg: String?) { this@MediaHub.pinnedPkg = pkg }
            override fun setSourcePkg(pkg: String?) { this@MediaHub.sourcePkg = pkg }
            override fun userAction(why: String) = policy.userAction(why)
            override fun watchCarPlaySkip(what: String) = this@MediaHub.watchCarPlaySkip(what)
            override fun switchTo(pkg: String, play: Boolean) = this@MediaHub.switchTo(pkg, play)
        },
    )

    private val policy = SourcePolicyEngine(
        main = main,
        io = io,
        host = object : SourcePolicyEngine.Host {
            override val appContext: Context? get() = this@MediaHub.appContext
            override val current: MediaController? get() = this@MediaHub.current
            override val sourcePkg: String? get() = this@MediaHub.sourcePkg
            override val pinnedPkg: String? get() = this@MediaHub.pinnedPkg
            override val browserControllers: Map<String, MediaController> get() = this@MediaHub.browserControllers
            override val lastCandidates: List<MediaController> get() = this@MediaHub.lastCandidates
            override val carPlay: Boolean get() = ProjectionRelay.carPlay
            override val nowAvailable: Boolean get() = _now.value.available
            override fun setCarPlay(v: Boolean) = ProjectionRelay.setCarPlay(v, main) { appContext }
            override fun setSourcePkg(pkg: String?) { this@MediaHub.sourcePkg = pkg }
            override fun setPinnedPkg(pkg: String?) { this@MediaHub.pinnedPkg = pkg }
            override fun prefs() = this@MediaHub.prefs()
            override fun availableSources() = this@MediaHub.availableSources()
            override fun otherAppShown() = this@MediaHub.otherAppShown()
            override fun isPlaying(c: MediaController) = this@MediaHub.isPlaying(c)
            override fun realPlaying() = this@MediaHub.realPlaying()
            override fun playingState() = this@MediaHub.playingState()
            override fun effectiveSource() = this@MediaHub.effectiveSource()
            override fun reevaluate() = this@MediaHub.reevaluate()
            override fun activateSource(pkg: String, playIntegratedRadio: Boolean) =
                this@MediaHub.activateSource(pkg, playIntegratedRadio)
            override fun setPlaying(want: Boolean, why: String, pkg: String?) =
                this@MediaHub.setPlaying(want, why, pkg)
        },
    )

    /** Single emitter so [CarAudioSourceCoordinator] never keeps stale `otherSessionPlaying` state across source switches. */
    private fun emitNow(np: NowPlaying) {
        _now.value = np
        val pkg = np.packageName.orEmpty()
        val otherPlaying = pkg.isNotBlank() &&
            pkg != appContext?.packageName &&
            pkg != RADIO &&
            app.mg4dash.radio.core.ClusterPolicy.isOtherPlayingSession(
                pkg,
                np.playing,
                app.mg4dash.radio.bridge.BridgeInstall.A9_PKG,
            )
        CarAudioSourceCoordinator.updateSession(
            activePackage = pkg,
            otherSessionPlaying = otherPlaying,
            projecting = phoneProjecting,
        )
    }

    fun start(context: Context) {
        if (app.mg4dash.system.Maintenance.blocks(context, "MediaHub")) return
        appContext = context.applicationContext
        ProjectionRelay.attachContext { appContext }
        if (!BuildConfig.MOCK) {
            context.applicationContext.let { c ->
                main.postDelayed({ Thread { app.mg4dash.car.CarMediaMute.restoreAtStart(c) }.start() }, 8_000)
            }
        }
        if (BuildConfig.MOCK) {
            emitNow(NowPlaying(true, RADIO, "RADIO DAB", "Radio Example", "Morning show", "DAB+ · 11B", mockLogo(), true, androidAuto = true))
            return
        }
        val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        manager = msm
        try {
            msm.addOnActiveSessionsChangedListener({ reevaluate() }, null, main)
        } catch (e: SecurityException) {
            Log.w(TAG, "MEDIA_CONTENT_CONTROL denied (system uid required): ${e.message}")
        }
        BROWSERS.filterNot { serviceMedia && it.packageName == USB }.forEach { connectBrowser(it) }
        if (serviceMedia) {
            SaicMedia.connect(context)
            main.postDelayed(object : Runnable {
                override fun run() {
                    io.launch {
                        val before = SaicMedia.last; SaicMedia.refresh()
                        if (SaicMedia.last != before) main.post {
                            if (usbTakesTheBar(before?.playing, SaicMedia.last?.playing, ProjectionRelay.carPlay, pinnedPkg, sourcePkg)) {
                                selectProjectionSource()
                            }
                            reevaluate()
                        }
                    }
                    main.postDelayed(this, 2_000)
                }
            }, 1_000)
        }
        if (legacyRadio) {
            SaicRadio.connect(context)
            main.postDelayed(object : Runnable {
                override fun run() {
                    io.launch {
                        val before = SaicRadio.last; SaicRadio.refresh()
                        if (SaicRadio.last != before) main.post { reevaluate() }
                    }
                    main.postDelayed(this, 2_000)
                }
            }, 1_000)
        }
        ProjectionRelay.bindAndroidAuto(appContext)
        app.mg4dash.car.ReadyState.init(context)
        policy.startSequence()
        policy.watchProjection(context.applicationContext)
        watchAudioSource(context)
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
            var wasRadioPlaying = false
            app.mg4dash.radio.RadioEngine.state.collect { st ->
                if (app.mg4dash.radio.RadioEngine.isTunerActive()) {
                    if (st.playing && !wasRadioPlaying && isAndroidAuto(pin?.first)) {
                        pinnedPkg = null
                    }
                    wasRadioPlaying = st.playing
                    if (radioShown) publishRadio() else reevaluate()
                } else {
                    wasRadioPlaying = false
                }
            }
        }
        reevaluate()
        main.postDelayed(object : Runnable {
            override fun run() { checkStaleBrowsers(); reevaluate(); main.postDelayed(this, 5_000) }
        }, 5_000)
    }

    // ── Active / Pinned Source State ─────────────────────────────────────────

    @Volatile private var sourcePkg: String? = null
        set(v) { if (v != field && field != USB) sourceBeforeUsb = field; field = v }
    @Volatile private var sourceBeforeUsb: String? = null

    private var pinnedPkg: String?
        get() = pin?.let { (pkg, at) ->
            pinShown(pkg, at, sourcePkg, android.os.SystemClock.uptimeMillis(), sourceTold, aaAvailable = !gone(pkg))
                .also { if (it == null) pin = null }
        }
        set(v) {
            pin = v?.let { it to android.os.SystemClock.uptimeMillis() }
            if (v != null && sourceTold && !isAndroidAuto(v)) main.postDelayed({ reevaluate() }, PIN_CONFIRM_MS + 50)
        }
    @Volatile private var pin: Pair<String, Long>? = null
    @Volatile private var sourceTold = false
    internal const val PIN_CONFIRM_MS = 6_000L

    internal fun pinShown(
        pkg: String,
        at: Long,
        source: String?,
        now: Long,
        sourceTold: Boolean,
        aaAvailable: Boolean = true,
    ): String? =
        pkg.takeIf {
            if (isAndroidAuto(pkg)) aaAvailable
            else !sourceTold || !carSource(pkg) || source == pkg || now - at < PIN_CONFIRM_MS
        }

    internal fun carSource(pkg: String): Boolean =
        pkg == RADIO || pkg == RADIO_DAB || pkg == BT || pkg == USB ||
            pkg == AA_MBS || pkg.startsWith("com.allgo.") || isAndroidAuto(pkg)

    @Volatile private var aaUnconfirmed = false
    @Volatile private var sourceBeforeAa: String? = null

    private fun effectiveSource(candidates: List<MediaController> = lastCandidates): String? {
        if (sourcePkg == USB && usbHeldBySound(app.mg4dash.sound.SoundTrigger.bootSoundRecent(2_000), USB in availableSources())) {
            return sourceBeforeUsb
        }
        if (sourcePkg != AA_MBS || !aaUnconfirmed) return sourcePkg
        val aaPlaying = candidates.any { isAndroidAuto(it.packageName) && it.playbackState?.state == PlaybackState.STATE_PLAYING }
        if (!aaPlaying) return sourceBeforeAa
        Log.i(TAG, "Android Auto is playing media: Android Auto source confirmed")
        aaUnconfirmed = false; sourceBeforeAa = null; pinnedPkg = null
        return sourcePkg
    }

    /** Shows the given source without opening its app. */
    fun select(pkg: String) {
        if (BuildConfig.MOCK) return
        sourceRequest++
        bandTarget = null
        policy.userAction("source $pkg picked")
        policy.remember(pkg)
        policy.clearAutoTarget()
        pinnedPkg = pkg
        policy.setFixedLost(null, null)
        main.post { reevaluate() }
    }

    private fun prefs() = appContext?.let { app.mg4dash.system.Prefs(it) }

    /** Reflected by StartupPropsTest — keep exact signature on MediaHub. */
    private fun fallbackOrder(mode: Int, p: app.mg4dash.system.Prefs): List<String> =
        SourcePolicyEngine.fallbackOrder(mode, p)

    private fun gone(pkg: String?): Boolean =
        (isAndroidAuto(pkg) && ProjectionRelay.aaGone(policy.projectionLive)) || (policy.btLive == false && pkg == BT)

    fun playingNow(): Boolean = current?.let { isPlaying(it) } == true
    fun resumeOnBluetooth() = policy.resumeOnBluetooth()
    val phoneProjecting: Boolean get() = policy.projecting
    val waitingForUse: Boolean get() = policy.waitingForUse
    fun connectionCut(pkg: String) = policy.connectionCut(pkg)

    fun androidAutoAvailable(): Boolean {
        if (ProjectionRelay.aaGone(policy.projectionLive)) return false
        val c = browserControllers[AA_MBS] ?: return false
        val st = c.playbackState?.state ?: PlaybackState.STATE_NONE
        return st != PlaybackState.STATE_NONE || c.metadata != null || sourcePkg == AA_MBS
    }

    fun otherAppShown(): Boolean = !radioShown && current?.packageName?.let {
        it != RADIO && it != BT && it != USB && !isAndroidAuto(it) && !it.startsWith("com.allgo.")
    } == true

    // ── Delegated Policy / Relay / Wheel Helpers (kept for tests) ────────────

    internal fun fixedSourceBack(mode: Int, target: String, lost: String?, replacedBy: String?, shown: String?, lostStable: Boolean, btAllowed: Boolean = true) =
        SourcePolicyEngine.fixedSourceBack(mode, target, lost, replacedBy, shown, lostStable, btAllowed)
    internal fun goneAfter(pkg: String, androidAuto: Boolean) = SourcePolicyEngine.goneAfter(pkg, androidAuto)
    internal const val AA_GONE_MS = SourcePolicyEngine.AA_GONE_MS
    internal fun btBackAllowed(projecting: Boolean, now: Long, seenAt: Long) = SourcePolicyEngine.btBackAllowed(projecting, now, seenAt)
    internal const val PROJECTION_GRACE_MS = SourcePolicyEngine.PROJECTION_GRACE_MS
    internal fun carSourceUnderAa(cur: String, playedAt: Map<String, Long>, avail: List<String>, now: Long, aaMediaAt: Long?, usagesRead: Boolean) =
        SourcePolicyEngine.carSourceUnderAa(cur, playedAt, avail, now, aaMediaAt, usagesRead)
    internal fun realMediaUsage(usage: Int) = ProjectionRelay.realMediaUsage(usage)
    internal const val AA_MUSIC_HOLD_MS = ProjectionRelay.AA_MUSIC_HOLD_MS
    internal fun aaNoPhone(live: Boolean?, musicAt: Long, now: Long) = ProjectionRelay.aaNoPhone(live, musicAt, now)
    internal fun replacement(order: List<String>, cur: String, avail: List<String>, carPlay: Boolean) =
        SourcePolicyEngine.replacement(order, cur, avail, carPlay)
    internal fun betterSource(order: List<String>, cur: String, ready: (String) -> Boolean) =
        SourcePolicyEngine.betterSource(order, cur, ready)
    internal fun isProjectionScreen(className: String) = SourcePolicyEngine.isProjectionScreen(className)
    internal fun isCarStart(elapsedMs: Long) = SourcePolicyEngine.isCarStart(elapsedMs)
    internal fun carInUse(interactive: Boolean, ready: Boolean?) = SourcePolicyEngine.carInUse(interactive, ready)
    internal const val USE_WAIT_MS = SourcePolicyEngine.USE_WAIT_MS
    internal fun usbHeldBySound(soundRecent: Boolean, usbMounted: Boolean) = SourcePolicyEngine.usbHeldBySound(soundRecent, usbMounted)
    internal fun radioTakesBack(src: String?, pick: String?, sinceMs: Long, retried: Boolean) =
        SourcePolicyEngine.radioTakesBack(src, pick, sinceMs, retried)

    internal const val WHEEL_PAUSE_STICKS_MS = WheelInterceptController.WHEEL_PAUSE_STICKS_MS
    internal const val WHEEL_SILENCE_MAX_MS = WheelInterceptController.WHEEL_SILENCE_MAX_MS
    internal const val WHEEL_SILENCE_TAIL_MS = WheelInterceptController.WHEEL_SILENCE_TAIL_MS
    internal fun wheelPlayingAtPress(says: Boolean, playPause: Boolean, pausedByWheel: Boolean, sincePauseMs: Long) =
        WheelInterceptController.wheelPlayingAtPress(says, playPause, pausedByWheel, sincePauseMs)
    internal fun wheelReplay(playPause: Boolean, wasPlaying: Boolean) = WheelInterceptController.wheelReplay(playPause, wasPlaying)
    internal fun wheelSwitchPlays(playPause: Boolean, replay: Boolean) = WheelInterceptController.wheelSwitchPlays(playPause, replay)
    internal fun wheelCardKeptOn(src: String?, recentBack: String?) = WheelInterceptController.wheelCardKeptOn(src, recentBack)
    internal fun wheelSilenceEndsIn(src: String?) = WheelInterceptController.wheelSilenceEndsIn(src)
    internal fun wheelSkipLeftToAndroidAuto(source: String?) = WheelInterceptController.wheelSkipLeftToAndroidAuto(source)

    fun wheelPressed(forward: Boolean?, playPause: Boolean = false) = wheelController.wheelPressed(forward, playPause)
    fun wheelReleased(forward: Boolean): Boolean = wheelController.wheelReleased(forward)
    fun isAndroidAuto(pkg: String?) = ProjectionRelay.isAndroidAuto(pkg)
    fun androidAutoPlaying() = wheelSkipLeftToAndroidAuto(current?.packageName)

    internal var cpService: android.os.IBinder?
        get() = ProjectionRelay.cpService
        set(v) { ProjectionRelay.cpService = v }
    internal var cpBinding: Boolean
        get() = ProjectionRelay.cpBinding
        set(v) { ProjectionRelay.cpBinding = v }
    internal var cpNullAt: Long
        get() = ProjectionRelay.cpNullAt
        set(v) { ProjectionRelay.cpNullAt = v }
    internal val cpConnection: android.content.ServiceConnection get() = ProjectionRelay.cpConnection
    internal fun cpCall(tx: Int, vararg args: Int): Boolean = ProjectionRelay.cpCall(appContext, tx, *args)
    var lyricsCardShown: Boolean
        get() = ProjectionRelay.lyricsCardShown
        set(v) { ProjectionRelay.lyricsCardShown = v }
    var karaokeShown: Boolean
        get() = ProjectionRelay.karaokeShown
        set(v) { ProjectionRelay.karaokeShown = v }
    internal fun skipCheck(before: String, shown: String, sessions: List<String?>) = ProjectionRelay.skipCheck(before, shown, sessions)
    internal fun carPlayTaken(saicSource: Int?, followed: String?) = ProjectionRelay.carPlayTaken(saicSource, followed)
    internal fun usbTakesTheBar(wasPlaying: Boolean?, playing: Boolean?, carPlay: Boolean, pinned: String?, source: String?) =
        ProjectionRelay.usbTakesTheBar(wasPlaying, playing, carPlay, pinned, source)
    internal fun handoverRetry(taken: Boolean, fromRadio: Boolean, radioPlaying: Boolean, attempt: Int) =
        ProjectionRelay.handoverRetry(taken, fromRadio, radioPlaying, attempt)
    internal fun pauseAaBeforeSwitch(target: String, aaPlaying: Boolean, carPlay: Boolean) =
        ProjectionRelay.pauseAaBeforeSwitch(target, aaPlaying, carPlay)
    internal fun shouldRelayWheelPlayToAa(pkg: String?, carPlay: Boolean, radioShown: Boolean, usbShown: Boolean, playing: Boolean, sourcePkg: String?, aaEverPlayed: Boolean) =
        ProjectionRelay.shouldRelayWheelPlayToAa(pkg, carPlay, radioShown, usbShown, playing, sourcePkg, aaEverPlayed)

    private fun watchCarPlaySkip(what: String) = ProjectionRelay.watchCarPlaySkip(
        what = what,
        main = main,
        current = { current },
        allCandidates = { lastCandidates },
        browserController = { browserControllers[it] },
        shownTrack = { "${_now.value.title}|${_now.value.artist}" },
        repairAfterSkip = { repairAfterSkip() },
    )

    internal fun repairAfterSkip() {
        watched.clear()
        reevaluate()
    }

    private fun selectProjectionSource(attempt: Int = 0) = ProjectionRelay.selectProjectionSource(
        attempt = attempt,
        ctx = appContext,
        main = main,
        io = io,
        serviceMedia = serviceMedia,
        sourceRequest = { sourceRequest },
        sourcePkg = { sourcePkg },
        pinnedPkg = { pinnedPkg },
        radioShown = { radioShown },
        radioPlaying = { radioPlaying() },
        pauseRadio = { pauseRadio() },
    )

    fun openCarPlayNowPlaying(): Boolean = ProjectionRelay.openCarPlayNowPlaying(
        ctx = appContext,
        main = main,
        radioShown = radioShown,
        projectionLive = policy.projectionLive,
        currentPkg = current?.packageName,
    )

    // ── Source Playback Helpers ──────────────────────────────────────────────

    private fun realPlaying(): Boolean = when {
        radioShown -> if (app.mg4dash.radio.RadioEngine.isTunerActive()) app.mg4dash.radio.RadioEngine.state.value.playing else SaicRadio.last?.playing == true
        usbShown -> SaicMedia.last?.playing == true
        else -> current?.let { isPlaying(it) } == true
    }

    private fun playingState(): Boolean = _now.value.available && realPlaying()

    internal enum class PlayRoute { CONTROLLER, SAIC_RADIO, SAIC_USB, CURRENT, SKIP }

    internal fun playDecision(
        pkg: String?,
        hasController: Boolean,
        legacyRadio: Boolean,
        serviceMedia: Boolean,
        usbShown: Boolean,
        radioShown: Boolean,
    ): PlayRoute = when {
        pkg != null && pkg == RADIO && legacyRadio -> PlayRoute.SAIC_RADIO
        pkg != null && pkg == USB && serviceMedia && !hasController -> PlayRoute.SAIC_USB
        pkg != null && !hasController -> PlayRoute.SKIP
        hasController -> PlayRoute.CONTROLLER
        usbShown -> PlayRoute.SAIC_USB
        radioShown -> PlayRoute.SAIC_RADIO
        else -> PlayRoute.CURRENT
    }

    private fun setPlaying(want: Boolean, why: String, pkg: String? = null) {
        val c0 = pkg?.let { p -> browserControllers[p] ?: lastCandidates.firstOrNull { it.packageName == p } }
        when (playDecision(pkg, c0 != null, legacyRadio, serviceMedia, usbShown, radioShown)) {
            PlayRoute.SKIP -> {
                Log.i(TAG, "$why: ${if (want) "play" else "pause"} skipped, $pkg not ready yet")
                return
            }
            PlayRoute.SAIC_RADIO -> {
                Log.i(TAG, "$why: ${if (want) "play" else "pause"} on ${pkg ?: _now.value.packageName} (SAIC/integrated radio)")
                if (app.mg4dash.radio.RadioEngine.isTunerActive()) {
                    if (want) app.mg4dash.radio.RadioEngine.play() else app.mg4dash.radio.RadioEngine.pause()
                } else {
                    radioCommand { if (want) SaicRadio.play() else SaicRadio.pause() }
                }
                return
            }
            PlayRoute.SAIC_USB -> {
                Log.i(TAG, "$why: ${if (want) "play" else "pause"} on ${pkg ?: _now.value.packageName} (SAIC USB)")
                usbCommand { if (want) SaicMedia.usbPlay() else SaicMedia.usbPause() }
                return
            }
            PlayRoute.CONTROLLER, PlayRoute.CURRENT -> {
                val c = c0 ?: current ?: return
                Log.i(TAG, "$why: ${if (want) "play" else "pause"} on ${c.packageName}")
                if (isAndroidAuto(c.packageName)) {
                    ProjectionRelay.aaControl(
                        appContext,
                        c,
                        if (want) ProjectionRelay.AA_CMD_PLAY else ProjectionRelay.AA_CMD_PAUSE,
                        if (want) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE,
                    )
                    return
                }
                if (want) c.transportControls.play() else c.transportControls.pause()
                force(c.packageName, want)
            }
        }
    }

    // ── Source Menu / Bands / Switching ──────────────────────────────────────

    fun availableSources(): List<String> {
        if (BuildConfig.MOCK) return listOf(RADIO, BT, AA_MBS)
        val ctx = appContext ?: return emptyList()
        val order = listOf(RADIO, BT, USB, AA_MBS)
        return order.filter { pkg ->
            when (pkg) {
                BT -> policy.btSource()
                USB -> policy.usbMounted ?: policy.readUsbMounted(ctx).also { policy.usbMounted = it }
                AA_MBS -> androidAutoAvailable()
                else -> true
            }
        } + otherPlayers()
    }

    private fun otherPlayers(): List<String> = lastCandidates.filter { c ->
        val pkg = c.packageName
        pkg != appContext?.packageName && !pkg.startsWith("com.saicmotor.") && pkg != BT &&
            !pkg.startsWith("com.allgo.") && !gone(pkg) &&
            ((c.playbackState?.state ?: PlaybackState.STATE_NONE) != PlaybackState.STATE_NONE || c.metadata != null)
    }.map { it.packageName }.distinct()

    fun currentSource(): String? {
        val pkg = if (radioShown) RADIO else if (usbShown) USB else current?.packageName?.let { if (isAndroidAuto(it)) AA_MBS else it }
        return if (pkg == RADIO && radioBandsSplit()) {
            bandTarget ?: currentBandSource() ?: if (app.mg4dash.radio.RadioEngine.hasDabModule()) RADIO_DAB else RADIO_FM
        } else pkg
    }

    const val RADIO_DAB = "com.saicmotor.radio#dab"
    const val RADIO_FM = "com.saicmotor.radio#fm"
    const val RADIO_AM = "com.saicmotor.radio#am"
    private const val ACTION_NEXT_BAND = "__ACTION_NEXT_SOURCE__"
    private const val ACTION_SET_BAND = "__ACTION_SET_BAND__"
    private const val FLAG_SET_BAND = "radiodash.set_band"
    private const val BAND_RETRY_MS = 800L
    private const val DIRECT_BAND_TRIES = 8

    private val radioDashInstalled: Boolean get() = app.mg4dash.radio.RadioEngine.isTunerActive()

    fun radioDashUpdated() {
        if (appContext == null) return
        main.post { reevaluate() }
    }

    @Volatile private var bandTarget: String? = null
    @Volatile private var sourceRequest = 0L

    private fun radioBandsSplit(): Boolean =
        radioDashInstalled && prefs()?.radioDashBands == true &&
            radioBands(radioAmOn(), dab = app.mg4dash.radio.RadioEngine.hasDabModule()).size > 1

    private fun radioAmOn() = prefs()?.radioDashAm == true &&
        (app.mg4dash.system.Firmware.family != app.mg4dash.system.Firmware.Family.A9 ||
            (radioDashInstalled && !app.mg4dash.radio.RadioEngine.hasDabModule()))

    fun radioDashNeedsWheelKeys(): Boolean {
        if (app.mg4dash.system.Firmware.family != app.mg4dash.system.Firmware.Family.LEGACY) return false
        if (!radioDashInstalled || !(current?.packageName == RADIO || radioShown)) return false
        val radioPlaying = app.mg4dash.radio.RadioEngine.isTunerActive() && app.mg4dash.radio.RadioEngine.state.value.playing
        if (!radioPlaying && (sourcePkg == AA_MBS || ProjectionRelay.aaTopScreen(appContext))) return false
        return true
    }

    fun menuSources(): List<String> {
        val bands = radioBands(radioAmOn(), dab = !radioDashInstalled || app.mg4dash.radio.RadioEngine.hasDabModule())
        val radio = if (radioBandsSplit()) bands else listOf(RADIO)
        return availableSources().flatMap { if (it == RADIO) radio else listOf(it) }
    }

    internal fun radioBands(am: Boolean, dab: Boolean = true): List<String> =
        listOfNotNull(RADIO_DAB.takeIf { dab }, RADIO_FM, RADIO_AM.takeIf { am })

    internal fun bandName(source: String): String? = when (source) {
        RADIO_DAB -> "DAB"; RADIO_FM -> "FM"; RADIO_AM -> "AM"; else -> null
    }

    fun radioBandOf(author: String?, title: String?): String? = when {
        author == "DAB" -> RADIO_DAB
        title?.trim()?.startsWith("FM") == true -> RADIO_FM
        title?.trim()?.startsWith("AM") == true -> RADIO_AM
        else -> null
    }

    internal fun currentBandSource(): String? {
        if (app.mg4dash.radio.RadioEngine.isTunerActive()) {
            return when (app.mg4dash.radio.RadioEngine.state.value.band) {
                app.mg4dash.radio.model.RadioBands.DAB -> RADIO_DAB
                app.mg4dash.radio.model.RadioBands.AM -> RADIO_AM
                else -> RADIO_FM
            }
        }
        val md = browserControllers[RADIO]?.metadata ?: return null
        return radioBandOf(md.getString(MediaMetadata.METADATA_KEY_AUTHOR), md.getString(MediaMetadata.METADATA_KEY_TITLE))
    }

    private fun reachBand(target: String, request: Long, done: Int = 0, delayMs: Long = BAND_RETRY_MS) {
        main.postDelayed({
            if (sourceRequest != request || bandTarget != target) return@postDelayed
            val c = browserControllers[RADIO]
            val band = currentBandSource()
            val direct = c?.extras?.getBoolean(FLAG_SET_BAND) == true
            val how = if (direct) "set band" else "next band"
            if (band == target || c == null || done >= (if (direct) DIRECT_BAND_TRIES else 3)) {
                Log.i(TAG, "radio band: $band, wanted $target" + (if (c == null) " (no radio session)" else " ($done × $how)"))
                bandTarget = null
                if (c != null && !isPlaying(c)) c.transportControls.play()
                publish()
            } else {
                if (done == 0) Log.i(TAG, "radio session extras: ${c.extras?.keySet()}")
                Log.i(TAG, "radio band: $band, wanted $target, try ${done + 1}: $how")
                if (direct) {
                    c.transportControls.sendCustomAction(ACTION_SET_BAND, android.os.Bundle().apply {
                        putString("band", bandName(target))
                    })
                } else c.transportControls.sendCustomAction(ACTION_NEXT_BAND, null)
                reachBand(target, request, done + 1)
            }
        }, delayMs)
    }

    private const val SWIPE_CHAIN_MS = 8_000L
    private var swipeTarget: String? = null
    private var swipeAt = 0L

    fun cycleSource(dir: Int) {
        if (BuildConfig.MOCK) return
        val available = menuSources()
        if (available.isEmpty()) return
        val now = android.os.SystemClock.uptimeMillis()
        val cur = swipeTarget?.takeIf { now - swipeAt < SWIPE_CHAIN_MS && it in available } ?: currentSource()
        val i = available.indexOf(cur)
        val next = available.getOrNull(Math.floorMod((if (i < 0) 0 else i) + dir, available.size)) ?: return
        swipeTarget = next; swipeAt = now
        Log.i(TAG, "swipe: source $cur → $next (available: $available)")
        switchTo(next)
    }

    fun switchTo(next: String, play: Boolean = true) {
        if (BuildConfig.MOCK) return
        val request = ++sourceRequest
        policy.userAction("source $next")
        if (bandName(next) != null) {
            if (app.mg4dash.radio.RadioEngine.isTunerActive()) {
                val targetBand = when (next) {
                    RADIO_DAB -> app.mg4dash.radio.model.RadioBands.DAB
                    RADIO_AM -> app.mg4dash.radio.model.RadioBands.AM
                    else -> app.mg4dash.radio.model.RadioBands.FM
                }
                bandTarget = null
                switchSource(RADIO, play = false, request = request, startIntegratedRadio = false)
                app.mg4dash.radio.RadioEngine.setBand(targetBand)
                if (play && !app.mg4dash.radio.RadioEngine.state.value.playing) {
                    app.mg4dash.radio.RadioEngine.play()
                }
                reevaluate()
                return
            }
            bandTarget = next
            publish()
            if (current?.packageName == RADIO) reachBand(next, request, delayMs = 0)
            else { switchSource(RADIO, play, request); reachBand(next, request) }
            return
        }
        bandTarget = null
        switchSource(next, play, request)
    }

    private fun switchSource(next: String, play: Boolean, request: Long, startIntegratedRadio: Boolean = true) {
        Log.i(TAG, "source picked: $next")
        policy.onUserPick(next)
        wheelController.clearOnUserSwitch()
        current?.takeIf { otherAppShown() && it.packageName != next }?.let {
            Log.i(TAG, "pausing ${it.packageName} (leaving it)")
            it.transportControls.pause()
        }
        policy.remember(next)
        policy.clearAutoTarget()
        pinnedPkg = next
        main.post { reevaluate() }
        if (next == AA_MBS) {
            if (ProjectionRelay.carPlay) { selectProjectionSource(); return }
            val ctx = appContext
            io.launch {
                val s = ctx?.let { app.mg4dash.system.Projection.session(it) }
                main.post {
                    if (sourceRequest != request) return@post
                    if (s is app.mg4dash.system.Projection.Session.Read && s.target == app.mg4dash.system.Apps.CARPLAY) {
                        ProjectionRelay.setCarPlay(true, main) { appContext }
                        selectProjectionSource()
                    } else browserControllers[AA_MBS]?.let {
                        ProjectionRelay.aaControl(appContext, it, ProjectionRelay.AA_CMD_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY)
                    }
                }
            }
            return
        }
        if (next == BT) appContext?.let { app.mg4dash.system.BtAudio.connectMusic(it) }
        val carSource = activateSource(next, play && startIntegratedRadio)
        if (!carSource && (radioShown || sourcePkg == RADIO)) pauseRadio()
        if (play) main.postDelayed({
            if (sourceRequest != request) return@postDelayed
            (browserControllers[next] ?: lastCandidates.firstOrNull { it.packageName == next })
                ?.takeIf { !carSource || !isPlaying(it) }?.transportControls?.play()
        }, if (carSource) 1500 else 0)
    }

    private fun sourceFromCarType(t: Int): String? = when (t) {
        1, 2, 3 -> RADIO
        5 -> BT
        6, 7, 14 -> USB
        70 -> AA_MBS
        else -> null
    }

    private fun watchAudioSource(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        try {
            val last = am.javaClass.getMethod("getLastSource").invoke(am) as Int
            policy.projectionLastAtStart = last in 50..56 || last == 70
            sourcePkg = sourceFromCarType(last)
            CarAudioSourceCoordinator.updateCarSource(last)
            Log.i(TAG, "audio source at startup: $last → $sourcePkg")
        } catch (e: Throwable) { Log.w(TAG, "getLastSource unavailable: ${e.message}") }
        try {
            val reg = am.javaClass.methods.first { it.name == "registerAudioSourceChange" }
            val cbType = reg.parameterTypes[0]
            val cb = java.lang.reflect.Proxy.newProxyInstance(cbType.classLoader, arrayOf(cbType)) { proxy, m, args ->
                when (m.name) {
                    "onSourceChanged" -> {
                        val attrs = args?.getOrNull(0)
                        val pkg = args?.getOrNull(1) as? String
                        val type = try {
                            (attrs?.javaClass?.getMethod("getBundle")?.invoke(attrs) as? android.os.Bundle)
                                ?.getInt("key_car_source_type", -1) ?: -1
                        } catch (_: Throwable) { -1 }
                        if (pkg in StartupSequence.PASSING) {
                            Log.i(TAG, "audio source: $pkg ($type) ignored: car announcement, the source does not change")
                            return@newProxyInstance null
                        }
                        if (type == -1 && pkg != null && (!pkg.startsWith("com.saicmotor.") && !pkg.startsWith("com.allgo.") ||
                                pkg == "com.allgo.app.androidauto" && policy.projectionLive != true)) {
                            Log.i(TAG, "audio source: $pkg (-1) ignored: passing sound, the car source does not change")
                            return@newProxyInstance null
                        }
                        val diAuto = if (pkg == "com.allgo.app.androidauto" && policy.projectionLive != true)
                            lastCandidates.firstOrNull { WheelInterceptController.handlesWheelKeys(it.packageName) }?.packageName else null
                        val src = when {
                            diAuto != null -> diAuto
                            pkg == USB && type == 5 -> BT
                            pkg == "com.saicmotor.service.media" && type == 5 -> BT
                            pkg == "com.saicmotor.service.media" && type == 6 -> USB
                            pkg == "com.allgo.app.androidauto" -> AA_MBS.also { ProjectionRelay.setCarPlay(false, main) { appContext } }
                            pkg == "com.allgo.carplay.service" -> AA_MBS.also { ProjectionRelay.setCarPlay(true, main) { appContext } }
                            pkg == appContext?.packageName && type in 1..3 -> RADIO
                            pkg == SaicRadio.HMI_PKG || pkg == "com.saicmotor.service.radio" -> RADIO
                            else -> pkg
                        }
                        Log.i(TAG, "audio source: $pkg ($type) → $src")
                        if (type >= 0) CarAudioSourceCoordinator.updateCarSource(type)
                        wheelController.onAudioSourceChanged(src)
                        if (wheelController.handleRadioTakeBack(src)) return@newProxyInstance null
                        main.post {
                            val pick = policy.userPick
                            if (radioTakesBack(src, pick, android.os.SystemClock.uptimeMillis() - policy.userPickAt, policy.userPickRetried)) {
                                policy.userPickRetried = true
                                Log.i(TAG, "the radio took the source back right after $pick: paused, $pick sent again")
                                pauseRadio()
                                pinnedPkg = pick
                                val request = sourceRequest
                                main.postDelayed({
                                    if (sourceRequest == request) {
                                        switchTo(pick!!)
                                        policy.userPickRetried = true
                                    }
                                }, 300)
                                reevaluate()
                                return@post
                            }
                            if (src == AA_MBS) {
                                if (sourcePkg != AA_MBS) { aaUnconfirmed = true; sourceBeforeAa = sourcePkg }
                            } else {
                                aaUnconfirmed = false; sourceBeforeAa = null
                                val kept = wheelCardKeptOn(src, wheelController.recentBack())
                                if (kept != null) {
                                    Log.i(TAG, "the radio took the source right after the wheel gave it back to $kept: card kept on $kept, radio paused")
                                    pauseRadio()
                                }
                                pinnedPkg = kept
                            }
                            val prev = sourcePkg
                            if (src != null && WheelInterceptController.handlesWheelKeys(src) && prev in SourcePolicyEngine.CAR_SOURCES) {
                                policy.noteDiAutoPrompt(src, prev)
                            } else if (src in SourcePolicyEngine.CAR_SOURCES) {
                                policy.promptFrom = null
                            }
                            if (src != null && src in SourcePolicyEngine.CAR_SOURCES && src != prev &&
                                android.os.SystemClock.uptimeMillis() - policy.autoSwitchAt > 8_000 &&
                                (prev == null || prev in availableSources())
                            ) {
                                policy.remember(src)
                                policy.clearAutoTarget()
                            }
                            sourcePkg = src
                            reevaluate()
                        }
                        null
                    }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.getOrNull(0)
                    "toString" -> "MG4DashSourceCallback"
                    else -> null
                }
            }
            val extra = reg.parameterTypes.drop(1).map { null }
            reg.invoke(am, cb, *extra.toTypedArray())
            sourceTold = true
            Log.i(TAG, "audio source tracking on")
        } catch (e: Throwable) { Log.w(TAG, "registerAudioSourceChange unavailable: ${e.message}") }
    }

    // ── Session Selection & Publishing ───────────────────────────────────────

    private fun reconnectBrowser(pkg: String, why: String) {
        val component = BROWSERS.firstOrNull { it.packageName == pkg } ?: return
        Log.i(TAG, "reconnecting to player $pkg ($why)")
        browserControllers.remove(pkg)
        emptySince.remove(pkg)
        browsers.remove(pkg)?.let { try { it.disconnect() } catch (_: Exception) {} }
        connectBrowser(component)
    }

    internal fun reconnectsWhenEmpty(pkg: String) = pkg == RADIO

    private fun checkStaleBrowsers() {
        val now = System.currentTimeMillis()
        browserControllers.toMap().filterKeys { reconnectsWhenEmpty(it) }.forEach { (pkg, c) ->
            val empty = try { c.metadata == null && c.playbackState == null } catch (_: Exception) { true }
            if (!empty) { emptySince.remove(pkg); return@forEach }
            val since = emptySince.getOrPut(pkg) { now }
            if (now - since > 20_000 && (pkg == sourcePkg || pkg == pinnedPkg || pkg == current?.packageName)) {
                reconnectBrowser(pkg, "no data for 20 s")
            }
        }
    }

    private fun connectBrowser(component: ComponentName) {
        val ctx = appContext ?: return
        val old = browsers[component.packageName]
        if (old != null && (try { old.isConnected } catch (_: Exception) { false })) return
        var browser: MediaBrowser? = null
        browser = MediaBrowser(ctx, component, object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                val b = browser ?: return
                browserControllers[component.packageName] = MediaController(ctx, b.sessionToken)
                Log.i(TAG, "media browser connected: ${component.packageName}")
                reevaluate()
            }
            override fun onConnectionSuspended() {
                browserControllers.remove(component.packageName)
                main.postDelayed({ connectBrowser(component) }, 5_000)
            }
            override fun onConnectionFailed() {
                Log.w(TAG, "media browser unavailable: ${component.flattenToShortString()}")
                main.postDelayed({ connectBrowser(component) }, 30_000)
            }
        }, null)
        browsers.remove(component.packageName)?.let { try { it.disconnect() } catch (_: Exception) {} }
        browsers[component.packageName] = browser
        try { browser.connect() } catch (e: Exception) { Log.w(TAG, "connecting ${component.packageName}: ${e.message}") }
    }

    internal const val BOOT_EXPECTED_WAIT_MS = 15_000L

    internal fun waitingForExpectedAtBoot(
        expectedPkg: String?,
        expectedReady: Boolean,
        anyPlaying: Boolean,
        elapsedSinceStartMs: Long,
        isBrowserPkg: Boolean,
        isGone: Boolean,
    ): Boolean = expectedPkg != null && isBrowserPkg && !isGone && !expectedReady && !anyPlaying &&
        elapsedSinceStartMs in 0L until BOOT_EXPECTED_WAIT_MS

    internal fun pickFallbackPkg(
        activePkgs: List<String>,
        browserPkgs: List<String>,
        gone: (String) -> Boolean,
    ): String? = activePkgs.firstOrNull { !gone(it) } ?: browserPkgs.firstOrNull { !gone(it) }

    private val bootWaitRecheck = Runnable { reevaluate() }

    private fun reevaluate() {
        policy.onReevaluateTick()
        val active = try { manager?.getActiveSessions(null).orEmpty() } catch (_: SecurityException) { emptyList() }
        val selfPkg = appContext?.packageName
        val candidates = (active + browserControllers.values).filter { it.packageName != selfPkg && !gone(it.packageName) }
        lastCandidates = candidates
        candidates.forEach { c ->
            if (watched.add(c.sessionToken)) c.registerCallback(callback, main)
        }
        val playing = candidates.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        if (playing != null && !isAndroidAuto(playing.packageName) && isAndroidAuto(pinnedPkg)) {
            pinnedPkg = null
        }
        pauseOthersOnStart(candidates)
        val source = effectiveSource(candidates)
        val nowUp = android.os.SystemClock.uptimeMillis()
        val held = wheelController.recentHeld(nowUp, 1_000)
            ?.takeIf { pkg -> candidates.any { it.packageName == pkg } || browserControllers[pkg] != null }
        val integratedRadio = app.mg4dash.radio.RadioEngine.isTunerActive()
        val radioAvailable = integratedRadio || (legacyRadio && SaicRadio.ready)
        val radioPlayingNow = if (integratedRadio) app.mg4dash.radio.RadioEngine.state.value.playing else SaicRadio.last?.playing == true
        val showRadio = held == null && radioAvailable && when (pinnedPkg) {
            RADIO -> true
            null -> source == RADIO || (source == null && playing == null && radioPlayingNow)
            else -> false
        }
        if (showRadio != radioShown) Log.i(TAG, "player shown: ${if (showRadio) (if (integratedRadio) "radio (integrated)" else "radio (SAIC service)") else "media session"}")
        radioShown = showRadio
        val showUsb = held == null && !showRadio && serviceMedia && SaicMedia.ready && USB in availableSources() && when (pinnedPkg) {
            USB -> true
            null -> source == USB || (source == null && playing == null && SaicMedia.last?.playing == true)
            else -> false
        }
        if (showUsb != usbShown) Log.i(TAG, "player shown: ${if (showUsb) "USB (SAIC service)" else "not USB"}")
        usbShown = showUsb
        if (showRadio || showUsb) {
            main.removeCallbacks(bootWaitRecheck)
            current = null
            publish()
            return
        }
        fun bestFor(pkg: String): MediaController? {
            if (gone(pkg)) return null
            return pickBestController(candidates.filter { it.packageName == pkg }, browserControllers[pkg])
        }
        val pinned = pinnedPkg?.let { bestFor(it) }
        val fromSource = source?.let { bestFor(it) }
        val expected = pinnedPkg ?: source
        val waitExpected = waitingForExpectedAtBoot(
            expectedPkg = expected,
            expectedReady = expected != null && bestFor(expected) != null,
            anyPlaying = playing != null,
            elapsedSinceStartMs = if (policy.carStart) nowUp - policy.startedAt else Long.MAX_VALUE,
            isBrowserPkg = expected != null && BROWSERS.any { it.packageName == expected },
            isGone = expected != null && gone(expected),
        )
        main.removeCallbacks(bootWaitRecheck)
        if (waitExpected) {
            val remaining = (BOOT_EXPECTED_WAIT_MS - (nowUp - policy.startedAt)).coerceAtLeast(100L)
            main.postDelayed(bootWaitRecheck, remaining + 100L)
        }
        val fallback = if (waitExpected) null else {
            current?.takeIf { cur -> candidates.any { it.sessionToken == cur.sessionToken } }
                ?: pickFallbackPkg(
                    activePkgs = active.map { it.packageName },
                    browserPkgs = BROWSERS.mapNotNull { b ->
                        browserControllers[b.packageName]?.takeUnless { gone(it.packageName) }?.let { b.packageName }
                    },
                    gone = ::gone,
                )?.let { pkg ->
                    active.firstOrNull { it.packageName == pkg && !gone(it.packageName) }
                        ?: browserControllers[pkg]?.takeIf { !gone(it.packageName) }
                }
        }
        val chosen = held?.let { bestFor(it) } ?: pinned ?: fromSource ?: playing ?: fallback
        if (chosen?.sessionToken != current?.sessionToken) {
            current = chosen
            Log.i(TAG, "player shown: ${chosen?.packageName ?: "none"}")
        }
        publish()
    }

    internal fun pickBestController(all: List<MediaController>, browser: MediaController? = null): MediaController? {
        fun List<MediaController>.freshest(): MediaController? =
            maxByOrNull { it.playbackState?.lastPositionUpdateTime ?: Long.MIN_VALUE }
        return all.firstOrNull { it.metadata != null && it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: all.filter { it.metadata != null }.freshest()
            ?: all.filter { it.playbackState != null }.freshest()
            ?: browser
            ?: all.firstOrNull()
    }

    private fun pauseOthersOnStart(candidates: List<MediaController>) {
        fun isApp(pkg: String) = pkg != RADIO && pkg != BT && pkg != USB &&
            !isAndroidAuto(pkg) && !pkg.startsWith("com.allgo.") && pkg != appContext?.packageName
        val now = candidates.filter { isApp(it.packageName) && it.playbackState?.state == PlaybackState.STATE_PLAYING }
        val nowPkgs = now.map { it.packageName }.toSet()
        val started = nowPkgs - appsPlaying
        if (started.size == 1 && nowPkgs.size > 1) {
            val keep = started.first()
            now.filter { it.packageName != keep }.distinctBy { it.packageName }.forEach {
                Log.i(TAG, "pausing ${it.packageName} ($keep started)")
                it.transportControls.pause()
            }
        }
        appsPlaying.clear(); appsPlaying.addAll(nowPkgs)
    }

    private fun isPlaying(c: MediaController): Boolean {
        val st = (lastCandidates.filter { it.packageName == c.packageName } + c)
            .mapNotNull { it.playbackState }
            .maxByOrNull { it.lastPositionUpdateTime }
        return st?.state == PlaybackState.STATE_PLAYING
    }

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = reevaluate()
        override fun onMetadataChanged(metadata: MediaMetadata?) { ProjectionRelay.metadataCallbacks++; publish() }
        override fun onSessionDestroyed() {
            browserControllers.toMap().filterKeys { reconnectsWhenEmpty(it) }.forEach { (pkg, c) ->
                val dead = try { c.playbackState == null && c.metadata == null } catch (_: Exception) { true }
                if (dead) main.postDelayed({ reconnectBrowser(pkg, "session destroyed") }, 1_000)
            }
            current = null
            watched.clear()
            reevaluate()
        }
    }

    @Volatile private var rdsText = ""
    private var rdsStation = ""
    private val rdsNames = LinkedHashMap<Int, String>()
    private fun rdsNameFor(khz: Int): String = if (khz <= 0) "" else synchronized(rdsNames) { rdsNames[khz].orEmpty() }

    private fun publish() {
        if (radioShown) { publishRadio(); return }
        if (usbShown) { publishUsb(); return }
        val c = current
        if (c == null) {
            emitNow(NowPlaying(androidAutoSpeaking = ProjectionRelay.androidAutoSpeaking))
            return
        }
        val md = c.metadata
        val st = c.playbackState
        val rawTitle = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""
        val rawArtist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
        val analog = c.packageName == RADIO && ANALOG.matches(rawTitle.trim())
        if (rdsStation != rawTitle) { rdsStation = rawTitle; rdsText = "" }
        val artistOnlyFreq = analog && FREQ_ONLY.matches(rawArtist.trim())
        val name = if (!analog) "" else (if (artistOnlyFreq) "" else rawArtist.trim()).ifBlank { rdsNameFor(analogKhz(rawTitle)) }
        val swap = name.isNotBlank()
        val title = if (swap) name else rawTitle
        val artist = if (swap) rawTitle.trim() else if (artistOnlyFreq) "" else rawArtist
        val album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val (bmp, logo) = sessionArt(md)
        val dab = c.packageName == RADIO && !analog
        val clock = android.os.SystemClock.elapsedRealtime()
        if (dab && bmp != null && !logo) slideArrived(bmp, clock)
        val before = _now.value
        val keptSlide = dab && bmp == null && before.art != null && !before.artLogo
        val slideAge = if (keptSlide) clock - slideArrived(before.art!!, clock) else 0L
        val (shownArt, shownLogo) = keptArt(bmp, logo, before, samePicture(c.packageName, analog, before, title, artist, lastArtKey), slideAge)
        slideExpiryAt(if (keptSlide && shownArt != null) slideSince + SLIDE_MAX_MS else null, clock)
        val rawDuration = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val np = NowPlaying(
            available = true,
            packageName = c.packageName,
            source = if (c.packageName == RADIO && radioBandsSplit()) sourceLabel(bandTarget ?: currentBandSource() ?: RADIO) else sourceLabel(c.packageName),
            title = title,
            artist = artist,
            album = album,
            art = shownArt,
            artLogo = shownLogo,
            playing = shownPlaying(c),
            durationMs = rawDuration.let { if (c.packageName == AA_MBS && it in 1 until 10_000) it * 1000 else it },
            positionMs = st?.let {
                LyricsClock.projected(
                    allgoPosition(c.packageName, it.position, rawDuration),
                    it.lastPositionUpdateTime,
                    it.playbackSpeed,
                    it.state == PlaybackState.STATE_PLAYING,
                    android.os.SystemClock.elapsedRealtime(),
                )
            } ?: 0,
            positionStepMs = if (c.packageName == AA_MBS && st != null && allgoSeconds(st.position, rawDuration)) 1000 else 0,
            positionReportedMs = st?.position?.let { allgoPosition(c.packageName, it, rawDuration) } ?: -1,
            analog = analog,
            radioText = if (analog) rdsText else "",
            androidAuto = androidAutoAvailable(),
            androidAutoSpeaking = ProjectionRelay.androidAutoSpeaking,
        )
        emitNow(np)
        if (ProjectionRelay.carPlay && isAndroidAuto(c.packageName)) {
            ProjectionRelay.logCarPlayState(st?.state, title, artist, bmp != null)
        }
        val artUri = md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ART_URI)
        val key = "$title|$artist"
        if (bmp == null && artUri != null && (key != lastArtKey || artUri != lastArtUri || (np.art == null && !artPending))) {
            if (key != lastArtKey || artUri != lastArtUri) artTries = 0
            lastArtKey = key; lastArtUri = artUri; artTries++; artPending = true
            val tries = artTries
            io.launch {
                val a = loadArt(artUri)
                if (a != null) {
                    artTries = 0; artPending = false
                    if (_now.value.title == title) emitNow(_now.value.copy(art = a, artLogo = false))
                } else {
                    if (tries == 1 || tries % 10 == 0) Log.i(TAG, "album art not ready (try $tries), retrying")
                    main.postDelayed({ artPending = false; if (lastArtKey == key && _now.value.art == null) publish() }, if (tries < 10) 3_000 else 15_000)
                }
            }
        } else if (bmp != null) {
            lastArtKey = key
        }
    }

    private fun publishRadio() {
        if (app.mg4dash.radio.RadioEngine.isTunerActive()) {
            val s = app.mg4dash.radio.RadioEngine.state.value
            val freq = if (s.isAnalog && s.frequencyKhz > 0) "${app.mg4dash.radio.core.Names.frequency(s.frequencyKhz, s.band == app.mg4dash.radio.model.RadioBands.AM)} ${app.mg4dash.radio.core.Names.unit(s.band == app.mg4dash.radio.model.RadioBands.AM)}" else s.channelLabel
            val src = when (s.band) {
                app.mg4dash.radio.model.RadioBands.DAB -> "RADIO DAB"
                app.mg4dash.radio.model.RadioBands.AM -> "RADIO AM"
                else -> "RADIO FM"
            }
            val hasName = s.stationName.isNotBlank()
            emitNow(NowPlaying(
                available = true,
                packageName = RADIO,
                source = src,
                title = if (hasName) s.displayName else freq,
                artist = if (hasName) freq else "",
                album = if (s.band == app.mg4dash.radio.model.RadioBands.DAB) s.ensembleName else "",
                art = s.art,
                playing = s.playing,
                analog = s.isAnalog,
                radioText = s.radioText,
                androidAuto = androidAutoAvailable(),
                androidAutoSpeaking = ProjectionRelay.androidAutoSpeaking,
                artLogo = s.artIsLogo,
            ))
            return
        }
        val st = SaicRadio.last
        val freq = st?.let { SaicRadio.frequencyLabel(it) }.orEmpty()
        val name = st?.name?.takeIf { it.isNotBlank() } ?: st?.takeIf { it.band == SaicRadio.BAND_FM }?.let { rdsNameFor(it.frequencyKhz) }.orEmpty()
        emitNow(NowPlaying(
            available = true,
            packageName = RADIO,
            source = st?.let { SaicRadio.bandLabel(it.band) } ?: "RADIO",
            title = name.ifBlank { freq },
            artist = if (name.isBlank()) "" else freq,
            playing = st?.playing == true,
            androidAuto = androidAutoAvailable(),
            androidAutoSpeaking = ProjectionRelay.androidAutoSpeaking,
        ))
    }

    private fun publishUsb() {
        val st = SaicMedia.last
        emitNow(NowPlaying(
            available = true,
            packageName = USB,
            source = "USB",
            title = st?.track?.title?.takeIf { it.isNotBlank() } ?: "USB",
            artist = st?.track?.artist.orEmpty(),
            album = st?.track?.album.orEmpty(),
            playing = st?.playing == true,
            androidAuto = androidAutoAvailable(),
            androidAutoSpeaking = ProjectionRelay.androidAutoSpeaking,
        ))
    }

    // ── Artwork & DAB Slideshow Helpers ──────────────────────────────────────

    internal fun applyCachedDabArt(title: String, art: Bitmap, ageMs: Long = 0L) {
        val n = _now.value
        if (n.title == title && n.packageName == RADIO && n.art == null) {
            val clock = android.os.SystemClock.elapsedRealtime()
            slideSig = artSig(art); slideSince = clock - ageMs
            emitNow(n.copy(art = art, artLogo = false))
            slideExpiryAt(slideSince + SLIDE_MAX_MS, clock)
        }
    }

    internal const val SLIDE_MAX_MS = 5 * 60_000L
    private var slideSig = 0L
    private var slideSince = 0L
    private val slideExpiry = Runnable { expireSlide() }

    internal fun artSig(b: Bitmap): Long {
        var h = b.width.toLong() * 31 + b.height
        for (i in 0 until 8) for (j in 0 until 8) h = h * 1_000_003 + b.getPixel((b.width - 1) * i / 7, (b.height - 1) * j / 7)
        return h
    }

    internal fun slideArrived(b: Bitmap, clock: Long): Long {
        val sig = artSig(b)
        if (sig != slideSig) { slideSig = sig; slideSince = clock }
        return slideSince
    }

    private fun slideExpiryAt(at: Long?, clock: Long) {
        main.removeCallbacks(slideExpiry)
        if (at != null) main.postDelayed(slideExpiry, (at - clock).coerceAtLeast(0L))
    }

    internal fun expireSlide(clock: Long = android.os.SystemClock.elapsedRealtime()) {
        val n = _now.value
        if (n.packageName != RADIO || n.analog || n.art == null || n.artLogo) return
        if (clock - slideArrived(n.art, clock) < SLIDE_MAX_MS) { slideExpiryAt(slideSince + SLIDE_MAX_MS, clock); return }
        emitNow(n.copy(art = null, artLogo = false))
        if (current != null && !radioShown && !usbShown) publish()
    }

    internal fun freshCachedArt(f: File, now: Long = System.currentTimeMillis()): Pair<Bitmap, Long>? {
        if (!f.canRead()) return null
        val age = (now - f.lastModified()).coerceAtLeast(0L)
        if (age >= SLIDE_MAX_MS) return null
        return BitmapFactory.decodeFile(f.path)?.let { it to age }
    }

    private fun loadArt(uriString: String): Bitmap? = try {
        val ctx = appContext ?: return null
        val decoded = URLDecoder.decode(uriString, "UTF-8")
        val uri = Uri.parse(decoded)
        when (uri.scheme) {
            "content", "android.resource" -> ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            else -> File(uri.path ?: decoded).takeIf { it.canRead() }?.let { BitmapFactory.decodeFile(it.path) }
        }?.takeUnless { blank(it) }
    } catch (e: Exception) {
        Log.w(TAG, "album art unreadable: ${e.message}"); null
    }

    internal fun sessionArt(md: MediaMetadata?): Pair<Bitmap?, Boolean> {
        val logo = md?.getString(ART_KIND) == "logo"
        val bmp = (md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON))?.takeUnless { !logo && blank(it) }
        return bmp to (bmp != null && logo)
    }

    internal fun samePicture(pkg: String, analog: Boolean, before: NowPlaying, title: String, artist: String, lastKey: String?): Boolean =
        if (pkg == RADIO && !analog) before.packageName == RADIO && !before.analog && title.isNotBlank() && before.title == title
        else lastKey == "$title|$artist"

    internal fun keptArt(bmp: Bitmap?, logo: Boolean, before: NowPlaying, sameTrack: Boolean, slideAge: Long = 0L): Pair<Bitmap?, Boolean> = when {
        bmp != null -> bmp to logo
        sameTrack && before.art != null && (before.artLogo || slideAge < SLIDE_MAX_MS) -> before.art to before.artLogo
        else -> null to false
    }

    private fun blank(b: Bitmap): Boolean = try {
        val w = b.width; val h = b.height
        if (w < 4 || h < 4) true else {
            val c0 = b.getPixel(w / 2, h / 2)
            listOf(w / 4 to h / 4, 3 * w / 4 to h / 4, w / 4 to 3 * h / 4, 3 * w / 4 to 3 * h / 4, w / 2 to h / 4, w / 2 to 3 * h / 4)
                .all { (x, y) -> close(b.getPixel(x, y), c0) }
        }
    } catch (_: Exception) { false }

    private fun close(a: Int, b: Int): Boolean =
        kotlin.math.abs(android.graphics.Color.red(a) - android.graphics.Color.red(b)) < 8 &&
            kotlin.math.abs(android.graphics.Color.green(a) - android.graphics.Color.green(b)) < 8 &&
            kotlin.math.abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b)) < 8

    // ── Transport Controls & Legacy Service Bridges ──────────────────────────

    private val legacyRadio: Boolean
        get() = app.mg4dash.system.Firmware.family == app.mg4dash.system.Firmware.Family.LEGACY &&
            !app.mg4dash.radio.RadioEngine.isTunerActive()
    @Volatile private var radioShown = false
    @Volatile private var usbShown = false
    @Volatile private var serviceMediaCached: Boolean? = null
    private val serviceMedia: Boolean
        get() = serviceMediaCached ?: appContext?.let { SaicMedia.applies(it).also { v -> serviceMediaCached = v } } ?: false

    private fun activateServiceMedia(ctx: Context, pkg: String): Boolean {
        if (!legacyRadio && (radioShown || sourcePkg == RADIO || current?.packageName == RADIO)) pauseRadio()
        val fromBluetooth = current?.packageName == BT
        Log.i(TAG, "audio source switch through the media service: $pkg")
        if (pkg == USB) usbCommand {
            if (fromBluetooth) SaicMedia.btPause()
            SaicMedia.usbPlay().also { ok ->
                if (!ok) main.post {
                    Log.i(TAG, "USB not ready: opening the stock music app")
                    SaicMedia.openMusicApp(ctx, usb = true)
                }
            }
        } else io.launch { if (!SaicMedia.btPlay()) Log.w(TAG, "Bluetooth play refused") }
        return true
    }

    private fun usbCommand(action: () -> Boolean) {
        io.launch {
            if (!action()) Log.w(TAG, "USB command refused")
            kotlinx.coroutines.delay(400); SaicMedia.refresh()
            main.post { reevaluate() }
        }
    }

    private fun pauseRadio() {
        if (app.mg4dash.radio.RadioEngine.isTunerActive()) {
            Log.i(TAG, "pausing integrated radio")
            app.mg4dash.radio.RadioEngine.pause()
            return
        }
        val rc = browserControllers[RADIO] ?: lastCandidates.firstOrNull { it.packageName == RADIO }
        Log.i(TAG, "pausing the radio")
        if (rc != null) rc.transportControls.pause() else radioCommand { SaicRadio.pause() }
    }

    private fun radioPlaying(): Boolean = when {
        app.mg4dash.radio.RadioEngine.isTunerActive() -> app.mg4dash.radio.RadioEngine.state.value.playing
        legacyRadio -> SaicRadio.last?.playing == true
        else -> (browserControllers[RADIO] ?: lastCandidates.firstOrNull { it.packageName == RADIO })?.let { isPlaying(it) } == true
    }

    private fun radioCommand(action: () -> Boolean) {
        io.launch {
            val ok = action()
            kotlinx.coroutines.delay(400); SaicRadio.refresh()
            main.post { reevaluate() }
            if (!ok) Log.w(TAG, "radio command refused")
        }
    }

    fun sourceLabel(pkg: String?): String = when {
        pkg == null -> ""
        pkg == BT -> "BLUETOOTH"
        pkg == RADIO_DAB -> "RADIO DAB"
        pkg == RADIO_FM -> "RADIO FM"
        pkg == RADIO_AM -> "RADIO AM"
        pkg == RADIO -> "RADIO"
        pkg == USB -> "USB"
        pkg == AA_MBS && ProjectionRelay.carPlay -> "CARPLAY"
        pkg.startsWith("com.allgo.app.androidauto") || pkg == AA_MBS -> "ANDROID AUTO"
        pkg.startsWith("com.allgo.carplay") -> "CARPLAY"
        else -> appContext?.let { ctx ->
            try {
                val ai = ctx.packageManager.getApplicationInfo(pkg, 0)
                ctx.packageManager.getApplicationLabel(ai).toString().uppercase()
            } catch (_: Exception) { pkg.substringAfterLast('.').uppercase() }
        } ?: pkg
    }

    private var forcedPlay: Pair<String, Boolean>? = null
    private var forcedUntil = 0L

    private fun force(pkg: String, playing: Boolean) {
        forcedPlay = pkg to playing
        forcedUntil = android.os.SystemClock.uptimeMillis() + 4000
        publish()
        main.postDelayed({ publish() }, 4100)
    }

    private fun shownPlaying(c: MediaController): Boolean {
        val real = isPlaying(c)
        val f = forcedPlay ?: return real
        if (f.first != c.packageName || android.os.SystemClock.uptimeMillis() >= forcedUntil || f.second == real) {
            forcedPlay = null; return real
        }
        return f.second
    }

    fun playPause() {
        if (BuildConfig.MOCK) { emitNow(_now.value.copy(playing = !_now.value.playing)); return }
        policy.userAction("play / pause")
        playPauseRaw()
    }

    private fun playPauseRaw() {
        if (usbShown) {
            val playing = SaicMedia.last?.playing == true
            usbCommand { if (playing) SaicMedia.usbPause() else SaicMedia.usbPlay() }
            return
        }
        if (radioShown) {
            if (app.mg4dash.radio.RadioEngine.isTunerActive()) {
                app.mg4dash.radio.RadioEngine.togglePlayPause()
                publishRadio()
            } else {
                val playing = SaicRadio.last?.playing == true
                radioCommand { if (playing) SaicRadio.pause() else SaicRadio.play() }
            }
            return
        }
        val c = current ?: return
        val playing = isPlaying(c)
        if (!playing && !isAndroidAuto(c.packageName) && effectiveSource().let { it != null && it != c.packageName } &&
            activateSource(c.packageName)) {
            main.postDelayed({
                current?.takeIf { it.packageName == c.packageName && it.playbackState?.state != PlaybackState.STATE_PLAYING }
                    ?.transportControls?.play()
            }, 1500)
            return
        }
        if (ProjectionRelay.carPlay && !playing && isAndroidAuto(c.packageName) && effectiveSource().let { it != null && it != c.packageName }) {
            selectProjectionSource(); return
        }
        if (isAndroidAuto(c.packageName)) {
            ProjectionRelay.aaControl(
                appContext,
                c,
                if (playing) ProjectionRelay.AA_CMD_PAUSE else ProjectionRelay.AA_CMD_PLAY,
                if (playing) KeyEvent.KEYCODE_MEDIA_PAUSE else KeyEvent.KEYCODE_MEDIA_PLAY,
            )
            return
        }
        if (playing) c.transportControls.pause() else c.transportControls.play()
        force(c.packageName, !playing)
        if (!playing && c.packageName != RADIO) retryPlayIfSilent(c.packageName)
    }

    private fun retryPlayIfSilent(pkg: String) {
        main.postDelayed({
            val now = current?.takeIf { it.packageName == pkg } ?: return@postDelayed
            if (isPlaying(now) || !activateSource(pkg)) return@postDelayed
            Log.i(TAG, "play had no effect on $pkg: source requested again")
            main.postDelayed({ current?.takeIf { it.packageName == pkg && !isPlaying(it) }?.transportControls?.play() }, 1500)
        }, 2000)
    }

    fun wheelPlayPressed() {
        if (BuildConfig.MOCK) return
        policy.userAction("wheel play")
        val c = current
        val aaCtrl = c?.takeIf { isAndroidAuto(it.packageName) }
            ?: (browserControllers[AA_MBS] ?: lastCandidates.firstOrNull { isAndroidAuto(it.packageName) })
        val radioPlaying = app.mg4dash.radio.RadioEngine.isTunerActive() && app.mg4dash.radio.RadioEngine.state.value.playing
        val aaInFront = !radioPlaying && aaCtrl != null && (sourcePkg == AA_MBS || ProjectionRelay.aaTopScreen(appContext))
        val target = if (c == null || c.packageName == RADIO) {
            if (aaInFront) aaCtrl else return
        } else c
        val effectiveRadioShown = radioShown && !aaInFront
        if (shouldRelayWheelPlayToAa(target.packageName, ProjectionRelay.carPlay, effectiveRadioShown, usbShown, isPlaying(target), sourcePkg, ProjectionRelay.aaMediaAt != null)) {
            Log.i(TAG, "wheel play: relaying play to Android Auto (${target.packageName})")
            val hadService = ProjectionRelay.aaService != null
            ProjectionRelay.aaControl(appContext, target, ProjectionRelay.AA_CMD_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY)
            if (!hadService) {
                main.postDelayed({
                    val cur = current?.takeIf { isAndroidAuto(it.packageName) }
                        ?: (browserControllers[AA_MBS] ?: lastCandidates.firstOrNull { isAndroidAuto(it.packageName) })
                        ?: return@postDelayed
                    val stillRadioPlaying = app.mg4dash.radio.RadioEngine.isTunerActive() && app.mg4dash.radio.RadioEngine.state.value.playing
                    val stillAaInFront = !stillRadioPlaying && (sourcePkg == AA_MBS || ProjectionRelay.aaTopScreen(appContext))
                    if (ProjectionRelay.aaService != null &&
                        shouldRelayWheelPlayToAa(cur.packageName, ProjectionRelay.carPlay, radioShown && !stillAaInFront, usbShown, isPlaying(cur), sourcePkg, ProjectionRelay.aaMediaAt != null)
                    ) {
                        Log.i(TAG, "wheel play: retrying play to Android Auto after service bind (${cur.packageName})")
                        ProjectionRelay.aaControl(appContext, cur, ProjectionRelay.AA_CMD_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY)
                    }
                }, 1000L)
            }
            return
        }
        if (c == null || c.packageName == RADIO) return
        if (c.packageName !in SourcePolicyEngine.CAR_SOURCES) return
        if (policy.playingAt.containsKey(c.packageName) || isPlaying(c)) return
        retryPlayIfSilent(c.packageName)
    }

    fun next() {
        policy.userAction("next")
        if (radioShown) {
            if (app.mg4dash.radio.RadioEngine.isTunerActive()) { app.mg4dash.radio.RadioEngine.nextStation(); publishRadio() }
            else radioCommand { SaicRadio.next() }
            return
        }
        if (usbShown) { usbCommand { SaicMedia.usbNext() }; return }
        val c = current ?: return
        if (isAndroidAuto(c.packageName)) {
            ProjectionRelay.aaControl(appContext, c, ProjectionRelay.AA_CMD_NEXT, KeyEvent.KEYCODE_MEDIA_NEXT)
            watchCarPlaySkip("next")
        } else c.transportControls.skipToNext()
    }

    fun previous() {
        policy.userAction("previous")
        if (radioShown) {
            if (app.mg4dash.radio.RadioEngine.isTunerActive()) { app.mg4dash.radio.RadioEngine.previousStation(); publishRadio() }
            else radioCommand { SaicRadio.previous() }
            return
        }
        if (usbShown) { usbCommand { SaicMedia.usbPrevious() }; return }
        val c = current ?: return
        if (isAndroidAuto(c.packageName)) {
            ProjectionRelay.aaControl(appContext, c, ProjectionRelay.AA_CMD_PREVIOUS, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            watchCarPlaySkip("previous")
        } else c.transportControls.skipToPrevious()
    }

    internal fun allgoSeconds(position: Long, rawDuration: Long): Boolean = when {
        position <= 0 -> false
        rawDuration in 1 until 10_000 -> true
        position in 1 until 10_000 && rawDuration >= 10_000 -> position * 1000 <= rawDuration
        else -> false
    }

    internal fun allgoPosition(pkg: String, position: Long, rawDuration: Long): Long =
        if (pkg == AA_MBS && allgoSeconds(position, rawDuration)) position * 1000 else position

    fun openServiceMediaApp(): Boolean {
        val ctx = appContext ?: return false
        if (!serviceMedia || radioShown) return false
        val usb = usbShown
        if (!usb && current?.packageName != BT) return false
        return SaicMedia.openMusicApp(ctx, usb)
    }

    sealed class Tap {
        object Web : Tap()
        data class Open(val cn: ComponentName) : Tap()
        object Radio : Tap()
        object Nothing : Tap()
    }

    fun tapTarget(): Tap =
        if (app.mg4dash.radio.RadioEngine.isTunerActive() && radioShown) Tap.Radio
        else tapTarget(radioShown, usbShown, current?.packageName, ownerComponent())

    internal fun tapTarget(radio: Boolean, usb: Boolean, pkg: String?, owner: ComponentName?): Tap = when {
        radio -> owner?.let { Tap.Open(it) } ?: Tap.Radio
        usb -> owner?.let { Tap.Open(it) } ?: Tap.Nothing
        pkg == app.mg4dash.system.WebViewer.PKG -> Tap.Web
        pkg == null -> Tap.Radio
        else -> owner?.let { Tap.Open(it) } ?: Tap.Nothing
    }

    fun ownerComponent(): ComponentName? =
        if (radioShown) ownerOf(RADIO) else if (usbShown) ownerOf(USB) else current?.packageName?.let { ownerOf(it) }

    private fun ownerOf(pkg: String): ComponentName? = when {
        serviceMedia && (pkg == BT || pkg == USB) -> appContext?.packageManager?.getLaunchIntentForPackage(SaicMedia.HMI_PKG)?.component
        else -> ownerOnOtherFirmwares(pkg)
    }

    private fun ownerOnOtherFirmwares(pkg: String): ComponentName? = when (pkg) {
        AA_MBS -> if (ProjectionRelay.carPlay) app.mg4dash.system.Apps.CARPLAY else app.mg4dash.system.Apps.ANDROID_AUTO
        BT -> app.mg4dash.system.Apps.MEDIA
        RADIO -> appContext?.packageManager?.let { pm -> (pm.getLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(SaicRadio.HMI_PKG))?.component }
        else -> appContext?.packageManager?.getLaunchIntentForPackage(pkg)?.component
    }

    private fun activateSource(pkg: String, playIntegratedRadio: Boolean = true): Boolean {
        val ctx = appContext ?: return false
        if (serviceMedia && pkg != USB && SaicMedia.last?.playing == true) {
            Log.i(TAG, "USB paused before switching to $pkg")
            usbCommand { SaicMedia.usbPause() }
        }
        val aa = (listOfNotNull(browserControllers[AA_MBS]) + lastCandidates.filter { isAndroidAuto(it.packageName) })
            .firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        if (aa != null && pauseAaBeforeSwitch(pkg, aaPlaying = true, ProjectionRelay.carPlay)) {
            Log.i(TAG, "Android Auto paused before switching to $pkg")
            ProjectionRelay.aaControl(appContext, aa, ProjectionRelay.AA_CMD_PAUSE, KeyEvent.KEYCODE_MEDIA_PAUSE)
        }
        if (app.mg4dash.radio.RadioEngine.isTunerActive()) {
            if (pkg == RADIO) {
                if (playIntegratedRadio) app.mg4dash.radio.RadioEngine.play()
                return true
            }
            if (app.mg4dash.radio.RadioEngine.state.value.playing) {
                Log.i(TAG, "integrated radio paused before switching to $pkg")
                app.mg4dash.radio.RadioEngine.pause()
            }
        }
        if (pkg == RADIO && legacyRadio) { radioCommand { SaicRadio.play() }; return true }
        if (legacyRadio && SaicRadio.ready && SaicRadio.last?.playing == true) {
            Log.i(TAG, "old SDK: radio paused before switching to $pkg")
            radioCommand { SaicRadio.pause() }
        }
        if (serviceMedia && (pkg == BT || pkg == USB)) return activateServiceMedia(ctx, pkg)
        val (target, type) = when (pkg) {
            BT -> ComponentName("com.saicmotor.media", "com.saicmotor.media.service.MediaService") to 2
            USB -> ComponentName("com.saicmotor.media", "com.saicmotor.media.service.MediaService") to 0
            RADIO -> ComponentName("com.saicmotor.radio", "com.saicmotor.radio.service.RadioService") to -2
            else -> return false
        }
        val cmd = SaicCommand().setEvent(0x8001).setTargetType(type).setTargetPackage("com.saicmotor.launcher")
        return try {
            ctx.startService(android.content.Intent().setComponent(target).setPackage(target.packageName).putExtra("command", cmd))
            Log.i(TAG, "audio source switch: $cmd → ${target.flattenToShortString()}")
            true
        } catch (e: Exception) {
            Log.w(TAG, "audio source switch failed: ${e.message}"); false
        }
    }

    private fun mockLogo(): Bitmap {
        val size = 320
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.shader = android.graphics.LinearGradient(
            0f, 0f, size.toFloat(), size.toFloat(),
            0xFFFF5F6D.toInt(), 0xFF6A11CB.toInt(), android.graphics.Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
        p.shader = null
        p.color = 0x33FFFFFF
        c.drawCircle(size * 0.82f, size * 0.18f, size * 0.38f, p)
        p.color = 0xFFFFFFFF.toInt()
        p.textAlign = android.graphics.Paint.Align.CENTER
        p.typeface = app.mg4dash.ui.Fonts.of("sans-serif-black", android.graphics.Typeface.BOLD)
        p.textSize = size * 0.30f
        c.drawText("RADIO", size / 2f, size * 0.52f, p)
        p.textSize = size * 0.20f
        p.typeface = app.mg4dash.ui.Fonts.medium
        c.drawText("DAB+  FM", size / 2f, size * 0.76f, p)
        return bmp
    }

    private val BROWSERS = listOf(
        ComponentName("com.saicmotor.radio", "com.saicmotor.radio.service.RadioMBService"),
        ComponentName("com.android.bluetooth", "com.android.bluetooth.a2dpsink.mbs.A2dpMediaBrowserService"),
        ComponentName("com.saicmotor.media", "com.saicmotor.media.mbs.Usb1MediaBrowserService"),
        ComponentName("com.allgo.remoteui.mediabrowserservice", "com.allgo.remoteui.mediabrowserservice.RemoteUIMediaBrowserService"),
    )
    private const val RADIO = "com.saicmotor.radio"
    private const val BT = "com.android.bluetooth"
    private const val USB = "com.saicmotor.media"
    private const val AA_MBS = ProjectionRelay.AA_MBS
    private val ANALOG = Regex("^(FM|AM) [0-9.,]+$")
    private val FREQ_ONLY = Regex("^[0-9]+(?:[.,][0-9]+)?\\s*(?:MHz|kHz)$", RegexOption.IGNORE_CASE)

    internal fun analogKhz(title: String): Int {
        val t = title.trim()
        if (!ANALOG.matches(t) || !t.startsWith("FM")) return -1
        val mhz = t.substring(3).replace(',', '.').toDoubleOrNull() ?: return -1
        return Math.round(mhz * 1000).toInt()
    }
}
