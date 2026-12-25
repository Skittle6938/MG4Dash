package app.mg4dash.ui

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargeSession

/**
 * The energy card during a charge or V2L (design A1 chosen by the owner, 01/12/2026): the kind, the %, the kWh, the power and
 * a small live curve of the last minutes, with the card's own charge button, large (the owner: stop without opening the live
 * page; Stop or Charge, Stop or Start V2L, from the car's state) and, for a fast charge without a price, "Price?" (the owner
 * Q6: asked from the start, while charging). A touch anywhere else opens the live charge page; a long press, the card's
 * options as before.
 */
class ChargeCard(private val a: Activity) : FrameLayout(a) {
    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun col(res: Int) = Themes.color(a, res)

    /** Each text's size at full scale: first, the texts below fill it while they are built. */
    private val sizes = mutableMapOf<TextView, Float>()
    private val dot = View(a)
    private val kindText = text(15f, R.color.text_sub).apply { titleSpacing = .14f; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }
    private val price = chip(a.getString(R.string.chg_price_ask), R.color.accent_action)
    private val action = TextView(a).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f); gravity = Gravity.CENTER; titleSpacing = .06f; isSingleLine = true
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        background = GradientDrawable().apply { corners(a, dp(14f)) }
        setPadding(dp(24f).toInt(), 0, dp(24f).toInt(), 0)
        minWidth = dp(150f).toInt()
        sizes[this] = 19f
    }
    /** The label pressed and when: the button waits for the car to follow (a few seconds). */
    private var pressed: String? = null
    private var pressedAt = 0L
    private val chevron = text(30f, R.color.text_title).apply { text = "›" }
    private val soc = text(62f, R.color.text_value, light = true)
    private val kwh = text(22f, R.color.text_value)
    private val elapsed = text(17f, R.color.text_sub)
    private val kw = text(64f, R.color.text_value, light = true)
    private val speed = text(17f, R.color.text_sub)
    private val chart = ChargeChart(a, mini = true)
    private val footLeft = text(16f, R.color.text_sub)
    private val footRight = text(16f, R.color.text_value)
    private val head = LinearLayout(a)
    private val numbers = LinearLayout(a)
    private val foot = LinearLayout(a)
    private var session: ChargeSession? = null

    private fun text(spSize: Float, color: Int, light: Boolean = false) = TextView(a).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, spSize); setTextColor(col(color)); isSingleLine = true; includeFontPadding = false
        if (light) typeface = Themes.valueFont(a)
        sizes[this] = spSize
    }

    private fun chip(label: String, color: Int) = TextView(a).apply {
        text = label; setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f); setTextColor(col(color)); gravity = Gravity.CENTER
        titleSpacing = .06f; isSingleLine = true
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        background = GradientDrawable().apply { setColor(col(R.color.button_idle)); corners(a, dp(12f)); edge(a, 1, col(R.color.panel_border)) }
        setPadding(dp(14f).toInt(), 0, dp(14f).toInt(), 0)
        sizes[this] = 15f
    }

    init {
        val pad = dp(16f).toInt()
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, dp(12f).toInt(), pad, dp(10f).toInt()) }
        head.orientation = LinearLayout.HORIZONTAL; head.gravity = Gravity.CENTER_VERTICAL
        dot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        head.addView(dot, LinearLayout.LayoutParams(dp(9f).toInt(), dp(9f).toInt()).apply { rightMargin = dp(8f).toInt() })
        head.addView(kindText, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(price, LinearLayout.LayoutParams(-2, dp(40f).toInt()).apply { leftMargin = dp(8f).toInt() })
        head.addView(action, LinearLayout.LayoutParams(-2, dp(54f).toInt()).apply { leftMargin = dp(10f).toInt() })
        head.addView(chevron, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10f).toInt() })
        col.addView(head, LinearLayout.LayoutParams(-1, -2))
        numbers.orientation = LinearLayout.HORIZONTAL; numbers.gravity = Gravity.CENTER_VERTICAL
        numbers.addView(soc, LinearLayout.LayoutParams(-2, -2))
        val mid = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        mid.addView(kwh); mid.addView(elapsed, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4f).toInt() })
        numbers.addView(mid, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(18f).toInt() })
        val right = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        right.addView(kw)
        right.addView(speed, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2f).toInt() })
        numbers.addView(right, LinearLayout.LayoutParams(-2, -2))
        col.addView(numbers, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6f).toInt() })
        col.addView(chart, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8f).toInt() })
        foot.orientation = LinearLayout.HORIZONTAL
        foot.addView(footLeft, LinearLayout.LayoutParams(0, -2, 1f))
        foot.addView(footRight)
        col.addView(foot, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6f).toInt() })
        addView(col, LayoutParams(-1, -1))
        isClickable = true
        setOnClickListener { open(a) }
        // The long press stays the card's options
        setOnLongClickListener { (parent as? View)?.performLongClick() ?: false }
        action.setOnClickListener {
            val car = CarBridge.state.value
            pressed = ChargeButton.label(a, car); pressedAt = android.os.SystemClock.uptimeMillis()
            ChargeButton.press(car)
            // The car as it is now (the command may already have changed it)
            paintAction(CarBridge.state.value)
        }
        price.setOnClickListener { session?.let { ChargePrice.ask(a, it) { } } }
    }

    /** Smaller places: everything scaled down, the curve and then the footer left out when there is no room. */
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        val k = minOf(1f, h / dp(275f), w / dp(560f)).coerceAtLeast(.55f)
        sizes.forEach { (t, s) -> t.setTextSize(TypedValue.COMPLEX_UNIT_SP, s * k) }
        foot.visibility = if (h >= dp(200f)) View.VISIBLE else View.GONE
        chart.visibility = if (h >= dp(150f)) View.VISIBLE else View.GONE
        // Narrow: the time under the kWh goes, then the chevron
        elapsed.visibility = if (w >= dp(380f)) View.VISIBLE else View.GONE
        chevron.visibility = if (w >= dp(330f)) View.VISIBLE else View.GONE
    }

    fun show(s: ChargeSession, car: VehicleState) {
        session = s
        val c = ChargeChart.color(a, s.kind)
        (dot.background as GradientDrawable).setColor(c)
        dot.alpha = .35f + .65f * (((android.os.SystemClock.uptimeMillis() / 1300L) % 2L).toFloat())
        kindText.setTextColor(c)
        kindText.text = ChargeText.kindLive(a, s.kind).caps(a)
        val p = s.points.lastOrNull()
        // In the scale shown everywhere (True SOC)
        val pct = (app.mg4dash.energy.ChargeLog.socOf(car) ?: s.socEnd)?.let { app.mg4dash.system.TrueSocStore.shown(it) }
        soc.text = spanUnit(pct?.let { Math.round(it).toString() } ?: "—", " %", .48f)
        kwh.text = ChargeText.kwhSigned(s)
        elapsed.text = ChargeText.duration(a, s.durationMs)
        kw.setTextColor(c)
        kw.text = spanUnit(ChargeText.kw(p?.kw), " kW", .4f)
        val sp = if (s.kind != ChargeKind.V2L) app.mg4dash.energy.ChargeSpeed.format(a, p?.kw, car, v2l = (s.kind == ChargeKind.V2L)) else null
        speed.text = sp ?: ""
        speed.visibility = if (sp != null) View.VISIBLE else View.GONE
        chart.session = s
        chart.live = true
        paintAction(car)
        price.visibility = if (s.kind == ChargeKind.DC && s.price == null && s.paid == null && !s.free) View.VISIBLE else View.GONE
        footLeft.text = listOfNotNull(
            a.getString(when (s.kind) { ChargeKind.DC -> R.string.chg_last_12min; ChargeKind.AC -> R.string.chg_last_2h; ChargeKind.V2L -> R.string.chg_last_hour }),
            s.cost?.let { TripText.money(it) },
        ).joinToString(" · ")
        footRight.text = endLine(s, car) ?: ""
    }

    /** The card's charge button, as the car is now; after a press, dimmed until the car follows. */
    private fun paintAction(car: VehicleState) {
        action.visibility = if (ChargeButton.shown(car)) View.VISIBLE else View.GONE
        val label = ChargeButton.label(a, car)
        val busy = pressed == label && android.os.SystemClock.uptimeMillis() - pressedAt < 8_000L
        if (!busy) pressed = null
        action.text = label
        action.isEnabled = !busy; action.alpha = if (busy) .5f else 1f
        val c = ChargeButton.color(a, car)
        action.setTextColor(c)
        (action.background as GradientDrawable).apply { setColor((c and 0x00FFFFFF) or (0x26 shl 24)); edge(a, dp(2f).toInt(), (c and 0x00FFFFFF) or (0xB0 shl 24)) }
    }

    /** "80 % at 08:20" (100 % where the car has no limit), or for V2L the stop threshold. */
    private fun endLine(s: ChargeSession, car: VehicleState): String? {
        if (s.kind == ChargeKind.V2L) return s.v2lStop?.let { a.getString(R.string.chg_v2l_stops_at, it) }
        val min = car.chargeRemainMin?.takeIf { VehicleState.isCharging(car.chargeStatus) && it in 1..2000 } ?: return null
        val at = ChargeText.time(a, System.currentTimeMillis() + min * 60_000L)
        return a.getString(R.string.chg_end_at, app.mg4dash.energy.ChargeLog.limitOf(a, s) ?: 100, at)
    }

    private fun spanUnit(v: String, unit: String, ratio: Float): CharSequence = android.text.SpannableString(v + unit).apply {
        setSpan(android.text.style.RelativeSizeSpan(ratio), v.length, length, 0)
    }

    companion object {
        fun open(a: Activity, id: Long? = null) {
            a.startActivity(Intent(a, app.mg4dash.pages.ChargeActivity::class.java).apply { id?.let { putExtra(app.mg4dash.pages.ChargeActivity.EXTRA_ID, it) } })
        }
    }
}

