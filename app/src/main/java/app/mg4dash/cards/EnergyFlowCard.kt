package app.mg4dash.cards

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.energy.EnergyLogger
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.PaintShop
import app.mg4dash.showroom.TyreStatus
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.Units
import app.mg4dash.ui.ChargeText
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.OptionsPopup
import app.mg4dash.ui.caps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** OEM energy flow and measured pack power are independent: pack power cannot tell which axle is engaged. */
internal class EnergyFlowCard(context: Context) : FrameLayout(context), HomeCard {
    override val card = HomeSlots.Card.ENERGY_FLOW
    override val view: View get() = this

    private val look = CarLook(context)
    private val prefs = Prefs(context)
    private val life = CardScope()
    private val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; CardKit.pad(this) }
    private val title = CardKit.title(context, context.getString(card.label).caps(context)).apply { ellipsize = TextUtils.TruncateAt.END }
    private val model = CardKit.text(context, CardKit.SUB_SP, R.color.text_sub)
    private val details = LinearLayout(context)
    private val diagram = EnergyFlowDiagram(context)
    private val divider = CardKit.divider(context)
    private val footer = LinearLayout(context)
    private val statusRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val dot = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private val status = CardKit.text(context, CardKit.BODY_SP).apply { maxLines = 2 }
    private val meter = LinearLayout(context)
    private val unitLabel = CardKit.text(context, CardKit.SUB_SP, R.color.text_sub).apply { setText(R.string.flow_pack_power) }
    private val power = CardKit.text(context, CardKit.BIG_SP, value = true)
    private val empty = CardKit.empty(context)
    private var last: FlowFrame? = null
    private var vertical: Boolean? = null
    private var band = false
    private var requested = false
    private var transferCase: Boolean? = null
    private var observedAwd = false
    // Hide/show can cancel a coroutine while its synchronous service call is still in flight.
    // A missing/stalled calibration must not interrupt the live flow property.
    private val flowReader = Mutex()
    private val configReader = Mutex()

    private val opts = CardPrefs(context, card)
    /** The four tyres on the car (#241): an option, off by default. */
    private var showTyres = opts.bool(TYRES, false)
    private val tyresWanted = MutableStateFlow(showTyres)

    override fun options(popup: OptionsPopup): OptionsPopup = popup
        .toggle(context.getString(R.string.flow_opt_tyres), context.getString(R.string.flow_opt_tyres_desc), { showTyres }) {
            opts.setBool(TYRES, it); readOptions()
        }

    /** As stored for the current profile (read again when the card is shown: a profile may have changed). */
    private fun readOptions() {
        showTyres = opts.bool(TYRES, false)
        tyresWanted.value = showTyres
        // Nothing until the first reading: never the figures of before
        diagram.tyres = null
    }

    /** Pressure (kPa), sensor state and temperature (°C) as read: front left, front right, rear left, rear right. */
    internal fun showTyres(read: List<Triple<Int?, Int?, Int?>>) {
        if (!showTyres) return
        diagram.tyres = read.map { (kpa, state, temp) ->
            val p = kpa?.takeIf { it in 50..600 }
            EnergyFlowDiagram.Tyre(p?.let { Units.pressureNumber(context, it) } ?: "—", temp?.takeIf { it in -40..150 }?.let { CarCard.tempText(it) }, TyreStatus.from(p, state))
        }
    }

    init {
        content.addView(CardKit.row(title, model))
        content.addView(details, LinearLayout.LayoutParams(-1, 0, 1f))
        details.addView(diagram)
        details.addView(divider)
        statusRow.addView(View(context).apply { background = dot }, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) })
        statusRow.addView(status)
        meter.addView(unitLabel)
        meter.addView(power)
        footer.addView(statusRow)
        footer.addView(meter)
        details.addView(footer)
        addView(content, LayoutParams(-1, -1))
        addView(empty, LayoutParams(-1, -1, Gravity.CENTER))
        isClickable = true
        render(FlowFrame())
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    override fun place(p: CardPlace) {
        power.textSize = if (p.small) CardKit.BODY_SP else CardKit.BIG_SP
        val nextBand = p.size == HomeSlots.Size.BAND
        if (nextBand != band) {
            band = nextBand
            vertical = null
            requestLayout()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val tall = MeasureSpec.getSize(heightMeasureSpec) > MeasureSpec.getSize(widthMeasureSpec)
        if (vertical != tall) {
            vertical = tall
            diagram.portrait = tall
            details.orientation = if (band) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            diagram.layoutParams = if (band) LinearLayout.LayoutParams(0, -1, 2f) else LinearLayout.LayoutParams(-1, 0, 1f)
            divider.layoutParams = if (band) LinearLayout.LayoutParams(1, -1) else LinearLayout.LayoutParams(-1, 1)
            footer.layoutParams = if (band) LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(CardKit.PAD_H) }
                else LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) }
            val stacked = tall || band
            footer.orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            footer.gravity = Gravity.CENTER_VERTICAL
            statusRow.layoutParams = if (stacked) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(0, -2, 1f)
            meter.layoutParams = LinearLayout.LayoutParams(if (stacked) -1 else -2, -2).apply { topMargin = if (band) dp(8) else 0 }
            meter.orientation = if (tall) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            meter.gravity = when { tall -> Gravity.CENTER_VERTICAL; band -> Gravity.START; else -> Gravity.END }
            unitLabel.layoutParams = if (tall) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-2, -2)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun shown(on: Boolean) { requested = on; setLive(on) }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); setLive(requested) }
    override fun onDetachedFromWindow() { setLive(false); super.onDetachedFromWindow() }

    private fun setLive(on: Boolean) {
        if (life.running == on) return
        if (on) readOptions()
        diagram.live = on
        diagram.invalidate()
        life.set(on) {
            val cfg = look.config(PaintShop.View.TOP)
            launch {
                diagram.renderWidth.collectLatest { width ->
                    if (width <= 0) return@collectLatest
                    try {
                        val scale = PaintShop.scaleFor(context, cfg.view, width)
                        diagram.body = PaintShop.cached(cfg, scale) ?: PaintShop.render(context, cfg, scale)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("EnergyFlow", "Top view: ${e.message}")
                    }
                }
            }
            val chosen = if (prefs.xpower) true else look.selectedVersion?.let { it == CarLook.Version.XPOWER }
            var sample: FlowReading? = null
            fun update() {
                val now = SystemClock.elapsedRealtime()
                val dual = if (observedAwd) true else transferCase ?: chosen
                render(FlowFrame.from(sample?.fresh(now), dual, CarBridge.state.value, EnergyLogger.freshPowerKw(now)))
            }
            update()
            launch {
                while (isActive) {
                    val reading = flowReader.withLock {
                        withContext(Dispatchers.IO) {
                            val at = SystemClock.elapsedRealtime()
                            FlowReading(CarProps.getInt(CarProps.ENERGY_FLOW), at)
                        }
                    }
                    sample = reading
                    if (reading.fresh(SystemClock.elapsedRealtime()) == 9) observedAwd = true
                    update()
                    delay(if (reading.code == null) 1500L else 400L)
                }
            }
            launch {
                while (transferCase == null && !observedAwd) {
                    val config = configReader.withLock {
                        withContext(Dispatchers.IO) { CarProps.readBytes(CarProps.TRANSFER_CASE) }
                    }
                    transferCase = when (config?.firstOrNull()?.toInt()) {
                        1 -> true
                        0, 4 -> false
                        else -> null
                    }
                    update()
                    if (transferCase == null) delay(30_000)
                }
            }
            // The tyres, as the Vehicle page reads them; nothing read with the option off
            launch {
                tyresWanted.collectLatest { on ->
                    while (on) {
                        showTyres(withContext(Dispatchers.IO) {
                            (0..3).map { i -> Triple(CarProps.getInt(0x21401553 + i), CarProps.getInt(0x21401557 + i), CarProps.getInt(0x2140155b + i)) }
                        })
                        delay(5_000)
                    }
                }
            }
            // Age the flow and pack readings even if a property call is stalled.
            launch {
                while (isActive) {
                    val m = last?.mode
                    val hasFreshSample = sample?.fresh(android.os.SystemClock.elapsedRealtime()) != null
                    val idle = (m == null || (!m.animates && !hasFreshSample)) && last?.kw == null
                    delay(if (idle) 1_500L else 400L)
                    update()
                }
            }
        }
    }

    internal fun render(frame: FlowFrame) {
        if (last == frame) return
        last = frame
        diagram.frame = frame
        diagram.contentDescription = frame.soc?.let { "${context.getString(R.string.vh_battery)} ${ChargeText.soc(it)}" }
        val noData = frame.mode == EnergyFlow.UNKNOWN && frame.kw == null && frame.soc == null
        content.visibility = if (noData) INVISIBLE else VISIBLE
        empty.visibility = if (noData) VISIBLE else GONE
        model.text = when (frame.dual) {
            true -> CarLook.Version.XPOWER.label.caps(context)
            false -> context.getString(R.string.flow_model_rear)
            null -> ""
        }
        status.setText(frame.label)
        dot.setColor(diagram.ink(frame))
        power.text = frame.kw?.let {
            val sign = when { it >= .05f -> "+"; it <= -.05f -> "−"; else -> "" }
            "$sign${ChargeText.kw(abs(it))} kW"
        } ?: "—"
    }

    companion object { const val TYRES = "tyres" }
}
