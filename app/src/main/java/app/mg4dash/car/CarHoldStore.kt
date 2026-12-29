package app.mg4dash.car

/**
 * Pure optimistic-hold store extracted from `CarBridge`.
 * Remembers the user's most recent HVAC/EV command for [ANSWER_MS] so stale car polls
 * cannot snap UI controls back immediately after a tap.
 */
internal object CarHoldStore {
    const val ANSWER_MS = 1000L

    enum class Toggle { POWER, AC, AUTO, ECO, DEFROST_FRONT, DEFROST_REAR }

    class Chosen<T>(val value: T, val at: Long)

    @Volatile var hvacOn: Chosen<Boolean>? = null
    @Volatile var acOn: Chosen<Boolean>? = null
    @Volatile var autoOn: Chosen<Boolean>? = null
    @Volatile var ecoOn: Chosen<Boolean>? = null
    @Volatile var defrostFront: Chosen<Boolean>? = null
    @Volatile var defrostRear: Chosen<Boolean>? = null
    @Volatile var recirc: Chosen<Int>? = null
    @Volatile var driverTemp: Chosen<Float>? = null
    @Volatile var fanSpeed: Chosen<Int>? = null
    @Volatile var fanDirection: Chosen<Int>? = null

    fun clearAll() {
        hvacOn = null; acOn = null; autoOn = null; ecoOn = null
        defrostFront = null; defrostRear = null; recirc = null
        driverTemp = null; fanSpeed = null; fanDirection = null
    }

    inline fun <T> fresh(c: Chosen<T>?, now: Long, windowMs: Long = ANSWER_MS): T? =
        if (c != null && now - c.at in 0 until windowMs) c.value else null
}
