package app.mg4dash.energy

import android.content.Context
import app.mg4dash.BuildConfig
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.VehicleState
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * The charge and V2L history (01/12/2026): every charge (AC, DC) and V2L discharge recorded, on by default, off
 * in the energy card's options. [ChargeRecorder] builds the sessions, [ChargeStore] keeps them, [ChargePlaces] names
 * them. The screens follow [live] (the session in progress) and [history] (the summaries, newest first).
 */
object ChargeLog {
    private const val TAG = "ChargeLog"
    /**
     * The session in progress written for a restart of MG4Dash: at each event, when the power starts or stops flowing,
     * otherwise every 3 minutes at most and only when it changed (#111: it was every minute, also plugged in once done).
     */
    internal const val SAVE_EVERY_MS = 180_000L

    /** What of a session counts as a change worth writing: not its end time or what follows the clock alone. */
    internal fun saveKey(s: ChargeSession) = s.copy(end = 0L, activeMs = 0L, outsideTemp = null, rangeEnd = null)

    /** Whether the session in progress goes to disk now. */
    internal fun saveDue(tick: Long, savedAt: Long, key: ChargeSession, savedKey: ChargeSession?, flowing: Boolean, wasFlowing: Boolean?): Boolean =
        (wasFlowing != null && flowing != wasFlowing) || (key != savedKey && tick - savedAt >= SAVE_EVERY_MS)
    /** The car's clock is back in 2019 for a moment at each wake-up: nothing is timed before it is set again. */
    private const val CLOCK_SANE = 1_704_067_200_000L   // 1 Jan 2024
    private const val SLOW_READ_MS = 10_000L

    private val _live = MutableStateFlow<ChargeSession?>(null)
    /** The session in progress; null until the charge (or V2L) starts after the plugging in, and with the history off. */
    val live: StateFlow<ChargeSession?> = _live
    private val _history = MutableStateFlow<List<ChargeSession>>(emptyList())
    val history: StateFlow<List<ChargeSession>> = _history

    @Volatile private var store: ChargeStore? = null
    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun dir(context: Context) = File(context.applicationContext.filesDir, "charges")

    fun store(context: Context): ChargeStore = store ?: synchronized(this) {
        store ?: ChargeStore(dir(context)).also { store = it }
    }

    /**
     * The power flowing now (V2L switched on): only then the energy card gives way to the live curve and the live page
     * says "in progress" (01/12/2026). A session waiting plugged in (paused, done) shows the car's state instead.
     */
    fun flowing(s: ChargeSession, car: VehicleState): Boolean = when {
        !s.open -> false
        s.kind == ChargeKind.V2L -> VehicleState.isDischarging(car)
        else -> (s.points.lastOrNull()?.kw ?: 0f) >= ChargeRecorder.ACTIVE_KW
    }

    /** The charge limit shown: only where the car applies it itself. */
    fun limitOf(c: Context, s: ChargeSession): Int? = s.limit?.takeIf { s.kind != ChargeKind.V2L && ChargeLimit.offered(c) }

    /** The default name of a session: the driver's, the place's, or null (the screens then show its kind). */
    fun placeTitle(s: ChargeSession): String? = s.name?.takeIf { it.isNotBlank() } ?: s.placeName

