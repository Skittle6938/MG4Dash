package app.mg4dash.energy

import app.mg4dash.car.VehicleState

/**
 * Builds the charge history's sessions from what the car gives every second (01/12/2026), without Android: ChargeLog
 * feeds it, the tests feed it a simulated car.
 *
 * - A session goes from plugging in to unplugging: a charge stopped and restarted, or scheduled later in the night,
 *   stays one session. It starts when the cable is seen plugged in (a real plugging in, or the screen waking with it
 *   already in) and ends when it is seen unplugged.
 * - Every second, power = battery voltage × current (negative while charging), added up into kWh. A point of the
 *   curve every [DC_STEP_MS] (fast charge, V2L) or [AC_STEP_MS] (slow charge), and at each change of state.
 * - The screen slept (more than [GAP_MS] without a sample, owner Q7): the kWh of that time come from the % gained and the
 *   battery's capacity, the curve goes straight there, dashed.
 * - Less than [MIN_KWH] at the end (plugged in without charging, a test): not kept (owner Q9).
 */
class ChargeRecorder(private val capacityKwh: () -> Float) {
    companion object {
        const val DC_STEP_MS = 5_000L
        const val V2L_STEP_MS = 10_000L
        const val AC_STEP_MS = 30_000L
        /** More than this without a sample: the screen slept, the time is a gap. */
        const val GAP_MS = 20_000L
        const val MIN_KWH = 0.2f
        /** Below this, the power is not "flowing" (a scheduled charge waiting, the car's own draw). */
        const val ACTIVE_KW = 0.3f
        /** Fast charge state of the car (getChargeStatus). */
        const val FAST = 10
    }

    /** What the car gave this second; null = not read. */
    data class Sample(
        val now: Long,
        val status: Int?,
        val soc: Float?,
        val volt: Float? = null,
        val amp: Float? = null,
        val dcGun: Boolean = false,
        val odometer: Int? = null,
        val range: Int? = null,
        val lat: Double? = null,
        val lon: Double? = null,
        val limit: Int? = null,
        val v2lStop: Int? = null,
        val heat: Boolean = false,
        val outside: Float? = null,
        val stopReason: Int? = null,
        /** On-board charger's input (AC): mains voltage and current. */
        val acVolt: Float? = null,
        val acAmp: Float? = null,
    )

    sealed class Event {
        data class Started(val session: ChargeSession) : Event()
        data class Ended(val session: ChargeSession) : Event()
        /** Ended with too little energy: not kept. */
        data class Dropped(val session: ChargeSession) : Event()
    }

    /** The session in progress, as last built; null when nothing is plugged in. */
    var current: ChargeSession? = null; private set

    private var lastNow = 0L
    private var lastPointT = -1L
    private var lastStatus: Int? = null
    /** Energy and time since the last point, for its average power. */
    private var accKwh = 0f
    private var accMs = 0L
    private var lastVolt = 0f
    private var lastAmp = 0f
    private var lastSoc: Float? = null

    /** Takes back a session that was in progress when MG4Dash stopped (its file): continued if still plugged in. */
    fun resume(s: ChargeSession) {
        current = s
        lastNow = s.end
        lastPointT = s.points.lastOrNull()?.t ?: -1L
        lastSoc = s.points.lastOrNull()?.soc ?: s.socEnd
        accKwh = 0f; accMs = 0L
    }

    fun step(x: Sample): Event? {
        val plugged = VehicleState.isPlugged(x.status)
        val cur = current
        if (cur == null) {
            if (!plugged || x.status == null) { lastStatus = x.status; return null }
            return Event.Started(open(x)).also { lastStatus = x.status }
        }
        if (x.status == null) return null
        if (!plugged) {
            val done = close(cur, x)
            current = null; lastStatus = x.status
            return if (done.kwh >= MIN_KWH) Event.Ended(done) else Event.Dropped(done)
        }
        current = advance(cur, x)
        lastStatus = x.status
        return null
    }

    private fun kindOf(x: Sample, before: ChargeKind? = null): ChargeKind = when {
        VehicleState.isDischargeMode(x.status) -> ChargeKind.V2L
        before == ChargeKind.V2L -> ChargeKind.V2L
        x.dcGun || x.status == FAST || before == ChargeKind.DC -> ChargeKind.DC
        else -> ChargeKind.AC
    }

    private fun open(x: Sample): ChargeSession {
        lastNow = x.now; lastPointT = 0L; accKwh = 0f; accMs = 0L; lastSoc = x.soc
        x.volt?.let { lastVolt = it }; x.amp?.let { lastAmp = it }
        val s = ChargeSession(
            id = x.now, kind = kindOf(x), start = x.now, end = x.now, lat = x.lat, lon = x.lon, socStart = x.soc, socEnd = x.soc,
            odometer = x.odometer, rangeStart = x.range, rangeEnd = x.range, limit = x.limit, v2lStop = x.v2lStop, heat = x.heat,
            outsideTemp = x.outside, open = true,
            points = listOf(ChargePoint(0L, x.soc ?: 0f, 0f, x.volt ?: 0f, kotlin.math.abs(x.amp ?: 0f), 0f)),
        )
        current = s
        return s
    }

    /** Power this second (kW, positive), in the session's direction. */
    private fun power(kind: ChargeKind, v: Float?, a: Float?): Float? {
        if (v == null || a == null || v < 100f || v > 900f) return null
        val p = v * a / 1000f
        return (if (kind == ChargeKind.V2L) p else -p).coerceAtLeast(0f)
    }

