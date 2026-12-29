package app.mg4dash.car

import java.util.concurrent.ConcurrentHashMap

/**
 * Optimistic-hold store extracted from `CarBridge`.
 * Remembers the user's most recent HVAC choices until the car confirms them, for [ANSWER_MS] at least
 * and [forMs] at most, so stale car polls cannot snap UI controls back immediately after a tap (issue #6, #34).
 */
internal object CarHoldStore {
    /**
     * The time the car has to answer (the owner, 22/12): what it reads before is not looked at, the old value may come
     * back for a moment between two readings of the new one.
     */
    const val ANSWER_MS = 1_000L
    const val HOLD_MS = 3_000L
    const val RECIRC_HOLD_MS = 4_000L

    /**
     * A value just chosen by the driver, at [at]: shown at once and until the car reads it, [ANSWER_MS] at least and
     * [forMs] at most.
     */
    open class Chosen<T>(private val value: T, private val at: Long, private val forMs: Long) {
        /** What to show at [now], the car reading [read]; true if still held. */
        fun shown(read: T?, now: Long): Pair<T?, Boolean> = when {
            now < at + ANSWER_MS -> value to true
            read == value || now > at + forMs -> read to false
            else -> value to true
        }
    }

    /**
     * Climate on / off buttons shown at once when touched (#34), held until the car reads the same ([Chosen]) or for
     * [RECIRC_HOLD_MS], then the car's state again (back if it refused). A second quick touch starts from the display.
     */
    enum class Toggle(val get: (VehicleState) -> Boolean?, val set: (VehicleState, Boolean?) -> VehicleState) {
        POWER({ it.hvacOn }, { s, v -> s.copy(hvacOn = v) }),
        AC({ it.acOn }, { s, v -> s.copy(acOn = v) }),
        AUTO({ it.autoOn }, { s, v -> s.copy(autoOn = v) }),
        ECO({ it.ecoOn }, { s, v -> s.copy(ecoOn = v) }),
        DEFROST_FRONT({ it.defrostFront }, { s, v -> s.copy(defrostFront = v) }),
        DEFROST_REAR({ it.defrostRear }, { s, v -> s.copy(defrostRear = v) }),
    }

    @Volatile var holdTemp: Chosen<Float>? = null
    @Volatile var holdFan: Chosen<Int>? = null
    @Volatile var holdRecirc: Chosen<Int>? = null
    @Volatile var holdDir: Chosen<Int>? = null
    val holds = ConcurrentHashMap<Toggle, Chosen<Boolean>>()

    fun held(s: VehicleState, now: Long, probeShown: Float?, probing: Boolean): VehicleState {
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

    fun clearAll() {
        holdTemp = null
        holdFan = null
        holdRecirc = null
        holdDir = null
        holds.clear()
    }
}
