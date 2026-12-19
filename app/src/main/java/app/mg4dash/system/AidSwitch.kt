package app.mg4dash.system

import android.content.Context
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CruiseMode
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.LaneModes
import app.mg4dash.car.VehicleState
import app.mg4dash.ui.Toasts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A driving aid switched without its page in sight (a star key, the shortcuts menu, #231): nothing is sent in towing
 * mode, and a message says the mode once the car has confirmed it, or that it did not.
 */
object AidSwitch {
    enum class Aid(val field: String, val title: Int) {
        CRUISE("cruiseMode", R.string.vh_cruise), LANE("lasMode", R.string.vh_lane);

        fun read(s: VehicleState): Int? = if (this == CRUISE) s.cruiseMode else s.lasMode
        fun label(v: Int?): String = if (this == CRUISE) CruiseMode.label(v) else VehicleState.lasLabel(v)

        /** The mode a press goes to; null if the car does not answer. */
        fun next(s: VehicleState): Int? = read(s)?.let { after(it) }

        /** The mode a press goes to from [cur]. */
        fun after(cur: Int): Int =
            if (this == CRUISE) CruiseMode.toggled(cur)
            else LaneModes.current().let { m -> m[(m.indexOf(LaneModes.equivalent(cur, m)) + 1).mod(m.size)] }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val jobs = HashMap<Aid, Job>()
    /** The car confirms within [CarBridge.PENDING_MS] of the command, or its refusal is read just after. */
    private const val WAIT_MS = 12_000L
    private const val STEP_MS = 200L
    /** Towing mode read from the car, false where it is not offered, null while it cannot be read (tests replace it). */
    @androidx.annotation.VisibleForTesting internal var towing: () -> Boolean? = { ProfileVehicle.towingNow() }
    /** The mode read from the car at the press, its last known value not being enough (tests replace it). */
    @androidx.annotation.VisibleForTesting internal var fresh: (Aid) -> Int? = { a ->
        if (app.mg4dash.BuildConfig.MOCK) a.read(CarBridge.state.value)
        else if (a == Aid.CRUISE) DriveSettings.cruiseMode() else DriveSettings.laneMode()
    }

    /** A press: the next mode. False if the car does not give this aid (said). */
    fun step(context: Context, aid: Aid, refused: () -> Unit = {}): Boolean {
        val target = aid.next(CarBridge.state.value)
        if (target == null) { Toasts.show(context, R.string.dv_unavailable); return false }
        send(context, aid, target, fromCar = true, say = true, refused = refused)
        return true
    }

    /**
     * Sends [target], once the car has answered (off the main thread): its mode now, and towing mode off. [say]: the mode
     * told once confirmed (a refusal always is), for what has no page in sight.
     */
    fun set(context: Context, aid: Aid, target: Int, say: Boolean = true, refused: () -> Unit = {}) =
        send(context, aid, target, fromCar = false, say = say, refused = refused)

    /** [fromCar]: goes on from the mode just read, [shown] being the one expected from the last known mode. */
    private fun send(context: Context, aid: Aid, shown: Int, fromCar: Boolean, say: Boolean, refused: () -> Unit) {
        val c = context.applicationContext
        jobs[aid]?.cancel()
        jobs[aid] = scope.launch {
            val waiting = aid.field in CarBridge.drivePending.value
            val (tows, read) = withContext(Dispatchers.IO) {
                try { towing() } catch (_: Exception) { null } to try { fresh(aid) } catch (_: Exception) { null }
            }
            // A quick second press: the first one is still on its way, the car's reading says nothing of it yet
            val answers = waiting || read != null
            val target = if (fromCar && !waiting && read != null) aid.after(read) else shown
            if (tows == true) {
                Log.i(TAG, "${aid.field} $target not sent: towing mode")
                refused(); Toasts.show(c, R.string.cr_towing); return@launch
            }
            // Unknown never means off: not sent. Lane keeping from its own pages goes on as before where towing is never read
            if (!answers || tows == null && (say || aid == Aid.CRUISE)) {
                Log.i(TAG, "${aid.field} $target not sent: ${if (answers) "towing mode" else "mode"} not read")
                refused(); Toasts.show(c, R.string.dv_unavailable); return@launch
            }
            ProfileVehicle.chosenByDriver(if (aid == Aid.CRUISE) PresetField.CRUISE else PresetField.LANE)
            val refusals = CarBridge.refusals(aid.field)
            if (aid == Aid.CRUISE) CarBridge.setCruiseMode(target) else CarBridge.setLaneMode(target)
            var waited = 0L
            while (aid.field in CarBridge.drivePending.value && waited < WAIT_MS) { delay(STEP_MS); waited += STEP_MS }
            val now = aid.read(CarBridge.state.value)
            // Still waiting, or given up with the earlier mode put back: shown, never confirmed
            if (now == target && CarBridge.refusals(aid.field) == refusals && aid.field !in CarBridge.drivePending.value) { if (say) Toasts.show(c, c.getString(R.string.cr_now, c.getString(aid.title), aid.label(now))) } else { refused(); Toasts.show(c, R.string.dv_not_confirmed) }
        }
    }

    private const val TAG = "AidSwitch"
}
