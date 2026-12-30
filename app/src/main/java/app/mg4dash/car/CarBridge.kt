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

    /** Last climate command sent by MG4Dash (elapsedRealtime). */
    @Volatile private var ownCommandAt = 0L
    /** Last set point sent by MG4Dash (elapsedRealtime). */
    @Volatile private var ownTempAt = 0L

    private val hvacGuard = SaicHvacWindowGuard(
        scope = scope,
        appContext = { appContext },
        stateFlow = _state.state,
        ownCommandAt = { ownCommandAt },
    )

    private val capabilities = CarCapabilityProber(
        appContext = { appContext },
        adapter = { adapter },
        state = { _state.value },
    )

    private val limitsProber = HvacLimitsProber(
        scope = scope,
        appContext = { appContext },
        adapter = { adapter },
        hvac = { hvac },
        state = { _state.value },
        clock = ::clock,
        ownCommandAt = { ownCommandAt },
        ownTempAt = { ownTempAt },
        writeHeldState = { _state.write { held(it) } },
        refreshHvac = ::refreshHvac,
    )

    private val useLegacy: Boolean get() = !BuildConfig.MOCK && hvac == null && LegacyCar.ready

    private val hvacCommands = CarHvacCommands(
        scope = scope,
        stateCell = _state,
        appContext = { appContext },
        hvac = { hvac },
        useLegacy = { useLegacy },
        clock = ::clock,
        profileJob = { profileJob.get() },
        driveRequest = { driveRequest.get() },
        ownCommand = ::ownCommand,
        onTempSent = { ownTempAt = android.os.SystemClock.elapsedRealtime() },
        onA9TempTarget = { limitsProber.sentTemp(it) },
        refreshHvac = ::refreshHvac,
        hvacGuard = hvacGuard,
        cycleSink = { cycleSink },
        legacy = ::legacy,
        command = ::command,
    )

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
        hvacGuard.watchSaicClimate(context.applicationContext)
        watchClimateWindow(context.applicationContext)
        hvacCommands.trackManualClimate(context.applicationContext)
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

    fun setHvac(on: Boolean) = hvacCommands.setHvac(on)
    internal fun legacyPowerSkip(read: Boolean?, on: Boolean) = hvacCommands.legacyPowerSkip(read, on)

    /** Doors locked? (stock SystemUI: 0 = open, 1 to 4 = locked). */
    fun doorsLocked(): Boolean? = lockedFrom(CarProps.readIntArea(VEHICLE_LOCK, 0x1000000))
    internal fun lockedFrom(raw: Int?): Boolean? = raw?.let { if (it in 1..4) true else if (it == 0) false else null }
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
    fun setForeground(foreground: Boolean) { fastPoll = foreground }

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
                capabilities.detectBatteryByVoltage()
                capabilities.detectOnePedal()
                capabilities.detectTowing()
            } catch (e: Exception) {
                Log.w(TAG, "poll: ${e.message}")
            }
            tick++
            delay(if (fastPoll) 1000L else 5000L)
        }
    }

    private inline fun <T> safe(block: () -> T): T? = try { block() } catch (_: Exception) { null }

    // ── Optimistic holds (delegated to CarHoldStore) ──
    internal const val ANSWER_MS = CarHoldStore.ANSWER_MS
    internal class Chosen<T>(value: T, at: Long, forMs: Long) : CarHoldStore.Chosen<T>(value, at, forMs)
    private fun held(s: VehicleState): VehicleState =
        CarHoldStore.held(s, clock(), limitsProber.probeShown, limitsProber.probing)
    internal fun nextRecirc(shown: Int?): Int = hvacCommands.nextRecirc(shown)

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
        if (read != s && clock() >= heatHoldUntil) _state.commit(reading, read)
        if (l != null) appContext?.let { c ->
            val sp = app.mg4dash.system.Prefs(c).raw
            if (!sp.getBoolean("heat_seen", false)) sp.edit().putBoolean("heat_seen", true).apply()
        }
    }

    /** Heated seat: step command (value 1) going off → 3 → 2 → 1 → off. */
    fun stepSeatHeat(left: Boolean) {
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

    /** Heated steering wheel: toggle (value 1), like the stock button. */
    fun toggleWheelHeat() {
        heatHoldUntil = clock() + 2_500
        _state.write { it.copy(wheelHeat = if (it.wheelHeat == 1) 0 else 1) }
        if (BuildConfig.MOCK) return
        scope.launch(profileJob.get() ?: kotlin.coroutines.EmptyCoroutineContext) {
            CarProps.setIntArea(WHEEL_HEAT, HEAT_AREA, 1, "heated wheel")
            delay(2_600); refreshHeating()
        }
    }

    // ── Capability & equipment probing (delegated to CarCapabilityProber) ──
    internal val DECLARED_HEAT_FIRMWARES get() = CarCapabilityProber.DECLARED_HEAT_FIRMWARES
    internal const val PREF_HEAT_SEAT = CarCapabilityProber.PREF_HEAT_SEAT
    internal const val PREF_HEAT_WHEEL = CarCapabilityProber.PREF_HEAT_WHEEL
    internal class DeclaredProbe(name: String, what: String = "heating declared") : CarCapabilityProber.DeclaredProbe(name, what) {
        companion object {
            const val STABLE_MS = CarCapabilityProber.DeclaredProbe.STABLE_MS
            const val MAX_TRIES = CarCapabilityProber.DeclaredProbe.MAX_TRIES
        }
    }
    internal fun VoltageReading(soc: Float?, volts: Float?, amps: Float?, chargeState: Int?, charging: Boolean) =
        CarCapabilityProber.VoltageReading(soc, volts, amps, chargeState, charging)
    fun heatingShown(context: Context): Boolean = capabilities.heatingShown(context)
    fun seatsShown(context: Context): Boolean = capabilities.seatsShown(context)
    fun wheelShown(context: Context): Boolean = capabilities.wheelShown(context)
    fun heatingKey(context: Context): Int = capabilities.heatingKey(context)
    internal fun seatsShown(setting: Int, batteryModel: Int, gen: Firmware.Gen?, exposed: Boolean, declared: Int?): Boolean =
        capabilities.seatsShown(setting, batteryModel, gen, exposed, declared)
    internal fun wheelShown(setting: Int, batteryModel: Int, gen: Firmware.Gen?, exposed: Boolean, declared: Int?): Boolean =
        capabilities.wheelShown(setting, batteryModel, gen, exposed, declared)
    internal fun heatingShown(setting: Int, batteryModel: Int, gen: Firmware.Gen?, exposed: Boolean): Boolean =
        capabilities.heatingShown(setting, batteryModel, gen, exposed)
    internal fun seatFromByte(b: Int?): Int? = capabilities.seatFromByte(b)
    internal fun wheelFromByte(b: Int?): Int? = capabilities.wheelFromByte(b)
    internal fun wheelFromService(v: Int?): Int? = capabilities.wheelFromService(v)
    internal fun lanePrefs() = capabilities.lanePrefs()
    internal fun towingDetected(legacy: Boolean): Boolean = capabilities.towingDetected(legacy)
    fun towingText(): String = capabilities.towingText()
    fun onePedalText(): String = capabilities.onePedalText()
    fun laneModesText(): String = capabilities.laneModesText()
    internal fun voltageStep(ctx: Context, now: Long, read: () -> CarCapabilityProber.VoltageReading) = capabilities.voltageStep(ctx, now, read)
    fun batteryByVoltageText(context: Context): String = capabilities.batteryByVoltageText(context)
    fun heatDeclaredText(context: Context): String = capabilities.heatDeclaredText(context)
    fun heatingConfig(): Pair<Int?, Int?> = capabilities.heatingConfig()

    // ── HVAC temperature range & limits probing (delegated to HvacLimitsProber) ──
    private fun rangePrefs() = appContext?.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE)
    internal fun learnRange(reported: Float?, sent: Float?, sentAgoMs: Long): Boolean? = limitsProber.learnRange(reported, sent, sentAgoMs)
    internal fun tempRange16to30(model: Int?, nation: Int?): Boolean? = limitsProber.tempRange16to30(model, nation)
    internal fun probeCandidates(legacy: Boolean, low: Boolean): List<Float> = limitsProber.probeCandidates(legacy, low)
    internal fun plausibleLimits(lo: Float, hi: Float) = limitsProber.plausibleLimits(lo, hi)
    internal fun probeMayStart(hvacOn: Boolean?, speed: Float?): Boolean = limitsProber.probeMayStart(hvacOn, speed)
    internal fun probeSwitchesOff(on: Boolean?, driverSince: Boolean): Boolean = limitsProber.probeSwitchesOff(on, driverSince)
    internal fun restoreAfterProbe(read: Float?, testValues: Collection<Float>, driverTemp: Boolean): Boolean =
        limitsProber.restoreAfterProbe(read, testValues, driverTemp)
    internal fun putBackAfterProbe(read: Float?, orig: Float, tested: Collection<Float>, driverTemp: Boolean): Boolean =
        limitsProber.putBackAfterProbe(read, orig, tested, driverTemp)

    /** The climate's state read now, off the regular poll (the climate pop-up follows on and off at once, 04/12). */
    fun refreshHvacNow() {
        scope.launch { try { refreshHvac() } catch (e: Exception) { Log.w(TAG, "climate now: ${e.message}") } }
    }

    private fun refreshHvac() {
        if (hvac != null) { limitsProber.detectTempRange(); capabilities.detectHeatEquipment(); capabilities.detectLaneConfig() }
        val h = hvac ?: run {
            if (Firmware.family != Firmware.Family.A9) {
                val reading = _state.begin()
                val previous = reading.before
                val read = LegacyCar.readHvac(previous)
                if (read !== previous) observedClimate = Reading(read)
                _state.commit(reading, read) { held(it) }
                limitsProber.afterHvacRead(legacy = true)
            }
            return
        }
        refreshA9Hvac(h)
        limitsProber.afterHvacRead(legacy = false)
    }

    private fun refreshA9Hvac(h: HvacService) {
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
            driverTemp = safe { h.driverTemperature }?.takeIf { !it.isNaN() && it > 0f }.also { limitsProber.learnFrom(it) },
            outsideTemp = safe { h.outSideTemperature }?.takeIf { !it.isNaN() && it > -60f && it < 70f },
            defrostFront = safe { h.frontDefrostStatus },
            defrostRear = safe { h.rearDefrostStatus },
            ecoOn = safe { h.ecoStatus },
            autoAirVolume = safe { h.autoAirVolume }?.takeIf { it in 0..2 },
            defrostLinked = safe { h.defrostLinkage }?.takeIf { it in 0..1 }?.let { it == 0 },
            ecoLinked = safe { h.ecoLinkage }?.takeIf { it in 1..2 }?.let { it == 1 },
        )
        observedClimate = Reading(read)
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
            connected = adapter != null || LegacyCar.ready,
            batteryPercent = e?.let { safe { it.chargePercentChange } }?.takeIf { it in 0..100 } ?: s.batteryPercent,
            rangeKm = e?.let { safe { it.currentRange } }?.takeIf { it in 0..2000 } ?: s.rangeKm,
            chargeStatus = e?.let { safe { it.chargeStatus } } ?: s.chargeStatus,
            chargeRemainMin = e?.let { safe { it.chargingRemainTime } } ?: s.chargeRemainMin,
            chargeCtrl = e?.let { safe { it.chargeCtrlStatus } } ?: s.chargeCtrl,
            dischargeCtrl = e?.let { safe { it.disChargeCtrl } } ?: s.dischargeCtrl,
            dischargeRemainMin = e?.let { safe { it.disChargingRemainTime } } ?: s.dischargeRemainMin,
            enduranceMode = if (pending.containsKey("enduranceMode")) s.enduranceMode else v?.let { safe { it.enduranceMode } } ?: s.enduranceMode,
            speedLimitSound = v?.let { safe { it.speedLimitSoundMode } } ?: s.speedLimitSound,
            odometerKm = odometer(g?.let { safe { it.totalMileage } }, s.odometerKm),
            speedKmh = g?.let { safe { it.latestSpeed } } ?: s.speedKmh,
        )
        _state.commit(reading, read)
        if (!BuildConfig.MOCK) {
            val precise = (CarProps.getFloat(0x2160f404) ?: CarProps.readFloatArea(0x2160f404, 0x1000000))?.takeIf { it in 0.1f..100f }
            if (precise != _state.value.socPrecise) _state.write { it.copy(socPrecise = precise) }
        }
        if (e == null || v == null || g == null) refreshFromProps()
        if (e == null && Firmware.family != Firmware.Family.A9) readInto(LegacyCar::readCharging)
        if (v == null && Firmware.family == Firmware.Family.LEGACY) readInto(LegacyCar::readDriving)
        if (!BuildConfig.MOCK) refreshDrive()
    }

    /** Fallback common to all firmwares: CarPropertyManager measurements (only fills what services missed). */
    private fun refreshFromProps() {
        val reading = _state.begin()
        val s = reading.before
        val area = 0x1000000
        fun i(id: Int) = CarProps.readIntArea(id, area)
        fun f(id: Int) = CarProps.readFloatArea(id, area)?.takeIf { it.isFinite() && it != 82.3f && it != 511.5f }
        val soc = f(0x2160f404)?.takeIf { it in 0f..100f }?.let { Math.round(it) }
        val range = i(0x2140f41c)?.takeIf { it in 1..1500 }
        val raw = i(0x2140f409)
        val dc = i(CarProps.PLUG_DC)?.takeIf { it != 0 && it != 1023 } != null
        val ac = i(CarProps.PLUG_AC)?.takeIf { it != 0 && it != 1023 } != null
        val status = when { raw != null && raw in 1..15 -> raw; dc || ac -> 7; else -> 0 }
        val noEv = ev == null
        fun fresh(prop: Int?, cur: Int?): Int? = if (vs == null) prop ?: cur else cur ?: prop
        val read = s.copy(
            connected = s.connected || soc != null,
            batteryPercent = if (noEv) soc ?: s.batteryPercent else s.batteryPercent ?: soc,
            rangeKm = if (noEv) range ?: s.rangeKm else s.rangeKm ?: range,
            chargeStatus = if (ev == null) status else s.chargeStatus,
            odometerKm = odometer(i(0x21401566), s.odometerKm),
            speedLimitSound = fresh((i(0x2140a1ba) ?: i(0x2140a1b4))?.takeIf { it in 0..3 }, s.speedLimitSound),
            speedKmh = if (general != null) s.speedKmh else
                (CarProps.readFloatArea(0x11600207, 0x1000000) ?: CarProps.readFloatArea(0x11600207, 0))
                    ?.takeIf { !it.isNaN() }?.let { Math.abs(it) }?.takeIf { it < 300f } ?: s.speedKmh,
        )
        _state.commit(reading, read)
    }

    private inline fun readInto(reader: (VehicleState) -> VehicleState) {
        val r = _state.begin()
        val read = reader(r.before)
        if (read !== r.before) _state.commit(r, read)
    }

    /** Odometer [read] now (service or property), never below the [current] one (#102). */
    internal fun odometer(read: Int?, current: Int?): Int? = read?.takeIf { it > 0 && (current == null || it >= current) } ?: current

    // ── Legacy climate & SAIC "hvac page" guard (delegated to SaicHvacWindowGuard) ──
    private fun legacy(label: String, action: () -> Boolean) {
        ownCommand()
        scope.launch(profileJob.get() ?: kotlin.coroutines.EmptyCoroutineContext) {
            val front = hvacGuard.ourFrontTask()
            val ok = try { action() } catch (e: Exception) { Log.w(TAG, "SET $label: ${e.message}"); false }
            Log.i(TAG, "SET $label (old SDK) → $ok")
            if (ok) hvacGuard.dismissSaicClimateSoon(appContext, "after a climate command from MG4Dash", OWN_COMMAND_WATCH_MS)
            android.os.Handler(android.os.Looper.getMainLooper()).post { fullscreenRecovery?.afterClimateAction("after climate command $label") }
            delay(300); refreshHvac(); hvacGuard.keepFront(front)
            delay(700); refreshHvac(); hvacGuard.keepFront(front)
            delay(1000); hvacGuard.keepFront(front)
        }
    }

    internal const val START_WATCH_MS = SaicHvacWindowGuard.START_WATCH_MS
    internal const val TURN_ON_WATCH_MS = SaicHvacWindowGuard.TURN_ON_WATCH_MS
    internal const val SCREEN_ON_WATCH_MS = SaicHvacWindowGuard.SCREEN_ON_WATCH_MS
    internal const val OWN_COMMAND_WATCH_MS = SaicHvacWindowGuard.OWN_COMMAND_WATCH_MS
    internal const val KEY_WATCH_MS = SaicHvacWindowGuard.KEY_WATCH_MS
    internal const val HVAC_LANDED_Y = SaicHvacWindowGuard.HVAC_LANDED_Y

    internal fun climatePageWatch(prev: Boolean?, on: Boolean?, now: Long, ownCommandAt: Long): Long? =
        hvacGuard.climatePageWatch(prev, on, now, ownCommandAt)

    /** A climate command leaves: noted; one that is not a profile's is the driver's (#179: the climate put back stops). */
    private fun ownCommand() {
        ownCommandAt = android.os.SystemClock.elapsedRealtime()
        if (profileJob.get() == null) app.mg4dash.system.ClimateAtStop.userTouched("MG4Dash")
    }

    private fun watchClimateWindow(ctx: Context) {
        if (Firmware.family == Firmware.Family.A9) return
        hvacGuard.watchClimateState(ctx)
        // #112: the screen lit again (driver back in the car) with the climate on, the page can come then too
        try {
            ctx.registerReceiver(object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context?, i: android.content.Intent?) {
                    // Lit by someone else (a touch, a key, the car): nothing left for a relaunch to undo (#203)
                    markDisplayOff(rangePrefs(), false)
                    if (_state.value.hvacOn == true) hvacGuard.watchPageFor(SCREEN_ON_WATCH_MS, "screen on, climate on")
                }
            }, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_ON))
        } catch (e: Throwable) { Log.w(TAG, "climate page screen watch: ${e.message}") }
    }

    @androidx.annotation.VisibleForTesting internal var windowDumpForTest: (() -> List<String>?)?
        get() = hvacGuard.windowDumpForTest
        set(value) { hvacGuard.windowDumpForTest = value }
    @androidx.annotation.VisibleForTesting internal var hvacCloseForTest: ((Context, Boolean) -> Boolean)?
        get() = hvacGuard.hvacCloseForTest
        set(value) { hvacGuard.hvacCloseForTest = value }
    @androidx.annotation.VisibleForTesting internal var midSlideStepMs: Long
        get() = hvacGuard.midSlideStepMs
        set(value) { hvacGuard.midSlideStepMs = value }

    fun onPhysicalClimateKey(ctx: Context, long: Boolean) = hvacGuard.onPhysicalClimateKey(ctx, long)
    internal fun saicHvacTopY(lines: List<String>): Int? = hvacGuard.saicHvacTopY(lines)
    internal fun needsMidSlidePulses(topY: Int?): Boolean = hvacGuard.needsMidSlidePulses(topY)
    internal fun isSaicHvacShown(lines: List<String>): Boolean = hvacGuard.isSaicHvacShown(lines)
    fun onAppFocusChanged(activity: android.app.Activity, focused: Boolean) = hvacGuard.onAppFocusChanged(activity, focused)
    fun onWindowFocusChanged(token: Any, focused: Boolean) = hvacGuard.onWindowFocusChanged(token, focused)
    internal fun appWindowFocused(): Boolean = hvacGuard.appWindowFocused()
    fun onAppFocusLost(ctx: Context) = hvacGuard.onAppFocusLost(ctx)
    internal fun onAppFocusLostCheck(ctx: Context, family: Firmware.Family): kotlinx.coroutines.Job? = hvacGuard.onAppFocusLostCheck(ctx, family)
    @androidx.annotation.VisibleForTesting internal fun resetFocusWatchForTest() = hvacGuard.resetFocusWatchForTest()

    private fun command(label: String, action: (HvacService) -> Unit) {
        if (BuildConfig.MOCK) { MockCar.command(label, _state); return }
        ownCommand()
        scope.launch(profileJob.get() ?: kotlin.coroutines.EmptyCoroutineContext) {
            val h = hvac ?: run { Log.w(TAG, "$label ignored: climate not connected"); return@launch }
            try { action(h); Log.i(TAG, "SET $label → ok") }
            catch (e: Exception) { Log.w(TAG, "SET $label → failed: ${e.message}") }
            delay(300); refreshHvac()
            delay(700); refreshHvac()
        }
    }

    // ── Charging and V2L: chargeCtrl(1) = start, chargeCtrl(2) = stop; likewise disChargeCtrl ──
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

    internal const val PREF_DISPLAY_OFF = "dash_display_off"
    internal const val PREF_DISPLAY_OFF_BOOT = "dash_display_off_boot"

    private fun bootCount(): Int = try {
        appContext?.let { android.provider.Settings.Global.getInt(it.contentResolver, android.provider.Settings.Global.BOOT_COUNT) } ?: -1
    } catch (_: Exception) { -1 }

    internal fun markDisplayOff(p: android.content.SharedPreferences?, off: Boolean, boot: Int = bootCount()) {
        if (p == null || p.getBoolean(PREF_DISPLAY_OFF, false) == off && (!off || p.getInt(PREF_DISPLAY_OFF_BOOT, -1) == boot)) return
        if (p.getBoolean("valet_mode", false)) return
        p.edit().putBoolean(PREF_DISPLAY_OFF, off).putInt(PREF_DISPLAY_OFF_BOOT, boot).apply()
    }

    internal fun restoreDisplayAtStart(p: android.content.SharedPreferences?, boot: Int = bootCount()): Boolean =
        p?.getBoolean(PREF_DISPLAY_OFF, false) == true && p.getInt(PREF_DISPLAY_OFF_BOOT, -2) == boot

    private fun setDisplayLegacy(on: Boolean): Boolean {
        val ctx = appContext ?: return false
        val intent = Intent(if (on) "com.saicmotor.screen.on" else "com.saicmotor.screen.off")
            .putExtra("pid", android.os.Process.myPid())
        if (on) intent.putExtra("trans", false) else intent.putExtra("showTime", false).putExtra("theme", 0)
        return try { ctx.sendBroadcast(intent); Log.i(TAG, "screen ${if (on) "on" else "off"} (SystemUI)"); true }
        catch (e: Exception) { Log.w(TAG, "screen: ${e.message}"); false }
    }

    /** ESC active? 1 = active, 0 = off (VEHICLE_ESP). null if the car does not say. */
    fun escActive(): Boolean? {
        if (BuildConfig.MOCK) return mockEsc
        val v = CarProps.readIntArea(VEHICLE_ESP, 0x1000000) ?: CarProps.readIntArea(TCS_OPNG_MD, 0x1000000)
            ?: return if (Firmware.family == Firmware.Family.LEGACY) LegacyCar.escActive() else null
        return v != 0
    }
    private var mockEsc = true

    fun toggleEsc() {
        if (BuildConfig.MOCK) { mockEsc = !mockEsc; return }
        if (CarProps.readIntArea(VEHICLE_ESP, 0x1000000) == null && Firmware.family == Firmware.Family.LEGACY) {
            Log.i(TAG, "ESC (old SDK): ${LegacyCar.toggleEsc()}"); return
        }
        val ok = CarProps.setIntArea(VEHICLE_ESP, 0x1000000, 1, "ESC (press)")
        Log.i(TAG, "ESC: command sent → $ok, state before: ${escActive()}")
    }
    private const val VEHICLE_ESP = 289421317       // 0x11403805
    private const val TCS_OPNG_MD = 289421343       // 0x1140381f

    // ── Driving settings (MG4Control's commands, see DriveSettings) ──
    private val pending = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Long>>()
    private val refusals = java.util.concurrent.ConcurrentHashMap<String, Int>()
    internal fun refusals(field: String): Int = refusals[field] ?: 0
    private val before = java.util.concurrent.ConcurrentHashMap<String, Int>()
    internal const val PENDING_MS = 7000L
    internal const val DRIVE_DEBOUNCE_MS = 350L
    private val driveJobs = HashMap<String, kotlinx.coroutines.Job>()
    private val _drivePending = MutableStateFlow<Set<String>>(emptySet())
    val drivePending: StateFlow<Set<String>> = _drivePending
    private val _driveRefused = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    val driveRefused: kotlinx.coroutines.flow.SharedFlow<String> = _driveRefused

    private fun VehicleState.drive(field: String): Int? = when (field) {
        "driveMode" -> driveMode; "regenLevel" -> regenLevel; "onePedal" -> onePedal; "steeringMode" -> steeringMode
        "brakePedalMode" -> brakePedalMode; "cruiseMode" -> cruiseMode; "lasMode" -> lasMode; "fcwState" -> fcwState; "fcwBrakeMode" -> fcwBrakeMode; "enduranceMode" -> enduranceMode; "tsr" -> tsr; "udw" -> udw; "autoHighBeam" -> autoHighBeam; "overSpeedSound" -> overSpeedSound
        else -> assist[DriveSettings.Assist.byName[field]]
    }

    private fun VehicleState.drive(field: String, v: Int?): VehicleState = when (field) {
        "driveMode" -> copy(driveMode = v); "regenLevel" -> copy(regenLevel = v); "onePedal" -> copy(onePedal = v)
        "steeringMode" -> copy(steeringMode = v); "brakePedalMode" -> copy(brakePedalMode = v); "lasMode" -> copy(lasMode = v)
        "cruiseMode" -> copy(cruiseMode = v)
        "fcwState" -> copy(fcwState = v); "fcwBrakeMode" -> copy(fcwBrakeMode = v); "enduranceMode" -> copy(enduranceMode = v)
        "tsr" -> copy(tsr = v); "udw" -> copy(udw = v); "autoHighBeam" -> copy(autoHighBeam = v); "overSpeedSound" -> copy(overSpeedSound = v)
        else -> DriveSettings.Assist.byName[field]?.let { option ->
            if (v != null && assist[option] != v) copy(assist = assist + (option to v)) else this
        } ?: this
    }

    private val driveFields = listOf("driveMode", "regenLevel", "onePedal", "steeringMode", "brakePedalMode", "cruiseMode", "lasMode", "fcwState", "fcwBrakeMode", "tsr", "udw", "autoHighBeam", "overSpeedSound", "enduranceMode") + DriveSettings.Assist.byName.keys

    internal fun quietlyRefused(key: String) = key == "onePedal"

    private fun refreshDrive() {
        val read = DriveSettings.read(_state.value)
        observedDriving = Reading(read)
        var refused: String? = null
        _state.write { cur -> settle(cur, read, clock()).let { (s, r) -> refused = r; s } }
        _drivePending.value = pending.keys.toSet()
        refused?.let {
            Log.w(TAG, "SET $it not confirmed by the car")
            if (!quietlyRefused(it)) _driveRefused.tryEmit(it)
        }
    }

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

    internal fun pendingUntil(): Long = clock() + PENDING_MS
    internal fun settleNow(read: VehicleState): Pair<VehicleState, String?> = settle(_state.value, read, clock())
    internal fun setPending(field: String, value: Int, until: Long) { pending[field] = value to until; _drivePending.value = pending.keys.toSet() }
    internal fun keepBefore(field: String, value: Int?) { if (value != null) before[field] = value else before.remove(field) }
    internal fun clearPending() { pending.clear(); before.clear(); _drivePending.value = emptySet() }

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

    fun setDriveMode(mode: Int) = drive("drive mode $mode", mapOf("driveMode" to mode)) { DriveSettings.setDriveMode(mode) }
    fun setRegenLevel(level: Int) = drive("regen $level", mapOf("regenLevel" to level, "onePedal" to 0)) { DriveSettings.setRegenLevel(level) }
    fun setOnePedal() = drive("one pedal", mapOf("onePedal" to 1)) { DriveSettings.setRegenLevel(DriveSettings.REGEN_ONE_PEDAL) }
    fun toggleOnePedal() {
        if (!OnePedalConfig.offered()) return
        val on = _state.value.onePedal != 1
        drive("one pedal $on", mapOf("onePedal" to if (on) 1 else 0)) { DriveSettings.setOnePedal(on) }
    }
    fun setSteering(index: Int) {
        val v = DriveSettings.customValue(DriveSettings.Custom.STEERING, index) ?: return
        drive("steering $index", mapOf("steeringMode" to v)) { DriveSettings.setCustom(DriveSettings.Custom.STEERING, index) }
    }
    fun setBrakePedal(index: Int) {
        val v = DriveSettings.customValue(DriveSettings.Custom.PEDAL, index) ?: return
        drive("brake pedal $index", mapOf("brakePedalMode" to v)) { DriveSettings.setCustom(DriveSettings.Custom.PEDAL, index) }
    }
    fun setEndurance(on: Boolean) = drive("energy saving $on", mapOf("enduranceMode" to if (on) 1 else 0)) { DriveSettings.setEndurance(on) }
    fun setCruiseMode(mode: Int) {
        if (mode !in CruiseMode.CHOICES) return
        drive("cruise control $mode", mapOf("cruiseMode" to mode)) { DriveSettings.setCruiseMode(mode) }
    }
    fun setLaneMode(mode: Int) = drive("lane keeping $mode", mapOf("lasMode" to mode)) { DriveSettings.setLaneMode(mode) }
    fun setAssist(option: DriveSettings.Assist, value: Int) {
        if (value !in option.levels || (!BuildConfig.MOCK && !option.supported(Firmware.gen))) return
        if (option.isLaneWarning && option !in _state.value.assist && option !in _state.value.assistUnknown) return
        drive(option.name, mapOf(option.name to value)) { DriveSettings.setAssist(option, value) }
    }
    fun setFcw(choice: Int) {
        drive("front collision $choice", if (choice == 0) mapOf("fcwState" to 1) else mapOf("fcwState" to 2, "fcwBrakeMode" to choice)) {
            DriveSettings.setFcw(choice, DriveSettings.fcwState())
        }
    }
    fun setTsr(on: Boolean) = drive("sign recognition $on", mapOf("tsr" to if (on) 1 else 0)) { DriveSettings.setTsr(on) }
    fun setOverSpeedSound(on: Boolean) = drive("overspeed beep $on", mapOf("overSpeedSound" to if (on) 1 else 0)) { DriveSettings.setOverSpeedSound(on) }
    fun setUdw(on: Boolean) = drive("drowsiness warning $on", mapOf("udw" to if (on) 1 else 0)) { DriveSettings.setUdw(on) }
    fun setAutoHighBeam(on: Boolean) = drive("auto high beam $on", mapOf("autoHighBeam" to if (on) 1 else 0)) { DriveSettings.setAutoHighBeam(on) }

    fun startCharge() = evCommand("startCharge") { it.chargeCtrl(1) }
    fun stopCharge() = evCommand("stopCharge") { it.chargeCtrl(2) }
    fun startV2L() = evCommand("startV2L") { it.disChargeCtrl(1) }
    fun stopV2L() = evCommand("stopV2L") { it.disChargeCtrl(2) }

    // ── Climate commands (delegated to CarHvacCommands) ──
    fun togglePower() = hvacCommands.togglePower()
    fun toggleAc() = hvacCommands.toggleAc()
    fun startInAuto() = hvacCommands.startInAuto()
    fun toggleAuto() = hvacCommands.toggleAuto()
    fun manualThenOff() = hvacCommands.manualThenOff()
    fun toggleDefrostFront() = hvacCommands.toggleDefrostFront()
    fun toggleDefrostRear() = hvacCommands.toggleDefrostRear()
    fun setAutoAirVolume(level: Int) = hvacCommands.hvacSetting("autoAirVolume=$level", { it.copy(autoAirVolume = level) },
        { LegacyCar.setAutoAirVolume(level) }) { it.setAutoAirVolume(level) }
    fun setDefrostLinked(on: Boolean) = hvacCommands.hvacSetting("defrostLinked=$on", { it.copy(defrostLinked = on) },
        { LegacyCar.setDefrostLinked(on) }) { it.setDefrostLinkage(if (on) 0 else 1) }
    fun setEcoLinked(on: Boolean) = hvacCommands.hvacSetting("ecoLinked=$on", { it.copy(ecoLinked = on) },
        { LegacyCar.setEcoLinked(on) }) { it.setEcoLinkage(if (on) 1 else 2) }
    val ecoShown: Boolean get() = Firmware.family != Firmware.Family.LEGACY
    fun toggleEco() = hvacCommands.toggleEco()
    fun toggleRecirc() = hvacCommands.toggleRecirc()
    fun setRecirc(target: Int) = hvacCommands.setRecirc(target)
    fun stepTemp(direction: Int) = hvacCommands.stepTemp(direction)
    fun stepFan(delta: Int) = hvacCommands.stepFan(delta)
    internal fun tempForSlot(i: Int, slots: Int = 17): Float = hvacCommands.tempForSlot(i, slots)
    val tempSlots: Int get() = hvacCommands.tempSlots
    fun slotOf(t: Float, slots: Int = tempSlots): Int = hvacCommands.slotOf(t, slots)
    fun setTempSlot(i: Int) = setTempValue(tempForSlot(i))
    fun setTempValue(target: Float) { if (target != _state.value.driverTemp) hvacCommands.sendTemp(target) }
    fun restoreTemp(target: Float) = hvacCommands.sendTemp(target)
    fun restoreFan(level: Int) = hvacCommands.sendFan(level.coerceIn(VehicleState.FAN_MIN, VehicleState.FAN_MAX))
    fun restoreAuto() = hvacCommands.restoreAuto()
    fun setFanLevel(level: Int) = hvacCommands.setFanLevel(level)
    fun setFanDirection(value: Int) = hvacCommands.setFanDirection(value)

    internal const val DIR_SETTLE_MS = CarHvacCommands.DIR_SETTLE_MS
    @androidx.annotation.VisibleForTesting internal var testDirectionSent: ((Int) -> Unit)?
        get() = hvacCommands.testDirectionSent
        set(value) { hvacCommands.testDirectionSent = value }
    @androidx.annotation.VisibleForTesting internal fun resetDirectionForTest() = hvacCommands.resetDirectionForTest()
}
