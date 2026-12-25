package app.mg4dash.pages

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargePlaces
import app.mg4dash.energy.ChargeSession
import app.mg4dash.system.Prefs
import app.mg4dash.ui.ChargeButton
import app.mg4dash.ui.ChargeChart
import app.mg4dash.ui.ChargePrice
import app.mg4dash.ui.ChargeText
import app.mg4dash.ui.PageActivity
import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.TripText
import app.mg4dash.ui.caps
import app.mg4dash.ui.titleSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The live charge page (design A3 chosen by the owner, 01/12/2026), from the energy card, the Energy page or a plugging in:
 * eight figures on the left, the power curve on the right (by the % for a fast charge, by the time otherwise, a button to
 * switch, Q2), the last charge at the same place dashed (Q3), the limit (where the car has one), the price and the
 * charge button (Stop or Charge, Stop or Start V2L). Opened from the history ([EXTRA_ID]), or after the charge, it shows
 * that session's summary the same way.
 */
class ChargeActivity : PageActivity() {
    companion object { const val EXTRA_ID = "charge_id" }

    override val enlargedWhenBig: Boolean get() = false
    override val pageTitle get() = getString(R.string.chg_page_title)
    override val page = app.mg4dash.ui.Dock.Page.ENERGY

    private lateinit var prefs: Prefs
    private lateinit var badge: TextView
    private lateinit var headTitle: TextView
    private lateinit var headPlace: TextView
    private lateinit var limitChip: TextView
    private lateinit var priceChip: TextView
    private lateinit var actionChip: TextView
    /** The label pressed and when: the button waits for the car to follow (a few seconds). */
    private var pressed: String? = null
    private var pressedAt = 0L
    private lateinit var chart: ChargeChart
    private lateinit var chartTitle: TextView
    private lateinit var legend: TextView
    private lateinit var bySocBtn: TextView
    private lateinit var byTimeBtn: TextView
    private lateinit var switchRow: LinearLayout
    private val tiles = mutableListOf<Tile>()

    /** The session asked for (history), or null: the one in progress, else the last one. */
    private var wanted: Long? = null
    private var shown: ChargeSession? = null
    private var compareFor: Long? = null