    fun start(context: Context) {
        if (app.mg4dash.system.Maintenance.blocks(context, "ChargeLog")) return
        val appCtx = context.applicationContext
        val st = store(appCtx)
        scope.launch { _history.value = st.list() }
        if (BuildConfig.MOCK) return
        if (job?.isActive == true) return
        val prefs = Prefs(appCtx)
        job = scope.launch {
            val rec = ChargeRecorder { prefs.batteryKwh }
            st.loadCurrent()?.let { s ->
                Log.i(TAG, "session in progress taken back: ${s.kind.code} since ${s.start}, ${"%.2f".format(java.util.Locale.US, s.kwh)} kWh")
                rec.resume(s)
            }
            var savedAt = 0L
            var savedKey: ChargeSession? = null
            var wasFlowing: Boolean? = null
            fun saved(c: ChargeSession?, tick: Long) { st.saveCurrent(c); savedAt = tick; savedKey = c?.let { saveKey(it) } }
            // A session taken back is on disk already
            savedKey = rec.current?.let { saveKey(it) }
            var slowAt = -SLOW_READ_MS
            var slow = Slow()
            var lookupAt = 0L
            var lookups = 0
            while (true) {
                delay(1000)
                val now = System.currentTimeMillis()
                if (now < CLOCK_SANE) continue
                if (!prefs.chargeHistory) {
                    if (_live.value != null || savedKey != null) { st.saveCurrent(null); _live.value = null; savedKey = null }
                    continue
                }
                val s = CarBridge.state.value
                val tick = android.os.SystemClock.elapsedRealtime()
                val plugged = VehicleState.isPlugged(s.chargeStatus)
                if (plugged && tick - slowAt >= SLOW_READ_MS) { slowAt = tick; slow = readSlow(appCtx); priceChanged(appCtx) }
                val loc = app.mg4dash.map.LocationRepo.location.value
                val sample = ChargeRecorder.Sample(
                    now = now, status = s.chargeStatus, soc = socOf(s),
                    volt = if (plugged) CarProps.getFloat(CarProps.BMS_PACK_VOL) else null,
                    amp = if (plugged) CarProps.getFloat(CarProps.BMS_PACK_CRNT) else null,
                    dcGun = slow.dc, odometer = s.odometerKm, range = s.rangeKm, lat = loc?.latitude, lon = loc?.longitude,
                    limit = slow.limit, v2lStop = slow.v2lStop, heat = slow.heat, outside = s.outsideTemp, stopReason = slow.reason,
                    acVolt = slow.acVolt, acAmp = slow.acAmp, discharging = VehicleState.isDischarging(s),
                )
                when (val e = rec.step(sample)) {
                    is ChargeRecorder.Event.Started -> {
                        Log.i(TAG, "session started: ${e.session.kind.code}, state ${s.chargeStatus}, ${e.session.socStart} %")
                        lookups = 0; lookupAt = 0L
                        _live.value = withDefaults(e.session, null)
                        saved(_live.value, tick); wasFlowing = null
                    }
                    is ChargeRecorder.Event.Ended -> {
                        val done = withDefaults(e.session, _live.value)
                        Log.i(TAG, "session ended: ${done.kind.code}, ${"%.2f".format(java.util.Locale.US, done.kwh)} kWh, ${done.socStart} → ${done.socEnd} %")
                        st.save(done); saved(null, tick)
                        _live.value = null; wasFlowing = null
                        _history.value = st.list()
                        if (done.placeName == null && done.lat != null) scope.launch { nameLater(appCtx, done.id) }
                    }
                    is ChargeRecorder.Event.Dropped -> {
                        Log.i(TAG, "session dropped: ${"%.2f".format(java.util.Locale.US, e.session.kwh)} kWh")
                        saved(null, tick); _live.value = null; wasFlowing = null
                    }
                    null -> rec.current?.let { c ->
                        val shown = withDefaults(c, _live.value)
                        _live.value = shown
                        val flow = flowing(shown, s)
                        if (saveDue(tick, savedAt, saveKey(shown), savedKey, flow, wasFlowing)) saved(shown, tick)
                        wasFlowing = flow
                    }
                }
                // The place: once there is a position, then again every 2 min without network (5 tries)
                val c = _live.value
                if (c != null && c.placeName == null && c.lat != null && c.lon != null && lookups < 5 && tick - lookupAt >= 120_000L) {
                    lookupAt = tick; lookups++
                    val (la, lo) = c.lat to c.lon
                    scope.launch {
                        val r = ChargePlaces.lookup(la, lo)
                        if (r.station != null || r.address != null) {
                            place = Triple(c.id, r.station, r.address)
                            Log.i(TAG, "place: ${r.station ?: r.address}")
                        }
                    }
                }
            }
        }
    }

    /** Found off the loop: (session, station, address). */
    @Volatile private var place: Triple<Long, String?, String?>? = null
    /** Typed by the driver during the session: (session, change). */
    @Volatile private var edits: Pair<Long, (ChargeSession) -> ChargeSession>? = null

    /**
     * What the recorder does not know, carried from the shown session: its place, a name and a price typed meanwhile,
     * and at its start the price of the place (the last one paid there) or the default one (Q5).
     */
    private fun withDefaults(s: ChargeSession, shown: ChargeSession?): ChargeSession {
        var r = s
        if (shown != null && shown.id == s.id) r = r.copy(name = shown.name, station = shown.station, address = shown.address,
            price = shown.price, paid = shown.paid, free = shown.free)
        place?.takeIf { it.first == s.id }?.let { (_, st, ad) -> r = r.copy(station = st ?: r.station, address = ad ?: r.address); place = null }
        edits?.takeIf { it.first == s.id }?.let { (_, f) -> r = f(r); edits = null }
        if (shown == null || shown.id != s.id) {
            val all = _history.value
            r = r.copy(name = r.name ?: ChargePlaces.namedNear(all, r.lat, r.lon))
            if (r.kind != ChargeKind.V2L && r.price == null && r.paid == null && !r.free) {
                val last = ChargePlaces.lastPriceNear(all, r.lat, r.lon, r.kind)
                r = when {
                    last?.free == true -> r.copy(free = true)
                    last?.pricePerKwh != null -> r.copy(price = last.pricePerKwh)
                    // Slow charge: the home price; fast charge: asked on the card (Q5, Q6)
                    r.kind == ChargeKind.AC -> r.copy(price = defaultPrice?.takeIf { it > 0f })
                    else -> r
                }
            }
        } else if (r.kind != ChargeKind.V2L && r.kind != shown.kind && r.price == defaultPrice && shown.kind == ChargeKind.AC) {
            // Seen as slow at first, then fast: the home price was not meant for it
            r = r.copy(price = null)
        }
        return r
    }

