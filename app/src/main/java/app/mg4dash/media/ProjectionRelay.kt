package app.mg4dash.media

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Handler
import android.view.KeyEvent
import app.mg4dash.system.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Centralized Android Auto / CarPlay relay extracted from `MediaHub`.
 * Holds AllGo raw Binder clients (`IAndroidAutoMainService` tx 25, `ICarPlayService` tx 4/13),
 * Android Auto audio-usage speaking detection, `#99`/`#106` `selectProjectionSource`,
 * `#142` `watchCarPlaySkip`, media control dispatch, and CarPlay Now Playing launch.
 */
object ProjectionRelay {
    private const val TAG = "Media"

    const val AA_MBS = "com.allgo.remoteui.mediabrowserservice"
    const val AA_SERVICE_DESCRIPTOR = "com.allgo.app.androidauto.IAndroidAutoMainService"
    const val AA_TX_MEDIA_CONTROL = 25   // IBinder.FIRST_CALL_TRANSACTION + 24
    const val AA_CMD_PLAY = 1
    const val AA_CMD_PAUSE = 2
    const val AA_CMD_NEXT = 3
    const val AA_CMD_PREVIOUS = 4

    const val CP_SERVICE_DESCRIPTOR = "com.allgo.carplay.service.ICarPlayService"
    const val CP_TX_DISPATCH_KEY = 4
    const val CP_TX_LAUNCH_APP = 13
    const val CP_APP_NOW_PLAYING = 4

    /** SAIC source types of CarPlay (its audio, and its Siri / navigation prompts). */
    val CARPLAY_SOURCES = setOf(50, 52)

    /** Audio usages that are not music: voice call, ringtone, alarm, notifications, accessibility, guidance, sounds, assistant. */
    private val NOT_MUSIC = setOf(2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 16)

    /** Android Auto's reconnection time: its music this recent keeps it a source whatever AllGo says. */
    internal const val AA_MUSIC_HOLD_MS = 15_000L

    fun isAllGoAaSourceCode(code: Int?): Boolean = code == 70
    fun isCarPlaySourceCode(code: Int?): Boolean = code != null && code in 50..56

    fun isAndroidAuto(pkg: String?): Boolean =
        pkg == AA_MBS || pkg?.startsWith("com.allgo.app.androidauto") == true

    /** A started player with this usage is real Android Auto playback (music, game, or undeclared). */
    internal fun realMediaUsage(usage: Int): Boolean = usage !in NOT_MUSIC

    /**
     * No phone on Android Auto: AllGo says none ([live] false) and no AllGo player has played music for
     * [AA_MUSIC_HOLD_MS].
     */
    internal fun aaNoPhone(live: Boolean?, musicAt: Long, now: Long): Boolean =
        live == false && (musicAt <= 0L || now - musicAt >= AA_MUSIC_HOLD_MS)

    /**
     * CarPlay has the car's source: the SAIC media service's current source is CarPlay's (50, 52), when it answers
     * (old SDK firmwares, SWI165…); otherwise the source MG4Dash follows.
     */
    internal fun carPlayTaken(saicSource: Int?, followed: String?): Boolean =
        if (saicSource != null) saicSource in CARPLAY_SOURCES else followed == AA_MBS

    /**
     * #106: the car's USB player starts by itself (a stick plugged in) while CarPlay is the source: it takes the SAIC
     * top bar from CarPlay. Never when USB is the driver's source. True: pause it and give the source back to CarPlay.
     */
    internal fun usbTakesTheBar(
        wasPlaying: Boolean?,
        playing: Boolean?,
        carPlay: Boolean,
        pinned: String?,
        source: String?,
    ): Boolean =
        playing == true && wasPlaying != true && carPlay && pinned != USB && source != USB &&
            (pinned == AA_MBS || source == AA_MBS)

    /** The #99 rescue, once: CarPlay has not the sound, it came from the radio and the radio really still plays. */
    internal fun handoverRetry(taken: Boolean, fromRadio: Boolean, radioPlaying: Boolean, attempt: Int): Boolean =
        !taken && fromRadio && radioPlaying && attempt == 0

