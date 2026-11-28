package app.mg4dash.car

/**
 * When to close the windows on leaving the car (WinClose's logic, as MG4Control kept it):
 * - a trip starts with READY, which disarms;
 * - arming: a speed reached and/or READY for a while ([Arming]);
 * - trigger: READY lost with the lever in P while armed, out of the [COOLDOWN_MS] pause after the last one: the close
 *   is set for [delayMs] later;
 * - cancel: READY back during the delay, or the lever out of P.
 * On the MG4, opening the driver's door in P drops READY. Switching the car off while seated does it too: the windows
 * then close as well (accepted in WinClose). No Android here: clocks and readings come as parameters.
 */
class WindowAutoCloseTrigger(var arming: Arming = Arming.DEFAULT, var delayMs: Long = DELAY_DEFAULT_S * 1000L) {

    /** Arming conditions; null = condition off. Both on: [requireBoth] chooses "either" or "both". None: never armed. */
    data class Arming(val speedKmh: Float?, val afterMs: Long?, val requireBoth: Boolean) {
        companion object { val DEFAULT = Arming(speedKmh = 20f, afterMs = 5 * 60_000L, requireBoth = false) }
    }

    enum class Outcome { NONE, ARMED, PENDING, CLOSE, CANCELLED }

    var armed = false
        private set
    /** When the close is due (pending), else null. */
    var dueAt: Long? = null
        private set
    private var readySince: Long? = null
    private var speedReached = false
    private var lastCloseAt: Long? = null

    /** READY on: a new trip, disarmed; a pending close is cancelled. */
    fun onReady(now: Long): Outcome {
        readySince = now; speedReached = false; armed = false
        return if (dueAt != null) { dueAt = null; Outcome.CANCELLED } else Outcome.NONE
    }

    /** READY lost; [inPark]: lever in P (null: unknown, not enough). */
    fun onReadyLost(now: Long, inPark: Boolean?): Outcome {
        readySince = null
        if (!armed || inPark != true) return Outcome.NONE
        if (lastCloseAt?.let { now - it < COOLDOWN_MS } == true) return Outcome.NONE
        armed = false
        dueAt = now + delayMs
        return Outcome.PENDING
    }

    /** The option turned off while waiting: the close is dropped. True if one was pending. */
    fun cancelPending(): Boolean = (dueAt != null).also { dueAt = null }

    /** Called every second: arming, then the pending close's end or cancel. */
    fun onTick(now: Long, speedKmh: Float?, inPark: Boolean?): Outcome {
        val due = dueAt
        if (due != null) {
            if (inPark == false) { dueAt = null; return Outcome.CANCELLED }
            if (now >= due) { dueAt = null; lastCloseAt = now; return Outcome.CLOSE }
            return Outcome.NONE
        }
        if (readySince == null || armed) return Outcome.NONE
        val s = arming.speedKmh
        if (s != null && speedKmh != null && speedKmh >= s) speedReached = true
        val bySpeed = s != null && speedReached
        val byTime = arming.afterMs?.let { now - readySince!! >= it } ?: false
        val ok = when {
            s != null && arming.afterMs != null -> if (arming.requireBoth) bySpeed && byTime else bySpeed || byTime
            s != null -> bySpeed
            arming.afterMs != null -> byTime
            else -> false
        }
        if (!ok) return Outcome.NONE
        armed = true
        return Outcome.ARMED
    }

    /**
     * The lever, steadied (WinClose 1.3): after parking the gearbox' signal wanders (neutral or unknown when it
     * sleeps, short blips of R or D). P is taken at once; leaving P needs [MOVES] readings of R or D in a row;
     * neutral and unknown keep what was there.
     */
    class GearFilter {
        var inPark: Boolean? = null
            private set
        private var moves = 0

        /** [gear]: 1 P, 2 R, 3 N, 4 D (MG4Dash's model), anything else or null unknown. */
        fun feed(gear: Int?): Boolean? {
            when (gear) {
                1 -> { inPark = true; moves = 0 }
                2, 4 -> { moves++; if (inPark != true || moves >= MOVES) inPark = false }
                else -> { }
            }
            return inPark
        }

        companion object { const val MOVES = 3 }
    }

    /**
     * A physical window switch pressed during the delay: the driver's window (the one read) moved by more than
     * [MANUAL_MOVE] since the close was set.
     */
    fun windowMovedByHand(atStart: Float?, now: Float?): Boolean =
        atStart != null && now != null && Math.abs(now - atStart) > MANUAL_MOVE

    companion object {
        const val MANUAL_MOVE = .03f
        const val COOLDOWN_MS = 60_000L
        const val SPEED_MIN_KMH = 5
        const val SPEED_MAX_KMH = 50
        const val TIME_MIN_MIN = 1
        const val TIME_MAX_MIN = 15
        const val DELAY_MIN_S = 0
        const val DELAY_MAX_S = 30
        const val DELAY_DEFAULT_S = 5
    }
}
