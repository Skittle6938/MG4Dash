package app.mg4dash.map

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import app.mg4dash.BuildConfig
import app.mg4dash.system.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Guidance from the "DiAuto" Android Auto app (com.drivehub.diauto.mg4, based on Headunit Revived).
 *
 * Unlike the car's stock Android Auto, it receives the next manoeuvre from the phone
 * and broadcasts it (NAVIGATION_UPDATE action, extras found in
 * its code: NavigationUpdateIntent). The broadcast is restricted to a permission of the app;
 * MG4Dash, as a system uid, receives it with no change. With no news for 8 s, guidance
 * is considered finished; or after an empty message (the phone's stop), unless a real one follows ([ENDING_MS]).
 *
 * Contract with MG4Link (22/12; checked by NavEndTest): the phone sends a message when something changes, so it can stay
 * silent for longer than that while the car does not move. MG4Link says its last one again, every 3 s at most, as long
 * as the route is followed and the phone connected; nothing is repeated after an empty message. Without it, the home's
 * map gave way to the weather in the middle of a guidance.
 */
object NavRepo {
    private const val TAG = "Guidance"
    const val ACTION = "com.andrerinas.headunitrevived.NAVIGATION_UPDATE"
    private const val TIMEOUT_MS = 8_000L
    /** After an empty message: MG4Link empties its figures at the stop, but also at a reroute, whose next message comes a second later. */
    internal const val ENDING_MS = 6_000L

    /** Manoeuvre types (Android Auto's NextTurnEnum). */
    object Turn {
        const val DEPART = 1; const val NAME_CHANGE = 2; const val SLIGHT = 3; const val TURN = 4
        const val SHARP = 5; const val U_TURN = 6; const val ON_RAMP = 7; const val OFF_RAMP = 8
        const val FORK = 9; const val MERGE = 10; const val ROUNDABOUT_ENTER = 11
        const val ROUNDABOUT_EXIT = 12; const val ROUNDABOUT = 13; const val STRAIGHT = 14
        const val DESTINATION = 19
    }

    data class Nav(
        val distanceMeters: Int?,
        val timeSeconds: Int?,
        val road: String,
        val eventType: Int,
        val actionText: String,
        val side: Int?,          // 1 left, 2 right, 3 unspecified
        val exitNumber: Int?,
        val angle: Int?,
        val totalMeters: Int?,
        val totalSeconds: Long?,
        val arrival: String,
        val at: Long = System.currentTimeMillis(),
        /** The manoeuvre after this one, if MG4Link sends it (extras next2_…; none sent so far). */
        val then: Then? = null,
        /**
         * The roundabout's way round, sent by MG4Link (#74, 26/11): 1 clockwise (left-hand traffic), 2 anticlockwise,
         * 0 unknown or not a roundabout. turn_angle and turn_number count from the entry in that direction.
         */
        val roundaboutDirection: Int = 0,
        /**
         * The battery left at the destination of [totalMeters], in %, computed by MG4Link (MG4Link #92, 04/12): the
         * same figure as its drop on the Android Auto card and the cluster. Null when MG4Link has none (-1) or is older.
         */
        val arrivalBattery: Int? = null,
        /** The stops Maps plans, in order, the destination last (MG4Link "route_stops", 12/12); empty without a forecast. */
        val stops: List<Stop> = emptyList(),
    )

    /**
     * One stop of the route: its leg from the stop before, the battery on arrival, a charge at chargers only. Every
     * field but [destination] may be missing. [name] and [address] are never logged.
     */
    data class Stop(val legMeters: Long?, val legSeconds: Long?, val arrivalPercent: Int?, val destination: Boolean,
                    val name: String?, val address: String?, val charge: Charge?)
    data class Charge(val departurePercent: Int?, val chargeSeconds: Long?, val maxPowerKw: Int?)

    /** MG4Link's "route_stops" JSON (version 1); empty when blank, of another version or unreadable. */
    internal fun parseStops(json: String?, linkTrue: Boolean = false): List<Stop> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val o = org.json.JSONObject(json)
            if (o.optInt("v", 0) != 1) return emptyList()
            val a = o.optJSONArray("stops") ?: return emptyList()
            fun org.json.JSONObject.long(k: String) = if (has(k) && !isNull(k)) optLong(k, -1L).takeIf { it >= 0 } else null
            // In the scale shown (true SOC): MG4Link tells its own with "battery_scale"
            fun org.json.JSONObject.pct(k: String) = app.mg4dash.system.TrueSocStore.fromLink(if (has(k) && !isNull(k)) optInt(k, -1).takeIf { it in 0..100 } else null, linkTrue)
            fun org.json.JSONObject.text(k: String) = if (has(k) && !isNull(k)) optString(k).trim().takeIf { it.isNotEmpty() } else null
            (0 until a.length()).mapNotNull { i ->
                val s = a.optJSONObject(i) ?: return@mapNotNull null
                val c = s.optJSONObject("charge")
                Stop(s.long("leg_meters"), s.long("leg_seconds"), s.pct("arrival_percent"), s.optBoolean("destination", false),
                    s.text("name"), s.text("address"),
                    c?.let { Charge(it.pct("departure_percent"), it.long("charge_seconds"), it.optInt("max_power_kw", -1).takeIf { k -> k > 0 }) })
            }
        } catch (e: Exception) { Log.w(TAG, "route stops unreadable (${e.javaClass.simpleName})"); emptyList() }
    }

    /** A following manoeuvre: as [Nav]'s eventType, side, exitNumber and angle, and its road. */
    data class Then(val eventType: Int, val side: Int?, val exitNumber: Int?, val angle: Int?, val road: String)

    private val _nav = MutableStateFlow<Nav?>(null)
    val nav: StateFlow<Nav?> = _nav
    private val main = Handler(Looper.getMainLooper())
    private val expire = Runnable { ending = false; if (_nav.value != null) { _nav.value = null; Log.i(TAG, "guidance ended") } }
    private var ending = false

    /** No manoeuvre, no distance, nothing left to drive: what MG4Link sends at the phone's stop, and when no guidance runs. */
    internal fun empty(n: Nav) = n.eventType <= 0 && n.distanceMeters == null && n.totalMeters == null && n.totalSeconds == null

    /** A message from MG4Link; false when it says nothing. An empty one never starts a guidance, nor keeps one going. */
    internal fun take(n: Nav): Boolean {
        if (empty(n)) {
            if (_nav.value != null && !ending) { ending = true; main.removeCallbacks(expire); main.postDelayed(expire, ENDING_MS) }
            return false
        }
        if (_nav.value == null) Log.i(TAG, "guidance received (manoeuvre ${n.eventType})")
        ending = false
        _nav.value = n
        main.removeCallbacks(expire)
        main.postDelayed(expire, TIMEOUT_MS)
        return true
    }

    fun start(context: Context) {
        if (app.mg4dash.system.Maintenance.blocks(context, "NavRepo")) return
        if (BuildConfig.MOCK) return
        try {
            context.applicationContext.registerReceiver(receiver, IntentFilter(ACTION), app.mg4dash.system.Senders.PERMISSION, null)
        } catch (e: Exception) { Log.w(TAG, "guidance listener failed: ${e.message}") }
    }

    private val ROUNDABOUTS = setOf(Turn.ROUNDABOUT_ENTER, Turn.ROUNDABOUT_EXIT, Turn.ROUNDABOUT)
    private var lastRoundabout: String? = null

    /**
     * Each roundabout's raw values as MG4Link sends them, once per roundabout (18/11: its drawing did not show
     * the exit), with the heading drawn: nav_log.txt in the app's folder, 64 KB at most. No position, no road name.
     * Only in the diagnostic mode, off the main thread (#111: it was written at every roundabout).
     */
    private fun logRoundabout(context: Context, n: Nav) {
        if (!logged(context)) return
        val key = "type ${n.eventType}\tside ${n.side}\texit ${n.exitNumber}\tangle ${n.angle}"
        if (key == lastRoundabout) return
        lastRoundabout = key
        writer.post { try {
            val f = java.io.File(context.getExternalFilesDir(null) ?: context.filesDir, "nav_log.txt")
            if (f.length() > 64 * 1024) f.delete()
            val heading = app.mg4dash.ui.NavArrowView.roundaboutHeading(n.side, n.exitNumber, n.angle,
                java.util.Locale.getDefault().country.uppercase() in app.mg4dash.ui.NavArrowView.LEFT_TRAFFIC, n.roundaboutDirection)
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            f.appendText("$stamp\t$key\tdrawn ${heading}°\n")
        } catch (_: Exception) {} }
    }

    /** The roundabouts' log is kept only in the diagnostic mode. */
    internal fun logged(context: Context) = app.mg4dash.system.Prefs(context).raw.getBoolean("diag_mode", false)

    private val writer by lazy { Handler(android.os.HandlerThread("nav-log").apply { start() }.looper) }

    /** For PC screenshots. */
    fun setForTest(n: Nav?) { _nav.value = n }

    /** MG4Link's battery figures are true SOC ("battery_scale" = "true"); absent or "car": the car's % (older MG4Link). */
    internal fun linkTrue(x: android.os.Bundle) = (x.get("battery_scale") as? CharSequence)?.toString()?.trim() == "true"

    /** The guidance as MG4Link's NavigationUpdateIntent extras give it. */
    internal fun fromExtras(x: android.os.Bundle): Nav {
            fun int(k: String) = (x.get(k) as? Number)?.toInt()
            fun str(k: String) = (x.get(k) as? CharSequence)?.toString()?.trim().orEmpty()
            // MG4Link sends every extra, -1 for a figure it does not have: that is no figure (#238)
            fun figure(k: String) = (x.get(k) as? Number)?.toLong()?.takeIf { it >= 0 }
            return Nav(
                distanceMeters = figure("distance_meters")?.toInt(), timeSeconds = figure("time_seconds")?.toInt(),
                road = str("road"), eventType = int("next_event_type") ?: 0, actionText = str("action_text"),
                side = int("turn_side"), exitNumber = int("turn_number"), angle = int("turn_angle"),
                totalMeters = figure("total_distance_meters")?.toInt(), totalSeconds = figure("total_time_seconds"),
                arrival = str("estimated_arrival"),
                then = int("next2_event_type")?.takeIf { it > 0 }?.let {
                    Then(it, int("next2_side"), int("next2_exit")?.takeIf { e -> e > 0 }, int("next2_angle")?.takeIf { a -> a >= 0 }, str("next2_road"))
                },
                roundaboutDirection = int("roundabout_direction")?.takeIf { it in 0..2 } ?: 0,
                arrivalBattery = app.mg4dash.system.TrueSocStore.fromLink(int("arrival_battery_percent")?.takeIf { it in 0..100 }, linkTrue(x)),
                stops = parseStops((x.get("route_stops") as? CharSequence)?.toString(), linkTrue(x)),
            )
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val x = intent.extras ?: return
            val n = fromExtras(x)
            if (take(n) && n.eventType in ROUNDABOUTS) logRoundabout(context, n)
        }
    }
}
