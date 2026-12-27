package app.mg4dash.radio

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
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
import app.mg4dash.car.VehicleState
import app.mg4dash.system.Clock
import app.mg4dash.ui.Dialogs
import app.mg4dash.ui.Dock
import app.mg4dash.ui.Fonts
import app.mg4dash.ui.PageContent
import app.mg4dash.ui.PageHost
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Toasts
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Date
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Integrated Radio page hosted inline inside MainActivity's PageDeck (< 100 ms open, zero Activity launch).
 * Matches MG4Radio's Simple layout:
 *  - Top area: Player (1/3 width, on the dock side) + scrollable Station Grid (2/3 width)
 *  - Bottom row: 3 equal blocks — Bands (DAB+/FM/AM), Centre (Clock / DAB reception / FM-AM Tuner / Scan),
 *    Modes (Favoris / Toutes / Réglages)
 */
class RadioPage(private val host: PageHost) : PageContent {

    private val activity get() = host.activity
    private val kit get() = host.kit
    private val d get() = activity.resources.displayMetrics.density

    private val colText by lazy { Themes.color(activity, R.color.text_value) }
    private val colSub by lazy { Themes.color(activity, R.color.text_sub) }
    private val colAccent by lazy { Themes.color(activity, R.color.accent_action) }
    private val colOnAction by lazy { Themes.color(activity, R.color.on_action) }
    private val colPanel by lazy { Themes.color(activity, R.color.panel) }
    private val colBorder by lazy { Themes.color(activity, R.color.panel_border) }
    private val colButton by lazy { Themes.color(activity, R.color.button_idle) }
    private val colPressed by lazy { ColorUtils.blendARGB(colButton, colAccent, 0.28f) }

    private lateinit var player: RadioPlayerView
    private lateinit var gridScroll: ScrollView
    private lateinit var gridContainer: LinearLayout
    private lateinit var emptyLabel: TextView

    private lateinit var btnDab: TextView
    private lateinit var btnFm: TextView
    private lateinit var btnAm: TextView

    private lateinit var centreBox: FrameLayout
    private lateinit var clockText: TextView
    private lateinit var receptionRow: LinearLayout
    private lateinit var signalView: ImageView
    private val signalBars = RadioLogoHelper.SignalBarsDrawable()
    private lateinit var multiplexText: TextView
    private lateinit var dialRow: LinearLayout
    private lateinit var tuner: RadioTunerView
    private lateinit var scanRow: LinearLayout
    private lateinit var scanBtn: LinearLayout
    private lateinit var scanIcon: ImageView
    private lateinit var scanLabel: TextView

    private lateinit var modeFav: LinearLayout
    private lateinit var modeFavIcon: ImageView
    private lateinit var modeFavText: TextView
    private lateinit var modeAll: LinearLayout
    private lateinit var modeAllIcon: ImageView
    private lateinit var modeAllText: TextView
    private lateinit var modeSettings: LinearLayout

    private var lastGridKey = ""
    private var tileViews = mutableListOf<Pair<RadioBridgeClient.StationItem, RadioTileView>>()
    private var latestState = RadioBridgeClient.RadioUiState()

    override fun buildBody() {
        RadioBridgeClient.start(activity)
        val rightSide = Dock.vertical(activity) && Dock.rightSide(activity)
        val gap = kit.dp(12)

        host.body.orientation = LinearLayout.VERTICAL
        host.body.setPadding(kit.dp(4), kit.dp(4), kit.dp(4), kit.dp(4))

        // ── Top area: Player (1/3) + Station Grid (2/3) ──
        val topRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }

        player = RadioPlayerView(
            context = activity,
            onPrev = { tuner.cancel(); RadioBridgeClient.previous() },
            onPrevLong = { tuner.cancel(); RadioBridgeClient.seek(forward = false) },
            onTogglePlay = { RadioBridgeClient.toggle() },
            onNext = { tuner.cancel(); RadioBridgeClient.next() },
            onNextLong = { tuner.cancel(); RadioBridgeClient.seek(forward = true) },
            onToggleFav = {
                val s = latestState
                RadioBridgeClient.toggleFavorite(s.band, s.khz, s.sid, s.eid)
            },
        )

