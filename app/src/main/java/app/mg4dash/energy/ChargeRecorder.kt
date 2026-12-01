package app.mg4dash.energy

import app.mg4dash.car.VehicleState
import kotlin.math.abs

/**
 * Builds the charge history's sessions from what the car gives every second (01/12/2026), without Android: ChargeLog
 * feeds it, the tests feed it a simulated car.
 *
 * - A session starts when the charge really starts (the power flowing for [SURE] samples) or V2L is switched on, not
 *   at the plugging in: a car plugged in waiting for its charging hours shows and records nothing (owner, 01/12/2026).
 *   It ends when the cable is seen unplugged, at the last moment the power flowed: a charge stopped and restarted, or
 *   paused, stays one session; the time after it, the car left plugged in, is not part of it.
 * - Every second, power = battery voltage × current (negative while charging), added up into kWh. A point of the
 *   curve every [DC_STEP_MS] (fast charge), [V2L_STEP_MS] (V2L) or [AC_STEP_MS] (slow charge), every [IDLE_STEP_MS]
 *   while nothing flows, and where the power stops or starts again.
 * - The screen slept (more than [GAP_MS] without a sample, owner Q7): the kWh of that time come from the % gained and the
 *   battery's capacity, the curve goes straight there, dashed. Charged while it slept with no session (plugged in
 *   waiting, charged at night): the session comes afterwards, estimated the same way.
 * - Less than [MIN_KWH] at the end (a test, a moment's charge): not kept (owner Q9).
 */
class ChargeRecorder(private val capacityKwh: () -> Float) {
    companion object {
        const val DC_STEP_MS = 5_000L
        const val V2L_STEP_MS = 10_000L
        const val AC_STEP_MS = 30_000L
        /** Nothing flowing (a pause, the charge done and the car still plugged in): a point every 5 min. */
        const val IDLE_STEP_MS = 300_000L
        /** More than this without a sample: the screen slept, the time is a gap. */
        const val GAP_MS = 20_000L
        const val MIN_KWH = 0.2f
        /** Below this, the power is not "flowing" (a scheduled charge waiting, the car's own draw). */
        const val ACTIVE_KW = 0.3f
        /** Samples in a row it takes to start a session, or to see the power stop or start again (not one odd reading). */
        const val SURE = 3
        /** The end of a session: the last moment the power flowed, and the drop just after it. */
        const val DROP_MS = 10_000L
        /** % gained while the screen slept, plugged in with no session, that makes one afterwards (not the % settling). */
        const val ASLEEP_MIN_PCT = 2f
        /** After waking, how long the % may take to come up to date. */
        const val WAKE_MS = 120_000L
        /** Fast charge state of the car (getChargeStatus). */
        const val FAST = 10

        /** The usual power of a kind, for the times the screen slept. */
        fun usualKw(kind: ChargeKind): Float = when (kind) { ChargeKind.DC -> 50f; ChargeKind.AC -> 7f; ChargeKind.V2L -> 1f }

        /** A point's power that says the session was flowing (V2L switched off gives exactly 0). */
        fun flowingKw(kind: ChargeKind): Float = if (kind == ChargeKind.V2L) 0.01f else ACTIVE_KW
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
        /** V2L switched on (its button, or the car's "discharging" state). */
        val discharging: Boolean = false,
    )

    sealed class Event {
        data class Started(val session: ChargeSession) : Event()
        data class Ended(val session: ChargeSession) : Event()
        /** Ended with too little energy: not kept. */
        data class Dropped(val session: ChargeSession) : Event()
    }

