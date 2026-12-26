package app.mg4dash

import android.content.Intent
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.Soft
import app.mg4dash.ui.put
import app.mg4dash.ui.putImage
import app.mg4dash.ui.putTint

internal fun MainActivity.climateForm(size: HomeSlots.Size?) {
    val card = b.climateCard
    val dirRow = b.climDirRow
    val powerRow = b.climPower.parent as LinearLayout
    val tempRow = b.tempDown.parent as LinearLayout
    val fanRow = b.fanDown.parent as LinearLayout
    if (climateLines == null) climateLines = (0 until card.childCount).map { card.getChildAt(it).let { v -> v to v.layoutParams } }
    // Back to the card as built
    climateBand?.forEach { line -> line.removeAllViews(); card.removeView(line) }
    climateBand = null
    if ((0 until card.childCount).map { card.getChildAt(it) } != climateLines!!.map { it.first }) {
        // The band's own spaces go too
        card.removeAllViews()
        climateLines!!.forEach { (v, _) -> (v.parent as? android.view.ViewGroup)?.removeView(v) }
        climateLines!!.forEach { (v, lp) -> card.addView(v, lp) }
    }
    val quarter = size == HomeSlots.Size.QUARTER
    dirRow.visibility = if (quarter) View.GONE else View.VISIBLE
    b.chipEco.visibility = if (quarter || !CarBridge.ecoShown) View.GONE else View.VISIBLE
    // In a quarter, the heated seats are on the climate page ("More")
    if (CarBridge.heatingShown(this)) b.climHeader.visibility = if (size == HomeSlots.Size.HALF || size == null) View.VISIBLE else View.GONE
    val plus = climatePlus ?: TextView(this).apply {
        text = getString(R.string.big_more); gravity = Gravity.CENTER; isAllCaps = !Soft.on(context)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, b.chipAc.textSize); typeface = b.chipAc.typeface
        setTextColor(b.chipAc.textColors); background = b.chipAc.background.constantState?.newDrawable()?.mutate()
        letterSpacing = b.chipAc.letterSpacing
        setOnClickListener { startActivity(Intent(this@climateForm, ClimateActivity::class.java)) }
        powerRow.addView(this, LinearLayout.LayoutParams(b.chipAc.layoutParams as LinearLayout.LayoutParams))
        val side = (10 * resources.displayMetrics.density).toInt(); setPadding(side, 0, side, 0)   // a long word never touches the edges
        climatePlus = this; Soft.button(this)
        app.mg4dash.ui.FitText.together(listOf(b.chipAc, b.chipAuto, b.chipEco, this))
    }
    plus.visibility = if (quarter) View.VISIBLE else View.GONE
    // ECO and "More" took each other's place: one size again for those shown
    app.mg4dash.ui.FitText.refit(b.chipAc)
    if (size != HomeSlots.Size.BAND) return
    // A band: temperature and fan on the first line, the eight buttons on the second
    val spaces = climateLines!!.map { it.first }.filter { it is android.widget.Space }
    spaces.forEach { card.removeView(it) }
    listOf(tempRow, fanRow, dirRow, powerRow).forEach { card.removeView(it) }
    fun line(vararg parts: View, gap: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        parts.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, (v.layoutParams?.height ?: -2).let { if (it > 0) it else -2 }, 1f).apply { if (i > 0) leftMargin = gap }) }
    }
    val gap = dp(24)
    val top = line(tempRow, fanRow, gap = gap)
    val bottom = line(dirRow, powerRow, gap = dp(8))
    (dirRow.layoutParams as LinearLayout.LayoutParams).topMargin = 0
    (powerRow.layoutParams as LinearLayout.LayoutParams).topMargin = 0
    card.addView(android.widget.Space(this), LinearLayout.LayoutParams(-1, 0, 1f))
    card.addView(top, LinearLayout.LayoutParams(-1, -2))
    card.addView(android.widget.Space(this), LinearLayout.LayoutParams(-1, 0, 1f))
    card.addView(bottom, LinearLayout.LayoutParams(-1, -2))
    climateBand = listOf(top, bottom)
}