        val stationsPane = FrameLayout(activity).apply {
            background = panelBg(28f * d)
            setPadding(kit.dp(12), kit.dp(12), kit.dp(12), kit.dp(12))
        }
        gridContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        gridScroll = ScrollView(activity).apply {
            isFillViewport = true
            overScrollMode = ScrollView.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = true
            addView(gridContainer, FrameLayout.LayoutParams(-1, -2))
        }
        emptyLabel = TextView(activity).apply {
            textSize = 22f
            typeface = Fonts.medium
            setTextColor(colSub)
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        stationsPane.addView(gridScroll, FrameLayout.LayoutParams(-1, -1))
        stationsPane.addView(emptyLabel, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))

        stationsPane.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
            if ((r - l != or_ - ol || b - t != ob - ot) && r > l && b > t) {
                stationsPane.post {
                    lastGridKey = ""
                    rebuildGrid(latestState)
                }
            }
        }

        if (rightSide) {
            topRow.addView(stationsPane, LinearLayout.LayoutParams(0, -1, 2f).apply { marginEnd = gap })
            topRow.addView(player, LinearLayout.LayoutParams(0, -1, 1f))
        } else {
            topRow.addView(player, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = gap })
            topRow.addView(stationsPane, LinearLayout.LayoutParams(0, -1, 2f))
        }
        host.body.addView(topRow, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = gap })

        // ── Bottom row: 3 equal blocks (Bands, Centre, Modes) ──
        val bottomRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }

        val bandsBlock = buildBandsBlock()
        val centreBlock = buildCentreBlock()
        val modesBlock = buildModesBlock()

        val rowHeight = kit.dp(88)
        if (rightSide) {
            bottomRow.addView(modesBlock, LinearLayout.LayoutParams(0, rowHeight, 1f).apply { marginEnd = gap })
            bottomRow.addView(centreBlock, LinearLayout.LayoutParams(0, rowHeight, 1f).apply { marginEnd = gap })
            bottomRow.addView(bandsBlock, LinearLayout.LayoutParams(0, rowHeight, 1f))
        } else {
            bottomRow.addView(bandsBlock, LinearLayout.LayoutParams(0, rowHeight, 1f).apply { marginEnd = gap })
            bottomRow.addView(centreBlock, LinearLayout.LayoutParams(0, rowHeight, 1f).apply { marginEnd = gap })
            bottomRow.addView(modesBlock, LinearLayout.LayoutParams(0, rowHeight, 1f))
        }
        host.body.addView(bottomRow, LinearLayout.LayoutParams(-1, rowHeight))

        // Observe live bridge state + minute clock while visible
        host.pageLifecycle.lifecycleScope.launch {
            host.pageLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { RadioBridgeClient.state.collect { renderState(it) } }
                launch {
                    while (isActive) {
                        clockText.text = Clock.hm(activity, Date())
                        delay(60_000L - System.currentTimeMillis() % 60_000L)
                    }
                }
            }
        }
    }

    private fun buildBandsBlock(): LinearLayout {
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val gap = kit.dp(10)
        btnDab = bandButton("DAB+", RadioBridgeClient.BAND_DAB)
        btnFm = bandButton("FM", RadioBridgeClient.BAND_FM)
        btnAm = bandButton("AM", RadioBridgeClient.BAND_AM)
        row.addView(btnDab, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = gap })
        row.addView(btnFm, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = gap })
        row.addView(btnAm, LinearLayout.LayoutParams(0, -1, 1f))
        return row
    }

    private fun bandButton(label: String, band: Int): TextView = TextView(activity).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        typeface = Fonts.medium
        gravity = Gravity.CENTER
        maxLines = 1
        setTextColor(colText)
        background = buttonBg(false)
        setOnClickListener {
            tuner.cancel()
            RadioBridgeClient.setBand(band)
        }
    }

    private fun buildCentreBlock(): FrameLayout {
        centreBox = FrameLayout(activity).apply {
            background = panelBg(26f * d)
            isClickable = true
        }

        // Clock (shown in DAB favs or All stations when not scanning)
        clockText = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
            typeface = Fonts.regular
            setTextColor(colText)
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER_VERTICAL
            text = Clock.hm(activity, Date())
        }
        centreBox.addView(clockText, FrameLayout.LayoutParams(-2, -1, Gravity.START or Gravity.CENTER_VERTICAL).apply {
            marginStart = kit.dp(20)
        })

        // DAB reception (signal bars + ensemble)
        receptionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            visibility = View.GONE
        }
        signalView = ImageView(activity).apply { background = signalBars }
        receptionRow.addView(signalView, LinearLayout.LayoutParams(kit.dp(36), kit.dp(30)).apply { marginEnd = kit.dp(12) })
        multiplexText = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Fonts.medium
            setTextColor(colSub)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        receptionRow.addView(multiplexText, LinearLayout.LayoutParams(-2, -2))
        centreBox.addView(receptionRow, FrameLayout.LayoutParams(-2, -1, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = kit.dp(20)
        })

        // FM / AM frequency dial
        dialRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(kit.dp(10), 0, kit.dp(10), 0)
        }
        tuner = RadioTunerView(activity).apply {
            onTune = { khz ->
                RadioBridgeClient.tune(latestState.band, khz)
            }
        }
        val nudgeW = kit.dp(72); val nudgeH = kit.dp(64)
        dialRow.addView(nudgeButton(R.drawable.ic_minus, -1), LinearLayout.LayoutParams(nudgeW, nudgeH))
        dialRow.addView(tuner, LinearLayout.LayoutParams(0, -1, 1f))
        dialRow.addView(nudgeButton(R.drawable.ic_plus, 1), LinearLayout.LayoutParams(nudgeW, nudgeH))
        centreBox.addView(dialRow, FrameLayout.LayoutParams(-1, -1))

        // Scan button (shown in All stations mode)
        scanRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(kit.dp(12), 0, kit.dp(12), 0)
        }
        scanBtn = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(kit.dp(20), 0, kit.dp(20), 0)
            background = stateRect(colButton, colPressed, 22f * d, colBorder)
            setOnClickListener {
                val s = latestState
                RadioBridgeClient.scan(s.band, stop = s.scanning)
            }
        }
        scanIcon = ImageView(activity).apply {
            setImageResource(R.drawable.ic_radio_search)
            setColorFilter(colText)
        }
        scanLabel = TextView(activity).apply {
            text = "Scan"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Fonts.medium
            setTextColor(colText)
        }
        scanBtn.addView(scanIcon, LinearLayout.LayoutParams(kit.dp(28), kit.dp(28)).apply { marginEnd = kit.dp(10) })
        scanBtn.addView(scanLabel, LinearLayout.LayoutParams(-2, -2))
        scanRow.addView(scanBtn, LinearLayout.LayoutParams(-2, kit.dp(62)))
        centreBox.addView(scanRow, FrameLayout.LayoutParams(-1, -1))

        return centreBox
    }

    private fun nudgeButton(iconRes: Int, dir: Int): ImageView {
        val v = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = kit.dp(16)
            setPadding(pad, pad, pad, pad)
            setImageResource(iconRes)
            setColorFilter(colText)
            background = stateRect(colButton, colPressed, 20f * d, colBorder)
        }
        val repeat = object : Runnable {
            override fun run() {
                if (!v.isShown || !v.isPressed) {
                    v.isPressed = false
                    tuner.release()
                    return
                }
                tuner.step(dir); tuner.hold()
                v.postDelayed(this, 90L)
            }
        }
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    tuner.step(dir); tuner.hold()
                    v.postDelayed(repeat, 450L)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    v.removeCallbacks(repeat)
                    tuner.release()
                }
            }
            true
        }
        return v
    }

    private fun buildModesBlock(): LinearLayout {
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val gap = kit.dp(10)

        val (fBox, fIcon, fText) = modeButton(R.drawable.ic_star, "Favoris") {
            tuner.cancel(); RadioBridgeClient.setFavOnly(true)
        }
        modeFav = fBox; modeFavIcon = fIcon; modeFavText = fText

        val (aBox, aIcon, aText) = modeButton(R.drawable.ic_radio_all, "Toutes") {
            tuner.cancel(); RadioBridgeClient.setFavOnly(false)
        }
        modeAll = aBox; modeAllIcon = aIcon; modeAllText = aText

        val (sBox, _, _) = modeButton(R.drawable.ic_settings, "Réglages") {
            tuner.cancel()
            RadioSettingsDialog.show(activity, hasDab = RadioBridgeClient.BAND_DAB in latestState.bands)
        }
        modeSettings = sBox

        row.addView(modeFav, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = gap })
        row.addView(modeAll, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = gap })
        row.addView(modeSettings, LinearLayout.LayoutParams(0, -1, 1f))
        return row
    }

    private fun modeButton(iconRes: Int, label: String, onClick: () -> Unit): Triple<LinearLayout, ImageView, TextView> {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = buttonBg(false)
            setOnClickListener { onClick() }
        }
        val ic = ImageView(activity).apply {
            setImageResource(iconRes)
            setColorFilter(colText)
        }
        val tv = TextView(activity).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Fonts.medium
            setTextColor(colText)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        box.addView(ic, LinearLayout.LayoutParams(kit.dp(30), kit.dp(30)))
        box.addView(tv, LinearLayout.LayoutParams(-2, -2).apply { topMargin = kit.dp(2) })
        return Triple(box, ic, tv)
    }

    override fun render(s: VehicleState) {
        // Vehicle state not used directly by RadioPage; driven by RadioBridgeClient.state
    }

    override fun onResume() {
        RadioBridgeClient.start(activity)
        RadioBridgeClient.viewing(true)
        RadioBridgeClient.refreshActiveLists()
    }

    override fun onPause() {
        tuner.cancel()
        RadioBridgeClient.viewing(false)
    }

    override fun onStop() {
        tuner.cancel()
        RadioBridgeClient.viewing(false)
    }

    private fun renderState(s: RadioBridgeClient.RadioUiState) {
        latestState = s
        val isDab = s.band == RadioBridgeClient.BAND_DAB
        val isAm = s.band == RadioBridgeClient.BAND_AM
        val freq = if (isDab || s.khz <= 0) "" else RadioLogoHelper.frequency(s.khz, isAm)
        val unit = if (isDab || s.khz <= 0) "" else RadioLogoHelper.unit(isAm)
        val kind = when {
            s.logo == null -> RadioPlayerView.KIND_NONE
            s.artIsLogo -> RadioPlayerView.KIND_LOGO
            else -> RadioPlayerView.KIND_COVER
        }
        val lost = isDab && s.signalState == 2
        val validBars = if (isDab && s.signalState >= 0) s.signalBars else -1
        val said = when {
            !s.connected -> "Connexion à Radio Dash…"
            lost -> "Signal perdu"
            s.scanning -> "Recherche en cours…"
            s.rt.isNotEmpty() -> s.rt
            else -> ""
        }
        val extra = if (isDab && !s.favOnly) s.ensemble else ""
        val playerBars = if (isDab && !s.favOnly) validBars else -1

        player.show(
            kind = kind,
            art = s.logo,
            name = s.name,
            freq = freq,
            unit = unit,
            said = said,
            extra = extra,
            lost = lost,
            playing = s.playing,
            favorite = s.favorite,
            bars = playerBars,
        )

        // Bands visibility & active highlight
        val hasDab = RadioBridgeClient.BAND_DAB in s.bands
        val hasFm = RadioBridgeClient.BAND_FM in s.bands
        val hasAm = RadioBridgeClient.BAND_AM in s.bands
        btnDab.visibility = if (hasDab) View.VISIBLE else View.GONE
        btnFm.visibility = if (hasFm) View.VISIBLE else View.GONE
        btnAm.visibility = if (hasAm) View.VISIBLE else View.GONE
        styleBand(btnDab, s.band == RadioBridgeClient.BAND_DAB)
        styleBand(btnFm, s.band == RadioBridgeClient.BAND_FM)
        styleBand(btnAm, s.band == RadioBridgeClient.BAND_AM)

        // Modes highlight
        styleMode(modeFav, modeFavIcon, modeFavText, s.favOnly)
        styleMode(modeAll, modeAllIcon, modeAllText, !s.favOnly)

        // Centre block
        val showWheel = !isDab && s.favOnly
        val showAir = isDab && s.favOnly && (validBars >= 0 || s.ensemble.isNotEmpty())
        val showScan = !s.favOnly

        dialRow.visibility = if (showWheel) View.VISIBLE else View.GONE
        if (showWheel) {
            tuner.setAm(isAm)
            tuner.setValue(s.khz)
            tuner.setFavorites(s.favListForBand(s.band).map { it.khz }.filter { it > 0 })
        }

        clockText.visibility = if (!showWheel) View.VISIBLE else View.GONE
        receptionRow.visibility = if (showAir) View.VISIBLE else View.GONE
        if (showAir) {
            signalView.visibility = if (validBars >= 0) View.VISIBLE else View.GONE
            if (validBars >= 0) signalBars.set(validBars, colAccent, (colAccent and 0x00FFFFFF) or 0x47000000)
            multiplexText.text = s.ensemble
        }

        scanRow.visibility = if (showScan) View.VISIBLE else View.GONE
        if (showScan) {
            scanLabel.text = if (s.scanning) "Arrêter" else "Scan"
            scanIcon.setImageResource(if (s.scanning) R.drawable.ic_radio_stop else R.drawable.ic_radio_search)
        }

        // Station grid
        rebuildGrid(s)
    }

    private fun styleBand(tv: TextView, active: Boolean) {
        if (tv.tag == active) return
        tv.tag = active
        tv.background = buttonBg(active)
        tv.setTextColor(if (active) colOnAction else colText)
    }

    private fun styleMode(box: LinearLayout, icon: ImageView, label: TextView, active: Boolean) {
        if (box.tag == active) return
        box.tag = active
        box.background = buttonBg(active)
        val fg = if (active) colOnAction else colText
        icon.setColorFilter(fg)
        label.setTextColor(fg)
    }

    private fun rebuildGrid(s: RadioBridgeClient.RadioUiState) {
        val list = s.currentList()
        val key = buildString {
            append(s.connected).append('|').append(s.band).append('|').append(s.favOnly).append('|')
                .append(gridScroll.width).append('|').append(gridScroll.height).append('|')
            for (it in list) {
                append(it.khz).append(',').append(it.sid).append(',').append(it.name).append(',').append(it.favorite).append(',').append(it.logoKey).append(';')
            }
        }
        if (key == lastGridKey) {
            for ((item, tv) in tileViews) {
                tv.setPlaying(item.matchesCurrent(s))
            }
            return
        }
        lastGridKey = key
        gridContainer.removeAllViews()
        tileViews.clear()

        if (list.isEmpty()) {
            emptyLabel.text = if (!s.connected) "Connexion à Radio Dash…"
            else if (s.favOnly) "Aucun favori sur cette bande"
            else "Aucune station — lancez un scan"
            emptyLabel.visibility = View.VISIBLE
            return
        }
        emptyLabel.visibility = View.GONE

        val availW = (gridScroll.width.takeIf { it > 0 } ?: kit.dp(1060))
        val tilePx = kit.dp(205)
        var cols = max(3, (availW / tilePx.toFloat()).roundToInt())
        val big = list.size <= 8 && cols > 4
        val visibleRows = if (big) { cols = 4; 2 } else 3
        val gap = kit.dp(10)
        val availH = (gridScroll.height.takeIf { it > 0 } ?: kit.dp(500))
        val tileH = max(kit.dp(136), (availH - gap * (visibleRows - 1)) / visibleRows)
        val showStar = !s.favOnly

        var rowLayout: LinearLayout? = null
        list.forEachIndexed { idx, item ->
            if (idx % cols == 0) {
                rowLayout = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    isBaselineAligned = false
                }
                gridContainer.addView(rowLayout, LinearLayout.LayoutParams(-1, tileH).apply {
                    if (idx > 0) topMargin = gap
                })
            }
            val tile = RadioTileView(
                context = activity,
                big = big,
                item = item,
                playing = item.matchesCurrent(s),
                showStar = showStar,
                favorite = item.favorite,
            )
            tile.setOnClickListener {
                tuner.cancel()
                if (item.band == RadioBridgeClient.BAND_DAB) RadioBridgeClient.tuneDab(item.sid, item.eid, item.index)
                else RadioBridgeClient.tune(item.band, item.khz)
            }
            tile.setOnLongClickListener {
                onTileLongPress(s, list, idx, item)
                true
            }

            // Cached or async tile logo
            val cached = RadioBridgeClient.cachedTileLogo(item)
            if (cached != null) {
                tile.setTileImage(cached.bitmap, cached.isLogo)
            } else if (item.logoKey.isNotEmpty() || item.band == RadioBridgeClient.BAND_DAB || item.band == RadioBridgeClient.BAND_FM) {
                RadioBridgeClient.loadTileLogo(item) { art ->
                    if (art != null && tile.isAttachedToWindow) tile.setTileImage(art.bitmap, art.isLogo)
                }
            }

            tileViews.add(item to tile)

            val childView: View = if (showStar) {
                var curFav = item.favorite
                RadioTileView.wrapWithStarZone(activity, tile, big) {
                    curFav = !curFav
                    tile.setFavoriteState(curFav)
                    RadioBridgeClient.toggleFavorite(item.band, item.khz, item.sid, item.eid, curFav)
                }
            } else tile

            rowLayout!!.addView(childView, LinearLayout.LayoutParams(0, -1, 1f).apply {
                if (idx % cols != cols - 1) marginEnd = gap
            })
        }

        // Fill remaining columns in the last row with empty spacers so tiles stay equal-width
        val rem = list.size % cols
        if (rem != 0 && rowLayout != null) {
            for (k in rem until cols) {
                rowLayout!!.addView(View(activity), LinearLayout.LayoutParams(0, -1, 1f).apply {
                    if (k != cols - 1) marginEnd = gap
                })
            }
        }
    }

    private fun onTileLongPress(
        s: RadioBridgeClient.RadioUiState,
        list: List<RadioBridgeClient.StationItem>,
        idx: Int,
        item: RadioBridgeClient.StationItem,
    ) {
        if (s.favOnly) {
            promptReorderFavorite(s.band, list, idx, item)
            return
        }
        if (item.band == RadioBridgeClient.BAND_AM) {
            promptRenameAm(item)
        }
    }

    private fun promptRenameAm(item: RadioBridgeClient.StationItem) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(24), kit.dp(20), kit.dp(24), kit.dp(20))
            background = panelBg(20f * d)
        }
        box.addView(TextView(activity).apply {
            text = "Nommer AM ${item.khz} kHz"
            textSize = 22f; typeface = Fonts.medium; setTextColor(colText)
        })
        val edit = EditText(activity).apply {
            setText(item.name)
            inputType = InputType.TYPE_CLASS_TEXT
            textSize = 20f; setTextColor(colText)
            setSelection(text.length)
        }
        box.addView(edit, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(12); bottomMargin = kit.dp(16) })
        val dialog = makeDialog(box, 460)
        val actions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        actions.addView(dialogBtn("Annuler", false) { dialog.dismiss() }, LinearLayout.LayoutParams(-2, kit.dp(48)).apply { marginEnd = kit.dp(12) })
        actions.addView(dialogBtn("Enregistrer", true) {
            RadioBridgeClient.setAmName(item.khz, edit.text.toString().trim())
            dialog.dismiss()
        }, LinearLayout.LayoutParams(-2, kit.dp(48)))
        box.addView(actions, LinearLayout.LayoutParams(-1, -2))
        Dialogs.show(dialog)
    }

    private fun promptReorderFavorite(
        band: Int,
        list: List<RadioBridgeClient.StationItem>,
        idx: Int,
        item: RadioBridgeClient.StationItem,
    ) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(24), kit.dp(20), kit.dp(24), kit.dp(20))
            background = panelBg(20f * d)
        }
        val title = RadioLogoHelper.pretty(item.name).ifEmpty { RadioLogoHelper.frequency(item.khz, band == RadioBridgeClient.BAND_AM) }
        box.addView(TextView(activity).apply {
            text = title; textSize = 22f; typeface = Fonts.medium; setTextColor(colText)
        })
        val dialog = makeDialog(box, 460)

        fun moveBy(delta: Int) {
            val target = (idx + delta).coerceIn(0, list.lastIndex)
            if (target == idx) { dialog.dismiss(); return }
            val reordered = list.toMutableList()
            val moved = reordered.removeAt(idx)
            reordered.add(target, moved)
            RadioBridgeClient.reorderFavorites(band, reordered.map { it.orderKey }.toLongArray())
            dialog.dismiss()
        }

        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        if (idx > 0) {
            row.addView(dialogBtn("← Avancer", false) { moveBy(-1) }, LinearLayout.LayoutParams(0, kit.dp(52), 1f).apply { marginEnd = kit.dp(10) })
        }
        if (idx < list.lastIndex) {
            row.addView(dialogBtn("Reculer →", false) { moveBy(+1) }, LinearLayout.LayoutParams(0, kit.dp(52), 1f))
        }
        if (row.childCount > 0) {
            box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(14); bottomMargin = kit.dp(10) })
        }

        if (band == RadioBridgeClient.BAND_AM) {
            box.addView(dialogBtn("Renommer", false) {
                dialog.dismiss()
                promptRenameAm(item)
            }, LinearLayout.LayoutParams(-1, kit.dp(48)).apply { bottomMargin = kit.dp(10) })
        }

        box.addView(dialogBtn("Retirer des favoris", false) {
            RadioBridgeClient.toggleFavorite(item.band, item.khz, item.sid, item.eid, false)
            Toasts.show(activity, "Retiré des favoris")
            dialog.dismiss()
        }, LinearLayout.LayoutParams(-1, kit.dp(48)))

        Dialogs.show(dialog)
    }

    private fun makeDialog(content: View, widthDp: Int): Dialog = Dialog(activity).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setCanceledOnTouchOutside(true)
        setContentView(content, ViewGroup.LayoutParams(kit.dp(widthDp), ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun strokePx(): Int = (1.5f * d).roundToInt().coerceAtLeast(1)

    private fun dialogBtn(label: String, primary: Boolean, onClick: () -> Unit): TextView = TextView(activity).apply {
        text = label; textSize = 18f; typeface = Fonts.medium; gravity = Gravity.CENTER
        setPadding(kit.dp(18), 0, kit.dp(18), 0)
        setTextColor(if (primary) colOnAction else colText)
        background = stateRect(if (primary) colAccent else colButton, colPressed, 14f * d, if (primary) 0 else colBorder)
        setOnClickListener { onClick() }
    }

    private fun panelBg(radius: Float) = GradientDrawable().apply {
        setColor(colPanel); cornerRadius = radius; setStroke(strokePx(), colBorder)
    }

    private fun buttonBg(active: Boolean): StateListDrawable {
        val fill = if (active) colAccent else colPanel
        val press = if (active) ColorUtils.blendARGB(colAccent, 0xFF000000.toInt(), 0.2f) else colPressed
        val stroke = if (active) colAccent else colBorder
        return stateRect(fill, press, 26f * d, stroke)
    }

    private fun stateRect(normal: Int, pressed: Int, radius: Float, strokeCol: Int) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply {
            setColor(pressed); cornerRadius = radius
            if (strokeCol != 0) setStroke(strokePx(), strokeCol)
        })
        addState(intArrayOf(), GradientDrawable().apply {
            setColor(normal); cornerRadius = radius
            if (strokeCol != 0) setStroke(strokePx(), strokeCol)
        })
    }
}
