package app.mg4dash.car

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import app.mg4dash.BuildConfig
import app.mg4dash.system.Log

/**
 * "BMS" vehicle properties and consumption, read as the SAIC Energy app does
 * (com.saicmotor.saicev, EH32 EU variant): CarPropertyManager, global area 0.
 * Reflection access to android.car (system library), like MG4Control.
 */
object CarProps {
    private const val TAG = "BMS"

    // ── Identifiers found in SAIC's CarBMSManager / CarAdvancedAssistedDrivingManager ──
    const val CHRG_TRGT_SOC = 557904908          // charge limit: code 1..7 = 40..100 %
    const val RESER_CTRL = 557904909             // scheduled charging: 1 = yes, 2 = no, 3 = yes + continue to the limit
    const val RESER_ST_HOUR = 557904910
    const val RESER_ST_MIN = 557904911
    const val RESER_SP_HOUR = 557904912
    const val RESER_SP_MIN = 557904913
    const val ALTNG_CHRG_CRNT = 557904907        // AC current: 1 = 6 A, 2 = 8 A, 3 = 16 A, 4 = max
    const val V2X_SP_SOC = 557904943             // V2L stop threshold: code 1..7 = 20..80 %
    const val V2X = 557904944                    // V2L discharge running: 1
    const val DRVNG_PTC_HEAT = 557904937         // battery heating: write 1 = on, 2 = off; read 0 = on, 1 = off (found on the car on 2026-10-15)
    const val BMS_CHRG_SP_RSN = 557904917        // charge stop reason: 1 fault, 2 overheating, 3 socket, 4 voltage, 5 other
    const val SPR_CHRG = 557904916               // "SPR_CHRG": unknown role, hidden test in the settings
    const val ONBD_CHRG_AC_CRNT = 560002108      // on-board charger: AC input current (A)
    const val ONBD_CHRG_AC_VOL = 560002109       // on-board charger: AC input voltage (V)
    const val REGEN_RNG_AFT_CHRG = 559980964     // range recovered by braking since the charge (km)
    const val BMS_PACK_VOL = 560002054           // battery pack voltage (V, float)
    const val BAT_VOL = 291518514                // 12 V battery voltage (V, float), stock Vehicle status page
    const val BMS_PACK_CRNT = 560002055          // battery pack current (A, float)
    /** Steering wheel button function (0x21407b14): 0 = central screen, 1 = driver's display, 2 = climate (quick climate window open). */
    const val SWC_FUNCTION = 557873940
    const val ELEC_CSUMP_PERKM = 560002077       // recent consumption (kWh/100 km, float)
    const val CONS_TOTAL_AFT_CHRG = 559980987    // energy since the charge (float)
    const val CONS_TOTAL_AFT_ST = 559980988      // energy since start
    const val CONS_ACCRY_AFT_CHRG = 559980989    // accessories
    const val CONS_ACCRY_AFT_ST = 559980990
    const val CONS_RGEN_AFT_CHRG = 559980991     // regeneration
    const val CONS_RGEN_AFT_ST = 559980992
    const val CONS_ATC_AFT_CHRG = 559980993      // climate control
    const val CONS_ATC_AFT_ST = 559980994
    // Old identifiers (other variants): fallback if the new ones do not answer
    const val OLD_ACC_AFT_CHRG = 559980951
    const val OLD_ACC_AFT_ST = 559980952
    const val OLD_TOTAL_AFT_CHRG = 559980953
    const val OLD_TOTAL_AFT_ST = 559980954
    const val OLD_RGEN_AFT_ST = 559980961
    const val OLD_RGEN_AFT_CHRG = 559980962

    @Volatile private var car: Any? = null
    @Volatile private var cpm: Any? = null
    private var appContext: Context? = null
    private val mock = mutableMapOf<Int, Number>()

    fun start(context: Context) {
        if (app.mg4dash.system.Maintenance.blocks(context, "CarProps")) return
        appContext = context.applicationContext
        if (BuildConfig.MOCK) { seedMock(); return }
        connect()
    }