    /** The session in progress, as last built; null when nothing flowed since the plugging in. */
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
    /** The power flowing (V2L on) as last seen [SURE] times, and the samples since that say otherwise. */
    private var flowing = false
    private var against = 0
    /** The last sample that agreed with [flowing] (ms since the start, kWh, %): where a pause's flat line ends. */
    private var edgeT = 0L
    private var edgeKwh = 0f
    private var edgeSoc: Float? = null
    /** The last moment the power flowed (ms since the start), and the plug's kWh then: where the session ends. */
    private var lastFlowT = 0L
    private var gridAtFlow: Float? = null
    /** With no session: the last sample with a %, and the one before the screen last slept. */
    private var seen: Sample? = null
    private var asleepFrom: Sample? = null
    private var wokeAt = 0L

    /** Takes back a session that was in progress when MG4Dash stopped (its file): continued if still plugged in. */
    fun resume(s: ChargeSession) {
        current = s
        lastNow = s.end
        val last = s.points.lastOrNull()
        val floor = flowingKw(s.kind)
        lastPointT = last?.t ?: -1L
        lastSoc = last?.soc ?: s.socEnd
        accKwh = 0f; accMs = 0L
        flowing = last != null && (last.gap || last.kw >= floor)
        against = 0
        edgeT = last?.t ?: 0L; edgeKwh = s.kwh; edgeSoc = lastSoc
        lastFlowT = s.points.lastOrNull { it.gap || it.kw >= floor }?.t ?: 0L
        gridAtFlow = s.gridKwh
    }

    fun step(x: Sample): Event? {
        val plugged = VehicleState.isPlugged(x.status)
        val cur = current ?: return waiting(x, plugged)
        if (x.status == null) return null
        if (!plugged) {
            val done = close(cur, x)
            current = null; lastStatus = x.status
            seen = if (x.soc != null) x else null; asleepFrom = null; against = 0
            return if (done.kwh >= MIN_KWH) Event.Ended(done) else Event.Dropped(done)
        }
        current = advance(cur, x)
        lastStatus = x.status
        return null
    }

    /** No session yet: one starts when the charge does (or V2L), or afterwards for a charge made while the screen slept. */
    private fun waiting(x: Sample, plugged: Boolean): Event? {
        if (x.status == null) return null
        if (x.soc != null) {
            seen?.let { if (x.now - it.now > GAP_MS) { asleepFrom = it; wokeAt = x.now } }
            seen = x
        }
        lastStatus = x.status
        if (!plugged) { against = 0; asleepFrom = null; return null }
        val kind = kindOf(x)
        val from = asleepFrom?.takeIf { x.now - wokeAt <= WAKE_MS }
        if (from != null && kind != ChargeKind.V2L && x.soc != null && from.soc != null) {
            val moved = x.odometer != null && from.odometer != null && x.odometer != from.odometer
            if (x.soc - from.soc >= ASLEEP_MIN_PCT && !moved) {
                asleepFrom = null; against = 0
                return Event.Started(chargedAsleep(from, x, kind))
            }
        }
        // Plugged in, the charge not started (its hours not come, V2L not switched on): nothing yet (owner, 01/12/2026)
        against = if (flows(kind, x)) against + 1 else 0
        if (against < SURE) return null
        asleepFrom = null
        return Event.Started(open(x))
    }

    private fun kindOf(x: Sample, before: ChargeKind? = null): ChargeKind = when {
        VehicleState.isDischargeMode(x.status) -> ChargeKind.V2L
        before == ChargeKind.V2L -> ChargeKind.V2L
        x.dcGun || x.status == FAST || before == ChargeKind.DC -> ChargeKind.DC
        else -> ChargeKind.AC
    }

    private fun v2lOn(x: Sample) = x.discharging || x.status == 13

    /** The power going in, or V2L switched on (even with nothing plugged into it yet). */
    private fun flows(kind: ChargeKind, x: Sample): Boolean =
        if (kind == ChargeKind.V2L) v2lOn(x) else power(kind, x.volt, x.amp)?.let { it >= ACTIVE_KW } ?: VehicleState.isCharging(x.status)

