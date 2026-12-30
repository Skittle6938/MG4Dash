package app.mg4dash.ui

import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.energy.TripLog
import app.mg4dash.map.NavRepo
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Apps
import app.mg4dash.system.Prefs
import app.mg4dash.weather.WeatherRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

/**
 * Simple home (redrawn 18/12): the bar on the driver's side and three equal columns. Next to the driver, [SimplePane]
 * (climate, driving, energy); in the middle what matters now ([SimpleSlot]) over the time, the connections and the weather
 * ([SimpleHeader]); on the other side the media, over three shortcuts ([SimpleShortcuts]). No cards to choose, no useful
 * text under 28 sp. Right-hand drive: everything mirrored.
 */
class SimpleHome(private val a: AppCompatActivity) {
    private val kit = Kit(a)
    private val prefs = Prefs(a)

    val root: LinearLayout = kit.column()

    /** The non-dock content area inside [root] (the three columns, moved by [Dock.mount] when vertical). */
    internal val content: View
        get() = (0 until root.childCount).map { root.getChildAt(it) }.first { it.id != R.id.dock }

    internal val pane = SimplePane(a)
    internal val header = SimpleHeader(a)
    internal val slot = SimpleSlot(a)
    private val shortcuts = SimpleShortcuts(a)

    private lateinit var mediaSource: TextView
    private lateinit var mediaTitle: TextView
    private lateinit var mediaArtist: TextView
    private lateinit var mediaArt: ImageView
    private lateinit var mediaPlay: ImageButton
    private lateinit var mediaProgress: ProgressBar
    private var mediaStyle: MediaStyle? = null
    private var shownArtInit = false
    private var shownArt: android.graphics.Bitmap? = null
    private var shownArtRadio = false
    private var shownArtLogo = false
    /** The media card's lyrics button (an option). */
    internal var mediaLyrics: app.mg4dash.cards.MediaLyrics? = null; private set

    init {
        val right = Dock.rightSide(a)
        root.setBackgroundResource(R.drawable.bg_root)
        // The bar at 12 from its edge, then three columns of 587 px, 13 apart
        root.setPadding(kit.dp(if (right) 12 else 16), kit.dp(12), kit.dp(if (right) 16 else 12), kit.dp(12))

        val centre = kit.column()
        centre.addView(slot.view, kit.lp(-1, 0, 1f))
        centre.addView(header.view, kit.lp(-1, kit.dp(BAR), t = GAP))

        val media = FrameLayout(a).apply { addView(buildMedia(right), FrameLayout.LayoutParams(-1, -1)) }
        val side = kit.column()
        side.addView(media, kit.lp(-1, 0, 1f))
        side.addView(shortcuts.view, kit.lp(-1, kit.dp(BAR), t = GAP))
        val columns = kit.row().apply { isBaselineAligned = false }
        val order = listOf(pane.view, centre, side)
        (if (right) order.reversed() else order).forEachIndexed { i, v -> columns.addView(v, kit.lp(0, -1, 1f, l = if (i > 0) GAP else 0)) }
        root.addView(columns, kit.lp(-1, 0, 1f))
        // Vertical swipe on the music card: next / previous source (like the other homes)
        SwipeBox.wrap(media.getChildAt(0), vertical = true, horizontal = false) { MediaHub.cycleSource(it) }
            .onHorizontal = { if (it > 0) MediaHub.next() else MediaHub.previous() }

        val dock = LinearLayout(a)
        root.addView(dock)
        Dock.mount(a, root, dock, Dock.Page.HOME, gapDp = GAP)
        shortcuts.render()
    }

