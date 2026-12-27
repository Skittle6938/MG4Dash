package app.mg4dash.ui

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.DriveEnergy
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.energy.InstantCons
import app.mg4dash.energy.PowerTrace
import app.mg4dash.system.Prefs
import app.mg4dash.ui.DriftGaugeMath.DriftGaugeTelemetry
import app.mg4dash.ui.DriftGaugeMath.PowerScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Tyres tab of the Vehicle page, when the driver chose gauges for it: the [tyres], then each gauge on a card filling the whole pane,
 * a power dial ([DriftPowerGaugeView]) or a [SimpleGaugeView] in its place. A swipe up or down goes to the next one, holding a gauge opens
 * its colours; everything else is in Settings › Car › Gauges ([GaugePopup]), where one of these, without tyres, is the preview, in a
 * made-up drive ([demo]).
 */
class SimpleDrivingPage(private val a: Activity, private val tyres: View? = null) : FrameLayout(a) {
    /** Its settings are open: a made-up drive. */
    internal var demo = false
    /** Shown in place of the one chosen, while its colours are. */
    internal var only: Gauge? = null
    private val showing get() = only ?: set.now
    private val madeUp get() = demo || BuildConfig.MOCK && !isRobolectric
    /** The tyres are what is seen. */
    internal val onTyres get() = tyres != null && set.onTyres
    private val prefs = Prefs(a)
    private val set = GaugeSet(prefs)

    internal val gauge = DriftPowerGaugeView(a)
    internal val simple = SimpleGaugeView(a)
    /** What they are on: the same as the other panes', of which this is one ([FadeOutline] gives them all their outline). */
    internal val card = FrameLayout(a).apply {
        setBackgroundResource(R.drawable.bg_panel); elevation = Kit(a).dp(6).toFloat()
        for (v in listOf(gauge, simple)) addView(v, LayoutParams(-1, -1))
    }
    internal val dots = GaugeDots(a)
    internal var kind = GaugeKind.DIAL; private set
    /** Called when a swipe changed the gauge. */
    internal var flicked: () -> Unit = {}
    private val instantCons = InstantCons()
    private var scope: CoroutineScope? = null
    private var xpowerHits = 0
    private var lastTripSeq = -1