    /** Power this second (kW, positive), in the session's direction. */
    private fun power(kind: ChargeKind, v: Float?, a: Float?): Float? {
        if (v == null || a == null || v < 100f || v > 900f) return null
        val p = v * a / 1000f
        return (if (kind == ChargeKind.V2L) p else -p).coerceAtLeast(0f)
    }

    /** V2L switched off: what the battery gives then is the car's own use, not V2L's. */
    private fun kwNow(kind: ChargeKind, x: Sample): Float =
        if (kind == ChargeKind.V2L && !v2lOn(x)) 0f else power(kind, x.volt, x.amp) ?: 0f

    private fun stepOf(kind: ChargeKind) = when (kind) { ChargeKind.DC -> DC_STEP_MS; ChargeKind.V2L -> V2L_STEP_MS; ChargeKind.AC -> AC_STEP_MS }

    /** The power before the screen slept, or the kind's usual one. */
    private fun lastKw(pts: List<ChargePoint>, kind: ChargeKind): Float = pts.lastOrNull { !it.gap && it.kw >= ACTIVE_KW }?.kw ?: usualKw(kind)

    private fun open(x: Sample): ChargeSession {
        val kind = kindOf(x)
        val kw = kwNow(kind, x)
        lastNow = x.now; lastPointT = 0L; accKwh = 0f; accMs = 0L; lastSoc = x.soc
        x.volt?.let { lastVolt = it }; x.amp?.let { lastAmp = it }
        flowing = true; against = 0; edgeT = 0L; edgeKwh = 0f; edgeSoc = x.soc; lastFlowT = 0L; gridAtFlow = null
        val s = ChargeSession(
            id = x.now, kind = kind, start = x.now, end = x.now, lat = x.lat, lon = x.lon, socStart = x.soc, socEnd = x.soc,
            odometer = x.odometer, rangeStart = x.range, rangeEnd = x.range, limit = x.limit, v2lStop = x.v2lStop, heat = x.heat,
            outsideTemp = x.outside, open = true, kwMax = kw,
            points = listOf(ChargePoint(0L, x.soc ?: 0f, kw, x.volt ?: 0f, abs(x.amp ?: 0f), 0f)),
        )
        current = s
        return s
    }

