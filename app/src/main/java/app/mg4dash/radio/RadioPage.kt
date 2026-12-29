package app.mg4dash.radio

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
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
import app.mg4dash.ui.corners
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Date
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Integrated MG4Radio page hosted inline inside MainActivity's PageDeck (`Dock.Page.RADIO`).
 * Connects directly to [RadioEngine.state] in memory (zero IPC/bridge latency).
 * Follows MG4Dash theme, accent, Classic/Soft style, RHD pane order, fog-safe margin,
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

    // Band buttons
    private lateinit var btnDab: TextView
    private lateinit var btnFm: TextView
    private lateinit var btnAm: TextView

    // Centre card: clock / signal / scan / FM-AM tuner
    private lateinit var centreStack: FrameLayout
    private lateinit var clockBlock: LinearLayout
    private lateinit var clockText: TextView
    private lateinit var infoText: TextView
    private lateinit var signalIcon: ImageView
    private val signalBars = RadioLogoHelper.SignalBarsDrawable()
    private lateinit var scanButton: LinearLayout
    private lateinit var scanLabel: TextView
    private lateinit var scanIcon: ImageView
    private lateinit var tunerRow: LinearLayout
    private var dialPane: FrameLayout? = null
    private lateinit var tuner: RadioTunerView

    // Modes & settings
    private lateinit var btnFavs: LinearLayout
    private lateinit var btnAll: LinearLayout
    private lateinit var btnSettings: LinearLayout

    private var tileViews = mutableListOf<Pair<RadioStationItem, RadioTileView>>()
    private var latestState = RadioSnapshot()
    private var lastGridKey = ""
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
        val fogSafeTop = !vertical && Dock.fogShown(activity) && !Dock.fogOnBar(vertical, Dock.rightSide(activity))
        if (fogSafeTop) body.setPadding(body.paddingLeft, dp(Kit.fogSafeDp(activity) / 2), body.paddingRight, body.paddingBottom)

        val mainRow = kit.row().apply { isBaselineAligned = false }
        playerView = RadioPlayerView(
            activity,
            onPrev = { stopRepeat(); tuner.cancel(); RadioEngine.previousStation() },
            onPrevLong = { stopRepeat(); tuner.cancel(); RadioEngine.seek(false) },
            onTogglePlay = { RadioEngine.togglePlayPause() },
            onNext = { stopRepeat(); tuner.cancel(); RadioEngine.nextStation() },
            onNextLong = { stopRepeat(); tuner.cancel(); RadioEngine.seek(true) },
            onToggleFav = { RadioEngine.toggleFavorite() },
        )

        val rightBox = buildStationsPane()

        if (isSimple) {
            val bottomRow = buildBottomRow()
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
            // Full layout: Bands+Settings above player, Modes+Clock/Signal/Scan above stations,
            // dedicated full-width FM/AM dial bar below stations (never clipped in topBar).
            val topBar = kit.row().apply { isBaselineAligned = false }
            val leftTop = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
            leftTop.addView(buildBandsBlock(), kit.lp(0, -1, 1f, r = 8))
            leftTop.addView(btnSettingsOnly(), kit.lp(dp(72), -1))
            val rightTop = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
            rightTop.addView(buildModesBlock(), kit.lp(0, -1, 1f, r = 10))
            rightTop.addView(buildCentreCard(embedTuner = false), kit.lp(0, -1, 1f))
            if (rhd) {
                topBar.addView(rightTop, kit.lp(0, -1, 2f, r = 13))
                topBar.addView(leftTop, kit.lp(0, -1, 1f))
            } else {
                topBar.addView(leftTop, kit.lp(0, -1, 1f, r = 13))
                topBar.addView(rightTop, kit.lp(0, -1, 2f))
            }
            body.addView(topBar, kit.lp(-1, dp(72), b = 13))

            val tunerBar = buildTunerRow()
            val dpane = FrameLayout(activity).apply {
                background = paneBg()
                setPadding(dp(12), dp(4), dp(12), dp(4))
                visibility = View.GONE
                addView(tunerBar, FrameLayout.LayoutParams(-1, -1))
            }
            dialPane = dpane

            val rightCol = kit.column()
            rightCol.addView(rightBox, kit.lp(-1, 0, 1f))
            rightCol.addView(dpane, kit.lp(-1, dp(88), t = 13))
            if (rhd) {
                mainRow.addView(rightCol, kit.lp(0, -1, 2f, r = 13))
                mainRow.addView(playerView, kit.lp(0, -1, 1f))
            } else {
                mainRow.addView(playerView, kit.lp(0, -1, 1f, r = 13))
                mainRow.addView(rightCol, kit.lp(0, -1, 2f))
            }
            body.addView(mainRow, kit.lp(-1, 0, 1f))
        }

        // Observe RadioEngine state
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
            textSize = 24f
            typeface = Fonts.regular
            setTextColor(Themes.color(activity, R.color.text_sub))
            visibility = View.GONE
        }
        box.addView(gridScroll, FrameLayout.LayoutParams(-1, -1))
        box.addView(emptyText, FrameLayout.LayoutParams(-1, -1))
        box.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (r - l != oldR - oldL && r - l > 0) layoutTiles(latestState)
        }
        return box
    }

    private fun buildBottomRow(): LinearLayout {
        val row = kit.row().apply { isBaselineAligned = false }
        val bands = buildBandsBlock()
        val centre = buildCentreCard(embedTuner = true)
        val right = kit.row().apply { isBaselineAligned = false }
        right.addView(buildModesBlock(), kit.lp(0, -1, 1f, r = 8))
        btnSettings = actionTile(R.drawable.rd_ic_settings, activity.getString(R.string.st_settings)) {
            RadioSettingsDialog.show(activity) {
                host.requestRebuild()
            }
        }
        right.addView(btnSettings, kit.lp(dp(96), -1))

        row.addView(bands, kit.lp(0, -1, 1f, r = 13))
        row.addView(centre, kit.lp(0, -1, 1f, r = 13))
        row.addView(right, kit.lp(0, -1, 1f))
        return row
    }

    private fun btnSettingsOnly(): LinearLayout {
        btnSettings = actionTile(R.drawable.rd_ic_settings, activity.getString(R.string.st_settings)) {
            RadioSettingsDialog.show(activity) { host.requestRebuild() }
        }
        return btnSettings
    }

    private fun buildBandsBlock(): LinearLayout {
        val box = kit.row().apply {
            background = paneBg()
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        btnDab = bandButton("DAB+", RadioBands.DAB)
        btnFm = bandButton("FM", RadioBands.FM)
        btnAm = bandButton("AM", RadioBands.AM)
        box.addView(btnDab, kit.lp(0, -1, 1f, r = 4))
        box.addView(btnFm, kit.lp(0, -1, 1f, r = 4))
        box.addView(btnAm, kit.lp(0, -1, 1f))
        return box
    }

    private fun buildModesBlock(): LinearLayout {
        val box = kit.row().apply {
            background = paneBg()
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        btnFavs = modeTile(R.drawable.ic_radio_star_filled, activity.getString(R.string.rd_favorites)) {
            if (latestState.scanning) RadioEngine.stopScan(restore = true)
            RadioEngine.setFavOnly(true)
        }
        btnAll = modeTile(R.drawable.ic_radio_all, activity.getString(R.string.rd_all)) { RadioEngine.setFavOnly(false) }
        box.addView(btnFavs, kit.lp(0, -1, 1f, r = 4))
        box.addView(btnAll, kit.lp(0, -1, 1f))
        return box
    }

    private fun buildCentreCard(embedTuner: Boolean): FrameLayout {
        centreStack = FrameLayout(activity).apply {
            background = paneBg()
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val soft = Soft.on(activity)
        val lit = Soft.lit(activity, Themes.color(activity, R.color.accent_action))
        val scanInk = if (soft) Soft.onLit(activity, Themes.color(activity, R.color.on_action)) else RadioLogoHelper.glyphOn(lit)

        clockBlock = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
        val leftCol = kit.column().apply { gravity = Gravity.CENTER_VERTICAL }
        clockText = TextView(activity).apply {
            text = Clock.hm(activity, Date())
            typeface = Fonts.medium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setTextColor(Themes.color(activity, R.color.text_value))
            includeFontPadding = false
            visibility = if (Dock.vertical(activity)) View.VISIBLE else View.GONE
        }
        val subRow = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
        signalIcon = ImageView(activity).apply {
            setImageDrawable(signalBars)
            visibility = View.GONE
        }
        infoText = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(Themes.color(activity, R.color.text_sub))
            maxLines = 1
        }
        subRow.addView(signalIcon, kit.lp(dp(24), dp(18), r = 6))
        subRow.addView(infoText, kit.lp(-2, -2))
        leftCol.addView(clockText)
        leftCol.addView(subRow)

        scanIcon = ImageView(activity).apply {
            setImageResource(R.drawable.ic_radio_search)
            imageTintList = ColorStateList.valueOf(scanInk)
        }
        scanLabel = TextView(activity).apply {
            text = activity.getString(R.string.rd_scan)
            typeface = Fonts.medium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(scanInk)
        }
        scanButton = kit.row().apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(lit)
                corners(activity, dp(16).toFloat(), Soft.BUTTON)
            }
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(scanIcon, kit.lp(dp(22), dp(22), r = 6))
            addView(scanLabel)
            setOnClickListener {
                if (latestState.scanning) RadioEngine.stopScan(restore = true)
                else RadioEngine.startScan()
            }
        }
        clockBlock.addView(leftCol, kit.lp(0, -2, 1f))
        clockBlock.addView(scanButton, kit.lp(-2, dp(52)))

        centreStack.addView(clockBlock, FrameLayout.LayoutParams(-1, -1))
        if (embedTuner) {
            tunerRow = buildTunerRow().apply { visibility = View.GONE }
            centreStack.addView(tunerRow, FrameLayout.LayoutParams(-1, -1))
        }
        return centreStack
    }

    private fun buildTunerRow(): LinearLayout {
        val row = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
        val btnMinus = stepButton(R.drawable.rd_ic_minus, -1)
        val btnPlus = stepButton(R.drawable.rd_ic_plus, +1)
        tuner = RadioTunerView(activity).apply {
            onTune = { khz -> RadioEngine.tuneAnalog(latestState.band, khz) }
        }
        row.addView(btnMinus, kit.lp(dp(56), dp(56), r = 6))
        row.addView(tuner, kit.lp(0, -1, 1f))
        row.addView(btnPlus, kit.lp(dp(56), dp(56), l = 6))
        tunerRow = row
        return row
    }

    private fun stepButton(iconRes: Int, dir: Int): ImageView = ImageView(activity).apply {
        setImageResource(iconRes)
        imageTintList = ColorStateList.valueOf(Themes.color(activity, R.color.text_value))
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = GradientDrawable().apply {
            setColor(Soft.idleOnPage(activity))
            corners(activity, dp(16).toFloat(), Soft.BUTTON)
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

    private fun bandButton(label: String, band: Int): TextView = TextView(activity).apply {
        text = label
        gravity = Gravity.CENTER
        typeface = Fonts.medium
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        isClickable = true
        setOnClickListener {
            stopRepeat()
            tuner.cancel()
            RadioEngine.setBand(band)
        }
    }

    private fun modeTile(iconRes: Int, label: String, onClick: () -> Unit): LinearLayout = kit.row().apply {
        gravity = Gravity.CENTER
        isClickable = true
        addView(ImageView(activity).apply {
            setImageResource(iconRes)
            tag = "ic"
        }, kit.lp(dp(24), dp(24), r = 6))
        addView(TextView(activity).apply {
            text = label
            typeface = Fonts.medium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            tag = "tx"
        })
        setOnClickListener { onClick() }
    }

    private fun actionTile(iconRes: Int, contentDesc: String?, onClick: () -> Unit): LinearLayout = kit.row().apply {
        gravity = Gravity.CENTER
        background = paneBg()
        isClickable = true
        contentDescription = contentDesc
        addView(ImageView(activity).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(Themes.color(activity, R.color.text_value))
        }, kit.lp(dp(34), dp(34)))
        setOnClickListener { onClick() }
    }

    private fun paneBg(): GradientDrawable = GradientDrawable().apply {
        setColor(Themes.color(activity, R.color.panel))
        corners(activity, dp(18).toFloat(), Soft.PANEL)
        if (!Soft.on(activity)) setStroke(dp(1), Themes.color(activity, R.color.panel_border))
    }

    private fun activeChipBg(lit: Int, soft: Boolean): GradientDrawable = GradientDrawable().apply {
        setColor(if (soft) lit else ColorUtils.blendARGB(Themes.color(activity, R.color.panel), lit, 0.22f))
        corners(activity, dp(16).toFloat(), Soft.BUTTON)
        if (!soft) setStroke(dp(1).coerceAtLeast(1), lit)
    }

    private fun renderState(s: RadioSnapshot) {
        latestState = s
        val soft = Soft.on(activity)
        val lit = Soft.lit(activity, Themes.color(activity, R.color.accent_action))
        val onLit = if (soft) Soft.onLit(activity, Themes.color(activity, R.color.on_action)) else Themes.color(activity, R.color.text_value)
        val textCol = Themes.color(activity, R.color.text_value)
        val subCol = Themes.color(activity, R.color.text_sub)

        // Update player view (avoid duplicate freq on unnamed FM/AM; show "No signal" on LOST; bars in All mode only)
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
        val shownSaid = if (lost) activity.getString(R.string.rd_no_signal) else s.radioText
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

        // Update bands visibility & selection
        btnDab.visibility = if (RadioBands.DAB in s.availableBands) View.VISIBLE else View.GONE
        btnFm.visibility = if (RadioBands.FM in s.availableBands) View.VISIBLE else View.GONE
        btnAm.visibility = if (RadioBands.AM in s.availableBands) View.VISIBLE else View.GONE
        listOf(btnDab to RadioBands.DAB, btnFm to RadioBands.FM, btnAm to RadioBands.AM).forEach { (b, id) ->
            val on = s.band == id
            b.setTextColor(if (on) onLit else textCol)
            b.background = if (on) activeChipBg(lit, soft) else null
        }

        // Update Favourites / All toggle
        listOf(btnFavs to s.favOnly, btnAll to !s.favOnly).forEach { (v, on) ->
            v.background = if (on) activeChipBg(lit, soft) else null
            (v.findViewWithTag<ImageView>("ic"))?.imageTintList = ColorStateList.valueOf(if (on) onLit else textCol)
            (v.findViewWithTag<TextView>("tx"))?.setTextColor(if (on) onLit else textCol)
        }

        // FM/AM dial in Favorites mode (embedded in bottomRow in Simple, dedicated full-width dialPane in Full)
        val showDial = s.isAnalog && s.favOnly && !s.scanning
        if (isSimpleLayout) {
            tunerRow.visibility = if (showDial) View.VISIBLE else View.GONE
            clockBlock.visibility = if (showDial) View.GONE else View.VISIBLE
        } else {
            dialPane?.visibility = if (showDial) View.VISIBLE else View.GONE
            clockBlock.visibility = View.VISIBLE
        }
        if (showDial) {
            tuner.setAm(s.band == RadioBands.AM)
            val favFreqs = (if (s.band == RadioBands.AM) s.amFavorites else s.fmFavorites).map { it.channelNumber }
            tuner.setFavorites(favFreqs)
            if (s.frequencyKhz > 0) tuner.setValue(s.frequencyKhz)
        }

        if (s.scanning) {
            scanButton.visibility = View.VISIBLE
            scanIcon.setImageResource(R.drawable.ic_radio_stop)
            scanLabel.text = "${s.scanFound} (${s.scanProgress}%)"
            infoText.text = if (s.frequencyKhz > 0) "${Names.frequency(s.frequencyKhz, s.band == RadioBands.AM)} ${Names.unit(s.band == RadioBands.AM)}" else ""
            signalIcon.visibility = View.GONE
        } else {
            scanIcon.setImageResource(R.drawable.ic_radio_search)
            scanLabel.text = activity.getString(R.string.rd_scan)
            scanButton.visibility = if (!s.favOnly) View.VISIBLE else View.GONE
            if (s.band == RadioBands.DAB && s.favOnly && s.signalState >= 0) {
                signalIcon.visibility = View.VISIBLE
                signalBars.set(s.signalBars, if (s.signalState == Signal.WEAK) Signal.WEAK_COLOR else lit, ColorUtils.setAlphaComponent(subCol, 80))
            } else {
                signalIcon.visibility = View.GONE
            }
            infoText.text = if (s.favOnly) extra.ifBlank { freqStr } else freqStr
        }

        // Station grid (includes logo store stamp & DAB art revision so async logos refresh immediately)
        val items = buildItems(s)
        val logoStamp = FmLogoStore.get(activity).stamp
        val gridKey = "${s.band}|${s.favOnly}|${s.frequencyKhz}|${s.dabServiceId}|$logoStamp|${s.artRev}|" +
            items.joinToString(",") { "${it.stableKey}:${if (it.favorite) 1 else 0}:${it.name}" }
        if (gridKey != lastGridKey) {
            lastGridKey = gridKey
            layoutTiles(s, items)
        }
    }

    private fun buildItems(s: RadioSnapshot): List<RadioStationItem> = when (s.band) {
        RadioBands.DAB -> {
            val favSids = s.dabFavorites.map { it.serviceId }.toSet()
            val src = if (s.favOnly) s.dabFavorites else s.dabStations
            src.map {
                RadioStationItem(
                    band = RadioBands.DAB,
                    khz = it.frequencyKhz,
                    sid = it.serviceId,
                    eid = it.ensembleId,
                    index = it.frequencyIndex,
                    name = it.serviceName,
                    ensemble = it.ensembleName,
                    favorite = it.serviceId in favSids,
                    orderKey = it.serviceId,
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
        val gap = dp(10)
        val tileW = (width - gap * (cols - 1)) / cols
        val tileH = if (big) dp(185) else dp(148)
        val rows = ceil(items.size / cols.toFloat()).toInt()
        gridHost.layoutParams = FrameLayout.LayoutParams(-1, rows * tileH + (rows - 1) * gap)

        for ((idx, item) in items.withIndex()) {
            val col = idx % cols
            val row = idx / cols
            val isCurrent = if (s.band == RadioBands.DAB) item.sid == s.dabServiceId
            else item.khz == s.frequencyKhz
            val tv = RadioTileView(activity, big, item, isCurrent, !s.favOnly, item.favorite)
            val art = RadioEngine.tileLogo(item.band, item.khz, item.sid, item.name)
            tv.setTileImage(art?.first, art?.second ?: true)
            tv.setOnClickListener {
                stopRepeat()
                tuner.cancel()
                if (item.band == RadioBands.DAB) {
                    val dab = s.dabStations.firstOrNull { it.serviceId == item.sid }
                        ?: s.dabFavorites.firstOrNull { it.serviceId == item.sid }
                    if (dab != null) RadioEngine.tuneDab(dab)
                } else {
                    RadioEngine.tuneAnalog(item.band, item.khz)
                }
            }
            val onStarClick: () -> Unit = {
                if (item.band == RadioBands.DAB) {
                    val dab = s.dabStations.firstOrNull { it.serviceId == item.sid }
                        ?: s.dabFavorites.firstOrNull { it.serviceId == item.sid }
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