    private inner class Tile(highlight: Boolean) {
        val view: LinearLayout = kit.column().apply {
            background = GradientDrawable().apply {
                corners(this@ChargeActivity, kit.dp(16).toFloat())
                setColor(kit.color(R.color.panel_raised)); edge(this@ChargeActivity, 1, kit.color(R.color.panel_border))
            }
            setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(10))
        }
        val title: TextView = kit.text("", 13f, R.color.text_title).apply { titleSpacing = .12f; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }
        // A long value ("385 V · 285 A") gets smaller to fit, rather than cut
        val value: TextView = kit.text("—", 32f, light = true).apply {
            isSingleLine = true
            setAutoSizeTextTypeUniformWithConfiguration(16, 32, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        val sub: TextView = kit.text("", 14f, R.color.text_sub).apply {
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
            setAutoSizeTextTypeUniformWithConfiguration(11, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        var accent: Int? = null
            set(v) {
                field = v
                (view.background as GradientDrawable).apply {
                    if (v != null) { setColor((v and 0x00FFFFFF) or (0x24 shl 24)); edge(this@ChargeActivity, kit.dp(2), (v and 0x00FFFFFF) or (0x90 shl 24)) }
                    else { setColor(kit.color(R.color.panel_raised)); edge(this@ChargeActivity, 1, kit.color(R.color.panel_border)) }
                }
                value.setTextColor(v ?: kit.color(R.color.text_value))
            }
        init {
            view.addView(title)
            view.addView(value, kit.lp(-1, kit.dp(44), t = 4))
            view.addView(LinearLayout(this@ChargeActivity), kit.lp(-1, 0, 1f))
            view.addView(sub)
            if (highlight) accent = null
        }
        fun set(t: String, v: CharSequence, s: String) { title.text = t.caps(this@ChargeActivity); value.text = v; sub.text = s }
    }

    private fun setBySoc(v: Boolean) {
        if (shown?.kind == ChargeKind.AC) prefs.chargeBySocAc = v else prefs.chargeBySoc = v
        paint()
    }

    private fun chip(label: String, color: Int = R.color.text_value, onClick: () -> Unit) = kit.text(label, 16f, color).apply {
        gravity = Gravity.CENTER; isSingleLine = true; titleSpacing = .04f
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        background = GradientDrawable().apply { setColor(Soft.idleOnPage(this@ChargeActivity)); corners(this@ChargeActivity, kit.dp(14).toFloat()); edge(this@ChargeActivity, 1, kit.color(R.color.panel_border)) }
        setPadding(kit.dp(18), 0, kit.dp(18), 0)
        setOnClickListener { onClick() }
    }

    override fun buildBody() {
        prefs = Prefs(this)
        wanted = intent.getLongExtra(EXTRA_ID, -1L).takeIf { it > 0 }
        // Header: the kind, its name and place, then Limit, price, the charge button, History
        val info = kit.row()
        badge = kit.text("", 14f).apply {
            setPadding(kit.dp(8), kit.dp(3), kit.dp(8), kit.dp(3)); typeface = android.graphics.Typeface.DEFAULT_BOLD; titleSpacing = .08f
        }
        info.addView(badge)
        headTitle = kit.text("", 20f).apply { isSingleLine = true }
        info.addView(headTitle, kit.lp(-2, -2, l = 12))
        headPlace = kit.text("", 17f, R.color.text_sub).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
        info.addView(headPlace, kit.lp(0, -2, 1f, l = 14))
        header.addView(info, 2, kit.lp(0, -2, 1.6f, l = 10))
        limitChip = chip("") { pickLimit() }
        priceChip = chip("") { shown?.let { s -> ChargePrice.ask(this, s) { reload() } } }
        actionChip = chip("") {
            if (prefs.simpleLayout(prefs.energyLayout)) {
                // The charge stops from here, after a question; the rest is on the Energy page
                if (ChargeButton.canStop(CarBridge.state.value)) {
                    ChargeButton.confirmStop(this) {
                        pressed = getString(R.string.sh_charge_stop); pressedAt = android.os.SystemClock.uptimeMillis()
                        paintAction(CarBridge.state.value)
                    }
                    return@chip
                }
                startActivity(android.content.Intent(this, EnergyActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP))
                return@chip
            }
            val car = CarBridge.state.value
            pressed = ChargeButton.label(this, car); pressedAt = android.os.SystemClock.uptimeMillis()
            ChargeButton.press(car)
            // The car as it is now (the command may already have changed it)
            paintAction(CarBridge.state.value)
        }.apply { textSize = 18f; minWidth = kit.dp(140) }
        val history = chip(getString(R.string.chg_history)) {
            startActivity(android.content.Intent(this, ChargeHistoryActivity::class.java))
        }
        listOf(limitChip, priceChip, actionChip, history).forEach { header.addView(it, kit.lp(-2, kit.dp(52), l = 10)) }

        // Left: the eight figures, two by two
        val left = kit.column()
        repeat(4) { r ->
            val row = kit.row().apply { isBaselineAligned = false }
            repeat(2) { c ->
                val t = Tile(r == 0 && c == 0)
                tiles += t
                row.addView(t.view, kit.lp(0, -1, 1f, l = if (c == 1) 10 else 0))
            }
            left.addView(row, kit.lp(-1, 0, 1f, t = if (r > 0) 10 else 0))
        }
        tiles[5].view.setOnClickListener { shown?.takeIf { it.kind != ChargeKind.V2L }?.let { s -> ChargePrice.ask(this, s) { reload() } } }

        // Right: the curve
        val right = kit.panel()
        val top = kit.row()
        chartTitle = kit.text("", 14f, R.color.text_title).apply { titleSpacing = .12f; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }
        top.addView(chartTitle)
        legend = kit.text("", 14f, R.color.text_sub).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
        top.addView(legend, kit.lp(0, -2, 1f, l = 16))
        switchRow = kit.row()
        bySocBtn = chip(getString(R.string.chg_by_soc)) { setBySoc(true) }.apply { textSize = 14f }
        byTimeBtn = chip(getString(R.string.chg_by_time)) { setBySoc(false) }.apply { textSize = 14f }
        switchRow.addView(bySocBtn, kit.lp(-2, kit.dp(42)))
        switchRow.addView(byTimeBtn, kit.lp(-2, kit.dp(42), l = 8))
        top.addView(switchRow)
        right.addView(top, kit.lp(-1, -2))
        chart = ChargeChart(this).apply {
            limitLabel = { getString(R.string.chg_limit_line, it) }
            rangeLabel = getString(R.string.chg_range_10_80)
            emptyText = getString(R.string.chg_none_yet)
        }
        right.addView(chart, kit.lp(-1, 0, 1f, t = 8))

        body.addView(left, kit.lp(kit.dp(440), -1))
        body.addView(right, kit.lp(0, -1, 1f, l = 14))

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { ChargeLog.live.collect { onLive(it) } }
                launch { ChargeLog.history.collect { if (shown?.open != true) reload() } }
            }
        }
    }

    private fun onLive(live: ChargeSession?) {
        val id = wanted
        when {
            id != null && live?.id == id -> show(live)
            id != null -> if (shown == null) reload()
            live != null -> show(live)
            // Unplugged while shown: the session just finished, from the history
            else -> { if (shown?.open == true) wanted = shown?.id; reload() }
        }
    }

    /** The session to show, from disk (the history's or the last one). */
    private fun reload() {
        val id = wanted ?: shown?.takeIf { !it.open }?.id
        if (ChargeLog.live.value != null && id == null) return
        lifecycleScope.launch {
            val s = withContext(Dispatchers.IO) {
                (id ?: ChargeLog.history.value.firstOrNull()?.id)?.let { ChargeLog.load(this@ChargeActivity, it) }
            }
            show(s)
        }
    }

    private fun show(s: ChargeSession?) {
        shown = s
        // The last charge at the same place (fast charge, Q3), loaded once
        if (s != null && s.kind == ChargeKind.DC && compareFor != s.id) {
            compareFor = s.id
            chart.compare = null
            lifecycleScope.launch {
                val c = withContext(Dispatchers.IO) { ChargePlaces.previousAt(ChargeLog.history.value, s)?.let { ChargeLog.load(this@ChargeActivity, it.id) } }
                if (shown?.id == s.id) { chart.compare = c; paint() }
            }
        }
        paint()
    }

    override fun render(s: VehicleState) { if (shown?.open == true) paint() else paintAction(s) }

    /**
     * The charge button as the car is now: on the session in progress, and on the last one when none is (plugged in and
     * waiting, to start it from here); after a press, dimmed until the car follows.
     */
    private fun paintAction(car: VehicleState) {
        val s = shown
        val here = s?.open == true || (wanted == null && ChargeLog.live.value == null)
        val manage = prefs.simpleLayout(prefs.energyLayout)
        actionChip.visibility = if (here && (ChargeButton.shown(car) || (manage && s?.open == true))) View.VISIBLE else View.GONE
        val stop = manage && ChargeButton.canStop(car)
        val label = if (stop) getString(R.string.sh_charge_stop) else if (manage) getString(if (VehicleState.isDischargeMode(car.chargeStatus)) R.string.simple_manage_v2l else R.string.simple_manage_charge)
            else ChargeButton.label(this, car)
        val busy = pressed == label && android.os.SystemClock.uptimeMillis() - pressedAt < 8_000L
        if (!busy) pressed = null
        actionChip.text = label
        actionChip.isEnabled = !busy; actionChip.alpha = if (busy) .5f else 1f
        val c = if (manage && !stop) kit.color(R.color.accent_action) else ChargeButton.color(this, car)
        actionChip.setTextColor(c)
        (actionChip.background as GradientDrawable).apply { setColor((c and 0x00FFFFFF) or (0x26 shl 24)); edge(this@ChargeActivity, kit.dp(2), (c and 0x00FFFFFF) or (0xB0 shl 24)) }
    }

    private fun paint() {
        val s = shown
        val car = CarBridge.state.value
        val live = s?.open == true
        val c = s?.let { ChargeChart.color(this, it.kind) } ?: kit.color(R.color.text_title)
        badge.visibility = if (s == null) View.GONE else View.VISIBLE
        if (s != null) {
            badge.text = ChargeText.badge(s.kind)
            badge.setTextColor(c)
            badge.background = GradientDrawable().apply { cornerRadius = kit.dp(8).toFloat(); setColor((c and 0x00FFFFFF) or (0x22 shl 24)); edge(this@ChargeActivity, 1, (c and 0x00FFFFFF) or (0x66 shl 24)) }
        }
        headTitle.text = when {
            s == null -> getString(R.string.chg_none_yet)
            // Plugged in but paused or done: the car's state, not "in progress" (01/12/2026)
            live && !ChargeLog.flowing(s, car) -> VehicleState.chargeStatusLabel(car.chargeStatus)
            live -> ChargeText.kindLive(this, s.kind)
            else -> ChargeText.kind(this, s.kind) + " · " + ChargeText.date(this, s)
        }
        headPlace.text = s?.let { ChargeLog.placeTitle(it) }?.let { "📍 $it" } ?: ""
        // Limit: only where the car applies it itself, and changed here (the test car has none, 01/12/2026)
        val limit = s?.let { ChargeLog.limitOf(this, it) }
        limitChip.visibility = if (live && limit != null) View.VISIBLE else View.GONE
        limitChip.text = getString(R.string.chg_limit_chip, limit ?: 100)
        priceChip.visibility = if (s != null && s.kind != ChargeKind.V2L) View.VISIBLE else View.GONE
        priceChip.text = when {
            s == null -> ""
            s.free -> getString(R.string.chg_free)
            s.paid != null -> TripText.money(s.paid)
            s.price != null -> ChargeText.perKwh(s.price)
            else -> getString(R.string.chg_price_ask)
        }
        priceChip.setTextColor(kit.color(if (s != null && s.cost == null) R.color.accent_action else R.color.text_value))
        paintAction(car)

        // By the % for fast charges, by the time for slow ones (Q2), each switchable and remembered apart
        val bySoc = when (s?.kind) { ChargeKind.DC -> prefs.chargeBySoc; ChargeKind.AC -> prefs.chargeBySocAc; else -> false }
        switchRow.visibility = if (s != null && s.kind != ChargeKind.V2L) View.VISIBLE else View.GONE
        bySocBtn.isSelected = bySoc; byTimeBtn.isSelected = !bySoc
        listOf(bySocBtn to bySoc, byTimeBtn to !bySoc).forEach { (b, on) ->
            (b.background as GradientDrawable).apply {
                setColor(if (on) Soft.lit(this@ChargeActivity, (c and 0x00FFFFFF) or (0x26 shl 24)) else kit.color(R.color.button_idle))
                edge(this@ChargeActivity, if (on) kit.dp(2) else 1, if (on) c else kit.color(R.color.panel_border))
            }
            b.setTextColor(if (on) Soft.onLit(this, c) else kit.color(R.color.text_sub))
        }
        chartTitle.text = getString(if (bySoc) R.string.chg_curve_by_soc else R.string.chg_curve_by_time).caps(this@ChargeActivity)
        legend.text = chart.compare?.let { p ->
            val t = p.tenToEighty?.let { m -> " (" + getString(R.string.chg_10_80_in, ChargeText.minutes(this, Math.round(m).toLong())) + ")" } ?: ""
            getString(R.string.chg_compare_legend, java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(p.start))) + t
        } ?: ""
        chart.bySoc = bySoc
        chart.live = live
        chart.limit = limit
        // The car's remaining time counts from now, and while live the newest point is now
        chart.endAt = if (live && s != null) car.chargeRemainMin?.takeIf { VehicleState.isCharging(car.chargeStatus) && it in 1..2000 }
            ?.let { (s.points.lastOrNull()?.t ?: (System.currentTimeMillis() - s.start)) + it * 60_000L } else null
        chart.session = s
        paintTiles(s, car, live, c)
    }

