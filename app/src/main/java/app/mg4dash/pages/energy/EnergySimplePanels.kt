package app.mg4dash.pages.energy

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.showroom.EnergyCar
import app.mg4dash.ui.FitText
import app.mg4dash.ui.PageHost
import app.mg4dash.ui.SimpleBoard
import app.mg4dash.ui.Themes

/**
 * Panel builders for the Simple-layout EnergyPage (charge, schedule, V2L, middle car stage).
 */
internal class EnergySimplePanels(
    private val host: PageHost,
    private val board: SimpleBoard,
) {
    private val activity get() = host.activity
    private val kit get() = host.kit

    fun chargePanel(
        action: TextView,
        heating: TextView,
        gunLock: TextView,
        limitBuilt: Boolean,
        currentLabels: List<String>,
        onManageV2l: () -> Unit,
        onPickLimit: () -> Unit,
        onChooseCurrent: (Int) -> Unit,
        onBind: (
            manageV2l: TextView,
            simpleLimit: SimpleBoard.Line?,
            currentTitle: TextView,
            currentRow: View,
            setCurrent: (Int?) -> Unit,
        ) -> Unit,
    ): View {
        val panel = board.panel(R.string.vh_charge, R.drawable.ic_bolt)
        panel.addView(action, kit.lp(-1, 0, 1.15f))
        val manageV2l = board.button(R.string.simple_manage_v2l, click = onManageV2l).apply { visibility = View.GONE }
        panel.addView(manageV2l, kit.lp(-1, 0, 1.15f))
        val simpleLimit = if (limitBuilt) {
            board.Line(R.string.en_limit) { onPickLimit() }.also {
                panel.addView(it.view, kit.lp(-1, 0, 1f, t = 10))
            }
        } else null
        val currentTitle = board.label(R.string.en_ac_current, 27f, R.color.text_sub)
        panel.addView(currentTitle, kit.lp(-1, kit.dp(48), t = 4))
        val setCurrent = board.options(panel, currentLabels, pick = onChooseCurrent)
        val currentRow = panel.getChildAt(panel.childCount - 1)
        panel.addView(heating, kit.lp(-1, 0, 1f, t = 10))
        panel.addView(gunLock, kit.lp(-1, 0, 1f, t = 10))
        onBind(manageV2l, simpleLimit, currentTitle, currentRow, setCurrent)
        return panel
    }

    fun schedulePanel(
        schedule: TextView,
        finish: TextView,
        onShiftTime: (Boolean, Int) -> Unit,
        onPickTime: (Boolean) -> Unit,
        onBind: (endRow: LinearLayout?, startTime: TextView, endTime: TextView) -> Unit,
    ): View {
        val panel = board.panel(R.string.simple_schedule, R.drawable.ic_calendar)
        panel.addView(schedule, kit.lp(-1, 0, 1f))
        var endRow: LinearLayout? = null
        fun row(start: Boolean): TextView {
            val r = kit.row()
            if (!start) endRow = r
            r.addView(board.label(if (start) R.string.en_start else R.string.en_end), kit.lp(0, -1, 1f))
            fun step(d: Int) = kit.roundButton(if (d < 0) R.drawable.ic_minus else R.drawable.ic_plus, 86) { onShiftTime(start, d) }
            val time = board.button(0) { onPickTime(start) }
            FitText.apply(time, 42f, 23f)
            r.addView(step(-30))
            r.addView(time, kit.lp(kit.dp(170), kit.dp(86), l = 9, r = 9))
            r.addView(step(30))
            panel.addView(r, kit.lp(-1, 0, 1.15f, t = 10))
            return time
        }
        val startTime = row(true)
        val endTime = row(false)
        panel.addView(finish, kit.lp(-1, 0, 1f, t = 12))
        onBind(endRow, startTime, endTime)
        return panel
    }

    fun v2lPanel(
        v2lAction: TextView,
        v2lChoices: List<Int>,
        onChooseV2l: (Int) -> Unit,
        onBind: (
            v2lStatus: TextView,
            v2lStopTitle: TextView,
            setV2l: (Int?) -> Unit,
            v2lBox: LinearLayout,
            v2lInfo: List<TextView>,
        ) -> Unit,
    ): View {
        val panel = board.panel(R.string.en_v2l, R.drawable.ic_sc_v2l)
        val v2lStatus = board.label(0, 27f, R.color.text_sub, 2)
        panel.addView(v2lStatus, kit.lp(-1, kit.dp(70)))
        val v2lStopTitle = board.label(R.string.en_v2l_stop_at, 28f)
        panel.addView(v2lStopTitle, kit.lp(-1, kit.dp(46)))
        val setV2l = board.options(panel, v2lChoices.map { "$it%" }, pick = onChooseV2l)
        val v2lBox = kit.column()
        val v2lInfo = listOf(R.string.sr_v2l_usable, R.string.sr_v2l_energy, R.string.sr_v2l_time).map { label ->
            val r = kit.row()
            r.addView(board.label(label, 25f, R.color.text_sub), kit.lp(0, -1, 1.4f))
            val v = board.label(0, 28f).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
            r.addView(v, kit.lp(0, -1, 1f))
            v2lBox.addView(r, kit.lp(-1, 0, 1f))
            v
        }
        panel.addView(v2lBox, kit.lp(-1, kit.dp(165), t = 12))
        panel.addView(v2lAction, kit.lp(-1, kit.dp(92), t = 14))
        onBind(v2lStatus, v2lStopTitle, setV2l, v2lBox, v2lInfo)
        return panel
    }

    fun middle(
        energyCar: EnergyCar,
        onOpenBattery: () -> Unit,
        onBind: (
            status: TextView,
            soc: TextView,
            range: TextView,
            power: TextView,
            batteryButton: TextView,
        ) -> Unit,
    ) {
        val middle = board.middle
        val status = board.label(0, 33f, lines = 2).apply { gravity = Gravity.CENTER }
        middle.addView(status, kit.lp(-1, kit.dp(72)))
        val values = kit.row()
        val soc = kit.text("—", 70f, light = true).apply { setTextColor(Themes.energy(context)) }
        val range = kit.text("—", 56f, light = true)
        listOf(soc, range).forEach {
            it.gravity = Gravity.CENTER
            FitText.apply(it, if (it === soc) 70f else 56f, 32f)
            values.addView(it, kit.lp(0, -1, 1f))
        }
        middle.addView(values, kit.lp(-1, kit.dp(92)))
        if (Themes.isLight(activity)) energyCar.tintBody(kit.color(R.color.text_sub))
        middle.addView(energyCar, kit.lp(-1, 0, 1f))
        energyCar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val w = minOf(energyCar.width.toFloat(), energyCar.height * 1840f / 680f)
            val h = w * 680f / 1840f
            val l = (energyCar.width - w) / 2f
            val t = (energyCar.height - h) / 2f
            energyCar.box.set(l, t, l + w, t + h)
            energyCar.invalidate()
        }
        val power = board.label(0, 29f, lines = 3).apply { gravity = Gravity.CENTER }
        middle.addView(power, kit.lp(-1, kit.dp(104)))
        val battery = board.Line(R.string.simple_battery, R.drawable.ic_settings, click = onOpenBattery)
        battery.value.setTextColor(Themes.energy(activity))
        battery.name.layoutParams = kit.lp(0, -1, 1.9f)
        val batteryButton = battery.value.apply { transformationMethod = null }
        middle.addView(battery.view, kit.lp(-1, kit.dp(90), t = 8))
        onBind(status, soc, range, power, batteryButton)
    }
}
