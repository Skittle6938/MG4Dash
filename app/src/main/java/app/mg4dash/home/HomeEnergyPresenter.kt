package app.mg4dash.home

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import app.mg4dash.MainActivity
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ConsumptionEstimator
import app.mg4dash.halfUnit
import app.mg4dash.powerRange
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units
import app.mg4dash.ui.ChargeButton
import app.mg4dash.ui.ChargeCardMount
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.Themes
import app.mg4dash.ui.put

/** Renders the home Energy card, its live charge curve overlay, quarter-size adaptation and low-battery plug blink. */
internal class HomeEnergyPresenter(private val host: MainActivity) {

    /** Height of the power card's battery bar, unplugged (start marker included). */
    private var gaugeHeight = 0
    /** Energy card's own text sizes (sp) and gauge height (px), before a quarter shrinks them. */
    private var energyBase: FloatArray? = null
    /** The energy card during a charge or V2L (design A1, 01/12/2026): the live curve in place of its rows. */
    private var chargeMount: ChargeCardMount? = null
    private var chargeOverlay: LinearLayout? = null
    private var chargeRow: LinearLayout? = null
    private var chargeOnBar = false
    private var chargeTitleVis = View.VISIBLE
    /** Plug icon under the range: blinks gently below 30 %, faster below 15 % (#29). */
    private var plugBlink: ObjectAnimator? = null
    private var plugBlinkMs = 0L

