package app.mg4dash.car

/**
 * Where a window without a position sensor is, from how long MG4Dash moved it: 0 = closed, 1 = open.
 *
 * The window travels its whole course in [courseMs] (its calibrated time for that way, or the common one). A move that went
 * the whole way sets the position to 0 or 1 exactly, whatever it was before; a shorter move from an unknown position
 * leaves it unknown. At start the windows are taken as closed, as MG4Control and WinClose do: the driver closes them
 * before leaving, the automatic close does it otherwise. The physical switches are not seen.
 */
class WindowEstimate(position: Float? = 0f) {
    var position: Float? = position
        private set
    private var from: Float? = null
    private var dir = 0
    private var startedAt = 0L

    val moving get() = dir != 0
    /** +1 opening, -1 closing, 0 still. */
    val direction get() = dir

    /** A move starts: +1 opening, -1 closing. */
    fun start(direction: Int, now: Long, courseMs: Long) {
        position = current(now, courseMs)
        from = position; dir = direction.coerceIn(-1, 1); startedAt = now
    }

    /** The move ends; [fullCourse]: it lasted the whole course time, the window is at its stop. */
    fun stop(now: Long, courseMs: Long, fullCourse: Boolean) {
        if (dir == 0) return
        position = if (fullCourse) (if (dir > 0) 1f else 0f) else current(now, courseMs)
        dir = 0; from = null
    }

    /** Position now, null while unknown. */
    fun current(now: Long, courseMs: Long): Float? {
        if (dir == 0) return position
        val f = from ?: return null
        val moved = (now - startedAt).coerceAtLeast(0L).toFloat() / courseMs.coerceAtLeast(1L)
        return (f + dir * moved).coerceIn(0f, 1f)
    }

    /** A measured position (the driver's window), or a known state such as "closed" after the car's own close. */
    fun set(value: Float?) { position = value?.coerceIn(0f, 1f); dir = 0; from = null }
}
