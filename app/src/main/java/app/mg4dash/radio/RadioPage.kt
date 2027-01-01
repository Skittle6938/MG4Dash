package app.mg4dash.radio

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.widget.TextViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.radio.core.FmLogoStore
import app.mg4dash.radio.core.Names
import app.mg4dash.radio.core.Signal
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.system.Clock
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Dock
import app.mg4dash.ui.Fonts
import app.mg4dash.ui.Kit
import app.mg4dash.ui.PageContent
import app.mg4dash.ui.PageHost
import app.mg4dash.ui.Soft
import app.mg4dash.ui.Themes
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Date
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Integrated MG4Radio page hosted inline inside MainActivity's PageDeck (`Dock.Page.RADIO`).
 * Connects directly to [RadioEngine.state] in memory (zero IPC/bridge latency).
 * Matches MG4Radio's exact proportions and typography on 1920×720 @ 160 dpi while following
 * MG4Dash theme, accent, Classic/Soft style, RHD pane order, fog-safe margin,
 * and Simple / Full page layout choices.
 */
internal class RadioPage(private val host: PageHost) : PageContent {
    private val activity get() = host.activity
    private val d get() = activity.resources.displayMetrics.density
    private val kit get() = host.kit
    private val prefs get() = Prefs(activity)

    private lateinit var playerView: RadioPlayerView
    private lateinit var gridScroll: ScrollView
    private lateinit var gridHost: FrameLayout
    private lateinit var emptyText: TextView
    private lateinit var announcementBanner: LinearLayout
    private lateinit var announcementText: TextView
    private lateinit var announcementClose: TextView

    // Band buttons
    private lateinit var btnDab: TextView
    private lateinit var btnFm: TextView
    private lateinit var btnAm: TextView

    // Centre block: clock / DAB reception / scan-done / FM-AM dial + full-height Scan button
    private lateinit var centreRow: LinearLayout
    private lateinit var centreCard: FrameLayout
    private lateinit var clockBlock: FrameLayout
    private lateinit var clockReceptionRow: LinearLayout
    private lateinit var clockText: TextView
    private lateinit var scanDoneText: TextView
    private lateinit var receptionRow: LinearLayout
    private lateinit var signalIcon: ImageView
    private val signalBars = RadioLogoHelper.SignalBarsDrawable()
    private lateinit var infoText: TextView
    private lateinit var scanButton: LinearLayout
    private lateinit var scanLabel: TextView
    private lateinit var scanIcon: ImageView
    private lateinit var tunerRow: LinearLayout
    private lateinit var btnMinus: ImageView
    private lateinit var btnPlus: ImageView
    private var dialPane: FrameLayout? = null
    private lateinit var tuner: RadioTunerView

    // Modes & settings
    private lateinit var btnFavs: LinearLayout
    private lateinit var btnAll: LinearLayout
    private lateinit var btnSettings: LinearLayout

    private var tileViews = mutableListOf<Pair<RadioStationItem, RadioTileView>>()
    private var latestState = RadioSnapshot()
    private var lastGridKey = ""
    private var lastArtRev: Long = -1L
    private var lastLogoResetSeq: Long = -1L
    private var isSimpleLayout = true
    private var draggedKey: Long = -1L

    // Continuous hold-repeat for tuner - / + buttons
    private val repeatHandler = Handler(Looper.getMainLooper())
    private var repeatDir = 0
    private val repeatTask = object : Runnable {
        override fun run() {
            if (repeatDir == 0) return
            tuner.step(repeatDir)
            repeatHandler.postDelayed(this, 90L)
        }
    }

    private fun stopRepeat() {
        repeatDir = 0
        repeatHandler.removeCallbacks(repeatTask)
        if (::tuner.isInitialized) tuner.release()
    }

