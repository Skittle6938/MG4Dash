/*
 * MG4Dash — driving settings (Driving card): drive mode, regeneration, one-pedal driving,
 * Custom mode steering and brake pedal, lane keeping, front collision warning.
 * Ported from MG4Hardware.kt of MG4Control (https://github.com/SliDeeN/MG4Control, commit 38557c7b),
 * Copyright © 2026 Slice Denkins and the MG4Control contributors, GPL v3 or later.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.mg4dash.car

import android.annotation.SuppressLint
import android.content.Context
import android.os.IBinder
import android.os.Parcel
import app.mg4dash.system.Firmware
import app.mg4dash.system.Log

/**
 * Reads and writes with exactly MG4Control's commands, values and fallbacks, firmware by firmware
 * (line numbers: MG4Hardware.kt at commit 38557c7b). Blocking: call off the main thread.
 *
 * Three routes, as MG4Control's `customFamily()` (l. 1953):
 *  - **A9** (SWI69, SWI131, SWI132; SWI173 too, which MG4Dash puts in this family): the SAIC
 *    `CarVehicleSettingClient`, built on the binder of `queryClient(8)` (l. 1331);
 *  - **SWI68 / SWI165**: the SDK's `VehicleSettingManager` (l. 1134);
 *  - **SWI133** (and unknown firmwares, like MG4Control): `VehiclePropertyManager` (l. 551), the same
 *    `VehicleSettingManager` for lane keeping (l. 769) and the "vehiclesetting" binder (l. 356).
 * Drive mode and regeneration go through CarPropertyManager on every firmware, global area 0x1000000
 * (l. 1909, 2139), with the binder transaction as a fallback.
 *
 * Unlike MG4Control's optional VehicleWriteGate, nothing is refused while driving (owner's choice).
 */
object DriveSettings {
    private const val TAG = "Drive"

    enum class Route { A9, VSM_68, VPM_133 }

    val route: Route get() = testRoute ?: routeOf(Firmware.gen)

    /** Tests: the route taken, and the front collision writes (name, value) in place of the car's. */
    @androidx.annotation.VisibleForTesting internal var testRoute: Route? = null
    @androidx.annotation.VisibleForTesting internal var fcwSink: ((String, Int) -> Boolean)? = null
    @androidx.annotation.VisibleForTesting internal var fcwRead: (() -> Int?)? = null

    internal fun routeOf(gen: Firmware.Gen): Route = when (gen) {
        Firmware.Gen.SWI69, Firmware.Gen.SWI131, Firmware.Gen.SWI132, Firmware.Gen.SWI173, Firmware.Gen.SWI86 -> Route.A9
        Firmware.Gen.SWI68, Firmware.Gen.SWI165, Firmware.Gen.DBI68 -> Route.VSM_68
        else -> Route.VPM_133
    }

    // MG4Hardware.kt l. 54-70, 88-91, 120-125, 1930-1932
    private const val AREA_GLOBAL = 0x1000000
    private const val PROP_DRIVE_MODE = 0x2140a17c
    private const val PROP_REGEN_LEVEL = 0x2140a191
    private const val PROP_ONE_PEDAL = 0x2140a193
    private const val TX_SET_DRIVE_MODE = 0x82
    private const val TX_SET_REGEN_LEVEL = 0xa1
    private const val TX_SET_ONE_PEDAL = 0xa4
    private const val DESCRIPTOR_VEHICLE = "com.saicmotor.sdk.vehiclesettings.IVehicleSettingService"
    private const val TX_ELK_GET_MODE = 0x53
    private const val TX_ELK_SET_MODE = 0x54
    private const val TX_ELK_GET_SENSITIVITY = 0x55
    private const val TX_ELK_SET_SENSITIVITY = 0x56
    private const val PROP_AEB_SWITCH = 0x2140a108
    private const val PROP_AEB_SYS_MODE = 0x302000a
    private const val PROP_AEB_MODE = 0x302000b
    private const val PROP_AEB_SENSITIVITY = 0x302000e
    private const val PROP_UDW_SENSITIVITY = 0x3010007
    private const val SIG_CUSTOM_STEERING = 0x2040004
    private const val SIG_CUSTOM_PEDAL = 0x2040005

    /** Drive modes (DriveMode.kt): 2 Eco, 3 Normal, 4 Sport, 6 Snow, 7 Custom. */
    val DRIVE_MODES = intArrayOf(6, 2, 3, 4, 7)
    /** Regeneration (RegenLevel.kt): 0 Low, 1 Medium, 2 High, 3 Adaptive; 6 = one-pedal. */
    const val REGEN_ONE_PEDAL = 6
    /** Strong (High) regeneration: set first when a profile asks for one-pedal. */
    const val REGEN_STRONG = 2
    /** Lane keeping (ElkMode, l. 104): 1 off, 2 warning, 3 assist, 5 emergency keeping. */
    /** Every lane keeping mode the car may report (1 off, 2 warning, 3 assist, 4 LKA, 5 emergency); offered: [LaneModes]. */
    val LANE_MODES = intArrayOf(1, 2, 3, 4, 5)
    /** Front collision (AebMode, l. 225): 1 warning, 2 warning + braking. */
    const val AEB_ALARM = 1
    const val AEB_ALARM_BRAKE = 2

