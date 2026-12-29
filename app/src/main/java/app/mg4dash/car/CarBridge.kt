package app.mg4dash.car

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import app.mg4dash.BuildConfig
import app.mg4dash.system.Firmware
import app.mg4dash.system.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Vehicle access through the "carapi" route of the A9 family (SWI69):
 * CarAdapterService (com.saicmotor.caradapter) → queryClient(code) → one binder per domain.
 *
 * States are read by polling rather than callbacks: less AIDL code
 * to maintain, and recovery is automatic if a SAIC service restarts.
 * Climate commands follow choice 2A: one toggle per press, the display follows the reading.
 * Driving settings (drive mode, regeneration, Custom mode, driving aids) go through [DriveSettings].
 */
object CarBridge {
    private const val TAG = "Car"
    /** Optional UI recovery hook wired by `LauncherApp.startAll()` to keep `car/` decoupled from `ui.Fullscreen`. */
    @Volatile var fullscreenRecovery: FullscreenRecovery? = null
    private const val ADAPTER_PKG = "com.saicmotor.caradapter"
    private const val ADAPTER_ACTION = "com.saicmotor.caradapter.CarAdapterService"
    private const val CODE_GENERAL = 1
    private const val CODE_EV = 4
    private const val CODE_HVAC = 7
    private const val CODE_VS = 8
    private const val CODE_AUDIO = 10
    private const val CODE_TBOX = 16

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = StateCell(VehicleState())
    val state: StateFlow<VehicleState> = _state.state

    /** The clocks: the wall's (set by GPS or the network, it jumps) and the monotonic one. Tests replace them. */
    @androidx.annotation.VisibleForTesting internal var wallClock: () -> Long = { System.currentTimeMillis() }
    @androidx.annotation.VisibleForTesting internal var monoClock: () -> Long = { android.os.SystemClock.elapsedRealtime() }
    /** The time the holds and pending choices are measured with. */
    private fun clock(): Long = monoClock()

    /** Tests: the climate's absolute commands (label, target), in place of the car's. */
    @androidx.annotation.VisibleForTesting internal var cycleSink: ((String, Int) -> Unit)? = null
    /** Tests: a driving setting's debounced command (its group, the action), in place of the scheduling. */
    @androidx.annotation.VisibleForTesting internal var driveSink: ((String, () -> Boolean) -> Unit)? = null

    /** Tests: the state as read from the car. */
    @androidx.annotation.VisibleForTesting internal fun testState(f: (VehicleState) -> VehicleState) { _state.write(f) }

    // Profile confirmation must read telemetry, before optimistic values and display holds are applied.
    internal data class Reading(val state: VehicleState, val time: Long = android.os.SystemClock.uptimeMillis())
    @Volatile internal var observedDriving: Reading? = null
        private set
    @Volatile internal var observedClimate: Reading? = null
        private set
    @Volatile internal var observedHeating: Reading? = null
        private set

    @Volatile private var adapter: AdapterService? = null
    @Volatile private var hvac: HvacService? = null
    @Volatile private var ev: EvService? = null
    @Volatile private var vs: VehicleSettingService? = null
    @Volatile private var vsBinder: IBinder? = null
    @Volatile private var general: GeneralService? = null
    @Volatile private var bound = false

    private var appContext: Context? = null
    @Volatile private var fastPoll = true

    fun start(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        OnePedalConfig.choice = app.mg4dash.system.Prefs(context).onePedalChoice
        if (BuildConfig.MOCK) {
            MockCar.start(scope, _state)
            return
        }
        // Firmware A9 (SWI69/131/132) : service caradapter. Ancien SDK (SWI68/165/133) : gestionnaires
        // the stock launcher's SAIC. Unknown firmware: try both.
        if (Firmware.family != Firmware.Family.LEGACY) bind()
        if (Firmware.family != Firmware.Family.A9) LegacyCar.init(context)
        DriveSettings.init(context)
        DriveSettings.a9Binder = { vsBinder }
        Log.i(TAG, "firmware ${Firmware.version} (${Firmware.gen}, family ${Firmware.family})")
        scope.launch { pollLoop() }
        watchSaicClimate(context.applicationContext)
        watchClimateWindow(context.applicationContext)
        trackManualClimate(context.applicationContext)
    }

    /** Charge and V2L start / stop available (EV service of the A9 route). */
    val chargeControl: Boolean get() = BuildConfig.MOCK || ev != null || LegacyCar.chargingReady || chargeProperty()

    /** Fallback: the CHRG_CTRL property (tested on SWI69). No answer in time (#193 review): the last answer kept. */
    @Volatile private var chargePropertySeen = false
    internal fun chargeProperty(): Boolean {
        val v = CarProps.readIntArea(CHRG_CTRL, 0x1000000)
        if (v == null && CarProps.unanswered(CHRG_CTRL)) return chargePropertySeen
        return (v != null).also { chargePropertySeen = it }
    }

    /** The ESC reads went unanswered in time (#193 review): its state unknown, not "on". */
    fun escUnanswered(): Boolean = CarProps.unanswered(VEHICLE_ESP) || CarProps.unanswered(TCS_OPNG_MD)

    private const val CHRG_CTRL = 0x2140f412          // 1 = start, 2 = stop charging (tested on 2026-10-18)
    private const val ELEC_CLCK_CTRL = 0x2140f413     // gun: 1 = locked, 2 = free
    private const val VEHICLE_LOCK = 289421312        // 0x11403800: doors; write 1 = lock, 2 = unlock

    /** Charge gun locked? null if the car does not say. */
    fun chargeLockLocked(): Boolean? = CarProps.readIntArea(ELEC_CLCK_CTRL, 0x1000000)?.let { if (it == 1) true else if (it == 2 || it == 0) false else null }

    /** Locks / unlocks the gun: EV service (A9), otherwise the property directly. */
    fun toggleChargeLock() = setChargeLock(chargeLockLocked() != true)

    /** Locks ([lock]) or frees the gun, whatever is read now (shortcuts menu: from the state shown). */
    fun setChargeLock(lock: Boolean) {
        val target = if (lock) 1 else 2
        if (BuildConfig.MOCK) return
        scope.launch {
            val e = ev
            if (e != null) try { e.elecClckCtrl(target); Log.i(TAG, "charge gun ← $target (EV service)") } catch (ex: Exception) { Log.w(TAG, "charge gun: ${ex.message}") }
            else CarProps.setIntArea(ELEC_CLCK_CTRL, 0x1000000, target, "charge gun")
        }
    }

    private const val POWER_MODE = 557897487   // 0x2140d70f: 2 = switch off (stock SystemUI, CarComfortableController)

    /** Switches the car off after fresh vehicle reads. Call off the main thread. */
    fun powerOffCar(): Boolean {
        val speed = readSpeed()
        val parked = if (BuildConfig.MOCK) true else ReadyState.inPark()
        if (!canPowerOff(parked, speed)) {
            Log.w(TAG, "power off refused, park=$parked speed=$speed")
            return false
        }
        if (BuildConfig.MOCK) return true
        return CarProps.setIntArea(POWER_MODE, 0, 2, "car power off")
    }

    internal fun canPowerOff(parked: Boolean?, speed: Float?): Boolean =
        parked == true && speed != null && speed in 0f..1f

    /** Locks the doors (does nothing if they already are). */
    fun lockDoors(): Boolean {
        if (doorsLocked() == true) return true
        if (BuildConfig.MOCK) return true
        return CarProps.setIntArea(VEHICLE_LOCK, 0x1000000, 1, "doors: lock")
    }

    /**
     * Turns the climate on or off: an absolute target, read and reached on the car (cycleTo), never derived from what
     * is shown (unread or stale, a toggle could turn it on when off was asked).
     */
    fun setHvac(on: Boolean) { showAtOnce(Toggle.POWER, on); power(on) }

    /** The legacy power command is skipped only when [read] is already [on] (unread: sent). */
    internal fun legacyPowerSkip(read: Boolean?, on: Boolean) = read == on

    /** Doors locked? (stock SystemUI: 0 = open, 1 to 4 = locked). */
    fun doorsLocked(): Boolean? = lockedFrom(CarProps.readIntArea(VEHICLE_LOCK, 0x1000000))

    /** The lock property read: 1 to 4 locked, 0 unlocked, anything else unknown. */
    internal fun lockedFrom(raw: Int?): Boolean? = raw?.let { if (it in 1..4) true else if (it == 0) false else null }

    /** The value written to lock (1) or unlock (2). */
    internal fun lockValue(lock: Boolean) = if (lock) 1 else 2

    /** Locks ([lock]) or unlocks the doors, whatever is read now (shortcuts menu: from the state shown). */
    fun setDoors(lock: Boolean): Boolean {
        if (BuildConfig.MOCK) return true
        return CarProps.setIntArea(VEHICLE_LOCK, 0x1000000, lockValue(lock), if (lock) "doors: lock" else "doors: unlock")
    }

    /** Services that answer, for the Compatibility screen. */
    fun probe(): List<Pair<String, String>> = listOf(
        "caradapter" to if (adapter != null) "ok" else "absent",
        "hvac (7)" to if (hvac != null) "ok" else "absent",
        "ev (4)" to if (ev != null) "ok" else "absent",
        "vehiclesetting (8)" to if (vs != null) "ok" else "absent",
        "general (1)" to if (general != null) "ok" else "absent",
        "AirConditionManager" to LegacyCar.probe(),
        "VehicleChargingManager" to LegacyCar.probeCharging(),
    )

    /**
     * The car's speed read now, outside the polling cycle (the alerter, four times a second: the cycle rereads it
     * every 3 s only, with the energy): the general service's, else PERF_VEHICLE_SPEED. The state gets it too.
     */
    fun readSpeed(): Float? {
        if (BuildConfig.MOCK) return _state.value.speedKmh
        val v = general?.let { g -> safe { g.latestSpeed } }
            ?: (CarProps.readFloatArea(0x11600207, 0x1000000) ?: CarProps.readFloatArea(0x11600207, 0))
                ?.takeIf { !it.isNaN() }?.let { Math.abs(it) }?.takeIf { it < 300f }
        if (v != null && v != _state.value.speedKmh) _state.write { it.copy(speedKmh = v) }
        return v
    }

    /** Slows polling when home is not visible. */
    fun setForeground(foreground: Boolean) {
        fastPoll = foreground
    }

