package app.mg4dash.media

import android.content.Context
import android.media.session.MediaController
import android.os.Handler
import android.os.SystemClock
import app.mg4dash.system.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Handles steering-wheel key interception and temporary media-group muting when the stock launcher
 * routes wheel keys to the radio while another app's player is active (#36, #98).
 */
internal class WheelInterceptController(
    private val main: Handler,
    private val io: CoroutineScope,
    private val host: Host,
) {
    interface Host {
        val appContext: Context?
        val current: MediaController?
        val sourcePkg: String?
        val lastCandidates: List<MediaController>
        val browserControllers: Map<String, MediaController>
        fun otherAppShown(): Boolean
        fun isPlaying(c: MediaController): Boolean
        fun setPinnedPkg(pkg: String?)
        fun setSourcePkg(pkg: String?)
        fun userAction(why: String)
        fun watchCarPlaySkip(what: String)
        fun switchTo(pkg: String, play: Boolean)
    }

    private val wheel = WheelLatch()

    /** App given back its source after a wheel button, and when: a second press soon after went to the radio (#98). */
    @Volatile private var wheelBack: String? = null
    @Volatile private var wheelBackAt = 0L

    /** What the last press read of its app (a press on an app not shown keeps it). */
    @Volatile private var lastWheelPlaying = false
    /** App paused by the wheel's play / pause, until it plays again (#36). */
    @Volatile private var wheelPausedPkg: String? = null
    @Volatile private var wheelPausedAt = 0L
    @Volatile private var resumePkg: String? = null
    @Volatile private var wheelSilence = false

    private val wheelSilenceMax = Runnable { endWheelSilence("${WHEEL_SILENCE_MAX_MS / 1000} s at most") }
    private val silenceEnd = Runnable { endWheelSilence("the app has the sound") }
    private val resumeRun = Runnable {
        val pkg = resumePkg ?: return@Runnable endWheelSilence("no app to resume")
        val c = controllerFor(pkg) ?: return@Runnable endWheelSilence("app gone")
        if (!host.isPlaying(c)) {
            Log.i(TAG, "$pkg paused by the radio's passage: play")
            c.transportControls.play()
        }
        // The volume back once the app has the sound again (see watchAudioSource), at once if it already has it
        wheelSilenceEndsIn(host.sourcePkg)?.let { main.removeCallbacks(silenceEnd); main.postDelayed(silenceEnd, it) }
    }

    fun recentBack(): String? = wheelBack?.takeIf { SystemClock.uptimeMillis() - wheelBackAt < 3_000 }

    fun recentHeld(nowUp: Long, ms: Long): String? =
        wheel.recent(nowUp, ms) ?: wheelBack?.takeIf { nowUp - wheelBackAt < ms }

    fun clearOnUserSwitch() {
        wheel.clear()
        wheelBack = null
    }

    fun onAudioSourceChanged(src: String?) {
        // Wheel silence: over once the app has had the sound back for a moment; the radio taking it again
        // (its station change undone, ~1 s after next / previous) keeps it on
        if (wheelSilence) {
            main.removeCallbacks(silenceEnd)
            wheelSilenceEndsIn(src)?.let { main.postDelayed(silenceEnd, it) }
        }
    }

    /**
     * Radio taken back by the stock launcher right after wheel key: back to the app.
     * Handled directly on the binder thread without waiting for the main thread.
     * Returns true when this callback was consumed.
     */
    fun handleRadioTakeBack(src: String?): Boolean {
        val press = wheel.takeBack(src == RADIO, SystemClock.uptimeMillis()) ?: return false
        val back = press.app
        wheelBack = back
        wheelBackAt = SystemClock.uptimeMillis()
        Log.i(TAG, "steering wheel key sent to the radio by the stock launcher: back to $back")
        host.setSourcePkg(src)
        val fwd = press.forward
        val toggle = press.playPause
        val replay = wheelReplay(toggle, press.playing)
        // Every wheel key (volume, next / previous, play / pause): silent at once, before the radio is heard (#98, #36)
        startWheelSilence()
        val giveBack = {
            host.switchTo(back, wheelSwitchPlays(toggle, replay))
            wheelBack = back
            wheelBackAt = SystemClock.uptimeMillis()
            if (replay) {
                if (toggle) wheelPausedPkg = null
                resumeApp(back)
            } else {
                if (toggle) pauseApp(back)
                main.postDelayed({ endWheelSilence("radio paused") }, WHEEL_SILENCE_NO_RESUME_MS)
            }
        }
        if (fwd != null) undoRadioSkip(fwd) { giveBack() } else main.post { giveBack() }
        return true
    }

    fun wheelPressed(forward: Boolean?, playPause: Boolean = false) {
        if (forward != null) {
            host.userAction("wheel ${if (forward) "next" else "previous"}")
            host.watchCarPlaySkip(if (forward) "wheel next" else "wheel previous")
        } else {
            // A press during the silence: the volume back before the car applies this key's step, which would be lost
            endWheelSilence(if (playPause) "play / pause key" else "volume key")
        }
        val app = host.current?.packageName?.takeIf { host.otherAppShown() } ?: recentBack() ?: return
        // DiAuto reads play / pause itself: passed on, it would pause and restart at once
        if (playPause && handlesWheelKeys(app)) return
        // The app's state at the press; a press on another app keeps what the last one read
        var playing = if (host.current?.packageName == app) host.current?.let { host.isPlaying(it) } == true else lastWheelPlaying
        val sincePause = SystemClock.uptimeMillis() - wheelPausedAt
        if (playing && sincePause > WHEEL_PAUSE_STICKS_MS) wheelPausedPkg = null
        playing = wheelPlayingAtPress(playing, playPause, wheelPausedPkg == app, sincePause)
        lastWheelPlaying = playing
        // Published whole: the source callback (binder thread) reads one press, never parts of two (C4)
        val press = WheelLatch.Press(app, SystemClock.uptimeMillis(), forward, playPause, playing)
        wheel.press(press)
        // The card stays on the app during the brief passage through the radio
        host.setPinnedPkg(app)
        if (playPause) {
            main.postDelayed({
                if (!wheel.takeFallback(press)) return@postDelayed
                Log.i(TAG, "wheel play / pause: the radio did not take the source, $app toggled directly")
                if (press.playing) pauseApp(app) else playApp(app)
            }, WHEEL_PLAY_PAUSE_FALLBACK_MS)
        }
    }

    /**
     * Button released: next / previous to the app noted at the press (the radio may have been shown in
     * between). DiAuto only reads the wheel's play / pause, not left / right. false = no other app.
     */
    fun wheelReleased(forward: Boolean): Boolean {
        val pkg = wheel.recent(SystemClock.uptimeMillis(), WheelLatch.BACK_MS)
            ?: host.current?.packageName?.takeIf { host.otherAppShown() }
            ?: recentBack()
            ?: return false
        val c = host.browserControllers[pkg] ?: host.lastCandidates.firstOrNull { it.packageName == pkg } ?: return true
        if (forward) c.transportControls.skipToNext() else c.transportControls.skipToPrevious()
        return true
    }

    private fun controllerFor(pkg: String): MediaController? =
        (host.lastCandidates.filter { it.packageName == pkg } + listOfNotNull(host.browserControllers[pkg])).firstOrNull()

    private fun playApp(pkg: String) {
        wheelPausedPkg = null
        val c = controllerFor(pkg) ?: return
        Log.i(TAG, "$pkg: wheel play / pause, play")
        c.transportControls.play()
    }

    private fun pauseApp(pkg: String) {
        main.removeCallbacks(resumeRun)
        resumePkg = null
        val c = controllerFor(pkg) ?: return
        Log.i(TAG, "$pkg: wheel play / pause, paused")
        wheelPausedPkg = pkg
        wheelPausedAt = SystemClock.uptimeMillis()
        c.transportControls.pause()
    }

    private fun resumeApp(pkg: String) {
        // Once, 0.5 s after the last press (#98): a burst of volume presses gives a single cut, not one per press
        main.removeCallbacks(resumeRun)
        resumePkg = pkg
        main.postDelayed(resumeRun, RESUME_AFTER_MS)
    }

    /**
     * The radio changed station on a wheel button meant for another app: reverse command
     * through its session, then back to the app once the radio is back on its station.
     */
    private fun undoRadioSkip(forward: Boolean, then: () -> Unit) {
        val rc = host.browserControllers[RADIO] ?: host.lastCandidates.firstOrNull { it.packageName == RADIO }
        Log.i(TAG, "radio station change undone (${if (forward) "previous" else "next"})")
        if (rc != null) {
            if (forward) rc.transportControls.skipToPrevious() else rc.transportControls.skipToNext()
        } else {
            io.launch { if (forward) SaicRadio.previous() else SaicRadio.next() }
        }
        main.postDelayed(then, 200)
    }

    private fun startWheelSilence() {
        val ctx = host.appContext ?: return
        if (wheelSilence) return
        wheelSilence = app.mg4dash.car.CarMediaMute.mute(ctx)
        if (wheelSilence) {
            main.removeCallbacks(wheelSilenceMax)
            main.postDelayed(wheelSilenceMax, WHEEL_SILENCE_MAX_MS)
        }
    }

    private fun endWheelSilence(why: String) {
        if (!wheelSilence) return
        wheelSilence = false
        main.removeCallbacks(wheelSilenceMax)
        main.removeCallbacks(silenceEnd)
        host.appContext?.let { app.mg4dash.car.CarMediaMute.unmute(it, why) }
    }

    companion object {
        private const val TAG = "Media"
        private const val RADIO = "com.saicmotor.radio"

        /** A wheel pause sticks this long against the player's own "playing" (late state of the web app's page). */
        internal const val WHEEL_PAUSE_STICKS_MS = 5_000L
        private const val WHEEL_PLAY_PAUSE_FALLBACK_MS = 800L
        private const val RESUME_AFTER_MS = 500L
        internal const val WHEEL_SILENCE_MAX_MS = 3_000L
        internal const val WHEEL_SILENCE_TAIL_MS = 150L
        /** Without a resume (the app was paused), after the radio's pause has taken. */
        private const val WHEEL_SILENCE_NO_RESUME_MS = 400L

        /**
         * Shown app that reads the wheel's play / pause button itself (DiAuto MG4+ and its old
         * name): MG4Dash does not pass it on, otherwise it would pause and restart at once.
         */
        internal fun handlesWheelKeys(pkg: String?): Boolean =
            pkg == "com.drivehub.diauto.mg4" || pkg == "app.mg4aa"

        /**
         * The app playing at a wheel key, from what its player [says]: at play / pause, an app [pausedByWheel] less than
         * [WHEEL_PAUSE_STICKS_MS] ago counts as paused (otherwise the next press paused it again: two presses to resume).
         */
        internal fun wheelPlayingAtPress(says: Boolean, playPause: Boolean, pausedByWheel: Boolean, sincePauseMs: Long): Boolean =
            says && !(playPause && pausedByWheel && sincePauseMs <= WHEEL_PAUSE_STICKS_MS)

        /** Given back its source after the radio's passage, the app plays: play / pause toggles it, other keys keep its state. */
        internal fun wheelReplay(playPause: Boolean, wasPlaying: Boolean): Boolean =
            if (playPause) !wasPlaying else wasPlaying

        /** The source switch back to the app sends "play", except for a wheel pause (it restarted the app a second later). */
        internal fun wheelSwitchPlays(playPause: Boolean, replay: Boolean): Boolean =
            !(playPause && !replay)

        /** The car's source back to the radio while an app was just given it back by the wheel ([recentBack]): the card stays on it. */
        internal fun wheelCardKeptOn(src: String?, recentBack: String?): String? =
            recentBack?.takeIf { src == RADIO }

        /** During a wheel silence, a new car source [src]: the delay before the sound comes back, null while the radio has it. */
        internal fun wheelSilenceEndsIn(src: String?): Long? =
            if (src == RADIO) null else WHEEL_SILENCE_TAIL_MS

        /**
         * Joystick left / right (299 / 300) left to MG4Link while Android Auto is the car's media source (MG4Link #28
         * contract): it skips the track itself at the press, MG4Dash sending it too would skip twice.
         */
        internal fun wheelSkipLeftToAndroidAuto(source: String?): Boolean =
            ProjectionRelay.isAndroidAuto(source) || source?.startsWith("com.allgo.") == true
    }
}