    enum class Custom { STEERING, PEDAL }

    enum class Assist(val levels: IntRange, private val a9: String, private val sdk: String = a9,
                      internal val vpmProperty: Int? = null) {
        LANE_SENSITIVITY(1..3, "LasSensitivity", "LaneKeepingAsstSen"),
        FCW_SENSITIVITY(1..3, "FcwSensitivity", vpmProperty = PROP_AEB_SENSITIVITY),
        DROWSINESS_SENSITIVITY(1..3, "UdwSensitivityState", "UnsteadyDrivingWarningSen", PROP_UDW_SENSITIVITY),
        LANE_SOUND(0..1, "LasWarningSound", "LaneKeepingWarningSound"),
        LANE_VIBRATION(0..1, "LasWarningVibration", "LaneKeepingVibration");

        internal fun method(route: Route) = if (route == Route.A9) a9 else sdk

        val isLaneWarning: Boolean get() = this == LANE_SOUND || this == LANE_VIBRATION

        // Lane warning capabilities are detected individually from the installed vehicle service.
        fun supported(gen: Firmware.Gen) = isLaneWarning || gen != Firmware.Gen.UNKNOWN

        companion object {
            val byName = values().associateBy { it.name }
        }
    }

    // ── Custom mode scale (CustomDriveScale.kt): index 0 comfort, 1 normal, 2 sport ──
    private val PEDAL_VALUES = intArrayOf(1, 0, 2)

    /** Value written for an index (steering 1/2/3, pedal 1/0/2, the same on the three routes). */
    fun customValue(setting: Custom, index: Int): Int? = if (index !in 0..2) null else when (setting) {
        Custom.STEERING -> index + 1
        Custom.PEDAL -> PEDAL_VALUES[index]
    }

    /** Index of a value read, or null if out of scale. */
    fun customIndex(setting: Custom, value: Int?): Int? = when {
        value == null -> null
        setting == Custom.STEERING -> (value - 1).takeIf { it in 0..2 }
        else -> PEDAL_VALUES.indexOf(value).takeIf { it >= 0 }
    }

    // ── Access objects ──

    private var appContext: Context? = null
    /** Binder of queryClient(8), handed by CarBridge (A9 route). */
    @Volatile internal var a9Binder: (() -> IBinder?)? = null
    @Volatile private var a9Client: Any? = null
    @Volatile private var a9ClientBinder: IBinder? = null
    @Volatile private var vpm: Any? = null
    @Volatile private var vpmTried = 0L
    @Volatile private var vehicleBinder: IBinder? = null

    fun init(context: Context) { appContext = context.applicationContext }

    /** A9: CarVehicleSettingClient(IBinder) from the stock launcher's classes (l. 1255-1349). */
    private fun a9(): Any? {
        val b = a9Binder?.invoke() ?: return null
        if (a9Client != null && a9ClientBinder === b && b.isBinderAlive) return a9Client
        val ctx = appContext ?: return null
        // l. 163-167: the launcher, or the Vehicle settings app on SWI131 (l. 3522)
        val cls = listOf("com.saicmotor.launcher", "com.saicmotor.vehiclesetting").firstNotNullOfOrNull { pkg ->
            try {
                ctx.createPackageContext(pkg, Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY)
                    .classLoader.loadClass("com.saicmotor.carapi.client.CarVehicleSettingClient")
            } catch (_: Exception) { null }
        } ?: return null
        a9Client = try { cls.getConstructor(IBinder::class.java).newInstance(b) } catch (e: Exception) { Log.w(TAG, "CarVehicleSettingClient: ${e.message}"); null }
        a9ClientBinder = b
        return a9Client
    }

    /** The SDK's VehicleSettingManager (SWI68/165 and SWI133), shared with LegacyCar. */
    private fun vsm(): Any? = LegacyCar.settingManager()

