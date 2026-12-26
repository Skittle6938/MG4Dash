package app.mg4dash.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.CabinTemp
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.energy.TripLog
import app.mg4dash.map.NavRepo
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest

/** The pages of the Simple home's pane, in their fixed order, and which ones are chosen (Settings › Home). */
object SimplePages {
    enum class Page(val icon: Int, val title: Int, val sub: Int) {
        CLIMATE(R.drawable.ic_fan, R.string.wc_kind_climate, R.string.sh_climate_sub),
        DRIVING(R.drawable.ic_speed, R.string.wc_driving, R.string.sh_driving_sub),
        ENERGY(R.drawable.ic_battery, R.string.dock_energy, R.string.sh_energy_sub);
        val bit get() = 1 shl ordinal
    }

    /** The pages chosen, never none. */
    fun chosen(prefs: Prefs): List<Page> = Page.entries.filter { prefs.simplePages and it.bit != 0 }.ifEmpty { Page.entries }

    /** The page shown when the car starts: the one chosen, or the first one when it is not among the pages any more. */
    fun start(prefs: Prefs): Page = chosen(prefs).let { pages -> pages.firstOrNull { it.ordinal == prefs.simpleStart } ?: pages.first() }

    /** [page] ticked or not; the last one stays. */
    fun toggle(prefs: Prefs, page: Page) {
        val now = chosen(prefs).fold(0) { m, p -> m or p.bit }
        val next = now xor page.bit
        if (next != 0) prefs.simplePages = next
    }

    fun setStart(prefs: Prefs, page: Page) { prefs.simpleStart = page.ordinal; current = null }

    /** The page in sight, kept while MG4Dash runs (the head unit starts again with the car): null until one was shown. */
    @Volatile internal var current: Page? = null
    /** The profile change [current] belongs to: another profile opens on its own page. */
    @Volatile internal var currentOf = -1
}

/**
 * The Simple home's pane on the driver's side (18/12): the climate, the driving and the energy, one at a time, changed by
 * a horizontal swipe or by the tabs at the bottom, each with its key value. One page only: no tabs, it has the whole pane.
 */
class SimplePane(private val a: Activity) {
    private val kit = Kit(a)
    private val prefs = Prefs(a)
    private val handler = Handler(Looper.getMainLooper())

    /** What [fill] built: the pages are built again when the choice changed in the settings. */
    private var builtFor = -1
    private val panel = kit.panel().apply { kit.dp(PAD).let { setPadding(it, it, it, it) } }
    private val swipe = SwipeBox(a, vertical = false, horizontal = true) { turn(it) }.apply { addView(panel, FrameLayout.LayoutParams(-1, -1)) }
    /** The page's block, then its tabs in the row along the bottom. */
    val view: LinearLayout = kit.column().apply { addView(swipe, kit.lp(-1, 0, 1f)) }

    private var pages: List<SimplePages.Page> = emptyList()
    internal var page = SimplePages.start(prefs)
        private set
    private val views = HashMap<SimplePages.Page, View>()
    private val tabs = HashMap<SimplePages.Page, Tab>()
    private var climate: ClimatePage? = null
    private var energy: EnergyPage? = null
    private var driving: DrivingCard? = null
    private var seen = false
    /** The climate page in sight: what starts and stops the readings of the temperature inside (#251). */
    private val climateShown = MutableStateFlow(false)
    /** The temperature inside as written; null: no source chosen for it, nothing shown. */
    private var insideText: String? = null

    init { fill() }

    /** While home is in sight: the temperature inside, read only when the climate page shows it. */
    suspend fun followInside() = climateShown.collectLatest { on ->
        if (on) CabinTemp.follow(a) { insideText = it; climate?.render(CarBridge.state.value) }
    }

    /** Back on home: the pages as chosen now. */
    fun refresh() { if (builtFor != key()) fill() }
    private fun key() = ((prefs.simplePages * 10 + prefs.simpleStart) * 4 + CarBridge.heatingKey(a)) * 2 + if (prefs.simpleHeating) 1 else 0

