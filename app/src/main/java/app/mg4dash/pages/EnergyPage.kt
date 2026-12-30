package app.mg4dash.pages

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.pages.energy.EnergyBmsRepository
import app.mg4dash.pages.energy.EnergyChargesSection
import app.mg4dash.pages.energy.EnergyConsumptionSection
import app.mg4dash.pages.energy.EnergyFullPanels
import app.mg4dash.pages.energy.EnergySimplePanels
import app.mg4dash.system.Prefs
import app.mg4dash.ui.FitText
import app.mg4dash.ui.PageContent
import app.mg4dash.ui.PageHost
import app.mg4dash.ui.SimpleBoard
import app.mg4dash.ui.Soft
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Windows
import app.mg4dash.ui.caps
import app.mg4dash.ui.put
import app.mg4dash.ui.titleSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Energy page controller shared by [EnergyActivity] and inline [app.mg4dash.ui.PageDeck].
 */
class EnergyPage(internal val host: PageHost) : PageContent {
    /** Kept as a real nested class for reflection in ChargeSpeedTest (`EnergyPage$Props`). */
    internal data class Props(
        val target: Int?, val current: Int?, val reser: Int?, val st: Pair<Int?, Int?>, val sp: Pair<Int?, Int?>,
        val v2l: Int?, val volt: Float?, val amp: Float?, val cons: FloatArray, val heat: Int? = null,
        val stopReason: Int? = null, val acVolt: Float? = null, val acAmp: Float? = null,
    )

    private val activity get() = host.activity
    private val kit get() = host.kit
    private val body get() = host.body
    private val simple get() = host.simple

    private lateinit var prefs: Prefs
    private lateinit var board: SimpleBoard
    private val bms by lazy { EnergyBmsRepository(activity) }
    private val chargesSection by lazy { EnergyChargesSection(host) { board } }
    private val consumptionSection by lazy { EnergyConsumptionSection(host, { prefs }, { board }, ::refreshProps) }

    // Recharge
    private lateinit var soc: TextView
    private lateinit var range: TextView
    private lateinit var status: TextView
    private lateinit var power: TextView
    private lateinit var action: TextView
    private lateinit var limitNote: TextView
    private var limitValue: TextView? = null
    private lateinit var setCurrent: (Int?) -> Unit
    private lateinit var currentTitle: TextView
    private lateinit var currentRow: View
    private lateinit var heating: TextView
    private lateinit var gunLock: TextView
    // Programmation
    private lateinit var schedule: TextView
    private lateinit var finish: TextView
    private lateinit var startTime: TextView
    private lateinit var endTime: TextView
    private var endRow: LinearLayout? = null
    // V2L
    private lateinit var v2lStatus: TextView
    private lateinit var setV2l: (Int?) -> Unit
    private lateinit var v2lAction: TextView
    private lateinit var heatLine: View
    private lateinit var v2lBanner: TextView
    private lateinit var v2lBox: LinearLayout
    private lateinit var v2lInfo: List<TextView>
    private var v2lStopPct: Int? = null
    private var limitTitle: TextView? = null
    private var v2lStopTitle: TextView? = null
    private var packKw: Float? = null
    private var simpleLimit: SimpleBoard.Line? = null
    private var manageV2l: TextView? = null
    private lateinit var batteryButton: TextView

    private lateinit var energyCar: app.mg4dash.showroom.EnergyCar
    private var lastProps: Props? = null

    private var reser: Int? = null
    private var stH = 22
    private var stM = 0
    private var spH = 6
    private var spM = 0

    private val limits = ChargeLimit.CHOICES
    private var limitBuilt = false
    private val v2ls = listOf(20, 30, 40, 50, 60, 70, 80)
    private fun currentLabels() = listOf("6 A", "8 A", "16 A", activity.getString(R.string.en_max))
    private fun chooseLimit(percent: Int) { ChargeLimit.set(activity, percent); renderLimit(); refreshProps() }
    private fun pickLimit() {
        Windows.pick(activity, activity.getString(R.string.en_limit), limits.map { "$it %" }, selected = limits.indexOf(prefs.chargeLimit)) {
            chooseLimit(limits[it])
        }
    }
    private fun chooseCurrent(i: Int) { bms.setAcCurrent(i); refreshProps() }
    private fun chooseV2l(i: Int) { bms.setV2lThreshold(v2ls[i]); refreshProps() }

