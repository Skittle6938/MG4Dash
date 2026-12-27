package app.mg4dash.cards

import android.app.Activity
import android.content.res.ColorStateList
import android.os.SystemClock
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import app.mg4dash.R
import app.mg4dash.media.LyricsChoices
import app.mg4dash.media.LyricsClock
import app.mg4dash.media.LyricsRepo
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Prefs
import app.mg4dash.ui.LyricsOverlay
import app.mg4dash.ui.MediaStyle
import app.mg4dash.ui.Soft
import app.mg4dash.ui.Themes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The lyrics button of the media card (an option, on by default): there only once the song's lyrics are found, it opens
 * them on the full screen ([Karaoke]). Option on, each new song is looked up once, unless the Lyrics card or the pill
 * does it already (their answer is shared, [LyricsRepo.answer]); option off, nothing is looked up.
 */
class MediaLyrics(private val activity: Activity, private val style: MediaStyle) : Karaoke.Host {
    private val prefs = Prefs(activity)
    private val lyricsPrefs = LyricsCardPrefs(activity)
    private val karaoke = Karaoke(activity, this)
    private val clock = LyricsClock()
    private var now = MediaHub.NowPlaying()
    private var key = ""
    private var track: LyricsRepo.Track? = null
    private var shiftMs = 0L
    private var scope: CoroutineScope? = null
    private var search: Job? = null
    /** The song whose cache was read: not read again while it waits for an allowed network. */
    private var cacheRead = ""

    val button = ImageButton(activity).apply {
        val d = resources.displayMetrics.density
        val pad = Math.round(style.cornerDp * (1 - ICON_SHARE) / 2 * d)
        setImageResource(R.drawable.ic_lyrics); scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(pad, pad, pad, pad)
        imageTintList = ColorStateList.valueOf(Themes.color(activity, R.color.text_value))
        // Soft: a light round on the cover, as the player's other buttons
        background = if (Soft.on(activity)) style.softRound(MediaStyle.SOFT_CORNER) else CardKit.buttonBackground(activity).apply { cornerRadius = 60 * d }
        contentDescription = activity.getString(R.string.wc_lyrics)
        setOnClickListener { readShift(); karaoke.open(activity); tick() }
    }

    private val ticker = object : Runnable {
        override fun run() {
            val lines = track?.synced
            if (!karaoke.isOpen || lines == null) return
            karaoke.draw()
            button.postDelayed(this, LyricsScroll.untilNext(lines, karaokePosition()))
        }
    }
    private fun tick() { button.removeCallbacks(ticker); if (karaoke.isOpen) button.post(ticker) }

    init { style.corner(button) }

    /** While home is in sight; its search and its karaoke stop with it. */
    suspend fun follow() {
        try {
            coroutineScope {
                scope = this
                launch { LyricsRepo.answer.collect { take() } }
                launch { LyricsChoices.version.collect { readShift() } }
                // A paused song publishes nothing more: the card back on the screen, the Lyrics card gone or a Wi-Fi back
                launch {
                    while (true) {
                        val pending = key.isNotEmpty() && track == null && !answered()
                        delay(if (pending) 1_000L else 5_000L)
                        if (needed()) startSearch(now)
                    }
                }
                MediaHub.now.collect { update(it) }
            }
        } finally {
            stopSearch(); scope = null
            button.removeCallbacks(ticker); karaoke.dismiss()
        }
    }

    /** The option was changed. */
    fun refresh() = update(now)

    private fun update(m: MediaHub.NowPlaying) {
        now = m
        clock.update(m, SystemClock.elapsedRealtime())
        val k = if (prefs.mediaLyricsButton && LyricsRepo.searchable(m)) LyricsRepo.key(m.artist, m.title) else ""
        if (k != key) {
            stopSearch()
            key = k; track = null; cacheRead = ""
            if (k.isNotEmpty()) LyricsRepo.start(activity)
            readShift(); karaoke.song(m)
        }
        take()
        if (needed()) startSearch(m) else if (othersSearch()) search?.cancel()
        karaoke.draw()
    }

    private fun answered() = LyricsRepo.answer.value?.key == key

    /** The Lyrics card or the pill looks the song up: theirs is enough. */
    private fun othersSearch() = MediaHub.lyricsCardShown || LyricsOverlay.active

    private fun needed() = key.isNotEmpty() && track == null && !answered() && !othersSearch() && search?.isActive != true &&
        (style.shown || karaoke.isOpen)

    private fun startSearch(m: MediaHub.NowPlaying) {
        val k = key
        search = scope?.launch {
            if (cacheRead != k) {
                // Songs skipped one after the other are not looked up
                delay(1000)
                cacheRead = k
                if (LyricsRepo.cached(m.artist, m.title) != null) return@launch
            }
            if (LyricsRepo.networkAllowed(activity)) LyricsRepo.lookup(m.artist, m.title, m.durationMs)
        }
    }

    private fun stopSearch() {
        if (search?.isActive == true) { search?.cancel(); if (!othersSearch()) LyricsRepo.cancelActiveRequest() }
        search = null
    }

    /** The answer for this song, whoever asked. */
    private fun take() {
        val a = LyricsRepo.answer.value?.takeIf { key.isNotEmpty() && it.key == key }
        if (a != null && a.track !== track) { track = a.track; karaoke.fit(); karaoke.draw(); tick() }
        style.showCorner(track?.let { !it.instrumental && (!it.synced.isNullOrEmpty() || !it.plain.isNullOrBlank()) } == true)
    }

    private fun readShift() {
        shiftMs = if (key.isEmpty()) 0L else LyricsChoices.shiftMs(now.artist, now.title)
        karaoke.draw(); tick()
    }

    override val karaokeNow get() = now
    override val karaokeTrack get() = track
    override val karaokeShiftMs get() = shiftMs
    override val karaokeStatus: String get() = activity.getString(when {
        !LyricsRepo.searchable(now) -> if (now.available && LyricsRepo.radio(now)) R.string.ly_radio else R.string.ly_waiting
        answered() && search?.isActive != true -> R.string.ly_none
        !LyricsRepo.networkAllowed(activity) -> R.string.ly_wifi_only
        else -> R.string.ly_searching
    })
    override fun karaokePosition() = clock.lyricsAt(SystemClock.elapsedRealtime(), lyricsPrefs.leadMs + shiftMs)
    override fun setShift(ms: Long) { if (LyricsRepo.searchable(now)) { LyricsChoices.setShift(now.artist, now.title, ms); readShift() } }

    override fun openPicker() {
        val s = scope ?: return
        // The lyrics chosen come back as the song's answer
        if (LyricsRepo.searchable(now)) LyricsPicker.open(activity, s, now, track?.id ?: 0L, onChosen = { take() }, onSearchAgain = { searchAgain() })
    }

    override fun searchAgain() {
        val m = now
        if (!LyricsRepo.searchable(m) || !LyricsRepo.networkAllowed(activity)) return
        stopSearch()
        search = scope?.launch { LyricsRepo.lookup(m.artist, m.title, m.durationMs, force = true) }
        search?.invokeOnCompletion { button.post { karaoke.draw() } }
        karaoke.draw()
    }

    override fun toggleOverlay() { LyricsOverlay.toggle(activity); karaoke.paintOverlayButton() }
    override fun karaokeClosed() { button.removeCallbacks(ticker) }

    private companion object {
        /** The icon in its button: 38 of 72 dp. */
        const val ICON_SHARE = .53f
    }
}