    private fun connect() {
        val ctx = appContext ?: return
        try {
            val carClass = Class.forName("android.car.Car")
            val conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) { resolve(carClass) }
                override fun onServiceDisconnected(name: ComponentName?) { cpm = null }
            }
            val c = carClass.getMethod("createCar", Context::class.java, ServiceConnection::class.java).invoke(null, ctx, conn)
            car = c
            carClass.getMethod("connect").invoke(c)
            Log.i(TAG, "vehicle service connection requested")
        } catch (e: Throwable) {
            Log.w(TAG, "android.car unavailable: ${e.javaClass.simpleName} ${e.message}")
        }
    }

    private fun resolve(carClass: Class<*>) {
        try {
            val svc = carClass.getField("PROPERTY_SERVICE").get(null) as String
            cpm = carClass.getMethod("getCarManager", String::class.java).invoke(car, svc)
            Log.i(TAG, "CarPropertyManager ready")
        } catch (e: Throwable) {
            Log.w(TAG, "CarPropertyManager unavailable: ${e.message}")
        }
    }

    /** Return the CarAudioManager from the existing Car connection. */
    fun carAudioManager(): Any? = car?.let { c ->
        runCatching { c.javaClass.getMethod("getCarManager", String::class.java).invoke(c, "audio") }.getOrNull()
    }

    val ready: Boolean get() = BuildConfig.MOCK || cpm != null

    /**
     * Diagnostic: lists all properties exposed by the car with their value, in the
     * Android logcat ("MG4L.Props" tag), outside the in-app journal's limited buffer.
     * Used to find measurements without changing the vehicle settings.
     */
    fun dumpAll() {
        val m = cpm ?: return
        try {
            @Suppress("UNCHECKED_CAST")
            val list = m.javaClass.getMethod("getPropertyList").invoke(m) as List<Any>
            Log.i("Props", "compatibility scan: ${list.size} properties (details in logcat)")
            list.forEach { cfg ->
                val id = cfg.javaClass.getMethod("getPropertyId").invoke(cfg) as Int
                val areas = (cfg.javaClass.getMethod("getAreaIds").invoke(cfg) as? IntArray)?.joinToString(",") { "0x" + Integer.toHexString(it) } ?: ""
                android.util.Log.i("MG4L.Props", "0x${Integer.toHexString(id)} areas=[$areas] = ${readAny(id)}")
            }
        } catch (e: Throwable) {
            Log.w("Props", "list failed: ${(e.cause ?: e).message}")
        }
    }

    /**
     * Properties never asked for again (07/12): the car's CarPropertyService writes an error line for each read of a
     * property outside its config list (0x11400e03, four times a second from the car card). A property is dropped only
     * when a read of it fails (null or an exception) AND it is missing from the car's list: one that reads without error
     * is never dropped, whatever the list says (the list given to an app can leave out what its permissions do not cover).
     */
    private val absent: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    @Volatile private var listed: Set<Int>? = null
    @Volatile private var listTried = false
    /** Tests: the car's list as given, in place of the car's. */
    @Volatile internal var testDeclared: Set<Int>? = null

    /** Whether [id] is still asked for. */
    fun declares(id: Int): Boolean = id !in absent

    /** Whether the car's list holds [id]: null while that list is unknown or unreadable. */
    fun listed(id: Int): Boolean? = carList()?.contains(id)

    private fun carList(): Set<Int>? {
        testDeclared?.let { return it }
        if (BuildConfig.MOCK) return null
        val m = cpm ?: return null
        if (!listTried) synchronized(this) {
            if (!listTried) {
                listTried = true
                listed = try {
                    @Suppress("UNCHECKED_CAST")
                    (m.javaClass.getMethod("getPropertyList").invoke(m) as List<Any>)
                        .map { it.javaClass.getMethod("getPropertyId").invoke(it) as Int }.toSet()
                        .also { Log.i("Props", "the car lists ${it.size} properties") }
                } catch (e: Throwable) { Log.w("Props", "property list unreadable: ${(e.cause ?: e).message}"); null }
            }
        }
        return listed
    }

    /** A read of [id] failed: dropped if the car's list does not hold it either (logged once). */
    private fun failed(id: Int) {
        if (id in absent || listed(id) != false) return
        if (absent.add(id)) Log.w("Props", "0x${Integer.toHexString(id)} unreadable and not in the car's list: no longer asked for")
    }

    /** [v] as read from [id]: a failure noted ([failed]). */
    private fun <T> noted(id: Int, v: T?): T? { if (v == null) failed(id); return v }

    fun getInt(id: Int): Int? {
        if (!declares(id)) return null
        if (BuildConfig.MOCK) return noted(id, mock[id]?.toInt())
        val m = cpm ?: return null
        return try {
            noted(id, m.javaClass.getMethod("getIntProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(m, id, 0) as? Int)
        } catch (_: Throwable) { failed(id); null }
    }

    /** Boolean property on [area] (e.g. DIPD_BEAM_LGHT on 0x1000000, as the car publishes the lights), null if unreadable. */
    fun getBool(id: Int, area: Int = 0): Boolean? {
        if (!declares(id)) return null
        if (BuildConfig.MOCK) return mock[id]?.let { it.toInt() != 0 }
        val m = cpm ?: return null
        return try {
            m.javaClass.getMethod("getBooleanProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(m, id, area) as? Boolean
        } catch (_: Throwable) { null }
    }

    fun getFloat(id: Int): Float? {
        if (!declares(id)) return null
        if (BuildConfig.MOCK) return mock[id]?.toFloat()
        val m = cpm ?: return null
        return try {
            (m.javaClass.getMethod("getFloatProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(m, id, 0) as? Float)
                ?.takeIf { !it.isNaN() }
        } catch (_: Throwable) { null }
    }

    /**
     * "Whatever the type" read for the recorder: tries integer, float then boolean,
     * on the global area then on the usual areas (driver's seat, row 1…).
     */
    /** Integer read on a specific area (e.g. 0x1000000 for day / night mode). */
    fun readIntArea(id: Int, area: Int): Int? {
        if (!declares(id)) return null
        if (BuildConfig.MOCK) return null
        val m = cpm ?: return null
        return try {
            m.javaClass.getMethod("getIntProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(m, id, area) as? Int
        } catch (_: Throwable) { null }
    }

    /** Float read on a specific area (e.g. 0x1000000, global area of battery measurements). */
    /** 12 V battery voltage (#90), or null if this firmware does not give a plausible value. */
    fun battery12V(): Float? {
        if (BuildConfig.MOCK) return 12.6f
        val v = readFloatArea(BAT_VOL, 0x1000000) ?: readFloatArea(BAT_VOL, 0)
        return v?.takeIf { it in 8f..17f }
    }

    fun readFloatArea(id: Int, area: Int): Float? {
        if (!declares(id)) return null
        if (BuildConfig.MOCK) return null
        val m = cpm ?: return null
        return try {
            m.javaClass.getMethod("getFloatProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(m, id, area) as? Float
        } catch (_: Throwable) { null }
    }

    private val areaCache =java.util.concurrent.ConcurrentHashMap<Int, Int>()

    /** Byte property (type 0x0070…), or null; areas tried: global then 0x1000000. */
    fun readBytes(id: Int): ByteArray? {
        if (!declares(id)) return null
        if (BuildConfig.MOCK) return null
        val m = cpm ?: return null
        for (area in intArrayOf(0, 0x1000000)) {
            try {
                val pv = m.javaClass.getMethod("getProperty", Class::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                    .invoke(m, ByteArray::class.java, id, area) ?: continue
                (pv.javaClass.getMethod("getValue").invoke(pv) as? ByteArray)?.let { return it }
            } catch (_: Throwable) { }
        }
        return null
    }

    /**
     * Driving side (calibration CAL_DRIVE_HDL_TYPE, read as allgo's CarPlay service does):
     * 0x00 = left-hand drive, 0x01 = right-hand drive; null if the car does not provide it.
     */
    fun rightHandDrive(): Boolean? = readBytes(CAL_DRIVE_HDL_TYPE)?.firstOrNull()?.toInt()?.let { when (it) { 0 -> false; 1 -> true; else -> null } }
    const val CAL_DRIVE_HDL_TYPE = 561005086   // 0x2170421e (YFVehicleProperty)

    /**
     * #182's probe (test builds): [id] read whole on the global area then 0x1000000, as "type area status value", or the
     * exception met; the status is CarPropertyValue's (0 available, 1 unavailable, 2 error).
     */
    fun probeRead(id: Int): String {
        if (!declares(id)) return "dropped"
        if (BuildConfig.MOCK) return mock[id]?.let { "int area=0x0 status=0 value=$it" } ?: "-"
        val m = cpm ?: return "no service"
        val (type, cls) = when (id and 0x00FF0000) {
            0x00200000 -> "bool" to java.lang.Boolean::class.java
            0x00600000 -> "float" to java.lang.Float::class.java
            0x00400000 -> "int" to java.lang.Integer::class.java
            else -> "0x${Integer.toHexString(id and 0x00FF0000)}" to Any::class.java
        }
        val errors = ArrayList<String>()
        for (area in intArrayOf(0, 0x1000000)) {
            val r = probeAt(m, id, area, cls)
            if (r.contains(" status=")) return "$type $r"
            errors += r
        }
        return "$type " + errors.joinToString("; ")
    }

    private fun classOf(id: Int): Class<*> = when (id and 0x00FF0000) {
        0x00200000 -> java.lang.Boolean::class.java
        0x00600000 -> java.lang.Float::class.java
        0x00400000 -> java.lang.Integer::class.java
        0x00410000 -> Array<Int>::class.java
        else -> Any::class.java
    }

    /** [id] read whole on [area]: "area=… status=… value=…", or "area=… Exception: message" (or "null"). */
    private fun probeAt(m: Any, id: Int, area: Int, cls: Class<*> = classOf(id)): String = try {
        val pv = m.javaClass.getMethod("getProperty", Class::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .invoke(m, cls, id, area)
        if (pv == null) "area=0x${Integer.toHexString(area)} null"
        else {
            val status = try { pv.javaClass.getMethod("getStatus").invoke(pv) } catch (_: Throwable) { "?" }
            val a = try { pv.javaClass.getMethod("getAreaId").invoke(pv) as Int } catch (_: Throwable) { area }
            val v = pv.javaClass.getMethod("getValue").invoke(pv)
            "area=0x${Integer.toHexString(a)} status=$status value=${if (v is Array<*>) v.contentToString() else v}"
        }
    } catch (e: Throwable) {
        val c = e.cause ?: e
        "area=0x${Integer.toHexString(area)} ${c.javaClass.simpleName}: ${c.message}"
    }

    /** The probe's watched property (test builds): [id] on [area], with its status or the exception met. */
    fun probeArea(id: Int, area: Int): String {
        if (BuildConfig.MOCK) return mock[id]?.let { "area=0x${Integer.toHexString(area)} status=0 value=$it" } ?: "-"
        val m = cpm ?: return "no service"
        return probeAt(m, id, area)
    }

    /** Each property of the car's list with the areas it declares (none: the global area), or null if unreadable. */
    fun declaredAreas(): Map<Int, IntArray>? {
        if (BuildConfig.MOCK) return testDeclared?.associateWith { intArrayOf(0) }
        val m = cpm ?: return null
        return try {
            @Suppress("UNCHECKED_CAST")
            (m.javaClass.getMethod("getPropertyList").invoke(m) as List<Any>).associate { cfg ->
                (cfg.javaClass.getMethod("getPropertyId").invoke(cfg) as Int) to
                    ((cfg.javaClass.getMethod("getAreaIds").invoke(cfg) as? IntArray)?.takeIf { it.isNotEmpty() } ?: intArrayOf(0))
            }
        } catch (_: Throwable) { null }
    }

    /** The probe's polling (test builds): [id]'s value on [area] as text, "" when it cannot be read. */
    fun readAt(id: Int, area: Int): String {
        if (BuildConfig.MOCK) return mock[id]?.toString() ?: ""
        val m = cpm ?: return ""
        return try {
            val pv = m.javaClass.getMethod("getProperty", Class::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(m, classOf(id), id, area) ?: return ""
            val status = try { pv.javaClass.getMethod("getStatus").invoke(pv) as Int } catch (_: Throwable) { 0 }
            val v = pv.javaClass.getMethod("getValue").invoke(pv)
            (if (v is Array<*>) v.contentToString() else v.toString()) + if (status != 0) " (status $status)" else ""
        } catch (_: Throwable) { "" }
    }

    /**
     * #182's wide probe (test builds): one listener on every listed integer, boolean and integer-array property. [onEvent]
     * gets (id, area, value) for each event; [onRefused] each property the car would not register (once). Returns a stop
     * action (unregisters), or null when the service or its list is not there.
     */
    fun listenAll(onEvent: (Int, Int, Any?) -> Unit, onRefused: (Int, String) -> Unit): (() -> Unit)? {
        if (BuildConfig.MOCK) return null
        val m = cpm ?: return null
        return try {
            val iface = Class.forName("android.car.hardware.property.CarPropertyManager\$CarPropertyEventListener", true, m.javaClass.classLoader)
            val listener = java.lang.reflect.Proxy.newProxyInstance(iface.classLoader, arrayOf(iface)) { proxy, method, args ->
                when (method.name) {
                    "onChangeEvent" -> try {
                        val pv = args!![0]
                        onEvent(pv.javaClass.getMethod("getPropertyId").invoke(pv) as Int,
                            pv.javaClass.getMethod("getAreaId").invoke(pv) as Int,
                            pv.javaClass.getMethod("getValue").invoke(pv))
                    } catch (_: Throwable) { }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.get(0)
                    "toString" -> "CarProbeListener"
                }
                null
            }
            @Suppress("UNCHECKED_CAST")
            val list = m.javaClass.getMethod("getPropertyList").invoke(m) as List<Any>
            val register = m.javaClass.getMethod("registerListener", iface, Int::class.javaPrimitiveType, Float::class.javaPrimitiveType)
            for (cfg in list) {
                val id = cfg.javaClass.getMethod("getPropertyId").invoke(cfg) as Int
                if ((id and 0x00FF0000) !in intArrayOf(0x00200000, 0x00400000, 0x00410000)) continue
                try {
                    if (register.invoke(m, listener, id, 0f) == false) onRefused(id, "refused")
                } catch (e: Throwable) { onRefused(id, (e.cause ?: e).let { "${it.javaClass.simpleName}: ${it.message}" }) }
            }
            ({ try { m.javaClass.getMethod("unregisterListener", iface).invoke(m, listener) } catch (_: Throwable) { } })
        } catch (e: Throwable) { onRefused(0, "listener: ${(e.cause ?: e).message}"); null }
    }

    /**
     * #182's probe (test builds, owner 21:13: the real 12 V, the motor's and the traction battery's temperatures): every
     * listed float property read on each of its areas (the global area when it lists none), as (id, area, value).
     */
    fun floatSnapshot(): List<Triple<Int, Int, Float>> {
        if (BuildConfig.MOCK) return emptyList()
        val m = cpm ?: return emptyList()
        val out = ArrayList<Triple<Int, Int, Float>>()
        try {
            @Suppress("UNCHECKED_CAST")
            val list = m.javaClass.getMethod("getPropertyList").invoke(m) as List<Any>
            val get = m.javaClass.getMethod("getFloatProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            for (cfg in list) {
                val id = cfg.javaClass.getMethod("getPropertyId").invoke(cfg) as Int
                if ((id and 0x00FF0000) != 0x00600000) continue
                val areas = (cfg.javaClass.getMethod("getAreaIds").invoke(cfg) as? IntArray)?.takeIf { it.isNotEmpty() } ?: intArrayOf(0)
                for (area in areas) try { (get.invoke(m, id, area) as? Float)?.let { out += Triple(id, area, it) } } catch (_: Throwable) { }
            }
        } catch (_: Throwable) { }
        return out
    }

    fun readAny(id: Int): String {
        if (!declares(id)) return ""
        if (BuildConfig.MOCK) return mock[id]?.toString() ?: ""
        val m = cpm ?: return ""
        val type = id and 0x00FF0000
        val areas = areaCache[id]?.let { intArrayOf(it) } ?: intArrayOf(0, 1, 4, 0x10, 0x40, 0x100, 117, 0x1000000)
        for (area in areas) {
            try {
                val v = when (type) {
                    0x00200000 -> m.javaClass.getMethod("getBooleanProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(m, id, area)
                    0x00600000 -> m.javaClass.getMethod("getFloatProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(m, id, area)
                    else -> m.javaClass.getMethod("getIntProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(m, id, area)
                }
                if (v != null) { areaCache[id] = area; return v.toString() }
            } catch (_: Throwable) { }
        }
        return ""
    }

    /** Integer write on a specific area (e.g. 0x1000000 for ESC, like the MG menu). */
    fun setIntArea(id: Int, area: Int, value: Int, label: String): Boolean {
        if (BuildConfig.MOCK) { mock[id] = value; return true }
        val m = cpm ?: run { Log.w(TAG, "SET $label ignored: service not ready"); return false }
        return try {
            m.javaClass.getMethod("setIntProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(m, id, area, value)
            Log.i(TAG, "SET $label = $value (0x${Integer.toHexString(id)}, area 0x${Integer.toHexString(area)})")
            true
        } catch (e: Throwable) {
            Log.w(TAG, "SET $label failed: ${(e.cause ?: e).message}")
            false
        }
    }

    /** Float write on [area], area 0 as a fallback (the power windows: area 0x1000000 like the SAIC services). */
    fun setFloatArea(id: Int, area: Int, value: Float, label: String, quiet: Boolean = false): Boolean {
        if (BuildConfig.MOCK) return true
        val m = cpm ?: run { Log.w(TAG, "SET $label ignored: service not ready"); return false }
        val set = try {
            m.javaClass.getMethod("setFloatProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Float::class.javaPrimitiveType)
        } catch (e: Throwable) { Log.w(TAG, "SET $label: no setFloatProperty"); return false }
        for (a in intArrayOf(area, 0)) {
            try {
                set.invoke(m, id, a, value)
                if (!quiet) Log.i(TAG, "SET $label = $value (0x${Integer.toHexString(id)}, area 0x${Integer.toHexString(a)})")
                return true
            } catch (e: Throwable) {
                if (a == 0) Log.w(TAG, "SET $label failed: ${(e.cause ?: e).message}")
            }
        }
        return false
    }

    /** Integer write; reread by the caller to confirm. */
    fun setInt(id: Int, value: Int, label: String): Boolean {
        if (BuildConfig.MOCK) { mock[id] = value; return true }
        val m = cpm ?: run { Log.w(TAG, "SET $label ignored: service not ready"); return false }
        return try {
            m.javaClass.getMethod("setIntProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(m, id, 0, value)
            Log.i(TAG, "SET $label = $value (0x${Integer.toHexString(id)})")
            true
        } catch (e: Throwable) {
            Log.w(TAG, "SET $label failed: ${(e.cause ?: e).message}")
            false
        }
    }

    private fun seedMock() {
        mock[CHRG_TRGT_SOC] = 7; mock[RESER_CTRL] = 2; mock[RESER_ST_HOUR] = 22; mock[RESER_ST_MIN] = 30
        mock[RESER_SP_HOUR] = 6; mock[RESER_SP_MIN] = 0; mock[ALTNG_CHRG_CRNT] = 4; mock[V2X_SP_SOC] = 3; mock[V2X] = 0; mock[DRVNG_PTC_HEAT] = 0
        mock[557880115] = 0   // MASTER_LIGHT_REAR_FOG: off (shortcuts menu screenshots)
        mock[BMS_PACK_VOL] = 352.4f; mock[BMS_PACK_CRNT] = 35.2f; mock[ELEC_CSUMP_PERKM] = 15.6f
        mock[CONS_TOTAL_AFT_CHRG] = 18.4f; mock[CONS_ATC_AFT_CHRG] = 2.1f; mock[CONS_ACCRY_AFT_CHRG] = 0.9f; mock[CONS_RGEN_AFT_CHRG] = 3.2f
        mock[REGEN_RNG_AFT_CHRG] = 50.9f; mock[BMS_CHRG_SP_RSN] = 0
        listOf(252, 248, 272, 276).forEachIndexed { i, v -> mock[0x21401553 + i] = v; mock[0x2140155b + i] = 21 + i % 2; mock[0x21401557 + i] = 0 }
        mock[CONS_TOTAL_AFT_ST] = 3.6f; mock[CONS_ATC_AFT_ST] = 0.5f; mock[CONS_ACCRY_AFT_ST] = 0.2f; mock[CONS_RGEN_AFT_ST] = 0.7f
    }

    // ── Code ↔ percentage conversions (SAIC Energy app tables) ──
    fun targetSocPercent(code: Int?): Int? = code?.takeIf { it in 1..7 }?.let { 30 + it * 10 }
    fun targetSocCode(percent: Int): Int = ((percent - 30) / 10).coerceIn(1, 7)
    fun v2lPercent(code: Int?): Int? = code?.takeIf { it in 1..7 }?.let { 10 + it * 10 }
    fun v2lCode(percent: Int): Int = ((percent - 10) / 10).coerceIn(1, 7)
    fun currentLabel(code: Int?): String = when (code) { 1 -> "6 A"; 2 -> "8 A"; 3 -> "16 A"; 4 -> "Max"; else -> "—" }
}