    override fun onResume() {
        if (host.closedForMaintenance || Themes.changing) return
        if (::energyCar.isInitialized) {
            val look = app.mg4dash.showroom.CarLook(activity)
            if (energyCar.wheel != look.wheel || energyCar.body != look.version.body) {
                energyCar.wheel = look.wheel
                energyCar.body = look.version.body
                energyCar.invalidate()
            }
        }
        carScaleTitles()
    }

    /** What is sent to the car stays in the car's %: said beside the charge and V2L limits while True SOC is on. */
    private fun carScaleTitles() {
        val tag = if (app.mg4dash.system.TrueSocStore.on) " " + activity.getString(R.string.tsoc_car_suffix) else ""
        limitTitle?.text = activity.getString(R.string.en_limit) + tag.caps(activity)
        v2lStopTitle?.text = activity.getString(R.string.en_v2l_stop_at) + tag
    }

    /** V2L running: the banner and the three figures in place of the charge button and settings. */
    private fun paintV2lBottom(s: VehicleState) {
        if (!::v2lBox.isInitialized) return
        val on = VehicleState.isDischarging(s)
        if (simple) {
            v2lBox.visibility = if (VehicleState.isDischargeMode(s.chargeStatus)) View.VISIBLE else View.INVISIBLE
        } else {
            v2lBanner.visibility = if (on) View.VISIBLE else View.GONE
            v2lBox.visibility = if (on) View.VISIBLE else View.GONE
            (action.parent as View).visibility = if (on) View.GONE else View.VISIBLE
            (currentRow.parent.parent as View).visibility = if (on) View.GONE else View.VISIBLE
        }
        if (!on && !(simple && VehicleState.isDischargeMode(s.chargeStatus))) return
        val stop = v2lStopPct
        if (!simple) v2lBanner.text = stop?.let { activity.getString(R.string.sr_v2l_banner, it) } ?: VehicleState.chargeStatusLabel(s.chargeStatus)
        val socPct = s.batteryPercent
        val left = if (socPct != null && stop != null) (socPct - stop).coerceAtLeast(0) else null
        val kwh = left?.let { it * Prefs(activity).batteryKwh / 100f }
        val kw = packKw?.let { kotlin.math.abs(it) }?.takeIf { it >= .1f }
        v2lInfo[0].text = left?.let { "$it %" } ?: "—"
        v2lInfo[1].text = kwh?.let { String.format(Locale.getDefault(), "≈ %.0f kWh", it) } ?: "—"
        v2lInfo[2].text = if (kwh != null && kw != null) (kwh / kw * 60).toInt().let { m -> "≈ " + activity.getString(R.string.cc_dur_hm, m / 60, m % 60) } else "—"
    }