    fun energyForm(quarter: Boolean) {
        val sp = host.resources.displayMetrics.scaledDensity
        val b = host.b
        val base = energyBase ?: floatArrayOf(
            b.battery.textSize / sp, b.range.textSize / sp, b.consumption.textSize / sp,
            b.consAvgLabel.textSize / sp, b.batteryGauge.layoutParams.height.toFloat(),
        ).also { energyBase = it }
        // The compact numbers of the bottom bar's energy card (#43), never bigger than the card's own
        val want = if (quarter) floatArrayOf(
            minOf(46f, base[0]), minOf(25f, base[1]), minOf(25f, base[2]), minOf(16f, base[3]),
            if (base[4] > 0) minOf(52 * host.resources.displayMetrics.density, base[4]) else base[4],
        ) else base
        b.battery.setTextSize(TypedValue.COMPLEX_UNIT_SP, want[0])
        b.range.setTextSize(TypedValue.COMPLEX_UNIT_SP, want[1])
        b.consumption.setTextSize(TypedValue.COMPLEX_UNIT_SP, want[2])
        b.consAvgLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, want[3])
        if (base[4] > 0) b.batteryGauge.layoutParams = b.batteryGauge.layoutParams.apply { height = want[4].toInt() }
    }

    fun renderEnergy(s: VehicleState, avg: Float?) {
        val b = host.b
        // The % shown (true SOC with its option on), the trip's start in the same scale
        val shown = TrueSocStore.shown(s)
        val batteryText = VehicleState.socLabel(s) ?: "— %"
        b.batteryGauge.currentBubble = false   // the large % is just above
        b.batteryGauge.soc = shown ?: 0f
        b.batteryGauge.tripStart = TrueSocStore.tripStart()
        b.batteryGauge.charging = VehicleState.isCharging(s.chargeStatus)
        blinkPlug(TrueSocStore.shownPercent(s))
        val rangeText = s.rangeKm?.let { Units.distText(host, it.toFloat()) } ?: "— ${Units.distUnit(host)}"
        // Power card (#29): units half the size of the numbers
        b.battery.put(if (host.cardPower) host.halfUnit(batteryText) else batteryText)
        // Power card (#29): range from the consumption chosen with a tap on the kWh/100
        b.range.put(if (host.cardPower) host.powerRange(s) else rangeText)
        b.consumption.put(avg?.let { Units.consText(host, it) } ?: "—")
        b.consAvgLabel.put(host.getString(if (Units.miles(host)) R.string.cons_avg_mi else R.string.cons_avg))
        b.driveMode.put(VehicleState.driveModeLabel(s.driveMode))
        b.kersGauge.value = if (s.onePedal == 1) 4 else VehicleState.regenGauge(s.regenLevel)
        b.kersLabel.put(VehicleState.regenLabel(s.regenLevel, s.onePedal))
        // Charge state: values found in the stock launcher, not yet confirmed on the
        // vehicle; only "charging" is shown when a remaining time is provided.
        val remain = s.chargeRemainMin
        val discharge = VehicleState.isDischargeMode(s.chargeStatus)
        b.chargeState.put(when {
            !VehicleState.isPlugged(s.chargeStatus) -> ""
            VehicleState.isCharging(s.chargeStatus) && remain != null && remain in 1..2000 ->
                host.getString(R.string.charging_eta, remain / 60, remain % 60)
            else -> VehicleState.chargeStatusLabel(s.chargeStatus)
        })
        b.chargeState.setTextColor(host.color(if (discharge) R.color.accent_heat else R.color.accent_energy))
        // Button as on the stock launcher: inactive with the cable unplugged, and switches
        // automatically to "V2L" when a discharge adapter is plugged in.
        b.chargeAction.isEnabled = VehicleState.isPlugged(s.chargeStatus)
        // "Power" card: the charge / V2L line only appears with the cable plugged in (#29)
        if (host.cardPower) {
            val plugged = VehicleState.isPlugged(s.chargeStatus)
            (b.chargeState.parent as View).visibility = if (plugged) View.VISIBLE else View.GONE
            // Cable plugged in: the charge line takes the place, the plug under the km disappears
            b.rangePlug.visibility = View.GONE
            // ... and so does the trip start marker: the bar moves up under the numbers, the km
            // stay aligned with the % without the charge button pushing them (#29)
            if (plugged) b.batteryGauge.tripStart = null
            val lp = b.batteryGauge.layoutParams as LinearLayout.LayoutParams
            if (gaugeHeight == 0) gaugeHeight = lp.height
            val want = if (plugged) (26 * host.resources.displayMetrics.density).toInt() else gaugeHeight
            if (lp.height != want) {
                lp.height = want
                b.batteryGauge.layoutParams = lp
            }
        }
        b.chargeAction.visibility = if (CarBridge.chargeControl) View.VISIBLE else View.GONE
        b.chargeAction.setBackgroundResource(if (discharge) R.drawable.bg_chip_heat else R.drawable.bg_chip)
        b.chargeAction.setTextColor(ContextCompat.getColorStateList(host, if (discharge) R.color.chip_text_heat else R.color.chip_text))
        b.chargeAction.isSelected = ChargeButton.stops(s)
        b.chargeAction.put(ChargeButton.label(host, s))
        placeChargeOnBar(VehicleState.isPlugged(s.chargeStatus))
        renderCharge(s)
    }

    fun renderCharge(s: VehicleState = CarBridge.state.value) {
        if (host.simpleMode) return
        val m = chargeMount ?: ChargeCardMount(host, host.b.energyCard) { listOf(chargeOverlay) }.also { chargeMount = it }
        val was = m.active
        m.update(ChargeLog.live.value, s)
        // Back to the card as it was: drawn again from the car's state
        if (was && !m.active) renderEnergy(s, ConsumptionEstimator.average.value)
    }

    /**
     * The charge line on the bar's own line (#29): the time on the left of the icons, on two lines when one is too
     * wide, the button on the right. Room short (every icon shown): both go over the icons, the time on a solid
     * background. The card never moves down, so the trip start marker stays under the battery bar.
     */
    fun placeChargeOnBar(plugged: Boolean) {
        val ev = host.panels[Card.ENERGY] ?: return
        val bar = host.connections
        val f = host.connectionsHost.connFrame
        val b = host.b
        val on = host.cardPower && plugged && f != null && f.shown == Card.ENERGY && bar != null && bar.parent === f.box &&
            f.slot.size.form == HomeSlots.Size.SMALL   // only the small places: the others have room under the bar (#29, 23/11)
        val rowV = b.chargeState.parent.let { if (it === chargeOverlay) chargeRow!! else it as LinearLayout }
        chargeRow = rowV
        val title = rowV.getChildAt(0)
        if (on) {
            if (bar!!.width == 0 || ev.width == 0) {
                ev.post { renderEnergy(CarBridge.state.value, ConsumptionEstimator.average.value) }
                return
            }
            if (!chargeOnBar) chargeTitleVis = title.visibility
            chargeOnBar = true
            // The card exactly as unplugged (23/11): the same room kept for the bar, the emptied charge row gone,
            // so the %, the km and the battery bar never move when plugging in
            host.connectionsHost.reserveConnections(f!!, true)
            title.visibility = View.GONE
            val btnH = b.chargeAction.layoutParams.height
            rowV.visibility = View.GONE
            // The room under the bar kept: the trip start marker stays (#29, 23/11)
            b.batteryGauge.tripStart = TrueSocStore.tripStart()
            (b.batteryGauge.layoutParams as LinearLayout.LayoutParams).let { g ->
                if (gaugeHeight != 0 && g.height != gaugeHeight) {
                    g.height = gaugeHeight
                    b.batteryGauge.layoutParams = g
                }
            }
            // Over the bar: an overlay in the place, above the icons
            val box = f.box
            val ov = chargeOverlay ?: LinearLayout(host).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }.also { chargeOverlay = it }
            if (b.chargeState.parent !== ov) {
                (b.chargeState.parent as? ViewGroup)?.removeView(b.chargeState)
                (b.chargeAction.parent as? ViewGroup)?.removeView(b.chargeAction)
                ov.removeAllViews()
                ov.addView(b.chargeState, LinearLayout.LayoutParams(-2, -2))
                ov.addView(View(host), LinearLayout.LayoutParams(0, 1, 1f))
                ov.addView(b.chargeAction, LinearLayout.LayoutParams(-2, btnH))
            }
            if (ov.parent !== box) {
                (ov.parent as? ViewGroup)?.removeView(ov)
                box.addView(ov)
            }
            ov.elevation = bar.elevation + host.dp(1)
            val barTop = (bar.layoutParams as FrameLayout.LayoutParams).topMargin
            ov.layoutParams = FrameLayout.LayoutParams(-1, btnH, Gravity.TOP).apply {
                topMargin = barTop - (btnH - host.dp(host.connectionsHost.connBarDp)) / 2
                leftMargin = ev.left + ev.paddingLeft
                rightMargin = box.width - ev.right + ev.paddingRight
            }
            // One line if it fits left of the icons, else two; still too wide: over the icons, on a solid background
            val st = b.chargeState
            st.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
            val full = st.text.toString().replace("\n", " · ")
            val room = bar.left - ev.left - ev.paddingLeft - host.dp(10)
            val p = Paint(st.paint)
            fun w(t: String, sp: Float) = t.split("\n").maxOf {
                p.apply { textSize = sp * host.resources.displayMetrics.scaledDensity }.measureText(it)
            }
            val split = full.replace(" · ", "\n").replace(", ", ",\n").replace(" : ", " :\n").replace(": ", ":\n")
            // No natural break: at the space nearest the middle
            val two = if ("\n" in split || ' ' !in full) split
            else full.indices.filter { full[it] == ' ' }.minBy { kotlin.math.abs(it - full.length / 2) }
                .let { full.substring(0, it) + "\n" + full.substring(it + 1) }
            val (text, sp) = when {
                w(full, 19f) <= room -> full to 19f
                w(two, 17f) <= room -> two to 17f
                else -> two to 16f
            }
            if (st.text.toString() != text) st.text = text
            st.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            st.maxLines = 2
            st.setLineSpacing(0f, 0.92f)
            st.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            val over = w(text, sp) > room
            st.background = if (!over) null else GradientDrawable().apply {
                setColor(Themes.attr(host, R.attr.mgPanel, 0xFF000000.toInt()))
                cornerRadius = host.dp(8).toFloat()
            }
            st.setPadding(0, 0, if (over) host.dp(10) else 0, 0)
        } else if (chargeOnBar) {
            chargeOnBar = false
            chargeOverlay?.let { ov ->
                ov.removeAllViews()
                (ov.parent as? ViewGroup)?.removeView(ov)
                rowV.addView(b.chargeState, 1, LinearLayout.LayoutParams(-2, -2).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    rightMargin = host.dp(10)
                })
                rowV.addView(b.chargeAction, 2, LinearLayout.LayoutParams(-2, b.chargeAction.layoutParams?.height ?: host.dp(44)))
            }
            title.visibility = chargeTitleVis
            rowV.visibility = if (host.cardPower && !plugged) View.GONE else View.VISIBLE
            b.chargeState.background = null
            b.chargeState.setPadding(0, 0, 0, 0)
            b.chargeState.maxLines = 1
            b.chargeState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            if (f != null) host.connectionsHost.reserveConnections(f, true)
        }
    }

    private fun blinkPlug(soc: Int?) {
        val ms = when {
            soc == null -> 0L
            soc < 15 -> 500L
            soc < 30 -> 1400L
            else -> 0L
        }
        if (ms == plugBlinkMs) return
        plugBlinkMs = ms
        val plug: View = host.b.rangePlug
        plugBlink?.cancel()
        plugBlink = null
        plug.alpha = 1f
        if (ms > 0) plugBlink = ObjectAnimator.ofFloat(plug, View.ALPHA, 1f, 0.15f).apply {
            duration = ms
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }
}
