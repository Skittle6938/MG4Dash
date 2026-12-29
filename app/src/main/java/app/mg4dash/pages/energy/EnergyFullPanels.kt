package app.mg4dash.pages.energy

import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import app.mg4dash.R
import app.mg4dash.energy.BatteryCapacity
import app.mg4dash.showroom.EnergyCar
import app.mg4dash.showroom.ShowroomKit
import app.mg4dash.system.Apps
import app.mg4dash.ui.Dock
import app.mg4dash.ui.FitText
import app.mg4dash.ui.PageHost
import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * View builder for the Full-layout EnergyPage (center car stage, schedule/V2L left column,
 * consumption/charges right column).
 */
internal class EnergyFullPanels(private val host: PageHost) {
    private companion object {
        const val ACTIONS_DP = 145
    }

    private val activity get() = host.activity
    private val kit get() = host.kit
    private val header get() = host.header

    class Bindings(
        val soc: TextView,
        val range: TextView,
        val status: TextView,
        val power: TextView,
        val heatLine: View,
        val limitTitle: TextView?,
        val limitNote: TextView?,
        val limitValue: TextView?,
        val currentTitle: TextView,
        val currentRow: View,
        val setCurrent: (Int?) -> Unit,
        val v2lBanner: TextView,
        val v2lBox: LinearLayout,
        val v2lInfo: List<TextView>,
        val startTime: TextView,
        val endTime: TextView,
        val v2lStatus: TextView,
        val v2lStopTitle: TextView,
        val setV2l: (Int?) -> Unit,
        val carHint: View?,
    )

    private fun LinearLayout.children() = (0 until childCount).map { getChildAt(it) }

    private fun fitChips(row: LinearLayout, byText: Boolean = false, side: Int = 10, lines: Int = 2) {
        row.setPadding(0, kit.dp(2), 0, kit.dp(2))
        row.clipToPadding = false
        row.clipChildren = false
        row.children().forEach { v ->
            v as TextView
            v.setPadding(kit.dp(side), kit.dp(3), kit.dp(side), kit.dp(3))
            FitText.apply(v, 20f, 13f, lines = lines)
            v.layoutParams = (v.layoutParams as LinearLayout.LayoutParams).apply { height = kit.dp(50) }
        }
        if (!byText) return
        val p = TextPaint((row.getChildAt(0) as TextView).paint).apply { textSize = 18f * activity.resources.displayMetrics.scaledDensity }
        row.children().forEach { v ->
            val need = FitText.twoLineWidth((v as TextView).text.toString(), p) + kit.dp(24)
            v.layoutParams = (v.layoutParams as LinearLayout.LayoutParams).apply { width = 0; weight = need }
        }
    }

    private fun placeCar(
        center: FrameLayout,
        actions: View,
        energyCar: EnergyCar,
        heating: TextView,
        heatLine: View,
        carHint: View?,
    ) {
        val w = center.width.toFloat()
        if (w <= 0f) return
        val sw = w / 910f
        val top0 = 92f * sw
        val room = actions.bottom - maxOf(actions.height, kit.dp(ACTIONS_DP)) - kit.dp(8) - top0
        val s = if (actions.height > 0 && room > 0) minOf(sw, (room - Dock.bottomRoomPx(activity)) / 307f).coerceAtLeast(sw * .5f) else sw
        val under = if (carHint != null) 14f * s + carHint.height else 0f
        val top = top0 + if (actions.height > 0) ((room - 307f * s - under) / 2f).coerceAtLeast(0f) else 0f
        val cw = 880f * s
        val cx = (w - cw) / 2
        energyCar.box.set(cx, top, cx + cw, top + cw * 680f / 1840f)
        energyCar.invalidate()
        val k = cw / 1840f
        val (bx, by) = energyCar.batteryTop()
        val py = top + 392f * k
        heating.translationX = bx - heating.width / 2f
        heating.translationY = py - heating.height / 2f
        heatLine.translationX = bx - 1f
        heatLine.translationY = py + kit.dp(26)
        heatLine.layoutParams = heatLine.layoutParams.apply { height = (by - py - kit.dp(34)).toInt().coerceAtLeast(0) }
        if (carHint != null) {
            carHint.translationX = bx - carHint.width / 2f
            carHint.translationY = top + 641.96f * k + 14f * s
        }
    }