    /** Switching to [target]: Android Auto, playing, is paused first; never when going to it, nor CarPlay (toggle key only). */
    internal fun pauseAaBeforeSwitch(target: String, aaPlaying: Boolean, carPlay: Boolean): Boolean =
        aaPlaying && !carPlay && !isAndroidAuto(target)

    /**
     * #142, 4 s after a skip on CarPlay: "ok" when the song shown changed; "other" when another session of the same
     * player has a new song (MG4Dash reads the wrong one); "stuck" when no session of it changed (the player is silent).
     */
    internal fun skipCheck(before: String, shown: String, sessions: List<String?>): String = when {
        shown != before -> "ok"
        sessions.any { it != null && it != before } -> "other"
        else -> "stuck"
    }

    /**
     * Wheel play button (#78 / MG4Radio#38): for Android Auto, on first boot before the user has tapped Play once,
     * the car's center wheel button (code 301) is not always routed to AA yet: relay an explicit PLAY command.
     */
    internal fun shouldRelayWheelPlayToAa(
        pkg: String?,
        carPlay: Boolean,
        radioShown: Boolean,
        usbShown: Boolean,
        playing: Boolean,
        sourcePkg: String?,
        aaEverPlayed: Boolean,
    ): Boolean = !carPlay && !radioShown && !usbShown && isAndroidAuto(pkg) && !playing &&
        (sourcePkg != AA_MBS || !aaEverPlayed)

    private const val USB = "com.saicmotor.media"
    private const val RADIO = "com.saicmotor.radio"

    // ── Mutable relay state ──────────────────────────────────────────────────

    @Volatile internal var aaService: android.os.IBinder? = null
    @Volatile internal var cpService: android.os.IBinder? = null
    @Volatile internal var cpBinding: Boolean = false
    @Volatile internal var cpNullAt: Long = 0L
    @Volatile internal var carPlay: Boolean = false
    private var carPlayLogged: String? = null

    /** Last time an Android Auto (AllGo) player played real music, and whether the usages could be read. */
    @Volatile internal var aaMediaAt: Long? = null
    /** Last time real music came out of an AllGo player by its audio usage only (never the session's state, #36). */
    @Volatile internal var aaUsageMusicAt: Long = 0L
    @Volatile internal var aaUsagesRead: Boolean = true
    @Volatile internal var latestAaUsages: List<Int>? = null
    @Volatile private var cfgPidMethod: java.lang.reflect.Method? = null
    @Volatile private var cfgStateMethod: java.lang.reflect.Method? = null
    @Volatile private var allgoPids: Set<Int> = emptySet()
    @Volatile private var allgoPidsAt: Long = 0L
    @Volatile internal var androidAutoSpeaking: Boolean = false
    private var aaUsagesSeen: List<Int>? = null
    private var aaFallbackLogged = false

    /** Metadata callbacks received (any player): the #142 log tells a silent player from a missed callback. */
    @Volatile internal var metadataCallbacks: Int = 0
    /** Lyrics card on screen / karaoke open (#142 log only: the issue happens with them). */
    @Volatile internal var lyricsCardShown: Boolean = false
    @Volatile internal var karaokeShown: Boolean = false
    private var lastSkipRepairAt = 0L
    private var skipWatchAt = 0L

    private var appContextProvider: () -> Context? = { null }

    internal fun attachContext(provider: () -> Context?) {
        appContextProvider = provider
    }

