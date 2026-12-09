package app.mg4dash.system

import android.content.Context

/**
 * An install (MG4Dash restarts, MG4Link stops Android Auto, Radio Dash restarts the radio) only with the car read
 * as standing and outside maintenance mode: never while driving, never with the speed unread.
 */
object InstallGate {
    fun allowed(context: Context): Boolean {
        val speed = app.mg4dash.car.CarBridge.state.value.speedKmh?.takeIf { it.isFinite() }
        return speed != null && speed <= 1f && !Maintenance.blocks(context, "install")
    }
}
