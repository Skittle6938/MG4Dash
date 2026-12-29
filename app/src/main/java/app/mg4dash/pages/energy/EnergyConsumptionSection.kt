package app.mg4dash.pages.energy

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import app.mg4dash.R
import app.mg4dash.energy.ConsumptionCurve
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.system.Prefs
import app.mg4dash.system.Units
import app.mg4dash.ui.ConsumptionCard
import app.mg4dash.ui.Dock
import app.mg4dash.ui.FitText
import app.mg4dash.ui.LineChart
import app.mg4dash.ui.MinText
import app.mg4dash.ui.PageHost
import app.mg4dash.ui.RingChart
import app.mg4dash.ui.SimpleBoard
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Windows
import app.mg4dash.ui.caps
import app.mg4dash.ui.titleSpacing
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Consumption panel (period selector, breakdown ring/bars, legend, [LineChart], [expandGraph])
 * inside EnergyPage.
 */
internal class EnergyConsumptionSection(
    private val host: PageHost,
    private val prefs: () -> Prefs,
    private val board: () -> SimpleBoard,
    private val onRefreshProps: () -> Unit,
) {
    private val activity get() = host.activity
    private val kit get() = host.kit
    private val simple get() = host.simple

    var period = 0 // 0 = since the charge, 1 = current trip, 2 = last 1,000 km
    lateinit var setPeriod: (Int?) -> Unit
    private lateinit var consTotal: TextView
    internal lateinit var legend: LinearLayout
    private val bottomDock by lazy { !Dock.vertical(activity) }
    private var legendNames: List<String>? = null
    private val legendValues = ArrayList<TextView>()
    private lateinit var ring: RingChart
    private lateinit var regenLabel: TextView
    private lateinit var regen: TextView
    private lateinit var chart: LineChart
    private lateinit var chartNote: TextView
    private var breakdown: LinearLayout? = null

    fun initChart() {
        period = prefs().consumptionPeriod.coerceIn(0, 2)
        chart = LineChart(activity).apply {
            labelSp = MinText.PAGE_SP
            setOnLongClickListener { ConsumptionCard.confirmClear(activity, this, period); true }
        }
    }

    fun buildSimple(): View {
        val b = board()
        val panel = b.panel(R.string.wc_consumption, R.drawable.ic_cons_live, passenger = true)
        val labels = listOf(R.string.en_since_charge, R.string.en_trip, R.string.en_last_year).map { activity.getString(it) }
        val select = b.button(0) {
            Windows.pick(activity, activity.getString(R.string.wc_consumption), labels, selected = period) { selected ->
                period = selected
                prefs().consumptionPeriod = period
                setPeriod(period)
                onRefreshProps()
                renderHistory()
            }
        }
        setPeriod = { select.text = "%s  ▾".format(labels[it ?: 0]) }
        setPeriod(period)
        panel.addView(select, kit.lp(-1, kit.dp(72)))
        val amounts = kit.row()
        consTotal = b.label(0, 35f)
        regen = b.label(0, 34f).apply { setTextColor(Themes.energy(context)) }
        regenLabel = b.label(R.string.sw_recovering, 24f, R.color.text_sub)
        for ((label, value) in listOf(b.label(R.string.sw_drawn, 24f, R.color.text_sub) to consTotal, regenLabel to regen)) {
            val col = kit.column()
            col.addView(label, kit.lp(-1, kit.dp(34)))
            col.addView(value, kit.lp(-1, 0, 1f))
            amounts.addView(col, kit.lp(0, -1, if (value === consTotal) .82f else 1.18f))
        }
        panel.addView(amounts, kit.lp(-1, kit.dp(98), t = 8))
        breakdown = kit.row()
        panel.addView(breakdown, kit.lp(-1, kit.dp(15), t = 6))
        legend = kit.column()
        panel.addView(legend, kit.lp(-1, 0, 1f, t = 9))
        val graph = kit.row().apply {
            setBackgroundResource(R.drawable.bg_button)
            setOnClickListener { expandGraph() }
            setOnLongClickListener { chart.performLongClick() }
        }
        FitText.together(listOf(consTotal, regen))
        chart.setOnClickListener { expandGraph() }
        graph.addView(chart, kit.lp(0, -1, 1f, l = 12))
        graph.addView(b.label(R.string.simple_graph, 28f, lines = 2).apply { gravity = Gravity.CENTER }, kit.lp(0, -1, .75f))
        panel.addView(graph, kit.lp(-1, kit.dp(107), t = 8))
        return panel
    }

    /** Builds the full-layout consumption panel and returns (panel, consumption-only views). */
    fun buildFull(onShowCharges: (Boolean) -> Unit): Pair<LinearLayout, List<View>> {
        val c3 = kit.panel(activity.getString(R.string.en_consumption))
        val (pRow, pSet) = kit.segmented(
            listOf(
                activity.getString(R.string.en_since_charge),
                activity.getString(R.string.en_trip),
                activity.getString(R.string.en_last_year),
                activity.getString(R.string.chg_tab),
            ),
        ) { i ->
            if (i == 3) {
                onShowCharges(true)
                setPeriod(3)
                return@segmented
            }
            onShowCharges(false)
            period = i
            prefs().consumptionPeriod = i
            setPeriod(i)
            onRefreshProps()
            renderHistory()
        }
        setPeriod = pSet
        pSet(period)
        val tabs = (0 until pRow.childCount).map { pRow.getChildAt(it) }
        pRow.removeAllViews()
        val pGrid = kit.column()
        tabs.chunked(2).forEachIndexed { r, pair ->
            val line = kit.row()
            pair.forEachIndexed { i, v ->
                (v as TextView).setPadding(kit.dp(10), 0, kit.dp(10), 0)
                FitText.apply(v, 20f, MinText.PAGE_SP)
                line.addView(v, kit.lp(0, kit.dp(46), 1f, l = if (i > 0) 8 else 0))
            }
            pGrid.addView(line, kit.lp(-1, -2, t = if (r > 0) 8 else 0))
        }
        c3.addView(pGrid, kit.lp(-1, -2, t = 10))
        consTotal = kit.text("—", 36f, light = true)
        val totalRow = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
        totalRow.addView(consTotal, kit.lp(-2, -2))
        val recovered = kit.column()
        totalRow.addView(recovered, kit.lp(0, -2, 1f, l = 16))
        regenLabel = kit.text(activity.getString(R.string.en_regen_short).caps(activity), 17f, R.color.text_sub).apply { titleSpacing = 0.1f }
        recovered.addView(regenLabel, kit.lp(-1, -2))
        c3.addView(totalRow, kit.lp(-1, -2, t = 14))
        ring = RingChart(activity).apply { textSp = MinText.PAGE_SP }
        legend = kit.column()
        c3.addView(
            kit.row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ring, kit.lp(kit.dp(if (bottomDock) 88 else 104), kit.dp(if (bottomDock) 88 else 104)))
                addView(legend, kit.lp(0, -2, 1f, l = 16))
            },
            kit.lp(-1, -2, t = 8),
        )
        regen = kit.text("", 22f, R.color.accent_energy).apply { setTextColor(Themes.energy(context)) }
        recovered.addView(regen, kit.lp(-1, -2))
        c3.addView(kit.title(activity.getString(R.string.en_recent, Units.stackUnit(activity))), kit.lp(-1, -2, t = if (bottomDock) 8 else 18))
        c3.addView(chart, kit.lp(-1, 0, 1f, t = 8))
        chartNote = kit.text("", 17f, R.color.text_title).apply { FitText.apply(this, 17f, 15f, lines = 2) }
        c3.addView(chartNote, kit.lp(-1, -2, t = 4))
        if (bottomDock) chartNote.visibility = View.GONE
        val consViews = (c3.indexOfChild(pGrid) + 1 until c3.childCount).map { c3.getChildAt(it) }.filter { !(bottomDock && it === chartNote) }
        return c3 to consViews
    }

    private fun expandGraph() {
        val detail = kit.column()
        val full = LineChart(activity).apply {
            labelSp = 24f
            setOnLongClickListener { ConsumptionCard.confirmClear(activity, this, period); true }
        }
        val note = board().label(0, 26f, R.color.text_sub, 2)
        detail.addView(full, kit.lp(-1, kit.dp(352)))
        detail.addView(note, kit.lp(-1, kit.dp(74)))
        val job = host.pageLifecycle.lifecycleScope.launch { ConsumptionCurve.curves.collect { fillGraph(full, note) } }
        Windows.show(activity, activity.getString(R.string.wc_consumption), detail, widthDp = 1480) { job.cancel() }
    }

    private fun updateShares(parts: List<Pair<Float, Int>>) {
        val bar = breakdown ?: return
        if (bar.tag == parts) return
        bar.tag = parts
        bar.removeAllViews()
        for ((weight, color) in parts) if (weight > 0) {
            bar.addView(View(activity).apply { setBackgroundColor(color) }, kit.lp(0, -1, weight))
        }
    }

    fun renderConsumption(c: FloatArray) {
        val (total, clim, acc, rgn) = c.toList()
        val heat = c.getOrElse(4) { 0f }.coerceAtLeast(0f)
        val showHeat = heat >= EnergyMonitor.HEAT_SHOWN_KWH
        val ok = total > 0f
        val drive = if (ok) (total - clim.coerceAtLeast(0f) - acc.coerceAtLeast(0f) - heat - rgn.coerceAtLeast(0f)).coerceAtLeast(0f) else 0f
        val shared = (drive + clim.coerceAtLeast(0f) + acc.coerceAtLeast(0f) + heat).coerceAtLeast(0.001f)
        consTotal.text = if (ok) String.format(Locale.getDefault(), "%.1f kWh", total) else "—"
        val green = kit.color(R.color.accent_energy)
        val cyan = kit.color(R.color.accent_cold)
        val orange = kit.color(R.color.accent_heat)
        val violet = kit.color(R.color.accent_battery)
        val parts = if (ok) listOfNotNull(drive to green, clim.coerceAtLeast(0f) to cyan, (heat to violet).takeIf { showHeat }, acc.coerceAtLeast(0f) to orange) else emptyList()
        if (simple) updateShares(parts) else ring.show(parts, if (ok) "${Math.round(drive / shared * 100)} %" else "")
        val rows = listOfNotNull(
            Triple(activity.getString(R.string.en_drive), drive, green),
            Triple(activity.getString(R.string.en_climate), clim, cyan),
            Triple(activity.getString(R.string.en_battery_heat), heat, violet).takeIf { showHeat },
            Triple(activity.getString(R.string.en_accessories), acc, orange),
        )
        val names = rows.map { it.first }
        if (names != legendNames) {
            legendNames = names
            legendValues.clear()
            legend.removeAllViews()
            rows.forEach { (l, _, col) ->
                val r = kit.row()
                r.addView(View(activity).apply { setBackgroundColor(col) }, kit.lp(kit.dp(12), kit.dp(12)))
                r.addView(kit.text(l, 20f, R.color.text_sub).apply { FitText.apply(this, 20f, MinText.PAGE_SP, lines = 2) }, kit.lp(0, -2, 1f, l = 10, r = 10))
                legendValues += kit.text("—", MinText.PAGE_SP).also { r.addView(it) }
                if (simple) {
                    FitText.apply(r.getChildAt(1) as TextView, 26f, 20f, lines = 2)
                    FitText.apply(legendValues.last(), 26f, 20f)
                    legendValues.last().gravity = Gravity.END
                    legendValues.last().layoutParams = kit.lp(kit.dp(236), -2)
                    legend.addView(r, kit.lp(-1, 0, 1f))
                } else legend.addView(r, kit.lp(-1, -2, t = if (bottomDock) 2 else 6))
            }
        }
        rows.forEachIndexed { i, (_, v, _) ->
            val t = if (ok && v >= 0f) String.format(Locale.getDefault(), "%.1f kWh · %d %%", v, Math.round(v / shared * 100)) else "—"
            legendValues.getOrNull(i)?.let { if (it.text.toString() != t) it.text = t }
        }
        regen.text = if (rgn > 0f) ConsumptionCard.regenValues(activity, rgn, ConsumptionCard.regenKm(EnergyMonitor.totals(period))) else ""
        regenLabel.visibility = if (rgn > 0f) View.VISIBLE else View.INVISIBLE
    }

    fun renderHistory() = fillGraph(chart, if (simple) null else chartNote)

    private fun fillGraph(chart: LineChart, chartNote: TextView?) {
        val (points, note) = ConsumptionCard.fill(activity, chart, period, stacked = true)
        ConsumptionCard.axis(activity, period, points).let { (a, b) -> chart.startLabel = a; chart.endLabel = b }
        chart.emptyText = if (period == 2) R.string.chart_empty_trips else R.string.chart_empty
        chartNote?.text = note
    }
}
