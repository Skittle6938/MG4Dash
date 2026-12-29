package app.mg4dash.pages

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.appcompat.content.res.AppCompatResources
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.AcCycle
import app.mg4dash.climate.AutoAirVolume
import app.mg4dash.climate.ClimateHold
import app.mg4dash.climate.ClimateHoldPanel
import app.mg4dash.system.Prefs
import app.mg4dash.ui.FitText
import app.mg4dash.ui.Kit
import app.mg4dash.ui.SegmentedGauge
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.SimpleBoard
import app.mg4dash.ui.TempCalibration
import app.mg4dash.ui.Windows

/** Controls around ClimatePage's cabin. All image and airflow coordinates remain in the original stage. */
internal class SimpleClimate(private val page: ClimatePage, private val power: ImageButton,
    private val flow: (Int) -> Unit, private val refresh: () -> Unit) {
    private val a = page.host.activity
    private val b = SimpleBoard(page.host)
    private val k = Kit(a)
    private val prefs = Prefs(a)
    private val controls = mutableListOf<View>()
    private val title = b.label(R.string.dm_temp, 33f)
    private val modeIcon = b.icon(R.drawable.ic_sc_clim)
    /** The temperature inside, only with a source chosen for it (#251); written by the page. */
    val inside = k.text("", 28f, R.color.text_sub).apply { visibility = View.GONE }
    val temp = number().apply { setOnLongClickListener { TempCalibration.showOptions(a, refresh); true } }
    val fan = number()
    private fun number() = k.text("—", 74f, light = true).apply {
        gravity = Gravity.CENTER
        FitText.apply(this, 74f, 46f)
    }
    val tempGauge = gauge(17) { CarBridge.setTempSlot(it) }
    val fanGauge = gauge(VehicleState.FAN_MAX) { CarBridge.setFanLevel(it + 1) }
    private fun gauge(n: Int, pick: (Int) -> Unit) = SegmentedGauge(a).apply {
        segments = n
        setPadding(0, k.dp(14), 0, k.dp(14))
        onSegmentPick = { if (isEnabled) pick(it) }
    }

    private val auto = b.button(R.string.chip_auto) { CarBridge.toggleAuto() }.apply { AutoAirVolume.attach(a, this) }
    private val ac = b.button(R.string.chip_ac) { CarBridge.toggleAc() }.apply { AcCycle.attach(this) }
    private val eco = b.button(R.string.cl_eco) { CarBridge.toggleEco() }
    private val front = b.button(R.string.cl_def_front, true) { CarBridge.toggleDefrostFront() }
    private val rear = b.button(R.string.cl_def_rear, true) { CarBridge.toggleDefrostRear() }
    private fun heatButton(onTap: () -> Unit) = ImageButton(a).apply {
        setBackgroundResource(R.drawable.bg_chip_heat)
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        imageTintList = a.getColorStateList(R.color.chip_text_heat)
        setPadding(0, k.dp(12), 0, k.dp(12))
        setOnClickListener { onTap() }
    }
    private val wheel = heatButton { CarBridge.toggleWheelHeat() }.apply {
        contentDescription = a.getString(R.string.cl_wheel_heat)
        setImageResource(R.drawable.ic_wheel_heat)
    }
    private val seats = listOf(true, false).map { left ->
        heatButton { CarBridge.stepSeatHeat(left) }.apply { if (!left) scaleX = -1f }
    }
    private val seatZones = listOf(true, false).map { left -> View(a).apply { setOnClickListener { CarBridge.stepSeatHeat(left) } } }
    private val heatKeys = k.row()
    private val outlets = listOf(R.string.cl_face to R.drawable.ic_flow_face, R.string.cl_feet to R.drawable.ic_flow_feet,
        R.string.cl_windshield to R.drawable.ic_flow_screen).mapIndexed { i, (name, image) -> b.Line(name, image, true) { flow(i) } }
    private val intake = listOf(R.string.rc_inner, R.string.rc_outer, R.string.rc_auto).mapIndexed { i, name ->
        b.button(name) { CarBridge.setRecirc(i) }.apply {
            val d = AppCompatResources.getDrawable(a, if (i == 0) R.drawable.ic_air_recirc else R.drawable.ic_air_outside)?.mutate()
            d?.setBounds(0, 0, k.dp(40), k.dp(40))
            d?.setTintList(textColors)
            setCompoundDrawables(null, d, null, null)
            FitText.apply(this, 26f, 20f)
        }
    }

    fun mount(body: LinearLayout, cabin: FrameLayout) {
        b.driver.add(R.drawable.ic_fan, R.string.dock_climate, controls())
        if (prefs.climateHoldEnabled) {
            b.driver.addLazy(R.drawable.ic_chrono, R.string.simple_hold) { hold() }
            power.setOnLongClickListener { b.driver.select(1); true }
        }
        b.other.add(R.drawable.ic_flow_face, R.string.simple_air, air())
        b.other.addLazy(R.drawable.ic_settings, R.string.simple_options) { options() }
        b.middle.setPadding(0, k.dp(20), 0, k.dp(20))
        val glass = k.row()
        listOf(front, rear).forEachIndexed { i, key ->
            val d = AppCompatResources.getDrawable(a, if (i == 0) R.drawable.ic_defrost_windscreen else R.drawable.ic_sc_defrost)?.mutate()
            d?.setBounds(0, 0, k.dp(40), k.dp(40)); d?.setTintList(key.textColors)
            key.setCompoundDrawables(d, null, null, null); key.compoundDrawablePadding = k.dp(8)
            glass.addView(key, k.lp(0, -1, 1f, l = i * 12))
        }
        FitText.together(listOf(front, rear))
        b.middle.addView(glass, k.lp(-1, k.dp(86), l = 20, r = 20))
        seatZones.forEach { cabin.addView(it, FrameLayout.LayoutParams(0, 0)) }
        b.middle.addView(cabin, k.lp(-1, 0, 1f))
        for (v in listOf(seats.first(), wheel, seats.last())) heatKeys.addView(v, k.lp(0, -1, 1f, l = 6, r = 6))
        b.middle.addView(heatKeys, k.lp(-1, k.dp(86), l = 14, r = 14))
        controls += listOf(power, tempGauge, fanGauge, auto, ac, eco, front, rear, wheel) + seats + intake + seatZones
        b.mount(body)
    }

    /** Left and right refer to physical seats. Only the wheel changes sides. */
    fun placeSeats(x: Float, y: Float, w: Float, h: Float) {
        seatZones.forEachIndexed { i, zone ->
            zone.layoutParams = FrameLayout.LayoutParams((w * .34f).toInt(), (h * .26f).toInt())
            zone.translationX = x + w * (.12f + i * .42f)
            zone.translationY = y + h * .74f
        }
    }

    private fun controls() = k.panel().apply {
        for (temperature in listOf(true, false)) {
            val part = k.column().apply { gravity = Gravity.CENTER_VERTICAL }
            val head = k.row()
            head.addView(if (temperature) modeIcon else b.icon(R.drawable.ic_fan), k.lp(k.dp(37), k.dp(37)))
            head.addView(if (temperature) title else b.label(R.string.dm_fan, 33f), k.lp(0, -1, 1f, l = 14, r = 8))
            if (temperature) {
                power.setPadding(k.dp(12), k.dp(12), k.dp(12), k.dp(12))
                power.setBackgroundResource(R.drawable.bg_chip)
                power.contentDescription = a.getString(R.string.cd_power)
                head.addView(inside, k.lp(-2, -2, r = 14))
                head.addView(power, k.lp(k.dp(108), -1))
            }
            part.addView(head, k.lp(-1, k.dp(66)))
            val row = k.row()
            fun step(by: Int): View {
                val key = k.roundButton(if (by > 0) R.drawable.ic_plus else R.drawable.ic_minus, 108,
                    if (!temperature) R.color.fan else if (by > 0) R.color.accent_heat else R.color.accent_cold) {
                    if (temperature) return@roundButton
                    val s = CarBridge.state.value
                    if (by > 0) CarBridge.stepFan(1)
                    else if (s.hvacOn == true) {
                        if (s.autoOn != true && (s.fanSpeed ?: 0) <= VehicleState.FAN_MIN) CarBridge.togglePower()
                        else CarBridge.stepFan(-1)
                    }
                }
                if (temperature) page.repeatOnHold(key) { CarBridge.stepTemp(by) }
                else key.setOnLongClickListener {
                    if (by > 0) CarBridge.setFanLevel(VehicleState.FAN_MAX)
                    else if (CarBridge.state.value.hvacOn == true) CarBridge.setFanLevel(VehicleState.FAN_MIN)
                    true
                }
                key.contentDescription = a.getString(if (temperature) R.string.dm_temp else R.string.dm_fan) + if (by > 0) " +" else " −"
                controls.add(key)
                return key
            }
            row.addView(step(-1), k.lp(k.dp(108), -1))
            row.addView(if (temperature) temp else fan, k.lp(0, -1, 1f))
            row.addView(step(1), k.lp(k.dp(108), -1))
            part.addView(row, k.lp(-1, k.dp(90), t = 10))
            part.addView(if (temperature) tempGauge else fanGauge, k.lp(-1, k.dp(46)))
            addView(part, k.lp(-1, 0, 1f))
        }
        val row = k.row().apply { isBaselineAligned = false }
        listOfNotNull(auto, ac, eco.takeIf { CarBridge.ecoShown }).forEachIndexed { i, key -> row.addView(key, k.lp(0, -1, 1f, l = if (i == 0) 0 else 10)) }
        FitText.together(listOf(auto, ac, eco))
        addView(row, k.lp(-1, k.dp(88), t = 6))
    }

    private fun air() = b.panel(R.string.simple_air, R.drawable.ic_flow_face, passenger = true).apply {
        for (i in listOf(2, 0, 1)) addView(outlets[i].view, k.lp(-1, 0, 1f, t = 12))
        addView(b.label(R.string.simple_intake, 28f, R.color.text_sub), k.lp(-1, k.dp(52), t = 8))
        val row = k.row().apply { isBaselineAligned = false }
        intake.forEachIndexed { i, key -> row.addView(key, k.lp(0, -1, 1f, l = if (i == 0) 0 else 12)) }
        FitText.together(intake)
        addView(row, k.lp(-1, k.dp(100)))
    }

    private val autoLevel = b.Line(R.string.simple_air_auto) {
        val levels = listOf(R.string.cl_level_low, R.string.cl_level_medium, R.string.cl_level_high)
        Windows.pick(a, a.getString(R.string.simple_air_auto), levels.map { a.getString(it) },
            selected = CarBridge.state.value.autoAirVolume?.let { 2 - it } ?: -1) { CarBridge.setAutoAirVolume(2 - it) }
    }
    private val linked = b.Line(R.string.cl_defrost_link, toggle = true) { CarBridge.setDefrostLinked(CarBridge.state.value.defrostLinked != true) }
    private val ecoLink = b.Line(R.string.cl_eco_link, toggle = true) { CarBridge.setEcoLinked(CarBridge.state.value.ecoLinked != true) }
    private val calibration = b.Line(R.string.temp_cal_title) { TempCalibration.showOptions(a, refresh) }
    private val cycle = b.Line(R.string.simple_cycle) { TempCalibration.showCycle(a) }

    private fun options() = b.panel(R.string.simple_options, R.drawable.ic_settings, passenger = true).apply {
        listOf(autoLevel, cycle, calibration, linked, ecoLink).forEach { addView(it.view, k.lp(-1, 0, 1f, t = 9)) }
    }

    private val duration = b.Line(R.string.dm_max) {
        val times = ClimateHold.DURATIONS
        Windows.pick(a, a.getString(R.string.dm_max), times.map(::durationText), selected = times.indexOf(prefs.climateHoldMaxMin)) {
            prefs.climateHoldMaxMin = times[it]; paintHold()
        }
    }
    private fun durationText(m: Int) = when {
        m == 0 -> a.getString(R.string.dm_unlimited)
        m >= 60 -> a.getString(R.string.cc_hours, m / 60)
        else -> a.getString(R.string.cc_min, m)
    }
    private val start = b.Line(R.string.dm_first_start) {
        val (wheels, time) = k.timeWheels(prefs.climateHoldStartMin)
        lateinit var dialog: android.app.AlertDialog
        val save = b.button(R.string.sc_done) { prefs.climateHoldStartMin = time(); paintHold(); dialog.dismiss() }
        save.layoutParams = k.lp(k.dp(170), k.dp(74))
        dialog = Windows.show(a, a.getString(R.string.dm_first_start), wheels, buttons = listOf(save))
    }
    private lateinit var showWhen: (Int?) -> Unit
    private fun hold() = b.panel(R.string.simple_hold, R.drawable.ic_chrono).apply {
        showWhen = b.options(this, listOf(R.string.dm_now, R.string.dm_at_time).map { a.getString(it) }) {
            prefs.climateHoldScheduled = it == 1; paintHold()
        }
        addView(duration.view, k.lp(-1, 0, 1f, t = 12))
        addView(start.view, k.lp(-1, 0, 1f, t = 12))
        addView(b.label(R.string.dm_warning, 24f, R.color.accent_danger, 4), k.lp(-1, k.dp(130), t = 8))
        // Same final setup, warning and confirmation as the full page, including locking and battery limits.
        addView(b.button(R.string.simple_start_hold) { ClimateHoldPanel.show(a) }, k.lp(-1, k.dp(88), t = 10))
        paintHold()
    }
    private fun paintHold() {
        val scheduled = prefs.climateHoldScheduled
        showWhen(if (scheduled) 1 else 0)
        duration.view.visibility = if (scheduled) View.GONE else View.VISIBLE
        start.view.visibility = if (scheduled) View.VISIBLE else View.GONE
        duration.value.text = durationText(prefs.climateHoldMaxMin)
        val time = prefs.climateHoldStartMin
        start.value.text = String.format(java.util.Locale.getDefault(), "%02d:%02d", time / 60, time % 60)
    }

    fun render(s: VehicleState, known: Boolean, parts: BooleanArray?, windscreen: Boolean) {
        controls.forEach { it.isEnabled = known }
        // Heat for "Heating", the snowflake for "Cooling", as the full page
        val mode = ShortcutTiles.climateMode(a, s)
        title.text = mode?.second ?: a.getString(R.string.dm_temp)
        val drawing = mode?.first ?: R.drawable.ic_sc_clim
        if (modeIcon.tag != drawing) { modeIcon.tag = drawing; modeIcon.setImageResource(drawing) }
        val enabled = s.hvacOn == true
        auto.isSelected = s.autoOn == true; AutoAirVolume.paint(auto, s.autoAirVolume)
        ac.isSelected = s.acOn == true; AcCycle.paint(ac)
        eco.isSelected = s.ecoOn == true
        front.isSelected = s.defrostFront == true; rear.isSelected = s.defrostRear == true
        outlets.forEachIndexed { i, key ->
            key.enabled(known); key.switch?.on = if (i == 2) windscreen else enabled && parts?.get(i) == true
        }
        intake.forEachIndexed { i, key -> key.isSelected = s.recirc == i }
        val heated = CarBridge.seatsShown(a)
        val steering = CarBridge.wheelShown(a)
        heatKeys.visibility = if (heated || steering) View.VISIBLE else View.GONE
        wheel.visibility = if (steering) View.VISIBLE else View.GONE; wheel.isSelected = s.wheelHeat == 1
        val drawings = intArrayOf(R.drawable.ic_seat_heat_0, R.drawable.ic_seat_heat_1, R.drawable.ic_seat_heat_2, R.drawable.ic_seat_heat_3)
        seats.forEachIndexed { i, key ->
            val level = ((if (i == 0) s.seatHeatL else s.seatHeatR) ?: 0).coerceIn(0, 3)
            key.visibility = if (heated) View.VISIBLE else View.GONE
            seatZones[i].visibility = key.visibility
            key.isSelected = level != 0
            if (key.tag != level) {
                key.tag = level
                key.contentDescription = a.getString(if (i == 0) R.string.pf_seat_left else R.string.pf_seat_right) + " · $level"
                key.setImageResource(drawings[level])
            }
        }
        for ((key, value) in listOf(linked to s.defrostLinked, ecoLink to s.ecoLinked)) {
            key.view.visibility = if (value == null) View.GONE else View.VISIBLE
            key.enabled(known); key.switch?.on = value == true
        }
        autoLevel.view.visibility = if (s.autoAirVolume in 0..2) View.VISIBLE else View.GONE
        autoLevel.value.text = s.autoAirVolume?.takeIf { it in 0..2 }?.let {
            a.getString(listOf(R.string.cl_level_high, R.string.cl_level_medium, R.string.cl_level_low)[it])
        }
        cycle.value.setText(if (AcCycle.active.value) R.string.st_on else R.string.st_off)
        calibration.value.text = TempCalibration.offsetLabel(prefs.tempOffset)
        if (::showWhen.isInitialized) paintHold()
    }
}