    override fun buildBody() {
        RadioEngine.start(activity)
        val body = host.body
        body.removeAllViews()
        body.orientation = LinearLayout.VERTICAL
        val isSimple = prefs.simpleLayout(prefs.radioLayout)
        isSimpleLayout = isSimple
        val vertical = Dock.vertical(activity)
        val rhd = vertical && Dock.rightSide(activity)
        val fogSafeTop = Dock.fogShown(activity) && !Dock.fogOnBar(vertical, Dock.rightSide(activity))
        if (fogSafeTop) body.setPadding(body.paddingLeft, dp(Kit.fogSafeDp(activity) / 2), body.paddingRight, body.paddingBottom)

        val mainRow = kit.row().apply { isBaselineAligned = false }
        playerView = RadioPlayerView(
            activity,
            onPrev = { stopRepeat(); tuner.cancel(); RadioEngine.retryBridgeIfNeeded(activity); RadioEngine.previousStation() },
            onPrevLong = { stopRepeat(); tuner.cancel(); RadioEngine.retryBridgeIfNeeded(activity); RadioEngine.seek(false) },
            onTogglePlay = { RadioEngine.retryBridgeIfNeeded(activity); RadioEngine.togglePlayPause() },
            onNext = { stopRepeat(); tuner.cancel(); RadioEngine.retryBridgeIfNeeded(activity); RadioEngine.nextStation() },
            onNextLong = { stopRepeat(); tuner.cancel(); RadioEngine.retryBridgeIfNeeded(activity); RadioEngine.seek(true) },
            onToggleFav = { RadioEngine.toggleFavorite() },
            onRename = {
                val s = RadioEngine.state.value
                if (s.band == RadioBands.FM && s.frequencyKhz > 0) {
                    RadioSettingsDialog.editFmName(activity, s.frequencyKhz, s.stationName)
                } else if (s.band == RadioBands.AM && s.frequencyKhz > 0) {
                    RadioSettingsDialog.editAmName(activity, s.frequencyKhz, s.stationName)
                }
            },
        )

        val rightBox = buildStationsPane()

        if (isSimple) {
            val bottomRow = buildBottomRow(rhd)
            if (rhd) {
                mainRow.addView(rightBox, kit.lp(0, -1, 2f, r = 13))
                mainRow.addView(playerView, kit.lp(0, -1, 1f))
            } else {
                mainRow.addView(playerView, kit.lp(0, -1, 1f, r = 13))
                mainRow.addView(rightBox, kit.lp(0, -1, 2f))
            }
            body.addView(mainRow, kit.lp(-1, 0, 1f, b = 13))
            body.addView(bottomRow, kit.lp(-1, dp(96)))
        } else {
            // Full layout: Bands above player, Modes+Clock/Signal/Scan above stations,
            // dedicated full-width FM/AM dial bar below stations (never clipped in topBar).
            val topBar = kit.row().apply { isBaselineAligned = false }
            val leftTop = buildBandsBlock(compact = true)
            val rightTop = kit.row().apply { gravity = Gravity.CENTER_VERTICAL; isBaselineAligned = false }
            rightTop.addView(buildCentreCard(embedTuner = false, compact = true), kit.lp(0, -1, 1f, r = 13))
            rightTop.addView(buildModesBlock(compact = true), kit.lp(0, -1, 1f))
            if (rhd) {
                topBar.addView(rightTop, kit.lp(0, -1, 2f, r = 13))
                topBar.addView(leftTop, kit.lp(0, -1, 1f))
            } else {
                topBar.addView(leftTop, kit.lp(0, -1, 1f, r = 13))
                topBar.addView(rightTop, kit.lp(0, -1, 2f))
            }
            body.addView(topBar, kit.lp(-1, dp(88), b = 13))

            val tunerBar = buildTunerRow()
            val dpane = FrameLayout(activity).apply {
                background = blockBg()
                setPadding(dp(12), dp(6), dp(12), dp(6))
                visibility = View.GONE
                addView(tunerBar, FrameLayout.LayoutParams(-1, -1))
            }
            dialPane = dpane

            val rightCol = kit.column()
            rightCol.addView(rightBox, kit.lp(-1, 0, 1f))
            rightCol.addView(dpane, kit.lp(-1, dp(96), t = 13))
            if (rhd) {
                mainRow.addView(rightCol, kit.lp(0, -1, 2f, r = 13))
                mainRow.addView(playerView, kit.lp(0, -1, 1f))
            } else {
                mainRow.addView(playerView, kit.lp(0, -1, 1f, r = 13))
                mainRow.addView(rightCol, kit.lp(0, -1, 2f))
            }
            body.addView(mainRow, kit.lp(-1, 0, 1f))
        }

        // Observe RadioEngine state + minute clock
        host.pageLifecycle.lifecycleScope.launch {
            host.pageLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { RadioEngine.state.collect { renderState(it) } }
                launch {
                    while (isActive) {
                        clockText.text = Clock.hm(activity, Date())
                        delay(15_000L)
                    }
                }
            }
        }
    }

    override fun onResume() {
        RadioEngine.setViewing(true)
        clockText.text = Clock.hm(activity, Date())
        renderState(RadioEngine.state.value)
    }

    override fun onPause() {
        stopRepeat()
        tuner.cancel()
        RadioEngine.setViewing(false)
    }

    override fun onStop() {
        stopRepeat()
        tuner.cancel()
    }

    override fun onDestroy() {
        stopRepeat()
        tuner.cancel()
        RadioEngine.setViewing(false)
    }

    override fun render(s: app.mg4dash.car.VehicleState) {
        // Vehicle state not directly needed for radio page
    }

    private fun buildStationsPane(): FrameLayout {
        val box = FrameLayout(activity)
        gridHost = FrameLayout(activity)
        gridScroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(gridHost, FrameLayout.LayoutParams(-1, -2))
        }
        emptyText = TextView(activity).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = Fonts.medium
            setTextColor(Themes.color(activity, R.color.text_sub))
            visibility = View.GONE
        }
        box.addView(gridScroll, FrameLayout.LayoutParams(-1, -1))
        box.addView(emptyText, FrameLayout.LayoutParams(-1, -1))

        // Discrete dismissible banner shown only during an active DAB+ announcement or FM TA interruption
        announcementText = TextView(activity).apply {
            typeface = Fonts.medium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            maxLines = 1
            maxWidth = dp(700)
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        announcementClose = TextView(activity).apply {
            text = "✕"
            gravity = Gravity.CENTER
            typeface = Fonts.mediumBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            setPadding(dp(14), dp(4), dp(6), dp(4))
        }
        announcementBanner = kit.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(10), dp(14), dp(10))
            isClickable = true
            visibility = View.GONE
            addView(announcementText, kit.lp(-2, -2))
            addView(announcementClose, kit.lp(-2, -2))
            setOnClickListener { RadioEngine.cancelAnnouncement() }
        }
        box.addView(
            announcementBanner,
            FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(8)
            },
        )
        box.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if ((r - l != oldR - oldL || b - t != oldB - oldT) && r - l > 0 && b - t > 0) {
                layoutTiles(latestState)
            }
        }
        return box
    }

    private fun buildBottomRow(rhd: Boolean): LinearLayout {
        val row = kit.row().apply { isBaselineAligned = false }
        val bands = buildBandsBlock(compact = false)
        val centre = buildCentreCard(embedTuner = true, compact = false)
        val modes = buildModesBlock(compact = false)
        if (rhd) {
            row.addView(modes, kit.lp(0, -1, 1f, r = 13))
            row.addView(centre, kit.lp(0, -1, 1f, r = 13))
            row.addView(bands, kit.lp(0, -1, 1f))
        } else {
            row.addView(bands, kit.lp(0, -1, 1f, r = 13))
            row.addView(centre, kit.lp(0, -1, 1f, r = 13))
            row.addView(modes, kit.lp(0, -1, 1f))
        }
        return row
    }

    private fun buildBandsBlock(compact: Boolean): LinearLayout {
        val box = kit.row().apply { isBaselineAligned = false }
        val textSp = if (compact) 30f else 34f
        btnDab = bandButton("DAB+", RadioBands.DAB, textSp)
        btnFm = bandButton("FM", RadioBands.FM, textSp)
        btnAm = bandButton("AM", RadioBands.AM, textSp)
        box.addView(btnDab, kit.lp(0, -1, 1f, r = 13))
        box.addView(btnFm, kit.lp(0, -1, 1f, r = 13))
        box.addView(btnAm, kit.lp(0, -1, 1f))
        return box
    }

    private fun buildModesBlock(compact: Boolean): LinearLayout {
        val box = kit.row().apply { isBaselineAligned = false }
        val iconDp = if (compact) 34 else 38
        val maxSp = if (compact) 24 else 28
        val minSp = if (compact) 18 else 20
        btnFavs = modeTile(R.drawable.ic_radio_star_filled, activity.getString(R.string.rd_favorites), iconDp, maxSp, minSp) {
            if (latestState.scanning) RadioEngine.stopScan(restore = true)
            RadioEngine.setFavOnly(true)
        }
        btnAll = modeTile(R.drawable.ic_radio_all, activity.getString(R.string.rd_all), iconDp, maxSp, minSp) {
            RadioEngine.setFavOnly(false)
        }
        btnSettings = modeTile(R.drawable.rd_ic_settings, activity.getString(R.string.st_settings), iconDp, maxSp, minSp) {
            RadioSettingsDialog.show(activity) { host.requestRebuild() }
        }
        box.addView(btnFavs, kit.lp(0, -1, 1f, r = 13))
        box.addView(btnAll, kit.lp(0, -1, 1f, r = 13))
        box.addView(btnSettings, kit.lp(0, -1, 1f))
        return box
    }

    private fun buildCentreCard(embedTuner: Boolean, compact: Boolean): LinearLayout {
        centreRow = kit.row().apply { isBaselineAligned = false }
        centreCard = FrameLayout(activity).apply {
            background = blockBg()
        }

        clockBlock = FrameLayout(activity)
        clockReceptionRow = kit.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
        }
        clockText = TextView(activity).apply {
            text = Clock.hm(activity, Date())
            typeface = Fonts.light
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 58f else 72f)
            fontFeatureSettings = "tnum"
            letterSpacing = -1f / 72f
            setTextColor(Themes.color(activity, R.color.text_value))
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
            visibility = if (Dock.vertical(activity)) View.VISIBLE else View.GONE
        }
        clockReceptionRow.addView(
            clockText,
            LinearLayout.LayoutParams(-2, -1).apply {
                leftMargin = dp(24)
                rightMargin = dp(16)
            },
        )

        receptionRow = kit.row().apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            visibility = View.GONE
        }
        signalIcon = ImageView(activity).apply {
            setImageDrawable(signalBars)
        }
        infoText = TextView(activity).apply {
            typeface = Fonts.medium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 24f else 28f)
            setTextColor(Themes.color(activity, R.color.text_sub))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        receptionRow.addView(signalIcon, kit.lp(dp(42), dp(36), r = 14))
        receptionRow.addView(infoText, LinearLayout.LayoutParams(-2, -2))
        clockReceptionRow.addView(
            receptionRow,
            LinearLayout.LayoutParams(0, -1, 1f).apply {
                rightMargin = dp(24)
            },
        )
        clockBlock.addView(clockReceptionRow, FrameLayout.LayoutParams(-1, -1))

        scanDoneText = TextView(activity).apply {
            typeface = Fonts.medium
            setTextColor(Themes.color(activity, R.color.text_value))
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            val maxSp = if (compact) 24 else 28
            val minSp = if (compact) 16 else 18
            setTextSize(TypedValue.COMPLEX_UNIT_SP, maxSp.toFloat())
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this,
                minSp,
                maxSp,
                1,
                TypedValue.COMPLEX_UNIT_SP,
            )
            setPadding(dp(22), 0, dp(22), 0)
            visibility = View.GONE
        }
        clockBlock.addView(scanDoneText, FrameLayout.LayoutParams(-1, -1))

        centreCard.addView(clockBlock, FrameLayout.LayoutParams(-1, -1))
        if (embedTuner) {
            tunerRow = buildTunerRow().apply {
                setPadding(dp(12), 0, dp(12), 0)
                visibility = View.GONE
            }
            centreCard.addView(tunerRow, FrameLayout.LayoutParams(-1, -1))
        }

        val iconDp = if (compact) 34 else 38
        scanIcon = ImageView(activity).apply {
            setImageResource(R.drawable.ic_radio_search)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        scanLabel = TextView(activity).apply {
            text = activity.getString(R.string.rd_scan)
            typeface = Fonts.medium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 24f else 28f)
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        scanButton = kit.row().apply {
            gravity = Gravity.CENTER
            background = blockBg()
            setPadding(dp(24), 0, dp(24), 0)
            isClickable = true
            addView(scanIcon, kit.lp(dp(iconDp), dp(iconDp), r = 12))
            addView(scanLabel)
            setOnClickListener {
                RadioEngine.retryBridgeIfNeeded(activity)
                if (latestState.scanning) RadioEngine.stopScan(restore = true)
                else RadioEngine.startScan()
            }
        }

        centreRow.addView(centreCard, kit.lp(0, -1, 1f))
        centreRow.addView(scanButton, kit.lp(-2, -1))
        return centreRow
    }

    private fun buildTunerRow(): LinearLayout {
        val row = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
        btnMinus = stepButton(R.drawable.rd_ic_minus, -1)
        btnPlus = stepButton(R.drawable.rd_ic_plus, +1)
        tuner = RadioTunerView(activity).apply {
            onTune = { khz ->
                RadioEngine.retryBridgeIfNeeded(activity)
                RadioEngine.tuneAnalog(latestState.band, khz)
            }
        }
        row.addView(btnMinus, kit.lp(dp(104), dp(74), r = 8))
        row.addView(tuner, kit.lp(0, -1, 1f))
        row.addView(btnPlus, kit.lp(dp(104), dp(74), l = 8))
        tunerRow = row
        return row
    }

    private fun stepButton(iconRes: Int, dir: Int): ImageView = ImageView(activity).apply {
        setImageResource(iconRes)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        imageTintList = ColorStateList.valueOf(Themes.color(activity, R.color.text_value))
        setPadding(dp(20), dp(18), dp(20), dp(18))
        background = GradientDrawable().apply {
            setColor(Soft.idleOnPage(activity))
            cornerRadius = (if (Soft.on(activity)) 28f else 12f) * d
            if (!Soft.on(activity)) setStroke(dp(1).coerceAtLeast(1), Themes.color(activity, R.color.panel_border))
        }
        setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    tuner.step(dir)
                    tuner.hold()
                    repeatDir = dir
                    repeatHandler.removeCallbacks(repeatTask)
                    repeatHandler.postDelayed(repeatTask, 450L)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    stopRepeat()
                    true
                }
                else -> false
            }
        }
    }

    private fun bandButton(label: String, band: Int, textSp: Float): TextView = TextView(activity).apply {
        text = label
        gravity = Gravity.CENTER
        typeface = Fonts.medium
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
        maxLines = 1
        isClickable = true
        setOnClickListener {
            stopRepeat()
            tuner.cancel()
            RadioEngine.retryBridgeIfNeeded(activity)
            RadioEngine.setBand(band)
        }
    }

    private fun modeTile(iconRes: Int, label: String, iconDp: Int, maxSp: Int, minSp: Int, onClick: () -> Unit): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(6))
            isClickable = true
            addView(ImageView(activity).apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
                tag = "ic"
            }, LinearLayout.LayoutParams(dp(iconDp), dp(iconDp)))
            addView(TextView(activity).apply {
                text = label
                typeface = Fonts.medium
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, maxSp.toFloat())
                TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                    this,
                    minSp,
                    maxSp,
                    1,
                    TypedValue.COMPLEX_UNIT_SP,
                )
                tag = "tx"
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            setOnClickListener { onClick() }
        }

    private fun blockRadiusDp(): Float = if (Soft.on(activity)) 36f else 16f

    private fun blockBg(radiusDp: Float = blockRadiusDp()): GradientDrawable = GradientDrawable().apply {
        setColor(Themes.color(activity, R.color.panel))
        cornerRadius = radiusDp * d
        if (!Soft.on(activity)) setStroke(dp(1).coerceAtLeast(1), Themes.color(activity, R.color.panel_border))
    }

    private fun activeChipBg(lit: Int, soft: Boolean, radiusDp: Float = blockRadiusDp()): GradientDrawable = GradientDrawable().apply {
        setColor(if (soft) lit else ColorUtils.blendARGB(Themes.color(activity, R.color.panel), lit, 0.22f))
        cornerRadius = radiusDp * d
        if (!soft) setStroke((1.5f * d).roundToInt().coerceAtLeast(1), lit)
    }

    private fun renderState(s: RadioSnapshot) {
        latestState = s
        val soft = Soft.on(activity)
        val lit = Soft.lit(activity, Themes.color(activity, R.color.accent_action))
        val onLit = if (soft) Soft.onLit(activity, Themes.color(activity, R.color.on_action)) else Themes.color(activity, R.color.text_value)
        val textCol = Themes.color(activity, R.color.text_value)
        val subCol = Themes.color(activity, R.color.text_sub)

        // Update player view (avoid duplicate freq on unnamed FM/AM; show bridge status or "No signal")
        val freqStr = if (s.isAnalog && s.frequencyKhz > 0) Names.frequency(s.frequencyKhz, s.band == RadioBands.AM) else ""
        val unitStr = if (s.isAnalog && s.frequencyKhz > 0) Names.unit(s.band == RadioBands.AM) else ""
        val extra = if (s.band == RadioBands.DAB) listOf(s.ensembleName, s.channelLabel).filter { it.isNotBlank() }.joinToString(" · ") else ""
        val kind = when {
            s.art == null -> RadioPlayerView.KIND_NONE
            s.artIsLogo -> RadioPlayerView.KIND_LOGO
            else -> RadioPlayerView.KIND_COVER
        }
        val lost = s.band == RadioBands.DAB && s.signalState == Signal.LOST
        val shownName = if (s.band == RadioBands.DAB) s.stationName.ifBlank { s.displayName } else s.stationName
        val shownSaid = when {
            !s.bridgeReady && s.bridgeInstalling -> activity.getString(R.string.rd_bridge_installing)
            !s.bridgeReady -> activity.getString(R.string.rd_bridge_inactive)
            lost -> activity.getString(R.string.rd_no_signal)
            else -> s.radioText
        }
        val playerBars = if (s.band == RadioBands.DAB && !s.favOnly && s.signalState >= 0) s.signalBars else -1
        val barsColor = if (s.signalState == Signal.WEAK) Signal.WEAK_COLOR else 0
        playerView.show(
            kind = kind,
            art = s.art,
            name = shownName,
            freq = freqStr,
            unit = unitStr,
            said = shownSaid,
            extra = if (s.favOnly) "" else extra,
            lost = lost,
            playing = s.playing,
            favorite = s.favorite,
            bars = playerBars,
            barsColor = barsColor,
        )

        if (s.announcementActive) {
            announcementBanner.visibility = View.VISIBLE
            announcementBanner.background = activeChipBg(lit, soft, radiusDp = if (soft) 24f else 12f)
            val label = s.announcementLabel.ifBlank { activity.getString(R.string.rd_ann_traffic) }
            announcementText.text = label
            announcementText.setTextColor(onLit)
            announcementClose.setTextColor(onLit)
        } else {
            announcementBanner.visibility = View.GONE
        }

        // Update bands visibility, trailing margins, & selection
        val hasDab = RadioBands.DAB in s.availableBands
        val hasFm = RadioBands.FM in s.availableBands
        val hasAm = RadioBands.AM in s.availableBands
        btnDab.visibility = if (hasDab) View.VISIBLE else View.GONE
        btnFm.visibility = if (hasFm) View.VISIBLE else View.GONE
        btnAm.visibility = if (hasAm) View.VISIBLE else View.GONE
        (btnDab.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val want = if (hasFm || hasAm) dp(13) else 0
            if (lp.rightMargin != want) { lp.rightMargin = want; btnDab.layoutParams = lp }
        }
        (btnFm.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val want = if (hasAm) dp(13) else 0
            if (lp.rightMargin != want) { lp.rightMargin = want; btnFm.layoutParams = lp }
        }
        listOf(btnDab to RadioBands.DAB, btnFm to RadioBands.FM, btnAm to RadioBands.AM).forEach { (b, id) ->
            val on = s.band == id
            b.setTextColor(if (on) onLit else textCol)
            b.background = if (on) activeChipBg(lit, soft) else blockBg()
        }

        // Update Favourites / All / Settings buttons (Soft 36 dp vs Classic 16 dp + border)
        listOf(btnFavs to s.favOnly, btnAll to !s.favOnly, btnSettings to false).forEach { (v, on) ->
            v.background = if (on) activeChipBg(lit, soft) else blockBg()
            (v.findViewWithTag<ImageView>("ic"))?.imageTintList = ColorStateList.valueOf(if (on) onLit else textCol)
            (v.findViewWithTag<TextView>("tx"))?.setTextColor(if (on) onLit else textCol)
        }

        // Centre block: FM/AM dial (including live non-interactive ruler during FM/AM scan),
        // 10 s end-of-scan count banner, clock/DAB reception, and full-height Soft/Classic Scan button.
        val showScanBtn = s.scanning || !s.favOnly
        val showScanDone = !s.scanning && s.scanDoneCount >= 0
        val showAnalogDial = s.isAnalog && (s.favOnly || s.scanning) && (!isSimpleLayout || !showScanDone)
        val showClock = Dock.vertical(activity)
        val showReception = !showScanBtn && !showScanDone && s.band == RadioBands.DAB &&
            (s.signalState >= 0 || s.ensembleName.isNotBlank())

        if (isSimpleLayout) {
            val showClockBlock = !showAnalogDial && (showScanDone || showClock || showReception)
            val showCentreCard = showAnalogDial || showClockBlock
            centreCard.visibility = if (showCentreCard) View.VISIBLE else View.GONE
            tunerRow.visibility = if (showAnalogDial) View.VISIBLE else View.GONE
            clockBlock.visibility = if (showClockBlock) View.VISIBLE else View.GONE
        } else {
            dialPane?.visibility = if (showAnalogDial) View.VISIBLE else View.GONE
            val showClockBlock = showScanDone || showClock || showReception
            centreCard.visibility = if (showClockBlock) View.VISIBLE else View.GONE
            clockBlock.visibility = View.VISIBLE
        }

        val showStepBtns = !s.scanning
        btnMinus.visibility = if (showStepBtns) View.VISIBLE else View.GONE
        btnPlus.visibility = if (showStepBtns) View.VISIBLE else View.GONE
        if (isSimpleLayout) {
            val padH = dp(if (s.scanning) 8 else 12)
            tunerRow.setPadding(padH, 0, padH, 0)
        }
        if (showAnalogDial) {
            if (s.scanning) stopRepeat()
            tuner.interactive = !s.scanning
            tuner.setAm(s.band == RadioBands.AM)
            val favFreqs = (if (s.band == RadioBands.AM) s.amFavorites else s.fmFavorites).map { it.channelNumber }
            tuner.setFavorites(favFreqs)
            if (s.frequencyKhz > 0) tuner.setValue(s.frequencyKhz)
        } else {
            tuner.interactive = true
        }

        if (showScanDone) {
            scanDoneText.visibility = View.VISIBLE
            scanDoneText.text = activity.getString(R.string.rd_scan_done, s.scanDoneCount)
            clockReceptionRow.visibility = View.GONE
        } else {
            scanDoneText.visibility = View.GONE
            clockReceptionRow.visibility = View.VISIBLE
            clockText.visibility = if (showClock) View.VISIBLE else View.GONE
            receptionRow.visibility = if (showReception) View.VISIBLE else View.GONE
            if (showReception) {
                if (s.signalState >= 0) {
                    signalIcon.visibility = View.VISIBLE
                    signalBars.set(
                        s.signalBars,
                        if (s.signalState == Signal.WEAK) Signal.WEAK_COLOR else lit,
                        ColorUtils.setAlphaComponent(subCol, 80),
                    )
                } else {
                    signalIcon.visibility = View.GONE
                }
                infoText.text = s.ensembleName.ifBlank { s.channelLabel }
            }
        }

        scanButton.visibility = if (showScanBtn) View.VISIBLE else View.GONE
        val centreVisible = centreCard.visibility == View.VISIBLE
        (centreCard.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val wantMargin = if (showScanBtn) dp(13) else 0
            if (lp.rightMargin != wantMargin) {
                lp.rightMargin = wantMargin
                centreCard.layoutParams = lp
            }
        }
        (scanButton.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val wantW = if (centreVisible) LinearLayout.LayoutParams.WRAP_CONTENT else 0
            val wantWeight = if (centreVisible) 0f else 1f
            if (lp.width != wantW || lp.weight != wantWeight) {
                lp.width = wantW
                lp.weight = wantWeight
                scanButton.layoutParams = lp
            }
        }
        val scanPadH = dp(if (s.scanning && s.isAnalog && isSimpleLayout) 18 else 24)
        scanButton.setPadding(scanPadH, 0, scanPadH, 0)
        val scanInk = if (s.scanning) onLit else textCol
        scanButton.background = if (s.scanning) activeChipBg(lit, soft) else blockBg()
        scanIcon.imageTintList = ColorStateList.valueOf(scanInk)
        scanLabel.setTextColor(scanInk)
        if (s.scanning) {
            scanIcon.setImageResource(R.drawable.ic_radio_stop)
            scanLabel.text = if (s.isAnalog && s.scanProgress > 0) "${s.scanFound} (${s.scanProgress}%)"
            else activity.getString(R.string.rd_scan)
        } else {
            scanIcon.setImageResource(R.drawable.ic_radio_search)
            scanLabel.text = activity.getString(R.string.rd_scan)
        }

        // Structural grid key: only rebuild views when the list itself changes.
        // Selection and logo/slideshow updates mutate existing RadioTileView instances in place
        // so clicks/slideshows never flicker or cancel an ongoing favorite drag-and-drop.
        val items = buildItems(s)
        val gridKey = "${s.band}|${s.favOnly}|" +
            items.joinToString(",") { "${it.stableKey}:${if (it.favorite) 1 else 0}:${it.name}" }
        val logoResetSeq = app.mg4dash.radio.core.FmLogoStore.get(activity).resetSeq
        if (gridKey != lastGridKey) {
            lastGridKey = gridKey
            lastLogoResetSeq = logoResetSeq
            layoutTiles(s, items)
        } else {
            val logoReset = logoResetSeq != lastLogoResetSeq
            if (logoReset) lastLogoResetSeq = logoResetSeq
            val artChanged = s.artRev != lastArtRev || logoReset
            if (artChanged) lastArtRev = s.artRev
            for ((item, tv) in tileViews) {
                val isCurrent = isTileCurrent(item, s)
                tv.setPlaying(isCurrent)
                if (artChanged) {
                    if (!logoReset && item.band == RadioBands.DAB && tv.hasStaticLogo()) continue
                    val art = RadioEngine.tileLogo(item.band, item.khz, item.sid, item.name)
                    if (art != null || logoReset || item.band != RadioBands.DAB) {
                        tv.setTileImage(art?.first, art?.second ?: true)
                    }
                }
            }
        }
    }

    private fun isTileCurrent(item: RadioStationItem, s: RadioSnapshot): Boolean =
        if (s.band == RadioBands.DAB) {
            item.sid == s.dabServiceId && (item.eid == 0 || s.dabEnsembleId == 0 || item.eid == s.dabEnsembleId)
        } else {
            item.khz == s.frequencyKhz
        }

    private fun buildItems(s: RadioSnapshot): List<RadioStationItem> = when (s.band) {
        RadioBands.DAB -> {
            val favPairs = s.dabFavorites.map { it.serviceId to it.ensembleId }.toSet()
            val favAnySid = s.dabFavorites.map { it.serviceId }.toSet()
            val src = if (s.favOnly) {
                s.dabFavorites
            } else {
                // Merge out-of-reception DAB+ favorites into "All" without duplicating stations already live locally.
                val liveSids = s.dabStations.map { it.serviceId }.toSet()
                val extraFavs = s.dabFavorites.filter { it.serviceId !in liveSids }
                if (extraFavs.isEmpty()) s.dabStations else s.dabStations + extraFavs
            }
            src.map {
                val isFav = (it.serviceId to it.ensembleId) in favPairs ||
                    (it.serviceId to 0) in favPairs ||
                    (it.ensembleId == 0 && it.serviceId in favAnySid)
                RadioStationItem(
                    band = RadioBands.DAB,
                    khz = it.frequencyKhz,
                    sid = it.serviceId,
                    eid = it.ensembleId,
                    index = it.frequencyIndex,
                    name = it.serviceName,
                    ensemble = it.ensembleName,
                    favorite = isFav,
                    orderKey = RadioEngine.dabOrderKey(it),
                )
            }
        }
        RadioBands.AM -> {
            val favKhz = s.amFavorites.map { it.channelNumber }.toSet()
            val src = if (s.favOnly) s.amFavorites else s.amStations
            src.map {
                RadioStationItem(
                    band = RadioBands.AM,
                    khz = it.channelNumber,
                    name = it.programService,
                    favorite = it.channelNumber in favKhz,
                    orderKey = it.channelNumber.toLong(),
                )
            }
        }
        else -> {
            val favKhz = s.fmFavorites.map { it.channelNumber }.toSet()
            val src = if (s.favOnly) s.fmFavorites else s.fmStations
            src.map {
                RadioStationItem(
                    band = RadioBands.FM,
                    khz = it.channelNumber,
                    name = it.programService,
                    favorite = it.channelNumber in favKhz,
                    orderKey = it.channelNumber.toLong(),
                )
            }
        }
    }

    private fun layoutTiles(s: RadioSnapshot, items: List<RadioStationItem> = buildItems(s)) {
        val width = gridHost.width.takeIf { it > 0 } ?: (gridScroll.width.takeIf { it > 0 } ?: return)
        val availH = gridScroll.height.takeIf { it > 0 } ?: dp(587)
        lastArtRev = s.artRev
        gridHost.removeAllViews()
        tileViews.clear()
        if (items.isEmpty()) {
            emptyText.visibility = View.VISIBLE
            emptyText.text = if (s.favOnly) activity.getString(R.string.rd_favorites) else activity.getString(R.string.rd_scan)
            return
        }
        emptyText.visibility = View.GONE
        val big = items.size <= 8
        val cols = if (big) 4 else 5
        val visibleRows = if (big) 2 else 3
        val gap = dp(12)
        val tileW = (width - gap * (cols - 1)) / cols
        // Keep exact MG4Radio height (~287/187 dp) on Simple layout while allowing 2 rows to fit cleanly
        // in Full layout + bottom dock + FM/AM dial bar without clipping row 2.
        val minTileH = dp(if (big) 156 else 112)
        val tileH = maxOf(minTileH, (availH - gap * (visibleRows - 1)) / visibleRows)
        val rows = ceil(items.size / cols.toFloat()).toInt()
        gridHost.layoutParams = FrameLayout.LayoutParams(-1, rows * tileH + (rows - 1) * gap)

        for ((idx, item) in items.withIndex()) {
            val col = idx % cols
            val row = idx / cols
            val isCurrent = isTileCurrent(item, s)
            val tv = RadioTileView(activity, big, item, isCurrent, !s.favOnly, item.favorite)
            val art = RadioEngine.tileLogo(item.band, item.khz, item.sid, item.name)
            tv.setTileImage(art?.first, art?.second ?: true)
            fun resolveDabItem(cur: RadioSnapshot) =
                cur.dabStations.firstOrNull { it.serviceId == item.sid && (item.eid == 0 || it.ensembleId == item.eid) }
                    ?: cur.dabFavorites.firstOrNull { it.serviceId == item.sid && (item.eid == 0 || it.ensembleId == item.eid) }
                    ?: cur.dabStations.firstOrNull { it.serviceId == item.sid }
                    ?: cur.dabFavorites.firstOrNull { it.serviceId == item.sid }
            tv.setOnClickListener {
                stopRepeat()
                tuner.cancel()
                RadioEngine.retryBridgeIfNeeded(activity)
                val cur = latestState
                if (item.band == RadioBands.DAB) {
                    val dab = resolveDabItem(cur)
                    if (dab != null) RadioEngine.tuneDab(dab)
                } else {
                    RadioEngine.tuneAnalog(item.band, item.khz)
                }
            }
            val onStarClick: () -> Unit = {
                val cur = latestState
                if (item.band == RadioBands.DAB) {
                    val dab = resolveDabItem(cur)
                    if (dab != null) RadioEngine.toggleDabFavorite(dab)
                } else {
                    RadioEngine.toggleAnalogFavorite(item.band, item.khz, item.name)
                }
            }
            if (s.favOnly) {
                // Drag & drop reordering for all bands (including AM favorites)
                tv.setOnLongClickListener {
                    draggedKey = item.orderKey
                    tv.alpha = 0.5f
                    tv.startDragAndDrop(null, View.DragShadowBuilder(tv), item.orderKey, 0)
                    true
                }
                tv.setOnDragListener { v, ev ->
                    when (ev.action) {
                        DragEvent.ACTION_DRAG_STARTED -> true
                        DragEvent.ACTION_DRAG_ENTERED -> { v.alpha = 0.7f; true }
                        DragEvent.ACTION_DRAG_EXITED -> { v.alpha = 1f; true }
                        DragEvent.ACTION_DROP -> {
                            v.alpha = 1f
                            if (draggedKey > 0) {
                                val keys = items.map { it.orderKey }.toMutableList()
                                val from = keys.indexOf(draggedKey)
                                val to = keys.indexOf(item.orderKey)
                                if (from >= 0 && to >= 0 && from != to) {
                                    val moved = keys.removeAt(from)
                                    keys.add(to, moved)
                                    RadioEngine.reorderFavorites(s.band, keys)
                                }
                            }
                            draggedKey = -1L
                            true
                        }
                        DragEvent.ACTION_DRAG_ENDED -> {
                            v.alpha = 1f
                            draggedKey = -1L
                            true
                        }
                        else -> false
                    }
                }
            } else if (item.band == RadioBands.AM) {
                tv.setOnLongClickListener {
                    RadioSettingsDialog.editAmName(activity, item.khz, item.name)
                    true
                }
            } else if (item.band == RadioBands.FM) {
                tv.setOnLongClickListener {
                    RadioSettingsDialog.editFmName(activity, item.khz, item.name)
                    true
                }
            }
            val cell: View = if (!s.favOnly) RadioTileView.wrapWithStarZone(activity, tv, big, onStarClick) else tv
            val lp = FrameLayout.LayoutParams(tileW, tileH).apply {
                leftMargin = col * (tileW + gap)
                topMargin = row * (tileH + gap)
            }
            gridHost.addView(cell, lp)
            tileViews.add(item to tv)
        }
    }

    private fun dp(v: Int): Int = (v * d).roundToInt()
}
