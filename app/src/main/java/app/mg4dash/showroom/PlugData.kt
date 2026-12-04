package app.mg4dash.showroom

import android.content.Context
import android.graphics.RectF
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

/** What the plug brings: a charge (the current goes to the car) or V2L (it comes out of it). */
enum class PlugMode(val file: String) { CHARGE("charge"), V2L("v2l") }

/**
 * The plug film's time (#171): played once when a charge or a V2L starts while the card is shown; shown already
 * plugged, without the film, when the card appears during one; the car back on its own at the end.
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

    var mode: PlugMode? = null
        private set
    private var seen = false
    /** The film's start, null when none plays (or it waits for its pictures: [begin]). */
    private var start: Long? = null
    private var dockAt = 0L
    /** A film wanted, waiting for [begin]. */
    var waiting = false
        private set

    /** The card shown again: its first reading shows the state as it is, without the film. */
    fun reset() { seen = false; waiting = false; start = null }

    /** The car's state read at [now]: true when a film should start (its pictures to prepare, then [begin]). */
    fun update(m: PlugMode?, now: Long): Boolean {
        val first = !seen; seen = true
        if (m == mode && !first) return false
        val prev = mode; mode = m
        start = null; waiting = false
        if (m == null) return false
        // Shown during a charge already running, or from charge to V2L directly: plugged at once
        if (first || prev != null) { dockAt = now - SETTLED_MS; return false }
        waiting = true
        return true
    }

    /** The film's pictures ready: it starts at [now]. */
    fun begin(now: Long) {
        if (!waiting) return
        waiting = false; start = now; dockAt = now + (dock * 1000).toLong()
    }

    /** No film after all (its pictures could not be read): plugged at once. */
    fun skip(now: Long) { if (waiting) { waiting = false; dockAt = now - SETTLED_MS } }

    fun phase(now: Long): Phase {
        if (mode == null || waiting) return Phase.Rest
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