    /**
     * Charged while the screen slept, with no session (plugged in waiting for its hours, charged at night): the session
     * made afterwards from the % gained, at the power now or the usual one, dashed. Still charging: it ends now; done:
     * it starts when the car was last seen (the car does not say when it charged).
     */
    private fun chargedAsleep(from: Sample, x: Sample, kind: ChargeKind): ChargeSession {
        val soc0 = from.soc ?: 0f
        val soc1 = x.soc ?: soc0
        val e = (soc1 - soc0) / 100f * capacityKwh()
        val nowKw = power(kind, x.volt, x.amp)?.takeIf { it >= ACTIVE_KW }
        val ms = (e / (nowKw ?: usualKw(kind)) * 3_600_000f).toLong().coerceIn(60_000L, x.now - from.now)
        val start = if (nowKw != null) x.now - ms else from.now
        val kw = e / (ms / 3_600_000f)
        x.volt?.let { lastVolt = it }; x.amp?.let { lastAmp = it }
        val volt = lastVolt; val amp = abs(lastAmp)
        val pts = mutableListOf(ChargePoint(0L, soc0, kw, volt, amp, 0f), ChargePoint(ms, soc1, kw, volt, amp, e, gap = true))
        // Done: it stopped there
        if (nowKw == null) pts += ChargePoint(ms + 1000L, soc1, 0f, volt, amp, e)
        lastNow = x.now; lastPointT = pts.last().t; accKwh = 0f; accMs = 0L; lastSoc = soc1
        flowing = nowKw != null; against = 0; edgeT = x.now - start; edgeKwh = e; edgeSoc = soc1
        lastFlowT = ms; gridAtFlow = null
        val s = ChargeSession(
            id = start, kind = kind, start = start, end = x.now, lat = x.lat ?: from.lat, lon = x.lon ?: from.lon, socStart = soc0, socEnd = soc1,
            kwh = e, kwMax = nowKw ?: 0f, activeMs = ms, odometer = x.odometer ?: from.odometer, rangeStart = from.range, rangeEnd = x.range,
            limit = x.limit ?: from.limit, heat = x.heat, outsideTemp = x.outside ?: from.outside, partial = true, open = true, points = pts,
        )
        current = s
        return s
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
        val now = flows(kind, x)
        if (dt > GAP_MS) {
            // The screen slept: the energy of that time from the % gained (or given in V2L)
            flush(pts, s, t - dt, x)
            val before = lastSoc
            val gained = if (before != null && x.soc != null) (if (kind == ChargeKind.V2L) before - x.soc else x.soc - before).coerceAtLeast(0f) else 0f
            // Waiting before, and hardly anything gained (a charge's %; V2L off gives nothing): only a longer pause
            if (flowing || (kind != ChargeKind.V2L && gained >= 0.5f)) {
                val e = gained / 100f * capacityKwh()
                val est = if (e > 0f) (e / lastKw(pts, kind) * 3_600_000f).toLong().coerceIn(60_000L, dt) else dt
                // Flowing before and after: all along. Otherwise for as long as that energy takes at the power seen (the car
                // does not say when): stopped meanwhile, from the start of the sleep; started meanwhile, up to now
                val ms = if (flowing && now) dt else est
                val at = if (now) t else t - dt + ms
                val kw = if (e > 0f) e / (ms / 3_600_000f) else 0f
                // Not flowing before (the car switched off just after the start, a pause): it rises where it starts, dashed,
                // rather than sloping up from nothing across the whole sleep
                if (!flowing && e > 0f) pts += ChargePoint(maxOf(at - ms, t - dt + 1000L), before ?: pts.last().soc, kw, lastVolt, abs(lastAmp), kwh, gap = true)
                kwh += e
                if (e > 0f) {
                    active += ms
                    if (kind == ChargeKind.AC) grid = grid?.let { it + e / 0.9f }
                    lastFlowT = at; gridAtFlow = grid
                }
                partial = true
                pts += ChargePoint(at, x.soc ?: pts.last().soc, kw, lastVolt, abs(lastAmp), kwh, gap = true)
                lastPointT = at
                if (!now && at < t) { pts += ChargePoint(at + 1000L, x.soc ?: pts.last().soc, 0f, lastVolt, abs(lastAmp), kwh); lastPointT = at + 1000L }
            } else if (now) {
                // Waiting all along, flowing again on waking: flat up to here, rising from now
                val kw = kwNow(kind, x)
                pts += ChargePoint(t - 1000L, lastSoc ?: pts.last().soc, 0f, lastVolt, abs(lastAmp), kwh)
                pts += ChargePoint(t, x.soc ?: pts.last().soc, kw, lastVolt, abs(lastAmp), kwh)
                if (kw > kwMax) kwMax = kw
                lastPointT = t; lastFlowT = t; gridAtFlow = grid
            }
            accKwh = 0f; accMs = 0L
            flowing = now; against = 0
        } else {
            val kw = kwNow(kind, x)
            val e = kw * dt / 3_600_000f
            kwh += e
            if (kw >= ACTIVE_KW) active += dt
            // AC: what the on-board charger takes from the mains (efficiency of the charge)
            if (kind == ChargeKind.AC && x.acVolt != null && x.acAmp != null && x.acVolt in 80f..480f && x.acAmp in 0f..80f) {
                grid = (grid ?: 0f) + x.acVolt * x.acAmp / 1000f * dt / 3_600_000f
            }
            if (now != flowing && ++against >= SURE) {
                // The power stopped, or flowed again: a point right there, so the line does not slope across the pause
                flowing = now; against = 0
                if (now && edgeT > lastPointT) pts += ChargePoint(edgeT, edgeSoc ?: pts.last().soc, 0f, lastVolt, abs(lastAmp), edgeKwh)
                pts += ChargePoint(t, x.soc ?: pts.last().soc, kw, lastVolt, abs(lastAmp), kwh)
                if (kw > kwMax) kwMax = kw
                lastPointT = t; accKwh = 0f; accMs = 0L
            } else {
                if (now == flowing) against = 0
                accKwh += e; accMs += dt
                val step = if (flowing) stepOf(kind) else IDLE_STEP_MS
                if (t - lastPointT >= step || x.status != lastStatus) {
                    val avg = if (accMs > 0) accKwh / (accMs / 3_600_000f) else kw
                    pts += ChargePoint(t, x.soc ?: pts.last().soc, avg, lastVolt, abs(lastAmp), kwh)
                    if (avg > kwMax) kwMax = avg
                    lastPointT = t; accKwh = 0f; accMs = 0L
                }
            }
            if (flowing && now) { lastFlowT = t; gridAtFlow = grid }
        }
        if (now == flowing) { edgeT = t; edgeKwh = kwh; edgeSoc = x.soc ?: edgeSoc }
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
        pts += ChargePoint(t, lastSoc ?: pts.last().soc, accKwh / (accMs / 3_600_000f), lastVolt, abs(lastAmp), s.kwh)
        accKwh = 0f; accMs = 0L
    }