    private val aaConnection = object : android.content.ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: android.os.IBinder?) {
            aaService = service
            Log.i(TAG, "Android Auto service connected")
        }
        override fun onServiceDisconnected(name: ComponentName?) { aaService = null }
    }

    internal val cpConnection = object : android.content.ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: android.os.IBinder?) {
            cpService = service
            cpBinding = false
            Log.i(TAG, "CarPlay service connected")
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            cpService = null
            cpBinding = false
            Log.i(TAG, "CarPlay service disconnected")
        }
        override fun onBindingDied(name: ComponentName?) {
            Log.w(TAG, "CarPlay service binding died")
            dropCarPlayService(appContextProvider())
        }
        override fun onNullBinding(name: ComponentName?) {
            Log.w(TAG, "CarPlay service null binding")
            cpNullAt = android.os.SystemClock.uptimeMillis()
            dropCarPlayService(appContextProvider())
        }
    }

    internal fun setCarPlay(v: Boolean, main: Handler, ctxProvider: () -> Context?) {
        carPlay = v
        // #142: bound as soon as CarPlay is the source, so the first skip goes through its service like the
        // next ones, never through the system media key while the binding is still on its way
        if (v && cpService == null && !cpBinding) main.post { bindCarPlay(ctxProvider()) }
    }

    internal fun bindAndroidAuto(ctx: Context?) {
        val c = ctx ?: return
        try {
            val ok = c.bindService(
                Intent().setComponent(
                    ComponentName("com.allgo.app.androidauto", "com.allgo.app.androidauto.AndroidAutoMainService"),
                ),
                aaConnection,
                Context.BIND_AUTO_CREATE,
            )
            Log.i(TAG, "binding Android Auto service: $ok")
        } catch (e: Exception) {
            Log.w(TAG, "Android Auto service: ${e.message}")
        }
    }

    internal fun dropCarPlayService(ctx: Context?) {
        cpService = null
        cpBinding = false
        try { ctx?.unbindService(cpConnection) } catch (_: Exception) {}
    }

    internal fun bindCarPlay(ctx: Context?) {
        val c = ctx ?: return
        if (cpService != null || cpBinding) return
        if (cpNullAt != 0L && android.os.SystemClock.uptimeMillis() - cpNullAt < 60_000) return
        try {
            val ok = c.bindService(
                Intent().setComponent(
                    ComponentName("com.allgo.carplay.service", "com.allgo.carplay.service.CarPlayService"),
                ),
                cpConnection,
                Context.BIND_AUTO_CREATE,
            )
            cpBinding = ok
            Log.i(TAG, "binding CarPlay service: $ok")
        } catch (e: Exception) {
            Log.w(TAG, "CarPlay service: ${e.message}")
        }
    }

    internal fun cpCall(ctx: Context?, tx: Int, vararg args: Int): Boolean {
        val b = cpService ?: run { bindCarPlay(ctx); return false }
        if (!b.isBinderAlive) {
            Log.w(TAG, "CarPlay service binder dead before transaction $tx")
            dropCarPlayService(ctx)
            bindCarPlay(ctx)
            return false
        }
        val data = android.os.Parcel.obtain()
        val reply = android.os.Parcel.obtain()
        return try {
            data.writeInterfaceToken(CP_SERVICE_DESCRIPTOR)
            args.forEach { data.writeInt(it) }
            b.transact(tx, data, reply, 0)
            reply.readException()
            Log.i(TAG, "CarPlay transaction $tx ${args.joinToString()} → ${reply.readInt()}")
            true
        } catch (e: android.os.DeadObjectException) {
            Log.w(TAG, "CarPlay transaction $tx: binder dead (${e.message})")
            dropCarPlayService(ctx)
            bindCarPlay(ctx)
            false
        } catch (e: Exception) {
            Log.w(TAG, "CarPlay transaction $tx: ${e.message}")
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /** [aaNoPhone] now, with a log line when Android Auto's music overrides AllGo's "no phone". */
    internal fun aaGone(projectionLive: Boolean?): Boolean {
        val gone = aaNoPhone(projectionLive, aaUsageMusicAt, android.os.SystemClock.uptimeMillis())
        val fallback = projectionLive == false && !gone
        if (fallback != aaFallbackLogged) {
            aaFallbackLogged = fallback
            Log.i(
                TAG,
                if (fallback) "Android Auto plays music while AllGo says no phone: kept as a source"
                else "Android Auto: back to AllGo's answer (${if (projectionLive == false) "no phone" else "phone or unknown"})",
            )
        }
        return gone
    }

    internal fun watchAaPlayers(
        now: Long,
        aaController: MediaController?,
        onSpeakingChanged: () -> Unit,
    ) {
        // Its media session playing is real music too, in case its sound does not show as a player of its own
        if (aaController?.playbackState?.state == PlaybackState.STATE_PLAYING) aaMediaAt = now
        val usages = latestAaUsages
        aaUsagesRead = usages != null
        if (usages == null) return
        if (usages != aaUsagesSeen) {
            aaUsagesSeen = usages
            Log.i(TAG, "Android Auto players: usages $usages")
        }
        val speaking = usages.any {
            it == android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE ||
                it == android.media.AudioAttributes.USAGE_ASSISTANT
        }
        if (speaking != androidAutoSpeaking) {
            androidAutoSpeaking = speaking
            onSpeakingChanged()
        }
        if (usages.any(::realMediaUsage)) {
            aaMediaAt = now
            aaUsageMusicAt = now
        }
    }

    /** Usages of the started players of the AllGo processes (Android Auto, CarPlay), sorted; null if unreadable. */
    internal fun aaUsages(ctx: Context?): List<Int>? = try {
        val c = ctx ?: throw IllegalStateException("no context")
        val audio = c.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        val cfgs = audio.activePlaybackConfigurations
        if (cfgs.isEmpty()) return emptyList()
        val pidM = cfgPidMethod ?: cfgs.first().javaClass.getMethod("getClientPid").also { cfgPidMethod = it }
        val stateM = cfgStateMethod ?: cfgs.first().javaClass.getMethod("getPlayerState").also { cfgStateMethod = it }
        val active = ArrayList<Pair<Int, Int>>(cfgs.size)
        for (cfg in cfgs) {
            val state = stateM.invoke(cfg) as Int
            if (state == 2) active += (pidM.invoke(cfg) as Int) to cfg.audioAttributes.usage   // PLAYER_STATE_STARTED
        }
        if (active.isEmpty()) return emptyList()
        val now = android.os.SystemClock.elapsedRealtime()
        var pids = allgoPids
        val cacheAge = now - allgoPidsAt
        val miss = pids.isEmpty() || active.none { it.first in pids }
        if (allgoPidsAt == 0L || cacheAge >= 10_000L || (miss && cacheAge >= 2_000L)) {
            val am = c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            pids = am.runningAppProcesses.orEmpty()
                .filter { it.processName.startsWith("com.allgo.") }
                .map { it.pid }
                .toSet()
            allgoPids = pids
            allgoPidsAt = now
        }
        active.filter { it.first in pids }.map { it.second }.sorted()
    } catch (e: Throwable) {
        if (aaUsagesRead) Log.w(TAG, "Android Auto players unreadable: ${(e.cause ?: e).message}")
        null
    }

    internal fun logCarPlayState(state: Int?, title: String, artist: String, hasCover: Boolean) {
        val seen = "state $state, title ${title.isNotBlank()}, cover $hasCover, track ${Integer.toHexString("$title|$artist".hashCode())}"
        if (seen != carPlayLogged) {
            carPlayLogged = seen
            Log.i(TAG, "CarPlay: $seen")
        }
    }

    private fun trackOf(c: MediaController): String? = try { c.metadata } catch (_: Exception) { null }?.let {
        "${it.getString(MediaMetadata.METADATA_KEY_TITLE) ?: it.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""}|" +
            (it.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: it.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: "")
    }

    private fun hash(s: String?) = s?.let { Integer.toHexString(it.hashCode()) }

    /**
     * #142: CarPlay's song not changed 4 s after a skip, while the music goes on. Logged with every session of the
     * player, the lyrics card's state and whether a lyrics request is running; then its sessions are watched again,
     * once a minute at most.
     */
    internal fun watchCarPlaySkip(
        what: String,
        main: Handler,
        current: () -> MediaController?,
        allCandidates: () -> List<MediaController>,
        browserController: (String) -> MediaController?,
        shownTrack: () -> String,
        repairAfterSkip: () -> Unit,
    ) {
        if (!carPlay || current()?.let { isAndroidAuto(it.packageName) } != true) return
        // One check per press: the wheel reaches both wheelPressed and next()
        val at = android.os.SystemClock.uptimeMillis()
        if (at - skipWatchAt < 1_000) return
        skipWatchAt = at
        val before = shownTrack()
        val callbacks = metadataCallbacks
        main.postDelayed({
            val c = current()?.takeIf { carPlay && isAndroidAuto(it.packageName) } ?: return@postDelayed
            val all = (allCandidates().filter { it.packageName == c.packageName } + listOfNotNull(browserController(c.packageName)))
                .distinctBy { it.sessionToken }
            val sessions = all.map { trackOf(it) }
            val shown = shownTrack()
            val verdict = skipCheck(before, shown, sessions)
            Log.i(
                TAG,
                "CarPlay $what after 4 s: $verdict (track ${hash(before)} → shown ${hash(shown)}; sessions " +
                    all.joinToString { "${hash(trackOf(it))}/${it.playbackState?.state}${if (it.sessionToken == c.sessionToken) "*" else ""}" } +
                    "), metadata callbacks +${metadataCallbacks - callbacks}, lyrics card $lyricsCardShown, karaoke $karaokeShown, " +
                    "lyrics request ${LyricsRepo.busy}, CarPlay service ${cpService != null}",
            )
            if (verdict == "ok") return@postDelayed
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastSkipRepairAt < 60_000) return@postDelayed
            lastSkipRepairAt = now
            repairAfterSkip()
        }, 4_000)
    }

    /**
     * Moves to the CarPlay source like the stock launcher (onSwitchCarPlayAASourceOnly): key 1 to AllGo's RemoteUI
     * service, which gives main audio back to the iPhone, with #99 rescue and #106 USB pause guard.
     */
    internal fun selectProjectionSource(
        attempt: Int = 0,
        ctx: Context?,
        main: Handler,
        io: CoroutineScope,
        serviceMedia: Boolean,
        sourceRequest: () -> Long,
        sourcePkg: () -> String?,
        pinnedPkg: () -> String?,
        radioShown: () -> Boolean,
        radioPlaying: () -> Boolean,
        pauseRadio: () -> Unit,
    ) {
        val c = ctx ?: return
        val request = sourceRequest()
        val rescue = attempt > 0
        if (rescue) {
            Log.i(TAG, "CarPlay: rescue #99 (the radio is still playing)")
            pauseRadio()
        }
        val fromRadio = sourcePkg() == RADIO || radioShown()
        // The car's USB player playing (a stick plugged in): it holds the SAIC top bar, CarPlay's key alone did not
        // take it back (#106). Paused first, unless USB is the driver's source
        val usbFirst = serviceMedia && SaicMedia.last?.playing == true && pinnedPkg() != USB && sourcePkg() != USB
        Thread {
            if (usbFirst) {
                Log.i(TAG, "CarPlay : lecteur USB mis en pause")
                SaicMedia.usbPause()
                Thread.sleep(300)
            }
            if (rescue) Thread.sleep(300)
            if (sourceRequest() != request) return@Thread
            if (!app.mg4dash.system.Projection.mediaKey(c, app.mg4dash.system.Projection.KEY_SELECT_SOURCE)) {
                systemMediaKey(c, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            }
            if (rescue) systemMediaKey(c, KeyEvent.KEYCODE_MEDIA_PLAY)
        }.start()
        main.postDelayed({
            io.launch {
                val saic = if (serviceMedia) SaicMedia.currentSource() else null
                main.post {
                    if (sourceRequest() != request) return@post
                    val taken = carPlayTaken(saic, sourcePkg())
                    if (taken) {
                        Log.i(TAG, "CarPlay : source prise" + (saic?.let { " (SAIC $it)" } ?: "") + if (rescue) " (secours #99)" else "")
                    } else {
                        Log.i(TAG, "CarPlay audio after source key: still on ${saic?.let { "SAIC $it" } ?: sourcePkg()}" + if (rescue) " (after the rescue)" else "")
                    }
                    if (handoverRetry(taken, fromRadio, radioPlaying(), attempt) && pinnedPkg() == AA_MBS) {
                        selectProjectionSource(
                            attempt = attempt + 1,
                            ctx = c,
                            main = main,
                            io = io,
                            serviceMedia = serviceMedia,
                            sourceRequest = sourceRequest,
                            sourcePkg = sourcePkg,
                            pinnedPkg = pinnedPkg,
                            radioShown = radioShown,
                            radioPlaying = radioPlaying,
                            pauseRadio = pauseRadio,
                        )
                    }
                }
            }
        }, 2000)
    }

    /** Media key to CarPlay; without the service, system media key. */
    internal fun systemMediaKey(ctx: Context?, code: Int) {
        if (cpCall(ctx, CP_TX_DISPATCH_KEY, code, 2)) return
        val am = ctx?.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return
        val t = android.os.SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
        Log.i(TAG, "CarPlay: system media key $code")
    }

    /** Touch on the media card in CarPlay: CarPlay in front, on the "Now Playing" screen. */
    internal fun openCarPlayNowPlaying(
        ctx: Context?,
        main: Handler,
        radioShown: Boolean,
        projectionLive: Boolean?,
        currentPkg: String?,
    ): Boolean {
        if (!carPlay || radioShown || projectionLive == false || !isAndroidAuto(currentPkg)) return false
        val c = ctx ?: return false
        app.mg4dash.system.Apps.open(c, app.mg4dash.system.Apps.CARPLAY, "CarPlay")
        main.postDelayed({ cpCall(c, CP_TX_LAUNCH_APP, CP_APP_NOW_PLAYING) }, 600)
        return true
    }

    /** Command sent to the Android Auto service; otherwise, media key to its session. */
    internal fun aaControl(ctx: Context?, c: MediaController, code: Int, fallbackKey: Int) {
        if (carPlay) {
            // CarPlay does not say if it is playing: play and pause go through the toggle key (85), which
            // its service accepts like the wheel (#36). CarPlay is no longer opened on source switch.
            val key = if (code == AA_CMD_PLAY || code == AA_CMD_PAUSE) KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE else fallbackKey
            systemMediaKey(ctx, key)
            return
        }
        val b = aaService
        if (b == null) {
            bindAndroidAuto(ctx)
            mediaKey(c, fallbackKey)
            return
        }
        // #193: a synchronous call into another app, never on the main thread (a stuck service would freeze the home)
        Thread({
            val data = android.os.Parcel.obtain()
            val reply = android.os.Parcel.obtain()
            try {
                data.writeInterfaceToken(AA_SERVICE_DESCRIPTOR)
                data.writeInt(code)
                b.transact(AA_TX_MEDIA_CONTROL, data, reply, 0)
                reply.readException()
                Log.i(TAG, "Android Auto command $code → ${reply.readInt()}")
            } catch (e: Exception) {
                Log.w(TAG, "Android Auto command $code: ${e.message}")
                try { mediaKey(c, fallbackKey) } catch (_: Exception) { }
            } finally {
                data.recycle()
                reply.recycle()
            }
        }, "aa-control").start()
    }

    /** Press + release of a media key, sent to the player's session. */
    internal fun mediaKey(c: MediaController, code: Int) {
        val t = android.os.SystemClock.uptimeMillis()
        val ok = c.dispatchMediaButtonEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)) and
            c.dispatchMediaButtonEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
        Log.i(TAG, "media key $code → ${c.packageName}: $ok")
    }

    internal fun aaTopScreen(context: Context?): Boolean = try {
        @Suppress("DEPRECATION")
        val top = (context?.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)
            ?.getRunningTasks(1)?.firstOrNull()?.topActivity?.packageName
        top != null && isAndroidAuto(top)
    } catch (_: Throwable) { false }
}
