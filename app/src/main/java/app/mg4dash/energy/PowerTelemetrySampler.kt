package app.mg4dash.energy

import android.os.SystemClock
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import app.mg4dash.BuildConfig
import app.mg4dash.MainActivity
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.VehicleState
import app.mg4dash.chrono.ChronoEngine
import app.mg4dash.chrono.ChronoScreen
import app.mg4dash.putPowerCons
import app.mg4dash.startBoost
import app.mg4dash.system.Log
import app.mg4dash.system.Units
import app.mg4dash.ui.FadeOutline
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.PowerBar
import app.mg4dash.ui.PowerFx
import app.mg4dash.ui.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Polls live BMS voltage/current, detects XPower, and updates the Power / Energy card telemetry. */
internal class PowerTelemetrySampler(private val host: MainActivity) {

    private var xpowerHits = 0
    /** Lowest voltage and highest current of the trip (#29), reset at each start. */
    private var minVolts: Float? = if (BuildConfig.MOCK) 325f else null
    private var maxAmps: Float? = if (BuildConfig.MOCK) 150.6f else null
    private var minMaxTrip = -1
    /** Highest charge current since plugging in (#29), shown instead of the highest drawn while charging. */
    private var maxChargeAmps: Float? = null
    private var wasCharging = false
    /** The instant consumption's last seconds (#224). */
    private val instantCons = InstantCons()

