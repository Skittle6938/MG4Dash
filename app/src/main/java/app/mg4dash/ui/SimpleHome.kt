package app.mg4dash.ui

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.media.MediaHub
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.Apps
import app.mg4dash.system.Prefs
import app.mg4dash.weather.WeatherRepo
import kotlinx.coroutines.launch

/**
 * Simple home: three panes (climate, battery, media) and a strip with two
 * configurable shortcuts and today's weather. Few buttons, large texts.
 * The shortcuts use slots 100 and 101 of [Shortcuts].
 */
class SimpleHome(private val a: AppCompatActivity) {
    private val kit = Kit(a)
    private val prefs = Prefs(a)
    private val handler = Handler(Looper.getMainLooper())

    val root: LinearLayout = kit.column()

    private lateinit var power: ImageButton
    private lateinit var temp: TextView
    private lateinit var outside: TextView
    private lateinit var fanValue: TextView
    private lateinit var climateCard: LinearLayout

    private lateinit var battery: TextView
    private lateinit var range: TextView
    private lateinit var chargeState: TextView
    private lateinit var chargeAction: TextView
    private lateinit var gauge: SocBar

    private lateinit var mediaSource: TextView
    private lateinit var mediaTitle: TextView
    private lateinit var mediaArtist: TextView
    private lateinit var mediaArt: ImageView
    private lateinit var mediaPlay: ImageButton

    private lateinit var weatherIcon: ImageView
    private lateinit var weatherTemp: TextView
    private lateinit var weatherLabel: TextView
    private lateinit var weatherPlace: TextView

    private val shortcutHolders = arrayOf(kit.column(), kit.column())

    init {
        root.setBackgroundResource(R.drawable.bg_root)
        root.setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(12))

        val top = kit.row().apply { isBaselineAligned = false }
        top.addView(buildClimate(), kit.lp(0, -1, 1f, r = 6))
        top.addView(buildBattery(), kit.lp(0, -1, 1f, l = 6, r = 6))
        val media = buildMedia()
        top.addView(media, kit.lp(0, -1, 1f, l = 6))
        // Vertical swipe on the music card: next / previous source (like the other homes)
        SwipeBox.wrap(media, vertical = true, horizontal = false) { MediaHub.cycleSource(it) }
            .onHorizontal = { if (it > 0) MediaHub.next() else MediaHub.previous() }
        root.addView(top, kit.lp(-1, 0, 62f))

        val band = kit.row().apply { isBaselineAligned = false }
        band.addView(shortcutTile(0), kit.lp(0, -1, 1f, r = 6))
        band.addView(shortcutTile(1), kit.lp(0, -1, 1f, l = 6, r = 6))
        band.addView(buildWeather(), kit.lp(0, -1, 2f, l = 6))
        root.addView(band, kit.lp(-1, 0, 25f, t = 12))

