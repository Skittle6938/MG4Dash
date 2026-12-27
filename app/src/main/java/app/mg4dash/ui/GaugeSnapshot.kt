package app.mg4dash.ui

import android.content.Context
import android.os.SystemClock
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.DriveEnergy
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.energy.InstantCons
import app.mg4dash.energy.PowerTrace
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units
import app.mg4dash.ui.DriftGaugeMath.PowerScale

/** What a [SimpleGaugeView] shows, read all at once. */
data class GaugeSnapshot(
    /** Below zero for the regeneration. */
    val powerKw: Float? = null,
    val battery12V: Float? = null,
    val socPercent: Float? = null,
    val rangeKm: Int? = null,
    /** kWh/100 km: now, else the drive's average. */
    val consPer100: Float? = null,
    val tripAvgPer100: Float? = null,
    val charging: Boolean = false,
    val miles: Boolean = false,
    val scale: PowerScale = PowerScale.forModel(64, xpower = false),
    val energy: DriveEnergy = DriveEnergy(),
) {
    companion object {
        private const val MOVING_KMH = 5f

        /** From the car: not on the main thread. */
        fun read(context: Context): GaugeSnapshot {
            val s = CarBridge.state.value
            val volts = CarProps.getFloat(CarProps.BMS_PACK_VOL)?.takeIf { it in 100f..900f }
            val amps = CarProps.getFloat(CarProps.BMS_PACK_CRNT)?.takeIf { it in -600f..1200f }
            val kw = if (volts != null && amps != null) volts * amps / 1000f else null
            if (kw != null && !VehicleState.isPlugged(s.chargeStatus)) PowerTrace.seen(SystemClock.elapsedRealtime(), kw)
            val speed = InstantCons.speedNow()?.takeIf { it > MOVING_KMH }
            val average = EnergyMonitor.sinceStart.value.per100
            return GaugeSnapshot(
                powerKw = kw,
                battery12V = CarProps.battery12V(),
                socPercent = TrueSocStore.shown(s),
                rangeKm = s.rangeKm?.takeIf { it >= 0 },
                consPer100 = if (kw != null && speed != null) kw / speed * 100f else average,
                tripAvgPer100 = average,
                charging = VehicleState.isCharging(s.chargeStatus),
                miles = Units.miles(context),
                scale = PowerScale.of(Prefs(context)),
                energy = DriveEnergy.read(),
            )
        }

        /** Made-up values, moving with [nowMs]: the simulated car and the settings' preview only, never what a real car shows. */
        fun demo(context: Context, nowMs: Long): GaugeSnapshot {
            val s = CarBridge.state.value
            val kw = DriftGaugeMath.demoKw(nowMs)
            return GaugeSnapshot(
                powerKw = kw,
                battery12V = 13.4f,
                socPercent = s.batteryPercent?.toFloat() ?: 76f,
                rangeKm = s.rangeKm ?: 278,
                consPer100 = (kw / 82f * 100f).coerceIn(-14f, 38f),
                tripAvgPer100 = 15.4f,
                miles = Units.miles(context),
                scale = PowerScale.of(Prefs(context)),
                energy = DriveEnergy.demo(nowMs, DriftGaugeMath::demoKw),
            )
        }
    }
}