/** Bottom bar (#88): the climate card is shorter, its buttons were cut at the bottom. */
internal fun MainActivity.compactClimateCard(v: View) {
    val d = resources.displayMetrics.density
    (v.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
        if (lp.height == (68 * d).toInt()) lp.height = (60 * d).toInt()
        if (lp.height == (48 * d).toInt()) lp.height = (42 * d).toInt()
    }
    if (v is android.view.ViewGroup) for (i in 0 until v.childCount) compactClimateCard(v.getChildAt(i))
}

internal fun MainActivity.renderClimateFx(s: VehicleState) {
    // The chrono armed or measuring: its own animation only
    val shown = if (!prefs.climateFx || s.hvacOn != true || app.mg4dash.chrono.ChronoEngine.busy || app.mg4dash.chrono.ChronoScreen.showing) null
        else app.mg4dash.ui.ShortcutTiles.climate(this, s).takeIf { it.inverted && (it.level == 1 || it.level == 2) }
    // The set point as shown (with the calibration) against the outside (04/12)
    val set = app.mg4dash.climate.AirTone.setPoint(s.driverTemp); val out = s.outsideTemp?.takeIf { it > -60f && it < 70f }
    // Neutral air (#34: set point close to outside, or below it with the A/C off): no warm or cold effect
    homeAirTone = app.mg4dash.climate.AirTone.of(set, out, s.acOn, homeAirTone)
    val k = if (shown == null || set == null || out == null ||
        app.mg4dash.climate.AirTone.shown(homeAirTone!!, prefs.airNeutral) == app.mg4dash.climate.AirTone.NEUTRAL) 0f
        else app.mg4dash.ui.ClimateFx.intensity(set - out)
    if (k <= 0f && climateFx == null) return
    val fx = climateFx ?: app.mg4dash.ui.ClimateFx.Effect(resources.displayMetrics.density,
        app.mg4dash.ui.FadeOutline.radius(this),
        if (app.mg4dash.ui.Themes.isLight(this)) 1f else 0.75f).also { climateFx = it; b.climateCard.foreground = it }
    fx.set(shown?.level == 1, k)
}

/**
 * Heated seats and steering wheel (equipped versions): three buttons centred on the top line of the
 * climate widget, which no longer has a title. Seat: a touch = next level; wheel: on / off.
 */
internal fun MainActivity.buildHeating() {
    if (!CarBridge.heatingShown(this)) return
    val header = b.climHeader
    header.visibility = View.VISIBLE
    (header.getChildAt(0)).visibility = View.GONE   // titre
    header.gravity = Gravity.CENTER
    val d = resources.displayMetrics.density
    fun chip(icon: Int, mirror: Boolean, onClick: () -> Unit) = android.widget.FrameLayout(this).apply {
        // Soft: heating is lit in its own warm colour
        val soft = Soft.on(context)
        setBackgroundResource(if (soft) R.drawable.bg_chip_heat else R.drawable.bg_chip); isClickable = true; isFocusable = true
        addView(ImageView(this@buildHeating).apply {
            setImageResource(icon); isDuplicateParentStateEnabled = true; if (mirror) scaleX = -1f
            imageTintList = androidx.core.content.ContextCompat.getColorStateList(this@buildHeating, if (soft) R.color.chip_text_heat else R.color.chip_text)
        }, android.widget.FrameLayout.LayoutParams((36 * d).toInt(), (36 * d).toInt(), Gravity.CENTER))
        // Seat level (1 to 3), small, at the top right
        addView(TextView(this@buildHeating).apply {
            tag = "level"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); setTextColor(color(R.color.lit_icon))
            typeface = app.mg4dash.ui.Fonts.medium
        }, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { rightMargin = (8 * d).toInt() })
        setOnClickListener { onClick() }
    }
    // Only what the car has (a wheel without seats, seats without a wheel)
    val seats = CarBridge.seatsShown(this); val wheel = CarBridge.wheelShown(this)
    heatSeatL = if (seats) chip(R.drawable.ic_seat_heat_0, false) { CarBridge.stepSeatHeat(true) } else null
    heatWheel = if (wheel) chip(R.drawable.ic_wheel_heat, false) { CarBridge.toggleWheelHeat() } else null
    heatSeatR = if (seats) chip(R.drawable.ic_seat_heat_0, true) { CarBridge.stepSeatHeat(false) } else null
    listOfNotNull(heatSeatL, heatWheel, heatSeatR).forEachIndexed { i, v ->
        header.addView(v, LinearLayout.LayoutParams((96 * d).toInt(), (40 * d).toInt()).apply { if (i > 0) leftMargin = (10 * d).toInt() })
    }
}

