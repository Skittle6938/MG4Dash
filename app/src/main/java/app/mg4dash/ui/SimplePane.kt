package app.mg4dash.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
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
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.energy.TripLog
import app.mg4dash.map.NavRepo
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.system.Firmware
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units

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

    init { fill() }

    /** Back on home: the pages as chosen now. */
    fun refresh() { if (builtFor != key()) fill() }
    private fun key() = prefs.simplePages * 10 + prefs.simpleStart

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
        val text = kit.text("", TAB_SP).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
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
        private val fan = kit.text("—", 64f, light = true).apply { gravity = Gravity.CENTER; typeface = Themes.valueFont(a) }
        private val fanIcon = ImageView(a).apply { setImageResource(R.drawable.ic_fan); setColorFilter(kit.color(R.color.text_sub)) }
        private val fanLabel = kit.text(a.getString(R.string.cl_fan), 28f, R.color.text_sub).apply { gravity = Gravity.CENTER }
        private val gauge = SegmentedGauge(a).apply {
            segments = VehicleState.FAN_MAX
            setPadding(0, kit.dp(16), 0, kit.dp(16))
            onSegmentPick = { CarBridge.setFanLevel(it + 1) }
        }
        private val power = cell(R.drawable.ic_power, R.string.cd_power, 50) { CarBridge.togglePower() }.apply {
            setOnLongClickListener { if (prefs.climateHoldEnabled) { app.mg4dash.climate.ClimateHoldPanel.show(a); true } else false }
        }
        private val mode = word(R.string.chip_auto) {
            if (app.mg4dash.climate.AcCycle.active.value) {
                app.mg4dash.climate.AcCycle.stop(a); app.mg4dash.climate.AcCycle.paint(it)
            } else cycleMode()
        }.apply {
            FitText.apply(this, 28f, 16f)
            setOnLongClickListener {
                app.mg4dash.climate.AcCycle.start(a); app.mg4dash.climate.AcCycle.paint(this); true
            }
        }
        private val flow = cell(R.drawable.ic_flow_face, R.string.cl_face, 54) { cycleFlow() }
        private val recirc = word(R.string.rc_outer) { CarBridge.toggleRecirc() }.apply {
            gravity = Gravity.CENTER
            compoundDrawablePadding = kit.dp(4)
            setPadding(kit.dp(6), kit.dp(14), kit.dp(6), kit.dp(10))
            FitText.apply(this, 22f, 12f)
        }
        private val topGap = View(a)
        private val midGap = View(a)
        private lateinit var tempRow: LinearLayout
        private lateinit var fanBlock: LinearLayout
        private var heroState: Int = -1
        val view = kit.column()

        init {
            val box = kit.column().apply { gravity = Gravity.CENTER; isClickable = true; addView(temp, kit.lp(-1, -2)); addView(state, kit.lp(-1, -2, t = -16)) }
            box.setOnClickListener { openClimate() }
            box.setOnLongClickListener { TempCalibration.show(a) { render(CarBridge.state.value) }; true }
            tempRow = kit.row().apply {
                addView(stepButton(R.drawable.ic_minus, 110, R.color.accent_cold, null) { CarBridge.stepTemp(-1) })
                addView(box, kit.lp(0, -2, 1f))
                addView(stepButton(R.drawable.ic_plus, 110, R.color.accent_heat, null) { CarBridge.stepTemp(1) })
            }
            val fanSub = kit.row().apply {
                gravity = Gravity.CENTER
                addView(fanIcon, kit.lp(kit.dp(24), kit.dp(24)))
                addView(fanLabel, kit.lp(-2, -2, l = 8))
            }
            val fanBox = kit.column().apply {
                gravity = Gravity.CENTER; isClickable = true
                addView(fan, kit.lp(-1, -2))
                addView(fanSub, kit.lp(-2, -2, t = -10))
                setOnClickListener { openClimate() }
            }
            fanBlock = kit.column().apply {
                addView(kit.row().apply {
                    addView(stepButton(R.drawable.ic_minus, 100, R.color.fan, { CarBridge.stepFan(VehicleState.FAN_MIN - level()) }) {
                        // Below 1: off
                        val s = CarBridge.state.value
                        if (s.hvacOn == true && s.autoOn != true && (s.fanSpeed ?: 0) <= VehicleState.FAN_MIN) CarBridge.togglePower() else CarBridge.stepFan(-1)
                    })
                    addView(fanBox, kit.lp(0, -2, 1f))
                    addView(stepButton(R.drawable.ic_plus, 100, R.color.fan, { CarBridge.stepFan(VehicleState.FAN_MAX - level()) }) { CarBridge.stepFan(1) })
                }, kit.lp(-1, -2))
                addView(gauge, kit.lp(-1, kit.dp(52), t = 8))
            }
            view.addView(topGap, LinearLayout.LayoutParams(1, 0, 1f))
            view.addView(tempRow, kit.lp(-1, -2))
            view.addView(midGap, LinearLayout.LayoutParams(1, 0, 1f))
            view.addView(fanBlock, kit.lp(-1, -2))
            gap()
            val actions = listOf<View>(power, mode, flow, recirc)
            view.addView(kit.row().apply {
                isBaselineAligned = false
                actions.forEachIndexed { i, v -> addView(v, kit.lp(0, kit.dp(116), 1f, l = if (i > 0) 10 else 0)) }
            }, kit.lp(-1, -2))
        }

        private fun gap() = view.addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
        private fun level() = CarBridge.state.value.fanSpeed ?: VehicleState.FAN_MIN
        private fun openClimate() = a.startActivity(Intent(a, ClimateActivity::class.java))

        private fun cell(icon: Int, name: Int, iconDp: Int = 52, onClick: () -> Unit) = FrameLayout(a).apply {
            setBackgroundResource(R.drawable.bg_chip); isClickable = true; isFocusable = true
            contentDescription = a.getString(name)
            addView(ImageView(a).apply {
                setImageResource(icon); isDuplicateParentStateEnabled = true
                imageTintList = ContextCompat.getColorStateList(a, R.color.chip_text)
            }, FrameLayout.LayoutParams(kit.dp(iconDp), kit.dp(iconDp), Gravity.CENTER))
            setOnClickListener { onClick() }
        }
        private fun word(label: Int, onClick: (TextView) -> Unit): TextView = kit.toggleTile(a.getString(label)) {}.apply {
            setPadding(kit.dp(8), 0, kit.dp(8), 0)
            setOnClickListener { onClick(this) }
        }

        /** Auto → A/C → Fan (vent only) → Auto. If off, turns climate on in Auto. */
        private fun cycleMode() {
            val s = CarBridge.state.value
            when {
                s.hvacOn != true -> { CarBridge.setHvac(true); if (s.autoOn != true) CarBridge.toggleAuto() }
                s.autoOn == true -> { CarBridge.toggleAuto(); if (s.acOn != true) CarBridge.toggleAc() }
                s.acOn == true -> CarBridge.toggleAc()
                else -> CarBridge.toggleAuto()
            }
        }

        /** Standard 5-step car cycle: Face → Face+Feet → Feet → Feet+Screen → Screen. */
        private fun cycleFlow() {
            val cur = CarBridge.state.value.fanDirection
            val next = when (cur) { 0 -> 1; 1 -> 2; 2 -> 3; 3 -> 4; else -> 0 }
            CarBridge.setFanDirection(next)
        }

        fun render(s: VehicleState) {
            val on = s.hvacOn == true; val known = s.connected && s.hvacOn != null
            // 0 = A/C (both temp + fan), 1 = AUTO/OFF (temp hero), 2 = Fan only (fan hero)
            val layoutMode = when {
                !on || s.autoOn == true -> 1
                s.acOn != true -> 2
                else -> 0
            }
            if (heroState != layoutMode) {
                heroState = layoutMode
                topGap.visibility = if (layoutMode == 0) View.GONE else View.VISIBLE
                tempRow.visibility = if (layoutMode == 2) View.GONE else View.VISIBLE
                midGap.visibility = if (layoutMode == 0) View.VISIBLE else View.GONE
                fanBlock.visibility = if (layoutMode == 1) View.GONE else View.VISIBLE
                temp.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (layoutMode == 1) 132f else 96f)
                fan.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (layoutMode == 2) 124f else 64f)
                (gauge.layoutParams as LinearLayout.LayoutParams).topMargin = kit.dp(if (layoutMode == 2) 20 else 8)
                gauge.requestLayout()
            }

            temp.put(if (on || s.driverTemp != null) VehicleState.tempLabel(s.driverTemp) else a.getString(R.string.no_data))
            temp.setTextColor(kit.color(if (on) R.color.text_value else R.color.text_disabled))
            val climMode = if (on) ShortcutTiles.climateMode(a, s, always = true)?.second else if (known) a.getString(R.string.sc_off) else null
            state.put(climMode.orEmpty())

            gauge.value = if (on) s.fanSpeed ?: -1 else 0
            fan.put(if (!on) "0" else s.fanSpeed?.toString() ?: "—")
            val autoFan = on && s.autoOn == true
            fan.setTextColor(kit.color(if (autoFan) R.color.fan else if (on) R.color.text_value else R.color.text_disabled))
            fanIcon.setColorFilter(kit.color(if (autoFan) R.color.fan else R.color.text_sub))
            fanLabel.put(a.getString(if (autoFan) R.string.chip_auto else R.string.cl_fan))
            fanLabel.setTextColor(kit.color(if (autoFan) R.color.fan else R.color.text_sub))

            power.isSelected = on
            when {
                s.autoOn == true -> { mode.put(a.getString(R.string.chip_auto)); mode.isSelected = on }
                s.acOn == true -> { mode.put(a.getString(R.string.chip_ac)); mode.isSelected = on }
                else -> { mode.put(a.getString(R.string.cl_fan)); mode.isSelected = false }
            }
            app.mg4dash.climate.AcCycle.paint(mode)

            val (flowIcon, flowDesc) = when (s.fanDirection) {
                0 -> R.drawable.ic_flow_face to a.getString(R.string.cl_face)
                1 -> R.drawable.ic_flow_face_feet to "${a.getString(R.string.cl_face)} + ${a.getString(R.string.cl_feet)}"
                2 -> R.drawable.ic_flow_feet to a.getString(R.string.cl_feet)
                3 -> R.drawable.ic_flow_feet_screen to "${a.getString(R.string.cl_feet)} + ${a.getString(R.string.cl_windshield)}"
                4 -> R.drawable.ic_flow_screen to a.getString(R.string.cl_windshield)
                5 -> R.drawable.ic_flow_face_feet to a.getString(R.string.cl_face)
                6 -> R.drawable.ic_flow_feet_screen to a.getString(R.string.cl_windshield)
                else -> R.drawable.ic_flow_face to a.getString(R.string.cl_face)
            }
            if (flow.tag != flowIcon) {
                flow.tag = flowIcon
                (flow.getChildAt(0) as ImageView).setImageResource(flowIcon)
            }
            flow.contentDescription = flowDesc

            val (recircIcon, recircLabel) = when (s.recirc) {
                0 -> R.drawable.ic_air_recirc to R.string.rc_inner
                2 -> R.drawable.ic_air_outside to R.string.rc_auto
                else -> R.drawable.ic_air_outside to R.string.rc_outer
            }
            recirc.isSelected = s.recirc == 0
            recirc.put(a.getString(recircLabel))
            if (recirc.tag != recircIcon) {
                recirc.tag = recircIcon
                val d = ContextCompat.getDrawable(a, recircIcon)?.mutate()
                d?.setBounds(0, 0, kit.dp(38), kit.dp(38))
                d?.setTintList(recirc.textColors)
                recirc.setCompoundDrawables(null, d, null, null)
            }

            listOf<View>(power, mode, flow, recirc, gauge).forEach { it.isEnabled = known }
            view.alpha = if (known) 1f else 0.6f
        }
    }

    // ── Energy ──

    private inner class EnergyPage {
        private val soc = kit.text("—", 150f, light = true).apply { gravity = Gravity.CENTER }
        private val range = kit.text("—", 56f)
        private val bar = LimitBar(a)
        private val line = kit.text("", 28f, R.color.text_sub).apply { gravity = Gravity.CENTER }
        private val trip = tile(R.string.sh_trip)
        private val cons = tile(R.string.wc_consumption)
        val view = kit.column().apply { isClickable = true; setOnClickListener { a.startActivity(Intent(a, EnergyActivity::class.java)) } }

        init {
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
            // The limit only where the car applies it, as on the Energy page
            val limit = prefs.chargeLimit.takeIf { Firmware.nativeChargeLimit && it in 1..99 }
            bar.show(pct, limit, VehicleState.isCharging(s.chargeStatus))
            val arrival = NavRepo.nav.value?.arrivalBattery
            line.put(listOfNotNull(limit?.let { a.getString(R.string.sh_limit, it) }, arrival?.let { a.getString(R.string.sh_arrival, it) }).joinToString(" · "))
            line.visibility = if (line.text.isEmpty()) View.GONE else View.VISIBLE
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
    }
}