    fun build(
        energyCar: EnergyCar,
        heating: TextView,
        action: TextView,
        gunLock: TextView,
        schedule: TextView,
        finish: TextView,
        v2lAction: TextView,
        limitBuilt: Boolean,
        currentLabels: List<String>,
        v2lChoices: List<Int>,
        onPickLimit: () -> Unit,
        onChooseCurrent: (Int) -> Unit,
        onChooseV2l: (Int) -> Unit,
        onPickTime: (Boolean) -> Unit,
        onShiftTime: (Boolean, Int) -> Unit,
        onCarScaleTitles: () -> Unit,
        rightPanel: View,
    ): Pair<Triple<LinearLayout, FrameLayout, View>, Bindings> {
        header.addView(
            kit.text(activity.getString(R.string.en_stock), 19f, R.color.accent_action).apply {
                setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(12))
                setBackgroundResource(R.drawable.bg_button)
                Soft.onPage(this, R.drawable.bg_button)
                val stock = listOf(Apps.ENERGY, Apps.ENERGY_SWI165).firstOrNull { Apps.available(activity, it) }
                setOnClickListener { stock?.let { Apps.open(activity, it, "SAIC") } }
                if (stock == null) visibility = View.GONE
            },
        )
        val sk = ShowroomKit(activity, kit)
        val center = FrameLayout(activity)
        center.addView(energyCar, FrameLayout.LayoutParams(-1, -1))
        val top = kit.row().apply { gravity = Gravity.CENTER }
        val soc = kit.text("—", 84f, light = true)
        top.addView(soc)
        val side = kit.column()
        val range = kit.text("—", 28f)
        val status = kit.text("—", 19f, R.color.text_sub)
        val power = kit.text("", 18f, R.color.text_title).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        side.addView(range)
        side.addView(status, kit.lp(-2, -2, t = 4))
        side.addView(power, kit.lp(-2, -2, t = 2))
        top.addView(side, kit.lp(-2, -2, l = 24))
        center.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val heatLine = View(activity)
        center.addView(heatLine, FrameLayout.LayoutParams(kit.dp(2), 0))
        center.addView(heating, FrameLayout.LayoutParams(-2, kit.dp(52)))

        val bottom = kit.column()
        val actRow = kit.row()
        actRow.addView(action, kit.lp(0, kit.dp(60), 1f))
        actRow.addView(gunLock, kit.lp(-2, kit.dp(60), l = 10))
        bottom.addView(actRow, kit.lp(-1, -2))

        val chips = kit.row().apply { isBaselineAligned = false }
        var limitTitle: TextView? = null
        var limitNote: TextView? = null
        var limitValue: TextView? = null
        if (limitBuilt) {
            val lim = kit.column()
            val lHead = kit.row()
            limitTitle = sk.label(activity.getString(R.string.en_limit), 16f)
            lHead.addView(limitTitle, kit.lp(0, -2, 1f))
            limitNote = kit.text("", 16f, R.color.text_title)
            lHead.addView(limitNote, kit.lp(-2, -2, l = 12))
            lim.addView(lHead, kit.lp(-1, -2))
            val (lRow, _) = kit.segmented(listOf("")) { onPickLimit() }
            fitChips(lRow, side = 4, lines = 1)
            limitValue = (lRow.getChildAt(0) as TextView).also { Soft.onPage(it) }
            lim.addView(lRow, kit.lp(-1, -2, t = 6))
            chips.addView(lim, kit.lp(0, -2, 1.5f, r = 18))
        }
        val cur = kit.column()
        val currentTitle = sk.label(activity.getString(R.string.en_ac_current), 16f).apply { FitText.apply(this, 16f, 12f) }
        val curHead = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
        curHead.addView(currentTitle, kit.lp(0, -2, 1f))
        cur.addView(curHead, kit.lp(-1, -2))
        val (cRow, setCurrent) = kit.segmented(currentLabels, onChooseCurrent)
        fitChips(cRow, side = 4, lines = 1)
        for (i in 0 until cRow.childCount) Soft.onPage(cRow.getChildAt(i))
        cur.addView(cRow, kit.lp(-1, -2, t = 6))
        chips.addView(cur, kit.lp(0, -2, 1f))
        bottom.addView(chips, kit.lp(-1, -2, t = 12))