    private fun bind() {
        val ctx = appContext ?: return
        if (bound) return
        val intent = Intent(ADAPTER_ACTION).setPackage(ADAPTER_PKG)
        try {
            bound = ctx.bindService(intent, conn, Context.BIND_AUTO_CREATE)
            Log.i(TAG, "bindService CarAdapter → $bound")
        } catch (e: Exception) {
            Log.w(TAG, "bindService CarAdapter failed: ${e.message}")
        }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            adapter = binder?.let { AdapterService(it) }
            Log.i(TAG, "CarAdapter connected")
            scope.launch { resolveClients() }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.w(TAG, "CarAdapter disconnected")
            adapter = null; hvac = null; ev = null; vs = null; general = null
            _state.write { it.copy(connected = false) }
        }
    }

    private var tboxService: TboxService? = null

    /** T-box (connection icons); null on old firmwares. Call off the main thread. */
    fun tbox(): TboxService? {
        if (tboxService?.alive != true) tboxService = query(CODE_TBOX)?.let { TboxService(it) }
        return tboxService
    }

    private var audioService: AudioService? = null

    /** Sound service (Sound page); requested on first use. Call off the main thread. */
    fun audio(): AudioService? {
        if (Firmware.family == Firmware.Family.LEGACY) return appContext?.let { LegacySound.service(it) }
        if (audioService?.alive != true) audioService = query(CODE_AUDIO)?.let { AudioService(it) }
        return audioService
    }

    /** Binder of the car state service (queryClient 0xb: gear, READY), for [ReadyState]. Off the main thread. */
    internal fun carStateBinder(): IBinder? = query(0xb)

    /** The "*" functions (same service and codes on SWI69 and SWI173, the whole A9 family). */
    internal fun ipkStar(): IpkStarService? = if (Firmware.family == Firmware.Family.A9)
        query(5)?.takeIf { it.interfaceDescriptor == "com.saicmotor.carapi.ipk.ICarIpkService" }?.let(::IpkStarService) else null

    private fun query(code: Int): IBinder? = try {
        adapter?.queryClient(code)
    } catch (e: Exception) {
        Log.w(TAG, "queryClient($code): ${e.message}"); null
    }

    private fun resolveClients() {
        if (hvac?.alive != true) hvac = query(CODE_HVAC)?.let { HvacService(it) }
        if (ev?.alive != true) ev = query(CODE_EV)?.let { EvService(it) }
        if (vs?.alive != true) { vsBinder = query(CODE_VS); vs = vsBinder?.let { VehicleSettingService(it) } }
        if (general?.alive != true) {
            general = query(CODE_GENERAL)?.let { GeneralService(it) }
            // At startup, screen back on only if MG4Dash itself had turned it off then was relaunched (nothing else turns
            // it on). Never otherwise (#203): the head unit also wakes with the car locked, screen off, and an
            // unconditional "on" lit the screen of a locked car.
            if (general != null && !displayChecked) { displayChecked = true; if (restoreDisplayAtStart(rangePrefs())) setDisplay(true) }
        }
    }

    private suspend fun pollLoop() {
        var tick = 0L
        while (scope.isActive) {
            try {
                if (adapter == null) {
                    if (tick % 5 == 0L && Firmware.family != Firmware.Family.LEGACY) bind()
                } else if (tick % 5 == 0L) {
                    resolveClients()
                }
                refreshHvac()
                refreshHeating()
                if (!BuildConfig.MOCK) refreshChargeCable()
                if (tick % 3 == 0L) refreshEnergy()
                // Every firmware, old SDK included (no HVAC service there: SWI68/133/165/181 are the 64s and 77s)
                detectBatteryByVoltage()
                detectOnePedal()
                detectTowing()
            } catch (e: Exception) {
                Log.w(TAG, "poll: ${e.message}")
            }
            tick++
            delay(if (fastPoll) 1000L else 5000L)
        }
    }

    private inline fun <T> safe(block: () -> T): T? = try { block() } catch (_: Exception) { null }

    // Value just set: the car takes a moment to apply it, and the reread (every
    // second) showed the old value again in the meantime ("the value hesitates", issue #6). Keep
    // the display on the new value until the car confirms it, 3 s at most.
    @Volatile private var holdTemp: Chosen<Float>? = null
    @Volatile private var holdFan: Chosen<Int>? = null
    private const val HOLD_MS = 3000L

    /**
     * The time the car has to answer (the owner, 22/12): what it reads before is not looked at, the old value may come
     * back for a moment between two readings of the new one.
     */
    internal const val ANSWER_MS = 1_000L

    /** A value just chosen by the driver, at [at]: shown at once and until the car reads it, [ANSWER_MS] at least and [forMs] at most. */
    internal class Chosen<T>(private val value: T, private val at: Long, private val forMs: Long) {
        /** What to show at [now], the car reading [read]; true if still held. */
        fun shown(read: T?, now: Long): Pair<T?, Boolean> = when {
            now < at + ANSWER_MS -> value to true
            read == value || now > at + forMs -> read to false
            else -> value to true
        }
    }
    private fun <T> chosen(value: T, forMs: Long) = Chosen(value, clock(), forMs)

    private fun held(s: VehicleState): VehicleState {
        val now = clock()
        var r = s
        // One chosen meanwhile is never dropped with the older one
        holdTemp?.let { h -> h.shown(s.driverTemp, now).let { (v, keep) -> if (!keep && holdTemp === h) holdTemp = null; r = r.copy(driverTemp = v) } }
        // Limits test running (#107): the driver's set point and climate off stay on screen, the card says so
        probeShown?.let { r = r.copy(driverTemp = it, hvacOn = false) }
        r = r.copy(calibrating = probing)
        holdFan?.let { h -> h.shown(s.fanSpeed, now).let { (v, keep) -> if (!keep && holdFan === h) holdFan = null; r = r.copy(fanSpeed = v) } }
        holdRecirc?.let { h -> h.shown(s.recirc, now).let { (v, keep) -> if (!keep && holdRecirc === h) holdRecirc = null; r = r.copy(recirc = v) } }
        holdDir?.let { h -> h.shown(s.fanDirection, now).let { (v, keep) -> if (!keep && holdDir === h) holdDir = null; r = r.copy(fanDirection = v) } }
        for ((f, h) in holds) h.shown(f.get(s), now).let { (v, keep) -> if (!keep) holds.remove(f, h); r = f.set(r, v) }
        return r
    }

    /**
     * Climate on / off buttons shown at once when touched (#34), held until the car reads the same ([Chosen]) or for
     * [RECIRC_HOLD_MS], then the car's state again (back if it refused). A second quick touch starts from the display.
     */
    internal enum class Toggle(val get: (VehicleState) -> Boolean?, val set: (VehicleState, Boolean?) -> VehicleState) {
        POWER({ it.hvacOn }, { s, v -> s.copy(hvacOn = v) }),
        AC({ it.acOn }, { s, v -> s.copy(acOn = v) }),
        AUTO({ it.autoOn }, { s, v -> s.copy(autoOn = v) }),
        ECO({ it.ecoOn }, { s, v -> s.copy(ecoOn = v) }),
        DEFROST_FRONT({ it.defrostFront }, { s, v -> s.copy(defrostFront = v) }),
        DEFROST_REAR({ it.defrostRear }, { s, v -> s.copy(defrostRear = v) }),
    }
    private val holds = java.util.concurrent.ConcurrentHashMap<Toggle, Chosen<Boolean>>()
    @Volatile private var holdDir: Chosen<Int>? = null

    /** [t] shown as [on] at once and held (BuildConfig.MOCK applies it for real in MockCar). */
    private fun showAtOnce(t: Toggle, on: Boolean) {
        if (BuildConfig.MOCK) return
        holds[t] = chosen(on, RECIRC_HOLD_MS)
        _state.write { t.set(it, on) }
    }

    /** The recirculation mode chosen (#34): shown at once, until the car reads it or for [RECIRC_HOLD_MS]. */
    @Volatile private var holdRecirc: Chosen<Int>? = null
    private const val RECIRC_HOLD_MS = 4000L

    /** Recirculation: the next mode after [shown] (outside 1 → recirculated 0 → auto 2 → outside). */
    internal fun nextRecirc(shown: Int?): Int = when (shown) { 1 -> 0; 0 -> 2; else -> 1 }

    // ── Heated seats and steering wheel (climate properties, area 0x75, found by MG4Control) ──
    private const val SEAT_HEAT_L = 0x15402513
    private const val SEAT_HEAT_R = 0x15402514
    private const val WHEEL_HEAT = 0x1540253a
    private const val HEAT_AREA = 0x75
    @Volatile private var heatHoldUntil = 0L

    private fun refreshHeating() {
        if (BuildConfig.MOCK || clock() < heatHoldUntil) return
        val reading = _state.begin()
        val s = reading.before
        val l = CarProps.readIntArea(SEAT_HEAT_L, HEAT_AREA)?.takeIf { it in 0..3 }
        val r = CarProps.readIntArea(SEAT_HEAT_R, HEAT_AREA)?.takeIf { it in 0..3 }
        val w = CarProps.readIntArea(WHEEL_HEAT, HEAT_AREA)?.takeIf { it >= 0 }?.let { if (it > 0) 1 else 0 }
        val read = s.copy(seatHeatL = l, seatHeatR = r, wheelHeat = w)
        observedHeating = Reading(read)
        // A tap of the driver after the hold was checked: kept (B4)
        if (read != s && clock() >= heatHoldUntil) _state.commit(reading, read)
        // A failed read (startup, car asleep) must no longer make the buttons disappear (#19)
        if (l != null) appContext?.let { c ->
            val sp = app.mg4dash.system.Prefs(c).raw
            if (!sp.getBoolean("heat_seen", false)) sp.edit().putBoolean("heat_seen", true).apply()
        }
    }

    /**
     * Heated seat: the car only knows a "step" (value 1) that goes DOWN
     * (off → 3 → 2 → 1 → off, established on a vehicle by MG4Control). Display ahead of time, then reread.
     */
    fun stepSeatHeat(left: Boolean) {
        // The hold first: a reading under way then leaves the tap alone (B4)
        heatHoldUntil = clock() + 2_500
        _state.write { st ->
            val next = (((if (left) st.seatHeatL else st.seatHeatR) ?: 0) + 3) % 4
            if (left) st.copy(seatHeatL = next) else st.copy(seatHeatR = next)
        }
        if (BuildConfig.MOCK) return
        scope.launch(profileJob.get() ?: kotlin.coroutines.EmptyCoroutineContext) {
            CarProps.setIntArea(if (left) SEAT_HEAT_L else SEAT_HEAT_R, HEAT_AREA, 1, "heated seat ${if (left) "L" else "R"}")
            delay(2_600); refreshHeating()
        }
    }

    /** Heated steering wheel: a toggle (value 1), like the stock button. */
    fun toggleWheelHeat() {
        heatHoldUntil = clock() + 2_500
        _state.write { it.copy(wheelHeat = if (it.wheelHeat == 1) 0 else 1) }
        if (BuildConfig.MOCK) return
        scope.launch(profileJob.get() ?: kotlin.coroutines.EmptyCoroutineContext) {
            CarProps.setIntArea(WHEEL_HEAT, HEAT_AREA, 1, "heated wheel")
            delay(2_600); refreshHeating()
        }
    }

    /** Seats or wheel shown: the climate blocks that hold both. */
    fun heatingShown(context: Context): Boolean = seatsShown(context) || wheelShown(context)

    fun seatsShown(context: Context): Boolean {
        val p = app.mg4dash.system.Prefs(context)
        return seatsShown(p.heatedSeats, p.batteryModel, Firmware.gen, heatExposed(p), declaredHeat(p, PREF_HEAT_SEAT))
    }

    fun wheelShown(context: Context): Boolean {
        val p = app.mg4dash.system.Prefs(context)
        return wheelShown(p.heatedSeats, p.batteryModel, Firmware.gen, heatExposed(p), declaredHeat(p, PREF_HEAT_WHEEL))
    }

    /** What the home screen was built with: 1 seats, 2 wheel (a change rebuilds it). */
    fun heatingKey(context: Context): Int = (if (seatsShown(context)) 1 else 0) + (if (wheelShown(context)) 2 else 0)

    private fun heatExposed(p: app.mg4dash.system.Prefs) = _state.value.seatHeatL != null || p.raw.getBoolean("heat_seen", false)
    private fun declaredHeat(p: app.mg4dash.system.Prefs, key: String) = p.raw.getInt(key, -1).takeIf { it >= 0 }

    /**
     * Firmwares whose equipment is taken from what the car declares, with the stock climate's own rules (SAIC
     * HVAC_eh32 t11_eh32/HvacMainFragment.handleConfigView, the values from CarAdapter's fetchSeatHeatConfigData /
     * fetchSteeringWheelHeatConfigData, bytes 0x21704202 and 0x21704211; all three in its car models' list).
     * Not SWI173 (its wheel unsure), not the old SDK, not UNKNOWN: the battery rule there.
     */
    internal val DECLARED_HEAT_FIRMWARES = setOf(Firmware.Gen.SWI69, Firmware.Gen.SWI131, Firmware.Gen.SWI132)
    internal const val PREF_HEAT_SEAT = "heat_cfg_seat"
    internal const val PREF_HEAT_WHEEL = "heat_cfg_wheel"

    /** Seats: the stock climate hides them on 2 (0xff unreadable byte, taken as 2 by CarAdapter). */
    internal fun seatsShown(setting: Int, batteryModel: Int, gen: Firmware.Gen?, exposed: Boolean, declared: Int?): Boolean = when {
        setting == 1 -> true
        setting == 2 -> false
        gen in DECLARED_HEAT_FIRMWARES && declared != null -> (declared and 0xff) !in setOf(2, 0xff)
        else -> heatingShown(0, batteryModel, gen, exposed)
    }

    /** Wheel: the stock climate shows it on 0 only. */
    internal fun wheelShown(setting: Int, batteryModel: Int, gen: Firmware.Gen?, exposed: Boolean, declared: Int?): Boolean = when {
        setting == 1 -> true
        setting == 2 -> false
        gen in DECLARED_HEAT_FIRMWARES && declared != null -> declared == 0
        else -> heatingShown(0, batteryModel, gen, exposed)
    }

    /**
     * One declared value made sure of: CarAdapter reads the calibration once, when it starts, and keeps its defaults
     * (seats 0 = "fitted", wheel 1) if that read failed (CarInfoDataStore l. 29 / 56, requestInfo l. 114). A value is
     * kept only when the service and the raw byte agree, twice, [STABLE_MS] apart; [MAX_TRIES] readings at most
     * per process, then the kept value (or the battery rule) stays.
     */
    internal class DeclaredProbe(private val name: String, private val what: String = "heating declared") {
        private var candidate: Int? = null
        private var candidateAt = 0L
        private var lastTry = Long.MIN_VALUE / 2
        var tries = 0; private set
        var done = false; private set

        /** True when a reading is due at [now] (not before [STABLE_MS] after the last one). */
        fun due(now: Long) = !done && tries < MAX_TRIES && now - lastTry >= STABLE_MS

        /** One reading: [service] from the configuration service, [raw] the byte already turned into its value. The value made sure of, or null. */
        fun step(now: Long, service: Int?, raw: Int?): Int? {
            lastTry = now; tries++
            val agreed = if (service != null && service == raw) service else null
            Log.i(TAG, "$what $name: try $tries at ${now / 1000} s since boot, service $service, byte $raw")
            if (agreed == null) { candidate = null; if (tries >= MAX_TRIES) done = true; return null }
            if (candidate == agreed && now - candidateAt >= STABLE_MS) { done = true; return agreed }
            if (candidate != agreed) { candidate = agreed; candidateAt = now }
            if (tries >= MAX_TRIES) done = true
            return null
        }

        companion object {
            const val STABLE_MS = 20_000L
            const val MAX_TRIES = 6
        }
    }

    /** The seats' byte 0x21704202 as the service gives it (0xff, unreadable, is 2: CarAdapter fetchSeatHeatConfigData). */
    internal fun seatFromByte(b: Int?): Int? = b?.let { val v = it and 0xff; if (v == 0xff) 2 else v }
    /**
     * The wheel's byte 0x21704211 (CAL_AUDIO in the SDK, read for the wheel by CarAdapter fetchSteeringWheelHeatConfigData
     * l. 887-898: the first byte as it is, signed, so 0xff gives -1; an empty array or an error leaves its default 1).
     * Kept from 0 to 255 here, the service's value too ([wheelFromService]): a stable 0xff is kept and hides the wheel.
     */
    internal fun wheelFromByte(b: Int?): Int? = b?.and(0xff)
    internal fun wheelFromService(v: Int?): Int? = v?.and(0xff)

    private val ldwProbe = DeclaredProbe("LDW byte", "lane config")
    private val modelProbe = DeclaredProbe("car model", "lane config")

    internal fun lanePrefs() = if (BuildConfig.MOCK) null else appContext?.let { app.mg4dash.system.Prefs(it).raw }

    /**
     * The lane keeping configuration as the stock settings app reads it ([LaneModes]): the LDW byte from the service and
     * from the property agreeing, the car model stable; kept (written only when it changes), an earlier session's kept.
     */
    private fun detectLaneConfig() {
        if (BuildConfig.MOCK || Firmware.gen !in DECLARED_HEAT_FIRMWARES) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!ldwProbe.due(now) && !modelProbe.due(now)) return
        val ctx = appContext ?: return
        if (app.mg4dash.system.Maintenance.blocks(ctx, "LaneConfig")) return
        val cfg = try { adapter?.queryClient(2)?.let { ConfigService(it) } } catch (_: Exception) { null }
        val sp = app.mg4dash.system.Prefs(ctx).raw
        fun keep(key: String, v: Int) {
            if (sp.getInt(key, -1) != v) {
                sp.edit().putInt(key, v).apply()
                Log.i(TAG, "lane config kept: $key = $v, modes ${LaneModes.load(sp).joinToString()}")
            }
        }
        if (ldwProbe.due(now)) {
            val service = try { cfg?.adasLdwConfig?.and(0xff) } catch (_: Exception) { null }
            val byte = CarProps.readBytesArea(0x21704204, 0x1000000)?.firstOrNull()?.toInt()?.and(0xff)
            ldwProbe.step(now, service, byte)?.let { keep(LaneModes.PREF_LDW, it) }
        }
        if (modelProbe.due(now)) {
            val model = try { cfg?.carModelConfig } catch (_: Exception) { null }
            modelProbe.step(now, model, model)?.let { keep(LaneModes.PREF_MODEL, it) }
        }
    }

    private val onePedalProbe = DeclaredProbe("byte", "one pedal config")

    /** One-pedal driving fitted ([OnePedalConfig]): the byte stable over [DeclaredProbe.STABLE_MS], kept. All firmwares. */
    private fun detectOnePedal() {
        if (BuildConfig.MOCK) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!onePedalProbe.due(now)) return
        val ctx = appContext ?: return
        if (app.mg4dash.system.Maintenance.blocks(ctx, "OnePedalConfig")) return
        val byte = OnePedalConfig.fromBytes(CarProps.readBytes(OnePedalConfig.ID))
        onePedalProbe.step(now, byte, byte)?.let { v ->
            val sp = app.mg4dash.system.Prefs(ctx).raw
            if (sp.getInt(OnePedalConfig.PREF, -1) != v) { sp.edit().putInt(OnePedalConfig.PREF, v).apply(); Log.i(TAG, "one pedal config kept: $v") }
            OnePedalConfig.kept(v)
        }
    }

    private val towingProbe = DeclaredProbe("byte", "towing config")

    /**
     * Towing mode offered ([TowingMode], parking sensors fitted): the byte stable over [DeclaredProbe.STABLE_MS], kept.
     * Not on the older firmwares (LEGACY): SWI68 R46 reads 255 there, which would hide the tile, while towing mode goes
     * through the switch (setTowingModeSwitch, #214); the tile stays offered.
     */
    private fun detectTowing() {
        if (BuildConfig.MOCK || !towingDetected(TowingMode.legacy())) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!towingProbe.due(now)) return
        val ctx = appContext ?: return
        if (app.mg4dash.system.Maintenance.blocks(ctx, "TowingMode")) return
        val byte = TowingMode.fromBytes(CarProps.readBytes(TowingMode.CONFIG))
        towingProbe.step(now, byte, byte)?.let { v ->
            val sp = app.mg4dash.system.Prefs(ctx).raw
            if (sp.getInt(TowingMode.PREF, -1) != v) { sp.edit().putInt(TowingMode.PREF, v).apply(); Log.i(TAG, "towing config kept: $v") }
            TowingMode.kept(v)
        }
    }

    /** Whether the towing byte is read and kept on this firmware family: not on LEGACY ([detectTowing]). */
    internal fun towingDetected(legacy: Boolean): Boolean = !legacy

    /** For the compatibility report: the towing (PDC) byte now and kept, the RDA byte, PDC and RDA readings. */
    fun towingText(): String {
        fun bytes(id: Int) = (try { CarProps.readBytes(id)?.joinToString(",") { (it.toInt() and 0xff).toString() } } catch (_: Exception) { null }) ?: "—"
        return "byte ${bytes(TowingMode.CONFIG)}, kept ${TowingMode.value() ?: "—"}, rda byte ${bytes(TowingMode.RDA_CONFIG)}, " +
            "pdc ${CarProps.getInt(TowingMode.PDC) ?: "—"}, rda ${CarProps.getInt(TowingMode.RDA) ?: "—"}" +
            (if (TowingMode.legacy()) ", switch ${LegacyCar.towingSwitch() ?: "—"}" else "")
    }

    /** For the compatibility report: the one-pedal byte now and kept, and whether it is offered. */
    fun onePedalText(): String {
        val now = try { CarProps.readBytes(OnePedalConfig.ID)?.joinToString(",") { (it.toInt() and 0xff).toString() } } catch (_: Exception) { null }
        val choice = when (OnePedalConfig.choice) { 1 -> "shown"; 2 -> "hidden"; else -> "auto" }
        return "byte ${now ?: "—"}, kept ${OnePedalConfig.value() ?: "—"}, choice $choice, offered ${OnePedalConfig.offered()}"
    }

    /** For the compatibility report: the lane keeping configuration kept and the modes offered. */
    fun laneModesText(): String {
        val p = lanePrefs()
        fun kept(key: String) = p?.getInt(key, -1)?.takeIf { it >= 0 }?.toString() ?: "—"
        return "LDW byte ${kept(LaneModes.PREF_LDW)}, model ${kept(LaneModes.PREF_MODEL)}, modes ${LaneModes.current().joinToString(",")}"
    }

    private val seatProbe = DeclaredProbe("seats")
    private val wheelProbe = DeclaredProbe("wheel")

    /** The equipment the car declares, made sure of over the existing refreshes, kept (written only when it changes). */
    private fun detectHeatEquipment() {
        if (BuildConfig.MOCK || Firmware.gen !in DECLARED_HEAT_FIRMWARES) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!seatProbe.due(now) && !wheelProbe.due(now)) return
        val ctx = appContext ?: return
        if (app.mg4dash.system.Maintenance.blocks(ctx, "HeatEquipment")) return
        val (seatSvc, wheelSvc) = heatingConfig()
        fun byte(id: Int) = CarProps.readBytesArea(id, 0x1000000)?.firstOrNull()?.toInt()
        val sp = app.mg4dash.system.Prefs(ctx).raw
        fun keep(key: String, v: Int) {
            if (sp.getInt(key, -1) != v) { sp.edit().putInt(key, v).apply(); Log.i(TAG, "heating declared kept: $key = $v") }
        }
        if (seatProbe.due(now)) seatProbe.step(now, seatSvc, seatFromByte(byte(0x21704202)))?.let { keep(PREF_HEAT_SEAT, it) }
        if (wheelProbe.due(now)) wheelProbe.step(now, wheelFromService(wheelSvc), wheelFromByte(byte(0x21704211)))?.let { keep(PREF_HEAT_WHEEL, it) }
    }

    /**
     * The battery told by the pack voltage at rest ([app.mg4dash.energy.BatteryByVoltage]), decided once while nothing
     * is known (no shared key, no hand choice): from the poll loop on every firmware, a reading every 20 s at most.
     */
    private fun detectBatteryByVoltage() {
        if (BuildConfig.MOCK) return
        val ctx = appContext ?: return
        voltageStep(ctx, android.os.SystemClock.elapsedRealtime()) {
            VoltageReading(CarProps.readFloatArea(0x2160f404, 0x1000000), CarProps.readFloatArea(0x2160f406, 0x1000000),
                CarProps.readFloatArea(0x2160f407, 0x1000000), CarProps.readIntArea(0x2140f409, 0x1000000),
                VehicleState.isCharging(_state.value.chargeStatus))
        }
    }

    internal data class VoltageReading(val soc: Float?, val volts: Float?, val amps: Float?, val chargeState: Int?, val charging: Boolean)

    /**
     * One step of the voltage detection at [now], [read] called only when a reading is due. Nothing left to tell
     * (key present, a hand choice): the probe is let go, so a reset later in the same run starts from a fresh one.
     */
    internal fun voltageStep(ctx: Context, now: Long, read: () -> VoltageReading) {
        if (!app.mg4dash.system.BatteryStore.mayDetect(ctx)) { voltageProbe = null; return }
        voltageProbe?.let { if (!it.due(now)) return }
        if (app.mg4dash.system.Maintenance.blocks(ctx, "BatteryByVoltage")) return
        val probe = voltageProbe ?: app.mg4dash.energy.BatteryByVoltage.Probe(app.mg4dash.system.BatteryStore.nmcSeen(ctx)).also { voltageProbe = it }
        val (soc, volts, amps, chargeState, charging) = read()
        val judged = app.mg4dash.energy.BatteryByVoltage.judge(soc, volts, amps, charging, chargeState)
        val gap = if (soc != null && volts != null) " (%+.1f V)".format(java.util.Locale.US, app.mg4dash.energy.BatteryByVoltage.gap(soc, volts)) else ""
        lastVoltageReading = "$soc % $volts V $amps A charge $chargeState = ${judged ?: "-"}$gap"
        when (val r = probe.step(now, judged)) {
            null -> return
            app.mg4dash.energy.BatteryByVoltage.NMC -> app.mg4dash.system.BatteryStore.markNmc(ctx)
            else -> app.mg4dash.system.BatteryStore.detected(ctx, r)
        }
        Log.i(TAG, "battery by voltage: ${probe.decided ?: "NMC"} kept ($lastVoltageReading, reading ${probe.readings})")
    }

    @Volatile private var voltageProbe: app.mg4dash.energy.BatteryByVoltage.Probe? = null
    @Volatile private var lastVoltageReading = "none"

    /** For the compatibility report: the shared battery, what the voltage saw, the setting. */
    fun batteryByVoltageText(context: Context): String = app.mg4dash.system.BatteryStore.reportText(context,
        voltageProbe?.readings ?: 0, lastVoltageReading, voltageProbe?.series ?: "none")

    /** For the compatibility report: the car model, the values kept, what is shown, the setting. */
    fun heatDeclaredText(context: Context): String {
        val p = app.mg4dash.system.Prefs(context)
        fun yn(b: Boolean) = if (b) "yes" else "no"
        val declared = Firmware.gen in DECLARED_HEAT_FIRMWARES
        fun kept(key: String) = (if (declared) declaredHeat(p, key) else null)?.toString() ?: "—"
        val model = try { adapter?.queryClient(2)?.let { ConfigService(it).carModelConfig } } catch (_: Exception) { null }
        val setting = when (p.heatedSeats) { 1 -> "shown"; 2 -> "hidden"; else -> "auto" }
        return "model ${model ?: "—"}; kept seat=${kept(PREF_HEAT_SEAT)} wheel=${kept(PREF_HEAT_WHEEL)}; " +
            "shown seats ${yn(seatsShown(context))} wheel ${yn(wheelShown(context))}; setting $setting"
    }

    /** Firmwares whose cars all have heated seats and wheel, whatever the battery chosen (#195: SWI165 hid them). */
    private val HEATED_FIRMWARES = setOf(app.mg4dash.system.Firmware.Gen.SWI165)

    /** [setting] 1 shown, 2 hidden, otherwise automatic; [exposed]: the car reads them (or did once). */
    internal fun heatingShown(setting: Int, batteryModel: Int, gen: app.mg4dash.system.Firmware.Gen?, exposed: Boolean): Boolean = when (setting) {
        1 -> true
        2 -> false
        else -> BuildConfig.MOCK && batteryModel != 51 || gen in HEATED_FIRMWARES || batteryModel in listOf(64, 77) && exposed
    }

    @Volatile private var tempRangeChecked = false

    /**
     * SWI69 (A9) set point range, as the stock climate app (HvacService / AppCache.isTempRange16to30CarModel): 16 to 30
     * (LO 15.5, HI 30.5) on the car models 132 (EU/UK MY24), 198 (Israel MY24), 200 (Turkey MY24) and on the model 69
     * sold in the EU / UK (nation 5, 8), Australia (24) or Israel (7); 18 to 32 (LO 17.5, HI 32.5) otherwise.
     */
    private fun detectTempRange() {
        if (tempRangeChecked || BuildConfig.MOCK) return
        tempRangeChecked = true
        val model = try { adapter?.queryClient(2)?.let { ConfigService(it).carModelConfig } } catch (_: Exception) { null }
        val nation = try {
            appContext?.getSystemService("CarConfigService")?.let { m -> m.javaClass.getMethod("getNationalCode").invoke(m) as? Int }
        } catch (_: Throwable) { null }
        // Learned from the car before (it always wins); otherwise the model and nation as the stock app, as a start;
        // otherwise 16 to 32 shown until the car's answers at a limit tell (owner's design)
        val learned = rangePrefs()?.getInt(PREF_TEMP_RANGE, 0) ?: 0
        rangeLearned = learned != 0
        val low = when (learned) { 1 -> true; 2 -> false; else -> if (START_FROM_MODEL) tempRange16to30(model, nation) else null }
        applyTempRange(low)
        Log.i(TAG, "set point range: model $model, nation $nation, learned $learned → ${rangeName(low)}")
    }

    /** Use the model and nation as a starting point (false: 16 to 32 for everyone until learned). */
    private const val START_FROM_MODEL = true
    private const val PREF_TEMP_RANGE = "a9_temp_range"   // 0 unknown, 1 16 to 30, 2 18 to 32
    @Volatile private var rangeLearned = false
    /** Last set point sent at a limit and when (to read the car's answer to it). */
    @Volatile private var edgeSent: Pair<Float, Long>? = null

    private fun rangePrefs() = appContext?.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE)
    private fun rangeName(low: Boolean?) = when (low) { true -> "16 to 30"; false -> "18 to 32"; null -> "16 to 32 until learned" }

    /** LO / HI sent for a range: 15.5 / 30.5 (16 to 30), 17.5 / 32.5 (18 to 32), 15.5 / 32.5 (16 to 32, not known yet). */
    private fun applyTempRange(low: Boolean?) {
        VehicleState.tempLo = if (low == false) 17.5f else 15.5f
        VehicleState.tempHi = if (low == true) 30.5f else 32.5f
    }

    /**
     * The car's range from what it reports (raw, before any hold) and the last value sent at a limit: true 16 to 30,
     * false 18 to 32, null nothing new. Only values that exist in one range alone count: 16 or lower (15, 15.5, 16) is
     * 16 to 30, 32 or higher (32, 32.5, 33) is 18 to 32. A value sent below 16 the car keeps at 17 or more: 18 to 32;
     * a value sent above 31 it keeps at 31 or less: 16 to 30.
     */
    internal fun learnRange(reported: Float?, sent: Float?, sentAgoMs: Long): Boolean? {
        if (reported == null || reported.isNaN() || reported <= 0f) return null
        if (reported <= 16.25f) return true
        if (reported >= 31.75f) return false
        if (sent != null && sentAgoMs in 1_500..6_000) {
            if (sent < 16.25f && reported >= 16.75f) return false
            if (sent > 31.25f && reported <= 31.25f) return true
        }
        return null
    }

    private fun learnFrom(reported: Float?) {
        if (rangeLearned || BuildConfig.MOCK) return
        val e = edgeSent
        val low = learnRange(reported, e?.first, e?.let { clock() - it.second } ?: -1) ?: return
        rangeLearned = true; edgeSent = null
        applyTempRange(low)
        val code = if (low) 1 else 2
        rangePrefs()?.let { if (it.getInt(PREF_TEMP_RANGE, 0) != code) it.edit().putInt(PREF_TEMP_RANGE, code).apply() }
        Log.i(TAG, "set point range learned: ${rangeName(low)} (car reported $reported)")
    }

    /** A set point sent: kept to read the car's answer if it is at a limit of the range not learned yet. */
    private fun sentTemp(target: Float) {
        if (!rangeLearned && (target < 16.25f || target > 31.25f)) edgeSent = target to clock()
    }

    /** The A9 car model and nation code: true for the 16-to-30 range, false for 18 to 32, null if unknown. */
    internal fun tempRange16to30(model: Int?, nation: Int?): Boolean? = when {
        model == null -> null
        model in listOf(132, 198, 200) -> true
        model == 69 -> nation?.let { it in listOf(5, 8, 24, 7) }
        else -> false
    }

    /** The climate's state read now, off the regular poll (the climate pop-up follows on and off at once, 04/12). */
    fun refreshHvacNow() {
        scope.launch { try { refreshHvac() } catch (e: Exception) { Log.w(TAG, "climate now: ${e.message}") } }
    }

    private fun refreshHvac() {
        if (hvac != null) { detectTempRange(); detectHeatEquipment(); detectLaneConfig() }
        val h = hvac ?: run {
            if (Firmware.family != Firmware.Family.A9) {
                val reading = _state.begin()
                val previous = reading.before
                val read = LegacyCar.readHvac(previous)
                if (read !== previous) observedClimate = Reading(read)
                _state.commit(reading, read) { held(it) }
                afterHvacRead(legacy = true)
            }
            return
        }
        refreshA9Hvac(h)
        afterHvacRead(legacy = false)
    }

    // ── Set point limits tested once on the car (#107, owner's design) ──────────────────────────────
    // Not deduced from the firmware: the lowest and highest set points the car really takes, each found by sending
    // values from outside inwards and reading back what the car keeps (out of its range it refuses the value, or
    // SWI69 turns it into another one). Done once, climate off and standing still; the result is kept for good and wins over everything else.

    private const val PREF_PROBE_LO = "temp_probe_lo"
    private const val PREF_PROBE_HI = "temp_probe_hi"
    private const val PREF_PROBE_PATH = "temp_probe_path"   // "legacy" or "a9": the values are in that path's units
    private const val PROBE_WAIT_MS = 1_500L
    private const val PREF_PROBE_TRIES = "temp_probe_tries2"   // 2: tries counted again with the half-degree rule
    /** A car that never gives a result is not tested at every start: three times at most. */
    private const val PROBE_MAX_TRIES = 3
    @Volatile private var probeTried = false
    @Volatile private var probing = false
    @Volatile private var probeShown: Float? = null

    /** The limits tested before on this path, or null. */
    private fun probedLimits(legacy: Boolean): Pair<Float, Float>? {
        val p = rangePrefs() ?: return null
        if (p.getString(PREF_PROBE_PATH, null) != if (legacy) "legacy" else "a9") return null
        val lo = p.getFloat(PREF_PROBE_LO, 0f); val hi = p.getFloat(PREF_PROBE_HI, 0f)
        return if (lo > 0f && hi > lo) lo to hi else null
    }

    private fun afterHvacRead(legacy: Boolean) {
        if (BuildConfig.MOCK || probing) return
        probedLimits(legacy)?.let { (lo, hi) ->
            VehicleState.tempLo = lo; VehicleState.tempHi = hi; rangeLearned = true
            return
        }
        maybeProbe(legacy)
    }

    /** Candidates from outside inwards: the first one the car keeps (within half a degree) is the limit. */
    internal fun probeCandidates(legacy: Boolean, low: Boolean): List<Float> = when {
        legacy && low -> listOf(13f, 14f, 15f, 16f, 17f)
        legacy -> listOf(35f, 34f, 33f, 32f, 31f)
        low -> listOf(14.5f, 15.5f, 16.5f, 17.5f)
        else -> listOf(33.5f, 32.5f, 31.5f, 30.5f)
    }

    /** Plausible limits: a dozen to twenty degrees apart, LO under 20 and HI over 28. */
    internal fun plausibleLimits(lo: Float, hi: Float) = lo in 12f..20f && hi in 28f..36f && hi - lo in 12f..20f

    /** The set point limits test may start: the climate off and the car standing. */
    internal fun probeMayStart(hvacOn: Boolean?, speed: Float?): Boolean = hvacOn == false && speed != null && speed <= 1f
    /** At the end of the test, the climate switched off again ([on]: as read; [driverSince]: a command of the driver's since the start, kept). */
    internal fun probeSwitchesOff(on: Boolean?, driverSince: Boolean): Boolean = on == true && !driverSince
    @Volatile private var probeStartedAt = 0L

    private fun maybeProbe(legacy: Boolean) {
        if (probeTried) return
        val s = _state.value
        val orig = s.driverTemp ?: return
        // Only with the climate off and the car standing: the set point really changes for a few seconds
        if (!probeMayStart(s.hvacOn, s.speedKmh)) return
        probeTried = true
        val prefs = rangePrefs() ?: return
        val tries = prefs.getInt(PREF_PROBE_TRIES, 0)
        if (tries >= PROBE_MAX_TRIES) return
        prefs.edit().putInt(PREF_PROBE_TRIES, tries + 1).apply()
        probing = true; probeShown = orig; probeStartedAt = android.os.SystemClock.elapsedRealtime()
        _state.write { held(it) }
        scope.launch {
            try { probe(legacy, orig) } catch (e: Exception) { Log.w(TAG, "set point limits test: ${e.message}") }
            finally { probing = false; probeShown = null; _state.write { held(it) }; refreshHvac() }
        }
    }

    /** A climate command of MG4Dash's (the driver's) since the limits test began: the test stops, the driver's setting kept. */
    private class ProbeStopped : Exception("a command of the driver's: test stopped")
    private fun driverSinceProbe() = ownCommandAt > probeStartedAt
    /** A set point of the driver's (through MG4Dash) since the test began: the car keeps it, nothing is put back. */
    private fun driverTempSinceProbe() = ownTempAt > probeStartedAt

    /**
     * After the limits test, stopped or not (review 12/12): the set point the test began from is sent back when the car
     * still reads one of the test's own values and the driver set none since, so a fan or power touch during the test
     * never leaves 15.5 or 31.5 as the set point.
     */
    internal fun restoreAfterProbe(read: Float?, testValues: Collection<Float>, driverTemp: Boolean): Boolean =
        !driverTemp && read != null && testValues.any { Math.abs(read - it) <= 0.51f }

    /**
     * After the test, stopped or done: the driver's set point written again only when the car still reads one of the
     * test's values and not already the driver's own ([orig]). At a normal end the set point is back and the climate
     * switched off: nothing more is sent, so it is not switched on again.
     */
    internal fun putBackAfterProbe(read: Float?, orig: Float, tested: Collection<Float>, driverTemp: Boolean): Boolean =
        read != null && Math.abs(read - orig) > 0.51f && restoreAfterProbe(read, tested, driverTemp)

    private suspend fun probe(legacy: Boolean, orig: Float) {
        val tested = mutableListOf<Float>()
        fun write(v: Float) {
            try { if (legacy) LegacyCar.temp(Math.round(v)) else hvac?.setDriverTemperature(v) }
            catch (e: Exception) { Log.i(TAG, "set point limits test: $v refused (${e.message})") }
        }
        fun send(v: Float) {
            if (driverSinceProbe()) throw ProbeStopped()
            tested += v
            write(v)
        }
        fun read(): Float? = if (legacy) LegacyCar.drvTempRaw()?.takeIf { it > 0 }?.toFloat()
            else safe { hvac?.driverTemperature }?.takeIf { !it.isNaN() && it > 0f }
        try { probeSteps(legacy, orig, ::send, ::write, ::read) } finally {
            // Stopped or done: the driver's set point back unless the driver chose one meanwhile
            val r = read()
            if (putBackAfterProbe(r, orig, tested, driverTempSinceProbe())) { write(orig); Log.i(TAG, "set point limits test: $orig put back (read $r)") }
        }
    }

    private suspend fun probeSteps(legacy: Boolean, orig: Float, send: (Float) -> Unit, write: (Float) -> Unit, read: () -> Float?) {
        Log.i(TAG, "set point limits test (${if (legacy) "old SDK" else "A9"}), set point $orig")
        suspend fun limit(low: Boolean): Float? {
            // From a set point in the middle, so that any change read is the car's answer
            send(22f); delay(PROBE_WAIT_MS)
            if (read() != 22f) { Log.i(TAG, "set point limits test: 22 not taken (read ${read()})"); return null }
            for (c in probeCandidates(legacy, low)) {
                send(c); delay(PROBE_WAIT_MS)
                val r = read()
                Log.i(TAG, "set point limits test: sent $c, car keeps $r")
                // Only a value the car keeps (within half a degree: SWI69 reads its LO 15.5 back as 15 and its HI
                // 30.5 as 31). Out of its range it turns it into another one (14.5 read back as 31, 33.5 as 17).
                // The value sent is the limit kept, since it is the one to send for LO / HI
                if (r != null && Math.abs(r - c) <= 0.51f) return c
            }
            return null
        }
        val lo = limit(true)
        val hi = limit(false)
        if (!driverSinceProbe()) write(orig)
        delay(PROBE_WAIT_MS)
        // A set point sent turns the climate on: off again, as before the test
        val on = if (legacy) LegacyCar.powerOn() else safe { hvac?.hvacPowerStatus }
        if (probeSwitchesOff(on, driverSince = driverSinceProbe())) {
            try { if (legacy) LegacyCar.power(false) else hvac?.switchHvacPowerStatus() } catch (e: Exception) { Log.w(TAG, "set point limits test: climate off: ${e.message}") }
            delay(PROBE_WAIT_MS)
            Log.i(TAG, "set point limits test: climate off again (read ${if (legacy) LegacyCar.powerOn() else safe { hvac?.hvacPowerStatus }})")
        }
        Log.i(TAG, "set point limits test: back to $orig (read ${read()})")
        if (lo == null || hi == null || !plausibleLimits(lo, hi)) {
            Log.i(TAG, "set point limits test: no result (LO $lo, HI $hi), range kept as it was")
            return
        }
        rangePrefs()?.edit()?.putFloat(PREF_PROBE_LO, lo)?.putFloat(PREF_PROBE_HI, hi)
            ?.putString(PREF_PROBE_PATH, if (legacy) "legacy" else "a9")?.apply()
        VehicleState.tempLo = lo; VehicleState.tempHi = hi; rangeLearned = true
        Log.i(TAG, "set point limits tested: LO $lo, HI $hi → ${VehicleState.tempFirst.toInt()} to ${VehicleState.tempLast.toInt()}, kept")
        refreshHvac()
    }

    private fun refreshA9Hvac(h: HvacService) {
        // Fan level 15 is AUTO on SWI69 too (#108's report: fan=15 while AUTO read false): shown as AUTO
        val fanRaw = safe { h.fanSpeed }
        val reading = _state.begin()
        val before = reading.before
        val read = before.copy(
            connected = true,
            hvacOn = safe { h.hvacPowerStatus },
            acOn = safe { h.acStatus },
            autoOn = if (fanRaw == LegacyCar.FAN_AUTO) true else safe { h.autoStatus },
            recirc = safe { h.airCirculationStatus }?.takeIf { it >= 0 },
            fanSpeed = fanRaw?.let { LegacyCar.validFan(it, before.fanSpeed) },
            fanDirection = safe { h.fanDirection }?.takeIf { it in 0..7 },
            driverTemp = safe { h.driverTemperature }?.takeIf { !it.isNaN() && it > 0f }.also { learnFrom(it) },
            outsideTemp = safe { h.outSideTemperature }?.takeIf { !it.isNaN() && it > -60f && it < 70f },
            defrostFront = safe { h.frontDefrostStatus },
            defrostRear = safe { h.rearDefrostStatus },
            ecoOn = safe { h.ecoStatus },
            autoAirVolume = safe { h.autoAirVolume }?.takeIf { it in 0..2 },
            defrostLinked = safe { h.defrostLinkage }?.takeIf { it in 0..1 }?.let { it == 0 },
            ecoLinked = safe { h.ecoLinkage }?.takeIf { it in 1..2 }?.let { it == 1 },
        )
        observedClimate = Reading(read)
        // Read over binder from [before]: what was written meanwhile (a tap) is kept (B4)
        _state.commit(reading, read) { held(it) }
    }

    private fun refreshChargeCable() {
        val ac = CarProps.readIntArea(CarProps.PLUG_AC, 0x1000000)
        val dc = CarProps.readIntArea(CarProps.PLUG_DC, 0x1000000)
        val plugged = when {
            ac == 2 || dc == 2 -> true
            ac == 0 && dc == 0 -> false
            else -> null
        }
        if (plugged != _state.value.chargeCableConnected) _state.write { it.copy(chargeCableConnected = plugged) }
    }

    private fun refreshEnergy() {
        val reading = _state.begin()
        val s = reading.before
        val e = ev
        val v = vs
        val g = general
        val read = s.copy(
            // Old firmwares (SWI68…): no CarAdapter, climate goes through LegacyCar. Setting
            // "connected" to false here greyed the home climate card for a moment at each reread (#47)
            connected = adapter != null || LegacyCar.ready,
            batteryPercent = e?.let { safe { it.chargePercentChange } }?.takeIf { it in 0..100 } ?: s.batteryPercent,
            rangeKm = e?.let { safe { it.currentRange } }?.takeIf { it in 0..2000 } ?: s.rangeKm,
            chargeStatus = e?.let { safe { it.chargeStatus } } ?: s.chargeStatus,
            chargeRemainMin = e?.let { safe { it.chargingRemainTime } } ?: s.chargeRemainMin,
            chargeCtrl = e?.let { safe { it.chargeCtrlStatus } } ?: s.chargeCtrl,
            dischargeCtrl = e?.let { safe { it.disChargeCtrl } } ?: s.dischargeCtrl,
            dischargeRemainMin = e?.let { safe { it.disChargingRemainTime } } ?: s.dischargeRemainMin,
            // A choice waiting for the car is kept (no flicker back to the old value)
            enduranceMode = if (pending.containsKey("enduranceMode")) s.enduranceMode else v?.let { safe { it.enduranceMode } } ?: s.enduranceMode,
            speedLimitSound = v?.let { safe { it.speedLimitSoundMode } } ?: s.speedLimitSound,
            odometerKm = odometer(g?.let { safe { it.totalMileage } }, s.odometerKm),
            speedKmh = g?.let { safe { it.latestSpeed } } ?: s.speedKmh,
        )
        _state.commit(reading, read)
        // Tenth of % (BMS): read separately, on all access routes
        if (!BuildConfig.MOCK) {
            val precise = (CarProps.getFloat(0x2160f404) ?: CarProps.readFloatArea(0x2160f404, 0x1000000))?.takeIf { it in 0.1f..100f }
            if (precise != _state.value.socPrecise) _state.write { it.copy(socPrecise = precise) }
        }
        if (e == null || v == null || g == null) refreshFromProps()
        if (e == null && Firmware.family != Firmware.Family.A9) readInto(LegacyCar::readCharging)
        if (v == null && Firmware.family == Firmware.Family.LEGACY) readInto(LegacyCar::readDriving)
        if (!BuildConfig.MOCK) refreshDrive()
    }

    /**
     * Fallback common to all firmwares: CarPropertyManager measurements, same identifiers on
     * SWI133 (found by MG4Control) and SWI69. Only fills in what the services did not give.
     */
    private fun refreshFromProps() {
        val reading = _state.begin()
        val s = reading.before
        val area = 0x1000000
        fun i(id: Int) = CarProps.readIntArea(id, area)
        fun f(id: Int) = CarProps.readFloatArea(id, area)?.takeIf { it.isFinite() && it != 82.3f && it != 511.5f }
        val soc = f(0x2160f404)?.takeIf { it in 0f..100f }?.let { Math.round(it) }
        val range = i(0x2140f41c)?.takeIf { it in 1..1500 }
        // BMS charge state: same scale as the EV service (10 = fast charge, found on SWI133 while
        // DC charging, issue #13); 0 with the cable plugged = connected without charging.
        val raw = i(0x2140f409)
        val dc = i(CarProps.PLUG_DC)?.takeIf { it != 0 && it != 1023 } != null
        val ac = i(CarProps.PLUG_AC)?.takeIf { it != 0 && it != 1023 } != null
        val status = when { raw != null && raw in 1..15 -> raw; dc || ac -> 7; else -> 0 }
        // Without an EV service, the properties are the only source: reread on each pass
        // (before, the first value read stayed shown: % and range frozen, issue #13).
        val noEv = ev == null
        /** Property value if the settings service is missing, otherwise the service's (property as a fallback). */
        fun fresh(prop: Int?, cur: Int?): Int? = if (vs == null) prop ?: cur else cur ?: prop
        val read = s.copy(
            connected = s.connected || soc != null,
            batteryPercent = if (noEv) soc ?: s.batteryPercent else s.batteryPercent ?: soc,
            rangeKm = if (noEv) range ?: s.rangeKm else s.rangeKm ?: range,
            chargeStatus = if (ev == null) status else s.chargeStatus,
            // Reread on each pass (#102): before, the first value stayed shown without a general service
            // (SWI165), the km stopped and the average kWh/100 climbed
            odometerKm = odometer(i(0x21401566), s.odometerKm),
            // Speed limit beep without a settings service (SWI165, #37). Steering, brake pedal
            // and Range+ do not exist on these cars (meaningless values): lines hidden.
            speedLimitSound = fresh((i(0x2140a1ba) ?: i(0x2140a1b4))?.takeIf { it in 0..3 }, s.speedLimitSound),
            // Speed without a general service (SWI68, #19): PERF_VEHICLE_SPEED, like MG4Control on
            // all firmwares; already in km/h at SAIC despite the AOSP spec, negative in reverse.
            speedKmh = if (general != null) s.speedKmh else
                (CarProps.readFloatArea(0x11600207, 0x1000000) ?: CarProps.readFloatArea(0x11600207, 0))
                    ?.takeIf { !it.isNaN() }?.let { Math.abs(it) }?.takeIf { it < 300f } ?: s.speedKmh,
        )
        _state.commit(reading, read)
    }

    /** [reader] applied from the state now, its result merged atomically with what was written meanwhile (B4). */
    private inline fun readInto(reader: (VehicleState) -> VehicleState) {
        val r = _state.begin()
        val read = reader(r.before)
        if (read !== r.before) _state.commit(r, read)
    }

    /** Odometer [read] now (service or property), never below the [current] one: a late source does not take km back (#102). */
    internal fun odometer(read: Int?, current: Int?): Int? = read?.takeIf { it > 0 && (current == null || it >= current) } ?: current

    // ── Commandes clim ────────────────────────────────────────────────────────
    // Run off the main thread, then a quick reread so the UI follows the real state.

    /** Climate command on old SDK firmwares (blocking, so off the main thread). */
    private fun legacy(label: String, action: () -> Boolean) {
        ownCommand()
        scope.launch(profileJob.get() ?: kotlin.coroutines.EmptyCoroutineContext) {
            val front = ourFrontTask()
            val ok = try { action() } catch (e: Exception) { Log.w(TAG, "SET $label: ${e.message}"); false }
            Log.i(TAG, "SET $label (old SDK) → $ok")
            // #112 (lopezjm2001, SWI165): a command of ours (intermittent A/C resumed at start…) can open the page again
            if (ok) dismissSaicClimateSoon(appContext, "after a climate command from MG4Dash", OWN_COMMAND_WATCH_MS)
            // #215: which SAIC windows that command brought over home
            android.os.Handler(android.os.Looper.getMainLooper()).post { fullscreenRecovery?.afterClimateAction("after climate command $label") }
            delay(300); refreshHvac(); keepFront(front)
            delay(700); refreshHvac(); keepFront(front)
            delay(1000); keepFront(front)
        }
    }

    /** MG4Dash task in the foreground before a command, or null. */
    private fun ourFrontTask(): Int? = try {
        val ctx = appContext
        val am = ctx?.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        @Suppress("DEPRECATION")
        am?.getRunningTasks(1)?.firstOrNull()?.takeIf { it.topActivity?.packageName == ctx.packageName }?.id
    } catch (_: Throwable) { null }

    /**
     * Old SDK: turning the climate on opens the SAIC launcher's climate screen over MG4Dash
     * (#48). If an MG4Dash page was in front, bring it back in front (setting, on by default).
     */
    private fun keepFront(task: Int?) {
        val ctx = appContext ?: return
        if (task == null || !app.mg4dash.system.Prefs(ctx).hideSaicClimate) return
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            @Suppress("DEPRECATION")
            val top = am.getRunningTasks(1).firstOrNull() ?: return
            val pkg = top.topActivity?.packageName ?: return
            if (top.id != task && pkg.startsWith("com.saicmotor")) {
                am.moveTaskToFront(task, 0)
                Log.i(TAG, "SAIC climate screen ${top.topActivity?.flattenToShortString()} came in front: MG4Dash brought back")
            }
        } catch (e: Throwable) { Log.w(TAG, "SAIC climate: ${e.message}") }
    }

    /**
     * Old SDK, physical climate button under the screen (#62): the car also opens its climate screen over
     * MG4Dash. Every second, note whether MG4Dash is in front; if a SAIC climate screen replaces it within
     * 3 s, bring MG4Dash back in front (same setting as #48). Not when MG4Dash opened an app itself.
     */
    private var lastTopSeen: String? = null
    /** How long the SAIC climate page is looked for: climate already on at start (#112, cold start), turned on by the car, screen lit again. */
    internal const val START_WATCH_MS = 90_000L
    internal const val TURN_ON_WATCH_MS = 20_000L
    internal const val SCREEN_ON_WATCH_MS = 45_000L
    internal const val OWN_COMMAND_WATCH_MS = 10_000L
    internal const val KEY_WATCH_MS = 6_000L

    /**
     * How long to look for the SAIC climate page after the climate state [prev] → [on], or null. #112: after a long
     * stop the car starts with the climate already on (left on when leaving): MG4Dash then sees no turning on, only
     * its first reading, and the page comes during the start. A turning on asked by MG4Dash itself opens nothing.
     */
    internal fun climatePageWatch(prev: Boolean?, on: Boolean?, now: Long, ownCommandAt: Long): Long? = when {
        on != true -> null
        prev == null -> START_WATCH_MS
        prev == false && now - ownCommandAt > 4_000 -> TURN_ON_WATCH_MS
        else -> null
    }

    /** Last climate command sent by MG4Dash (elapsedRealtime). */
    @Volatile private var ownCommandAt = 0L
    /** Last set point sent by MG4Dash (elapsedRealtime). */
    @Volatile private var ownTempAt = 0L

    /** A climate command leaves: noted; one that is not a profile's is the driver's (#179: the climate put back stops). */
    private fun ownCommand() {
        ownCommandAt = android.os.SystemClock.elapsedRealtime()
        if (profileJob.get() == null) app.mg4dash.system.ClimateAtStop.userTouched("MG4Dash")
    }

    /**
     * Diagnostic (#62): climate turned on by the car (button under the screen), not by MG4Dash. On some
     * old firmwares the SAIC climate page is a window over MG4Dash, without changing the
     * foreground app: note the focused window and the top windows, read from the system state.
     */
    private fun watchClimateWindow(ctx: Context) {
        if (Firmware.family == Firmware.Family.A9) return
        scope.launch {
            var prev: Boolean? = null
            _state.state.collect { s ->
                val on = s.hvacOn
                climatePageWatch(prev, on, android.os.SystemClock.elapsedRealtime(), ownCommandAt)?.let { ms ->
                    if (prev == null) watchPageFor(ms, "climate already on at start")
                    else dismissSaicClimateSoon(ctx, "climate turned on by the car", ms, immediate = true)
                }
                if (on != null) prev = on
            }
        }
        // #112: the screen lit again (driver back in the car) with the climate on, the page can come then too
        try {
            ctx.registerReceiver(object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context?, i: android.content.Intent?) {
                    // Lit by someone else (a touch, a key, the car): nothing left for a relaunch to undo (#203)
                    markDisplayOff(rangePrefs(), false)
                    if (_state.value.hvacOn == true) watchPageFor(SCREEN_ON_WATCH_MS, "screen on, climate on")
                }
            }, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_ON))
        } catch (e: Throwable) { Log.w(TAG, "climate page screen watch: ${e.message}") }
    }

    private val pageWatchLock = Any()
    /** Until when the SAIC climate page is looked for (elapsedRealtime), 0 = not looked for. */
    @Volatile private var pageWatchUntil = 0L
    @Volatile private var pageWatchStartedAt = 0L
    @Volatile private var pageWatchAllowFallback = false
    @Volatile private var lastBurstAt = -1L
    @Volatile private var lastPageClosedAt = -1L
    /** After a close, the page is given time to go before it is looked for again (no second close of the same page). */
    private const val PAGE_CLOSED_PAUSE_MS = 3_000L
    internal const val HVAC_LANDED_Y = 80
    private const val MID_SLIDE_PULSES = 15
    private const val MID_SLIDE_STEP_MS = 100L
    @Volatile private var pageWatch: kotlinx.coroutines.Job? = null
    private var focusedWindow: java.lang.ref.WeakReference<Any>? = null
    private var focusCloseRunning = false
    private var hvacClosing = false
    private var closeInProgress = false
    private var focusLostPending = false
    private var closeStartedAt = -1L
    @androidx.annotation.VisibleForTesting internal var windowDumpForTest: (() -> List<String>?)? = null
    @androidx.annotation.VisibleForTesting internal var hvacCloseForTest: ((Context, Boolean) -> Boolean)? = null
    @androidx.annotation.VisibleForTesting internal var midSlideStepMs: Long = MID_SLIDE_STEP_MS
    private val PACKAGE_RE = Regex("""\bpackage=([\w.]+)""")
    private val FRAME_TOP_RE = Regex("""mFrame=\[-?\d+,(-?\d+)]\[-?\d+,-?\d+]""")
    private val ATTRS_POS_RE = Regex("""mAttrs=\{\(-?\d+,(-?\d+)\)""")

    /** Physical climate key under the screen (288) on old SDK firmwares (#62, #264). */
    fun onPhysicalClimateKey(ctx: Context, long: Boolean) {
        dismissSaicClimateSoon(ctx.applicationContext, if (long) "climate key long-pressed" else "climate key pressed", KEY_WATCH_MS)
    }

    /**
     * Dismisses the SAIC "hvac page" quickly without waiting on dumpsys (which can miss an unfocused window or fail),
     * then keeps watching for [watchMs] in case SystemUI opens or reopens it later (#62, #112, #264).
     * If the burst closed the page before watchPageFor's first dumpsys, checks once whether SAIC's dock stayed visible
     * and triggers Fullscreen.afterSaicPage only then (#215).
     */
    private fun dismissSaicClimateSoon(ctx: Context?, why: String, watchMs: Long, fastBurst: Boolean = true, immediate: Boolean = false) {
        if (Firmware.family == Firmware.Family.A9) return
        val appCtx = ctx ?: return
        if (!app.mg4dash.system.Prefs(appCtx).hideSaicClimate) return
        if (fastBurst) {
            val burstStartedAt = synchronized(pageWatchLock) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (lastBurstAt < 0L || now - lastBurstAt >= 200L) { lastBurstAt = now; now } else -1L
            }
            if (burstStartedAt >= 0L) {
                scope.launch {
                    var closed = false
                    if (immediate && SaicHvacPage.close(appCtx)) closed = true
                    delay(150)
                    if (SaicHvacPage.close(appCtx)) closed = true
                    delay(300)
                    if (SaicHvacPage.close(appCtx)) closed = true
                    val rec = fullscreenRecovery
                    if (closed && rec != null && rec.redoWanted(
                            Firmware.family == Firmware.Family.LEGACY,
                            app.mg4dash.system.Maintenance.on(appCtx),
                            app.mg4dash.system.Prefs(appCtx).fullscreen)) {
                        delay(rec.afterPageMs)
                        fun alreadyHandled() = synchronized(pageWatchLock) {
                            closeInProgress ||
                                (lastPageClosedAt >= 0L && lastPageClosedAt >= burstStartedAt) ||
                                (closeStartedAt >= 0L && closeStartedAt >= burstStartedAt)
                        }
                        if (!alreadyHandled()) {
                            val lines = windowDump()
                            if (lines != null && rec.saicBarsShown(lines)) {
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    if (!alreadyHandled()) {
                                        rec.afterSaicPage("SAIC climate page closed", delayMs = 0L, precheckedBars = true)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        watchPageFor(watchMs, why, ctx = appCtx)
    }

    /**
     * Looks for the SAIC climate page for [ms] and closes it each time it is seen (#112). The page can come
     * well after the climate came on, the system UI service may not answer at once, and the car can open it again
     * after a first close (lopezjm2001, SWI165): looked for until the end of the time, not only until the first close.
     */
    private fun watchPageFor(ms: Long, why: String, ctx: Context? = appContext) {
        val shouldStart: Boolean
        synchronized(pageWatchLock) {
            val started = android.os.SystemClock.elapsedRealtime()
            val until = started + ms
            if (ms >= START_WATCH_MS) pageWatchAllowFallback = false
            else if (until > pageWatchUntil) pageWatchAllowFallback = true
            if (until <= pageWatchUntil && pageWatch?.isActive == true) return
            if (until > pageWatchUntil) {
                pageWatchUntil = until
                pageWatchStartedAt = started
                Log.i(TAG, "climate page looked for ${ms / 1000} s ($why)")
            }
            shouldStart = pageWatch?.isActive != true
            if (shouldStart) {
                pageWatch = scope.launch {
                    delay(450)
                    while (android.os.SystemClock.elapsedRealtime() < pageWatchUntil) {
                        val closed = closeClimateWindow(quiet = true, allowFallbackClose = pageWatchAllowFallback, ctx = ctx ?: appContext)
                        if (closed == null) break
                        val fast = android.os.SystemClock.elapsedRealtime() - pageWatchStartedAt < 3_000L
                        delay(if (closed) PAGE_CLOSED_PAUSE_MS else if (fast) 800L else 1_500L)
                    }
                }
            }
        }
    }

    /**
     * #62: who owns the climate page and whether it stays shown: package, uid, window type and
     * visibility, read from the window state. Used to know if it can be prevented from appearing.
     */
    private fun logHvacWindow(moment: String, lines: List<String>) {
        try {
            var inHvac = false
            val keys = listOf("mSession", "package=", "ty=", "mHasSurface", "mViewVisibility", "isOnScreen", "isVisible")
            val found = mutableListOf<String>()
            for (l in lines) {
                val t = l.trim()
                if (t.startsWith("Window #")) inHvac = t.contains("hvac", ignoreCase = true)
                else if (inHvac && keys.any { t.contains(it) }) found += t.take(160)
            }
            Log.i(TAG, "climate window owner ($moment): ${if (found.isEmpty()) "no hvac window listed" else found.joinToString(" | ")}")
        } catch (e: Throwable) { Log.w(TAG, "climate window owner: ${e.message}") }
    }

    /** Raw lines from "dumpsys window windows", or null if unreadable or empty. */
    private fun windowDump(): List<String>? = windowDumpForTest?.invoke() ?: try {
        val p = Runtime.getRuntime().exec(arrayOf("dumpsys", "window", "windows"))
        val lines = p.inputStream.bufferedReader().readLines()
        p.waitFor()
        lines.takeIf { it.isNotEmpty() }
    } catch (e: Throwable) { Log.w(TAG, "climate window: ${e.message}"); null }

    private fun closeSaicHvac(c: Context, quiet: Boolean = false): Boolean =
        hvacCloseForTest?.invoke(c, quiet) ?: SaicHvacPage.close(c, quiet = quiet)

    private class HvacMatch(val topY: Int?)

    private fun findVisibleSaicHvac(lines: List<String>): HvacMatch? {
        var inHvacPage = false
        var otherPackage = false
        var hasOnScreenTrue = false
        var hasVisibleTrue = false
        var hasSurfaceTrue = false
        var viewVisZero = false
        var explicitlyHidden = false
        var frameTopY: Int? = null
        var attrsTopY: Int? = null
        fun blockMatch(): HvacMatch? {
            if (!inHvacPage || otherPackage || explicitlyHidden) return null
            if (!(hasOnScreenTrue || hasVisibleTrue || (hasSurfaceTrue && viewVisZero))) return null
            return HvacMatch(frameTopY ?: attrsTopY)
        }
        for (raw in lines) {
            val t = raw.trim()
            if (t.startsWith("Window #")) {
                blockMatch()?.let { return it }
                inHvacPage = t.contains("hvac page", ignoreCase = true)
                otherPackage = false
                hasOnScreenTrue = false
                hasVisibleTrue = false
                hasSurfaceTrue = false
                viewVisZero = false
                explicitlyHidden = false
                frameTopY = null
                attrsTopY = null
                continue
            }
            if (!inHvacPage) continue
            PACKAGE_RE.find(t)?.let { if (it.groupValues[1] != "com.android.systemui") otherPackage = true }
            FRAME_TOP_RE.find(t)?.let { frameTopY = it.groupValues[1].toIntOrNull() }
            ATTRS_POS_RE.find(t)?.let { attrsTopY = it.groupValues[1].toIntOrNull() }
            if ("isOnScreen=true" in t) hasOnScreenTrue = true
            if ("isOnScreen=false" in t) explicitlyHidden = true
            if ("isVisible=true" in t) hasVisibleTrue = true
            if ("isVisible=false" in t) explicitlyHidden = true
            if ("mHasSurface=true" in t) hasSurfaceTrue = true
            if ("mViewVisibility=0x0" in t) viewVisZero = true
            if ("mViewVisibility=0x8" in t || "mViewVisibility=0x4" in t) explicitlyHidden = true
        }
        return blockMatch()
    }

    /** Top Y coordinate of the visible SAIC SystemUI "hvac page" window in a window dump, or null if none. */
    internal fun saicHvacTopY(lines: List<String>): Int? = findVisibleSaicHvac(lines)?.topY

    /** True when the SAIC "hvac page" is still sliding down and hasn't landed at [HVAC_LANDED_Y] yet. */
    internal fun needsMidSlidePulses(topY: Int?): Boolean = topY != null && topY < HVAC_LANDED_Y

    /**
     * True when the SAIC SystemUI "hvac page" window is focused OR visible in a "dumpsys window windows" output (#264).
     */
    internal fun isSaicHvacShown(lines: List<String>): Boolean =
        lines.any { it.contains("mCurrentFocus") && it.contains("hvac page", ignoreCase = true) } || findVisibleSaicHvac(lines) != null

    /** Tracks the currently focused MG4Dash window (Activity or Dialog) to stop mid-slide stopHVAC pulses early (#264). */
    fun onAppFocusChanged(activity: android.app.Activity, focused: Boolean) = onWindowFocusChanged(activity, focused)

    fun onWindowFocusChanged(token: Any, focused: Boolean) {
        synchronized(pageWatchLock) {
            if (focused) {
                focusedWindow = java.lang.ref.WeakReference(token)
            } else if (focusedWindow?.get() === token) {
                focusedWindow = null
            }
        }
    }

    internal fun appWindowFocused(): Boolean = synchronized(pageWatchLock) {
        val w = focusedWindow?.get() ?: return@synchronized false
        when (w) {
            is android.app.Activity -> !w.isFinishing && !w.isDestroyed
            is android.app.Dialog -> w.isShowing
            else -> true
        }
    }

    /**
     * Fast path for legacy _P (#264): whenever any resumed MG4Dash screen loses window focus,
     * check immediately whether SystemUI's "hvac page" stole focus instead of waiting for the 800 ms poll,
     * even after the boot/command watch window has expired (physical AC button, front defrost).
     */
    fun onAppFocusLost(ctx: Context) {
        if (BuildConfig.MOCK) return
        onAppFocusLostCheck(ctx, Firmware.family)
    }

    internal fun onAppFocusLostCheck(ctx: Context, family: Firmware.Family): kotlinx.coroutines.Job? {
        if (family != Firmware.Family.LEGACY) return null
        val appCtx = ctx.applicationContext
        if (app.mg4dash.system.Maintenance.on(appCtx) || !app.mg4dash.system.Prefs(appCtx).hideSaicClimate) return null
        synchronized(pageWatchLock) {
            if (hvacClosing || focusCloseRunning) {
                focusLostPending = true
                return null
            }
            focusCloseRunning = true
            focusLostPending = false
        }
        return scope.launch {
            try { closeOnFocusLost(appCtx) }
            catch (e: Throwable) {
                Log.w(TAG, "climate focus close: ${e.message}")
                synchronized(pageWatchLock) { focusCloseRunning = false }
            }
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun resetFocusWatchForTest() {
        synchronized(pageWatchLock) {
            focusedWindow = null
            focusCloseRunning = false
            hvacClosing = false
            closeInProgress = false
            focusLostPending = false
            pageWatchUntil = 0L
            lastPageClosedAt = -1L
            lastBurstAt = -1L
            closeStartedAt = -1L
        }
        windowDumpForTest = null
        hvacCloseForTest = null
        midSlideStepMs = MID_SLIDE_STEP_MS
    }

    private suspend fun runWithHvacLock(appCtx: Context, firstIsFocus: Boolean, body: suspend () -> Boolean?): Boolean? {
        var result: Boolean? = null
        try {
            result = body()
            var extra = 0
            while (extra++ < 3) {
                val retryFocus = synchronized(pageWatchLock) {
                    val alreadyClosed = result == true || result == null
                    if (!alreadyClosed && focusLostPending && !app.mg4dash.system.Maintenance.on(appCtx) && app.mg4dash.system.Prefs(appCtx).hideSaicClimate) {
                        focusLostPending = false; true
                    } else {
                        hvacClosing = false
                        focusLostPending = false
                        if (firstIsFocus) focusCloseRunning = false
                        false
                    }
                }
                if (!retryFocus) return result
                val closed = closeOnFocusLostHoldingLock(appCtx)
                if (closed) result = true
            }
            return result
        } finally {
            synchronized(pageWatchLock) {
                hvacClosing = false
                focusLostPending = false
                if (firstIsFocus) focusCloseRunning = false
            }
        }
    }

    private suspend fun closeOnFocusLost(appCtx: Context) {
        if (app.mg4dash.system.Maintenance.on(appCtx) || !app.mg4dash.system.Prefs(appCtx).hideSaicClimate) {
            synchronized(pageWatchLock) { focusCloseRunning = false; focusLostPending = false }
            return
        }
        val acquired = synchronized(pageWatchLock) {
            if (hvacClosing) {
                focusLostPending = true
                focusCloseRunning = false
                false
            } else {
                hvacClosing = true
                focusLostPending = false
                true
            }
        }
        if (!acquired) return
        runWithHvacLock(appCtx, firstIsFocus = true) { closeOnFocusLostHoldingLock(appCtx) }
    }

    private suspend fun closeOnFocusLostHoldingLock(appCtx: Context): Boolean {
        if (app.mg4dash.system.Maintenance.on(appCtx) || !app.mg4dash.system.Prefs(appCtx).hideSaicClimate) return false
        val lines = windowDump() ?: return false
        if (!isSaicHvacShown(lines)) return false
        val focus = lines.firstOrNull { it.contains("mCurrentFocus") }?.trim()
        Log.i(TAG, "climate window: ${focus ?: "hvac page visible"}")
        val closed = closeShownHvacPage(appCtx, lines, fromFocusLoss = true)
        logHvacWindow("shown", lines)
        return closed
    }

    private suspend fun closeShownHvacPage(c: Context, lines: List<String>, fromFocusLoss: Boolean): Boolean {
        val topY = saicHvacTopY(lines)
        val started = android.os.SystemClock.elapsedRealtime()
        synchronized(pageWatchLock) {
            closeStartedAt = started
            closeInProgress = true
        }
        return try {
            if (!closeSaicHvac(c)) {
                synchronized(pageWatchLock) { if (closeStartedAt == started) closeStartedAt = -1L }
                return false
            }
            if (needsMidSlidePulses(topY)) {
                for (i in 0 until MID_SLIDE_PULSES) {
                    delay(midSlideStepMs)
                    if (fromFocusLoss && appWindowFocused()) break
                    if (app.mg4dash.system.Maintenance.on(c) || !app.mg4dash.system.Prefs(c).hideSaicClimate) break
                    if (!closeSaicHvac(c, quiet = true)) break
                }
                Log.i(TAG, "SAIC climate page closed after slide (initial y=$topY)")
            }
            synchronized(pageWatchLock) { lastPageClosedAt = android.os.SystemClock.elapsedRealtime() }
            android.os.Handler(android.os.Looper.getMainLooper()).post { fullscreenRecovery?.afterSaicPage("SAIC climate page closed") }
            true
        } finally {
            synchronized(pageWatchLock) { closeInProgress = false }
        }
    }

    /**
     * #62: on these firmwares, the SAIC climate page is a system "hvac page" window over
     * MG4Dash (lopezjm2001's log, SWI165). A "back" does not close it; it is closed through
     * SystemUI's service ([SaicHvacPage]): the previous screen stays shown (setting #48).
     * Returns true if closed (or left shown by setting), false if not shown (or retry needed), null if dumpsys was unreadable and fallback close succeeded.
     */
    private suspend fun closeClimateWindow(quiet: Boolean = false, allowFallbackClose: Boolean = false, ctx: Context? = appContext): Boolean? {
        val c = ctx ?: return true
        if (app.mg4dash.system.Maintenance.on(c) || !app.mg4dash.system.Prefs(c).hideSaicClimate) return true
        val sinceClosed = synchronized(pageWatchLock) {
            if (lastPageClosedAt >= 0L) android.os.SystemClock.elapsedRealtime() - lastPageClosedAt else Long.MAX_VALUE
        }
        if (sinceClosed < 1_000L) return false
        val acquired = synchronized(pageWatchLock) {
            if (hvacClosing) false else { hvacClosing = true; true }
        }
        if (!acquired) return false
        return runWithHvacLock(c, firstIsFocus = false) {
            val lines = windowDump()
            if (lines == null) {
                if (!quiet) Log.i(TAG, "climate window: dumpsys unavailable")
                if (allowFallbackClose && SaicHvacPage.close(c)) {
                    synchronized(pageWatchLock) { lastPageClosedAt = android.os.SystemClock.elapsedRealtime() }
                    android.os.Handler(android.os.Looper.getMainLooper()).post { fullscreenRecovery?.afterSaicPage("SAIC climate page closed") }
                    return@runWithHvacLock null
                }
                return@runWithHvacLock false
            }
            val focus = lines.firstOrNull { it.contains("mCurrentFocus") }?.trim()
            if (!quiet) Log.i(TAG, "climate window: ${focus ?: "focus unknown"}")
            if (!isSaicHvacShown(lines)) return@runWithHvacLock false
            if (quiet) Log.i(TAG, "climate window: ${focus ?: "hvac page visible"}")
            // Back to the previous screen, as asked by lopezjm2001 (#62); SAIC's dock it brought back hidden again (#215)
            closeShownHvacPage(c, lines, fromFocusLoss = false).also {
                logHvacWindow("shown", lines)
            }
        }
    }

    private fun watchSaicClimate(ctx: Context) {
        if (Firmware.family == Firmware.Family.A9) return
        scope.launch {
            var lastFront: Int? = null
            var lastFrontAt = 0L
            while (isActive) {
                delay(1000)
                if (!app.mg4dash.system.Prefs(ctx).hideSaicClimate) continue
                val now = android.os.SystemClock.elapsedRealtime()
                val ours = ourFrontTask()
                if (ours != null) { lastFront = ours; lastFrontAt = now; continue }
                val task = lastFront ?: continue
                if (now - lastFrontAt > 3_000 || now - app.mg4dash.system.Apps.openedAt < 5_000) continue
                try {
                    val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                    @Suppress("DEPRECATION")
                    val top = am.getRunningTasks(1).firstOrNull()?.topActivity ?: continue
                    val name = top.flattenToShortString().lowercase()
                    // Diagnostic (#62): what comes in front of MG4Dash, to recognise each firmware's climate screen
                    if (top.flattenToShortString() != lastTopSeen) { lastTopSeen = top.flattenToShortString(); Log.i(TAG, "front after MG4Dash: $lastTopSeen") }
                    if (top.packageName.startsWith("com.saicmotor") &&
                        listOf("hvac", "aircondition", "climate").any { it in name }) {
                        am.moveTaskToFront(task, 0)
                        lastFrontAt = 0L
                        Log.i(TAG, "SAIC climate screen ${top.flattenToShortString()} opened by the car: MG4Dash brought back")
                    }
                } catch (e: Throwable) { Log.w(TAG, "SAIC climate watch: ${e.message}") }
            }
        }
    }

    private val useLegacy: Boolean get() = !BuildConfig.MOCK && hvac == null && LegacyCar.ready

    private fun command(label: String, action: (HvacService) -> Unit) {
        if (BuildConfig.MOCK) { MockCar.command(label, _state); return }
        ownCommand()
        scope.launch(profileJob.get() ?: kotlin.coroutines.EmptyCoroutineContext) {
            val h = hvac ?: run { Log.w(TAG, "$label ignored: climate not connected"); return@launch }
            try {
                action(h)
                Log.i(TAG, "SET $label → ok")
            } catch (e: Exception) {
                Log.w(TAG, "SET $label → failed: ${e.message}")
            }
            delay(300); refreshHvac()
            delay(700); refreshHvac()
        }
    }

    // ── Charging and V2L: same commands as the stock launcher's buttons ──
    // chargeCtrl(1) = start, chargeCtrl(2) = stop; likewise disChargeCtrl for V2L.

    private fun evCommand(label: String, action: (EvService) -> Unit) {
        if (BuildConfig.MOCK) { MockCar.command(label, _state); return }
        scope.launch {
            val e = ev ?: run {
                if (LegacyCar.chargingReady) {
                    val ok = when (label) {
                        "startCharge" -> LegacyCar.chargeCtrl(1)
                        "stopCharge" -> LegacyCar.chargeCtrl(2)
                        "startV2L" -> LegacyCar.dischargeCtrl(1)
                        else -> LegacyCar.dischargeCtrl(2)
                    }
                    Log.i(TAG, "EV $label (old SDK) → $ok")
                    delay(1500); refreshEnergy(); delay(3000); refreshEnergy()
                } else if (label == "startCharge" || label == "stopCharge") {
                    // Fallback without an EV service or SDK: the CHRG_CTRL property (same effect, tested on SWI69)
                    CarProps.setIntArea(CHRG_CTRL, 0x1000000, if (label == "startCharge") 1 else 2, label)
                    delay(1500); refreshEnergy(); delay(3000); refreshEnergy()
                } else Log.w(TAG, "$label ignored: EV service not connected")
                return@launch
            }
            try { action(e); Log.i(TAG, "EV $label → sent") } catch (ex: Exception) { Log.w(TAG, "EV $label → failed: ${ex.message}") }
            delay(1500); refreshEnergy()
            delay(3000); refreshEnergy()
        }
    }

    // ── Screen off and ESC (vertical bar gestures, issue #12) ──

    @Volatile private var displayChecked = false

    /** Heating equipment declared by the car (A9): seats, wheel; null if unknown. */
    fun heatingConfig(): Pair<Int?, Int?> {
        val b = try { adapter?.queryClient(2) } catch (_: Exception) { null } ?: return null to null
        val c = ConfigService(b)
        return (try { c.seatHeatingConfig } catch (_: Exception) { null }) to (try { c.steeringWheelHeatConfig } catch (_: Exception) { null })
    }

    /** Turns the central screen on or off through the vehicle service; false if the service does not answer. */
    fun setDisplay(on: Boolean): Boolean {
        if (BuildConfig.MOCK) return true
        val done = if (Firmware.family == Firmware.Family.LEGACY) setDisplayLegacy(on) else {
            val g = general ?: run { Log.w(TAG, "screen: general service missing"); return false }
            try { g.setDisplayState(on); Log.i(TAG, "screen ${if (on) "on" else "off"}"); true }
            catch (e: Exception) { Log.w(TAG, "screen: ${e.message}"); false }
        }
        if (done) markDisplayOff(rangePrefs(), !on)
        return done
    }

    /** Set while MG4Dash holds the screen off, so a relaunch knows it has to turn it back on (#203). */
    internal const val PREF_DISPLAY_OFF = "dash_display_off"

    /** The head unit's boot the flag was set in: it only holds for that boot (the unit restarts at each start of the car). */
    internal const val PREF_DISPLAY_OFF_BOOT = "dash_display_off_boot"

    /** Settings.Global.BOOT_COUNT, -1 when unreadable. */
    private fun bootCount(): Int = try {
        appContext?.let { android.provider.Settings.Global.getInt(it.contentResolver, android.provider.Settings.Global.BOOT_COUNT) } ?: -1
    } catch (_: Exception) { -1 }

    /** Remembers whether MG4Dash turned the screen off, with the boot it did; written only when it changes. */
    internal fun markDisplayOff(p: android.content.SharedPreferences?, off: Boolean, boot: Int = bootCount()) {
        if (p == null || p.getBoolean(PREF_DISPLAY_OFF, false) == off && (!off || p.getInt(PREF_DISPLAY_OFF_BOOT, -1) == boot)) return
        // Maintenance mode records nothing (the same file holds its flag)
        if (p.getBoolean("valet_mode", false)) return
        p.edit().putBoolean(PREF_DISPLAY_OFF, off).putInt(PREF_DISPLAY_OFF_BOOT, boot).apply()
    }

    /** At startup: the screen is turned back on only when MG4Dash had left it off, in this same boot (#203). */
    internal fun restoreDisplayAtStart(p: android.content.SharedPreferences?, boot: Int = bootCount()): Boolean =
        p?.getBoolean(PREF_DISPLAY_OFF, false) == true && p.getInt(PREF_DISPLAY_OFF_BOOT, -2) == boot

    /**
     * SWI68 / SWI133 (#79): no screen command in the general service, but SystemUI receives the same orders
     * as its stock switch. A touch or a key turns the screen back on, whoever the caller is.
     */
    private fun setDisplayLegacy(on: Boolean): Boolean {
        val ctx = appContext ?: return false
        val intent = android.content.Intent(if (on) "com.saicmotor.screen.on" else "com.saicmotor.screen.off")
            .putExtra("pid", android.os.Process.myPid())
        if (on) intent.putExtra("trans", false) else intent.putExtra("showTime", false).putExtra("theme", 0)
        return try { ctx.sendBroadcast(intent); Log.i(TAG, "screen ${if (on) "on" else "off"} (SystemUI)"); true }
        catch (e: Exception) { Log.w(TAG, "screen: ${e.message}"); false }
    }

    /**
     * ESC active? 1 = active, 0 = off (VEHICLE_ESP, found on the car on 2026-10-18).
     * null if the car does not say.
     */
    fun escActive(): Boolean? {
        if (BuildConfig.MOCK) return mockEsc
        // Found on the car: the state follows VEHICLE_ESP itself (1 = active, 0 = off), like TCS_OPNG_MD
        val v = CarProps.readIntArea(VEHICLE_ESP, 0x1000000) ?: CarProps.readIntArea(TCS_OPNG_MD, 0x1000000)
            ?: return if (Firmware.family == Firmware.Family.LEGACY) LegacyCar.escActive() else null
        return v != 0
    }
    private var mockEsc = true

    /** Toggles ESC: the SAIC command is a press (value 1), like the MG menu switch. */
    fun toggleEsc() {
        if (BuildConfig.MOCK) { mockEsc = !mockEsc; return }
        // Old SDK without the property: VehicleControlManager (SWI68/165)
        if (CarProps.readIntArea(VEHICLE_ESP, 0x1000000) == null && Firmware.family == Firmware.Family.LEGACY) {
            Log.i(TAG, "ESC (old SDK): ${LegacyCar.toggleEsc()}"); return
        }
        val ok = CarProps.setIntArea(VEHICLE_ESP, 0x1000000, 1, "ESC (press)")
        Log.i(TAG, "ESC: command sent → $ok, state before: ${escActive()}")
    }
    private const val VEHICLE_ESP = 289421317       // 0x11403805: ESC command (setDrivingEpsMode of the MG menu)
    private const val TCS_OPNG_MD = 289421343       // 0x1140381f: 1 = ESC active, 0 = off (fallback)

    // ── Driving settings (Driving card, KERS gauge): MG4Control's commands, see DriveSettings ──
    //
    // A touch shows the choice at once, as pending: the command leaves in the background and the car's rereads
    // do not take it back meanwhile. Confirmed by a reread, it settles; not confirmed within PENDING_MS, the
    // value read comes back and [driveRefused] says so.

    /** Pending choices: field → (value asked, time it is given up). */
    private val pending = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Long>>()
    private val refusals = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** How many choices of [field] were given up so far. */
    internal fun refusals(field: String): Int = refusals[field] ?: 0
    /** What was shown before a waiting choice: put back if the car never answers about it. */
    private val before = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** A choice is shown as made this long unless the car confirms it or reads otherwise after the command (26/11: 4 s was short). */
    internal const val PENDING_MS = 7000L
    /** Quick taps on the same setting: only the last one is sent, this long after it. */
    internal const val DRIVE_DEBOUNCE_MS = 350L
    private val driveJobs = HashMap<String, kotlinx.coroutines.Job>()
    private val _drivePending = MutableStateFlow<Set<String>>(emptySet())
    /** Fields whose choice the car has not confirmed yet ("driveMode", "regenLevel"…). */
    val drivePending: StateFlow<Set<String>> = _drivePending
    private val _driveRefused = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** A choice the car did not take (its label, for the log). */
    val driveRefused: kotlinx.coroutines.flow.SharedFlow<String> = _driveRefused

    private fun VehicleState.drive(field: String): Int? = when (field) {
        "driveMode" -> driveMode; "regenLevel" -> regenLevel; "onePedal" -> onePedal; "steeringMode" -> steeringMode
        "brakePedalMode" -> brakePedalMode; "cruiseMode" -> cruiseMode; "lasMode" -> lasMode; "fcwState" -> fcwState; "fcwBrakeMode" -> fcwBrakeMode; "enduranceMode" -> enduranceMode; "tsr" -> tsr; "udw" -> udw; "overSpeedSound" -> overSpeedSound
        else -> assist[DriveSettings.Assist.byName[field]]
    }

    private fun VehicleState.drive(field: String, v: Int?): VehicleState = when (field) {
        "driveMode" -> copy(driveMode = v); "regenLevel" -> copy(regenLevel = v); "onePedal" -> copy(onePedal = v)
        "steeringMode" -> copy(steeringMode = v); "brakePedalMode" -> copy(brakePedalMode = v); "lasMode" -> copy(lasMode = v)
        "cruiseMode" -> copy(cruiseMode = v)
        "fcwState" -> copy(fcwState = v); "fcwBrakeMode" -> copy(fcwBrakeMode = v); "enduranceMode" -> copy(enduranceMode = v)
        "tsr" -> copy(tsr = v); "udw" -> copy(udw = v); "overSpeedSound" -> copy(overSpeedSound = v)
        else -> DriveSettings.Assist.byName[field]?.let { option ->
            if (v != null && assist[option] != v) copy(assist = assist + (option to v)) else this
        } ?: this
    }

    private val driveFields = listOf("driveMode", "regenLevel", "onePedal", "steeringMode", "brakePedalMode", "cruiseMode", "lasMode", "fcwState", "fcwBrakeMode", "tsr", "udw", "overSpeedSound", "enduranceMode") + DriveSettings.Assist.byName.keys

    /** A driving setting the car may decline on its own (one-pedal driving, by the battery's charge): never reported. */
    internal fun quietlyRefused(key: String) = key == "onePedal"

    /** Rereads the driving settings: a pending choice stays until confirmed or given up; a setting that stops answering keeps its last value. */
    private fun refreshDrive() {
        val read = DriveSettings.read(_state.value)
        observedDriving = Reading(read)
        var refused: String? = null
        _state.write { cur -> settle(cur, read, clock()).let { (s, r) -> refused = r; s } }
        _drivePending.value = pending.keys.toSet()
        refused?.let {
            Log.w(TAG, "SET $it not confirmed by the car")
            // One-pedal driving depends on the battery's charge: the car may rightly not turn it on, no message (28/11)
            if (!quietlyRefused(it)) _driveRefused.tryEmit(it)
        }
    }

    /** [cur] after the car's [read] at [now]: pending choices kept, confirmed or given up; and a field given up, if any. */
    internal fun settle(cur: VehicleState, read: VehicleState, now: Long): Pair<VehicleState, String?> {
        var refused: String? = null
        var s = cur
        driveFields.forEach { f ->
            val got = read.drive(f)
            val p = pending[f]
            s = when {
                p == null -> s.drive(f, got ?: s.drive(f))
                got == p.first -> { pending.remove(f); before.remove(f); s.drive(f, got) }
                now < p.second -> s.drive(f, p.first)
                else -> { pending.remove(f); refused = f; refusals.merge(f, 1, Int::plus); val was = before.remove(f); s.drive(f, got ?: was ?: s.drive(f)) }
            }
        }
        return s.copy(assistUnknown = read.assistUnknown) to refused
    }

    /** Until when a choice sent now waits for the car. */
    internal fun pendingUntil(): Long = clock() + PENDING_MS
    /** The car's reading [read] against the choices waiting, now. */
    internal fun settleNow(read: VehicleState): Pair<VehicleState, String?> = settle(_state.value, read, clock())

    /** For the tests: a choice waiting for the car until [until]. */
    internal fun setPending(field: String, value: Int, until: Long) { pending[field] = value to until; _drivePending.value = pending.keys.toSet() }
    /** [value] was the one shown for [field] before the choice now waiting. */
    internal fun keepBefore(field: String, value: Int?) { if (value != null) before[field] = value else before.remove(field) }
    internal fun clearPending() { pending.clear(); before.clear(); _drivePending.value = emptySet() }

    /**
     * A driving setting command: [targets] shown at once, the command off the main thread, then rereads until the car
     * confirms. Never refused while driving (owner's choice).
     */
    // A newer profile can supersede an activation during the debounce before the write.
    private val driveRequest = ThreadLocal<() -> Boolean>()
    private val profileJob = ThreadLocal<kotlinx.coroutines.Job>()
    internal fun withProfileRequest(job: kotlinx.coroutines.Job, current: () -> Boolean, send: () -> Unit) {
        profileJob.set(job)
        driveRequest.set(current)
        try { send() } finally { driveRequest.remove(); profileJob.remove() }
    }

    private fun drive(label: String, targets: Map<String, Int>, action: () -> Boolean) {
        if (!BuildConfig.MOCK && driveSink == null) _state.value.let { s -> targets.keys.forEach { f -> if (!pending.containsKey(f)) keepBefore(f, s.drive(f)) } }
        _state.write { st -> targets.entries.fold(st) { a, (f, v) -> a.drive(f, v) } }
        driveSink?.let { it(targets.keys.sorted().joinToString(), action); return }
        if (BuildConfig.MOCK) return
        val stillRequested = driveRequest.get()
        val until = pendingUntil()
        targets.forEach { (f, v) -> pending[f] = v to until }
        _drivePending.value = pending.keys.toSet()
        // Quick repeated taps (26/11): the previous command of the same setting is dropped, the last one is sent
        val group = targets.keys.sorted().joinToString()
        driveJobs[group]?.cancel()
        driveJobs[group] = scope.launch {
            delay(DRIVE_DEBOUNCE_MS)
            if (stillRequested != null && !stillRequested()) {
                targets.keys.forEach { pending.remove(it); before.remove(it) }
                refreshDrive()
                return@launch
            }
            pending.keys.filter { it in targets }.forEach { f -> pending[f]?.let { pending[f] = it.first to pendingUntil() } }
            val ok = try { action() } catch (e: Exception) { Log.w(TAG, "SET $label: ${e.message}"); false }
            Log.i(TAG, "SET $label → $ok")
            for (wait in longArrayOf(600, 900, 1500, 1200)) { delay(wait); refreshDrive(); if (targets.keys.none { pending.containsKey(it) }) break }
        }
    }

    /** Drive mode: 6 snow, 2 eco, 3 normal, 4 sport, 7 custom. */
    fun setDriveMode(mode: Int) = drive("drive mode $mode", mapOf("driveMode" to mode)) { DriveSettings.setDriveMode(mode) }

    /** Regeneration level 0..3; one-pedal driving is turned off first (MG4Control's setRegenLevel). */
    fun setRegenLevel(level: Int) = drive("regen $level", mapOf("regenLevel" to level, "onePedal" to 0)) { DriveSettings.setRegenLevel(level) }

    /** One-pedal driving on, as MG4Control's "One Pedal" regeneration level. */
    fun setOnePedal() = drive("one pedal", mapOf("onePedal" to 1)) { DriveSettings.setRegenLevel(DriveSettings.REGEN_ONE_PEDAL) }

    /** One-pedal driving: toggle (long press on the KERS gauge). */
    fun toggleOnePedal() {
        if (!OnePedalConfig.offered()) return
        val on = _state.value.onePedal != 1
        drive("one pedal $on", mapOf("onePedal" to if (on) 1 else 0)) { DriveSettings.setOnePedal(on) }
    }

    /** Custom mode steering, [index] 0 comfort, 1 normal, 2 sport. */
    fun setSteering(index: Int) {
        val v = DriveSettings.customValue(DriveSettings.Custom.STEERING, index) ?: return
        drive("steering $index", mapOf("steeringMode" to v)) { DriveSettings.setCustom(DriveSettings.Custom.STEERING, index) }
    }

    /** Custom mode brake pedal, [index] 0 comfort, 1 normal, 2 sport. */
    fun setBrakePedal(index: Int) {
        val v = DriveSettings.customValue(DriveSettings.Custom.PEDAL, index) ?: return
        drive("brake pedal $index", mapOf("brakePedalMode" to v)) { DriveSettings.setCustom(DriveSettings.Custom.PEDAL, index) }
    }

    /** Energy saving (Range+) on / off, where the car gives a command for it ([DriveSettings.enduranceSettable]). */
    fun setEndurance(on: Boolean) = drive("energy saving $on", mapOf("enduranceMode" to if (on) 1 else 0)) { DriveSettings.setEndurance(on) }

    /** Cruise control ([CruiseMode]): ACC, TJA or off; through [AidSwitch] where towing mode must be checked first. */
    fun setCruiseMode(mode: Int) {
        if (mode !in CruiseMode.CHOICES) return
        drive("cruise control $mode", mapOf("cruiseMode" to mode)) { DriveSettings.setCruiseMode(mode) }
    }

    /** Lane keeping: 1 off, 2 warning, 3 assist, 5 emergency. */
    fun setLaneMode(mode: Int) = drive("lane keeping $mode", mapOf("lasMode" to mode)) { DriveSettings.setLaneMode(mode) }

    fun setAssist(option: DriveSettings.Assist, value: Int) {
        if (value !in option.levels || (!BuildConfig.MOCK && !option.supported(Firmware.gen))) return
        // Unreadable: never sent. Unknown (#209): the car tells it only once written, as the stock settings app does
        if (option.isLaneWarning && option !in _state.value.assist && option !in _state.value.assistUnknown) return
        drive(option.name, mapOf(option.name to value)) { DriveSettings.setAssist(option, value) }
    }

    /** Front collision: 0 off, 1 warning, 2 warning + braking. */
    fun setFcw(choice: Int) {
        // The car's own state read when the command goes, not what is shown: an earlier tap shows its choice before
        // the car confirms it, and turning the system on would then be skipped (AEB left off)
        drive("front collision $choice", if (choice == 0) mapOf("fcwState" to 1) else mapOf("fcwState" to 2, "fcwBrakeMode" to choice)) {
            DriveSettings.setFcw(choice, DriveSettings.fcwState())
        }
    }

    /** Traffic sign recognition on or off. */
    fun setTsr(on: Boolean) = drive("sign recognition $on", mapOf("tsr" to if (on) 1 else 0)) { DriveSettings.setTsr(on) }
    fun setOverSpeedSound(on: Boolean) = drive("overspeed beep $on", mapOf("overSpeedSound" to if (on) 1 else 0)) { DriveSettings.setOverSpeedSound(on) }

    /** Drowsiness warning on or off. */
    fun setUdw(on: Boolean) = drive("drowsiness warning $on", mapOf("udw" to if (on) 1 else 0)) { DriveSettings.setUdw(on) }

    fun startCharge() = evCommand("startCharge") { it.chargeCtrl(1) }
    fun stopCharge() = evCommand("stopCharge") { it.chargeCtrl(2) }
    fun startV2L() = evCommand("startV2L") { it.disChargeCtrl(1) }
    fun stopV2L() = evCommand("stopV2L") { it.disChargeCtrl(2) }

    // ── Toggles: "read, toggle, reread" loop until the target state (owner's choice) ──
    // The SAIC service's switch…() commands have no argument: they move one step.
    // A press therefore sets a TARGET state (the opposite of the state read), then toggle and reread
    // until reaching it, with a limited number of steps so it never loops forever.

    private val cycleLock = Mutex()

    private fun cycleTo(
        label: String,
        target: Int,
        maxSteps: Int,
        read: (HvacService) -> Int?,
        advance: (HvacService) -> Unit,
        /** Run once this one is over (reached or not): a command that must come after it. */
        then: () -> Unit = {},
    ) {
        cycleSink?.let { it(label, target); then(); return }
        if (BuildConfig.MOCK) { MockCar.command(label, _state, target); then(); return }
        ownCommand()
        scope.launch(profileJob.get() ?: kotlin.coroutines.EmptyCoroutineContext) {
            cycleLock.withLock {
                val h = hvac ?: run { Log.w(TAG, "$label ignored: climate not connected"); return@launch }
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

    /** Fan restored when leaving AUTO when no manual setting was kept yet. */
    private val DEFAULT_FAN = 4

    private fun Boolean?.asInt(): Int? = this?.let { if (it) 1 else 0 }

    fun togglePower() { dropPendingDirection("power"); val on = _state.value.hvacOn != true; showAtOnce(Toggle.POWER, on); power(on) }
    // SWI68 (legacy): nothing sent when the car already reads the state asked (review 12/12); cycleTo checks it itself
    private fun power(on: Boolean) { if (useLegacy) legacy("power") { if (legacyPowerSkip(LegacyCar.powerOn(), on)) true else LegacyCar.power(on) } else cycleTo("power", if (on) 1 else 0, 2,
        { it.hvacPowerStatus.asInt() }, { it.switchHvacPowerStatus() }) }
    fun toggleAc() { val on = _state.value.acOn != true; showAtOnce(Toggle.AC, on); if (useLegacy) legacy("ac") { LegacyCar.ac(on) } else cycleTo("ac", if (on) 1 else 0, 2,
        { it.acStatus.asInt() }, { it.switchACStatus() }) }
    /** The climate turned on in AUTO: the power first, AUTO once it is done (two commands of their own could swap). */
    fun startInAuto() {
        dropPendingDirection("auto")
        showAtOnce(Toggle.POWER, true); showAtOnce(Toggle.AUTO, true)
        if (useLegacy) legacy("power, auto") {
            val on = LegacyCar.powerOn()
            if (!legacyPowerSkip(on, true)) { if (!LegacyCar.power(true)) return@legacy false; Thread.sleep(500) }
            LegacyCar.auto(true)
        } else cycleTo("power", 1, 2, { it.hvacPowerStatus.asInt() }, { it.switchHvacPowerStatus() }) {
            cycleTo("auto", 1, 2, { it.autoStatus.asInt() }, { it.switchAutoStatus() })
        }
    }

    fun toggleAuto() {
        dropPendingDirection("auto")
        if (_state.value.autoOn == true && _state.value.hvacOn == true) { leaveAuto(); return }
        val on = _state.value.autoOn != true
        showAtOnce(Toggle.AUTO, on)
        if (useLegacy) legacy("auto") { LegacyCar.auto(on) } else cycleTo("auto", if (on) 1 else 0, 2,
            { it.autoStatus.asInt() }, { it.switchAutoStatus() })
    }

    /**
     * Last settings outside AUTO (fan, direction, recirculation), kept continuously and after
     * a restart: restored when leaving AUTO from MG4Dash (#34), even if AUTO was turned on elsewhere.
     */
    private fun trackManualClimate(ctx: Context) {
        val sp = app.mg4dash.system.Prefs(ctx).raw
        scope.launch {
            _state.state.collect { s ->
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
        val sp = appContext?.let { app.mg4dash.system.Prefs(it).raw }
        val fan = sp?.getInt("manual_fan", -1)?.takeIf { it >= VehicleState.FAN_MIN }
        val dir = sp?.getInt("manual_dir", -1)?.takeIf { it in 0..6 }
        val rec = sp?.getInt("manual_recirc", -1)?.takeIf { it in 0..2 }
        Log.i(TAG, "leaving AUTO, back to fan $fan, direction $dir, recirc $rec")
        // All shown at once and held: the car takes them one after the other, the recirculation through its other modes
        val level = fan ?: if (useLegacy || BuildConfig.MOCK) null else DEFAULT_FAN
        holds[Toggle.AUTO] = chosen(false, RECIRC_HOLD_MS)
        if (thenOff) holds[Toggle.POWER] = chosen(false, RECIRC_HOLD_MS)
        level?.let { holdFan = chosen(it, RECIRC_HOLD_MS) }
        dir?.let { holdDir = chosen(it, RECIRC_HOLD_MS) }
        rec?.let { holdRecirc = chosen(it, RECIRC_HOLD_MS) }
        _state.write { it.copy(autoOn = false, fanSpeed = level ?: it.fanSpeed, fanDirection = dir ?: it.fanDirection, recirc = rec ?: it.recirc, hvacOn = if (thenOff) false else it.hvacOn) }
        if (BuildConfig.MOCK) return
        ownCommand()
        scope.launch(profileJob.get() ?: kotlin.coroutines.EmptyCoroutineContext) {
            cycleLock.withLock {
                if (useLegacy) {
                    try {
                        LegacyCar.auto(false); delay(700)
                        fan?.let { LegacyCar.fan(it); delay(500) }
                        dir?.let { LegacyCar.direction(it); delay(500) }
                        rec?.let { LegacyCar.loop(it) }
                        if (thenOff) { delay(500); LegacyCar.power(false) }
                    } catch (e: Exception) { Log.w(TAG, "leave AUTO (old SDK): ${e.message}") }
                    dismissSaicClimateSoon(appContext, "after leaving AUTO from MG4Dash", OWN_COMMAND_WATCH_MS)
                    delay(500); refreshHvac(); return@withLock
                }
                val h = hvac ?: return@withLock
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
                Log.i(TAG, "AUTO left: fan ${_state.value.fanSpeed}, direction ${_state.value.fanDirection}, recirc ${_state.value.recirc}${if (thenOff) ", climate ${if (_state.value.hvacOn == true) "still on" else "off"}" else ""}")
            }
        }
    }
    fun toggleDefrostFront() { dropPendingDirection("front defrost"); val on = _state.value.defrostFront != true; showAtOnce(Toggle.DEFROST_FRONT, on); if (useLegacy) legacy("defrostFront") { LegacyCar.defrostFront(on) } else cycleTo("defrostFront", if (on) 1 else 0, 2,
        { it.frontDefrostStatus.asInt() }, { it.switchFrontDefrostStatus() }) }
    fun toggleDefrostRear() { val on = _state.value.defrostRear != true; showAtOnce(Toggle.DEFROST_REAR, on); if (useLegacy) legacy("defrostRear") { LegacyCar.defrostRear(on) } else cycleTo("defrostRear", if (on) 1 else 0, 2,
        { it.rearDefrostStatus.asInt() }, { it.switchRearDefrostStatus() }) }

    /** Air flow in AUTO mode (#65): 0 = high, 1 = medium, 2 = low, like the stock climate setting. */
    fun setAutoAirVolume(level: Int) = hvacSetting("autoAirVolume=$level", { it.copy(autoAirVolume = level) },
        { LegacyCar.setAutoAirVolume(level) }) { it.setAutoAirVolume(level) }
    /** Rear defrost on with the front (#65). */
    fun setDefrostLinked(on: Boolean) = hvacSetting("defrostLinked=$on", { it.copy(defrostLinked = on) },
        { LegacyCar.setDefrostLinked(on) }) { it.setDefrostLinkage(if (on) 0 else 1) }
    /** Climate following ECO mode (#65). */
    fun setEcoLinked(on: Boolean) = hvacSetting("ecoLinked=$on", { it.copy(ecoLinked = on) },
        { LegacyCar.setEcoLinked(on) }) { it.setEcoLinkage(if (on) 1 else 2) }

    private fun hvacSetting(label: String, mock: (VehicleState) -> VehicleState, old: () -> Boolean, action: (HvacService) -> Unit) {
        if (BuildConfig.MOCK) { _state.write { mock(it) }; return }
        if (useLegacy) legacy(label, old) else command(label, action)
    }

    /** The ECO button: the old SDK (SWI68, SWI133, SWI165) has no such command, the button did nothing there. */
    val ecoShown: Boolean get() = app.mg4dash.system.Firmware.family != app.mg4dash.system.Firmware.Family.LEGACY

    fun toggleEco() { val on = _state.value.ecoOn != true; showAtOnce(Toggle.ECO, on); cycleTo("eco", if (on) 1 else 0, 2,
        { it.ecoStatus.asInt() }, { it.switchEcoStatus() }) }

    /** Recirculation: recirculated (0) ↔ outside air (1); 3-state cycle, so 3 steps at most. */
    /**
     * 3-state recirculation: outside (1) → recirculated (0) → auto (2) → outside.
     * The SAIC command has no argument and moves one step; if the car does not offer
     * the auto state through this button, two steps go back to the start state (no change).
     */
    fun toggleRecirc() = setRecirc(nextRecirc(_state.value.recirc))

    fun setRecirc(target: Int) {
        if (target !in 0..2) return
        holdRecirc = chosen(target, RECIRC_HOLD_MS)
        recircTarget = target
        recircRequest = driveRequest.get()
        if (BuildConfig.MOCK) { _state.write { it.copy(recirc = target) }; return }
        _state.write { it.copy(recirc = target) }
        if (recircRunning.getAndSet(true)) return   // the steps under way go on to this last mode
        ownCommand()
        scope.launch {
            val front = if (useLegacy) ourFrontTask() else null
            var steps = 0
            try {
                cycleLock.withLock {
                    // One step at a time, rereading the car, towards the last mode chosen; 3 steps go round the cycle
                    while (true) {
                        if (recircRequest?.invoke() == false) break
                        val want = recircTarget ?: break
                        val h = hvac
                        val cur = if (h != null) safe { h.airCirculationStatus }?.takeIf { it >= 0 } else LegacyCar.loopMode()
                        if (cur == want) { Log.i(TAG, "SET recirc=$want reached ($steps step(s))"); break }
                        if (cur == null) { Log.w(TAG, "SET recirc=$want: state unreadable"); break }
                        if (steps >= 4) { Log.w(TAG, "SET recirc=$want NOT reached (read $cur)"); break }
                        try { if (h != null) h.switchAirCirculationStatus() else LegacyCar.loopStep() } catch (e: Exception) { Log.w(TAG, "SET recirc: ${e.message}"); break }
                        steps++
                        delay(400)
                    }
                }
            } finally { recircRunning.set(false) }
            if (useLegacy && steps > 0) dismissSaicClimateSoon(appContext, "after recirculation from MG4Dash", OWN_COMMAND_WATCH_MS)
            refreshHvac()
            front?.let { keepFront(it) }
        }
    }

    /** The recirculation mode the steps under way go to: the last one chosen. */
    @Volatile private var recircTarget: Int? = null
    @Volatile private var recircRequest: (() -> Boolean)? = null
    private val recircRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Temperature in 1° steps: LO, 18 to 32, HI (limits measured by MG4Control on A9).
     * From a half-degree value, the first press rounds in the requested direction.
     */
    fun stepTemp(direction: Int) {
        val cur = _state.value.driverTemp ?: return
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
    private fun sendTemp(target: Float) {
        holdTemp = chosen(target, HOLD_MS); ownTempAt = android.os.SystemClock.elapsedRealtime()
        _state.write { it.copy(driverTemp = target) }
        if (useLegacy) legacy("temp=$target") { LegacyCar.temp(Math.round(target)) }
        else { sentTemp(target); command("temp=$target") { it.setDriverTemperature(target) } }
    }

    fun stepFan(delta: Int) {
        val cur = _state.value.fanSpeed ?: return
        // Climate off: lowering the fan turned it back on (#34), only + starts it
        if (delta < 0 && _state.value.hvacOn != true) return
        // Climate off, "+": turn it back on like the power button, the car resumes its last fan
        // level instead of starting from 1 (#34)
        if (delta == 1 && _state.value.hvacOn != true) { togglePower(); return }
        val target = (cur + delta).coerceIn(VehicleState.FAN_MIN, VehicleState.FAN_MAX)
        if (target != cur || _state.value.autoOn == true) sendFan(target)
    }

    /** The fan level [target] shown at once, held and sent; the car leaves AUTO with it, so does the display. */
    private fun sendFan(target: Int) {
        holdFan = chosen(target, HOLD_MS)
        if (_state.value.autoOn == true) holds[Toggle.AUTO] = chosen(false, RECIRC_HOLD_MS)
        _state.write { it.copy(fanSpeed = target, autoOn = if (it.autoOn == true) false else it.autoOn) }
        if (useLegacy) legacy("fan=$target") { LegacyCar.fan(target) }
        else command("fan=$target") { it.setFanSpeed(target) }
    }

    /** The temperature gauge's slot [i] (17 slots: LO, the numbers, HI) as the set point to send. */
    internal fun tempForSlot(i: Int, slots: Int = 17): Float = when {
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

    /** Set point picked on the gauge (climate page): sent once, shown at once and held as with − / +. */
    fun setTempSlot(i: Int) = setTempValue(tempForSlot(i))

    /** A set point given as such (Keep climate on, #26): sent once, shown at once and held. */
    fun setTempValue(target: Float) {
        if (target != _state.value.driverTemp) sendTemp(target)
    }

    /**
     * The state from before a wheel press put back (the climate pop-up's held directions, 30/11), sent whatever the
     * state shown: the car's own step from the press is not read yet when the long press comes (about 0.4 s later),
     * so the shown value may still equal the target and a plain set would do nothing (2nd held press in a row).
     */
    fun restoreTemp(target: Float) = sendTemp(target)

    fun restoreFan(level: Int) = sendFan(level.coerceIn(VehicleState.FAN_MIN, VehicleState.FAN_MAX))

    /** AUTO back on, read from the car itself (not the state shown). */
    fun restoreAuto() {
        dropPendingDirection("auto")
        showAtOnce(Toggle.AUTO, true)
        if (useLegacy) legacy("auto") { LegacyCar.auto(true) } else cycleTo("auto", 1, 2, { it.autoStatus.asInt() }, { it.switchAutoStatus() })
    }

    /** Fan level picked on the gauge (1..11): climate off, it is turned on as with "+"; otherwise sent once and held. */
    fun setFanLevel(level: Int) {
        if (_state.value.hvacOn != true) { togglePower(); return }
        val target = level.coerceIn(VehicleState.FAN_MIN, VehicleState.FAN_MAX)
        if (target != _state.value.fanSpeed || _state.value.autoOn == true) sendFan(target)
    }

    /**
     * Air direction, 0–6 scale (MG4Control's AirFlow table). Idea from #251: the Simple pane steps through
     * the directions one touch at a time, and each step sent moved the flaps. Shown at once; a touch alone is sent at
     * once, the touches less than [DIR_SETTLE_MS] after the one before send only the last choice, that long after the
     * last touch (slow touches included, the owner, 22/12). A profile's direction is a single value: sent at once.
     */
    fun setFanDirection(value: Int) {
        if (value !in 0..6) return
        _state.write { it.copy(fanDirection = value) }
        if (profileJob.get() != null) {
            dropPendingDirection(null)
            holdDir = chosen(value, RECIRC_HOLD_MS)
            sendDirection(value)
            return
        }
        val now = clock()
        val quick = now - dirLastTouch < DIR_SETTLE_MS
        dirLastTouch = now
        dirPending?.let { dirHandler.removeCallbacks(it) }; dirPending = null
        if (!quick) { holdDir = chosen(value, RECIRC_HOLD_MS); sendDirection(value); return }
        holdDir = chosen(value, DIR_SETTLE_MS + RECIRC_HOLD_MS)
        val r = Runnable { dirPending = null; holdDir = chosen(value, RECIRC_HOLD_MS); sendDirection(value) }
        dirPending = r
        dirHandler.postDelayed(r, DIR_SETTLE_MS)
    }

    /** A direction still waiting is dropped, unsent, by what makes it wrong: AUTO set or left, power, front defrost. */
    private fun dropPendingDirection(why: String?) {
        val r = dirPending ?: return
        dirHandler.removeCallbacks(r); dirPending = null
        if (why != null) { holdDir = null; Log.i(TAG, "direction waiting dropped: $why") }
    }

    private fun sendDirection(value: Int) {
        testDirectionSent?.invoke(value)
        if (useLegacy) legacy("direction=$value") { LegacyCar.direction(value) }
        else command("direction=$value") { it.setFanDirection(value) }
    }

    /** Between the touches on the air direction that make one choice, and from the last one to its command. */
    internal const val DIR_SETTLE_MS = 1000L
    /** Lazy: plain JUnit tests load CarBridge without a main looper. */
    private val dirHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    @Volatile private var dirPending: Runnable? = null
    @Volatile private var dirLastTouch = Long.MIN_VALUE / 2
    /** Tests: each direction sent to the car. */
    @androidx.annotation.VisibleForTesting @Volatile internal var testDirectionSent: ((Int) -> Unit)? = null
    /** Tests: a new test starts with no direction touched. */
    @androidx.annotation.VisibleForTesting internal fun resetDirectionForTest() { dirPending?.let { dirHandler.removeCallbacks(it) }; dirPending = null; dirLastTouch = Long.MIN_VALUE / 2 }
}
