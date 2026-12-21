package app.mg4dash.ui

import android.app.Activity
import android.content.Context
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.cluster.ClusterOverlayController
import app.mg4dash.settings.ClusterWindow
import app.mg4dash.system.Prefs
import app.mg4dash.ui.DriftGaugeMath.GaugeConsSource
import app.mg4dash.ui.DriftGaugeMath.PowerUnit
import app.mg4dash.ui.DriftGaugeThemes.FaceFinish
import app.mg4dash.ui.DriftGaugeThemes.FxLevel
import app.mg4dash.ui.DriftGaugeThemes.ModeLayout
import app.mg4dash.ui.DriftGaugeThemes.NeedleStyle
import app.mg4dash.ui.DriftGaugeThemes.OverrideColor

/**
 * Shared options window for the Simple Home Drift Power Gauge & optional live HV pack voltage gauge.
 * Opened from the gauge (long-press or gear button), SimpleVehicle's Driving panel, or Settings › Home › Left pane.
 *
 * Snow, Eco, Normal, and Sport show only core driving options; Custom mode unlocks a second column
 * for dial layout, accent/regen colour, needle style, face finish, and visual effects.
 */
object SimpleGaugeOptions {

    /** Concise status line for settings rows, e.g. "HV on · kW". */
    fun summary(context: Context): String {
        val prefs = Prefs(context)
        val hv = context.getString(if (prefs.simpleGaugeHv) R.string.sg_hv_on else R.string.sg_hv_off)
        val unit = context.getString(PowerUnit.of(prefs.simpleGaugeUnit).labelRes)
        return "$hv · $unit"
    }

    fun show(
        a: Activity,
        customMode: Boolean = CarBridge.state.value.driveMode == DriftGaugeThemes.MODE_CUSTOM,
        onResetPeaks: () -> Unit = {},
        onChanged: () -> Unit = {},
    ) {
        val prefs = Prefs(a)
        val units = PowerUnit.entries
        val consSources = GaugeConsSource.entries
        lateinit var popup: OptionsPopup
        fun notifyAll() {
            ClusterOverlayController.nudge()
            onChanged()
        }
        popup = OptionsPopup(a, a.getString(R.string.sg_title), R.drawable.ic_bolt)
            .toggle(
                a.getString(R.string.sg_cluster_project),
                a.getString(R.string.sg_cluster_project_desc),
                a.getString(R.string.sg_cluster_settings_btn),
                onButton = { ClusterWindow.show(a) { popup.refresh(); notifyAll() } },
                get = { prefs.clusterNavTakeover },
            ) { ClusterOverlayController.setNavTakeover(a, it); onChanged() }
            .toggle(
                a.getString(R.string.sg_hv),
                a.getString(R.string.sg_hv_desc),
                { prefs.simpleGaugeHv },
            ) { prefs.simpleGaugeHv = it; notifyAll() }
            .choice(
                a.getString(R.string.sg_unit),
                null,
                units.map { a.getString(it.labelRes) },
                { units.indexOf(PowerUnit.of(prefs.simpleGaugeUnit)).coerceAtLeast(0) },
            ) { prefs.simpleGaugeUnit = units[it].id; notifyAll() }
            .choice(
                a.getString(R.string.sg_cons),
                null,
                consSources.map { a.getString(it.labelRes) },
                { consSources.indexOf(GaugeConsSource.of(prefs.simpleGaugeCons)).coerceAtLeast(0) },
            ) { prefs.simpleGaugeCons = consSources[it].id; notifyAll() }
            .toggle(
                a.getString(R.string.sg_shift),
                a.getString(R.string.sg_shift_desc),
                { prefs.simpleGaugeShift },
            ) { prefs.simpleGaugeShift = it; notifyAll() }
            .toggle(
                a.getString(R.string.sg_sweep),
                a.getString(R.string.sg_sweep_desc),
                { prefs.simpleGaugeSweep },
            ) { prefs.simpleGaugeSweep = it; notifyAll() }
            .action(
                a.getString(R.string.sg_reset_peaks),
                a.getString(R.string.sg_reset_peaks_desc),
                a.getString(R.string.sg_reset_peaks_btn),
                dismiss = false,
            ) { onResetPeaks() }

        if (customMode) {
            val layouts = ModeLayout.entries
            val overrideColors = OverrideColor.entries
            val needles = NeedleStyle.entries
            val finishes = FaceFinish.entries
            val fxLevels = FxLevel.entries
            val presetLabel = a.getString(R.string.sg_preset)

            popup.column()
                .choice(
                    a.getString(R.string.sg_layout),
                    null,
                    layouts.map { a.getString(it.labelRes) },
                    { ModeLayout.fromOverride(prefs.simpleGaugeLayout)?.let { layouts.indexOf(it) } ?: 0 },
                ) { prefs.simpleGaugeLayout = if (it == 0) 0 else layouts[it].id + 1; notifyAll() }
                .choice(
                    a.getString(R.string.sg_accent),
                    null,
                    overrideColors.map { a.getString(it.labelRes) },
                    { overrideColors.indexOf(OverrideColor.of(prefs.simpleGaugeAccent)).coerceAtLeast(0) },
                ) { prefs.simpleGaugeAccent = overrideColors[it].id; notifyAll() }
                .choice(
                    a.getString(R.string.sg_regen_color),
                    null,
                    overrideColors.map { a.getString(it.labelRes) },
                    { overrideColors.indexOf(OverrideColor.of(prefs.simpleGaugeRegenColor)).coerceAtLeast(0) },
                ) { prefs.simpleGaugeRegenColor = overrideColors[it].id; notifyAll() }
                .choice(
                    a.getString(R.string.sg_needle),
                    null,
                    listOf(presetLabel) + needles.map { a.getString(it.labelRes) },
                    { NeedleStyle.fromOverride(prefs.simpleGaugeNeedle)?.let { needles.indexOf(it) + 1 } ?: 0 },
                ) { prefs.simpleGaugeNeedle = if (it == 0) 0 else needles[it - 1].id + 1; notifyAll() }
                .choice(
                    a.getString(R.string.sg_finish),
                    null,
                    listOf(presetLabel) + finishes.map { a.getString(it.labelRes) },
                    { FaceFinish.fromOverride(prefs.simpleGaugeFinish)?.let { finishes.indexOf(it) + 1 } ?: 0 },
                ) { prefs.simpleGaugeFinish = if (it == 0) 0 else finishes[it - 1].id + 1; notifyAll() }
                .choice(
                    a.getString(R.string.sg_fx),
                    null,
                    fxLevels.map { a.getString(it.labelRes) },
                    { fxLevels.indexOf(FxLevel.of(prefs.simpleGaugeFx)).coerceAtLeast(0) },
                ) { prefs.simpleGaugeFx = fxLevels[it].id; notifyAll() }
        }

        popup.show { notifyAll() }
    }
}