internal fun MainActivity.renderHeating(s: VehicleState) {
    fun paint(v: android.widget.FrameLayout?, level: Int?, showLevel: Boolean) {
        v ?: return
        v.isSelected = (level ?: 0) > 0
        // Seat: 0 to 3 heat waves drawn above the seat according to the level
        if (showLevel) (v.getChildAt(0) as? ImageView)?.putImage(when (level) { 1 -> R.drawable.ic_seat_heat_1; 2 -> R.drawable.ic_seat_heat_2; 3 -> R.drawable.ic_seat_heat_3; else -> R.drawable.ic_seat_heat_0 })
    }
    paint(heatSeatL, s.seatHeatL, true); paint(heatSeatR, s.seatHeatR, true); paint(heatWheel, s.wheelHeat, false)
}

internal fun MainActivity.wireClimate() {
    buildHeating()
    b.climPower.setOnClickListener { CarBridge.togglePower() }
    // Long press: keep climate on, if enabled in the settings
    b.climPower.setOnLongClickListener { if (prefs.climateHoldEnabled) { app.mg4dash.climate.ClimateHoldPanel.show(this); true } else false }
    repeatOnHold(b.tempDown) { CarBridge.stepTemp(-1) }
    // Fan centred between the temperature − / + buttons and the air flow (#34): the
    // temperature row is taller than its buttons (large number + outside); the extra below the buttons
    // is added above the air flow for equal gaps from button to button
    (b.tempDown.parent as View).addOnLayoutChangeListener { row, _, top, _, bottom, _, _, _, _ ->
        // In a band (Grand affichage) the air flow is on its own line below: no extra
        val extra = if (climateBand != null) 0 else ((bottom - top - b.tempDown.height) / 2).coerceAtLeast(0)
        val lp = b.climDirRow.layoutParams as android.widget.LinearLayout.LayoutParams
        if (lp.topMargin != extra) row.post { lp.topMargin = extra; b.climDirRow.layoutParams = lp }
    }
    repeatOnHold(b.tempUp) { CarBridge.stepTemp(1) }
    // Fan: below speed 1 the climate stops; long press − = minimum, long press + = maximum
    b.fanDown.setOnClickListener {
        val s = CarBridge.state.value
        // Climate off: − does nothing (lowering the speed turned it back on, #34)
        if (s.hvacOn != true) return@setOnClickListener
        if (s.autoOn != true && (s.fanSpeed ?: 0) <= VehicleState.FAN_MIN) CarBridge.togglePower()
        else CarBridge.stepFan(-1)
    }
    b.fanUp.setOnClickListener { CarBridge.stepFan(1) }
    b.fanDown.setOnLongClickListener { if (CarBridge.state.value.hvacOn == true) CarBridge.stepFan(VehicleState.FAN_MIN - (CarBridge.state.value.fanSpeed ?: VehicleState.FAN_MIN)); true }
    b.fanUp.setOnLongClickListener {
        val cur = CarBridge.state.value.fanSpeed ?: VehicleState.FAN_MIN
        CarBridge.stepFan(VehicleState.FAN_MAX - cur); true
    }
    b.chipAuto.setOnClickListener { CarBridge.toggleAuto() }
    app.mg4dash.climate.AutoAirVolume.attach(this, b.chipAuto)
    app.mg4dash.climate.AcCycle.attach(b.chipAc)
    b.chipEco.setOnClickListener { CarBridge.toggleEco() }
    if (!CarBridge.ecoShown) b.chipEco.visibility = View.GONE
    b.chipRecirc.setOnClickListener { CarBridge.toggleRecirc() }
    // Air direction: windscreen, face and feet combine (at least one outlet stays active)
    listOf(b.chipFace to 0, b.chipFeet to 1, b.chipScreen to 2).forEach { (chip, i) ->
        chip.setOnClickListener {
            val parts = VehicleState.flowParts(CarBridge.state.value.fanDirection)?.copyOf() ?: booleanArrayOf(false, false, false)
            parts[i] = !parts[i]
            VehicleState.flowDirection(parts)?.let { CarBridge.setFanDirection(it) }
        }
    }
    // The whole temperature area between − and + (20/11: not only the number), its full height: a touch opens the
    // climate page, a long press the climate's settings (calibration of the displayed temperature)
    val tempZone = b.temp.parent as LinearLayout
    tempZone.minimumHeight = b.tempDown.layoutParams.height
    listOf<View>(tempZone, b.temp, b.climInside, b.climOutside).forEach { v ->
        v.setOnClickListener { startActivity(Intent(this, ClimateActivity::class.java)) }
        v.setOnLongClickListener { climateSettings(); true }
    }
    // The fan's icon and number below it too
    listOf<View>(b.fanIcon, b.fanValue).forEach { it.setOnLongClickListener { climateSettings(); true } }
}