    @Volatile private var defaultPrice: Float? = null

    private suspend fun nameLater(c: Context, id: Long) {
        val s = store(c).list().firstOrNull { it.id == id } ?: return
        val r = ChargePlaces.lookup(s.lat ?: return, s.lon ?: return)
        if (r.station == null && r.address == null) return
        store(c).update(id) { it.copy(station = r.station, address = r.address) }
        _history.value = store(c).list()
    }

    private class Slow(
        val dc: Boolean = false, val limit: Int? = null, val v2lStop: Int? = null, val heat: Boolean = false,
        val reason: Int? = null, val acVolt: Float? = null, val acAmp: Float? = null,
    )

    private fun readSlow(c: Context): Slow {
        ChargeSpeed.readCarCons()
        return Slow(
            dc = CarProps.readIntArea(0x2140f43f, 0x1000000) == 2,
            // The limit only where the car applies it (the test car has none: no limit shown, 01/12/2026)
            limit = if (ChargeLimit.offered(c)) ChargeLimit.read() else null,
            v2lStop = CarProps.v2lPercent(CarProps.getInt(CarProps.V2X_SP_SOC)),
            heat = CarProps.getInt(CarProps.DRVNG_PTC_HEAT) == 0 && EnergyMonitor.batteryHeatPossible,
            reason = CarProps.getInt(CarProps.BMS_CHRG_SP_RSN),
            acVolt = CarProps.getFloat(CarProps.ONBD_CHRG_AC_VOL), acAmp = CarProps.getFloat(CarProps.ONBD_CHRG_AC_CRNT),
        )
    }

    /** The % to the tenth when the car gives it and it agrees with the whole %, else the whole %. */
    fun socOf(s: VehicleState): Float? =
        s.socPrecise?.takeIf { v -> s.batteryPercent == null || kotlin.math.abs(v - s.batteryPercent) < 1.5f } ?: s.batteryPercent?.toFloat()

    /** Reads the default price (the Trips page's kWh price) when the loop starts and when it changes. */
    fun priceChanged(context: Context) { defaultPrice = Prefs(context).kwhPrice.takeIf { it > 0f } }

    // ── Changes from the screens ──

    /** Changes the session in progress (its name or price, typed on the card or the live page). */
    fun editLive(change: (ChargeSession) -> ChargeSession) {
        val s = _live.value ?: return
        edits = s.id to change
        _live.value = change(s)
    }

    fun rename(c: Context, id: Long, name: String?) {
        val n = name?.trim()?.takeIf { it.isNotEmpty() }
        if (_live.value?.id == id) { editLive { it.copy(name = n) }; return }
        scope.launch { store(c).update(id) { it.copy(name = n) }; _history.value = store(c).list() }
    }

    /** The price of a session: per kWh, or the total paid, or free; all null clears it. */
    fun setPrice(c: Context, id: Long, perKwh: Float?, paid: Float?, free: Boolean) {
        val f = { s: ChargeSession -> s.copy(price = perKwh, paid = paid, free = free) }
        if (_live.value?.id == id) { editLive(f); return }
        scope.launch { store(c).update(id, f); _history.value = store(c).list() }
    }

    fun delete(c: Context, id: Long) {
        _history.value = _history.value.filter { it.id != id }
        scope.launch { store(c).delete(id); _history.value = store(c).list() }
    }

    fun deleteAll(c: Context) {
        _history.value = emptyList()
        scope.launch { store(c).deleteAll(); _history.value = emptyList() }
    }

    /** Restores saved charge sessions from a backup synchronously and refreshes [history]. */
    fun replaceAllForRestore(c: Context, sessions: List<ChargeSession>) {
        store(c).replaceAllForRestore(sessions)
        _history.value = store(c).list()
    }

    /** The whole session (curve included): the one in progress, or the saved one. Off the main thread. */
    fun load(c: Context, id: Long): ChargeSession? = _live.value?.takeIf { it.id == id } ?: store(c).load(id)

    // ── Tests and screenshots ──

    internal fun setForTest(live: ChargeSession?, history: List<ChargeSession>) { _live.value = live; _history.value = history }
}
