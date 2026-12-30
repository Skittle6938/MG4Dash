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
    const val PLUG_AC = 0x2140f43e              // AC connector: 0 unplugged, 2 plugged
    const val PLUG_DC = 0x2140f43f              // DC connector, same values
    const val SPR_CHRG = 557904916               // "SPR_CHRG": unknown role, hidden test in the settings
    const val ONBD_CHRG_AC_CRNT = 560002108      // on-board charger: AC input current (A)
    const val ONBD_CHRG_AC_VOL = 560002109       // on-board charger: AC input voltage (V)
    const val REGEN_RNG_AFT_CHRG = 559980964     // range recovered by braking since the charge (km)
    const val BMS_PACK_VOL = 560002054           // battery pack voltage (V, float)
    const val BAT_VOL = 291518514                // 12 V battery voltage (V, float), stock Vehicle status page
    const val BMS_PACK_CRNT = 560002055          // battery pack current (A, float)
    const val EV_INSTANTANEOUS_CHARGE_RATE = 0x1160030C // mW, + charge / - discharge (AAOS fallback power)
    const val EV_BATTERY_AVG_TEMP = 0x1160030E          // battery pack average temperature (°C, AAOS / VHAL v3)
    const val ENERGY_FLOW = 0x2140a15a          // AAD_ELECVEHSYSMD, global INT32 (stock Energy screen)
    const val TRANSFER_CASE = 0x21704235        // CAL_TRANSFERCASE, first byte describes the fitted drivetrain
    /** Auto high beam / IHC (LAMP_AUTO_MAIN_BEAM, global area 0): 0 = off, 1 = on, 3 = unavailable on _P. */
    const val AUTO_MAIN_BEAM = 0x2140932b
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
    @Volatile private var vendorCluster: Any? = null
    @Volatile private var mClusterGlobalProp: java.lang.reflect.Method? = null
    @Volatile private var mGetInt: java.lang.reflect.Method? = null
    @Volatile private var mGetFloat: java.lang.reflect.Method? = null
    @Volatile private var mGetBool: java.lang.reflect.Method? = null
    @Volatile private var mGetProp: java.lang.reflect.Method? = null
    @Volatile private var mPropVal: java.lang.reflect.Method? = null
    @Volatile private var mSetInt: java.lang.reflect.Method? = null
    @Volatile private var mSetFloat: java.lang.reflect.Method? = null
    private val RHD_UNSET = Any()
    @Volatile private var rhdCache: Any? = RHD_UNSET
    private var appContext: Context? = null
    private val mock = mutableMapOf<Int, Number>()

    internal fun clearRhdForTest() { rhdCache = RHD_UNSET }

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
                override fun onServiceDisconnected(name: ComponentName?) {
                    cpm = null
                    vendorCluster = null
                    mClusterGlobalProp = null
                    mGetInt = null; mGetFloat = null; mGetBool = null
                    mGetProp = null; mPropVal = null; mSetInt = null; mSetFloat = null
                    if (rhdCache == null) rhdCache = RHD_UNSET
                }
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
            val m = carClass.getMethod("getCarManager", String::class.java).invoke(car, svc)
            if (m != null) {
                val cls = m.javaClass
                val ip = Int::class.javaPrimitiveType
                val fp = Float::class.javaPrimitiveType
                mGetInt = runCatching { cls.getMethod("getIntProperty", ip, ip) }.getOrNull()
                mGetFloat = runCatching { cls.getMethod("getFloatProperty", ip, ip) }.getOrNull()
                mGetBool = runCatching { cls.getMethod("getBooleanProperty", ip, ip) }.getOrNull()
                mGetProp = runCatching { cls.getMethod("getProperty", Class::class.java, ip, ip) }.getOrNull()
                mSetInt = runCatching { cls.getMethod("setIntProperty", ip, ip, ip) }.getOrNull()
                mSetFloat = runCatching { cls.getMethod("setFloatProperty", ip, ip, fp) }.getOrNull()
                mPropVal = mGetProp?.returnType?.let { runCatching { it.getMethod("getValue") }.getOrNull() }
            }
            cpm = m
            Log.i(TAG, "CarPropertyManager ready")
            resolveVendorCluster(carClass)
        } catch (e: Throwable) {
            Log.w(TAG, "CarPropertyManager unavailable: ${e.message}")
        }
    }

    private fun resolveVendorCluster(carClass: Class<*>) {
        val c = car ?: return
        val svc = runCatching { carClass.getField("VENDOR_INSTRUMENT_CLUSTER_SERVICE").get(null) as? String }.getOrNull()
            ?: "vendorinstrumentcluster"
        val mgr = runCatching { carClass.getMethod("getCarManager", String::class.java).invoke(c, svc) }.getOrNull()
            ?: return
        val m = runCatching {
            mgr.javaClass.getMethod("getGlobalProperty", Class::class.java, Int::class.javaPrimitiveType)
        }.getOrNull() ?: return
        vendorCluster = mgr
        mClusterGlobalProp = m
    }

    /** Reads a SAIC vendor instrument cluster global integer property (e.g. cluster tab 0x21407b18 on _P). */
    fun readVendorClusterGlobalInt(id: Int): Int? {
        val mgr = vendorCluster ?: return null
        val m = mClusterGlobalProp ?: return null
        return runCatching {
            val raw = m.invoke(mgr, Integer::class.java, id) ?: return@runCatching null
            when (raw) {
                is Number -> raw.toInt()
                else -> (runCatching { raw.javaClass.getMethod("getValue").invoke(raw) }.getOrNull() as? Number)?.toInt()
            }
        }.getOrNull()
    }

    // ── #193: no car read may block the main thread ──
    //
    // Every read is a synchronous binder call into the car service (CarPropertyManager → CarService → VHAL) with no
    // time limit. Should the car service stall on one property, a read on the main thread would freeze the whole home
    // (drawn, no touch, the system bars left shown), at every boot. On the main thread a read is therefore done on a
    // worker and waited for [mainWaitMs] at most: past that, null (as for a property the car does not give), the
    // property left aside until its stuck read returns, and never more than [MAX_STUCK] reads stuck at once.

    /** Longest wait of the main thread for one read. */
    @Volatile internal var mainWaitMs = 300L
    /** Reads stuck at once past which the main thread asks nothing more until one returns. */
    internal const val MAX_STUCK = 3
    /** Read threads at most: the stuck ones and the one in progress. */
    internal const val MAX_THREADS = MAX_STUCK + 1
    /** Key of the car's property list in [hung]. */
    private const val LIST_READ = Int.MIN_VALUE

    private val hung: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val stuck = java.util.concurrent.atomic.AtomicInteger()
    /** Daemon threads named "car-read", [MAX_THREADS] at most, an idle one ended after 30 s. */
    private val reads = java.util.concurrent.ThreadPoolExecutor(0, MAX_THREADS, 30, java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.SynchronousQueue()) { r -> Thread(r, "car-read").apply { isDaemon = true } }

    /** Whether a read of [id] is stuck in the car service (tests, diagnostics). */
    internal fun stuckOn(id: Int): Boolean = id in hung

    /**
     * #193 review: a null just read from [id] means "no answer in time", not "no value": unknown, the caller keeps
     * what it had and does nothing on it. Only on the main thread (elsewhere every read waits for its answer).
     */
    fun unanswered(id: Int): Boolean = onMain() && (id in hung || id in refused || stuck.get() >= MAX_STUCK)

    /** Reads not even started: every read thread busy (unknown, as a stuck one). */
    private val refused: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Tests: the read threads alive. */
    internal fun readThreads(): Int = reads.poolSize

    private fun onMain(): Boolean = android.os.Looper.myLooper() == android.os.Looper.getMainLooper()

    /** [read] at once off the main thread; on it, bounded as described above. */
    internal fun <T> bounded(id: Int, read: () -> T?): T? {
        if (!onMain()) return read()
        refused.remove(id)
        if (id in hung || stuck.get() >= MAX_STUCK) return null
        // 0 running, 1 returned in time, 2 given up on by the main thread
        val state = java.util.concurrent.atomic.AtomicInteger(0)
        val task = try { reads.submit(java.util.concurrent.Callable {
            try { read() } finally {
                if (!state.compareAndSet(0, 1)) {
                    hung.remove(id)
                    stuck.decrementAndGet()
                    Log.i(TAG, "${name(id)} answered at last")
                }
            }
        }) } catch (_: java.util.concurrent.RejectedExecutionException) { refused.add(id); return null }
        return try {
            task.get(mainWaitMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (_: java.util.concurrent.TimeoutException) {
            hung.add(id)
            stuck.incrementAndGet()
            if (state.compareAndSet(0, 2)) {
                Log.w(TAG, "${name(id)}: no answer from the car service in $mainWaitMs ms, left aside until it answers")
                null
            } else {
                // Returned between the timeout and now
                hung.remove(id)
                stuck.decrementAndGet()
                runCatching { task.get() }.getOrNull()
            }
        } catch (_: Throwable) { null }
    }

    /** Tests (mock builds): these properties' reads wait for [testGate], as a car service that does not answer. */
    @Volatile internal var testStalled: Set<Int> = emptySet()
    @Volatile internal var testGate: java.util.concurrent.CountDownLatch? = null

    /** A mock build's read, through the same bound as the car's. */
    private fun <T> mockRead(id: Int, value: () -> T?): T? =
        if (testStalled.isEmpty()) value() else bounded(id) { if (id in testStalled) testGate?.await(); value() }

    private fun name(id: Int) = if (id == LIST_READ) "property list" else "0x" + Integer.toHexString(id)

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
    /** 1.9.1 review: failed reads in a row per property; dropped at [DROP_AFTER] (one failure is no proof, a read can fail while the car wakes). */
    private val failures = java.util.concurrent.ConcurrentHashMap<Int, Int>()
    internal const val DROP_AFTER = 3
    @Volatile private var listed: Set<Int>? = null
    @Volatile private var listTried = false
    /** Tests: the car's list as given, in place of the car's. */
    @Volatile internal var testDeclared: Set<Int>? = null

    /** Whether [id] is still asked for. */
    fun declares(id: Int): Boolean = id !in absent

    /** Whether the car's list holds [id]: null while that list is unknown or unreadable. */
    fun listed(id: Int): Boolean? = bounded(LIST_READ) { carList() }?.contains(id)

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
        if (failures.merge(id, 1, Int::plus)!! < DROP_AFTER) return
        if (absent.add(id)) Log.w("Props", "0x${Integer.toHexString(id)} unreadable $DROP_AFTER times in a row and not in the car's list: no longer asked for")
    }

    /** [v] as read from [id]: a failure noted ([failed]). */
    private fun <T> noted(id: Int, v: T?): T? { if (v == null) failed(id) else failures.remove(id); return v }

    /** Per-(id, area) tracking for [readFloatArea] so an area mismatch never disables [getFloat] on area 0. */
    private val areaAbsent: MutableSet<Long> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val areaFailures = java.util.concurrent.ConcurrentHashMap<Long, Int>()
    internal fun areaKey(id: Int, area: Int): Long = (id.toLong() shl 32) or (area.toLong() and 0xFFFFFFFFL)
    internal fun isAreaAbsent(id: Int, area: Int): Boolean = areaKey(id, area) in areaAbsent
    internal fun clearAreaAbsentForTest() { areaAbsent.clear(); areaFailures.clear() }
    private fun areaFailed(id: Int, area: Int) {
        val k = areaKey(id, area)
        if (k in areaAbsent || listed(id) != false) return
        if (areaFailures.merge(k, 1, Int::plus)!! < DROP_AFTER) return
        if (areaAbsent.add(k)) Log.w("Props", "0x${Integer.toHexString(id)} (area 0x${Integer.toHexString(area)}) unreadable $DROP_AFTER times in a row and not in the car's list: no longer asked for")
    }
    private fun <T> areaNoted(id: Int, area: Int, v: T?): T? {
        val k = areaKey(id, area)
        if (v == null) areaFailed(id, area) else areaFailures.remove(k)
        return v
    }

    fun getInt(id: Int): Int? {
        if (!declares(id)) return null
        if (BuildConfig.MOCK) return noted(id, mock[id]?.toInt())
        val m = cpm ?: return null
        return bounded(id) {
            try {
                val fn = mGetInt ?: m.javaClass.getMethod("getIntProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).also { mGetInt = it }
                noted(id, fn.invoke(m, id, 0) as? Int)
            } catch (_: Throwable) { failed(id); null }
        }
    }

    fun getFloat(id: Int): Float? {
        if (!declares(id)) return null
        if (BuildConfig.MOCK) return mock[id]?.toFloat()
        val m = cpm ?: return null
        return bounded(id) {
            try {
                val fn = mGetFloat ?: m.javaClass.getMethod("getFloatProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).also { mGetFloat = it }
                (fn.invoke(m, id, 0) as? Float)?.takeIf { !it.isNaN() }
            } catch (_: Throwable) { null }
        }
    }

    /**
     * "Whatever the type" read for the recorder: tries integer, float then boolean,
     * on the global area then on the usual areas (driver's seat, row 1…).
     */
    /** Integer read on a specific area (e.g. 0x1000000 for day / night mode). */
    fun readIntArea(id: Int, area: Int): Int? {
        if (!declares(id)) return null
        if (BuildConfig.MOCK) return mockRead(id) { null }
        val m = cpm ?: return null
        return bounded(id) {
            try {
                val fn = mGetInt ?: m.javaClass.getMethod("getIntProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).also { mGetInt = it }
                fn.invoke(m, id, area) as? Int
            } catch (_: Throwable) { null }
        }
    }

    /** Float read on a specific area (e.g. 0x1000000, global area of battery measurements). */
    /** 12 V battery voltage (#90), or null if this firmware does not give a plausible value. */
    fun battery12V(): Float? {
        // No known MG4 firmware gives a real 12 V reading (all report 18.999): hidden in mock / screenshots too
        if (BuildConfig.MOCK) return null
        val v = readFloatArea(BAT_VOL, 0x1000000) ?: readFloatArea(BAT_VOL, 0)
        return v?.takeIf { it in 8f..17f }
    }

    fun readFloatArea(id: Int, area: Int): Float? {
        if (!declares(id) || isAreaAbsent(id, area)) return null
        if (BuildConfig.MOCK) return null
        val m = cpm ?: return null
        return bounded(id) {
            try {
                val fn = mGetFloat ?: m.javaClass.getMethod("getFloatProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).also { mGetFloat = it }
                areaNoted(id, area, fn.invoke(m, id, area) as? Float)
            } catch (_: Throwable) { areaFailed(id, area); null }
        }
    }

    private val areaCache =java.util.concurrent.ConcurrentHashMap<Int, Int>()

    /** The whole byte array of [id] in [area] only (the compatibility report shows each area apart). */
    fun readBytesArea(id: Int, area: Int): ByteArray? {
        if (!declares(id) || BuildConfig.MOCK) return null
        val m = cpm ?: return null
        return bounded(id) {
            try {
                val fn = mGetProp ?: m.javaClass.getMethod("getProperty", Class::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).also { mGetProp = it }
                val pv = fn.invoke(m, ByteArray::class.java, id, area)
                val valFn = mPropVal ?: pv?.javaClass?.getMethod("getValue")?.also { mPropVal = it }
                pv?.let { valFn?.invoke(it) as? ByteArray }
            } catch (_: Throwable) { null }
        }
    }

    /** Byte property (type 0x0070…), or null; areas tried: 0 then the global area 0x1000000. */
    fun readBytes(id: Int): ByteArray? {
        if (!declares(id)) return null
        if (BuildConfig.MOCK) return null
        val m = cpm ?: return null
        return bounded(id) {
            var out: ByteArray? = null
            val fn = try { mGetProp ?: m.javaClass.getMethod("getProperty", Class::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).also { mGetProp = it } } catch (_: Throwable) { null } ?: return@bounded null
            for (area in intArrayOf(0, 0x1000000)) {
                try {
                    val pv = fn.invoke(m, ByteArray::class.java, id, area) ?: continue
                    val valFn = mPropVal ?: pv.javaClass.getMethod("getValue").also { mPropVal = it }
                    out = valFn.invoke(pv) as? ByteArray
                    if (out != null) break
                } catch (_: Throwable) { }
            }
            out
        }
    }

    /**
     * Driving side (calibration CAL_DRIVE_HDL_TYPE, read as allgo's CarPlay service does):
     * 0x00 = left-hand drive, 0x01 = right-hand drive; null if the car does not provide it.
     */
    fun rightHandDrive(): Boolean? {
        if (!BuildConfig.MOCK) {
            val cached = rhdCache
            if (cached !== RHD_UNSET) return cached as Boolean?
        }
        val v = readBytes(CAL_DRIVE_HDL_TYPE)?.firstOrNull()?.toInt()?.let { when (it) { 0 -> false; 1 -> true; else -> null } }
        if (!BuildConfig.MOCK && cpm != null && !unanswered(CAL_DRIVE_HDL_TYPE) && (v != null || !declares(CAL_DRIVE_HDL_TYPE))) rhdCache = v
        return v
    }
    const val CAL_DRIVE_HDL_TYPE = 561005086   // 0x2170421e (YFVehicleProperty)

    fun readAny(id: Int): String = readAnyOrNull(id) ?: ""

    /**
     * [readAny], but null when the car service did not answer in time on the main thread (#193 review): unknown, the
     * caller keeps what it had. "" stays "read, nothing there".
     */
    fun readAnyOrNull(id: Int): String? {
        if (!declares(id)) return ""
        if (BuildConfig.MOCK) return mockRead(id) { mock[id]?.toString() ?: "" }
        val m = cpm ?: return ""
        val type = id and 0x00FF0000
        val areas = areaCache[id]?.let { intArrayOf(it) } ?: intArrayOf(0, 1, 4, 0x10, 0x40, 0x100, 117, 0x1000000)
        return bounded(id) {
            var out: String? = null
            for (area in areas) {
                try {
                    val v = when (type) {
                        0x00200000 -> (mGetBool ?: m.javaClass.getMethod("getBooleanProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).also { mGetBool = it }).invoke(m, id, area)
                        0x00600000 -> (mGetFloat ?: m.javaClass.getMethod("getFloatProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).also { mGetFloat = it }).invoke(m, id, area)
                        else -> (mGetInt ?: m.javaClass.getMethod("getIntProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).also { mGetInt = it }).invoke(m, id, area)
                    }
                    if (v != null) { areaCache[id] = area; out = v.toString(); break }
                } catch (_: Throwable) { }
            }
            out ?: ""
        }
    }

    /** Integer write on a specific area (e.g. 0x1000000 for ESC, like the MG menu). */
    fun setIntArea(id: Int, area: Int, value: Int, label: String): Boolean {
        if (BuildConfig.MOCK) { mock[id] = value; return true }
        val m = cpm ?: run { Log.w(TAG, "SET $label ignored: service not ready"); return false }
        return try {
            val fn = mSetInt ?: m.javaClass.getMethod("setIntProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).also { mSetInt = it }
            fn.invoke(m, id, area, value)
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
            mSetFloat ?: m.javaClass.getMethod("setFloatProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Float::class.javaPrimitiveType).also { mSetFloat = it }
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
            val fn = mSetInt ?: m.javaClass.getMethod("setIntProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).also { mSetInt = it }
            fn.invoke(m, id, 0, value)
            Log.i(TAG, "SET $label = $value (0x${Integer.toHexString(id)})")
            true
        } catch (e: Throwable) {
            Log.w(TAG, "SET $label failed: ${(e.cause ?: e).message}")
            false
        }
    }

    private fun seedMock() {
        mock[ENERGY_FLOW] = 14
        mock[CHRG_TRGT_SOC] = 7; mock[RESER_CTRL] = 2; mock[RESER_ST_HOUR] = 22; mock[RESER_ST_MIN] = 30
        mock[RESER_SP_HOUR] = 6; mock[RESER_SP_MIN] = 0; mock[ALTNG_CHRG_CRNT] = 4; mock[V2X_SP_SOC] = 3; mock[V2X] = 0; mock[DRVNG_PTC_HEAT] = 0
        mock[557880115] = 0   // MASTER_LIGHT_REAR_FOG: off (shortcuts menu screenshots)
        mock[AUTO_MAIN_BEAM] = 1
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
}