/** Press = one step; hold = repeat every 350 ms. */
internal fun MainActivity.repeatOnHold(view: View, action: () -> Unit) {
    val repeat = object : Runnable {
        override fun run() { action(); handler.postDelayed(this, 350) }
    }
    view.setOnTouchListener { v, ev ->
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> { v.isPressed = true; action(); handler.postDelayed(repeat, 500) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; handler.removeCallbacks(repeat) }
        }
        true
    }
}

internal fun MainActivity.renderClimate(s: VehicleState) {
    renderHeating(s)
    val on = s.hvacOn == true
    val known = s.connected && s.hvacOn != null
    b.climPower.isSelected = on
    b.climPower.putTint(color(if (on) R.color.lit_icon else R.color.idle_icon))
    b.temp.put(if (on || s.driverTemp != null) VehicleState.tempLabel(s.driverTemp) else getString(R.string.no_data))
    b.temp.setTextColor(color(if (on) R.color.text_value else R.color.text_disabled))
    renderClimateFx(s)
    // The temperature inside, if a source was chosen for it (#251): a line of its own where the card has the height,
    // else before the outside one, both in short words
    val inside = insideText.takeIf { !s.calibrating }
    val joined = inside != null && !insideOwnLine()
    b.climInside.visibility = if (inside != null && !joined) View.VISIBLE else View.GONE
    b.climInside.put(inside?.let { getString(R.string.cl_inside, it) })
    b.climOutside.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (joined) 22f else 24f)
    val dot = if (joined) " · " else "  ·  "
    // With the outside temperature, the mode as the shortcut tile shows it: heating or cooling (#122)
    val mode = if (s.calibrating) null else app.mg4dash.ui.ShortcutTiles.climateMode(this, s)
    val outsideText = when {
        s.calibrating -> getString(R.string.cl_calibrating)
        joined -> listOfNotNull(getString(R.string.cl_in, inside), s.outsideTemp?.let { getString(R.string.cl_out, "${Math.round(it)}°") }).joinToString(dot)
        else -> s.outsideTemp?.let { getString(R.string.cl_outside, Math.round(it)) } ?: ""
    }
    b.climOutside.put(if (mode == null) outsideText else android.text.TextUtils.concat(outsideText, if (outsideText.isEmpty()) "" else dot,
        app.mg4dash.ui.ShortcutTiles.modeText(this, mode, b.climOutside.currentTextColor, b.climOutside.textSize.toInt())))
    // In AUTO mode the car reports a meaningless speed (often the maximum):
    // show "AUTO" and a greyed gauge rather than a misleading level.
    val auto = on && s.autoOn == true
    // Neutral air shown (the option, or close to outside): the fan bar in its colour, not blue (05/12)
    val shownTone = homeAirTone?.let { app.mg4dash.climate.AirTone.shown(it, prefs.airNeutral) }
        ?: app.mg4dash.climate.AirTone.NEUTRAL.takeIf { prefs.airNeutral }
    val neutralAir = app.mg4dash.climate.AirTone.fanBarNeutral(shownTone)
    val neutralColour = app.mg4dash.showroom.AirFlow.colour(app.mg4dash.climate.AirTone.NEUTRAL, app.mg4dash.ui.Themes.isLight(this))
    b.fanGauge.onColor = when {
        auto -> color(R.color.text_disabled)
        neutralAir -> neutralColour
        else -> color(R.color.fan)
    }
    // The spinning fan beside it too (05/12)
    b.fanIcon.imageTintList = android.content.res.ColorStateList.valueOf(if (neutralAir) neutralColour else color(R.color.fan_icon))
    b.fanGauge.value = if (on && !auto) (s.fanSpeed ?: 0) else 0
    spinFan(on && (auto || (s.fanSpeed ?: 0) > 0))
    // In AUTO the gauge gives way to "AUTO · flow" centred between the fan and the + (#34): "AUTO"
    // next to an empty gauge touched the + on the car
    b.fanGauge.visibility = if (auto) View.GONE else View.VISIBLE
    // AUTO: "fan AUTO · flow" grouped and centred between − and + (#34, idea from mquiambao00)
    b.fanSpaceL.visibility = if (auto) View.VISIBLE else View.GONE
    b.fanSpaceR.visibility = if (auto) View.VISIBLE else View.GONE
    (b.fanIcon.layoutParams as android.widget.LinearLayout.LayoutParams).let { lp ->
        val m = ((if (auto) 0 else 20) * resources.displayMetrics.density).toInt()
        if (lp.leftMargin != m) { lp.leftMargin = m; b.fanIcon.layoutParams = lp }
    }
    (b.fanValue.layoutParams as android.widget.LinearLayout.LayoutParams).let { lp ->
        val w = if (auto) android.widget.LinearLayout.LayoutParams.WRAP_CONTENT else (48 * resources.displayMetrics.density).toInt()
        val ml = ((if (auto) 10 else 0) * resources.displayMetrics.density).toInt()
        if (lp.width != w || lp.leftMargin != ml) { lp.width = w; lp.leftMargin = ml; b.fanValue.layoutParams = lp }
    }
    b.fanValue.gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
    // Automatic text size unusable with a free width: off in AUTO
    androidx.core.widget.TextViewCompat.setAutoSizeTextTypeWithDefaults(b.fanValue,
        if (auto) androidx.core.widget.TextViewCompat.AUTO_SIZE_TEXT_TYPE_NONE else androidx.core.widget.TextViewCompat.AUTO_SIZE_TEXT_TYPE_UNIFORM)
    b.fanValue.put(when {
        !on -> "0"   // like the empty gauge (#34)
        auto -> listOfNotNull(getString(R.string.chip_auto), s.autoAirVolume?.let { getString(listOf(R.string.cl_level_high, R.string.cl_level_medium, R.string.cl_level_low)[it.coerceIn(0, 2)]) })
            .joinToString("  ·  ")
        else -> s.fanSpeed?.toString() ?: "—"
    })
    b.fanValue.setTextColor(color(if (auto) R.color.fan else if (on) R.color.text_value else R.color.text_disabled))
    b.fanValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (auto) 20f else if (!on) 16f else 20f)
    b.chipAuto.isSelected = s.autoOn == true
    // AUTO flow shows on the fan line: no more bars in the button (#34)
    getString(R.string.chip_auto).let { w -> if (b.chipAuto.text.toString() != w) b.chipAuto.text = w }
    b.chipAc.isSelected = s.acOn == true
    app.mg4dash.climate.AcCycle.paint(b.chipAc)
    // Recirculation: 0 = recirculated, 1 = outside, 2 = auto (the car chooses; real state read separately if it exists)
    val autoRecirc = s.recirc == 2
    val inner = if (autoRecirc) actualRecirc else s.recirc == 0
    b.chipRecirc.isSelected = autoRecirc   // highlighted only in auto mode; no blinking during the change
    b.chipRecircIcon.putImage(if (inner == true) R.drawable.ic_air_recirc else R.drawable.ic_air_outside)
    b.chipRecircAuto.visibility = if (autoRecirc) View.VISIBLE else View.GONE
    // Air direction; in AUTO mode the car chooses it
    b.chipEco.isSelected = s.ecoOn == true
    val parts = VehicleState.flowParts(s.fanDirection)
    // Climate off: the car keeps the last direction, but nothing blows (#34)
    b.chipFace.isSelected = on && parts?.get(0) == true
    b.chipFeet.isSelected = on && parts?.get(1) == true
    b.chipScreen.isSelected = on && parts?.get(2) == true
    listOf(b.tempDown, b.tempUp, b.fanDown, b.fanUp, b.chipAuto, b.chipAc, b.chipEco, b.chipRecirc,
        b.chipFace, b.chipFeet, b.chipScreen, b.climPower)
        .forEach { it.isEnabled = known }
    b.climateCard.alpha = if (known) 1f else 0.6f
}