    /** Home in sight or not: the driving page only follows the car while shown. */
    fun shown(on: Boolean) { seen = on; driving?.shown(on && page == SimplePages.Page.DRIVING) }

    private fun fill() {
        driving?.shown(false)
        builtFor = key()
        panel.removeAllViews(); while (view.childCount > 1) view.removeViewAt(1); views.clear(); tabs.clear()
        pages = SimplePages.chosen(prefs)
        climate = null; energy = null; driving = null
        val holder = FrameLayout(a)
        for (p in pages) {
            val v: View = when (p) {
                SimplePages.Page.CLIMATE -> ClimatePage().also { climate = it }.view
                SimplePages.Page.DRIVING -> DrivingCard(a).apply { form = DrivingCard.Form.PANE }.also { driving = it }
                SimplePages.Page.ENERGY -> EnergyPage().also { energy = it }.view
            }
            views[p] = v
            holder.addView(v, FrameLayout.LayoutParams(-1, -1))
        }
        panel.addView(holder, kit.lp(-1, 0, 1f))
        if (pages.size > 1) view.addView(buildTabs(), kit.lp(-1, kit.dp(SimpleHome.BAR), t = SimpleHome.GAP))
        val start = SimplePages.current?.takeIf { it in pages && SimplePages.currentOf == Profiles.generation(a) } ?: SimplePages.start(prefs)
        show(start, 0)
        render(CarBridge.state.value)
        FadeOutline.applyTo(view)
    }

    private fun turn(by: Int) { pages.getOrNull(pages.indexOf(page) + by)?.let { show(it, by) } }

    /** [from]: where it comes from, +1 the right, -1 the left, 0 at once. */
    private fun show(p: SimplePages.Page, from: Int) {
        page = p; SimplePages.current = p; SimplePages.currentOf = Profiles.generation(a)
        views.forEach { (k, v) -> v.animate().cancel(); v.translationX = 0f; v.alpha = 1f; v.visibility = if (k == p) View.VISIBLE else View.GONE }
        if (from != 0) views[p]?.apply { translationX = from * kit.dp(60).toFloat(); alpha = 0f; animate().translationX(0f).alpha(1f).setDuration(180L).start() }
        driving?.shown(seen && p == SimplePages.Page.DRIVING)
        climateShown.value = p == SimplePages.Page.CLIMATE
        tabs.forEach { (k, t) -> t.light(k == p) }
    }

    fun render(s: VehicleState) {
        climate?.render(s); energy?.render(s)
        tabs[SimplePages.Page.CLIMATE]?.put(if (s.hvacOn == false) a.getString(R.string.sc_off) else VehicleState.tempLabel(s.driverTemp))
        tabs[SimplePages.Page.DRIVING]?.put(VehicleState.driveModeLabel(s.driveMode))
        tabs[SimplePages.Page.ENERGY]?.put(TrueSocStore.shownPercent(s)?.let { "$it %" } ?: "—")
    }

    // ── Tabs ──