/**
 * The charge button, the same on the energy card, its live curve and the live page (01/12/2026): Charge or Stop,
 * Start or Stop V2L with the V2L adapter in, from the car's state.
 */
object ChargeButton {
    private fun v2l(car: VehicleState) = VehicleState.isDischargeMode(car.chargeStatus)

    /** The power on: the button stops it. */
    fun stops(car: VehicleState): Boolean = if (v2l(car)) VehicleState.isDischarging(car) else VehicleState.isChargingActive(car)

    fun label(c: android.content.Context, car: VehicleState): String = c.getString(when {
        v2l(car) -> if (VehicleState.isDischarging(car)) R.string.v2l_stop else R.string.v2l_start
        VehicleState.isChargingActive(car) -> R.string.stop_btn
        else -> R.string.charge_btn
    })

    /** Red to stop, the charge's green to start it, V2L's orange to start V2L. */
    fun color(c: android.content.Context, car: VehicleState): Int = Themes.color(c, when {
        stops(car) -> R.color.accent_danger
        v2l(car) -> R.color.accent_heat
        else -> R.color.accent_energy
    })

    /** Where MG4Dash can command the charge, with the cable plugged in. */
    fun shown(car: VehicleState): Boolean = CarBridge.chargeControl && VehicleState.isPlugged(car.chargeStatus)