/** The battery in a 28 dp bar: green, orange below 30 %, red below 15 %, with a line at the charge limit. */
class LimitBar(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val off = Themes.color(context, R.color.gauge_off)
    private val mark = Themes.color(context, R.color.text_value)
    private var soc = 0; private var limit: Int? = null; private var charging = false; private var colour: Int? = null

    /** [tint]: the fill's colour, else the level's. */
    fun show(soc: Int?, limit: Int?, charging: Boolean, tint: Int? = null) {
        if (this.soc == (soc ?: 0) && this.limit == limit && this.charging == charging && colour == tint) return
        this.soc = soc ?: 0; this.limit = limit; this.charging = charging; colour = tint; invalidate()
    }

    override fun onDraw(c: Canvas) {
        val h = 28 * d; val top = (height - h) / 2; val w = width.toFloat(); val r = h / 2
        paint.color = off
        c.drawRoundRect(0f, top, w, top + h, r, r, paint)
        if (soc > 0) {
            paint.color = colour ?: Themes.color(context, when { charging || soc >= 30 -> R.color.accent_energy; soc >= 15 -> R.color.accent_heat; else -> R.color.accent_danger })
            c.drawRoundRect(0f, top, maxOf(w * soc / 100, h), top + h, r, r, paint)
        }
        limit?.let {
            val x = w * it / 100; paint.color = mark
            c.drawRoundRect(x - 2 * d, 0f, x + 2 * d, height.toFloat(), 2 * d, 2 * d, paint)
        }
    }

    companion object { /** The bar and its line, which is taller. */ const val HEIGHT = 40 }
}
