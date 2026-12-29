package app.mg4dash.car

import android.content.Context
import android.os.SystemClock
import app.mg4dash.BuildConfig
import app.mg4dash.energy.BatteryByVoltage
import app.mg4dash.system.BatteryStore
import app.mg4dash.system.Firmware
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import java.util.Locale

/**
 * Vehicle capability / calibration probing extracted from `CarBridge`:
 * lane keeping modes, one-pedal driving, towing mode, heated seats & steering wheel,
 * pack voltage battery identification, and compatibility-report formatters.
 */
internal class CarCapabilityProber(
    private val appContext: () -> Context?,
    private val adapter: () -> AdapterService?,
    private val state: () -> VehicleState,
) {
    /**
     * One declared value made sure of: CarAdapter reads the calibration once, when it starts, and keeps its defaults
     * (seats 0 = "fitted", wheel 1) if that read failed (CarInfoDataStore l. 29 / 56, requestInfo l. 114). A value is
     * kept only when the service and the raw byte agree, twice, [STABLE_MS] apart; [MAX_TRIES] readings at most
     * per process, then the kept value (or the battery rule) stays.
     */
    open class DeclaredProbe(private val name: String, private val what: String = "heating declared") {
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

    data class VoltageReading(val soc: Float?, val volts: Float?, val amps: Float?, val chargeState: Int?, val charging: Boolean)

    private val ldwProbe = DeclaredProbe("LDW byte", "lane config")
    private val modelProbe = DeclaredProbe("car model", "lane config")
    private val onePedalProbe = DeclaredProbe("byte", "one pedal config")
    private val towingProbe = DeclaredProbe("byte", "towing config")
    private val seatProbe = DeclaredProbe("seats")
    private val wheelProbe = DeclaredProbe("wheel")

    @Volatile private var voltageProbe: BatteryByVoltage.Probe? = null
    @Volatile private var lastVoltageReading = "none"

    /** Heating equipment declared by the car (A9): seats, wheel; null if unknown. */
    fun heatingConfig(): Pair<Int?, Int?> {
        val b = try { adapter()?.queryClient(2) } catch (_: Exception) { null } ?: return null to null
        val c = ConfigService(b)
        return (try { c.seatHeatingConfig } catch (_: Exception) { null }) to (try { c.steeringWheelHeatConfig } catch (_: Exception) { null })
    }

    /** Seats or wheel shown: the climate blocks that hold both. */
    fun heatingShown(context: Context): Boolean = seatsShown(context) || wheelShown(context)

    fun seatsShown(context: Context): Boolean {
        val p = Prefs(context)
        return seatsShown(p.heatedSeats, p.batteryModel, Firmware.gen, heatExposed(p), declaredHeat(p, PREF_HEAT_SEAT))
    }

    fun wheelShown(context: Context): Boolean {
        val p = Prefs(context)
        return wheelShown(p.heatedSeats, p.batteryModel, Firmware.gen, heatExposed(p), declaredHeat(p, PREF_HEAT_WHEEL))
    }

    /** What the home screen was built with: 1 seats, 2 wheel (a change rebuilds it). */
    fun heatingKey(context: Context): Int = (if (seatsShown(context)) 1 else 0) + (if (wheelShown(context)) 2 else 0)

    private fun heatExposed(p: Prefs) = state().seatHeatL != null || p.raw.getBoolean("heat_seen", false)
    private fun declaredHeat(p: Prefs, key: String) = p.raw.getInt(key, -1).takeIf { it >= 0 }

    /** Seats: the stock climate hides them on 2 (0xff unreadable byte, taken as 2 by CarAdapter). */
    fun seatsShown(setting: Int, batteryModel: Int, gen: Firmware.Gen?, exposed: Boolean, declared: Int?): Boolean = when {
        setting == 1 -> true
        setting == 2 -> false
        gen in DECLARED_HEAT_FIRMWARES && declared != null -> (declared and 0xff) !in setOf(2, 0xff)
        else -> heatingShown(0, batteryModel, gen, exposed)
    }

    /** Wheel: the stock climate shows it on 0 only. */
    fun wheelShown(setting: Int, batteryModel: Int, gen: Firmware.Gen?, exposed: Boolean, declared: Int?): Boolean = when {
        setting == 1 -> true
        setting == 2 -> false
        gen in DECLARED_HEAT_FIRMWARES && declared != null -> declared == 0
        else -> heatingShown(0, batteryModel, gen, exposed)
    }

    /** [setting] 1 shown, 2 hidden, otherwise automatic; [exposed]: the car reads them (or did once). */
    fun heatingShown(setting: Int, batteryModel: Int, gen: Firmware.Gen?, exposed: Boolean): Boolean = when (setting) {
        1 -> true
        2 -> false
        else -> BuildConfig.MOCK && batteryModel != 51 || gen in HEATED_FIRMWARES || batteryModel in listOf(64, 77) && exposed
    }

    /** The seats' byte 0x21704202 as the service gives it (0xff, unreadable, is 2: CarAdapter fetchSeatHeatConfigData). */
    fun seatFromByte(b: Int?): Int? = b?.let { val v = it and 0xff; if (v == 0xff) 2 else v }

    /**
     * The wheel's byte 0x21704211 (CAL_AUDIO in the SDK, read for the wheel by CarAdapter fetchSteeringWheelHeatConfigData
     * l. 887-898: the first byte as it is, signed, so 0xff gives -1; an empty array or an error leaves its default 1).
     * Kept from 0 to 255 here, the service's value too ([wheelFromService]): a stable 0xff is kept and hides the wheel.
     */
    fun wheelFromByte(b: Int?): Int? = b?.and(0xff)
    fun wheelFromService(v: Int?): Int? = v?.and(0xff)

    fun lanePrefs() = if (BuildConfig.MOCK) null else appContext()?.let { Prefs(it).raw }

    /**
     * The lane keeping configuration as the stock settings app reads it ([LaneModes]): the LDW byte from the service and
     * from the property agreeing, the car model stable; kept (written only when it changes), an earlier session's kept.
     */
    fun detectLaneConfig() {
        if (BuildConfig.MOCK || Firmware.gen !in DECLARED_HEAT_FIRMWARES) return
        val now = SystemClock.elapsedRealtime()
        if (!ldwProbe.due(now) && !modelProbe.due(now)) return
        val ctx = appContext() ?: return
        if (Maintenance.blocks(ctx, "LaneConfig")) return
        val cfg = try { adapter()?.queryClient(2)?.let { ConfigService(it) } } catch (_: Exception) { null }
        val sp = Prefs(ctx).raw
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

    /** One-pedal driving fitted ([OnePedalConfig]): the byte stable over [DeclaredProbe.STABLE_MS], kept. All firmwares. */
    fun detectOnePedal() {
        if (BuildConfig.MOCK) return
        val now = SystemClock.elapsedRealtime()
        if (!onePedalProbe.due(now)) return
        val ctx = appContext() ?: return
        if (Maintenance.blocks(ctx, "OnePedalConfig")) return
        val byte = OnePedalConfig.fromBytes(CarProps.readBytes(OnePedalConfig.ID))
        onePedalProbe.step(now, byte, byte)?.let { v ->
            val sp = Prefs(ctx).raw
            if (sp.getInt(OnePedalConfig.PREF, -1) != v) { sp.edit().putInt(OnePedalConfig.PREF, v).apply(); Log.i(TAG, "one pedal config kept: $v") }
            OnePedalConfig.kept(v)
        }
    }

    /**
     * Towing mode offered ([TowingMode], parking sensors fitted): the byte stable over [DeclaredProbe.STABLE_MS], kept.
     * Not on the older firmwares (LEGACY): SWI68 R46 reads 255 there, which would hide the tile, while towing mode goes
     * through the switch (setTowingModeSwitch, #214); the tile stays offered.
     */
    fun detectTowing() {
        if (BuildConfig.MOCK || !towingDetected(TowingMode.legacy())) return
        val now = SystemClock.elapsedRealtime()
        if (!towingProbe.due(now)) return
        val ctx = appContext() ?: return
        if (Maintenance.blocks(ctx, "TowingMode")) return
        val byte = TowingMode.fromBytes(CarProps.readBytes(TowingMode.CONFIG))
        towingProbe.step(now, byte, byte)?.let { v ->
            val sp = Prefs(ctx).raw
            if (sp.getInt(TowingMode.PREF, -1) != v) { sp.edit().putInt(TowingMode.PREF, v).apply(); Log.i(TAG, "towing config kept: $v") }
            TowingMode.kept(v)
        }
    }

    /** Whether the towing byte is read and kept on this firmware family: not on LEGACY ([detectTowing]). */
    fun towingDetected(legacy: Boolean): Boolean = !legacy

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

    /** The equipment the car declares, made sure of over the existing refreshes, kept (written only when it changes). */
    fun detectHeatEquipment() {
        if (BuildConfig.MOCK || Firmware.gen !in DECLARED_HEAT_FIRMWARES) return
        val now = SystemClock.elapsedRealtime()
        if (!seatProbe.due(now) && !wheelProbe.due(now)) return
        val ctx = appContext() ?: return
        if (Maintenance.blocks(ctx, "HeatEquipment")) return
        val (seatSvc, wheelSvc) = heatingConfig()
        fun byte(id: Int) = CarProps.readBytesArea(id, 0x1000000)?.firstOrNull()?.toInt()
        val sp = Prefs(ctx).raw
        fun keep(key: String, v: Int) {
            if (sp.getInt(key, -1) != v) { sp.edit().putInt(key, v).apply(); Log.i(TAG, "heating declared kept: $key = $v") }
        }
        if (seatProbe.due(now)) seatProbe.step(now, seatSvc, seatFromByte(byte(0x21704202)))?.let { keep(PREF_HEAT_SEAT, it) }
        if (wheelProbe.due(now)) wheelProbe.step(now, wheelFromService(wheelSvc), wheelFromByte(byte(0x21704211)))?.let { keep(PREF_HEAT_WHEEL, it) }
    }

    /**
     * The battery told by the pack voltage at rest ([BatteryByVoltage]), decided once while nothing
     * is known (no shared key, no hand choice): from the poll loop on every firmware, a reading every 20 s at most.
     */
    fun detectBatteryByVoltage() {
        if (BuildConfig.MOCK) return
        val ctx = appContext() ?: return
        voltageStep(ctx, SystemClock.elapsedRealtime()) {
            VoltageReading(
                CarProps.readFloatArea(0x2160f404, 0x1000000),
                CarProps.readFloatArea(0x2160f406, 0x1000000),
                CarProps.readFloatArea(0x2160f407, 0x1000000),
                CarProps.readIntArea(0x2140f409, 0x1000000),
                VehicleState.isCharging(state().chargeStatus),
            )
        }
    }

    /**
     * One step of the voltage detection at [now], [read] called only when a reading is due. Nothing left to tell
     * (key present, a hand choice): the probe is let go, so a reset later in the same run starts from a fresh one.
     */
    fun voltageStep(ctx: Context, now: Long, read: () -> VoltageReading) {
        if (!BatteryStore.mayDetect(ctx)) { voltageProbe = null; return }
        voltageProbe?.let { if (!it.due(now)) return }
        if (Maintenance.blocks(ctx, "BatteryByVoltage")) return
        val probe = voltageProbe ?: BatteryByVoltage.Probe(BatteryStore.nmcSeen(ctx)).also { voltageProbe = it }
        val (soc, volts, amps, chargeState, charging) = read()
        val judged = BatteryByVoltage.judge(soc, volts, amps, charging, chargeState)
        val gap = if (soc != null && volts != null) " (%+.1f V)".format(Locale.US, BatteryByVoltage.gap(soc, volts)) else ""
        lastVoltageReading = "$soc % $volts V $amps A charge $chargeState = ${judged ?: "-"}$gap"
        when (val r = probe.step(now, judged)) {
            null -> return
            BatteryByVoltage.NMC -> BatteryStore.markNmc(ctx)
            else -> BatteryStore.detected(ctx, r)
        }
        Log.i(TAG, "battery by voltage: ${probe.decided ?: "NMC"} kept ($lastVoltageReading, reading ${probe.readings})")
    }

    /** For the compatibility report: the shared battery, what the voltage saw, the setting. */
    fun batteryByVoltageText(context: Context): String = BatteryStore.reportText(
        context,
        voltageProbe?.readings ?: 0,
        lastVoltageReading,
        voltageProbe?.series ?: "none",
    )

    /** For the compatibility report: the car model, the values kept, what is shown, the setting. */
    fun heatDeclaredText(context: Context): String {
        val p = Prefs(context)
        fun yn(b: Boolean) = if (b) "yes" else "no"
        val declared = Firmware.gen in DECLARED_HEAT_FIRMWARES
        fun kept(key: String) = (if (declared) declaredHeat(p, key) else null)?.toString() ?: "—"
        val model = try { adapter()?.queryClient(2)?.let { ConfigService(it).carModelConfig } } catch (_: Exception) { null }
        val setting = when (p.heatedSeats) { 1 -> "shown"; 2 -> "hidden"; else -> "auto" }
        return "model ${model ?: "—"}; kept seat=${kept(PREF_HEAT_SEAT)} wheel=${kept(PREF_HEAT_WHEEL)}; " +
            "shown seats ${yn(seatsShown(context))} wheel ${yn(wheelShown(context))}; setting $setting"
    }

    companion object {
        private const val TAG = "Car"
        /**
         * Firmwares whose equipment is taken from what the car declares, with the stock climate's own rules (SAIC
         * HVAC_eh32 t11_eh32/HvacMainFragment.handleConfigView, the values from CarAdapter's fetchSeatHeatConfigData /
         * fetchSteeringWheelHeatConfigData, bytes 0x21704202 and 0x21704211; all three in its car models' list).
         * Not SWI173 (its wheel unsure), not the old SDK, not UNKNOWN: the battery rule there.
         */
        val DECLARED_HEAT_FIRMWARES = setOf(Firmware.Gen.SWI69, Firmware.Gen.SWI131, Firmware.Gen.SWI132)
        const val PREF_HEAT_SEAT = "heat_cfg_seat"
        const val PREF_HEAT_WHEEL = "heat_cfg_wheel"
        /** Firmwares whose cars all have heated seats and wheel, whatever the battery chosen (#195: SWI165 hid them). */
        private val HEATED_FIRMWARES = setOf(Firmware.Gen.SWI165)
    }
}
