package app.mg4dash.ui

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.PowerFlowHistory
import app.mg4dash.energy.PowerFlowHistory.Mood
import app.mg4dash.energy.PowerFlowHistory.Window
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Right-pane Energy Flow & Battery Mood card mounted inside the Driver screen's "Trips" pill.
 *
 * Focuses on:
 *  1. Battery remaining (% and range) + live 5-tier Battery Mood badge
 *  2. Glowing Drivetrain Out (cyan) & Regen (emerald) consumption-over-time wave with longer tails
 *  3. Recent energy used & recovered over the selected window (5m / 15m / 30m / Trip), with full
 *     trip history tucked behind a compact "Trips ›" button.
 */
class EnergyFlowPanel(
    private val a: Activity,
    private val onOpenTrips: () -> Unit,
) : LinearLayout(a) {

    private val k = Kit(a)
    private val prefs = Prefs(a)
    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    private val medFont = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val boldFont = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private val valueFont = Themes.valueFont(a)

    private var window: Window = Window.M15
    private var scope: CoroutineScope? = null

    private val battLeftText = TextView(a).apply {
        typeface = valueFont
        textSize = 26f
        setTextColor(k.color(R.color.text_value))
        maxLines = 1
        includeFontPadding = false
    }
    private val battRangeText = TextView(a).apply {
        typeface = medFont
        textSize = 16f
        setTextColor(k.color(R.color.text_sub))
        maxLines = 1
        includeFontPadding = false
    }
    private val moodBadge = TextView(a).apply {
        typeface = boldFont
        textSize = 15f
        gravity = Gravity.CENTER
        maxLines = 1
        includeFontPadding = false
        setPadding(dp(14), dp(6), dp(14), dp(6))
    }

    private val windowPills = mutableListOf<TextView>()
    private val chart = EnergyFlowChartView(a)

    private val usedText = TextView(a).apply {
        typeface = medFont
        textSize = 14.5f
        setTextColor(0xFFE2E8F0.toInt())
        maxLines = 1
        includeFontPadding = false
    }
    private val regenText = TextView(a).apply {
        typeface = medFont
        textSize = 14.5f
        setTextColor(0xFF34D399.toInt())
        maxLines = 1
        includeFontPadding = false
    }
    private val tripsBtn = TextView(a).apply {
        text = "${a.getString(R.string.tr_filter_trips)} ›"
        typeface = medFont
        textSize = 14.5f
        gravity = Gravity.CENTER
        setTextColor(k.color(R.color.text_value))
        setPadding(dp(14), dp(7), dp(14), dp(7))
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(0x22FFFFFF)
            setStroke(dp(1), 0x33FFFFFF)
        }
        isClickable = true
        isFocusable = true
        setOnClickListener { onOpenTrips() }
    }

    init {
        orientation = VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(12))
        setBackgroundResource(R.drawable.bg_panel)

        // 1. Header: Battery left + Mood badge
        val header = LinearLayout(a).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val battCol = LinearLayout(a).apply {
            orientation = HORIZONTAL
            gravity = Gravity.BOTTOM
            addView(battLeftText, LayoutParams(-2, -2))
            addView(battRangeText, LayoutParams(-2, -2).apply { leftMargin = dp(8); bottomMargin = dp(2) })
        }
        header.addView(battCol, LayoutParams(0, -2, 1f))
        header.addView(moodBadge, LayoutParams(-2, -2))
        addView(header, LayoutParams(-1, -2))

        // 2. Time window pills (5m / 15m / 30m / Trip)
        val pillsRow = LinearLayout(a).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
        }
        Window.entries.forEachIndexed { idx, w ->
            val pill = TextView(a).apply {
                text = w.label
                typeface = medFont
                textSize = 14f
                gravity = Gravity.CENTER
                maxLines = 1
                includeFontPadding = false
                setPadding(dp(10), dp(6), dp(10), dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (window != w) {
                        window = w
                        paintPills()
                        refreshNow()
                    }
                }
            }
            windowPills += pill
            pillsRow.addView(pill, LayoutParams(0, -2, 1f).apply { if (idx > 0) leftMargin = dp(6) })
        }
        addView(pillsRow, LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // 3. Main glowing Energy Flow wave chart
        addView(chart, LayoutParams(-1, 0, 1f).apply { topMargin = dp(10); bottomMargin = dp(10) })

        // 4. Compact footer: recent used + regen + subtle "Trips ›" button
        val footer = LinearLayout(a).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val statsCol = LinearLayout(a).apply {
            orientation = VERTICAL
            addView(usedText, LayoutParams(-2, -2))
            addView(regenText, LayoutParams(-2, -2).apply { topMargin = dp(2) })
        }
        footer.addView(statsCol, LayoutParams(0, -2, 1f))
        footer.addView(tripsBtn, LayoutParams(-2, -2))
        addView(footer, LayoutParams(-1, -2))

        paintPills()
        refreshNow()
    }

    private fun paintPills() {
        Window.entries.forEachIndexed { i, w ->
            val active = w == window
            val tv = windowPills[i]
            tv.setTextColor(if (active) 0xFFECFEFF.toInt() else 0x99CBD5E1.toInt())
            tv.typeface = if (active) boldFont else medFont
            tv.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                if (active) {
                    setColor(0x3806B6D4)
                    setStroke(dp(1), 0xCC22D3EE.toInt())
                } else {
                    setColor(0x14FFFFFF)
                    setStroke(dp(1), 0x1EFFFFFF)
                }
            }
        }
    }

    private fun paintMood(mood: Mood) {
        moodBadge.text = "● ${mood.label}"
        moodBadge.setTextColor(mood.color)
        moodBadge.background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor((mood.color and 0x00FFFFFF) or (mood.bgAlpha shl 24))
            setStroke(dp(1), (mood.color and 0x00FFFFFF) or (0x88 shl 24))
        }
    }

    fun shown(on: Boolean) {
        if (on == (scope != null)) return
        scope?.cancel()
        scope = null
        if (!on) return
        refreshNow()
        scope = MainScope().also { s ->
            s.launch {
                while (isActive) {
                    if (BuildConfig.MOCK) PowerFlowHistory.tickMockLive()
                    refreshNow()
                    delay(1_000L)
                }
            }
        }
    }

    fun render(s: VehicleState) {
        val soc = TrueSocStore.shownPercent(s)
        battLeftText.text = soc?.let { "$it%" } ?: "—"
        battRangeText.text = s.rangeKm?.let { "· ${Units.distText(a, it.toFloat())}" } ?: ""
    }

    private fun refreshNow() {
        val s = CarBridge.state.value
        render(s)
        val capKwh = when (prefs.batteryModel) {
            51 -> 50.8f
            77 -> 74.4f
            else -> 61.7f
        }
        val snap = PowerFlowHistory.snapshot(window, batteryCapacityKwh = capKwh)
        chart.setSnapshot(snap, window)
        paintMood(snap.mood)
        usedText.text = String.format(
            Locale.US,
            "Used %s: −%.1f kWh (−%.0f%%)",
            window.label,
            snap.usedKwh,
            snap.usedPct,
        )
        regenText.text = String.format(Locale.US, "Regen: +%.1f kWh", snap.regenKwh)
    }

    override fun onDetachedFromWindow() {
        shown(false)
        super.onDetachedFromWindow()
    }
}
