package app.mg4dash.climate

import android.content.Context
import app.mg4dash.car.CarBridge
import app.mg4dash.system.Firmware
import app.mg4dash.system.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The right joystick's centre with the steering wheel on the climate (a "*" set to Climate, wheel function
 * 0x21407b14 = 2): the car turns a press into AUTO, MG4Dash adds what the car does not do (30/11, owner):
 * - pressed again with the climate already in AUTO: back to manual, with the fan, direction and recirculation from
 *   before (as the climate card's AUTO button, [CarBridge.toggleAuto]), decided at the release;
 * - held: the climate switched off; from manual, the car's AUTO undone first (02/12, owner: it started again in AUTO).
 * The climate popup's bottom line says so ([app.mg4dash.system.HvacPopupOverlay]).
 *
 * The four directions held (30/11, owner): up the windscreen defrost, down the rear defrost, left the recirculation,
 * right the A/C, each toggled. The car takes a held direction as one short press, applied at the press (about 150 ms
 * after it; the key's repeats add nothing): the state from the press (exact temperature, fan, AUTO) is put back first.
 *
 * On every firmware (06/12, owner), with the same guards (wheel read on the climate, climate on, codes 297 to 301). Only
 * the A9 family was tried in a car: elsewhere the car's step is put back only once seen in its state, the centre held
 * just switches the climate off, and each press is written to the log for a first diagnosis.
 */
object WheelCentre {
    private const val TAG = "WheelCentre"
    /** Wheel function with the wheel on the climate. */
    const val CLIMATE = 2
    /** Right joystick centre. */
    const val KEY_CENTRE = 301
    /** AUTO already on for this long at the press: the press is a second one (the car answers in ~50 ms). */
    private const val AUTO_SETTLED_MS = 500L

    /** Tests: the firmware family to use instead of the car's. */
    @Volatile internal var familyOverride: Firmware.Family? = null

    /** Since when (elapsedRealtime) the climate is in AUTO, 0 = not in AUTO. */
    @Volatile private var autoSince = 0L
    /** The current press: AUTO already settled when it went down, and whether it became a long press. */
    @Volatile private var wasAuto = false
    @Volatile private var longSeen = false

    enum class Action { NONE, MANUAL, CLIMATE_OFF }

    /** Right joystick directions. */
    const val KEY_UP = 297
    const val KEY_DOWN = 298
    const val KEY_LEFT = 299
    const val KEY_RIGHT = 300

    enum class Held { DEFROST_FRONT, DEFROST_REAR, RECIRC, AC }

    /** What a held direction toggles. */
    fun held(code: Int): Held? = when (code) {
        KEY_UP -> Held.DEFROST_FRONT
        KEY_DOWN -> Held.DEFROST_REAR
        KEY_LEFT -> Held.RECIRC
        KEY_RIGHT -> Held.AC
        else -> null
    }

    /** Left held: recirculated air (0) from any other mode, back to automatic (2) from recirculated air. */
    fun recircHeld(current: Int?): Int = if (current == 0) 2 else 0

    /** The state at a direction's press, to undo the car's step if the press becomes a long one. */
    data class Before(val temp: Float?, val fan: Int?, val auto: Boolean?)

    /** What to put back: the temperature for up / down, AUTO or the fan for left / right. */
    enum class Undo { TEMP, AUTO, FAN, NONE }
    fun undo(code: Int, before: Before): Undo = when (code) {
        KEY_UP, KEY_DOWN -> if (before.temp != null) Undo.TEMP else Undo.NONE
        KEY_LEFT, KEY_RIGHT -> when { before.auto == true -> Undo.AUTO; before.fan != null -> Undo.FAN; else -> Undo.NONE }
        else -> Undo.NONE
    }

    /**
     * On a firmware never tried in a car: what the car's own step visibly changed since the press, to put back; NONE
     * when no step of the expected kind is seen (one temperature step up to 1 °C from a whole degree, one fan level, AUTO left), so a wrong
     * temperature or fan is never put back.
     */
    fun undoSeen(code: Int, before: Before, now: Before): Undo = when (code) {
        KEY_UP, KEY_DOWN -> {
            val b = before.temp; val n = now.temp
            // A whole degree only: the older firmwares' command takes whole degrees, a half would come back rounded
            if (b != null && n != null && n != b && kotlin.math.abs(n - b) <= 1f && b % 1f == 0f) Undo.TEMP else Undo.NONE
        }
        KEY_LEFT, KEY_RIGHT -> {
            val b = before.fan; val n = now.fan
            when {
                before.auto == true && now.auto == false -> Undo.AUTO
                b != null && n != null && kotlin.math.abs(n - b) == 1 -> Undo.FAN
                else -> Undo.NONE
            }
        }
        else -> Undo.NONE
    }

    /**
     * Firmwares where the car's step on a press was seen in a car (the A9 family, owner's SWI69): put back at once,
     * blindly (the car's state reads it back later). Elsewhere (06/12, owner: on every MG4) only a step seen is put back.
     */
    internal fun tried(family: Firmware.Family) = family == Firmware.Family.A9

    /** How long after a held direction an untried firmware's step is looked for once more (its readback may lag). */
    private const val SEEN_AGAIN_MS = 700L
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /**
     * One direction's press: the state noted at its first report (a held key's repeats come as presses too), its
     * function fired once when it becomes long, everything forgotten at the release (so the next press in a row starts
     * afresh).
     */
    class HeldPress {
        private var code = 0
        private var before: Before? = null
        private var fired = false

        /** A report of [code]; returns the state to put back when the held function is to run now, else null. */
        fun report(code: Int, down: Boolean, long: Boolean, now: Before): Before? {
            if (!down) { this.code = 0; before = null; fired = false; return null }
            if (!long) {
                if (this.code != code || before == null) { this.code = code; before = now; fired = false }
                return null
            }
            if (fired || this.code != code) return null
            fired = true
            return before
        }
    }

    private val press = HeldPress()

    fun action(function: Int?, code: Int, down: Boolean, long: Boolean, wasAuto: Boolean, longSeen: Boolean,
               hvacOn: Boolean?): Action = when {
        function != CLIMATE || code != KEY_CENTRE -> Action.NONE
        down && long -> if (!longSeen && hvacOn == true) Action.CLIMATE_OFF else Action.NONE
        !down && !longSeen && wasAuto && hvacOn == true -> Action.MANUAL
        else -> Action.NONE
    }

    /** The centre held with the climate in manual at the press: the car's AUTO is undone before switching off. */
    fun offFromManual(wasAuto: Boolean): Boolean = !wasAuto

    /** AUTO on and settled at the press. */
    fun autoSettled(autoSince: Long, now: Long): Boolean = autoSince > 0 && now - autoSince >= AUTO_SETTLED_MS

    private fun family() = familyOverride ?: Firmware.family

    /** MG4Dash's start: notes when AUTO comes on. */
    fun start() {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            CarBridge.state.collect { s ->
                val on = s.autoOn == true && s.hvacOn == true
                if (!on) autoSince = 0L else if (autoSince == 0L) autoSince = android.os.SystemClock.elapsedRealtime()
            }
        }
    }

    /** MG4Dash acts on the climate's presses: the wheel on the climate, and the setting on (wheel shortcuts window). */
    internal fun active(context: Context, function: Int?) = function == CLIMATE && app.mg4dash.system.Prefs(context).wheelClimateLong

    /** A wheel button with the wheel away from the central screen (from [app.mg4dash.system.StarKey]). */
    @Suppress("UNUSED_PARAMETER")
    fun key(context: Context, function: Int?, code: Int, down: Boolean, long: Boolean) {
        if (function != CLIMATE) return
        val tried = tried(family())
        // Diagnostic on the firmwares never tried in a car: each press the wheel sends on the climate, setting on or off
        if (!tried) Log.i(TAG, "${Firmware.gen} (untried): code $code ${if (down) "pressed" else "released"}${if (long) " (long)" else ""}")
        if (!active(context, function)) return
        if (held(code) != null) { direction(code, down, long, tried); return }
        if (code != KEY_CENTRE) return
        if (down && !long) { wasAuto = autoSettled(autoSince, android.os.SystemClock.elapsedRealtime()); longSeen = false; return }
        when (action(function, code, down, long, wasAuto, longSeen, CarBridge.state.value.hvacOn)) {
            Action.CLIMATE_OFF -> {
                longSeen = true
                app.mg4dash.ui.PopupLeds.climateOffNow()
                // Untried firmware: whether the car's press put AUTO on is not known, only the climate is switched off
                if (tried && offFromManual(wasAuto)) { Log.i(TAG, "centre held from manual: the car's AUTO undone, then off"); CarBridge.manualThenOff() }
                else { Log.i(TAG, "centre held: climate off"); CarBridge.setHvac(false) }
            }
            Action.MANUAL -> {
                // Untried firmware: only if the car itself left AUTO as it was (it may toggle it on its own)
                if (!tried && CarBridge.state.value.autoOn != true) { Log.i(TAG, "centre pressed again in AUTO: the car left AUTO itself, nothing added"); return }
                Log.i(TAG, "centre pressed again in AUTO: manual, previous settings back"); autoSince = 0L; CarBridge.toggleAuto()
            }
            Action.NONE -> if (down && long) longSeen = true
        }
    }

    /** A direction: the state noted at its press; held, the car's step undone, then its function toggled once. */
    private fun direction(code: Int, down: Boolean, long: Boolean, tried: Boolean) {
        val s = CarBridge.state.value
        val before = press.report(code, down, long, Before(s.driverTemp, s.fanSpeed, s.autoOn)) ?: return
        if (s.hvacOn != true) return
        val what = held(code) ?: return
        if (tried) {
            Log.i(TAG, "direction $code held: $what, the car's step undone (${undo(code, before)})")
            // Sent whatever the state shown: the car's step is not read back yet at this point (30/11: the 2nd held
            // press in a row put nothing back, the shown temperature, fan or AUTO still equal to the noted one)
            putBack(undo(code, before), before)
        } else {
            // Only a step seen in the car's state, now or a little later; nothing seen, nothing put back
            val seen = undoSeen(code, before, now())
            Log.i(TAG, "direction $code held: $what, the car's step ${if (seen == Undo.NONE) "not seen yet" else "seen: $seen undone"}")
            if (seen != Undo.NONE) putBack(seen, before)
            else main.postDelayed({
                val later = undoSeen(code, before, now())
                Log.i(TAG, "direction $code: the car's step ${if (later == Undo.NONE) "never seen, nothing put back" else "seen late: $later undone"}")
                putBack(later, before)
            }, SEEN_AGAIN_MS)
        }
        when (what) {
            Held.DEFROST_FRONT -> CarBridge.toggleDefrostFront()
            Held.DEFROST_REAR -> CarBridge.toggleDefrostRear()
            // Recirculated air and back to automatic, never forced outside air (owner, 30/11); the card's button keeps its three states
            Held.RECIRC -> CarBridge.setRecirc(recircHeld(s.recirc))
            Held.AC -> CarBridge.toggleAc()
        }
    }

    private fun now(): Before = CarBridge.state.value.let { Before(it.driverTemp, it.fanSpeed, it.autoOn) }

    private fun putBack(u: Undo, before: Before) {
        when (u) {
            Undo.TEMP -> CarBridge.restoreTemp(before.temp!!)
            Undo.AUTO -> CarBridge.restoreAuto()
            Undo.FAN -> CarBridge.restoreFan(before.fan!!)
            Undo.NONE -> Unit
        }
    }
}