    fun start(lifecycleOwner: LifecycleOwner = a) {
        lifecycleOwner.lifecycleScope.launch {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                pane.shown(true); slot.shown(true)
                launch {
                    var shown: app.mg4dash.car.VehicleState? = null
                    CarBridge.state.collect {
                        val q = it.copy(speedKmh = null, odometerKm = null)
                        if (q != shown) { shown = q; pane.render(it); slot.render(it, ChargeLog.live.value); weather() }
                    }
                }
                launch { ChargeLog.live.collect { slot.render(CarBridge.state.value, it) } }
                launch { NavRepo.nav.collect { slot.render(it); pane.render(CarBridge.state.value) } }
                launch { TripLog.current.collect { pane.render(CarBridge.state.value) } }
                launch { pane.followInside() }
                launch { EnergyMonitor.sinceStart.collect { pane.render(CarBridge.state.value) } }
                // The charge limit, wherever it was changed: on either battery here, a tile, the stock app
                launch { ChargeLimit.updates.collect { val s = CarBridge.state.value; pane.render(s); slot.render(s, ChargeLog.live.value) } }
                launch(Dispatchers.IO) { ChargeLimit.follow(a) }
                launch { MediaHub.now.collect { renderMedia(it) } }
                launch { mediaLyrics?.follow() }
                launch { WeatherRepo.shown.collect { weather() } }
                launch { CarBridge.driveRefused.collect { Toasts.show(a, R.string.dv_not_confirmed) } }
                launch { shortcuts.follow() }
                try { awaitCancellation() } finally { pane.shown(false); slot.shown(false) }
            }
        }
    }

    private fun weather() {
        val w = WeatherRepo.shown.value; val s = CarBridge.state.value
        header.render(w, s); slot.render(w, s)
    }

    fun onResume() { shortcuts.render(); pane.refresh(); slot.refresh() }

    // ── Media ──

    /** [right]: the media is then in the top left corner, where MG's fog light button may be. */
    private fun buildMedia(right: Boolean): LinearLayout {
        val p = kit.panel()
        // Active source at the top left ("Radio ▾"): a touch opens the list of sources
        mediaSource = kit.title(a.getString(R.string.title_media)).apply { SourceMenu.attach(a, this); textSize = 28f; maxLines = 1; setPadding(0, 0, kit.dp(24), 0) }
        val head = kit.row()
        head.addView(mediaSource, kit.lp(0, -2, 1f, l = if (right && Dock.fogShown(a)) Kit.fogSafeDp(a) - 20 else 0))
        p.addView(head, kit.lp(-1, kit.dp(56)))

        val info = kit.row().apply { isClickable = true; isFocusable = true }
        val frame = RoundedFrame(a)
        mediaArt = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.setBackgroundResource(R.drawable.bg_art)
        frame.addView(mediaArt, FrameLayout.LayoutParams(-1, -1))
        info.addView(frame, kit.lp(kit.dp(220), kit.dp(220)))
        val texts = kit.column()
        mediaTitle = kit.text("", 44f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        mediaArtist = kit.text("", 32f, R.color.text_sub).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        texts.addView(mediaTitle)
        texts.addView(mediaArtist, kit.lp(-1, -2, t = 6))
        info.addView(texts, kit.lp(0, -2, 1f, l = 16))
        info.setOnClickListener {
            if (MediaHub.openCarPlayNowPlaying() || MediaHub.openServiceMediaApp()) return@setOnClickListener
            // The simple home has no web card nor its window: nothing for the web app (#36), never the radio instead
            val integratedRadio = app.mg4dash.radio.bridge.BridgeInstall.isIntegratedActive(a)
            when (val t = MediaHub.tapTarget()) {
                is MediaHub.Tap.Open -> {
                    if (integratedRadio &&
                        (t.cn.packageName == app.mg4dash.radio.bridge.BridgeInstall.A9_PKG ||
                            t.cn.packageName == app.mg4dash.radio.bridge.BridgeInstall.P_SCREEN) &&
                        (a as? app.mg4dash.MainActivity)?.showPage(Dock.Page.RADIO) == true) {
                        return@setOnClickListener
                    }
                    Apps.open(a, t.cn, "Media")
                }
                MediaHub.Tap.Radio -> {
                    if (integratedRadio && (a as? app.mg4dash.MainActivity)?.showPage(Dock.Page.RADIO) == true) {
                        return@setOnClickListener
                    }
                    Apps.openStockRadio(a)
                }
                MediaHub.Tap.Web, MediaHub.Tap.Nothing -> app.mg4dash.system.Log.i("Media", "media card touched: nothing to open for this source")
            }
        }
        p.addView(info, kit.lp(-1, 0, 1f, t = 8))

        mediaProgress = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(kit.color(R.color.accent_action)); visibility = View.GONE
        }
        val controls = kit.row().apply { gravity = android.view.Gravity.CENTER }
        val prev = kit.roundButton(R.drawable.ic_prev, 118) { MediaHub.previous() }.apply { contentDescription = a.getString(R.string.cd_prev) }
        mediaPlay = ImageButton(a).apply {
            setBackgroundResource(R.drawable.bg_play); setImageResource(R.drawable.ic_play)
            scaleType = ImageView.ScaleType.FIT_CENTER; setColorFilter(kit.color(R.color.on_action))
            setOnClickListener { MediaHub.playPause() }
            setOnLongClickListener { a.startActivity(Intent(a, app.mg4dash.pages.SoundActivity::class.java)); true }
        }
        val next = kit.roundButton(R.drawable.ic_next, 118) { MediaHub.next() }.apply { contentDescription = a.getString(R.string.cd_next) }
        controls.addView(prev); controls.addView(mediaPlay); controls.addView(next)
        p.addView(mediaProgress); p.addView(controls, kit.lp(-1, -2))
        // Immersive player as on full home
        mediaStyle = MediaStyle.immersive(a, p, head, info, mediaTitle, mediaArtist, prev, mediaPlay, next, mediaProgress)
        mediaLyrics = mediaStyle?.let { app.mg4dash.cards.MediaLyrics(a, it) }
        // Its options on a long press, as on the other homes
        listOf(p, info).forEach { v -> v.setOnLongClickListener { (a as? app.mg4dash.MainActivity)?.mediaOptions(); true } }
        return p
    }

    internal fun renderMedia(m: MediaHub.NowPlaying) {
        if (!m.available) {
            mediaSource.put(a.getString(R.string.title_media) + "  ▾")
            mediaTitle.put(a.getString(R.string.no_media))
            mediaArtist.put("")
        } else {
            mediaSource.put(m.source.ifEmpty { a.getString(R.string.title_media) } + "  ▾")
            mediaTitle.put(m.title.ifEmpty { m.source })
            val isDabRadio = m.packageName == "com.saicmotor.radio" && !m.analog
            val sub = if (isDabRadio && m.radioText.isNotBlank()) {
                m.radioText
            } else {
                listOf(m.artist, m.album, m.radioText).filter { it.isNotBlank() }.joinToString(" · ")
            }
            mediaArtist.put(sub)
        }
        val art = m.art.takeUnless { prefs.mediaHideArt }   // the media card's option (#36)
        val isRadio = m.packageName == "com.saicmotor.radio"
        if (!shownArtInit || art !== shownArt || isRadio != shownArtRadio || m.artLogo != shownArtLogo) {
            shownArtInit = true; shownArt = art; shownArtRadio = isRadio; shownArtLogo = m.artLogo
            mediaArt.setImageBitmap(art)
            mediaStyle?.update(art, isRadio, m.artLogo)
        }
        mediaPlay.putImage(if (m.playing) R.drawable.ic_pause else R.drawable.ic_play)
        if (mediaPlay.isEnabled != m.available) mediaPlay.isEnabled = m.available
        val progVis = if (m.durationMs > 0) View.VISIBLE else View.GONE
        if (mediaProgress.visibility != progVis) mediaProgress.visibility = progVis
        if (m.durationMs > 0) {
            val prog = (m.positionMs * 1000 / m.durationMs).toInt()
            if (mediaProgress.progress != prog) mediaProgress.progress = prog
        }
    }

    internal companion object {
        const val GAP = 13
        /** The row along the bottom, one height in the three columns: the pane's tabs, the time and connections, the shortcuts. */
        const val BAR = 96
    }
}