    /** Battery power (voltage × current): positive = drawn, negative = recovered. */
    suspend fun updatePower() {
        if (host.simpleMode) return
        var volts: Float? = null
        var amps: Float? = null
        val kw = withContext(Dispatchers.IO) {
            val v = CarProps.getFloat(CarProps.BMS_PACK_VOL)
            val i = CarProps.getFloat(CarProps.BMS_PACK_CRNT)
            volts = v?.takeIf { it in 100f..900f }
            amps = i
            if (host.cardPower) {
                host.carCons = CarProps.getFloat(CarProps.ELEC_CSUMP_PERKM)?.takeIf { it in 3f..60f }
                ChargeSpeed.updateCarCons(host.carCons)
            }
            if (v != null && i != null && v in 100f..900f) v * i / 1000f else null
        }
        val plugged = VehicleState.isCharging(CarBridge.state.value.chargeStatus)
        // XPower: the car does not give its version; two measurements in a row above 350 hp give it away
        // Only while driving and not charging: an aberrant reading when stopped or charging (old
        // firmwares, issue #28) must not make the car pass for an XPower
        val rolling = (CarBridge.state.value.speedKmh ?: 0f) > 5f && !VehicleState.isPlugged(CarBridge.state.value.chargeStatus)
        xpowerHits = if (rolling && !plugged && kw != null && kw >= PowerBar.XPOWER_DETECT_KW && kw < 400f) xpowerHits + 1 else 0
        if (xpowerHits >= 2 && !host.prefs.xpower) {
            host.prefs.xpower = true
            Log.i("Power", "MG4 XPower detected (${kw} kW): max 320 kW, animation at 80 %")
            host.powerBar?.let {
                val keep = it.maxDrawKw
                it.configureFor(host.prefs.batteryModel, true)
                it.maxDrawKw = maxOf(keep, it.maxDrawKw)
            }
        }
        if (!host.cardPower && !host.isShown(Card.POWER)) {
            val peak = PowerBar.peakFor(host.prefs.batteryModel, host.prefs.xpower)
            if (host.prefs.powerFxSet.isEmpty() || plugged || kw == null || kw < peak * 0.8f) return
            if (ChronoEngine.busy || ChronoScreen.showing) return
            host.startBoost()
            if (!host.isShown(Card.POWER)) return
        }
        val regen = kw != null && kw < -0.05f && !plugged
        // Instant consumption instead of the power, when chosen (#224): above 10 km/h only, the power below
        val cons = if (!host.prefs.instantCons || plugged) {
            instantCons.clear()
            null
        } else {
            instantCons.add(SystemClock.elapsedRealtime(), kw, InstantCons.speedNow())
        }
        val shown = cons?.let { InstantCons.text(it, Units.miles(host)) }
            ?: kw?.let { String.format(Locale.getDefault(), "%.1f kW", kotlin.math.abs(it)) }
        host.powerValue?.put(shown?.let { if (host.cardPower) host.scaleUnit(it) else it } ?: "—")
        host.powerValue?.setTextColor(host.color(if (regen) R.color.accent_energy else R.color.text_value))
        host.powerLabel?.put(host.getString(when {
            plugged -> R.string.sw_charging
            cons != null -> R.string.sw_instant
            regen -> R.string.sw_recovering
            else -> R.string.sw_drawn
        }))
        host.powerBar?.kw = if (plugged) 0f else kw ?: 0f
        val bar = host.powerBar
        val under = host.powerExtra
        if (bar != null && under != null) host.powerFx?.let { fx ->
            // Random: new draw as long as nothing plays, kept during the animation
            if (!fx.isActive) fx.style = PowerFx.pick(host.prefs.powerFxSet)
            // Across the screen: the rocket arrives from the left edge, lightning and flames cover the home screen
            val wide = fx.style != PowerFx.NONE
            val targetHost: View = if (wide) host.window.decorView else if (host.cardPower) host.b.energyCard else host.panels[Card.POWER] ?: host.b.root
            if (host.fxHost !== targetHost) {
                host.fxHost?.overlay?.remove(fx)
                targetHost.overlay.add(fx)
                host.fxHost = targetHost
                fx.corner = if (wide) 0f else FadeOutline.radius(host)
                fx.attach(targetHost, bar, under)
                fx.shake = host.b.root
            }
            // The chrono's run: no power animation over it (0 kW: nothing starts)
            val chrono = ChronoEngine.busy || ChronoScreen.showing
            fx.update(if (plugged || chrono) 0f else kw ?: 0f, bar.peakKw * 0.8f, bar.peakKw)
        }
        val avg = EnergyMonitor.sinceStart.value.per100
        if (host.cardPower) host.putPowerCons()
        else host.powerAvg?.put(avg?.let { "${Units.consText(host, it)} ${if (Units.miles(host)) "mi/kWh" else "kWh/100"}" } ?: "—")
        if (host.cardPower) host.powerExtra?.let { tv ->
            val trip = EnergyMonitor.tripSeq
            if (trip != minMaxTrip) {
                if (minMaxTrip >= 0) {
                    minVolts = null
                    maxAmps = null
                }
                minMaxTrip = trip
            }
            volts?.let { v -> minVolts = minOf(minVolts ?: v, v) }
            amps?.let { a -> if (a > 0f) maxAmps = maxOf(maxAmps ?: a, a) }
            if (plugged && !wasCharging) maxChargeAmps = null
            wasCharging = plugged
            amps?.let { a -> if (plugged && a < 0f) maxChargeAmps = maxOf(maxChargeAmps ?: -a, -a) }
            val shownMax = if (plugged) maxChargeAmps else maxAmps
            // One line: voltage · lowest voltage | current · highest current (lowest and highest slightly dimmed, #29)
            val dim = host.color(R.color.text_sub)
            fun line(now: CharSequence?, extreme: String?): CharSequence = SpannableStringBuilder().apply {
                append(now ?: "—")
                extreme?.let {
                    val st = length
                    append(" $it")
                    setSpan(ForegroundColorSpan(dim), st, length, 0)
                    setSpan(RelativeSizeSpan(0.7f), st + it.lastIndexOf(' ') + 2, length, 0)
                }
            }
            // V and A units at half size, like kW and kWh/100 (#29)
            fun half(t: String): SpannableString = SpannableString(t).apply {
                setSpan(RelativeSizeSpan(0.7f), t.lastIndexOf(' ') + 1, t.length, 0)
            }
            val ampsTxt = amps?.let { a ->
                half(String.format(Locale.getDefault(), "%.1f A", kotlin.math.abs(a))).apply {
                    if (a < -0.5f) setSpan(ForegroundColorSpan(host.color(R.color.accent_energy)), 0, length, 0)
                }
            }
            tv.put(SpannableStringBuilder()
                .append(line(volts?.let { half(String.format(Locale.getDefault(), "%.0f V", it)) }, minVolts?.let { String.format(Locale.getDefault(), "%.0f min", it) }))
                .append(SpannableString("   |   ").apply { setSpan(ForegroundColorSpan(host.color(R.color.text_disabled)), 0, length, 0) })
                .append(ampsTxt ?: "—").append(shownMax?.let { m ->
                    SpannableString(String.format(Locale.getDefault(), " %.1f max", m)).apply {
                        setSpan(ForegroundColorSpan(dim), 0, length, 0)
                        setSpan(RelativeSizeSpan(0.7f), length - 3, length, 0)
                    }
                } ?: ""))
        } else host.powerExtra?.let { tv ->
            val parts = mutableListOf<CharSequence>()
            volts?.let { parts.add(String.format(Locale.getDefault(), "%.0f V", it)) }
            amps?.let { a ->
                val txt = String.format(Locale.getDefault(), "%.1f A", kotlin.math.abs(a))
                parts.add(if (a < -0.5f) SpannableString(txt).apply {
                    setSpan(ForegroundColorSpan(host.color(R.color.accent_energy)), 0, txt.length, 0)
                } else txt)
            }
            tv.put(TextUtils.join(if (host.cardPower) " · " else "   ·   ", parts))
        }
    }
}
