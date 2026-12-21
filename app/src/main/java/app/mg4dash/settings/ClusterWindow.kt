/*
 * MG4Dash — standalone 7" instrument cluster display settings & live preview window.
 * Lets the driver toggle "Replace default Navigation tile" (background-rendering the Drive-Mode
 * Drift Power Gauge or any cluster gauge onto Display #1), preview the exact 260×260 cluster tile
 * live, configure steering-wheel cycling, units, power scale, and re-send SAIC's ready signal.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.mg4dash.settings

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.cluster.ClusterConsUnit
import app.mg4dash.cluster.ClusterGaugeKind
import app.mg4dash.cluster.ClusterGaugeView
import app.mg4dash.cluster.ClusterLiveState
import app.mg4dash.cluster.ClusterOverlayController
import app.mg4dash.cluster.ClusterPolicy
import app.mg4dash.cluster.ClusterTab
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Rows
import app.mg4dash.ui.SwitchView
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Toasts
import app.mg4dash.ui.Windows
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.windowTextSize

object ClusterWindow {

    fun gaugeLabel(a: Activity, kind: ClusterGaugeKind?): String = when (kind) {
        null -> a.getString(R.string.cluster_gauge_stock)
        ClusterGaugeKind.DRIFT_POWER -> a.getString(R.string.cluster_gauge_drift)
        ClusterGaugeKind.DRIFT_LITE -> a.getString(R.string.cluster_gauge_drift_lite)
        ClusterGaugeKind.POWER -> a.getString(R.string.cluster_gauge_power)
        ClusterGaugeKind.CONSUMPTION -> a.getString(R.string.cluster_gauge_cons)
        ClusterGaugeKind.BATTERY_CABIN -> a.getString(R.string.cluster_gauge_battery)
        ClusterGaugeKind.TYRES -> a.getString(R.string.cluster_gauge_tyres)
        ClusterGaugeKind.CHARGING -> a.getString(R.string.cluster_gauge_charging)
    }

    private fun tabLabel(a: Activity, tab: ClusterTab?): String = when (tab) {
        ClusterTab.TRIP_COMPUTER -> a.getString(R.string.cluster_tab_trip)
        ClusterTab.NAVIGATION -> a.getString(R.string.cluster_tab_nav)
        ClusterTab.MEDIA -> a.getString(R.string.cluster_tab_media)
        ClusterTab.CALL -> a.getString(R.string.cluster_tab_call)
        ClusterTab.WARNINGS -> a.getString(R.string.cluster_tab_warnings)
        ClusterTab.SETTINGS -> a.getString(R.string.cluster_tab_settings)
        ClusterTab.ADAS -> a.getString(R.string.cluster_tab_adas)
        else -> "—"
    }

    fun show(a: Activity, closed: () -> Unit = {}) {
        val prefs = Prefs(a)
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val help = Rows.Help(a, a.getString(R.string.cluster_title), a.getString(R.string.cluster_desc))
        box.addView(help.caption(bottomDp = 12), LinearLayout.LayoutParams(-1, -2))

        // ── Live 260×260 7" Cluster Navigation Tile Preview Card + Hardware Status ──
        val previewCard = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Rows.groupBackground(a)
            setPadding(dp(20), dp(18), dp(20), dp(18))
        }
        val previewSize = dp(220)
        val previewGauge = ClusterGaugeView(a)
        val bezel = FrameLayout(a).apply {
            background = GradientDrawable().apply {
                setColor(ClusterGaugeView.CLUSTER_BG)
                corners(a, dp(22).toFloat())
                edge(a, dp(2), Themes.color(a, R.color.panel_border))
            }
            setPadding(dp(8), dp(8), dp(8), dp(8))
            clipToOutline = true
            addView(previewGauge, FrameLayout.LayoutParams(previewSize, previewSize, Gravity.CENTER))
            isClickable = true
            isFocusable = true
        }

        val infoCol = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val statusTitle = TextView(a).apply {
            setTextColor(Themes.color(a, R.color.text_value))
            windowTextSize(Rows.TITLE_SP)
        }
        val statusSub = TextView(a).apply {
            setTextColor(Themes.color(a, R.color.text_sub))
            windowTextSize(Rows.SUB_SP)
        }
        val bgStatus = TextView(a).apply {
            setTextColor(Themes.color(a, R.color.text_sub))
            windowTextSize(Rows.SUB_SP)
        }
        val tapHint = TextView(a).apply {
            text = a.getString(R.string.cluster_preview_hint)
            setTextColor(Themes.select(a))
            windowTextSize(Rows.SUB_SP)
        }
        infoCol.addView(statusTitle, LinearLayout.LayoutParams(-1, -2))
        infoCol.addView(statusSub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        infoCol.addView(bgStatus, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        infoCol.addView(tapHint, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        previewCard.addView(bezel, LinearLayout.LayoutParams(-2, -2))
        previewCard.addView(infoCol, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(24) })
        box.addView(previewCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        // ── Controls ──
        val navSw = SwitchView(a)
        val navGaugeVal = Rows.value(a, "")
        val mediaGaugeVal = Rows.value(a, "")
        val wheelSw = SwitchView(a)
        val chargeSw = SwitchView(a)
        val powerMaxVal = Rows.value(a, "")
        val powerUnitVal = Rows.value(a, "")
        val consUnitVal = Rows.value(a, "")
        val refreshVal = Rows.value(a, "")
        val fxSw = SwitchView(a)
        val alwaysSw = SwitchView(a)

        val navChoices = listOf(
            ClusterGaugeKind.DRIFT_POWER,
            ClusterGaugeKind.DRIFT_LITE,
            ClusterGaugeKind.POWER,
            ClusterGaugeKind.CONSUMPTION,
            ClusterGaugeKind.BATTERY_CABIN,
            ClusterGaugeKind.TYRES,
            ClusterGaugeKind.CHARGING,
        )
        val mediaChoices: List<ClusterGaugeKind?> = listOf(
            null,
            ClusterGaugeKind.DRIFT_POWER,
            ClusterGaugeKind.DRIFT_LITE,
            ClusterGaugeKind.POWER,
            ClusterGaugeKind.CONSUMPTION,
            ClusterGaugeKind.BATTERY_CABIN,
            ClusterGaugeKind.TYRES,
        )

        fun powerMaxLabel(kw: Int): String = if (kw == 0) {
            a.getString(R.string.cluster_scale_auto, ClusterPolicy.effectiveMaxKw(0, prefs.clusterPowerLearned))
        } else {
            "$kw kW"
        }

        fun refreshUi(live: ClusterLiveState = ClusterOverlayController.live.value) {
            navSw.on = prefs.clusterNavTakeover
            val navKind = ClusterGaugeKind.fromId(prefs.clusterNavGauge)
            val mediaKind = ClusterGaugeKind.fromIdOrNull(prefs.clusterMediaGauge)

            navGaugeVal.text = "${gaugeLabel(a, navKind)}  \u25BE"
            mediaGaugeVal.text = "${gaugeLabel(a, mediaKind)}  \u25BE"
            wheelSw.on = prefs.clusterWheelCycle
            chargeSw.on = prefs.clusterChargeAuto
            powerMaxVal.text = "${powerMaxLabel(prefs.clusterPowerMax)}  \u25BE"
            powerUnitVal.text = "${if (prefs.clusterUseHp) a.getString(R.string.cluster_unit_hp) else "kW"}  \u25BE"
            val dist = if (live.snapshot.miles) "mi" else "km"
            val consText = if (ClusterConsUnit.fromId(prefs.clusterConsUnit) == ClusterConsUnit.WH_PER_DIST) "Wh/$dist" else "kWh/100$dist"
            consUnitVal.text = "$consText  \u25BE"
            refreshVal.text = "${prefs.clusterRefreshMs} ms  \u25BE"
            fxSw.on = prefs.clusterFx
            alwaysSw.on = prefs.clusterAlwaysShow

            statusTitle.text = if (live.displayId != null) {
                a.getString(R.string.cluster_status_display, live.displayId, live.displayWidth, live.displayHeight)
            } else {
                a.getString(R.string.cluster_status_preview)
            }
            val activeWord = if (prefs.clusterNavTakeover) a.getString(R.string.sm_on) else a.getString(R.string.sm_off)
            statusSub.text = a.getString(R.string.cluster_status_detail, activeWord, tabLabel(a, live.currentTab))
            bgStatus.text = a.getString(
                if (prefs.clusterNavTakeover || mediaKind != null) R.string.cluster_bg_active else R.string.cluster_bg_idle,
            )

            previewGauge.bind(live.visibleGauge ?: navKind, live.snapshot, animateMs = 240L)
        }

        bezel.setOnClickListener {
            ClusterOverlayController.cycleGauge(a, +1)
            refreshUi()
        }

        // Primary Takeover Group
        val mainGroup = Rows.group(a)
        Rows.add(mainGroup, Rows.rowWithHelp(
            a,
            a.getString(R.string.cluster_nav_takeover),
            a.getString(R.string.cluster_nav_takeover_desc),
            navSw,
        ) {
            ClusterOverlayController.setNavTakeover(a, !prefs.clusterNavTakeover)
            refreshUi()
        })
        Rows.add(mainGroup, Rows.row(a, a.getString(R.string.cluster_nav_gauge), null, navGaugeVal) {
            val cur = navChoices.indexOf(ClusterGaugeKind.fromId(prefs.clusterNavGauge)).coerceAtLeast(0)
            Windows.pick(a, a.getString(R.string.cluster_nav_gauge), navChoices.map { gaugeLabel(a, it) }, selected = cur) { idx ->
                prefs.clusterNavGauge = navChoices[idx].id
                ClusterOverlayController.nudge()
                refreshUi()
            }
        })
        Rows.add(mainGroup, Rows.row(a, a.getString(R.string.cluster_media_gauge), null, mediaGaugeVal) {
            val cur = mediaChoices.indexOf(ClusterGaugeKind.fromIdOrNull(prefs.clusterMediaGauge)).coerceAtLeast(0)
            Windows.pick(a, a.getString(R.string.cluster_media_gauge), mediaChoices.map { gaugeLabel(a, it) }, selected = cur) { idx ->
                prefs.clusterMediaGauge = mediaChoices[idx]?.id ?: ClusterGaugeKind.NONE
                ClusterOverlayController.sync("media gauge")
                refreshUi()
            }
        })
        Rows.add(mainGroup, Rows.rowWithHelp(
            a,
            a.getString(R.string.cluster_wheel_cycle),
            a.getString(R.string.cluster_wheel_cycle_desc),
            wheelSw,
        ) {
            prefs.clusterWheelCycle = !prefs.clusterWheelCycle
            refreshUi()
        })
        Rows.add(mainGroup, Rows.row(a, a.getString(R.string.cluster_charge_auto), null, chargeSw) {
            prefs.clusterChargeAuto = !prefs.clusterChargeAuto
            ClusterOverlayController.nudge()
            refreshUi()
        })
        box.addView(mainGroup)

        // Gauge Tuning Group
        box.addView(Rows.header(a, a.getString(R.string.cluster_section_tuning)))
        val tuneGroup = Rows.group(a)
        Rows.add(tuneGroup, Rows.row(a, a.getString(R.string.cluster_power_scale), null, powerMaxVal) {
            val choices = ClusterPolicy.POWER_MAX_CHOICES
            val cur = choices.indexOf(prefs.clusterPowerMax).coerceAtLeast(0)
            Windows.pick(a, a.getString(R.string.cluster_power_scale), choices.map { powerMaxLabel(it) }, selected = cur) { idx ->
                prefs.clusterPowerMax = choices[idx]
                ClusterOverlayController.nudge()
                refreshUi()
            }
        })
        Rows.add(tuneGroup, Rows.row(a, a.getString(R.string.cluster_power_unit), null, powerUnitVal) {
            val labels = listOf("kW", a.getString(R.string.cluster_unit_hp))
            Windows.pick(a, a.getString(R.string.cluster_power_unit), labels, selected = if (prefs.clusterUseHp) 1 else 0) { idx ->
                prefs.clusterUseHp = idx == 1
                ClusterOverlayController.nudge()
                refreshUi()
            }
        })
        Rows.add(tuneGroup, Rows.row(a, a.getString(R.string.cluster_cons_unit), null, consUnitVal) {
            val dist = if (ClusterOverlayController.live.value.snapshot.miles) "mi" else "km"
            val units = listOf(ClusterConsUnit.KWH_PER_100, ClusterConsUnit.WH_PER_DIST)
            val labels = listOf("kWh/100$dist", "Wh/$dist")
            val cur = units.indexOf(ClusterConsUnit.fromId(prefs.clusterConsUnit)).coerceAtLeast(0)
            Windows.pick(a, a.getString(R.string.cluster_cons_unit), labels, selected = cur) { idx ->
                prefs.clusterConsUnit = units[idx].id
                ClusterOverlayController.nudge()
                refreshUi()
            }
        })
        Rows.add(tuneGroup, Rows.row(a, a.getString(R.string.cluster_refresh), null, refreshVal) {
            val choices = ClusterPolicy.REFRESH_CHOICES_MS
            val cur = choices.indexOf(prefs.clusterRefreshMs).coerceAtLeast(1)
            Windows.pick(a, a.getString(R.string.cluster_refresh), choices.map { "$it ms" }, selected = cur) { idx ->
                prefs.clusterRefreshMs = choices[idx]
                ClusterOverlayController.nudge()
                refreshUi()
            }
        })
        Rows.add(tuneGroup, Rows.rowWithHelp(
            a,
            a.getString(R.string.cluster_fx),
            a.getString(R.string.cluster_fx_desc),
            fxSw,
        ) {
            prefs.clusterFx = !prefs.clusterFx
            ClusterOverlayController.nudge()
            refreshUi()
        })
        box.addView(tuneGroup)

        // Display Compatibility & Signal Group
        box.addView(Rows.header(a, a.getString(R.string.cluster_section_compat)))
        val compatGroup = Rows.group(a)
        Rows.add(compatGroup, Rows.rowWithHelp(
            a,
            a.getString(R.string.cluster_always_show),
            a.getString(R.string.cluster_always_show_desc),
            alwaysSw,
        ) {
            prefs.clusterAlwaysShow = !prefs.clusterAlwaysShow
            ClusterOverlayController.nudge()
            refreshUi()
        })
        Rows.add(compatGroup, Rows.row(
            a,
            a.getString(R.string.cluster_resend_ready),
            null,
            Rows.actionButton(a, a.getString(R.string.cluster_send_btn)) {
                ClusterOverlayController.resendReadyNow(a) { ok ->
                    if (!a.isFinishing && !a.isDestroyed) {
                        Toasts.show(a, if (ok) R.string.cluster_signal_ok else R.string.cluster_signal_fail)
                    }
                }
            },
            null,
        ))
        box.addView(compatGroup)

        // Periodic live refresh of the preview while this window stays open
        val uiHandler = Handler(Looper.getMainLooper())
        var open = true
        val liveTick = object : Runnable {
            override fun run() {
                if (!open || a.isFinishing || a.isDestroyed) return
                ClusterOverlayController.refreshStatusSnapshot(a)
                refreshUi()
                uiHandler.postDelayed(this, 600L)
            }
        }
        ClusterOverlayController.refreshStatusSnapshot(a)
        refreshUi()
        uiHandler.postDelayed(liveTick, 350L)

        Windows.show(a, a.getString(R.string.cluster_title), box, widthDp = 960, icon = R.drawable.ic_cluster_gauge, help = help) {
            open = false
            uiHandler.removeCallbacks(liveTick)
            closed()
        }
    }
}
