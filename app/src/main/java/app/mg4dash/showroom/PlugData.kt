package app.mg4dash.showroom

import android.content.Context
import android.graphics.RectF
import app.mg4dash.car.VehicleState
import org.json.JSONArray
import org.json.JSONObject

/**
 * The charge and V2L plug layer (#171, validated mock-up 04/12): assets/showroom/plug.json, one section per view in the
 * car render's pixels (q34 1600 × 720, side 1840 × 680). See [PlugLayer] for the drawing, [PlugTimeline] for the time.
 */
class PlugData(
    val fps: Int, val rest: Float, val dock: Float, val frameTimes: FloatArray, val cols: Int, val rows: Int,
    val colors: Map<PlugMode, Int>, val views: Map<PaintShop.View, ViewData>,
) {
    /**
     * One view: [box] the film's frame (sheets, dock, glow); [outline] the closed flap; [face] per frame, null when the
     * painted face is not seen, else [a, b, c, d, e, f, lum]; [rimBox] the edge's frame, tinted by the paint over [white];
     * [cable] the dashes' line, [dash] thickness, dash, gap; [fade] the two x between which the cable fades out;
     * [socket] the socket's centre and [ping] the plug-in ring's largest diameter.
     */
    class ViewData(
        val w: Int, val h: Int, val box: RectF, val outline: List<FloatArray>, val face: List<FloatArray?>,
        val rimBox: RectF, val white: Float, val cable: List<FloatArray>, val dash: FloatArray, val fade: FloatArray,
        val socket: FloatArray, val ping: Float,
    )

    val frames: Int get() = frameTimes.size

    companion object {
        @Volatile private var loaded: PlugData? = null

        fun get(c: Context): PlugData = loaded ?: synchronized(this) {
            loaded ?: parse(c.assets.open("showroom/plug.json").bufferedReader().use { it.readText() }).also { loaded = it }
        }

        private fun floats(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }
        private fun rect(a: JSONArray) = RectF(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat(), a.getDouble(3).toFloat())
        private fun points(a: JSONArray) = List(a.length()) { floats(a.getJSONArray(it)) }

        fun parse(text: String): PlugData {
            val j = JSONObject(text)
            val t = j.getJSONObject("timing"); val s = j.getJSONObject("sheet"); val col = j.getJSONObject("colors")
            val views = mapOf(PaintShop.View.Q34 to "q34", PaintShop.View.SIDE to "side").mapValues { (_, key) ->
                val v = j.getJSONObject(key)
                val face = v.getJSONArray("face")
                val rim = v.getJSONObject("rim")
                ViewData(v.getInt("w"), v.getInt("h"), rect(v.getJSONArray("box")), points(v.getJSONArray("outline")),
                    List(face.length()) { i -> if (face.isNull(i)) null else floats(face.getJSONArray(i)) },
                    rect(rim.getJSONArray("box")), rim.getDouble("white").toFloat(), points(v.getJSONArray("cable")),
                    floats(v.getJSONArray("dash")), floats(v.getJSONArray("fade")), floats(v.getJSONArray("socket")),
                    v.getDouble("ping").toFloat())
            }
            return PlugData(t.getInt("fps"), t.getDouble("rest").toFloat(), t.getDouble("dock").toFloat(), floats(t.getJSONArray("frame_times")),
                s.getInt("cols"), s.getInt("rows"),
                mapOf(PlugMode.CHARGE to android.graphics.Color.parseColor(col.getString("charge")), PlugMode.V2L to android.graphics.Color.parseColor(col.getString("v2l"))),
                views)
        }
    }
}

/** The charging connector or the V2L adapter. */
enum class PlugMode(val file: String) { CHARGE("charge"), V2L("v2l") }

internal data class PlugState(val connected: Boolean?, val mode: PlugMode, val flowing: Boolean) {
    companion object {
        fun from(s: VehicleState): PlugState {
            val status = s.chargeStatus
            val discharging = VehicleState.isDischarging(s)
            val connected = s.chargeCableConnected
                ?: if (discharging) true else status?.let { VehicleState.isPlugged(it) }
            val mode = if (discharging || VehicleState.isDischargeMode(status)) PlugMode.V2L else PlugMode.CHARGE
            val flowing = connected == true && (discharging || VehicleState.isCharging(status))
            return PlugState(connected, mode, flowing)
        }
    }
}

/**
 * The plug film plays on a connection observed while the car is shown. Opening a view with the cable already in
 * shows it docked. Current flow has its own timing and does not change this timeline.
 */
class PlugTimeline(private val rest: Float, private val dock: Float, private val frameTimes: FloatArray) {
    sealed class Phase {
        /** The car alone (no plug, or the film about to start). */
        data object Rest : Phase()
        /** Film frame [frame] (0 to 44). */
        data class Film(val frame: Int) : Phase()
        /** Plugged in for [sinceMs] (large when shown already plugged). */
        data class Docked(val sinceMs: Long) : Phase()
    }

    var connected: Boolean? = null
        private set
    /** The film's start, null when none plays (or it waits for its pictures: [begin]). */
    private var start: Long? = null
    private var dockAt = 0L
    /** A film wanted, waiting for [begin]. */
    var waiting = false
        private set

    /** The card shown again: its first reading shows the state as it is, without the film. */
    fun reset() { connected = null; waiting = false; start = null }

    /** A known unplugged-to-plugged transition waits for its pictures before [begin]. */
    fun update(plugged: Boolean?, now: Long) {
        if (plugged == null || plugged == connected) return
        val previous = connected
        connected = plugged
        start = null; waiting = false
        if (plugged) {
            waiting = previous == false
            dockAt = now - SETTLED_MS
        }
    }

    /** The film's pictures ready: it starts at [now]. */
    fun begin(now: Long) {
        if (!waiting) return
        waiting = false; start = now; dockAt = now + (dock * 1000).toLong()
    }

    /** No film after all (its pictures could not be read): plugged at once. */
    fun skip(now: Long) { if (waiting) { waiting = false; dockAt = now - SETTLED_MS } }

    fun phase(now: Long): Phase {
        if (connected != true || waiting) return Phase.Rest
        val s = start
        if (s == null || now >= dockAt) return Phase.Docked(now - dockAt)
        val t = (now - s) / 1000f - rest
        if (t < 0f) return Phase.Rest
        var n = 0
        while (n + 1 < frameTimes.size && frameTimes[n + 1] <= t) n++
        return Phase.Film(n)
    }

    /** The film over or none: its sheets can be freed. */
    fun filmDone(now: Long) = phase(now) !is Phase.Film && !waiting && (start == null || now >= dockAt)

    companion object { const val SETTLED_MS = 60_000L }
}
