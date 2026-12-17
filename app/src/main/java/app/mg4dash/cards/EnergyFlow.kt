package app.mg4dash.cards

import app.mg4dash.R
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeLog
import app.mg4dash.showroom.PlugMode
import app.mg4dash.showroom.PlugState

/** SWI68 R67's Energy screen describes the kind of flow, never a power split between axles. */
internal enum class EnergyFlow(val label: Int) {
    UNKNOWN(R.string.flow_unavailable), STOPPED(R.string.flow_stopped), NEUTRAL(R.string.flow_neutral), CONNECTED(R.string.sc_connected),
    REAR(R.string.flow_rear), AWD(R.string.flow_awd), REGEN(R.string.flow_regen),
    CHARGE(R.string.cs_12), V2L(R.string.cs_13);

    val moving: Boolean get() = this == REAR || this == AWD || this == REGEN
    val animates: Boolean get() = moving || this == CHARGE || this == V2L
}

internal data class FlowReading(val code: Int?, val atMs: Long) {
    fun fresh(nowMs: Long): Int? = code?.takeIf { nowMs - atMs in 0L..2000L }
}

internal data class FlowFrame(
    val mode: EnergyFlow = EnergyFlow.UNKNOWN,
    val dual: Boolean? = null,
    val soc: Float? = null,
    val kw: Float? = null,
) {
    /** The front motor only drives: even on an XPower, only the rear wheels regenerate (#197, photos of 11/12). */
    val frontLit get() = mode == EnergyFlow.AWD
    val rearLit get() = mode.moving && (mode != EnergyFlow.REGEN || dual != null)
    val label get() = if (mode == EnergyFlow.REGEN && dual != false) R.string.flow_regen_total else mode.label

    companion object {
        fun from(code: Int?, dual: Boolean?, s: VehicleState, kw: Float?): FlowFrame {
            val plug = PlugState.from(s)
            val mode = when {
                plug.flowing -> if (plug.mode == PlugMode.V2L) EnergyFlow.V2L else EnergyFlow.CHARGE
                code == 8 && s.chargeStatus == null && plug.connected != false -> EnergyFlow.CHARGE
                plug.connected == true -> EnergyFlow.CONNECTED
                code == 3 -> EnergyFlow.REAR
                code == 7 -> EnergyFlow.REGEN
                code == 9 -> EnergyFlow.AWD
                (code == 14 || code == 0) && s.speedKmh == 0f -> EnergyFlow.STOPPED
                code == 14 -> EnergyFlow.NEUTRAL
                else -> EnergyFlow.UNKNOWN
            }
            // The % shown (true SOC with its option on)
            val soc = ChargeLog.socOf(s)?.takeIf { it in 0f..100f }?.let { app.mg4dash.system.TrueSocStore.shown(it) }
            return FlowFrame(mode, if (mode == EnergyFlow.AWD) true else dual, soc, kw?.takeIf { it.isFinite() })
        }
    }
}