    /** A charge under way (not V2L) that MG4Dash can stop. */
    fun canStop(car: VehicleState): Boolean = shown(car) && !v2l(car) && VehicleState.isChargingActive(car)

    /** Asks first; the car is read again at the answer, which may come late. */
    fun confirmStop(a: Activity, onStop: () -> Unit = {}) =
        Windows.confirm(a, a.getString(R.string.sh_charge_stop), null, a.getString(R.string.stop_btn)) {
            if (canStop(CarBridge.state.value)) { CarBridge.stopCharge(); onStop() }
        }

    fun press(car: VehicleState = CarBridge.state.value) {
        if (!VehicleState.isPlugged(car.chargeStatus)) return
        when {
            v2l(car) -> if (VehicleState.isDischarging(car)) CarBridge.stopV2L() else CarBridge.startV2L()
            VehicleState.isChargingActive(car) -> CarBridge.stopCharge()
            else -> CarBridge.startCharge()
        }
    }
}

/**
 * Puts [ChargeCard] in the energy card while the power flows (a charge or V2L in progress), and the card back as it was
 * otherwise (its rows hidden and shown again, nothing else of the home screen changes): plugged in and waiting, paused
 * or done, the card itself with its charge button (01/12/2026).
 */
class ChargeCardMount(private val a: Activity, private val card: ViewGroup, private val alsoHide: () -> List<View?>) {
    private var view: ChargeCard? = null
    private val saved = mutableMapOf<View, Int>()
    val active: Boolean get() = view != null

    fun update(s: ChargeSession?, car: VehicleState) {
        val on = s != null && app.mg4dash.system.Prefs(a).chargeHistory && app.mg4dash.energy.ChargeLog.flowing(s, car)
        if (on) {
            val v = view ?: ChargeCard(a).also { view = it }
            if (v.parent !== card) {
                for (i in 0 until card.childCount) card.getChildAt(i).let { saved[it] = it.visibility }
                card.addView(v, if (card is LinearLayout) LinearLayout.LayoutParams(-1, -1) else ViewGroup.LayoutParams(-1, -1))
            }
            enforce()
            v.show(s!!, car)
        } else if (view != null) {
            card.removeView(view)
            view = null
            saved.forEach { (c, vis) -> c.visibility = vis }
            saved.clear()
            alsoHide().forEach { it?.visibility = View.VISIBLE }
        }
    }

    /** The card's own rows kept hidden (its rendering may show them again). */
    fun enforce() {
        val v = view ?: return
        for (i in 0 until card.childCount) card.getChildAt(i).let { if (it !== v) { if (it !in saved) saved[it] = it.visibility; it.visibility = View.GONE } }
        // The energy card's padding is kept: the curve fills the place inside it
        alsoHide().forEach { it?.visibility = View.GONE }
    }
}