    /** SWI133: VehiclePropertyManager, built and initialised as in initKatman4 (l. 551-650). */
    private fun vpm(): Any? {
        vpm?.let { return it }
        val now = System.currentTimeMillis()
        if (now - vpmTried < 10_000) return null
        vpmTried = now
        val ctx = appContext ?: return null
        val launcher = try { ctx.createPackageContext(Firmware.LEGACY_LAUNCHER, Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY) } catch (_: Exception) { return null }
        val cls = try { launcher.classLoader.loadClass("com.saicmotor.sdk.vehiclesettings.manager.VehiclePropertyManager") } catch (_: Exception) { return null }
        fun attempt(block: () -> Any?): Any? = try { block() } catch (_: Exception) { null }
        val v = attempt { cls.getConstructor(Context::class.java).newInstance(launcher) }
            ?: attempt { cls.getConstructor(Context::class.java).newInstance(ctx) }
            ?: attempt { @Suppress("DEPRECATION") cls.newInstance() }
            ?: attempt { cls.getMethod("getInstance", Context::class.java).invoke(null, launcher) }
            ?: attempt { cls.getMethod("getInstance", Context::class.java).invoke(null, ctx) }
            ?: attempt { cls.getMethod("getInstance").invoke(null) }
            ?: return null
        attempt { v.javaClass.getMethod("bindService").invoke(v) }
        // initWithServiceListener (l. 654): init(Context, listener proxy), else init(Context, null), init(Context), init()
        val init2 = v.javaClass.methods.firstOrNull { it.name == "init" && it.parameterCount == 2 && Context::class.java.isAssignableFrom(it.parameterTypes[0]) }
        var done = false
        if (init2 != null) {
            val lt = init2.parameterTypes[1]
            if (lt.isInterface) done = attempt { init2.invoke(v, ctx, java.lang.reflect.Proxy.newProxyInstance(lt.classLoader, arrayOf(lt)) { _, _, _ -> null }); true } != null
            if (!done) done = attempt { init2.invoke(v, ctx, null); true } != null
        }
        if (!done) done = attempt { v.javaClass.getMethod("init", Context::class.java).invoke(v, ctx); true } != null
        if (!done) attempt { v.javaClass.getMethod("init").invoke(v) }
        vpm = v
        Log.i(TAG, "VehiclePropertyManager ready")
        return v
    }

    /** ServiceManager "vehiclesetting" (l. 356, 533). */
    private fun vehicleBinder(): IBinder? {
        vehicleBinder?.takeIf { it.isBinderAlive }?.let { return it }
        vehicleBinder = try {
            @SuppressLint("PrivateApi")
            val sm = Class.forName("android.os.ServiceManager")
            sm.getMethod("getService", String::class.java).invoke(null, "vehiclesetting") as? IBinder
        } catch (_: Exception) { null }
        return vehicleBinder
    }

    // ── Low-level calls, as MG4Control ──

    /** The route's VSM: CarVehicleSettingClient on A9, VehicleSettingManager on SWI68/165 (MG4Control's sVsm, null on SWI133). */
    private fun routeVsm(): Any? = when (route) { Route.A9 -> a9(); Route.VSM_68 -> vsm(); Route.VPM_133 -> null }

    /** Methods that failed once: read every 3 s, a missing one is logged once only. */
    private val failed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun invoke(target: Any?, name: String, vararg args: Int): Any? {
        val t = target ?: return null
        return try {
            val types = Array<Class<*>>(args.size) { Int::class.javaPrimitiveType!! }
            t.javaClass.getMethod(name, *types).invoke(t, *args.toTypedArray())
        } catch (e: Exception) { if (failed.add(name)) Log.w(TAG, "$name(): ${(e.cause ?: e).message}"); null }
    }

    /** callVsm (l. 1359). */
    private fun callVsm(name: String, vararg args: Int): Any? = invoke(routeVsm(), name, *args)

    /** callVsmVoid (l. 1376): true if the method ran without an exception. */
    private fun callVsmVoid(name: String, vararg args: Int) = invokeVoid(routeVsm(), name, *args)

    private fun invokeVoid(target: Any?, name: String, vararg args: Int): Boolean {
        val t = target ?: return false
        return try {
            val types = Array<Class<*>>(args.size) { Int::class.javaPrimitiveType!! }
            t.javaClass.getMethod(name, *types).invoke(t, *args.toTypedArray())
            Log.i(TAG, "SET $name(${args.joinToString()})")
            true
        } catch (e: Exception) { Log.w(TAG, "$name: ${(e.cause ?: e).message}"); false }
    }

    /** callVsm133 (l. 1120): the VehicleSettingManager on SWI133. */
    private fun callVsm133(name: String, vararg args: Int): Any? = invoke(vsm(), name, *args)

    /** getIntPropertyCPM (l. 1747), -1 if unreadable. */
    private fun cpm(id: Int): Int = CarProps.readIntArea(id, AREA_GLOBAL) ?: -1

    /** setIntPropertyCPM (l. 1773). */
    private fun setCpm(id: Int, value: Int, label: String): Boolean = CarProps.setIntArea(id, AREA_GLOBAL, value, label)

    /** getIntPropertyVpm (l. 1390), -1 if unreadable. */
    internal fun vpmInt(id: Int): Int {
        val v = vpm() ?: return -1
        return try { (v.javaClass.getMethod("getIntProperty", Int::class.java).invoke(v, id) as? Int) ?: -1 } catch (_: Exception) { -1 }
    }

    /** setIntPropertyVpm (l. 1398): plain setIntProperty. */
    private fun setVpm(id: Int, value: Int): Boolean {
        val v = vpm() ?: return false
        return try {
            v.javaClass.getMethod("setIntProperty", Int::class.java, Int::class.java).invoke(v, id, value)
            Log.i(TAG, "SET VPM 0x${id.toString(16)} = $value"); true
        } catch (e: Exception) { Log.w(TAG, "VPM 0x${id.toString(16)}: ${(e.cause ?: e).message}"); false }
    }