    private fun advance(s: ChargeSession, x: Sample): ChargeSession {
        val dt = x.now - lastNow
        if (dt <= 0L) return s
        lastNow = x.now
        val kind = kindOf(x, s.kind)
        val t = x.now - s.start
        x.volt?.let { lastVolt = it }; x.amp?.let { lastAmp = it }
        var kwh = s.kwh; var active = s.activeMs; var grid = s.gridKwh; var partial = s.partial
        val pts = s.points.toMutableList()
        var kwMax = s.kwMax
        if (dt > GAP_MS) {
            // The screen slept: the energy of that time from the % gained (or given in V2L)
            flush(pts, s, t - dt, x)
            val before = lastSoc
            val gained = if (before != null && x.soc != null) (if (kind == ChargeKind.V2L) before - x.soc else x.soc - before).coerceAtLeast(0f) else 0f
            val e = gained / 100f * capacityKwh()
            kwh += e
            if (e > 0f) {
                active += dt
                if (kind == ChargeKind.AC) grid = grid?.let { it + e / 0.9f }
            }
            partial = true
            pts += ChargePoint(t, x.soc ?: pts.last().soc, if (e > 0f) e / (dt / 3_600_000f) else 0f, lastVolt, kotlin.math.abs(lastAmp), kwh, gap = true)
            lastPointT = t; accKwh = 0f; accMs = 0L
        } else {
            val kw = power(kind, x.volt, x.amp) ?: 0f
            val e = kw * dt / 3_600_000f
            kwh += e
            accKwh += e; accMs += dt
            if (kw >= ACTIVE_KW) active += dt
            // AC: what the on-board charger takes from the mains (efficiency of the charge)
            if (kind == ChargeKind.AC && x.acVolt != null && x.acAmp != null && x.acVolt in 80f..480f && x.acAmp in 0f..80f) {
                grid = (grid ?: 0f) + x.acVolt * x.acAmp / 1000f * dt / 3_600_000f
            }
            val step = when (kind) { ChargeKind.DC -> DC_STEP_MS; ChargeKind.V2L -> V2L_STEP_MS; ChargeKind.AC -> AC_STEP_MS }
            if (t - lastPointT >= step || x.status != lastStatus) {
                val avg = if (accMs > 0) accKwh / (accMs / 3_600_000f) else kw
                pts += ChargePoint(t, x.soc ?: pts.last().soc, avg, lastVolt, kotlin.math.abs(lastAmp), kwh)
                if (avg > kwMax) kwMax = avg
                lastPointT = t; accKwh = 0f; accMs = 0L
            }
        }
        if (x.soc != null) lastSoc = x.soc
        return s.copy(
            kind = kind, end = x.now, kwh = kwh, kwMax = kwMax, activeMs = active, gridKwh = grid, partial = partial, points = pts,
            socEnd = x.soc ?: s.socEnd, socStart = s.socStart ?: x.soc, rangeEnd = x.range ?: s.rangeEnd, rangeStart = s.rangeStart ?: x.range,
            lat = s.lat ?: x.lat, lon = s.lon ?: x.lon, odometer = s.odometer ?: x.odometer,
            limit = x.limit ?: s.limit, v2lStop = x.v2lStop ?: s.v2lStop, heat = s.heat || x.heat, outsideTemp = s.outsideTemp ?: x.outside,
            stopReason = x.stopReason?.takeIf { it in 1..5 } ?: s.stopReason,
        )
    }

    /** The point of the time before a gap, when some energy since the last point is not on the curve yet. */
    private fun flush(pts: MutableList<ChargePoint>, s: ChargeSession, t: Long, x: Sample) {
        if (accMs < 1000L || t <= lastPointT) return
        pts += ChargePoint(t, lastSoc ?: pts.last().soc, accKwh / (accMs / 3_600_000f), lastVolt, kotlin.math.abs(lastAmp), s.kwh)
        accKwh = 0f; accMs = 0L
    }

    /**
     * Unplugged: the session closed. Seen unplugged after the screen slept: the % now is where the charge ended, at a
     * time estimated from the last power (the car does not say when it was unplugged).
     */
    private fun close(s: ChargeSession, x: Sample): ChargeSession {
        val dt = x.now - lastNow
        if (dt <= GAP_MS || x.soc == null) {
            val pts = s.points.toMutableList()
            flush(pts, s, s.end - s.start, x)
            return s.copy(open = false, points = pts)
        }
        val before = lastSoc ?: return s.copy(open = false)
        val gained = (if (s.kind == ChargeKind.V2L) before - x.soc else x.soc - before).coerceAtLeast(0f)
        if (gained < 0.5f) return s.copy(open = false)
        val e = gained / 100f * capacityKwh()
        val lastKw = s.points.lastOrNull { !it.gap && it.kw >= ACTIVE_KW }?.kw ?: (if (s.kind == ChargeKind.DC) 50f else 7f)
        val ms = (e / lastKw * 3_600_000f).toLong().coerceIn(60_000L, dt)
        val t = (s.end - s.start) + ms
        val kwh = s.kwh + e
        return s.copy(
            open = false, end = s.start + t, kwh = kwh, socEnd = x.soc, partial = true, activeMs = s.activeMs + ms,
            gridKwh = s.gridKwh?.let { if (s.kind == ChargeKind.AC) it + e / 0.9f else it },
            points = s.points + ChargePoint(t, x.soc, e / (ms / 3_600_000f), lastVolt, kotlin.math.abs(lastAmp), kwh, gap = true),
        )
    }
}