        val dock = LinearLayout(a)
        root.addView(dock, kit.lp(-1, kit.dp(96), t = 12))
        Dock.mount(a, root, dock, Dock.Page.HOME, simple = true)
    }

    fun start() {
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { CarBridge.state.collect { renderClimate(it); renderBattery(it) } }
                launch { MediaHub.now.collect { renderMedia(it) } }
                launch { mediaLyrics?.follow() }
                launch { WeatherRepo.shown.collect { renderWeather(it, CarBridge.state.value) } }
            }
        }
    }

    fun onResume() {
        renderShortcuts()
    }

    // ── Construction ──

    private fun big(text: String, sp: Float, light: Boolean = false, color: Int = R.color.text_value): TextView =
        kit.text(text, sp, color, light)

    private val hideTitles get() = app.mg4dash.system.Prefs(a).hideTitles

    private fun title(text: String) = kit.title(text).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f) }

    private fun buildClimate(): LinearLayout {
        climateCard = kit.panel().apply { setTag(R.id.card_warm, true) }
        // Title only; top left corner free for the fog light button (except vertical bar)
        val head = kit.row()
        head.addView(title(a.getString(R.string.title_climate)), kit.lp(0, -2, 1f, l = if (Dock.vertical(a)) 0 else Kit.fogSafeDp(a) - 20))
        climateCard.addView(head, kit.lp(-1, kit.dp(40)))
        if (hideTitles) head.visibility = if (Dock.vertical(a)) View.GONE else View.INVISIBLE
        // Heated seats and wheel (equipped versions): three centred buttons instead of the title
        if (CarBridge.heatingShown(a)) {
            head.visibility = View.VISIBLE; head.getChildAt(0).visibility = View.GONE; head.gravity = Gravity.CENTER
            fun chip(icon: Int, mirror: Boolean, onClick: () -> Unit) = iconChip(icon, heat = Soft.on(a), onClick = onClick).apply {
                if (mirror) getChildAt(0).scaleX = -1f
                addView(TextView(a).apply { tag = "level"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); setTextColor(kit.color(R.color.lit_icon)) },
                    android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { rightMargin = kit.dp(8) })
            }
            // Only what the car has
            val seats = CarBridge.seatsShown(a); val wheel = CarBridge.wheelShown(a)
            heatSeatL = if (seats) chip(R.drawable.ic_seat_heat_0, false) { CarBridge.stepSeatHeat(true) } else null
            heatWheel = if (wheel) chip(R.drawable.ic_wheel_heat, false) { CarBridge.toggleWheelHeat() } else null
            heatSeatR = if (seats) chip(R.drawable.ic_seat_heat_0, true) { CarBridge.stepSeatHeat(false) } else null
            listOfNotNull(heatSeatL, heatWheel, heatSeatR).forEachIndexed { i, v -> head.addView(v, kit.lp(kit.dp(96), kit.dp(40), l = if (i > 0) 10 else 0)) }
        }

        // Temperature, with the outside temperature small below
        val tRow = kit.row().apply { gravity = Gravity.CENTER }
        tRow.addView(holdButton(R.drawable.ic_minus, 84, R.color.accent_cold) { CarBridge.stepTemp(-1) })
        val tBox = kit.column().apply { gravity = Gravity.CENTER }
        temp = big("—", 90f, light = true).apply { gravity = Gravity.CENTER; includeFontPadding = false }
        outside = kit.text("", 22f, R.color.text_sub).apply { gravity = Gravity.CENTER; includeFontPadding = false }
        tBox.addView(temp); tBox.addView(outside)
        tRow.addView(tBox, kit.lp(0, -2, 1f))
        tRow.addView(holdButton(R.drawable.ic_plus, 84, R.color.accent_heat) { CarBridge.stepTemp(1) })
        climateCard.addView(tRow, kit.lp(-1, 0, 1f))

        // Fan: same buttons as temperature; below 1 = off, long press − = minimum, + = maximum
        val fRow = kit.row().apply { gravity = Gravity.CENTER }
        fRow.addView(kit.roundButton(R.drawable.ic_minus, 84) {
            val s = CarBridge.state.value
            if (s.hvacOn == true && s.autoOn != true && (s.fanSpeed ?: 0) <= VehicleState.FAN_MIN) CarBridge.togglePower() else CarBridge.stepFan(-1)
        }.apply { setOnLongClickListener { CarBridge.stepFan(VehicleState.FAN_MIN - (CarBridge.state.value.fanSpeed ?: VehicleState.FAN_MIN)); true } })
        val fanBox = kit.column().apply { gravity = Gravity.CENTER }
        fanBox.addView(kit.text(a.getString(R.string.cl_fan), 18f, R.color.text_title).apply { gravity = Gravity.CENTER })
        fanValue = big("—", 34f).apply { gravity = Gravity.CENTER }
        fanBox.addView(fanValue)
        fRow.addView(fanBox, kit.lp(0, -2, 1f))
        fRow.addView(kit.roundButton(R.drawable.ic_plus, 84) { CarBridge.stepFan(1) }.apply {
            setOnLongClickListener { CarBridge.stepFan(VehicleState.FAN_MAX - (CarBridge.state.value.fanSpeed ?: VehicleState.FAN_MIN)); true }
        })
        climateCard.addView(fRow, kit.lp(-1, -2, t = 4))

        // Bascules : marche, A/C, AUTO, ECO / pare-brise, visage, pieds, recyclage
        val r1 = kit.row()
        power = ImageButton(a).apply {
            setImageResource(R.drawable.ic_power); setBackgroundResource(R.drawable.bg_chip)
            scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(kit.dp(12), kit.dp(12), kit.dp(12), kit.dp(12))
            setOnClickListener { CarBridge.togglePower() }
            setOnLongClickListener { if (app.mg4dash.system.Prefs(context).climateHoldEnabled) { app.mg4dash.climate.ClimateHoldPanel.show(context as android.app.Activity); true } else false }
        }
        chipAc = kit.toggleTile(a.getString(R.string.chip_ac)) { CarBridge.toggleAc() }
        app.mg4dash.climate.AcCycle.attach(chipAc)
        chipAuto = kit.toggleTile(a.getString(R.string.chip_auto)) { CarBridge.toggleAuto() }
        chipEco = kit.toggleTile("ECO") { CarBridge.toggleEco() }
        listOf(chipAc, chipAuto, chipEco).forEach { Soft.button(it) }
        listOf<View>(power, chipAc, chipAuto, chipEco).forEachIndexed { i, v -> r1.addView(v, kit.lp(0, kit.dp(48), 1f, l = if (i > 0) 8 else 0)) }
        val r2 = kit.row()
        chipScreen = iconChip(R.drawable.ic_flow_screen) { toggleFlow(2) }
        chipFace = iconChip(R.drawable.ic_flow_face) { toggleFlow(0) }
        chipFeet = iconChip(R.drawable.ic_flow_feet) { toggleFlow(1) }
        chipRecirc = iconChip(R.drawable.ic_air_outside) { CarBridge.toggleRecirc() }
        recircAuto = TextView(a).apply {
            text = "A"; setTextColor(Soft.onLit(a, kit.color(R.color.accent_action))); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); visibility = View.GONE
        }
        chipRecirc.addView(recircAuto, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { rightMargin = kit.dp(8) })
        listOf<View>(chipScreen, chipFace, chipFeet, chipRecirc).forEachIndexed { i, v -> r2.addView(v, kit.lp(0, kit.dp(48), 1f, l = if (i > 0) 8 else 0)) }
        // Air outlets at the top, on / A/C / AUTO / ECO below (#34)
        climateCard.addView(r2, kit.lp(-1, -2, t = 10))
        climateCard.addView(r1, kit.lp(-1, -2, t = 8))

        temp.setOnClickListener { a.startActivity(Intent(a, ClimateActivity::class.java)) }
        temp.setOnLongClickListener { TempCalibration.show(a) { renderClimate(CarBridge.state.value) }; true }
        return climateCard
    }

    private lateinit var chipAc: TextView
    private lateinit var chipAuto: TextView
    private lateinit var chipEco: TextView
    private lateinit var chipScreen: android.widget.FrameLayout
    private lateinit var chipFace: android.widget.FrameLayout
    private lateinit var chipFeet: android.widget.FrameLayout
    private lateinit var chipRecirc: android.widget.FrameLayout
    private lateinit var recircAuto: TextView

    /** Icon toggle (same background as other toggles; the icon follows the selected state). */
    private fun iconChip(icon: Int, heat: Boolean = false, onClick: () -> Unit) = android.widget.FrameLayout(a).apply {
        setBackgroundResource(if (heat) R.drawable.bg_chip_heat else R.drawable.bg_chip); isClickable = true; isFocusable = true
        addView(ImageView(a).apply {
            setImageResource(icon); isDuplicateParentStateEnabled = true
            imageTintList = androidx.core.content.ContextCompat.getColorStateList(a, if (heat) R.color.chip_text_heat else R.color.chip_text)
        }, android.widget.FrameLayout.LayoutParams(kit.dp(36), kit.dp(36), Gravity.CENTER))
        setOnClickListener { onClick() }
    }

    /** Windscreen, face and feet combine; at least one outlet stays active. */
    private fun toggleFlow(i: Int) {
        val parts = VehicleState.flowParts(CarBridge.state.value.fanDirection)?.copyOf() ?: booleanArrayOf(false, false, false)
        parts[i] = !parts[i]
        VehicleState.flowDirection(parts)?.let { CarBridge.setFanDirection(it) }
    }

    private fun buildBattery(): LinearLayout {
        val p = kit.panel()
        val head = kit.row()
        head.addView(title(a.getString(R.string.title_battery)).apply { if (hideTitles) visibility = View.INVISIBLE }, kit.lp(0, -2, 1f))
        p.addView(head, kit.lp(-1, kit.dp(64)))
        battery = big("— %", 116f, light = true).apply { gravity = Gravity.CENTER }
        p.addView(battery, kit.lp(-1, 0, 1f))
        range = big("— km", 44f).apply { gravity = Gravity.CENTER }
        p.addView(range, kit.lp(-1, -2, t = 6))
        gauge = SocBar(a).apply { currentBubble = false }   // the large % is just above
        p.addView(gauge, kit.lp(-1, kit.dp(28), t = 2))
        chargeState = kit.text("", 22f, R.color.accent_energy).apply { gravity = Gravity.CENTER }
        p.addView(chargeState, kit.lp(-1, -2, t = 10))
        chargeAction = kit.toggleTile(a.getString(R.string.charge_btn)) { onChargeAction() }.apply { textSize = 24f; Soft.button(this) }
        p.addView(chargeAction, kit.lp(-1, kit.dp(72), t = 10))
        // No Energy page on a tap, as on the other layouts: the bar has its button
        return p
    }

    private var mediaStyle: MediaStyle? = null
    /** The media card's lyrics button (an option). */
    internal var mediaLyrics: app.mg4dash.cards.MediaLyrics? = null; private set

    private fun buildMedia(): LinearLayout {
        val p = kit.panel()
        // Active source at the top left ("Radio ▾"): a touch opens the list of sources
        mediaSource = title(a.getString(R.string.title_media)).apply { SourceMenu.attach(a, this) }
        // Source chips: they switch the displayed source (without opening the app)
        val head = kit.row()
        head.addView(mediaSource, kit.lp(0, -2, 1f))
        p.addView(head, kit.lp(-1, kit.dp(52)))

        val info = kit.row().apply { isClickable = true; isFocusable = true }
        val frame = RoundedFrame(a)
        mediaArt = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.setBackgroundResource(R.drawable.bg_art)
        frame.addView(mediaArt, android.widget.FrameLayout.LayoutParams(-1, -1))
        info.addView(frame, kit.lp(kit.dp(220), kit.dp(220)))
        val texts = kit.column()
        mediaTitle = big("", 34f).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }
        mediaArtist = kit.text("", 26f, R.color.text_sub).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        texts.addView(mediaTitle)
        texts.addView(mediaArtist, kit.lp(-1, -2, t = 6))
        info.addView(texts, kit.lp(0, -2, 1f, l = 16))
        info.setOnClickListener {
            if (MediaHub.openCarPlayNowPlaying() || MediaHub.openServiceMediaApp()) return@setOnClickListener
            // The simple home has no web card nor its window: nothing for the web app (#36), never the radio instead
            when (val t = MediaHub.tapTarget()) {
                is MediaHub.Tap.Open -> Apps.open(a, t.cn, "Media")
                MediaHub.Tap.Radio -> Apps.open(a, Apps.RADIO, "Radio")
                MediaHub.Tap.Web, MediaHub.Tap.Nothing -> app.mg4dash.system.Log.i("Media", "media card touched: nothing to open for this source")
            }
        }
        p.addView(info, kit.lp(-1, 0, 1f, t = 8))

        val controls = kit.row().apply { gravity = Gravity.CENTER }
        val prev = kit.roundButton(R.drawable.ic_prev, 76) { MediaHub.previous() }
        controls.addView(prev)
        mediaPlay = ImageButton(a).apply {
            setBackgroundResource(R.drawable.bg_play); setImageResource(R.drawable.ic_play)
            scaleType = ImageView.ScaleType.FIT_CENTER; setColorFilter(kit.color(R.color.on_action))
            val pad = kit.dp(22); setPadding(pad, pad, pad, pad)
            setOnClickListener { MediaHub.playPause() }
            setOnLongClickListener { a.startActivity(android.content.Intent(a, app.mg4dash.pages.SoundActivity::class.java)); true }
        }
        controls.addView(mediaPlay, kit.lp(kit.dp(96), kit.dp(96), l = 24, r = 24))
        val next = kit.roundButton(R.drawable.ic_next, 76) { MediaHub.next() }
        controls.addView(next)
        p.addView(controls, kit.lp(-1, -2, t = 8))
        // Immersive player as on full home
        mediaStyle = MediaStyle.immersive(a, p, head, info, mediaTitle, mediaArtist, prev, mediaPlay, next)
        mediaLyrics = mediaStyle?.let { app.mg4dash.cards.MediaLyrics(a, it) }
        // Its options on a long press, as on the other homes
        listOf(p, info).forEach { v -> v.setOnLongClickListener { (a as? app.mg4dash.MainActivity)?.mediaOptions(); true } }
        return p
    }

    private fun buildWeather(): LinearLayout {
        val p = kit.panel().apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(kit.dp(24), kit.dp(10), kit.dp(24), kit.dp(10))
        }
        weatherIcon = ImageView(a)
        p.addView(weatherIcon, LinearLayout.LayoutParams(kit.dp(76), kit.dp(76)))
        weatherTemp = big("—", 64f, light = true)
        p.addView(weatherTemp, kit.lp(-2, -2, l = 16))
        val col = kit.column()
        weatherLabel = big("", 28f)
        weatherPlace = kit.text("", 22f, R.color.text_sub)
        col.addView(weatherLabel); col.addView(weatherPlace, kit.lp(-1, -2, t = 4))
        p.addView(col, kit.lp(0, -2, 1f, l = 20))
        // Time on the right, to the minute (this style's reduced bar: no other clock)
        val clock = big("", 48f, light = true)
        p.addView(clock, kit.lp(-2, -2, l = 16))
        clock.post(object : Runnable {
            override fun run() {
                if (!clock.isAttachedToWindow) return
                clock.text = app.mg4dash.system.Clock.hm(a)
                clock.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L)
            }
        })
        p.setOnClickListener { WeatherRepo.refreshNow(a) }
        return p
    }

    /** Shortcut tile: app or Home Assistant action; empty slot = "+". */
    private fun shortcutTile(n: Int): LinearLayout {
        val slot = 100 + n
        val tile = shortcutHolders[n]
        tile.setBackgroundResource(R.drawable.bg_panel)
        tile.gravity = Gravity.CENTER
        tile.elevation = kit.dp(6).toFloat()
        tile.isClickable = true; tile.isFocusable = true
        tile.tag = slot
        return tile
    }

    private fun renderShortcuts() {
        shortcutHolders.forEachIndexed { n, tile ->
            val slot = 100 + n
            val s = Shortcuts.get(prefs, slot)
            tile.removeAllViews()
            val icon = ImageView(a)
            val label = kit.text("", 24f, R.color.text_value).apply { gravity = Gravity.CENTER }
            val state = kit.text("", 19f, R.color.text_sub).apply { gravity = Gravity.CENTER; maxLines = 1; visibility = android.view.View.INVISIBLE }
            when (s) {
                Shortcuts.Slot.Empty -> {
                    icon.setImageResource(R.drawable.ic_plus); icon.setColorFilter(kit.color(R.color.text_title))
                }
                is Shortcuts.Slot.App -> {
                    val d = Shortcuts.appIcon(a, s.component)
                    if (d != null) icon.setImageDrawable(d) else { icon.setImageResource(R.drawable.ic_apps); icon.setColorFilter(kit.color(R.color.text_sub)) }
                    label.text = Shortcuts.appLabel(a, s.component)
                }
                is Shortcuts.Slot.Ha -> {
                    label.text = s.label
                    Shortcuts.bindHaState(a, prefs, slot, s, icon, state)
                }
                Shortcuts.Slot.Adb -> {
                    icon.setImageResource(R.drawable.ic_sc_adb); icon.setColorFilter(kit.color(R.color.text_value))
                    label.text = a.getString(R.string.sc_adb)
                    Shortcuts.showAdb(a, state, null)
                }
            }
            tile.addView(icon, LinearLayout.LayoutParams(kit.dp(64), kit.dp(64)))
            if (label.text.isNotEmpty()) tile.addView(label, kit.lp(-2, -2, t = 4))
            // Kept on every tile (#97): the tiles stay level
            tile.addView(state, kit.lp(-2, -2))
            tile.setOnClickListener {
                when (s) {
                    Shortcuts.Slot.Empty -> Shortcuts.edit(a, slot) { renderShortcuts() }
                    is Shortcuts.Slot.App -> Shortcuts.launch(a, s.component)
                    is Shortcuts.Slot.Ha -> Shortcuts.runHa(a, s)
                    Shortcuts.Slot.Adb -> ShortcutTiles.act(a, ShortcutTiles.Tile.ADB, Shortcuts.adbShown(a))?.let { Shortcuts.showAdb(a, state, it) }
                }
            }
            tile.setOnLongClickListener { Shortcuts.edit(a, slot) { renderShortcuts() }; true }
        }
    }

    /** Press = one step; hold = repeat. */
    private fun holdButton(icon: Int, sizeDp: Int, tint: Int, action: () -> Unit): ImageButton =
        kit.roundButton(icon, sizeDp, tint) {}.apply {
            val repeat = object : Runnable { override fun run() { action(); handler.postDelayed(this, 350) } }
            setOnClickListener(null)
            setOnTouchListener { v, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> { v.isPressed = true; action(); handler.postDelayed(repeat, 500) }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; handler.removeCallbacks(repeat) }
                }
                true
            }
        }

    // ── Rendu ──

    private var heatSeatL: android.widget.FrameLayout? = null
    private var heatSeatR: android.widget.FrameLayout? = null
    private var heatWheel: android.widget.FrameLayout? = null

    private fun renderClimate(s: VehicleState) {
        fun paint(v: android.widget.FrameLayout?, level: Int?, showLevel: Boolean) {
            v ?: return
            v.isSelected = (level ?: 0) > 0
            // Seat: 0 to 3 heat waves drawn above the seat according to the level
            if (showLevel) (v.getChildAt(0) as? ImageView)?.setImageResource(when (level) { 1 -> R.drawable.ic_seat_heat_1; 2 -> R.drawable.ic_seat_heat_2; 3 -> R.drawable.ic_seat_heat_3; else -> R.drawable.ic_seat_heat_0 })
        }
        paint(heatSeatL, s.seatHeatL, true); paint(heatSeatR, s.seatHeatR, true); paint(heatWheel, s.wheelHeat, false)
        val on = s.hvacOn == true
        val known = s.connected && s.hvacOn != null
        power.setColorFilter(if (on) Soft.onLit(a, kit.color(R.color.accent_action)) else kit.color(R.color.text_sub))
        temp.text = if (on || s.driverTemp != null) VehicleState.tempLabel(s.driverTemp) else a.getString(R.string.no_data)
        temp.setTextColor(kit.color(if (on) R.color.text_value else R.color.text_disabled))
        outside.text = s.outsideTemp?.let { a.getString(R.string.cl_outside, Math.round(it)) } ?: ""
        power.isSelected = on
        chipAc.isSelected = s.acOn == true
        app.mg4dash.climate.AcCycle.paint(chipAc)
        chipAuto.isSelected = s.autoOn == true
        chipEco.isSelected = s.ecoOn == true
        val parts = VehicleState.flowParts(s.fanDirection)
        chipFace.isSelected = on && parts?.get(0) == true
        chipFeet.isSelected = on && parts?.get(1) == true
        chipScreen.isSelected = on && parts?.get(2) == true
        chipRecirc.isSelected = s.recirc == 2
        (chipRecirc.getChildAt(0) as ImageView).setImageResource(if (s.recirc == 0) R.drawable.ic_air_recirc else R.drawable.ic_air_outside)
        recircAuto.visibility = if (s.recirc == 2) View.VISIBLE else View.GONE
        listOf<View>(power, chipAc, chipAuto, chipEco, chipScreen, chipFace, chipFeet, chipRecirc).forEach { it.isEnabled = known }
        val auto = on && s.autoOn == true
        fanValue.text = when { !on -> "0"; auto -> a.getString(R.string.chip_auto); else -> s.fanSpeed?.toString() ?: "—" }
        fanValue.setTextColor(kit.color(if (auto) R.color.fan else if (on) R.color.text_value else R.color.text_disabled))
        climateCard.alpha = if (known) 1f else 0.6f
    }

    private fun renderBattery(s: VehicleState) {
        val pct = app.mg4dash.system.TrueSocStore.shownPercent(s)
        battery.text = VehicleState.socLabel(s) ?: "— %"
        battery.setTextColor(kit.color(R.color.text_value))
        gauge.soc = pct?.toFloat() ?: 0f
        gauge.tripStart = app.mg4dash.system.TrueSocStore.tripStart()
        gauge.charging = VehicleState.isCharging(s.chargeStatus)
        range.text = s.rangeKm?.let { app.mg4dash.system.Units.distText(a, it.toFloat()) } ?: "— ${app.mg4dash.system.Units.distUnit(a)}"
        val remain = s.chargeRemainMin
        val discharge = VehicleState.isDischargeMode(s.chargeStatus)
        chargeState.text = when {
            !VehicleState.isPlugged(s.chargeStatus) -> ""
            VehicleState.isCharging(s.chargeStatus) && remain != null && remain in 1..2000 ->
                a.getString(R.string.charging_eta, remain / 60, remain % 60)
            else -> VehicleState.chargeStatusLabel(s.chargeStatus)
        }
        chargeState.setTextColor(kit.color(if (discharge) R.color.accent_heat else R.color.accent_energy))
        // The button only appears with the cable plugged in
        val plugged = VehicleState.isPlugged(s.chargeStatus)
        chargeAction.visibility = if (plugged && CarBridge.chargeControl) View.VISIBLE else View.GONE
        chargeAction.isSelected = if (discharge) VehicleState.isDischarging(s) else s.chargeCtrl == 1
        chargeAction.text = when {
            discharge -> a.getString(if (VehicleState.isDischarging(s)) R.string.v2l_stop else R.string.v2l_start)
            s.chargeCtrl == 1 -> a.getString(R.string.stop_btn)
            else -> a.getString(R.string.charge_btn)
        }
    }

    private fun onChargeAction() {
        val s = CarBridge.state.value
        if (!VehicleState.isPlugged(s.chargeStatus)) return
        when {
            VehicleState.isDischargeMode(s.chargeStatus) -> if (VehicleState.isDischarging(s)) CarBridge.stopV2L() else CarBridge.startV2L()
            s.chargeCtrl == 1 -> CarBridge.stopCharge()
            else -> CarBridge.startCharge()
        }
    }

    internal fun renderMedia(m: MediaHub.NowPlaying) {
        if (!m.available) {
            mediaSource.text = a.getString(R.string.title_media) + "  ▾"
            mediaTitle.text = a.getString(R.string.no_media)
            mediaArtist.text = ""
        } else {
            mediaSource.text = m.source.ifEmpty { a.getString(R.string.title_media) } + "  ▾"
            mediaTitle.text = m.title.ifEmpty { m.source }
            mediaArtist.text = listOf(m.artist, m.album, m.radioText).filter { it.isNotBlank() }.joinToString(" · ")
        }
        val art = m.art.takeUnless { prefs.mediaHideArt }   // the media card's option (#36)
        mediaArt.setImageBitmap(art)
        mediaStyle?.update(art, m.packageName == "com.saicmotor.radio", m.artLogo)
        mediaPlay.setImageResource(if (m.playing) R.drawable.ic_pause else R.drawable.ic_play)
        mediaPlay.isEnabled = m.available
    }

    private fun renderWeather(w: WeatherRepo.Weather?, s: VehicleState) {
        if (w == null) {
            weatherIcon.setImageResource(R.drawable.ic_cloud)
            weatherIcon.setColorFilter(kit.color(R.color.text_sub))
            weatherTemp.text = s.outsideTemp?.let { "${Math.round(it)}°" } ?: "—"
            weatherLabel.text = a.getString(R.string.weather_pending)
            weatherPlace.text = ""
            return
        }
        weatherIcon.setImageResource(WeatherRepo.icon(w.code))
        weatherIcon.setColorFilter(kit.color(WeatherRepo.iconColor(w.code)))
        weatherTemp.text = "${w.tempC}°"
        weatherLabel.text = WeatherRepo.label(w.code)
        weatherPlace.text = w.place
    }
}