    /** setIntPropertyVpmRecovery (l. 1411), falling back on setIntProperty (l. 1398). */
    private fun setVpmRecovery(id: Int, value: Int): Boolean {
        val v = vpm() ?: return false
        return try {
            v.javaClass.getMethod("setIntPropertyRecovery", Int::class.java, Int::class.java).invoke(v, id, value)
            Log.i(TAG, "SET VPM recovery 0x${id.toString(16)} = $value"); true
        } catch (_: Exception) {
            try { v.javaClass.getMethod("setIntProperty", Int::class.java, Int::class.java).invoke(v, id, value); true } catch (_: Exception) { false }
        }
    }

    /** binderTransact (l. 1814): [token, AREA_GLOBAL, 1, value, float[], byte[]], status 0 = accepted. */
    private fun binderTransact(txCode: Int, value: Int): Boolean {
        val binder = vehicleBinder() ?: return false
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR_VEHICLE)
            data.writeInt(AREA_GLOBAL); data.writeInt(1); data.writeInt(value)
            data.writeFloatArray(FloatArray(0)); data.writeByteArray(ByteArray(0))
            binder.transact(txCode, data, reply, 0)
            val status = if (reply.dataAvail() > 0) reply.readInt() else 0
            Log.i(TAG, "binder tx 0x${txCode.toString(16)} = $value → $status"); status == 0
        } catch (e: Exception) { Log.w(TAG, "binder tx 0x${txCode.toString(16)}: ${e.message}"); false }
        finally { data.recycle(); reply.recycle() }
    }

    /** elkBinderGet (l. 3172). */
    private fun elkBinderGet(txCode: Int): Int {
        val binder = vehicleBinder() ?: return -1
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR_VEHICLE)
            if (!binder.transact(txCode, data, reply, 0)) return -1
            reply.readException(); reply.readInt()
        } catch (_: Exception) { -1 } finally { data.recycle(); reply.recycle() }
    }

    /** elkBinderSet (l. 3203): one-way. */
    private fun elkBinderSet(txCode: Int, value: Int): Boolean {
        val binder = vehicleBinder() ?: return false
        val data = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR_VEHICLE); data.writeInt(value)
            binder.transact(txCode, data, null, IBinder.FLAG_ONEWAY)
        } catch (_: Exception) { false } finally { data.recycle() }
    }

    // ── Reads ──

    /** getDriveMode (l. 2196): the property, then the SDK method (getDrivingMode on A9, l. 2221). */
    fun driveMode(): Int? {
        cpm(PROP_DRIVE_MODE).takeIf { it in DRIVE_MODES }?.let { return it }
        return (callVsm(if (route == Route.A9) "getDrivingMode" else "getDriveMode") as? Int)?.takeIf { it in DRIVE_MODES }
    }

    /** getRegenLevel (l. 2224): the property only. */
    fun regenLevel(): Int? = cpm(PROP_REGEN_LEVEL).takeIf { it in 0..3 || it == 5 || it == REGEN_ONE_PEDAL }

    /** One-pedal driving: the property MG4Control writes (l. 2159), or regeneration at 6 (RegenLevel.ONE_PEDAL). */
    fun onePedal(regen: Int?): Int? = cpm(PROP_ONE_PEDAL).takeIf { it in 0..1 } ?: regen?.let { if (it == REGEN_ONE_PEDAL) 1 else null }

    /** getCustom (l. 2040): the direct way, then on SWI68/165 the settings snapshot (l. 2029). Raw value. */
    fun custom(setting: Custom): Int? {
        val direct = when (route) {
            Route.A9 -> callVsm(if (setting == Custom.STEERING) "getSteeringMode" else "getBrakePedalMode") as? Int
            Route.VSM_68 -> callVsm(if (setting == Custom.STEERING) "getSteeringLevel" else "getBrakePedalLevel") as? Int
            Route.VPM_133 -> vpmInt(if (setting == Custom.STEERING) SIG_CUSTOM_STEERING else SIG_CUSTOM_PEDAL)
        }
        val bean = if (route == Route.VSM_68) {
            val getter = if (setting == Custom.STEERING) "getSteeringLevel" else "getBrakePedalLevel"
            callVsm("getVehicleSettingStatus")?.let { b -> try { b.javaClass.getMethod(getter).invoke(b) as? Int } catch (_: Exception) { null } }
        } else null
        return listOf(direct, bean).firstOrNull { it != null && it >= 0 && customIndex(setting, it) != null }
    }

    /** getElkMode (l. 3032), 1 off, 2 warning, 3 assist, 5 emergency. */
    fun laneMode(): Int? = when (route) {
        Route.VPM_133 -> (callVsm133("getLaneKeepingAsstMode") as? Int)?.takeIf { it > 0 } ?: elkBinderGet(TX_ELK_GET_MODE)
        Route.A9 -> (callVsm("getLasMode") as? Int)?.takeIf { it > 0 }
        Route.VSM_68 -> (callVsm("getLaneKeepingAsstMode") as? Int)?.takeIf { it > 0 }
    }?.takeIf { it in 1..5 }

    // ── Cruise control: ACC alone or with lane centring (#231) ──

    /** Tests: the car's cruise calls (name, value) in place of the services; a read passes null. */
    @androidx.annotation.VisibleForTesting internal var cruiseHook: ((String, Int?) -> Int?)? = null
    /** PROP_MIX_INTELLIGENT_DRIVE: 0 off, 1 limiter, 2 auto limiter, 3 ACC, 4 ICA. */
    private const val PROP_MIX_DRIVE = 0x32

    /** The car's own value: A9 getAccTjaState, SWI68/165 getAccTjaMode (both 1 ACC, 2 TJA, 4 off), SWI133 the mixed property. */
    internal fun cruiseRaw(): Int? {
        val name = when (route) { Route.A9 -> "getAccTjaState"; Route.VSM_68 -> "getAccTjaMode"; Route.VPM_133 -> "getMixProperty" }
        cruiseHook?.let { return it(name, null) }
        if (route != Route.VPM_133) return callVsm(name) as? Int
        val v = vpm() ?: return null
        return try { (v.javaClass.getMethod(name, Class::class.java, Int::class.java).invoke(v, Int::class.javaObjectType, PROP_MIX_DRIVE) as? Number)?.toInt() }
        catch (_: Exception) { null }
    }

    fun cruiseMode(): Int? = CruiseMode.fromCar(cruiseRaw(), route)

    /**
     * Sets ACC, TJA or off as the stock settings page does: on A9 it also switches the speed limiter off when ACC or TJA
     * is chosen (EhMgPilotFragment, setSasMode 0), here only if it was on.
     */
    fun setCruiseMode(mode: Int): Boolean {
        val raw = CruiseMode.toCar(mode, route) ?: return false
        fun send(name: String, v: Int): Boolean = cruiseHook?.let { it(name, v); true } ?: callVsmVoid(name, v)
        return when (route) {
            Route.A9 -> {
                val ok = send("setAccTjaState", raw)
                val limiter = if (cruiseHook != null) cruiseHook?.invoke("getSasMode", null) else callVsm("getSasMode") as? Int
                if (ok && mode != CruiseMode.OFF && limiter in 2..3) send("setSasMode", 0)
                ok
            }
            Route.VSM_68 -> send("setAccTjaMode", raw)
            Route.VPM_133 -> {
                cruiseHook?.let { it("setMixProperty", raw); return true }
                val v = vpm() ?: return false
                try {
                    v.javaClass.getMethod("setMixProperty", Class::class.java, Int::class.java, Any::class.java).invoke(v, Int::class.javaObjectType, PROP_MIX_DRIVE, raw)
                    Log.i(TAG, "SET VPM mix 0x32 = $raw"); true
                } catch (_: Exception) { setVpm(PROP_MIX_DRIVE, raw) }
            }
        }
    }

    /** isAebEnabled (l. 2417): 2 = on, 1 = off, null if unreadable. */
    fun fcwState(): Int? = fcwRead?.invoke() ?: when (route) {
        Route.A9 -> callVsm("getFcwState") as? Int
        Route.VSM_68 -> callVsm("getFcwAlarmMode") as? Int
        Route.VPM_133 -> cpm(PROP_AEB_SWITCH)
    }?.takeIf { it in 1..2 }

    /** getAebMode (l. 2467): 1 warning, 2 warning + braking. */
    fun fcwMode(): Int? = when (route) {
        Route.VPM_133 -> vpmInt(PROP_AEB_MODE)
        else -> callVsm("getFcwAutoBrakeMode") as? Int
    }?.takeIf { it in 1..2 }

    /**
     * Drowsiness warning (UDW, "unfit driver warning"), MG4Control's isDrowsinessOn / setDrowsiness:
     * 1 = off, 2 = on (0 read as off). A9: CarVehicleSettingClient get/setUdwStatus; SWI68/165:
     * get/setUnsteadyDrivingWarning; SWI133: VPM property 0x3010005 (UDW_MAIN_SWITCH, not DMS_SWITCH).
     * null if unreadable.
     */
    fun udwOn(): Boolean? = when (route) {
        Route.A9 -> callVsm("getUdwStatus") as? Int
        Route.VSM_68 -> callVsm("getUnsteadyDrivingWarning") as? Int
        Route.VPM_133 -> vpmInt(PROP_UDW_MAIN_SWITCH)
    }?.let { when (it) { 2 -> true; 0, 1 -> false; else -> null } }

    fun setUdw(on: Boolean): Boolean {
        val v = if (on) 2 else 1
        return when (route) {
            Route.A9 -> callVsmVoid("setUdwStatus", v)
            Route.VSM_68 -> callVsmVoid("setUnsteadyDrivingWarning", v)
            Route.VPM_133 -> setVpmRecovery(PROP_UDW_MAIN_SWITCH, v)
        }
    }
    private const val PROP_UDW_MAIN_SWITCH = 0x3010005

    /**
     * Auto high beams / IHC (0x2140932b, LAMP_AUTO_MAIN_BEAM, global area 0 on both A9 and _P):
     * 0 = off, 1 = on; 3 (on _P) or unreadable = not fitted / unavailable (null).
     */
    fun autoHighBeamOn(): Boolean? = CarProps.getInt(CarProps.AUTO_MAIN_BEAM)?.let {
        when (it) { 1 -> true; 0 -> false; else -> null }
    }

    fun setAutoHighBeam(on: Boolean): Boolean =
        CarProps.setInt(CarProps.AUTO_MAIN_BEAM, if (on) 1 else 0, "auto high beam")

    /**
     * Traffic sign recognition (speed limit signs, SLIF warning), MG4Control's isTsrOn / setTsrMode: SWI69/131/132
     * get/setSLIFWarningState (0 = on, 1 = off), SWI68/165 get/setSpeedAsstSlifWarning (1 = on), SWI133 VPM
     * 0x5030049 (ID_AAD_SLIF_WARNING, > 0 = on). null if unreadable.
     */
    fun tsrOn(): Boolean? = when (route) {
        Route.A9 -> (callVsm("getSLIFWarningState") as? Int)?.let { when (it) { 0 -> true; 1 -> false; else -> null } }
        Route.VSM_68 -> (callVsm("getSpeedAsstSlifWarning") as? Int)?.let { when (it) { 1 -> true; 0 -> false; else -> null } }
        Route.VPM_133 -> vpmInt(PROP_TSR).takeIf { it >= 0 }?.let { it > 0 }
    }

    fun setTsr(on: Boolean): Boolean = when (route) {
        Route.A9 -> callVsmVoid("setSLIFWarningState", if (on) 0 else 1)
        Route.VSM_68 -> callVsmVoid("setSpeedAsstSlifWarning", if (on) 1 else 0)
        Route.VPM_133 -> setVpmRecovery(PROP_TSR, if (on) 1 else 0)
    }
    private const val PROP_TSR = 0x5030049

    /**
     * The beep over the speed limit, exactly as MG4Control (isOverspeedAlarmOn / setOverspeedAlarm, offered only where
     * its dashboard has the two alerts): SWI132 get/setOverSpeedSoundMode (0 = off, 1 to 3 = on) with the
     * "vehiclesetting" binder as a fallback; SWI133 the VPM property 0x503004e (> 0 = on), plain setIntProperty.
     * Other firmwares: not offered (the 15 Dec test on SWI69 showed the car ignoring the adapter's write). null if unreadable.
     */
    fun overSpeedSoundOffered(gen: Firmware.Gen) = gen == Firmware.Gen.SWI132 || gen == Firmware.Gen.SWI133

    fun overSpeedSoundOn(): Boolean? = when (Firmware.gen) {
        Firmware.Gen.SWI132 -> (callVsm("getOverSpeedSoundMode") as? Int)?.let { when (it) { 0 -> false; in 1..3 -> true; else -> null } }
            ?: vsm132Get(TX132_GET_OVERSPEED).takeIf { it in 0..1 }?.let { it == 1 }
        Firmware.Gen.SWI133 -> vpmInt(PROP_OVERSPEED_SOUND_VPM).takeIf { it >= 0 }?.let { it > 0 }
        else -> null
    }

    fun setOverSpeedSound(on: Boolean): Boolean {
        val v = if (on) 1 else 0
        return when (Firmware.gen) {
            Firmware.Gen.SWI132 -> callVsmVoid("setOverSpeedSoundMode", v) || vsm132Set(TX132_SET_OVERSPEED, v)
            Firmware.Gen.SWI133 -> setVpm(PROP_OVERSPEED_SOUND_VPM, v)
            else -> false
        }
    }

    // MG4Hardware.kt l. 76: PROP_OVERSPEED_ALARM
    private const val PROP_OVERSPEED_SOUND_VPM = 0x503004e
    // MG4Hardware.kt l. 71, 97-100: SWI132's own vehiclesetting service
    private const val DESCRIPTOR_VSM132 = "com.saicmotor.vehiclesetting.IVehicleSettingService"
    private const val TX132_SET_OVERSPEED = 0x128
    private const val TX132_GET_OVERSPEED = 0x129

    /** swi132BinderGet (l. 3227), -1 if unreadable. */
    private fun vsm132Get(txCode: Int): Int {
        val binder = vehicleBinder() ?: return -1
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR_VSM132)
            if (!binder.transact(txCode, data, reply, 0)) return -1
            reply.readException(); reply.readInt()
        } catch (_: Exception) { -1 } finally { data.recycle(); reply.recycle() }
    }

    /** swi132BinderSet (l. 3258): two-way. */
    private fun vsm132Set(txCode: Int, value: Int): Boolean {
        val binder = vehicleBinder() ?: return false
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR_VSM132); data.writeInt(value)
            if (!binder.transact(txCode, data, reply, 0)) return false
            reply.readException()
            Log.i(TAG, "SWI132 binder tx 0x${txCode.toString(16)} = $value"); true
        } catch (e: Exception) { Log.w(TAG, "SWI132 binder tx 0x${txCode.toString(16)}: ${e.message}"); false }
        finally { data.recycle(); reply.recycle() }
    }

    private fun laneWarning(option: Assist): LaneWarningSwitch? {
        val activeRoute = route
        val service = if (activeRoute == Route.A9) a9() else vsm()
        val warning = LaneWarningSwitch.read(service, option, activeRoute)
        if (warning != null || Firmware.gen != Firmware.Gen.UNKNOWN) return warning
        return LaneWarningSwitch.read(a9(), option, Route.A9)
    }

    /** MG4Control's ELK, FCW and UDW settings. The SDK returns a different sentinel for each family. */
    private fun readAssist(option: Assist, lanes: Map<Assist, LaneWarningSwitch?>): Int? {
        if (option.isLaneWarning) return lanes[option]?.value
        if (!option.supported(Firmware.gen)) return null
        val getter = "get" + option.method(route)
        val value = when {
            route != Route.VPM_133 -> callVsm(getter) as? Int
            option.vpmProperty != null -> vpmInt(option.vpmProperty)
            option == Assist.LANE_SENSITIVITY -> (callVsm133(getter) as? Int)?.takeIf { it in option.levels }
                ?: elkBinderGet(TX_ELK_GET_SENSITIVITY)
            else -> null
        }
        return value?.takeIf { it in option.levels }
    }

    fun setAssist(option: Assist, value: Int): Boolean {
        if (!option.supported(Firmware.gen) || value !in option.levels) return false
        if (option.isLaneWarning) return laneWarning(option)?.set(value) == true
        val setter = "set" + option.method(route)
        return when {
            route != Route.VPM_133 -> callVsmVoid(setter, value)
            option.vpmProperty != null -> setVpmRecovery(option.vpmProperty, value)
            option == Assist.LANE_SENSITIVITY -> invokeVoid(vsm(), setter, value) || elkBinderSet(TX_ELK_SET_SENSITIVITY, value)
            else -> false
        }
    }

    /** Every setting into the vehicle state; a setting that does not answer stays null (greyed on the card). */
    fun read(s: VehicleState): VehicleState {
        val regen = regenLevel()
        val lanes = Assist.values().filter { it.isLaneWarning }.associateWith { laneWarning(it) }
        return s.copy(
            driveMode = driveMode(), regenLevel = regen, onePedal = onePedal(regen),
            enduranceMode = (when (route) {
                Route.A9 -> callVsm("getEnduranceMode")
                Route.VSM_68 -> callVsm("getLongerEndurance")
                Route.VPM_133 -> null
            } as? Int)?.takeIf { it in 0..1 },
            steeringMode = custom(Custom.STEERING), brakePedalMode = custom(Custom.PEDAL),
            cruiseMode = cruiseMode(), lasMode = laneMode(), fcwState = fcwState(), fcwBrakeMode = fcwMode(),
            assist = Assist.values().mapNotNull { option -> readAssist(option, lanes)?.let { option to it } }.toMap(),
            assistUnknown = lanes.filterValues { it?.unknown == true }.keys,
            tsr = tsrOn()?.let { if (it) 1 else 0 }, udw = udwOn()?.let { if (it) 1 else 0 },
            // Unreadable stays null: the shown choice must never confirm itself
            overSpeedSound = overSpeedSoundOn()?.let { if (it) 1 else 0 },
            autoHighBeam = autoHighBeamOn()?.let { if (it) 1 else 0 },
        )
    }

    // ── Writes ──

    /** setDriveMode (l. 1909). */
    fun setDriveMode(mode: Int): Boolean =
        setCpm(PROP_DRIVE_MODE, mode, "drive mode") || binderTransact(TX_SET_DRIVE_MODE, mode)

    /** setOnePedal (l. 2156). */
    fun setOnePedal(on: Boolean): Boolean {
        val v = if (on) 1 else 0
        return setCpm(PROP_ONE_PEDAL, v, "one pedal") || binderTransact(TX_SET_ONE_PEDAL, v)
    }

    /** setRegenLevel (l. 2139): 0..3, or [REGEN_ONE_PEDAL]. */
    fun setRegenLevel(level: Int): Boolean = if (level == REGEN_ONE_PEDAL) {
        onePedalRegen({ setCpm(PROP_ONE_PEDAL, 1, "one pedal") }, { binderTransact(TX_SET_ONE_PEDAL, 1) },
            { setCpm(PROP_REGEN_LEVEL, level, "regen") }, { binderTransact(TX_SET_REGEN_LEVEL, level) })
    } else {
        setOnePedal(false)
        setCpm(PROP_REGEN_LEVEL, level, "regen") || binderTransact(TX_SET_REGEN_LEVEL, level)
    }

    /**
     * One pedal: the CPM write first; when it is refused, the three fallbacks all go as before (one-pedal binder, CPM
     * regen, regen binder), none cut short by another's success. True when any of them went through.
     */
    internal fun onePedalRegen(cpm: () -> Boolean, binderOnePedal: () -> Boolean, cpmRegen: () -> Boolean, binderRegen: () -> Boolean): Boolean {
        if (cpm()) return true
        val a = binderOnePedal()
        val b = cpmRegen()
        val c = binderRegen()
        return a || b || c
    }

    /** setCustom (l. 1986): [index] 0 comfort, 1 normal, 2 sport. */
    fun setCustom(setting: Custom, index: Int): Boolean {
        val value = customValue(setting, index) ?: return false
        return when (route) {
            Route.A9 -> callVsmVoid(if (setting == Custom.STEERING) "setSteeringMode" else "setBrakePedalMode", value)
            Route.VSM_68 -> callVsmVoid(if (setting == Custom.STEERING) "setSteeringLevel" else "setBrakePedalLevel", value)
            Route.VPM_133 -> setVpmRecovery(if (setting == Custom.STEERING) SIG_CUSTOM_STEERING else SIG_CUSTOM_PEDAL, value)
        }
    }

    /** Energy saving (Range+) can be set: MG4Control's VSM69 setEnduranceMode (SWI69/131/132), VSM setLongerEndurance (SWI68/165). */
    val enduranceSettable: Boolean get() = route != Route.VPM_133

    fun setEndurance(on: Boolean): Boolean = when (route) {
        Route.A9 -> callVsmVoid("setEnduranceMode", if (on) 1 else 0)
        Route.VSM_68 -> callVsmVoid("setLongerEndurance", if (on) 1 else 0)
        Route.VPM_133 -> false
    }

    /** setElkMode (l. 3053). */
    fun setLaneMode(mode: Int): Boolean = when (route) {
        Route.VPM_133 -> invokeVoid(vsm(), "setLaneKeepingAsstMode", mode) || elkBinderSet(TX_ELK_SET_MODE, mode)
        Route.A9 -> callVsmVoid("setLasMode", mode)
        Route.VSM_68 -> callVsmVoid("setLaneKeepingAsstMode", mode)
    }

    /** setAebEnabled (l. 2427). */
    fun setFcwEnabled(on: Boolean): Boolean = fcwSink?.invoke("enabled", if (on) 1 else 0) ?: when (route) {
        Route.A9 -> if (on) {
            val sOk = callVsmVoid("setFcwState", 2)
            val cur = (callVsm("getFcwAutoBrakeMode") as? Int) ?: 1
            callVsmVoid("setFcwAutoBrakeMode", cur) || sOk
        } else {
            callVsmVoid("setFcwState", 1); callVsmVoid("setFcwAutoBrakeMode", 1); callVsmVoid("setFcwSensitivity", 0)
        }
        Route.VSM_68 -> if (on) callVsmVoid("setFcwAlarmMode", 2) else callVsmVoid("setFcwAlarmMode", 1) or callVsmVoid("setFcwAutoBrakeMode", 1)
        Route.VPM_133 -> setCpm(PROP_AEB_SWITCH, if (on) 2 else 1, "front collision")
    }

    /** setAebMode (l. 2476). */
    fun setFcwMode(mode: Int): Boolean = fcwSink?.invoke("mode", mode) ?: when (route) {
        Route.A9 -> {
            val m = if (mode == AEB_ALARM_BRAKE) 2 else 1
            callVsmVoid("setFcwAutoBrakeMode", m) or callVsmVoid("setFcwState", 2)
        }
        Route.VSM_68 -> callVsmVoid("setFcwAutoBrakeMode", if (mode == AEB_ALARM_BRAKE) 2 else 1)
        Route.VPM_133 -> if (mode == AEB_ALARM_BRAKE) {
            setVpmRecovery(PROP_AEB_SYS_MODE, AEB_ALARM_BRAKE) or setVpmRecovery(PROP_AEB_MODE, AEB_ALARM_BRAKE)
        } else setVpmRecovery(PROP_AEB_MODE, AEB_ALARM)
    }

    /**
     * The card's three choices: 0 off ([setFcwEnabled] false), 1 warning, 2 warning + braking. On A9 [setFcwMode]
     * turns the system on itself (l. 2482); elsewhere it only sets the mode, so the system is turned on first.
     */
    fun setFcw(choice: Int, current: Int?): Boolean = when {
        choice == 0 -> setFcwEnabled(false)
        route == Route.A9 -> setFcwMode(choice)
        else -> { if (current != 2) setFcwEnabled(true); setFcwMode(choice) }
    }
}