        val v2lBanner = kit.toggleTile("", heat = true) {}.apply {
            isSelected = true; isClickable = false; textSize = 17f; letterSpacing = .03f; visibility = View.GONE
        }
        bottom.addView(v2lBanner, 0, kit.lp(-1, kit.dp(60)))
        val v2lBox = kit.column().apply { visibility = View.GONE }
        v2lBox.addView(sk.label(activity.getString(R.string.sr_v2l_before), 16f))
        val infos = kit.row()
        val v2lInfo = listOf(R.string.sr_v2l_usable, R.string.sr_v2l_energy, R.string.sr_v2l_time).mapIndexed { i, l ->
            val t = sk.Tile(true).apply { title.text = activity.getString(l) }
            infos.addView(t.view, kit.lp(0, -2, 1f, l = if (i > 0) 8 else 0))
            t.value
        }
        v2lBox.addView(infos, kit.lp(-1, -2, t = 6))
        bottom.addView(v2lBox, kit.lp(-1, -2, t = 12))
        center.addView(
            bottom,
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                leftMargin = kit.dp(60); rightMargin = kit.dp(60); bottomMargin = kit.dp(10)
            },
        )

        val batteryHint = kit.text("", 17f, R.color.text_title).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(kit.color(R.color.panel_raised))
                corners(activity, kit.dp(20).toFloat())
                edge(activity, 1, kit.color(R.color.panel_border))
            }
            setPadding(kit.dp(16), kit.dp(8), kit.dp(16), kit.dp(8))
            isSingleLine = true
        }
        fun showBattery() {
            fun paintHint(): String {
                val h = BatteryCapacity.health(activity)?.let { String.format(Locale.getDefault(), "%.0f %%", it.percent) } ?: "—"
                val txt = activity.getString(R.string.en_battery_header, h) + " · " + activity.getString(R.string.en_health) + "   |   "
                val all = android.text.SpannableString(txt + activity.getString(R.string.en_battery_settings) + " ›")
                all.setSpan(android.text.style.ForegroundColorSpan(kit.color(R.color.accent_action)), txt.length, all.length, 0)
                batteryHint.text = all
                return h
            }
            val shown = paintHint()
            val appCtx = activity.applicationContext
            host.pageLifecycle.lifecycleScope.launch(Dispatchers.IO) {
                BatteryCapacity.apply(appCtx)
                val after = BatteryCapacity.health(appCtx)?.let { String.format(Locale.getDefault(), "%.0f %%", it.percent) } ?: "—"
                if (after != shown) withContext(Dispatchers.Main) {
                    if (!activity.isFinishing && !activity.isDestroyed) paintHint()
                }
            }
        }
        showBattery()
        batteryHint.setOnClickListener { app.mg4dash.cards.CardWindows.battery(activity) { showBattery(); onCarScaleTitles() } }
        var carHint: View? = null
        if (Dock.vertical(activity)) {
            center.addView(batteryHint, FrameLayout.LayoutParams(-2, -2))
            carHint = batteryHint
            batteryHint.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ ->
                if (r - l != or_ - ol) center.post { placeCar(center, bottom, energyCar, heating, heatLine, carHint) }
            }
        } else if (limitBuilt) {
            bottom.addView(batteryHint, bottom.indexOfChild(chips), kit.lp(-2, -2, t = 10).apply { gravity = Gravity.END })
        } else {
            curHead.addView(batteryHint, kit.lp(-2, -2, l = 12))
        }
        center.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
            if (r - l != or_ - ol || b - t != ob - ot) center.post { placeCar(center, bottom, energyCar, heating, heatLine, carHint) }
        }
        bottom.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob ->
            if (t != ot || b - t != ob - ot) center.post { placeCar(center, bottom, energyCar, heating, heatLine, carHint) }
        }

        val leftCol = kit.column()
        val c2 = sk.card().apply { addView(sk.label(activity.getString(R.string.en_scheduled))) }
        val tRow = kit.row()
        listOf(schedule, finish).forEach { it.setPadding(kit.dp(8), 0, kit.dp(8), 0); FitText.apply(it, 19f, 14f, lines = 2) }
        tRow.addView(schedule, kit.lp(0, kit.dp(60), 1f))
        tRow.addView(finish, kit.lp(0, kit.dp(60), 1f, l = 10))
        c2.addView(tRow, kit.lp(-1, -2, t = 10))
        val (sRow, startTime) = kit.timeStepper(activity.getString(R.string.en_start), { onPickTime(true) }) { d -> onShiftTime(true, d) }
        c2.addView(sRow, kit.lp(-1, -2, t = 14))
        val (eRow2, endTime) = kit.timeStepper(activity.getString(R.string.en_end), { onPickTime(false) }) { d -> onShiftTime(false, d) }
        c2.addView(eRow2, kit.lp(-1, -2, t = 10))
        leftCol.addView(c2, kit.lp(-1, -2))

        val v2lCard = sk.card().apply { addView(sk.label(activity.getString(R.string.en_v2l))) }
        val v2lStatus = kit.text("—", 19f, R.color.text_sub).apply { maxLines = 2; isSingleLine = false }
        v2lCard.addView(v2lStatus, kit.lp(-1, -2, t = 8))
        val v2lStopTitle = kit.text(activity.getString(R.string.en_v2l_stop_at), 18f, R.color.text_title).apply { FitText.apply(this, 18f, 14f) }
        v2lCard.addView(v2lStopTitle, kit.lp(-1, -2, t = 12))
        val (vRow, setV2l) = kit.segmented(v2lChoices.map { "$it" }, onChooseV2l)
        fitChips(vRow)
        v2lCard.addView(vRow, kit.lp(-1, -2, t = 6))
        v2lCard.addView(LinearLayout(activity), kit.lp(-1, 0, 1f))
        v2lCard.addView(v2lAction, kit.lp(-1, kit.dp(56), t = 10))
        leftCol.addView(v2lCard, kit.lp(-1, 0, 1f, t = 10))

        return Triple(leftCol, center, rightPanel) to Bindings(
            soc = soc, range = range, status = status, power = power, heatLine = heatLine,
            limitTitle = limitTitle, limitNote = limitNote, limitValue = limitValue,
            currentTitle = currentTitle, currentRow = cRow, setCurrent = setCurrent,
            v2lBanner = v2lBanner, v2lBox = v2lBox, v2lInfo = v2lInfo,
            startTime = startTime, endTime = endTime, v2lStatus = v2lStatus,
            v2lStopTitle = v2lStopTitle, setV2l = setV2l, carHint = carHint,
        )
    }
}
