package app.mg4dash.energy

import android.content.Context
import android.content.Intent
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.VehicleState
import app.mg4dash.pages.ChargeActivity
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What happens when a cable is plugged in (#29), both options off by default, in the energy card's options:
 * - the Energy page opens (charger or V2L adapter), then the live charge page once the charge is being recorded;
 * - the car is switched off when the charger is a slow (AC) one, once the charge has started.
 * Only a real plugging in counts (a known "unplugged" before): starting the car with the cable already in
 * does nothing, so the driver can still use the car while it charges.
 */
object PlugActions {
    private const val TAG = "PlugActions"
    private const val PLUGGED = 2
    /** The charge has this long to start before the switch-off is given up. */
    private const val CHARGE_WAIT_MS = 120_000L
    /** Then a short pause, so the car settles its charge before being switched off. */
    private const val SETTLE_MS = 10_000L

    /** A plugging in: unplugged (0) before, plugged now. Null (not read yet) is not "unplugged". */
    fun pluggedIn(previous: Int?, status: Int?): Boolean =
        previous == 0 && VehicleState.isPlugged(status)

    /** A slow charger: the AC gun is in, the DC one is not, and it is a charge (not the V2L adapter). */
    fun slowCharger(status: Int?, ac: Int?, dc: Int?): Boolean =
        !VehicleState.isDischargeMode(status) && ac == PLUGGED && dc != PLUGGED

    private var powerOff: Job? = null
    private var pages: Job? = null

    /**
     * The live charge page shows the charge being recorded (Q8, 01/12/2026), which starts a moment after the cable: opened
     * before, it was empty (#240). So the Energy page first, then the live one if the driver is still [onEnergy]: as long
     * as the cable is in (a charger started by card, a scheduled charge), unplugging ends the wait.
     */
    internal suspend fun openPages(history: Boolean, live: StateFlow<ChargeSession?>, onEnergy: () -> Boolean, waitMs: Long = Long.MAX_VALUE, open: (Class<*>) -> Unit) {
        if (history && live.value != null) { open(ChargeActivity::class.java); return }
        open(EnergyActivity::class.java)
        if (!history) return
        withTimeoutOrNull(waitMs) { live.first { it != null } } ?: return
        if (onEnergy()) open(ChargeActivity::class.java)
    }

    @Suppress("DEPRECATION")
    private fun onEnergyPage(c: Context): Boolean = try {
        val top = (c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getRunningTasks(1).firstOrNull()?.topActivity?.className
        top == EnergyActivity::class.java.name ||
            (top == app.mg4dash.MainActivity::class.java.name &&
                app.mg4dash.MainActivity.activeInlinePage == app.mg4dash.ui.Dock.Page.ENERGY)
    } catch (_: Exception) { false }

    fun start(context: Context) {
        if (app.mg4dash.system.Maintenance.blocks(context, "PlugActions")) return
        val app = context.applicationContext
        val prefs = Prefs(app)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            var previous: Int? = null
            CarBridge.state.collect { s ->
                val status = s.chargeStatus ?: return@collect
                if (pluggedIn(previous, status)) {
                    if (prefs.plugEnergyPage) {
                        Log.i(TAG, "plugged in (state $status)")
                        pages?.cancel()
                        pages = scope.launch(Dispatchers.Main) {
                            openPages(prefs.chargeHistory, ChargeLog.live, { onEnergyPage(app) }) { page ->
                                Log.i(TAG, "opened: ${page.simpleName}")
                                app.startActivity(Intent(app, page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                            }
                        }
                    }
                    if (prefs.plugPowerOff && !VehicleState.isDischargeMode(status)) {
                        powerOff?.cancel()
                        powerOff = scope.launch { switchOffWhenCharging(prefs) }
                    }
                }
                if (!VehicleState.isPlugged(status)) { powerOff?.cancel(); pages?.cancel() }
                previous = status
            }
        }
    }

    private suspend fun switchOffWhenCharging(prefs: Prefs) {
        val until = android.os.SystemClock.elapsedRealtime() + CHARGE_WAIT_MS
        while (!VehicleState.isCharging(CarBridge.state.value.chargeStatus)) {
            if (android.os.SystemClock.elapsedRealtime() > until) { Log.i(TAG, "switch-off: the charge did not start, car left on"); return }
            delay(2000)
        }
        delay(SETTLE_MS)
        val status = CarBridge.state.value.chargeStatus
        val ac = CarProps.readIntArea(CarProps.PLUG_AC, 0x1000000)
        val dc = CarProps.readIntArea(CarProps.PLUG_DC, 0x1000000)
        if (!prefs.plugPowerOff || !VehicleState.isCharging(status)) return
        if (!slowCharger(status, ac, dc)) { Log.i(TAG, "switch-off: not a slow charger (AC $ac, DC $dc), car left on"); return }
        Log.i(TAG, "slow charger (AC $ac, DC $dc, state $status): switching the car off")
        if (!CarBridge.powerOffCar()) Log.w(TAG, "switch-off refused (not in P or moving)")
    }
}