    /**
     * Unplugged: the session closed, at the last moment the power flowed. Seen unplugged after the screen slept: the %
     * now is where the charge ended, at a time estimated from the last power (the car does not say when it was unplugged).
     */
    private fun close(s: ChargeSession, x: Sample): ChargeSession {
        val dt = x.now - lastNow
        val before = lastSoc
        val pts = s.points.toMutableList()
        flush(pts, s, s.end - s.start, x)
        // V2L switched off before the sleep: the % gone meanwhile is the car's own, not V2L's
        if (dt > GAP_MS && x.soc != null && before != null && (flowing || s.kind != ChargeKind.V2L)) {
            val gained = (if (s.kind == ChargeKind.V2L) before - x.soc else x.soc - before).coerceAtLeast(0f)
            if (gained >= 0.5f) {
                val e = gained / 100f * capacityKwh()
                val ms = (e / lastKw(pts, s.kind) * 3_600_000f).toLong().coerceIn(60_000L, dt)
                val t0 = s.end - s.start
                val kw = e / (ms / 3_600_000f)
                if (!flowing) pts += ChargePoint(t0 + 1000L, before, kw, lastVolt, abs(lastAmp), s.kwh, gap = true)
                val kwh = s.kwh + e
                pts += ChargePoint(t0 + ms, x.soc, kw, lastVolt, abs(lastAmp), kwh, gap = true)
                return s.copy(
                    open = false, end = s.start + t0 + ms, kwh = kwh, socEnd = x.soc, partial = true, activeMs = s.activeMs + ms,
                    gridKwh = s.gridKwh?.let { if (s.kind == ChargeKind.AC) it + e / 0.9f else it }, points = pts,
                )
            }
        }
        return endAtLastFlow(s.copy(open = false, points = pts))
    }

    /**
     * The time after the power last flowed (the charge done and the car left plugged in, V2L switched off) is not part
     * of the session, but for the drop at its end: the session ends there, with its energy and % then.
     */
    private fun endAtLastFlow(s: ChargeSession): ChargeSession {
        val keep = s.points.indexOfLast { it.t <= lastFlowT + DROP_MS }
        if (keep < 0 || keep == s.points.size - 1) return s
        val pts = s.points.subList(0, keep + 1).toList()
        val last = pts.last()
        return s.copy(points = pts, end = s.start + last.t, kwh = last.kwh, socEnd = last.soc, gridKwh = gridAtFlow ?: s.gridKwh)
    }
}