    override fun buildBody() {
        prefs = Prefs(activity)
        limitBuilt = ChargeLimit.offered(activity)
        heating = kit.toggleTile(activity.getString(R.string.en_heating), heat = true) {
            bms.setBatteryHeating(heating.isSelected)
            heating.postDelayed({ refreshProps() }, 3000)
        }.apply { textSize = 18f; setPadding(kit.dp(20), 0, kit.dp(20), 0) }
        energyCar = app.mg4dash.showroom.EnergyCar(activity).apply {
            wheel = app.mg4dash.showroom.CarLook(activity).wheel
            body = app.mg4dash.showroom.CarLook(activity).version.body
            drag.chosen = { chooseLimit(it) }
        }
        action = kit.toggleTile("—") { onMainAction() }.apply { textSize = 19f; titleSpacing = .08f; Soft.button(this); if (!simple) Soft.onPage(this) }
        gunLock = kit.toggleTile(activity.getString(R.string.en_gun_unlock)) {
            bms.toggleGunLock(); gunLock.postDelayed({ refreshProps() }, 1500)
        }.apply { textSize = 16f; setPadding(kit.dp(18), 0, kit.dp(18), 0); visibility = View.GONE; if (!simple) Soft.onPage(this) }
        schedule = kit.toggleTile(activity.getString(R.string.en_schedule)) { bms.toggleSchedule(reser); refreshProps() }
        finish = kit.toggleTile(activity.getString(R.string.en_finish)) { bms.toggleFinish(reser); refreshProps() }
        v2lAction = kit.toggleTile(activity.getString(R.string.en_v2l_start), heat = true) {
            val s = CarBridge.state.value
            bms.toggleV2l(s)
            paintV2l(s)
        }.apply { textSize = 18f }
        consumptionSection.initChart()
        if (simple) buildSimple() else buildFull()
        host.pageLifecycle.lifecycleScope.launch {
            host.pageLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { app.mg4dash.energy.ConsumptionCurve.curves.collect { consumptionSection.renderHistory() } }
                launch { app.mg4dash.energy.ChargeLog.live.collect { chargesSection.renderCharges() } }
                launch { app.mg4dash.energy.ChargeLog.history.collect { chargesSection.renderCharges() } }
                while (true) { refreshProps(); delay(2_000) }
            }
        }
        renderLimit()
    }

    private fun buildSimple() {
        board = SimpleBoard(host)
        val panels = EnergySimplePanels(host, board)
        listOf(action, heating, gunLock, schedule, finish, v2lAction).forEach {
            it.titleSpacing = 0f
            it.setPadding(kit.dp(12), 0, kit.dp(12), 0)
            FitText.apply(it, 31f, 20f, lines = 2, wrapBelow = 24f)
        }
        board.driver.add(
            R.drawable.ic_bolt, R.string.vh_charge,
            panels.chargePanel(action, heating, gunLock, limitBuilt, currentLabels(),
                onManageV2l = { board.driver.select(2) }, onPickLimit = ::pickLimit, onChooseCurrent = ::chooseCurrent,
            ) { mv, sl, ct, cr, sc ->
                manageV2l = mv; simpleLimit = sl; limitTitle = sl?.name; limitValue = sl?.value
                currentTitle = ct; currentRow = cr; setCurrent = sc
            },
        )
        board.driver.addLazy(R.drawable.ic_calendar, R.string.simple_schedule) {
            panels.schedulePanel(schedule, finish, ::shiftTime, ::pickTime) { er, st, et ->
                endRow = er; startTime = st; endTime = et
            }.also { lastProps?.let(::applyScheduleProps) }
        }
        board.driver.addLazy(R.drawable.ic_sc_v2l, R.string.chg_v2l) {
            panels.v2lPanel(v2lAction, v2ls, ::chooseV2l) { vs, vst, sv, vb, vi ->
                v2lStatus = vs; v2lStopTitle = vst; setV2l = sv; v2lBox = vb; v2lInfo = vi
            }.also {
                carScaleTitles(); lastProps?.let(::applyV2lProps); renderV2lState(CarBridge.state.value)
            }
        }
        panels.middle(energyCar, onOpenBattery = {
            app.mg4dash.cards.CardWindows.battery(activity) { updateBattery(); carScaleTitles(); render(CarBridge.state.value) }
        }) { st, sc, rg, pw, bb ->
            status = st; soc = sc; range = rg; power = pw; batteryButton = bb
            updateBattery()
        }
        board.other.add(R.drawable.ic_cons_live, R.string.tr_col_cons, consumptionSection.buildSimple())
        board.other.addLazy(R.drawable.ic_calendar, R.string.chg_tab) {
            val history = board.panel(R.string.chg_tab, R.drawable.ic_calendar, passenger = true)
            chargesSection.chargesBox = chargesSection.buildCharges()
            history.addView(chargesSection.chargesBox, kit.lp(-1, 0, 1f))
            if (chargesSection.charges) { chargesSection.chargesBox.visibility = View.VISIBLE; chargesSection.renderCharges() }
            history
        }
        board.other.changed = { chargesSection.showCharges(it == 1) }
        if (VehicleState.isDischargeMode(CarBridge.state.value.chargeStatus)) board.driver.select(2, false)
        board.mount(body)
        carScaleTitles()
    }

    private fun updateBattery() {
        val bc = app.mg4dash.energy.BatteryCapacity
        fun paintHealth(): String {
            val health = bc.health(activity)?.let { String.format(Locale.getDefault(), "%.0f %%", it.percent) } ?: "—"
            batteryButton.put(activity.getString(R.string.simple_soh, health))
            return health
        }
        val shown = paintHealth()
        val appCtx = activity.applicationContext
        host.pageLifecycle.lifecycleScope.launch(Dispatchers.IO) {
            bc.apply(appCtx)
            val after = bc.health(appCtx)?.let { String.format(Locale.getDefault(), "%.0f %%", it.percent) } ?: "—"
            if (after != shown) withContext(Dispatchers.Main) {
                if (!activity.isFinishing && !activity.isDestroyed) paintHealth()
            }
        }
    }

    private fun buildFull() {
        val (c3, consViews) = consumptionSection.buildFull(chargesSection::showCharges)
        chargesSection.consViews = consViews
        chargesSection.chargesBox = chargesSection.buildCharges()
        c3.addView(chargesSection.chargesBox, kit.lp(-1, 0, 1f, t = 12))
        chargesSection.showCharges(app.mg4dash.energy.ChargeLog.live.value != null && prefs.chargeHistory)
        if (chargesSection.charges) consumptionSection.setPeriod(3)

        val (cols, b) = EnergyFullPanels(host).build(
            energyCar = energyCar, heating = heating, action = action, gunLock = gunLock,
            schedule = schedule, finish = finish, v2lAction = v2lAction,
            limitBuilt = limitBuilt, currentLabels = currentLabels(), v2lChoices = v2ls,
            onPickLimit = ::pickLimit, onChooseCurrent = ::chooseCurrent, onChooseV2l = ::chooseV2l,
            onPickTime = ::pickTime, onShiftTime = ::shiftTime, onCarScaleTitles = ::carScaleTitles,
            rightPanel = c3,
        )
        soc = b.soc; range = b.range; status = b.status; power = b.power; heatLine = b.heatLine
        limitTitle = b.limitTitle; b.limitNote?.let { limitNote = it }; limitValue = b.limitValue
        currentTitle = b.currentTitle; currentRow = b.currentRow; setCurrent = b.setCurrent
        v2lBanner = b.v2lBanner; v2lBox = b.v2lBox; v2lInfo = b.v2lInfo
        startTime = b.startTime; endTime = b.endTime; v2lStatus = b.v2lStatus
        v2lStopTitle = b.v2lStopTitle; setV2l = b.setV2l
        carScaleTitles()

        body.addView(cols.first, kit.lp(kit.dp(400), -1))
        body.addView(cols.second, kit.lp(0, -1, 1f, l = 6, r = 6))
        body.addView(cols.third, kit.lp(kit.dp(470), -1))
    }

    private var propsGen = 0L

    private fun refreshProps() {
        val gen = ++propsGen
        host.pageLifecycle.lifecycleScope.launch {
            val p = bms.readProps(consumptionSection.period)
            if (gen != propsGen) return@launch
            renderProps(p)
        }
    }

    private fun applyScheduleProps(p: Props) {
        val on = p.reser == 1 || p.reser == 3
        schedule.isSelected = on
        finish.isSelected = p.reser == 3
        finish.isEnabled = on
        endRow?.visibility = if (p.reser == 3) View.INVISIBLE else View.VISIBLE
        val now = android.os.SystemClock.uptimeMillis()
        if (now >= bms.holdStartUntil && ::startTime.isInitialized) {
            p.st.first?.let { stH = it }; p.st.second?.let { stM = it }
            startTime.text = if (p.st.first != null) hhmm(stH, stM) else "--:--"
        }
        if (now >= bms.holdEndUntil && ::endTime.isInitialized) {
            p.sp.first?.let { spH = it }; p.sp.second?.let { spM = it }
            endTime.text = when {
                p.reser == 3 -> activity.getString(R.string.en_limit_word)
                p.sp.first != null -> hhmm(spH, spM)
                else -> "--:--"
            }
        }
    }

    private fun applyV2lProps(p: Props) {
        val v2lPct = CarProps.v2lPercent(p.v2l)
        v2lStopPct = v2lPct
        if (::setV2l.isInitialized) setV2l(v2lPct?.let { v2ls.indexOf(it) })
        paintV2lBottom(CarBridge.state.value)
    }

    private fun renderProps(p: Props) {
        lastProps = p
        if (ChargeLimit.offered(activity) != limitBuilt && !activity.isFinishing && !Themes.popupOpen(activity)) {
            host.requestRebuild()
            return
        }
        reser = p.reser
        heating.isSelected = bms.resolveHeatSelected(p.heat)
        val locked = CarBridge.chargeLockLocked()
        gunLock.visibility = if (locked != null && VehicleState.isPlugged(CarBridge.state.value.chargeStatus)) View.VISIBLE else View.GONE
        if (simple) gunLock.isSelected = locked == true
        gunLock.text = activity.getString(if (locked == false) R.string.en_gun_lock else R.string.en_gun_unlock)
        heating.isEnabled = p.heat != null
        energyCar.heat = heating.isSelected
        if (!simple) heatLine.setBackgroundColor(kit.color(if (heating.isSelected) R.color.accent_heat else R.color.panel_border))
        renderLimit(CarProps.targetSocPercent(p.target))
        setCurrent(p.current?.minus(1))
        applyScheduleProps(p)
        val kw = if (p.volt != null && p.amp != null) p.volt * p.amp / 1000f else null
        packKw = kw
        applyV2lProps(p)
        val s = CarBridge.state.value
        val charging = VehicleState.isCharging(s.chargeStatus)
        val speed = if (charging && p.volt != null && p.amp != null && p.volt in 100f..900f && kw != null && kw < 0f) {
            app.mg4dash.energy.ChargeSpeed.format(activity, -kw, s, v2l = false)
        } else null
        val color = power.currentTextColor
        val sizePx = power.textSize
        val line1 = listOfNotNull(
            kw?.takeIf { kotlin.math.abs(it) >= 0.1f }?.let {
                bms.withPowerIcon(R.drawable.ic_bolt, String.format(Locale.getDefault(), "%.1f kW", kotlin.math.abs(it)), color, sizePx)
            },
            speed,
            s.chargeRemainMin?.takeIf { charging && it in 1..2000 }?.let {
                bms.withPowerIcon(R.drawable.ic_chrono, app.mg4dash.ui.ChargeText.minutes(activity, it.toLong()), color, sizePx)
            },
        )
        val line2 = listOfNotNull(
            p.acVolt?.takeIf { charging && it in 80f..450f }?.let { v ->
                "AC ${Math.round(v)} V · ${String.format(Locale.getDefault(), "%.1f", p.acAmp ?: 0f)} A"
            },
            bms.stopReasonLabel(p.stopReason)?.takeIf { VehicleState.isPlugged(s.chargeStatus) && !charging }
                ?.let { activity.getString(R.string.en_stop_reason, it) },
        )
        val lines = listOfNotNull(
            line1.takeIf { it.isNotEmpty() }?.let { bms.joinSpans(it, " · ") },
            line2.takeIf { it.isNotEmpty() }?.let { bms.joinSpans(it, " · ") },
        )
        power.text = bms.joinSpans(lines, "\n")
        val t = EnergyMonitor.totals(consumptionSection.period)
        consumptionSection.renderConsumption(if (t.outKwh > 0f) floatArrayOf(t.outKwh, t.climKwh, t.accKwh, t.regenKwh, t.heatKwh) else p.cons)
        legend = consumptionSection.legend
    }

    @Suppress("unused")
    private lateinit var legend: LinearLayout

    @Suppress("unused")
    fun renderConsumption(c: FloatArray) {
        consumptionSection.renderConsumption(c)
        legend = consumptionSection.legend
    }

    private fun renderLimit(carLimit: Int? = null) {
        val value = limitValue ?: return
        val wanted = ChargeLimit.shown(activity, carLimit)
        energyCar.limit = wanted
        value.text = if (simple) "$wanted %" else "$wanted %  ▾"
        if (!simple) limitNote.text = if (wanted >= 100) activity.getString(R.string.en_no_limit) else activity.getString(R.string.sr_car_stops_at, wanted)
    }

    private fun renderV2lState(s: VehicleState) {
        val discharge = VehicleState.isDischargeMode(s.chargeStatus)
        if (::v2lStatus.isInitialized) {
            v2lStatus.put(
                if (discharge) VehicleState.chargeStatusLabel(s.chargeStatus) +
                    (s.dischargeRemainMin?.takeIf { it in 1..6000 }?.let { activity.getString(R.string.en_remaining, it / 60, it % 60) } ?: "")
                else activity.getString(R.string.en_plug_v2l)
            )
        }
        v2lAction.isEnabled = discharge
        paintV2l(s)
        paintV2lBottom(s)
    }

    override fun render(s: VehicleState) {
        soc.put(VehicleState.socLabel(s) ?: "—")
        range.put(s.rangeKm?.let { app.mg4dash.system.Units.distText(activity, it.toFloat()) } ?: "—")
        status.put(VehicleState.chargeStatusLabel(s.chargeStatus))
        val discharge = VehicleState.isDischargeMode(s.chargeStatus)
        status.setTextColor(when {
            discharge -> kit.color(R.color.accent_heat)
            VehicleState.isCharging(s.chargeStatus) -> Themes.energy(activity)
            else -> kit.color(R.color.text_sub)
        })
        action.put(mainActionLabel(s))
        action.isEnabled = VehicleState.isPlugged(s.chargeStatus)
        val currentShown = if (discharge) View.GONE else View.VISIBLE
        currentTitle.visibility = currentShown; currentRow.visibility = currentShown
        simpleLimit?.view?.visibility = currentShown
        manageV2l?.visibility = if (discharge) View.VISIBLE else View.GONE
        action.visibility = when {
            discharge -> View.GONE
            CarBridge.chargeControl -> View.VISIBLE
            simple -> View.GONE
            else -> View.INVISIBLE
        }
        v2lAction.visibility = if (CarBridge.chargeControl) View.VISIBLE else View.INVISIBLE
        action.isSelected = VehicleState.isChargingActive(s) || VehicleState.isDischarging(s)
        renderV2lState(s)
        energyCar.soc = app.mg4dash.system.TrueSocStore.shown(s) ?: 0f
        energyCar.plugged = VehicleState.isPlugged(s.chargeStatus)
        energyCar.charging = VehicleState.isCharging(s.chargeStatus)
        energyCar.v2l = VehicleState.isDischarging(s)
        energyCar.invalidate()
    }

    private fun paintV2l(s: VehicleState) {
        val on = bms.v2lShownOn(s)
        v2lAction.isSelected = on
        v2lAction.text = activity.getString(if (on) R.string.en_v2l_stopbtn else R.string.en_v2l_start)
    }

    private fun mainActionLabel(s: VehicleState): String = when {
        !VehicleState.isPlugged(s.chargeStatus) -> activity.getString(R.string.en_unplugged)
        VehicleState.isDischargeMode(s.chargeStatus) -> activity.getString(if (VehicleState.isDischarging(s)) R.string.en_v2l_stopbtn else R.string.en_v2l_start)
        VehicleState.isChargingActive(s) -> activity.getString(R.string.en_stop_charge)
        else -> activity.getString(R.string.en_charge_now)
    }

    private fun onMainAction() {
        val s = CarBridge.state.value
        if (!VehicleState.isPlugged(s.chargeStatus)) return
        when {
            VehicleState.isDischargeMode(s.chargeStatus) -> if (VehicleState.isDischarging(s)) CarBridge.stopV2L() else CarBridge.startV2L()
            simple && VehicleState.isChargingActive(s) -> app.mg4dash.ui.ChargeButton.confirmStop(activity)
            VehicleState.isChargingActive(s) -> CarBridge.stopCharge()
            else -> CarBridge.startCharge()
        }
    }

    private fun pickTime(start: Boolean) {
        val (view, read) = kit.timeWheels(if (start) stH * 60 + stM else spH * 60 + spM)
        lateinit var d: android.app.AlertDialog
        d = Windows.show(activity, activity.getString(if (start) R.string.en_start else R.string.en_end), view, widthDp = 640,
            buttons = listOf(app.mg4dash.ui.Rows.actionButton(activity, activity.getString(android.R.string.ok)) { d.dismiss(); setTime(start, read()) }))
    }

    private fun shiftTime(start: Boolean, deltaMin: Int) {
        val (h, m) = if (start) stH to stM else spH to spM
        setTime(start, h * 60 + m + deltaMin)
    }

    private fun setTime(start: Boolean, minutes: Int) {
        val other = if (start) spH * 60 + spM else stH * 60 + stM
        val anchor = if (::startTime.isInitialized) startTime else body
        val (nh, nm) = bms.writeScheduleTime(start, minutes, other, reser, anchor, ::refreshProps) ?: return
        if (start) { stH = nh; stM = nm; if (::startTime.isInitialized) startTime.text = hhmm(nh, nm) }
        else { spH = nh; spM = nm; if (::endTime.isInitialized) endTime.text = hhmm(nh, nm) }
    }

    private fun hhmm(h: Int, m: Int) = String.format(Locale.getDefault(), "%02d:%02d", h, m)
}
