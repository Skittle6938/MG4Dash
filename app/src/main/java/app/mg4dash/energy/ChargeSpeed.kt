package app.mg4dash.energy

import android.content.Context
import app.mg4dash.BuildConfig
import app.mg4dash.car.CarProps
import app.mg4dash.car.VehicleState
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units

/**
 * Charging speed expressed in range recovered per minute (km/min or mi/min), with no "+" prefix.
 *
 * Consumption cascade (aligned with MainActivity.ConsSource.CAR):
 *  1) consumption implied by the car's own range (`batteryKwh * carSoc / rangeKm * 100`);
 *  2) recent consumption announced by the car (`CarProps.ELEC_CSUMP_PERKM`, cached off the main thread);
 *  3) MG4Dash's 12-month average (`EnergyMonitor.lastYear`).
 */
object ChargeSpeed {
    const val MIN_KW = 0.5f
    const val MIN_CONS = 3f
    const val MAX_CONS = 60f

    @Volatile var carConsPer100: Float? = if (BuildConfig.MOCK) 15.6f else null
        private set

    fun updateCarCons(v: Float?) {
        carConsPer100 = v?.takeIf { it.isFinite() && it in MIN_CONS..MAX_CONS }
    }

    /** Reads `ELEC_CSUMP_PERKM` and updates the cache. Call off the main thread only (#193). */
    fun readCarCons() {
        updateCarCons(CarProps.getFloat(CarProps.ELEC_CSUMP_PERKM))
    }

    internal fun setCarConsForTest(v: Float?) {
        carConsPer100 = v
    }

    internal fun impliedPer100(car: VehicleState, batteryKwh: Float): Float? {
        val km = car.rangeKm?.takeIf { it in 6..1000 } ?: return null
        val soc = TrueSocStore.car(car)?.takeIf { it > 1f } ?: return null
        if (!batteryKwh.isFinite() || batteryKwh <= 0f) return null
        val leftKwh = soc / 100f * batteryKwh
        return (leftKwh / km * 100f).takeIf { it.isFinite() && it in MIN_CONS..MAX_CONS }
    }

    fun consPer100(c: Context, car: VehicleState): Float? =
        impliedPer100(car, Prefs(c).batteryKwh)
            ?: carConsPer100?.takeIf { it.isFinite() && it in MIN_CONS..MAX_CONS }
            ?: EnergyMonitor.lastYear.value.per100?.takeIf { it.isFinite() && it in MIN_CONS..MAX_CONS }

    fun kmPerMin(kw: Float?, per100: Float?): Float? {
        if (kw == null || per100 == null) return null
        if (!kw.isFinite() || !per100.isFinite()) return null
        if (kw < MIN_KW || per100 !in MIN_CONS..MAX_CONS) return null
        return (kw * 100f) / (per100 * 60f)
    }

    fun format(
        c: Context,
        kw: Float?,
        car: VehicleState,
        v2l: Boolean = VehicleState.isDischargeMode(car.chargeStatus),
    ): String? {
        if (v2l || VehicleState.isDischargeMode(car.chargeStatus)) return null
        val km = kmPerMin(kw, consPer100(c, car)) ?: return null
        return Units.chargeSpeedText(c, km)
    }
}