    init {
        addView(SwipeBox(a, horizontal = false) { flick(it) }.apply {
            // Holds the touch, for a swipe to be seen
            tyres?.let { it.isClickable = true; addView(it, LayoutParams(-1, -1)) }
            addView(card, LayoutParams(-1, -1))
        }, LayoutParams(-1, -1))
        addView(dots, LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END))
        for (v in listOf(gauge, simple)) v.setOnLongClickListener { GaugePopup.colours(a, showing); true }
        refreshOptions()
    }

    /** The next gauge (+1) or the one before (−1), round and round, the tyres before the first one. */
    private fun flick(by: Int) {
        val all = steps; if (all.size < 2) return
        go(all[Math.floorMod(all.indexOf(step) + by, all.size)])
    }

    fun showTyres() { if (tyres != null && !onTyres) go(null) }

    /** What is gone through, null being the tyres; and the one seen. */
    private val steps: List<Gauge?> get() = (if (tyres == null) emptyList() else listOf(null)) + set.gauges
    private val step: Gauge? get() = if (onTyres) null else set.now
    private fun go(to: Gauge?) {
        if (to == null) set.onTyres = true else set.now = to
        refreshOptions()
        showDots()
        flicked()
    }

    private fun showDots() = steps.let { dots.show(it.size, it.indexOf(step)) }

    fun render(s: VehicleState = CarBridge.state.value, animate: Boolean = true) {
        val theme = set.look.theme(showing, s.driveMode)
        gauge.setTheme(theme, animate)
        simple.theme = theme
    }

    fun refreshOptions() {
        kind = showing.kind
        // The one that is not seen keeps its size: the page gives its panes their outline once, and only those that have one
        tyres?.visibility = if (onTyres) View.VISIBLE else View.INVISIBLE
        card.visibility = if (onTyres) View.INVISIBLE else View.VISIBLE
        gauge.visibility = if (kind == GaugeKind.DIAL) View.VISIBLE else View.GONE
        simple.visibility = if (kind == GaugeKind.DIAL) View.GONE else View.VISIBLE
        if (kind != GaugeKind.DIAL) simple.kind = kind
        gauge.powerScale = PowerScale.of(prefs)
        render(animate = false)
        pushCurrentTelemetry()
    }

    fun shown(on: Boolean) {
        if (on == (scope != null)) return
        scope?.cancel()
        scope = null
        if (!on) return

        refreshOptions()
        showDots()

        scope = MainScope().also { s ->
            s.launch {
                var seen: VehicleState? = null
                CarBridge.state.collect { st ->
                    val quiet = st.copy(speedKmh = null, odometerKm = null)
                    if (quiet != seen) {
                        seen = quiet
                        render(st)
                    }
                }
            }
            s.launch {
                while (isActive) {
                    if (!onTyres) { if (kind == GaugeKind.DIAL) pollTelemetryOnce() else pollSimpleOnce() }
                    delay(if (kind == GaugeKind.DIAL) POLL_MS else SIMPLE_POLL_MS)
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        shown(false)
        super.onDetachedFromWindow()
    }

    private var lastKw: Float? = null
    private var lastAmps: Float? = null
    private var energyAt = -SIMPLE_POLL_MS

    private suspend fun pollSimpleOnce() {
        if (gauge.still) return
        simple.snapshot = if (madeUp) GaugeSnapshot.demo(a, SystemClock.elapsedRealtime()) else withContext(Dispatchers.IO) { GaugeSnapshot.read(a) }
    }

    internal suspend fun pollTelemetryOnce() {
        if (gauge.still) return
        val trip = EnergyMonitor.tripSeq
        if (trip != lastTripSeq) {
            if (lastTripSeq >= 0) gauge.resetSessionPeaks()
            lastTripSeq = trip
        }

        val state = CarBridge.state.value
        val plugged = !demo && VehicleState.isPlugged(state.chargeStatus)
        val charging = !demo && VehicleState.isCharging(state.chargeStatus)

        val (volts, amps) = if (madeUp) {
            demoSample(charging)
        } else {
            withContext(Dispatchers.IO) {
                val v = CarProps.getFloat(CarProps.BMS_PACK_VOL)?.takeIf { it in 100f..900f }
                val i = CarProps.getFloat(CarProps.BMS_PACK_CRNT)?.takeIf { it in -600f..1200f }
                v to i
            }
        }
        val kw = if (volts != null && amps != null) volts * amps / 1000f else null

        // XPower and a higher power are remembered as on the home (MainActivity)
        val rolling = (state.speedKmh ?: 0f) > 5f && !plugged
        xpowerHits = if (!demo && rolling && kw != null && kw >= PowerBar.XPOWER_DETECT_KW && kw < 400f) xpowerHits + 1 else 0
        if (xpowerHits >= 2 && !prefs.xpower) {
            prefs.xpower = true
            gauge.powerScale = PowerScale.of(prefs)
        }
        if (kw != null && !plugged && !demo) {
            val prevMax = gauge.powerScale.maxDrawKw
            val next = gauge.powerScale.widenFor(kw)
            if (next.maxDrawKw > prevMax) prefs.raw.edit().putFloat("power_scale_kw", next.maxDrawKw).apply()
        }

        lastKw = kw
        lastAmps = amps
        // As often as the simple gauges
        val now = SystemClock.elapsedRealtime()
        if (kw != null && !plugged && !madeUp) PowerTrace.seen(now, kw)
        if (gauge.targetTheme.under && now - energyAt >= SIMPLE_POLL_MS) {
            energyAt = now
            gauge.energy = if (madeUp) DriveEnergy.demo(now, DriftGaugeMath::demoKw) else DriveEnergy.read()
        }
        pushCurrentTelemetry(plugged = plugged, charging = charging, speedKmh = InstantCons.speedNow())
    }

    private fun pushCurrentTelemetry(
        plugged: Boolean = !demo && VehicleState.isPlugged(CarBridge.state.value.chargeStatus),
        charging: Boolean = !demo && VehicleState.isCharging(CarBridge.state.value.chargeStatus),
        speedKmh: Float? = CarBridge.state.value.speedKmh,
    ) {
        if (gauge.still) return
        val instantVal = if (madeUp) {
            lastKw?.let { (it / 82f * 100f).coerceIn(-14f, 38f) }
        } else if (plugged) {
            instantCons.clear(); null
        } else {
            instantCons.add(SystemClock.elapsedRealtime(), lastKw, speedKmh)
        }

        val tripAvg = EnergyMonitor.sinceStart.value.per100 ?: if (madeUp) 15.4f else null
        gauge.updateTelemetry(
            DriftGaugeTelemetry(
                kw = lastKw,
                amps = lastAmps,
                consPer100 = instantVal ?: tripAvg,
                plugged = plugged,
                charging = charging,
            ),
        )
    }

    /** The battery's volts and amps for the made-up drive. */
    private fun demoSample(charging: Boolean): Pair<Float, Float> {
        val kw = if (charging) -7.2f else DriftGaugeMath.demoKw(SystemClock.elapsedRealtime())
        val rest = when (prefs.batteryModel) { 51 -> 346f; 77 -> 414f; else -> 398f }
        val volts = (rest - kw * 0.16f).coerceIn(305f, 455f)
        return volts to kw * 1000f / volts
    }

    internal fun activeTheme() = gauge.targetTheme
    internal val pollingActive: Boolean get() = scope != null

    companion object {
        private const val POLL_MS = 160L
        private const val SIMPLE_POLL_MS = 500L
        private val isRobolectric: Boolean
            get() = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
    }
}

/** Which of the gauges is shown, one dot each: there for a moment when a gauge comes up, then gone. */
internal class GaugeDots(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    internal var count = 0; private set
    internal var at = 0; private set
    private val fade = Runnable { animate().alpha(0f).setDuration(500).start() }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; alpha = 0f }

    fun show(count: Int, at: Int) {
        removeCallbacks(fade); animate().cancel()
        val again = this.count != count
        this.count = count; this.at = at
        if (again) requestLayout()
        invalidate()
        if (count < 2) { alpha = 0f; return }
        alpha = 1f
        postDelayed(fade, 1_500)
    }

    override fun onDetachedFromWindow() { removeCallbacks(fade); alpha = 0f; super.onDetachedFromWindow() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((26 * d).toInt(), (count * STEP * d).toInt())

    override fun onDraw(c: Canvas) = repeat(count) { i ->
        fill.color = if (i == at) Themes.select(context) else Themes.color(context, R.color.text_sub)
        c.drawCircle(width / 2f, (i + 0.5f) * STEP * d, (if (i == at) 6 else 4) * d, fill)
    }

    private companion object { const val STEP = 20 }
}
