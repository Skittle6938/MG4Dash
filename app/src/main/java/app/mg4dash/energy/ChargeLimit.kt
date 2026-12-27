package app.mg4dash.energy

import android.content.Context
import app.mg4dash.car.CarProps
import app.mg4dash.system.BatteryStore
import app.mg4dash.system.Prefs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executors

/**
 * Charge limit: the % at which the car stops charging by itself. MG4Dash sends it to the property the stock apps write
 * ([CarProps.CHRG_TRGT_SOC]). Consumption curves are in [ConsumptionCurve].
 *
 * Up to 1.1.3, MG4Dash also stopped charging at the limit on the MG4 Standard (chargeCtrl(2)), but it is cut when the
 * car is closed: charging was not stopped (found on 2026-10-18). Feature removed.
 */
object ChargeLimit {
    /** What MG4Dash offers: all the car takes, as its stock apps. */
    val CHOICES = (40..100 step 10).toList()

    /**
     * Shown and changed on every car but the 51 kWh, which ignores it (#250): by the battery alone, whatever the firmware
     * (the owner, 22/12). While the battery is not known yet, right after an installation, it is offered.
     */
    fun offered(context: Context): Boolean = !BatteryStore.is51(context)

    /** The last limit chosen or read (%), 0 before: for the screens that do not read it themselves (the Simple home). */
    private val _known = MutableStateFlow(0)
    val known: StateFlow<Int> get() = _known
    private val _updates = MutableStateFlow(0L)
    internal val updates: StateFlow<Long> get() = _updates

    /** The limit just chosen, shown until the car gives it back or for [HOLD_MS] (reread too early, the old one came back). */
    private var held: Pair<Int, Long>? = null
    internal const val HOLD_MS = 4_000L

    /** One at a time, in the order they were chosen. */
    private val sender by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "ChargeLimit").apply { isDaemon = true } } }

    /** Chosen on a screen: shown at once, sent to the car (which applies it) without holding the screen. */
    @Synchronized fun set(context: Context, percent: Int) {
        val p = percent.coerceIn(CHOICES.first(), CHOICES.last())
        held = p to System.currentTimeMillis() + HOLD_MS
        keep(context, p)
        sender.execute { CarProps.setInt(CarProps.CHRG_TRGT_SOC, CarProps.targetSocCode(p), "charge limit $p %") }
    }

    /** The car's limit as read now (40 to 100), or null. */
    fun read(): Int? = CarProps.targetSocPercent(CarProps.getInt(CarProps.CHRG_TRGT_SOC))

    /**
     * The limit to show given the car's [read]: the car's, also when it was set in the stock app or iSMART (#50); unread,
     * the last one known. One just chosen stays shown until the car gives it back.
     */
    @Synchronized fun shown(context: Context, read: Int?, now: Long = System.currentTimeMillis()): Int {
        val h = held
        if (h != null && read != h.first && now < h.second) return h.first
        held = null
        return read?.also { keep(context, it) } ?: Prefs(context).chargeLimit
    }

    private fun keep(context: Context, percent: Int) {
        val p = Prefs(context)
        val changed = p.chargeLimit != percent || _known.value != percent
        if (p.chargeLimit != percent) p.chargeLimit = percent
        _known.value = percent
        if (changed) _updates.value = _updates.value + 1L
    }

    /** Read again and again, for a screen that shows it: set in the stock app or iSMART too. Off the main thread. */
    suspend fun follow(context: Context) {
        while (true) {
            if (offered(context)) read()?.let { shown(context, it) }
            delay(FOLLOW_MS)
        }
    }
    private const val FOLLOW_MS = 5_000L

    /** For the compatibility report. */
    fun report(context: Context): String = "offered ${offered(context)}, car ${read()?.let { "$it %" } ?: "—"}"

    /** For the tests: nothing chosen. */
    @Synchronized internal fun forget() { held = null; _known.value = 0 }
}
