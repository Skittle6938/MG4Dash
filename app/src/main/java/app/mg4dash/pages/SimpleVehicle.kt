package app.mg4dash.pages

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarWindows
import app.mg4dash.car.CruiseMode
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.LaneModes
import app.mg4dash.car.VehicleState
import app.mg4dash.cards.WindowMemory
import app.mg4dash.energy.ConsumptionEstimator
import app.mg4dash.showroom.CarStage
import app.mg4dash.showroom.TyreStatus
import app.mg4dash.system.AidSwitch
import app.mg4dash.system.Apps
import app.mg4dash.system.Units
import app.mg4dash.ui.EnergyFlowPanel
import app.mg4dash.ui.FitText
import app.mg4dash.ui.Kit
import app.mg4dash.ui.ProcessDialog
import app.mg4dash.ui.SimpleBoard
import app.mg4dash.ui.SimpleDrivingPage
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Windows
import java.util.Locale

/** VehicleActivity owns the polling, car animation and commands in both layouts. */
internal class SimpleVehicle(
    private val a: VehicleActivity, private val stage: CarStage,
    private val modes: List<Pair<Int, Int>>, private val style: () -> Unit,
) {
    private val k = Kit(a)
    private val b = SimpleBoard(a)
    private var car = VehicleState()
    private var started = false
    private var locked: Boolean? = null
    private val wheels = listOf(R.string.vh_tire_fl, R.string.vh_tire_fr, R.string.vh_tire_rl, R.string.vh_tire_rr)
    private val speed = b.label(0, 31f)
    private val gear = b.label(0, 34f, R.color.accent_action)
    private val doors = ImageButton(a).apply {
        setBackgroundResource(R.drawable.bg_chip)
        scaleType = ImageView.ScaleType.FIT_CENTER
        imageTintList = a.getColorStateList(R.color.chip_text)
        setPadding(k.dp(12), k.dp(12), k.dp(12), k.dp(12))
        setImageResource(R.drawable.ic_sc_doors)
        contentDescription = a.getString(R.string.vh_doors)
        setOnClickListener { a.toggleDoors(locked) }
    }
    private val soc = k.text("", 64f, light = true).apply { setTextColor(Themes.energy(a)) }
    private val range = k.text("", 56f, light = true)
    private val state = b.label(0, 29f, R.color.text_sub, 2)

    fun mount(body: LinearLayout) {
        b.driver.add(R.drawable.ic_speed, R.string.wc_driving, driving())
        b.driver.add(R.drawable.ic_sc_adas, R.string.simple_aids, aids())
        b.driver.add(R.drawable.ic_sc_doors, R.string.simple_access, access())
        b.driver.changed = { drivingPage.shown(started && it == 0) }
        b.other.add(R.drawable.ic_car, R.string.flow_opt_tyres, tyres())
        b.other.add(R.drawable.ic_road, R.string.tr_filter_trips, trips())
        b.other.add(R.drawable.ic_settings, R.string.st_tab_system, system())
        b.other.changed = {
            energyFlowPanel.shown(started && it == 1)
            showState()
        }
        val head = k.row()
        gear.gravity = Gravity.CENTER
        gear.setBackgroundResource(R.drawable.bg_chip); gear.isSelected = true
        gear.setTextColor(k.color(R.color.on_lit))
        speed.gravity = Gravity.CENTER
        head.addView(gear, k.lp(k.dp(68), -1))
        head.addView(speed, k.lp(0, -1, 1f, l = 12, r = 12))
        head.addView(doors, k.lp(k.dp(68), -1))
        b.middle.addView(head, k.lp(-1, k.dp(60)))
        stage.pictureOnly()
        b.middle.addView(stage, k.lp(-1, 0, 1f))
        b.middle.addView(b.button(R.string.simple_customize, click = style), k.lp(-1, k.dp(64), l = 94, r = 94))
        val values = k.row()
        for (v in listOf(soc, range)) {
            v.gravity = Gravity.CENTER
            FitText.apply(v, if (v === soc) 64f else 56f, 30f)
            values.addView(v, k.lp(0, -1, 1f))
        }
        b.middle.addView(values, k.lp(-1, k.dp(88), t = 6))
        state.gravity = Gravity.CENTER
        b.middle.addView(state, k.lp(-1, k.dp(70)))
        b.mount(body)
    }

    private val drivingPage = SimpleDrivingPage(a).apply { onCustomAdjust = { customize() } }
    private val energyFlowPanel = EnergyFlowPanel(a) { a.startActivity(Intent(a, TripsActivity::class.java)) }

    fun shown(on: Boolean) {
        started = on
        drivingPage.shown(on && b.driver.index == 0)
        energyFlowPanel.shown(on && b.other.index == 1)
    }

    private fun driving(): View = k.panel().apply {
        addView(drivingPage, k.lp(-1, 0, 1f))
    }

    private fun customize() {
        if (car.driveMode != 7) return
        val body = k.column()
        val names = listOf(R.string.cf_comfort, R.string.dm_normal, R.string.dm_sport).map { a.getString(it) }
        fun setting(label: Int, type: DriveSettings.Custom, current: Int?, send: (Int) -> Unit) {
            if (current == null) return
            body.addView(b.label(label), k.lp(-1, k.dp(58), t = 10))
            val row = k.column()
            lateinit var select: (Int?) -> Unit
            select = b.options(row, names) { if (car.driveMode == 7) { send(it); select(it) } }
            select(DriveSettings.customIndex(type, current))
            body.addView(row, k.lp(-1, k.dp(100)))
        }
        setting(R.string.vh_steering, DriveSettings.Custom.STEERING, car.steeringMode, CarBridge::setSteering)
        setting(R.string.vh_brake, DriveSettings.Custom.PEDAL, car.brakePedalMode, CarBridge::setBrakePedal)
        Windows.show(a, a.getString(R.string.dm_custom), body, widthDp = 1120)
    }

    private val cruise = b.Line(R.string.vh_cruise) { chooseAid(AidSwitch.Aid.CRUISE) }
    private val lane = b.Line(R.string.vh_lane) { chooseAid(AidSwitch.Aid.LANE) }
    private val aeb = b.Line(R.string.vh_aeb) {
        val selected = when { car.fcwState == 1 -> 0; car.fcwBrakeMode == 2 -> 2; else -> 1 }
        Windows.pick(a, a.getString(R.string.vh_aeb), listOf(R.string.st_off, R.string.alert, R.string.aeb_alert_brake).map { a.getString(it) },
            selected = selected) { if (car.fcwState != null) CarBridge.setFcw(it) }
    }
    private val tsr = b.Line(R.string.vh_tsr, toggle = true) { car.tsr?.let { CarBridge.setTsr(it != 1) } }
    private val udw = b.Line(R.string.vh_udw, toggle = true) { car.udw?.let { CarBridge.setUdw(it != 1) } }

    private fun chooseAid(aid: AidSwitch.Aid) {
        val current = aid.read(car) ?: return
        val values = if (aid == AidSwitch.Aid.LANE) LaneModes.current() else CruiseMode.CHOICES
        val selected = if (aid == AidSwitch.Aid.LANE) LaneModes.equivalent(current, values) else current
        Windows.pick(a, a.getString(aid.title), values.map { aid.label(it) }, selected = values.indexOf(selected)) {
            if (aid.read(car) != null) AidSwitch.set(a, aid, values[it], say = false)
        }
    }

    private fun aids() = b.panel(R.string.vh_adas, R.drawable.ic_sc_adas).apply {
        listOf(cruise, lane, aeb, tsr, udw).forEach { addView(it.view, k.lp(-1, 0, 1f, t = 9)) }
    }

    private val door = b.Line(R.string.vh_doors, R.drawable.ic_sc_doors, true) { a.toggleDoors(locked) }
    private val windows = k.column().apply { visibility = View.GONE }
    private val positions = wheels.map { b.Line(it) }
    private val memory = b.button(0) { WindowMemory.press(a, false) {} }.apply {
        text = a.getString(R.string.simple_window_memo); isSelected = WindowMemory.get(a) != null
        setOnLongClickListener { WindowMemory.press(a, true) { isSelected = true }; true }
    }
    private fun access() = b.panel(R.string.simple_access, R.drawable.ic_sc_doors).apply {
        addView(door.view, k.lp(-1, k.dp(90)))
        windows.addView(b.label(R.string.vh_windows), k.lp(-1, k.dp(48), t = 10))
        for (pair in positions.chunked(2)) {
            val r = k.row()
            pair.forEachIndexed { i, line ->
                line.name.layoutParams = k.lp(0, -1, 1.4f)
                r.addView(line.view, k.lp(0, -1, 1f, l = i * 10))
            }
            windows.addView(r, k.lp(-1, 0, 1f, t = 8))
        }
        val keys = k.row()
        keys.addView(b.button(R.string.opt_open) { CarWindows.all(true, "vehicle page") }, k.lp(0, -1, 1f))
        keys.addView(b.button(R.string.st_sound_stop, heat = true) { CarWindows.stopAll("vehicle page") }, k.lp(0, -1, 1f, l = 8))
        keys.addView(b.button(R.string.st_close) { CarWindows.all(false, "vehicle page") }, k.lp(0, -1, 1f, l = 8))
        keys.addView(memory, k.lp(k.dp(86), -1, l = 8))
        windows.addView(keys, k.lp(-1, k.dp(100), t = 14))
        addView(windows, k.lp(-1, 0, 1f))
    }

    fun openings(rawGear: Int?, values: List<Float?>, lock: Boolean?, available: Boolean) {
        gear.text = rawGear?.takeIf { it in 1..4 }?.let { "PRND"[it - 1].toString() } ?: "—"
        locked = lock
        door.switch?.on = lock == true
        val label = when (lock) { null -> R.string.vh_doors; true -> R.string.vh_locked; false -> R.string.vh_unlocked }
        door.name.setText(label)
        doors.isSelected = lock == true
        val icon = if (lock == false) R.drawable.ic_sc_doors_open else R.drawable.ic_sc_doors
        if (doors.tag != icon) { doors.tag = icon; doors.setImageResource(icon) }
        doors.contentDescription = a.getString(label)
        windows.visibility = if (available) View.VISIBLE else View.GONE
        positions.forEachIndexed { i, line -> line.value.text = values.getOrNull(i)?.let { "${Math.round(it * 100)} %" } ?: "—" }
    }

    private val pressures = wheels.map { b.label(0, 49f) }
    private val temperatures = wheels.map { b.label(0, 30f, R.color.text_sub) }
    private val warnings = wheels.map { b.label(0, 24f) }
    private val conditions = MutableList(4) { TyreStatus.NORMAL }
    private fun tyres() = b.panel(R.string.flow_opt_tyres, R.drawable.ic_car, passenger = true).apply {
        for (axle in 0..1) {
            val row = k.row()
            for (side in 0..1) {
                val i = axle * 2 + side
                val cell = k.column().apply {
                    setBackgroundResource(R.drawable.bg_button_big)
                    setPadding(k.dp(18), 0, k.dp(18), 0)
                    addView(b.label(wheels[i], 28f, R.color.text_sub), k.lp(-1, 0, 1f))
                    addView(pressures[i], k.lp(-1, 0, 1.3f))
                    addView(temperatures[i], k.lp(-1, 0, .9f))
                    addView(warnings[i], k.lp(-1, 0, .95f))
                }
                row.addView(cell, k.lp(0, -1, 1f, l = side * 12))
            }
            addView(row, k.lp(-1, 0, 1f, t = 10))
        }
    }

    fun tyre(i: Int, pressure: String, temp: Int?, condition: TyreStatus) {
        conditions[i] = condition
        val c = tyreColor(condition)
        pressures[i].text = pressure; pressures[i].setTextColor(c)
        temperatures[i].text = temp?.let { "$it °C" } ?: "—"
        warnings[i].apply {
            text = condition.label?.let { a.getString(it) }
            setTextColor(c); visibility = if (condition.label == null) View.GONE else View.VISIBLE
        }
        if (i == wheels.lastIndex) showState()
    }

    private fun tyreColor(t: TyreStatus) = TyreStatus.color(t, Themes.isLight(a), k.color(R.color.text_value), k.color(R.color.accent_danger))

    private fun showState() {
        val alert = conditions.indices.maxByOrNull { if (conditions[it] == TyreStatus.LOW_PRESSURE) 4 else conditions[it].ordinal } ?: 0
        val warning = conditions[alert].takeIf { b.other.index != 0 && it.label != null }
        state.text = if (warning == null) VehicleState.chargeStatusLabel(car.chargeStatus)
            else a.getString(wheels[alert]) + " · " + a.getString(requireNotNull(warning.label)) + "  " + pressures[alert].text
        state.setTextColor(if (warning == null) k.color(R.color.text_sub) else tyreColor(warning))
        state.setOnClickListener(if (warning != null) View.OnClickListener { b.other.select(0) } else null)
    }

    private fun trips(): View = energyFlowPanel
    fun trips(km: String, n: String, last: String?) {
        // Trip summary is tucked inside TripsActivity; the Trips pill now showcases live Energy Flow & Battery Mood.
    }

    private val cpu = b.Line(R.string.vh_cpu)
    private val ram = b.Line(R.string.vh_ram)
    private fun system() = b.panel(R.string.st_tab_system, R.drawable.ic_settings, passenger = true).apply {
        addView(cpu.view, k.lp(-1, 0, 1f))
        addView(ram.view, k.lp(-1, 0, 1f, t = 10))
        addView(b.button(R.string.vh_head_unit) { ProcessDialog.show(a) }, k.lp(-1, 0, 1f, t = 10))
        addView(b.button(R.string.st_rad_sound) { a.startActivity(Intent(a, SoundActivity::class.java)) }, k.lp(-1, 0, 1f, t = 10))
        if (a.mg4ControlInstalled(a)) addView(b.button(R.string.vh_mg4control) { Apps.open(a, Apps.MG4_CONTROL, "MG4 Control") }, k.lp(-1, 0, 1f, t = 10))
    }

    fun load(c: Int?, m: Pair<Int, Int>?) {
        cpu.value.text = c?.let { "$it %" } ?: "—"
        ram.value.text = m?.let { (u, t) -> "$u / $t " + a.getString(R.string.unit_mb) } ?: "—"
    }

    fun render(s: VehicleState) {
        car = s
        drivingPage.render(s)
        energyFlowPanel.render(s)
        cruise.view.visibility = if (s.cruiseMode != null) View.VISIBLE else View.GONE
        cruise.value.text = CruiseMode.label(s.cruiseMode)
        lane.enabled(s.lasMode != null); lane.value.text = VehicleState.lasLabel(s.lasMode)
        aeb.enabled(s.fcwState != null); aeb.value.text = VehicleState.aebLabel(s.fcwState, s.fcwBrakeMode)
        tsr.enabled(s.tsr != null); tsr.switch?.on = s.tsr == 1
        udw.enabled(s.udw != null); udw.switch?.on = s.udw == 1
        soc.text = VehicleState.socLabel(s) ?: "—"
        range.text = s.rangeKm?.let { Units.distText(a, it.toFloat()) } ?: "—"
        speed.text = s.speedKmh?.let { Units.speedText(a, it) } ?: "—"
        showState()
    }
}
