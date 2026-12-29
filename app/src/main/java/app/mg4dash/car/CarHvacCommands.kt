package app.mg4dash.car

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.mg4dash.BuildConfig
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Climate command execution, AUTO leave/restore, recirculation stepping, temperature/fan/direction
 * control extracted from `CarBridge`.
 */
internal class CarHvacCommands(
    private val scope: CoroutineScope,
    private val stateCell: StateCell,
    private val appContext: () -> Context?,
    private val hvac: () -> HvacService?,
    private val useLegacy: () -> Boolean,
    private val clock: () -> Long,
    private val profileJob: () -> Job?,
    private val driveRequest: () -> (() -> Boolean)?,
    private val ownCommand: () -> Unit,
    private val onTempSent: () -> Unit,
    private val onA9TempTarget: (Float) -> Unit,
    private val refreshHvac: () -> Unit,
    private val hvacGuard: SaicHvacWindowGuard,
    private val cycleSink: () -> ((String, Int) -> Unit)?,
    private val legacy: (String, () -> Boolean) -> Unit,
    private val command: (String, (HvacService) -> Unit) -> Unit,
) {
    private val cycleLock = Mutex()
    /** The recirculation mode the steps under way go to: the last one chosen. */
    @Volatile private var recircTarget: Int? = null
    @Volatile private var recircRequest: (() -> Boolean)? = null
    private val recircRunning = AtomicBoolean(false)

    /** Lazy: plain JUnit tests load CarBridge without a main looper. */
    private val dirHandler by lazy { Handler(Looper.getMainLooper()) }
    @Volatile private var dirPending: Runnable? = null
    @Volatile private var dirLastTouch = Long.MIN_VALUE / 2
    @Volatile var testDirectionSent: ((Int) -> Unit)? = null

    private fun <T> chosen(value: T, forMs: Long) = CarHoldStore.Chosen(value, clock(), forMs)
    private inline fun <T> safe(block: () -> T): T? = try { block() } catch (_: Exception) { null }
    private fun Boolean?.asInt(): Int? = this?.let { if (it) 1 else 0 }

    /** [t] shown as [on] at once and held (BuildConfig.MOCK applies it for real in MockCar). */
    fun showAtOnce(t: CarHoldStore.Toggle, on: Boolean) {
        if (BuildConfig.MOCK) return
        CarHoldStore.holds[t] = chosen(on, CarHoldStore.RECIRC_HOLD_MS)
        stateCell.write { t.set(it, on) }
    }

    /** Recirculation: the next mode after [shown] (outside 1 → recirculated 0 → auto 2 → outside). */
    fun nextRecirc(shown: Int?): Int = when (shown) { 1 -> 0; 0 -> 2; else -> 1 }

    /** The legacy power command is skipped only when [read] is already [on] (unread: sent). */
    fun legacyPowerSkip(read: Boolean?, on: Boolean) = read == on

    private fun cycleTo(
        label: String,
        target: Int,
        maxSteps: Int,
        read: (HvacService) -> Int?,
        advance: (HvacService) -> Unit,
        /** Run once this one is over (reached or not): a command that must come after it. */
        then: () -> Unit = {},
    ) {
        cycleSink()?.let { it(label, target); then(); return }
        if (BuildConfig.MOCK) { MockCar.command(label, stateCell, target); then(); return }
        ownCommand()
        scope.launch(profileJob() ?: EmptyCoroutineContext) {
            cycleLock.withLock {
                val h = hvac() ?: run { Log.w(TAG, "$label ignored: climate not connected"); return@launch }
                var steps = 0
                while (true) {
                    val cur = safe { read(h) }
                    if (cur == target) { Log.i(TAG, "SET $label=$target reached ($steps step(s))"); break }
                    if (cur == null) { Log.w(TAG, "SET $label=$target: state unreadable"); break }
                    if (steps >= maxSteps) { Log.w(TAG, "SET $label=$target NOT reached (read $cur)"); break }
                    try { advance(h) } catch (e: Exception) { Log.w(TAG, "SET $label: ${e.message}"); break }
                    steps++
                    delay(400)
                }
                refreshHvac()
            }
            then()
        }
    }

    fun setHvac(on: Boolean) { showAtOnce(CarHoldStore.Toggle.POWER, on); power(on) }

    fun togglePower() { dropPendingDirection("power"); val on = stateCell.value.hvacOn != true; showAtOnce(CarHoldStore.Toggle.POWER, on); power(on) }

    // SWI68 (legacy): nothing sent when the car already reads the state asked (review 12/12); cycleTo checks it itself
    private fun power(on: Boolean) {
        if (useLegacy()) legacy("power") { if (legacyPowerSkip(LegacyCar.powerOn(), on)) true else LegacyCar.power(on) }
        else cycleTo("power", if (on) 1 else 0, 2, { it.hvacPowerStatus.asInt() }, { it.switchHvacPowerStatus() })
    }

    fun toggleAc() {
        val on = stateCell.value.acOn != true
        showAtOnce(CarHoldStore.Toggle.AC, on)
        if (useLegacy()) legacy("ac") { LegacyCar.ac(on) }
        else cycleTo("ac", if (on) 1 else 0, 2, { it.acStatus.asInt() }, { it.switchACStatus() })
    }

    /** The climate turned on in AUTO: the power first, AUTO once it is done (two commands of their own could swap). */
    fun startInAuto() {
        dropPendingDirection("auto")
        showAtOnce(CarHoldStore.Toggle.POWER, true); showAtOnce(CarHoldStore.Toggle.AUTO, true)
        if (useLegacy()) legacy("power, auto") {
            val on = LegacyCar.powerOn()
            if (!legacyPowerSkip(on, true)) { if (!LegacyCar.power(true)) return@legacy false; Thread.sleep(500) }
            LegacyCar.auto(true)
        } else cycleTo("power", 1, 2, { it.hvacPowerStatus.asInt() }, { it.switchHvacPowerStatus() }) {
            cycleTo("auto", 1, 2, { it.autoStatus.asInt() }, { it.switchAutoStatus() })
        }
    }

    fun toggleAuto() {
        dropPendingDirection("auto")
        if (stateCell.value.autoOn == true && stateCell.value.hvacOn == true) { leaveAuto(); return }
        val on = stateCell.value.autoOn != true
        showAtOnce(CarHoldStore.Toggle.AUTO, on)
        if (useLegacy()) legacy("auto") { LegacyCar.auto(on) }
        else cycleTo("auto", if (on) 1 else 0, 2, { it.autoStatus.asInt() }, { it.switchAutoStatus() })
    }

    /**
     * Last settings outside AUTO (fan, direction, recirculation), kept continuously and after
     * a restart: restored when leaving AUTO from MG4Dash (#34), even if AUTO was turned on elsewhere.
     */
    fun trackManualClimate(ctx: Context) {
        val sp = Prefs(ctx).raw
        scope.launch {
            stateCell.state.collect { s ->
                if (s.hvacOn != true || s.autoOn != false) return@collect
                val fan = s.fanSpeed?.takeIf { it in VehicleState.FAN_MIN..VehicleState.FAN_MAX }
                val dir = s.fanDirection?.takeIf { it in 0..6 }
                val rec = s.recirc?.takeIf { it in 0..2 }
                if (fan != null && fan != sp.getInt("manual_fan", -1) || dir != null && dir != sp.getInt("manual_dir", -1) ||
                    rec != null && rec != sp.getInt("manual_recirc", -1)) {
                    sp.edit().apply {
                        fan?.let { putInt("manual_fan", it) }; dir?.let { putInt("manual_dir", it) }; rec?.let { putInt("manual_recirc", it) }
                    }.apply()
                }
            }
        }
    }

    /**
     * The climate switched off from manual (02/12): the wheel's centre held when the climate was in manual, the
     * car having already put it in AUTO at the press. Back to manual with its settings first, then off, so it starts
     * again in manual next time. Sent whatever the state shown (the car's AUTO is not read back yet).
     */
    fun manualThenOff() = leaveAuto(thenOff = true)

    /** Leaves AUTO then restores previous fan, direction and recirculation, rereading the car at each step; [thenOff]: the climate switched off last. */
    private fun leaveAuto(thenOff: Boolean = false) {
        dropPendingDirection("auto left")
        val sp = appContext()?.let { Prefs(it).raw }
        val fan = sp?.getInt("manual_fan", -1)?.takeIf { it >= VehicleState.FAN_MIN }
        val dir = sp?.getInt("manual_dir", -1)?.takeIf { it in 0..6 }
        val rec = sp?.getInt("manual_recirc", -1)?.takeIf { it in 0..2 }
        Log.i(TAG, "leaving AUTO, back to fan $fan, direction $dir, recirc $rec")
        // All shown at once and held: the car takes them one after the other, the recirculation through its other modes
        val level = fan ?: if (useLegacy() || BuildConfig.MOCK) null else DEFAULT_FAN
        CarHoldStore.holds[CarHoldStore.Toggle.AUTO] = chosen(false, CarHoldStore.RECIRC_HOLD_MS)
        if (thenOff) CarHoldStore.holds[CarHoldStore.Toggle.POWER] = chosen(false, CarHoldStore.RECIRC_HOLD_MS)
        level?.let { CarHoldStore.holdFan = chosen(it, CarHoldStore.RECIRC_HOLD_MS) }
        dir?.let { CarHoldStore.holdDir = chosen(it, CarHoldStore.RECIRC_HOLD_MS) }
        rec?.let { CarHoldStore.holdRecirc = chosen(it, CarHoldStore.RECIRC_HOLD_MS) }
        stateCell.write { it.copy(autoOn = false, fanSpeed = level ?: it.fanSpeed, fanDirection = dir ?: it.fanDirection, recirc = rec ?: it.recirc, hvacOn = if (thenOff) false else it.hvacOn) }
        if (BuildConfig.MOCK) return
        ownCommand()
        scope.launch(profileJob() ?: EmptyCoroutineContext) {
            cycleLock.withLock {
                if (useLegacy()) {
                    try {
                        LegacyCar.auto(false); delay(700)
                        fan?.let { LegacyCar.fan(it); delay(500) }
                        dir?.let { LegacyCar.direction(it); delay(500) }
                        rec?.let { LegacyCar.loop(it) }
                        if (thenOff) { delay(500); LegacyCar.power(false) }
                    } catch (e: Exception) { Log.w(TAG, "leave AUTO (old SDK): ${e.message}") }
                    hvacGuard.dismissSaicClimateSoon(appContext(), "after leaving AUTO from MG4Dash", SaicHvacWindowGuard.OWN_COMMAND_WATCH_MS)
                    delay(500); refreshHvac(); return@withLock
                }
                val h = hvac() ?: return@withLock
                // 1) Leave AUTO by setting the fan: on SWI69 the AUTO toggle only turns it on,
                //    while setting the fan goes back to manual at once (found on 31/10)
                try { h.setFanSpeed(fan ?: DEFAULT_FAN) } catch (e: Exception) { Log.w(TAG, "leave AUTO fan: ${e.message}") }
                var waited = 0
                while (waited < 1500 && safe { h.autoStatus } == true) { delay(250); waited += 250 }
                if (safe { h.autoStatus } == true) {
                    Log.i(TAG, "leave AUTO: still AUTO after fan, switching")
                    try { h.switchAutoStatus() } catch (e: Exception) { Log.w(TAG, "leave AUTO: ${e.message}") }
                    delay(800)
                }
                Log.i(TAG, "leave AUTO: AUTO now ${safe { h.autoStatus }} after $waited ms")
                // 2) Direction : commande directe
                dir?.let { try { h.setFanDirection(it) } catch (e: Exception) { Log.w(TAG, "leave AUTO direction: ${e.message}") }; delay(400) }
                // 3) Recirculation: 3-state toggle, until the wanted value (3 steps at most)
                rec?.let { target ->
                    for (i in 0 until 3) {
                        val cur = safe { h.airCirculationStatus }?.takeIf { it >= 0 } ?: break
                        if (cur == target) break
                        try { h.switchAirCirculationStatus() } catch (_: Exception) { break }
                        delay(400)
                    }
                }
                // 4) Then off, in manual: the next start is in manual too
                if (thenOff) {
                    delay(400)
                    for (i in 0 until 2) {
                        if (safe { h.hvacPowerStatus } != true) break
                        try { h.switchHvacPowerStatus() } catch (e: Exception) { Log.w(TAG, "off after AUTO: ${e.message}"); break }
                        delay(400)
                    }
                }
                refreshHvac()
                Log.i(TAG, "AUTO left: fan ${stateCell.value.fanSpeed}, direction ${stateCell.value.fanDirection}, recirc ${stateCell.value.recirc}${if (thenOff) ", climate ${if (stateCell.value.hvacOn == true) "still on" else "off"}" else ""}")
            }
        }
    }

    fun toggleDefrostFront() {
        dropPendingDirection("front defrost")
        val on = stateCell.value.defrostFront != true
        showAtOnce(CarHoldStore.Toggle.DEFROST_FRONT, on)
        if (useLegacy()) legacy("defrostFront") { LegacyCar.defrostFront(on) }
        else cycleTo("defrostFront", if (on) 1 else 0, 2, { it.frontDefrostStatus.asInt() }, { it.switchFrontDefrostStatus() })
    }

    fun toggleDefrostRear() {
        val on = stateCell.value.defrostRear != true
        showAtOnce(CarHoldStore.Toggle.DEFROST_REAR, on)
        if (useLegacy()) legacy("defrostRear") { LegacyCar.defrostRear(on) }
        else cycleTo("defrostRear", if (on) 1 else 0, 2, { it.rearDefrostStatus.asInt() }, { it.switchRearDefrostStatus() })
    }

    fun hvacSetting(label: String, mock: (VehicleState) -> VehicleState, old: () -> Boolean, action: (HvacService) -> Unit) {
        if (BuildConfig.MOCK) { stateCell.write { mock(it) }; return }
        if (useLegacy()) legacy(label, old) else command(label, action)
    }

    fun toggleEco() {
        val on = stateCell.value.ecoOn != true
        showAtOnce(CarHoldStore.Toggle.ECO, on)
        cycleTo("eco", if (on) 1 else 0, 2, { it.ecoStatus.asInt() }, { it.switchEcoStatus() })
    }

    fun toggleRecirc() = setRecirc(nextRecirc(stateCell.value.recirc))

    fun setRecirc(target: Int) {
        if (target !in 0..2) return
        CarHoldStore.holdRecirc = chosen(target, CarHoldStore.RECIRC_HOLD_MS)
        recircTarget = target
        recircRequest = driveRequest()
        if (BuildConfig.MOCK) { stateCell.write { it.copy(recirc = target) }; return }
        stateCell.write { it.copy(recirc = target) }
        if (recircRunning.getAndSet(true)) return   // the steps under way go on to this last mode
        ownCommand()
        scope.launch {
            val front = if (useLegacy()) hvacGuard.ourFrontTask() else null
            var steps = 0
            var reachedTarget: Int? = null
            try {
                cycleLock.withLock {
                    // One step at a time, rereading the car, towards the last mode chosen; 3 steps go round the cycle
                    while (true) {
                        if (recircRequest?.invoke() == false) break
                        val want = recircTarget ?: break
                        val h = hvac()
                        val cur = if (h != null) safe { h.airCirculationStatus }?.takeIf { it >= 0 } else LegacyCar.loopMode()
                        if (cur == want) { reachedTarget = want; Log.i(TAG, "SET recirc=$want reached ($steps step(s))"); break }
                        if (cur == null) { Log.w(TAG, "SET recirc=$want: state unreadable"); break }
                        if (steps >= 4) { Log.w(TAG, "SET recirc=$want NOT reached (read $cur)"); break }
                        try { if (h != null) h.switchAirCirculationStatus() else LegacyCar.loopStep() } catch (e: Exception) { Log.w(TAG, "SET recirc: ${e.message}"); break }
                        steps++
                        delay(400)
                    }
                }
            } finally {
                recircRunning.set(false)
                // Dekker re-check: if a new target arrived right as the previous target was reached, re-enter cleanly.
                val nextWant = recircTarget
                if (reachedTarget != null && nextWant != null && nextWant != reachedTarget) {
                    setRecirc(nextWant)
                }
            }
            if (useLegacy() && steps > 0) hvacGuard.dismissSaicClimateSoon(appContext(), "after recirculation from MG4Dash", SaicHvacWindowGuard.OWN_COMMAND_WATCH_MS)
            refreshHvac()
            front?.let { hvacGuard.keepFront(it) }
        }
    }

    /**
     * Temperature in 1° steps: LO, 18 to 32, HI (limits measured by MG4Control on A9).
     * From a half-degree value, the first press rounds in the requested direction.
     */
    fun stepTemp(direction: Int) {
        val cur = stateCell.value.driverTemp ?: return
        val min = VehicleState.TEMP_MIN; val max = VehicleState.TEMP_MAX   // LO / HI
        val target = when {
            direction > 0 && cur < VehicleState.tempFirst -> VehicleState.tempFirst
            direction < 0 && cur > VehicleState.tempLast -> VehicleState.tempLast
            direction > 0 -> (Math.floor(cur.toDouble()) + 1).toFloat()
            else -> (Math.ceil(cur.toDouble()) - 1).toFloat()
        }.let { t -> if (t < VehicleState.tempFirst) min else if (t > VehicleState.tempLast) max else t }
        if (target != cur) sendTemp(target)
    }

    /** The set point [target] shown at once, held and sent. */
    fun sendTemp(target: Float) {
        CarHoldStore.holdTemp = chosen(target, CarHoldStore.HOLD_MS); onTempSent()
        stateCell.write { it.copy(driverTemp = target) }
        if (useLegacy()) legacy("temp=$target") { LegacyCar.temp(Math.round(target)) }
        else { onA9TempTarget(target); command("temp=$target") { it.setDriverTemperature(target) } }
    }

    fun stepFan(delta: Int) {
        val cur = stateCell.value.fanSpeed ?: return
        // Climate off: lowering the fan turned it back on (#34), only + starts it
        if (delta < 0 && stateCell.value.hvacOn != true) return
        // Climate off, "+": turn it back on like the power button, the car resumes its last fan
        // level instead of starting from 1 (#34)
        if (delta == 1 && stateCell.value.hvacOn != true) { togglePower(); return }
        val target = (cur + delta).coerceIn(VehicleState.FAN_MIN, VehicleState.FAN_MAX)
        if (target != cur || stateCell.value.autoOn == true) sendFan(target)
    }

    /** The fan level [target] shown at once, held and sent; the car leaves AUTO with it, so does the display. */
    fun sendFan(target: Int) {
        CarHoldStore.holdFan = chosen(target, CarHoldStore.HOLD_MS)
        if (stateCell.value.autoOn == true) CarHoldStore.holds[CarHoldStore.Toggle.AUTO] = chosen(false, CarHoldStore.RECIRC_HOLD_MS)
        stateCell.write { it.copy(fanSpeed = target, autoOn = if (it.autoOn == true) false else it.autoOn) }
        if (useLegacy()) legacy("fan=$target") { LegacyCar.fan(target) }
        else command("fan=$target") { it.setFanSpeed(target) }
    }

    /** The temperature gauge's slot [i] (17 slots: LO, the numbers, HI) as the set point to send. */
    fun tempForSlot(i: Int, slots: Int = 17): Float = when {
        i <= 0 -> VehicleState.TEMP_MIN
        i >= slots - 1 -> VehicleState.TEMP_MAX
        else -> (VehicleState.tempFirst + (i - 1)).coerceAtMost(VehicleState.tempLast)
    }

    /** The slots of the set point, LO and HI included, by the car's limits. */
    val tempSlots: Int get() = (VehicleState.tempLast - VehicleState.tempFirst + 1).toInt().coerceAtLeast(1) + 2

    /** The slot of a set point [t] (LO 0, HI the last). */
    fun slotOf(t: Float, slots: Int = tempSlots): Int = when {
        t < VehicleState.tempFirst - 0.25f -> 0
        t > VehicleState.tempLast + 0.25f -> slots - 1
        else -> (Math.round(t - VehicleState.tempFirst) + 1).coerceIn(1, slots - 2)
    }

    fun restoreAuto() {
        dropPendingDirection("auto")
        showAtOnce(CarHoldStore.Toggle.AUTO, true)
        if (useLegacy()) legacy("auto") { LegacyCar.auto(true) }
        else cycleTo("auto", 1, 2, { it.autoStatus.asInt() }, { it.switchAutoStatus() })
    }

    fun setFanLevel(level: Int) {
        if (stateCell.value.hvacOn != true) { togglePower(); return }
        val target = level.coerceIn(VehicleState.FAN_MIN, VehicleState.FAN_MAX)
        if (target != stateCell.value.fanSpeed || stateCell.value.autoOn == true) sendFan(target)
    }

    /**
     * Air direction, 0–6 scale (MG4Control's AirFlow table). Idea from #251: the Simple pane steps through
     * the directions one touch at a time, and each step sent moved the flaps. Shown at once; a touch alone is sent at
     * once, the touches less than [DIR_SETTLE_MS] after the one before send only the last choice, that long after the
     * last touch (slow touches included, the owner, 22/12). A profile's direction is a single value: sent at once.
     */
    fun setFanDirection(value: Int) {
        if (value !in 0..6) return
        stateCell.write { it.copy(fanDirection = value) }
        if (profileJob() != null) {
            dropPendingDirection(null)
            CarHoldStore.holdDir = chosen(value, CarHoldStore.RECIRC_HOLD_MS)
            sendDirection(value)
            return
        }
        val now = clock()
        val quick = now - dirLastTouch < DIR_SETTLE_MS
        dirLastTouch = now
        dirPending?.let { dirHandler.removeCallbacks(it) }; dirPending = null
        if (!quick) { CarHoldStore.holdDir = chosen(value, CarHoldStore.RECIRC_HOLD_MS); sendDirection(value); return }
        CarHoldStore.holdDir = chosen(value, DIR_SETTLE_MS + CarHoldStore.RECIRC_HOLD_MS)
        val r = Runnable { dirPending = null; CarHoldStore.holdDir = chosen(value, CarHoldStore.RECIRC_HOLD_MS); sendDirection(value) }
        dirPending = r
        dirHandler.postDelayed(r, DIR_SETTLE_MS)
    }

    /** A direction still waiting is dropped, unsent, by what makes it wrong: AUTO set or left, power, front defrost. */
    private fun dropPendingDirection(why: String?) {
        val r = dirPending ?: return
        dirHandler.removeCallbacks(r); dirPending = null
        if (why != null) { CarHoldStore.holdDir = null; Log.i(TAG, "direction waiting dropped: $why") }
    }

    private fun sendDirection(value: Int) {
        testDirectionSent?.invoke(value)
        if (useLegacy()) legacy("direction=$value") { LegacyCar.direction(value) }
        else command("direction=$value") { it.setFanDirection(value) }
    }

    fun resetDirectionForTest() {
        dirPending?.let { dirHandler.removeCallbacks(it) }
        dirPending = null
        dirLastTouch = Long.MIN_VALUE / 2
    }

    companion object {
        private const val TAG = "Car"
        /** Fan restored when leaving AUTO when no manual setting was kept yet. */
        private const val DEFAULT_FAN = 4
        /** Between the touches on the air direction that make one choice, and from the last one to its command. */
        const val DIR_SETTLE_MS = 1000L
    }
}