    private fun paintTiles(s: ChargeSession?, car: VehicleState, live: Boolean, c: Int) {
        if (s == null) { tiles.forEach { it.set("", "—", "") }; return }
        val v2l = s.kind == ChargeKind.V2L
        val p = s.points.lastOrNull()
        val now = if (live) p?.kw else null
        tiles[0].accent = if (live) c else null
        val speed = if (live && !v2l && ChargeLog.flowing(s, car) && VehicleState.isCharging(car.chargeStatus)) app.mg4dash.energy.ChargeSpeed.format(this, now, car, v2l = v2l) else null
        tiles[0].set(
            getString(R.string.chg_t_power),
            ChargeText.kw(now ?: s.kwAvg) + " kW",
            if (live) listOfNotNull(speed, getString(R.string.chg_max_kw, ChargeText.kw(s.kwMax))).joinToString(" · ")
            else getString(R.string.chg_avg_max, ChargeText.kw(s.kwMax)),
        )
        val pct = if (live) ChargeLog.socOf(car) ?: s.socEnd else s.socEnd
        // The live page in the % shown (true SOC with its option on); a past charge keeps its recorded % (the car's)
        fun shown(v: Float?) = if (live) v?.let { app.mg4dash.system.TrueSocStore.shown(it) } else v
        tiles[1].set(getString(R.string.chg_t_battery), ChargeText.soc(shown(pct)), getString(R.string.chg_from, ChargeText.soc(shown(s.socStart))))
        tiles[2].set(getString(if (v2l) R.string.chg_t_given else R.string.chg_t_energy), if (v2l) ChargeText.f1(s.kwh) + " kWh" else ChargeText.kwhSigned(s),
            ChargeText.kmGained(this, s) ?: "")
        tiles[3].set(getString(R.string.chg_t_duration), ChargeText.duration(this, s.durationMs), getString(R.string.chg_since, ChargeText.time(this, s.start)))
        if (v2l) {
            tiles[4].set(getString(R.string.chg_t_threshold), s.v2lStop?.let { "$it %" } ?: "—", getString(R.string.chg_auto_stop))
            val rate = s.kwAvg?.takeIf { it > 0.05f } ?: now
            val left = if (live && pct != null && s.v2lStop != null && rate != null && rate > 0.05f)
                ((pct - s.v2lStop).coerceAtLeast(0f) / 100f * prefs.batteryKwh / rate * 60f).toLong() else null
            tiles[5].set(getString(R.string.chg_t_before_threshold), left?.let { ChargeText.minutes(this, it) } ?: "—", getString(R.string.chg_at_this_pace))
        } else {
            val remain = car.chargeRemainMin?.takeIf { live && VehicleState.isCharging(car.chargeStatus) && it in 1..2000 }
            if (live) tiles[4].set(getString(R.string.chg_t_end), remain?.let { ChargeText.time(this, System.currentTimeMillis() + it * 60_000L) } ?: "—",
                remain?.let { getString(R.string.chg_limit_in, ChargeLog.limitOf(this, s) ?: 100, ChargeText.minutes(this, it.toLong())) } ?: VehicleState.chargeStatusLabel(car.chargeStatus))
            else tiles[4].set(getString(R.string.chg_t_ended), ChargeText.time(this, s.end), s.stopReason?.let { stopReason(it) } ?: ChargeText.socRange(s))
            tiles[5].set(getString(R.string.chg_t_cost), ChargeText.cost(this, s), s.pricePerKwh?.let { ChargeText.perKwh(it) } ?: getString(R.string.chg_price_ask))
        }
        // A few amps (V2L, a slow charge's end): to the tenth
        if (live) tiles[6].set(getString(R.string.chg_t_va), p?.let { "${Math.round(it.volt)} V · ${if (kotlin.math.abs(it.amp) < 10f) ChargeText.f1(it.amp) else Math.round(it.amp).toString()} A" } ?: "—",
            getString(R.string.chg_battery_word))
        else tiles[6].set(getString(R.string.chg_t_avg), s.kwAvg?.let { ChargeText.kw(it) + " kW" } ?: "—", getString(R.string.chg_while_flowing))
        if (s.kind == ChargeKind.DC) {
            val t = s.tenToEighty
            val started = (s.socStart ?: 100f) <= 10f
            tiles[7].set(getString(R.string.chg_range_10_80), when {
                t != null -> ChargeText.minutes(this, Math.round(t).toLong())
                live && started && (pct ?: 0f) < 80f -> getString(R.string.chg_in_progress)
                else -> "—"
            }, getString(if (started) R.string.chg_timed_from_10 else R.string.chg_started_above_10))
        } else tiles[7].set(getString(R.string.chg_t_avg), s.kwAvg?.let { ChargeText.kw(it) + " kW" } ?: "—", getString(R.string.chg_since, ChargeText.time(this, s.start)))
        if (s.partial) tiles[3].sub.text = getString(R.string.chg_partial)
    }

    private fun stopReason(code: Int): String? = when (code) {
        1 -> getString(R.string.sr_fault); 2 -> getString(R.string.sr_overtemp); 3 -> getString(R.string.sr_plug)
        4 -> getString(R.string.sr_voltage); 5 -> getString(R.string.sr_other); else -> null
    }?.let { getString(R.string.en_stop_reason, it) }

    /** The charge limit, where the car applies it itself (elsewhere no limit is shown). */
    private fun pickLimit() {
        if (!ChargeLimit.offered(this)) return
        val limits = ChargeLimit.CHOICES
        app.mg4dash.ui.Windows.pick(this, getString(R.string.en_limit) + (if (app.mg4dash.system.TrueSocStore.on) " " + getString(R.string.tsoc_car_suffix) else ""), limits.map { "$it %" }, selected = limits.indexOf(shown?.limit ?: prefs.chargeLimit)) { i ->
            ChargeLimit.set(this, limits[i])
        }
    }
}