    private inner class Tab(p: SimplePages.Page) {
        val icon = ImageView(a).apply { setImageResource(p.icon) }
        val text = kit.text("", TAB_SP).apply { typeface = app.mg4dash.ui.Fonts.medium }
        val view = kit.row().apply {
            gravity = Gravity.CENTER; isClickable = true; isFocusable = true
            contentDescription = a.getString(p.title)
            addView(icon, LinearLayout.LayoutParams(kit.dp(38), kit.dp(38)))
            addView(text, kit.lp(-2, -2, l = 10))
            setOnClickListener { if (page != p) show(p, pages.indexOf(p) - pages.indexOf(page)) }
            addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) post { fit() } }
        }

        /** The card around, styled with the home's others ([FadeOutline]); the lit look is the touch area's own. */
        val card = FrameLayout(a).apply {
            setBackgroundResource(R.drawable.bg_panel); elevation = kit.dp(6).toFloat()
            addView(view, FrameLayout.LayoutParams(-1, -1))
        }

        fun put(value: String) { if (text.text.toString() != value) { text.text = value; fit() } }

        /** A long word (a drive mode in some languages) a little smaller rather than cut. */
        private fun fit() {
            val room = view.width - kit.dp(38 + 10 + 2 * 10)
            if (room <= 0) return
            var sp = TAB_SP
            do { text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); sp -= 1f } while (sp >= TAB_MIN_SP && text.paint.measureText(text.text.toString()) > room)
        }

        fun light(on: Boolean) = simpleTab(view, icon, text, on)
    }

    private fun buildTabs(): View = kit.row().apply {
        pages.forEachIndexed { i, p -> addView(Tab(p).also { tabs[p] = it }.card, kit.lp(0, -1, 1f, l = if (i > 0) SimpleHome.GAP else 0)) }
    }

    // ── Climate ──

    /** Press = one step when the finger leaves (a swipe starting here changes nothing); hold = repeat. */
    private fun stepButton(icon: Int, h: Int, tint: Int, hold: (() -> Unit)?, step: () -> Unit): ImageButton =
        kit.roundButton(icon, STEP, tint) { step() }.apply {
            layoutParams = LinearLayout.LayoutParams(kit.dp(STEP), kit.dp(h))
            val p = kit.dp(h) / 4; setPadding(p, p, p, p)
            if (hold != null) { setOnLongClickListener { hold(); true }; return@apply }
            var repeated = false
            val repeat = object : Runnable { override fun run() { repeated = true; step(); handler.postDelayed(this, 350) } }
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { v.isPressed = true; repeated = false; handler.postDelayed(repeat, 500) }
                    MotionEvent.ACTION_UP -> { v.isPressed = false; handler.removeCallbacks(repeat); if (!repeated) v.performClick() }
                    MotionEvent.ACTION_CANCEL -> { v.isPressed = false; handler.removeCallbacks(repeat) }
                }
                true
            }
        }

    private inner class ClimatePage {
        private val temp = kit.text("—", 96f, light = true).apply { gravity = Gravity.CENTER; typeface = Themes.valueFont(a) }
        private val state = kit.text("", 28f, R.color.text_sub).apply { gravity = Gravity.CENTER }
        /** The temperature inside, on a line of its own under the state, only with a source chosen for it (#251). */
        private val inside = kit.text("", 28f, R.color.text_sub).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        private val box = kit.column().apply { gravity = Gravity.CENTER; isClickable = true; addView(temp, kit.lp(-1, -2)); addView(state, kit.lp(-1, -2, t = -16)); addView(inside, kit.lp(-1, -2)) }
        private val fanIcon = ImageView(a).apply { setImageResource(R.drawable.ic_fan); setColorFilter(kit.color(R.color.text_sub)) }
        private val fanSpaceL = View(a).apply { visibility = View.GONE }
        private val fanSpaceR = View(a).apply { visibility = View.GONE }
        private val gauge = SegmentedGauge(a).apply { segments = VehicleState.FAN_MAX; onSegmentPick = { if (isEnabled) CarBridge.setFanLevel(it + 1) } }
        private val fan = kit.text("—", 44f).apply { gravity = Gravity.CENTER }
        private val power = cell(R.drawable.ic_power, R.string.cd_power) { CarBridge.togglePower() }.apply {
            setOnLongClickListener { if (prefs.climateHoldEnabled) { app.mg4dash.climate.ClimateHoldPanel.show(a); true } else false }
        }
        private val mode = word(R.string.chip_auto) {
            if (app.mg4dash.climate.AcCycle.active.value) {
                app.mg4dash.climate.AcCycle.stop(a); app.mg4dash.climate.AcCycle.paint(it)
            } else cycleMode()
        }.apply {
            setOnLongClickListener {
                app.mg4dash.climate.AcCycle.start(a); app.mg4dash.climate.AcCycle.paint(this); true
            }
        }
        private val flow = cell(R.drawable.ic_flow_face, R.string.cl_face) { cycleFlow() }
        private val recirc = cell(R.drawable.ic_air_outside, R.string.cl_recirc) { CarBridge.toggleRecirc() }
        private val recircAuto = kit.text("A", 18f).apply { visibility = View.GONE }
        private val seats = prefs.simpleHeating && CarBridge.seatsShown(a)
        private val wheel = prefs.simpleHeating && CarBridge.wheelShown(a)
        private val seatL = if (seats) cell(R.drawable.ic_seat_heat_0, R.string.pf_seat_left, heat = true) { CarBridge.stepSeatHeat(true) } else null
        private val seatR = if (seats) cell(R.drawable.ic_seat_heat_0, R.string.pf_seat_right, heat = true) { CarBridge.stepSeatHeat(false) }.apply { getChildAt(0).scaleX = -1f } else null
        private val wheelHeat = if (wheel) cell(R.drawable.ic_wheel_heat, R.string.cl_wheel_heat, heat = true) { CarBridge.toggleWheelHeat() } else null
        private val eco = if ((seats || wheel) && CarBridge.ecoShown) word(R.string.cl_eco) { CarBridge.toggleEco() } else null
        val view = kit.column()

        init {
            recirc.addView(recircAuto, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { rightMargin = kit.dp(14); topMargin = kit.dp(8) })
            box.setOnClickListener { openClimate() }
            box.setOnLongClickListener {
                TempCalibration.show(a, onChange = { this@SimplePane.render(CarBridge.state.value) }) {
                    if (CarBridge.heatingShown(a)) toggle(a.getString(R.string.st_heated), a.getString(R.string.sh_heating_desc), { prefs.simpleHeating }) {
                        prefs.simpleHeating = it; this@SimplePane.refresh(); this@SimplePane.render(CarBridge.state.value)
                    }
                }
                true
            }
            view.addView(kit.row().apply {
                addView(stepButton(R.drawable.ic_minus, 110, R.color.accent_cold, null) { CarBridge.stepTemp(-1) })
                addView(box, kit.lp(0, kit.dp(BOX), 1f))
                addView(stepButton(R.drawable.ic_plus, 110, R.color.accent_heat, null) { CarBridge.stepTemp(1) })
            }, kit.lp(-1, -2))
            gap()
            view.addView(kit.row().apply {
                addView(stepButton(R.drawable.ic_minus, 100, R.color.icon, { CarBridge.stepFan(VehicleState.FAN_MIN - level()) }) {
                    // Below 1: off
                    val s = CarBridge.state.value
                    if (s.hvacOn == true && s.autoOn != true && (s.fanSpeed ?: 0) <= VehicleState.FAN_MIN) CarBridge.togglePower() else CarBridge.stepFan(-1)
                })
                addView(fanSpaceL, kit.lp(0, 1, 1f))
                addView(fanIcon, kit.lp(kit.dp(36), kit.dp(36), l = 12))
                addView(gauge, kit.lp(0, kit.dp(100), 1f, l = 10))
                addView(fan, kit.lp(kit.dp(54), -2, l = 4, r = 4))
                addView(fanSpaceR, kit.lp(0, 1, 1f))
                addView(stepButton(R.drawable.ic_plus, 100, R.color.icon, { CarBridge.stepFan(VehicleState.FAN_MAX - level()) }) { CarBridge.stepFan(1) })
            }, kit.lp(-1, -2))
            gap()
            val row1 = listOf<View>(power, mode, flow, recirc)
            val row2 = if (seats || wheel) listOfNotNull<View>(seatL, wheelHeat, seatR, eco) else emptyList()
            val rows = if (row2.isNotEmpty()) listOf(row1, row2) else listOf(row1)
            val rowHeight = kit.dp(if (rows.size == 1) 116 else 100)
            for ((n, line) in rows.withIndex())
                view.addView(kit.row().apply {
                    isBaselineAligned = false
                    line.forEachIndexed { i, v -> addView(v, kit.lp(0, rowHeight, 1f, l = if (i > 0) 8 else 0)) }
                }, kit.lp(-1, -2, t = if (n > 0) 8 else 0))
        }

        private fun gap() = view.addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
        private fun level() = CarBridge.state.value.fanSpeed ?: VehicleState.FAN_MIN
        private fun openClimate() = app.mg4dash.MainActivity.openPage(a, Dock.Page.CLIMATE)

        private fun cell(icon: Int, name: Int, heat: Boolean = false, onClick: () -> Unit) = FrameLayout(a).apply {
            setBackgroundResource(if (heat) R.drawable.bg_chip_heat else R.drawable.bg_chip); isClickable = true; isFocusable = true
            contentDescription = a.getString(name)
            addView(ImageView(a).apply {
                setImageResource(icon); isDuplicateParentStateEnabled = true
                imageTintList = ContextCompat.getColorStateList(a, if (heat) R.color.chip_text_heat else R.color.chip_text)
            }, FrameLayout.LayoutParams(kit.dp(52), kit.dp(52), Gravity.CENTER))
            setOnClickListener { onClick() }
        }
        private fun word(label: Int, onClick: (TextView) -> Unit): TextView = kit.toggleTile(a.getString(label)) {}.apply {
            setPadding(kit.dp(8), 0, kit.dp(8), 0); FitText.apply(this, 30f, 20f)
            setOnClickListener { onClick(this) }
        }

        /** AUTO → A/C → A/C off → AUTO. If climate is off, turns it on in AUTO. */
        private fun cycleMode() {
            val s = CarBridge.state.value
            when {
                s.hvacOn != true -> CarBridge.startInAuto()
                s.autoOn == true -> { CarBridge.toggleAuto(); if (s.acOn != true) CarBridge.toggleAc() }
                s.acOn == true -> CarBridge.toggleAc()
                else -> CarBridge.toggleAuto()
            }
        }

        /** Standard 5-step car cycle: Face → Face+Feet → Feet → Feet+Screen → Screen → Face. */
        private fun cycleFlow() {
            val next = when (CarBridge.state.value.fanDirection) { 0 -> 1; 1 -> 2; 2 -> 3; 3 -> 4; else -> 0 }
            CarBridge.setFanDirection(next)
        }

        fun render(s: VehicleState) {
            val on = s.hvacOn == true; val known = s.connected && s.hvacOn != null
            temp.put(if (on || s.driverTemp != null) VehicleState.tempLabel(s.driverTemp) else a.getString(R.string.no_data))
            temp.putColor(kit.color(if (on) R.color.text_value else R.color.text_disabled))
            val climMode = if (on) ShortcutTiles.climateMode(a, s, always = true)?.second else if (known) a.getString(R.string.sc_off) else null
            state.put(climMode.orEmpty())
            val insideVis = if (insideText != null) View.VISIBLE else View.GONE
            if (inside.visibility != insideVis) inside.visibility = insideVis
            inside.put(insideText?.let { a.getString(R.string.cl_inside, it) })
            kit.dp(if (insideText != null) BOX + 34 else BOX).let { h -> if (box.layoutParams.height != h) box.layoutParams = box.layoutParams.apply { height = h } }
            val auto = on && (s.autoOn == true || s.fanSpeed == app.mg4dash.car.LegacyCar.FAN_AUTO)
            val realFan = s.fanSpeed?.takeIf { it in 0..VehicleState.FAN_MAX }
            gauge.value = if (on && !auto) realFan ?: -1 else 0
            val gaugeVis = if (auto) View.GONE else View.VISIBLE
            if (gauge.visibility != gaugeVis) gauge.visibility = gaugeVis
            val spaceVis = if (auto) View.VISIBLE else View.GONE
            if (fanSpaceL.visibility != spaceVis) fanSpaceL.visibility = spaceVis
            if (fanSpaceR.visibility != spaceVis) fanSpaceR.visibility = spaceVis
            (fanIcon.layoutParams as LinearLayout.LayoutParams).let { lp ->
                val ml = kit.dp(if (auto) 0 else 12)
                if (lp.leftMargin != ml) { lp.leftMargin = ml; fanIcon.layoutParams = lp }
            }
            fanIcon.putTint(kit.color(if (auto) R.color.fan else R.color.text_sub))
            (fan.layoutParams as LinearLayout.LayoutParams).let { lp ->
                val w = if (auto) LinearLayout.LayoutParams.WRAP_CONTENT else kit.dp(54)
                val ml = kit.dp(if (auto) 14 else 4)
                val mr = kit.dp(if (auto) 0 else 4)
                if (lp.width != w || lp.leftMargin != ml || lp.rightMargin != mr) {
                    lp.width = w; lp.leftMargin = ml; lp.rightMargin = mr; fan.layoutParams = lp
                }
            }
            fan.put(when {
                !on -> "0"
                auto -> a.getString(R.string.chip_auto)
                else -> realFan?.toString() ?: "—"
            })
            fan.putColor(kit.color(if (auto) R.color.fan else if (on) R.color.text_value else R.color.text_disabled))
            power.isSelected = on
            when {
                on && s.autoOn == true -> { mode.put(a.getString(R.string.chip_auto)); mode.isSelected = true }
                on && s.acOn == true -> { mode.put(a.getString(R.string.chip_ac)); mode.isSelected = true }
                else -> { mode.put(a.getString(R.string.chip_ac)); mode.isSelected = false }
            }
            app.mg4dash.climate.AcCycle.paint(mode)
            val (flowIcon, flowDesc) = when (s.fanDirection) {
                0 -> R.drawable.ic_flow_face to a.getString(R.string.cl_face)
                1 -> R.drawable.ic_flow_face_feet to "${a.getString(R.string.cl_face)} + ${a.getString(R.string.cl_feet)}"
                2 -> R.drawable.ic_flow_feet to a.getString(R.string.cl_feet)
                3 -> R.drawable.ic_flow_feet_screen to "${a.getString(R.string.cl_feet)} + ${a.getString(R.string.cl_windshield)}"
                4 -> R.drawable.ic_flow_screen to a.getString(R.string.cl_windshield)
                5 -> R.drawable.ic_flow_all to "${a.getString(R.string.cl_face)} + ${a.getString(R.string.cl_feet)} + ${a.getString(R.string.cl_windshield)}"
                6 -> R.drawable.ic_flow_face_screen to "${a.getString(R.string.cl_face)} + ${a.getString(R.string.cl_windshield)}"
                7 -> R.drawable.ic_flow_face_feet to "${a.getString(R.string.cl_face)} + ${a.getString(R.string.cl_feet)}"
                else -> R.drawable.ic_flow_face to a.getString(R.string.cl_face)
            }
            flow.isSelected = on && s.fanDirection != null
            if (flow.tag != flowIcon) flow.tag = flowIcon
            (flow.getChildAt(0) as ImageView).putImage(flowIcon)
            flow.contentDescription = flowDesc
            recirc.isSelected = s.recirc == 0 || s.recirc == 2
            (recirc.getChildAt(0) as ImageView).putImage(if (s.recirc == 0) R.drawable.ic_air_recirc else R.drawable.ic_air_outside)
            val recircAutoVis = if (s.recirc == 2) View.VISIBLE else View.GONE
            if (recircAuto.visibility != recircAutoVis) recircAuto.visibility = recircAutoVis
            recircAuto.putColor(Soft.onLit(a, kit.color(R.color.accent_action)))
            recirc.contentDescription = a.getString(when (s.recirc) { 0 -> R.string.rc_inner; 2 -> R.string.rc_auto; else -> R.string.rc_outer })
            fun heat(v: FrameLayout?, level: Int?, seat: Boolean) {
                v ?: return
                v.isSelected = (level ?: 0) > 0
                if (seat) (v.getChildAt(0) as ImageView).putImage(when (level) { 1 -> R.drawable.ic_seat_heat_1; 2 -> R.drawable.ic_seat_heat_2; 3 -> R.drawable.ic_seat_heat_3; else -> R.drawable.ic_seat_heat_0 })
            }
            heat(seatL, s.seatHeatL, true); heat(seatR, s.seatHeatR, true); heat(wheelHeat, s.wheelHeat, false)
            eco?.isSelected = s.ecoOn == true
            listOfNotNull<View>(power, mode, flow, recirc, eco, gauge).forEach { if (it.isEnabled != known) it.isEnabled = known }
            val alpha = if (known) 1f else 0.6f
            if (view.alpha != alpha) view.alpha = alpha
        }
    }

    // ── Energy ──

    private inner class EnergyPage {
        private val soc = kit.text("—", 150f, light = true).apply { gravity = Gravity.CENTER }
        private val range = kit.text("—", 56f)
        private val bar = LimitBar(a).apply { drag.chosen = { ChargeLimit.set(a, it) } }
        private val line = kit.text("", 28f, R.color.text_sub).apply { gravity = Gravity.CENTER }
        private val trip = tile(R.string.sh_trip)
        private val cons = tile(R.string.wc_consumption)
        val view = kit.column().apply { isClickable = true; setOnClickListener { app.mg4dash.MainActivity.openPage(a, Dock.Page.ENERGY) } }

        init {
            bar.reachedFrom(view)
            view.addView(soc, kit.lp(-1, -2))
            view.addView(kit.row().apply {
                gravity = Gravity.CENTER
                addView(ImageView(a).apply { setImageResource(R.drawable.ic_road); setColorFilter(kit.color(R.color.text_sub)) }, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
                addView(range, kit.lp(-2, -2, l = 14))
            }, kit.lp(-1, -2))
            gap()
            view.addView(bar, kit.lp(-1, kit.dp(LimitBar.HEIGHT)))
            view.addView(line, kit.lp(-1, -2, t = 10))
            gap()
            view.addView(kit.row().apply {
                addView(trip.first, kit.lp(0, kit.dp(170), 1f)); addView(cons.first, kit.lp(0, kit.dp(170), 1f, l = 10))
            }, kit.lp(-1, -2))
        }

        private fun gap() = view.addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))

        /** A title, a large value, a line under it. */
        private fun tile(title: Int): Pair<LinearLayout, Pair<TextView, TextView>> {
            val value = kit.text("—", 48f, light = true); val under = kit.text("", 28f, R.color.text_sub)
            val box = kit.column().apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(20), 0, kit.dp(12), 0)
                background = GradientDrawable().apply { corners(a, kit.dp(14).toFloat()); setColor(kit.color(R.color.button_idle)); edge(a, 1, kit.color(R.color.panel_border)) }
                addView(kit.text(a.getString(title), 28f, R.color.text_title).also { FitText.apply(it, 28f, 20f) }, kit.lp(-1, -2))
                addView(value, kit.lp(-1, -2, t = 6)); addView(under, kit.lp(-1, -2, t = 2))
            }
            return box to (value to under)
        }

        fun render(s: VehicleState) {
            val pct = TrueSocStore.shownPercent(s)
            soc.put(pct?.let { "$it %" } ?: "— %")
            range.put(s.rangeKm?.let { Units.distText(a, it.toFloat()) } ?: "— ${Units.distUnit(a)}")
            // The limit where the car has one, as on the Energy page: slid with a finger, so its handle is there at 100 % too
            val limit = prefs.chargeLimit.takeIf { ChargeLimit.offered(a) }
            bar.show(pct, limit, VehicleState.isCharging(s.chargeStatus), movable = true)
            val arrival = NavRepo.nav.value?.arrivalBattery
            // Both on the line: 100 % gives way to the arrival
            line.put(listOfNotNull(limit?.takeIf { it < 100 || arrival == null }?.let { a.getString(R.string.sh_limit, it) }, arrival?.let { a.getString(R.string.sh_arrival, it) }).joinToString(" · "))
            val lineVis = if (line.text.isEmpty()) View.GONE else View.VISIBLE
            if (line.visibility != lineVis) line.visibility = lineVis
            val t = TripLog.current.value
            trip.second.first.put(t?.let { Units.distText(a, it.km) } ?: "—")
            trip.second.second.put(t?.let { ChargeText.minutes(a, it.minutes) } ?: "")
            cons.second.first.put(EnergyMonitor.sinceStart.value.per100?.let { Units.consText(a, it) } ?: "—")
            cons.second.second.put(Units.consUnit(a))
        }
    }

    private companion object {
        const val PAD = 16
        const val TAB_SP = 30f
        const val TAB_MIN_SP = 20f
        const val STEP = 110
        /** Height of the set temperature with its state. */
        const val BOX = 130
    }
}
