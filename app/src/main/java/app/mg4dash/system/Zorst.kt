package app.mg4dash.system

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.mg4dash.R
import app.mg4dash.ui.Toasts

/**
 * MG4Zorst's engine sound (its issue #1, API 1 from MG4Zorst 0.2.10): explicit broadcasts to its ControlReceiver,
 * and its STATE broadcast listened to only while a screen shows it (shortcuts menu tile and window, Sound page) or a
 * steering-wheel star waits for its answer. Nothing shown changes before MG4Zorst answers: no answer within
 * [TIMEOUT_MS] is "Unavailable", a STATE with enabled false is "To allow" (its Startup > Allow external app control
 * switch, which only MG4Zorst can turn on). MG4Dash holds the CONTROL permission by its platform signature.
 * Offered only with MG4Zorst 0.2.10 or later installed, and never in maintenance mode.
 */
object Zorst {
    private const val TAG = "Zorst"
    const val PKG = "com.mg4.zorst"
    const val RECEIVER = "com.mg4.zorst.service.ControlReceiver"
    const val PREFIX = "com.mg4.zorst.action."
    const val PERMISSION = "com.mg4.zorst.permission.CONTROL"
    const val STATE = PREFIX + "STATE"
    /** MG4Zorst 0.2.10, the first with the API. */
    const val MIN_VERSION = 128L
    /** No STATE this long after a request: unavailable (disabled, absent, force-stopped or denied send nothing). */
    const val TIMEOUT_MS = 2_000L

    /** The engines, ids and names as MG4Zorst gives them, in the order of its own list. */
    val ENGINES = listOf("r3" to "Inline 3", "r4" to "I4 Hot Hatch", "r4t" to "Turbo 4", "volvo5" to "Volvo I5",
        "r6" to "Inline 6", "dieseli6" to "Diesel I6", "boxer" to "Flat 4", "flat6" to "Flat 6", "v6" to "V6",
        "v8flat" to "V8 Flat", "v8" to "V8 Cross", "v8tt" to "TT V8", "v10" to "V10", "f1v10" to "F1 V10",
        "v12" to "V12", "13b" to "Mazda 13B", "futuristic" to "Futuristic", "futuristicb" to "Orbit EV")
    /** Engines without forced induction and lift-off sounds. */
    val NO_INDUCTION = setOf("f1v10", "futuristic", "futuristicb")
    val TURBO_STYLES = listOf("Standard BOV", "Flutter", "Surge", "Snap")
    val SUPERCHARGER_STYLES = listOf("Hellcat", "Classic Roots", "Street Blower")

    /** An engine's readable name: MG4Zorst's own label first, then the list, the id last. */
    fun engineName(id: String?, label: String? = null): String =
        label?.takeIf { it.isNotBlank() } ?: ENGINES.firstOrNull { it.first == id }?.second ?: id.orEmpty()

    fun styles(induction: Int): List<String> = when (induction) { 1 -> TURBO_STYLES; 2 -> SUPERCHARGER_STYLES; else -> emptyList() }

    /** What one STATE says. */
    data class State(val enabled: Boolean, val running: Boolean = false, val stopping: Boolean = false, val test: Boolean = false,
                     val engine: String = "", val name: String = "", val induction: Int = -1, val style: Int = -1,
                     val overrun: Int = -1, val volume: Int = -1, val profiles: Boolean = false, val profile: Int = -1) {
        val engineLabel get() = engineName(engine, name)
        val inductionOffered get() = engine !in NO_INDUCTION
    }

    /** [i] as a STATE of API 1; null for anything else. */
    internal fun parse(i: Intent?): State? {
        if (i?.action != STATE || i.getIntExtra("api", 0) != 1) return null
        val enabled = i.getBooleanExtra("enabled", true)
        if (!enabled) return State(enabled = false)
        return State(true, i.getBooleanExtra("running", false), i.getBooleanExtra("stopping", false), i.getBooleanExtra("test", false),
            i.getStringExtra("engine").orEmpty(), i.getStringExtra("name").orEmpty(), i.getIntExtra("induction", -1),
            i.getIntExtra("style", -1), i.getIntExtra("overrun", -1), i.getIntExtra("volume", -1),
            i.getBooleanExtra("profiles", false), i.getIntExtra("profile", -1))
    }

    enum class Status { WAITING, RUNNING, STOPPED, STOPPING, UNAVAILABLE, NOT_ALLOWED }

    /**
     * What to show from the [last] STATE (received at [lastAt]) and the last request (sent at [askedAt]) at [now]: a
     * request unanswered for [TIMEOUT_MS] is unavailable, never stopped; meanwhile the last STATE stays shown.
     * "Stopping" is checked before "running", as MG4Zorst asks.
     */
    internal fun status(last: State?, lastAt: Long, askedAt: Long, now: Long): Status {
        val pending = askedAt > lastAt
        if (pending && now - askedAt >= TIMEOUT_MS) return Status.UNAVAILABLE
        val s = last ?: return Status.WAITING
        return when {
            !s.enabled -> Status.NOT_ALLOWED
            s.stopping -> Status.STOPPING
            s.running -> Status.RUNNING
            else -> Status.STOPPED
        }
    }

    /** What a touch on the switch (tile, window, star) does in [status]. */
    enum class Tap { START, STOP, ASK, WAIT, ALLOW }

    /** A sound fading out starts again (as MG4Zorst's TOGGLE); unknown states only ask again, never a blind toggle. */
    internal fun tap(status: Status, pending: Boolean): Tap = when {
        status == Status.UNAVAILABLE -> Tap.ASK
        pending -> Tap.WAIT
        status == Status.RUNNING -> Tap.STOP
        status == Status.STOPPED || status == Status.STOPPING -> Tap.START
        status == Status.NOT_ALLOWED -> Tap.ALLOW
        else -> Tap.ASK
    }

    /** The command [command] with its [extras] (Int, String or Boolean), sent only to MG4Zorst's receiver. */
    internal fun intent(command: String, extras: Map<String, Any> = emptyMap()): Intent = Intent(PREFIX + command).apply {
        component = ComponentName(PKG, RECEIVER)
        extras.forEach { (k, v) -> when (v) { is Int -> putExtra(k, v); is Boolean -> putExtra(k, v); is String -> putExtra(k, v) } }
    }

    // ── Installed version ──

    internal fun supports(versionCode: Long?): Boolean = versionCode != null && versionCode >= MIN_VERSION

    private fun versionCode(c: Context): Long? = try {
        c.packageManager.getPackageInfo(PKG, 0).longVersionCode
    } catch (_: Exception) { null }

    /** MG4Zorst 0.2.10 or later installed. */
    fun installed(c: Context): Boolean = supports(versionCode(c))

    /** Shown and usable: MG4Zorst recent enough, and not in maintenance mode (nothing is sent there). */
    fun offered(c: Context): Boolean = installed(c) && !Maintenance.blocks(c, "engine sound")

    // ── STATE, while a screen listens ──

    private val main = Handler(Looper.getMainLooper())
    internal var clock: () -> Long = { SystemClock.elapsedRealtime() }
    @Volatile internal var last: State? = null; private set
    @Volatile private var lastAt = 0L
    @Volatile private var askedAt = 0L
    private val owners = LinkedHashMap<Any, () -> Unit>()
    private var registered: Context? = null

    fun status(): Status = status(last, lastAt, askedAt, clock())
    /** A request is waiting for its STATE (not timed out yet). */
    fun pending(): Boolean = askedAt > lastAt && clock() - askedAt < TIMEOUT_MS

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { parse(i)?.let { received(it) } }
    }

    internal fun received(s: State) {
        last = s; lastAt = maxOf(clock(), askedAt + 1)
        Log.i(TAG, "state: enabled ${s.enabled}, running ${s.running}, stopping ${s.stopping}, engine ${s.engine}, volume ${s.volume}")
        changed()
    }

    // ── Settings just sent: shown at once, for [HOLD_MS] at most, until a STATE confirms them ──

    /** How long a setting sent stays shown without MG4Zorst's confirmation (the owner's choice: one second). */
    const val HOLD_MS = 1_000L
    private class Held(val value: (State) -> State, val confirmed: (State) -> Boolean, val at: Long)
    private val held = LinkedHashMap<String, Held>()

    /**
     * MG4Zorst's last STATE with the settings just sent laid over it: each one until a STATE confirms it or [HOLD_MS]
     * has passed, an older STATE meanwhile not putting the previous value back. The sound's on / off is never held.
     */
    fun shown(): State? {
        val s = last ?: return null
        val now = clock()
        held.entries.removeAll { (_, h) -> h.confirmed(s) || now - h.at >= HOLD_MS }
        return held.values.fold(s) { acc, h -> h.value(acc) }
    }

    private fun hold(key: String, value: (State) -> State, confirmed: (State) -> Boolean) {
        held[key] = Held(value, confirmed, clock())
        main.postDelayed({ changed() }, HOLD_MS + 20)
    }

    private fun changed() = owners.values.toList().forEach { try { it() } catch (e: Exception) { Log.w(TAG, "listener: ${e.message}") } }

    private val timeout = Runnable { if (status() == Status.UNAVAILABLE) { Log.i(TAG, "no answer in $TIMEOUT_MS ms: unavailable"); last = null; changed() } }

    /**
     * [owner] shows the state: STATE listened to (registered before asking), and asked again (opening, coming back
     * from sleep). [onChange] runs on the main thread for each STATE and at the timeout. Main thread only.
     */
    fun listen(c: Context, owner: Any, onChange: () -> Unit) {
        if (!offered(c)) return
        owners[owner] = onChange
        if (registered == null) {
            val app = c.applicationContext
            try {
                // Exported: MG4Zorst is another app; only holders of its CONTROL permission can send it
                androidx.core.content.ContextCompat.registerReceiver(app, receiver, IntentFilter(STATE), PERMISSION, null, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
                registered = app
            } catch (e: Exception) { Log.w(TAG, "state receiver: ${e.message}") }
        }
        ask(c)
    }

    /** [owner] no longer shows it; the last one gone, STATE is no longer listened to and what it said is forgotten. */
    fun unlisten(owner: Any) {
        if (owners.remove(owner) == null || owners.isNotEmpty()) return
        registered?.let { try { it.unregisterReceiver(receiver) } catch (_: Exception) {} }
        registered = null
        main.removeCallbacks(timeout)
        last = null; lastAt = 0L; askedAt = 0L; held.clear()
    }

    internal val listening get() = registered != null

    /** Asks for a fresh STATE (never starts the sound). */
    fun ask(c: Context) { send(c, "GET_STATE") }

    /** Sends [command]; false when nothing was sent (maintenance mode, MG4Zorst missing or too old). */
    fun send(c: Context, command: String, extras: Map<String, Any> = emptyMap()): Boolean {
        if (Maintenance.blocks(c, "engine sound")) { Log.i(TAG, "$command not sent: maintenance mode"); return false }
        if (!installed(c)) return false
        try { c.sendBroadcast(intent(command, extras)) } catch (e: Exception) { Log.w(TAG, "$command: ${e.message}"); return false }
        Log.i(TAG, "sent $command ${if (extras.isEmpty()) "" else extras.toString()}")
        askedAt = maxOf(clock(), lastAt + 1)
        main.removeCallbacks(timeout); main.postDelayed(timeout, TIMEOUT_MS + 50)
        changed()
        return true
    }

    /**
     * A touch on the sound's switch: from the state MG4Zorst gave, START or STOP (a single one until it answers);
     * unavailable: asks again; not allowed: says where to allow it. During a call, stopping stays possible but starting
     * is refused. Returns what was done.
     */
    fun toggle(c: Context): Tap {
        val t = tap(status(), pending())
        when (t) {
            Tap.START -> if (inCall(c)) { Toasts.show(c, R.string.zs_call); return Tap.WAIT } else send(c, "START")
            Tap.STOP -> send(c, "STOP")
            Tap.ASK -> ask(c)
            Tap.ALLOW -> { Toasts.show(c, c.getString(R.string.zs_allow_title) + " · " + c.getString(R.string.zs_allow_path), long = true); ask(c) }
            Tap.WAIT -> {}
        }
        return t
    }

    internal var inCall: (Context) -> Boolean = { c -> try { app.mg4dash.ui.Fullscreen.inCall(c) } catch (_: Exception) { false } }

    // ── Settings: sent alone, shown once MG4Zorst confirms them ──

    fun setEngine(c: Context, id: String) = held(c, "engine", { it.copy(engine = id, name = "") }, { it.engine == id }) {
        send(c, "SET_ENGINE", mapOf("engine" to id)) }
    fun setInduction(c: Context, induction: Int, style: Int? = null): Boolean {
        val withStyle = style != null && induction in 1..2
        return held(c, "induction", { if (withStyle) it.copy(induction = induction, style = style!!) else it.copy(induction = induction) },
            { it.induction == induction && (!withStyle || it.style == style) }) {
            send(c, "SET_INDUCTION", if (withStyle) mapOf("induction" to induction, "style" to style!!) else mapOf("induction" to induction)) }
    }
    fun setOverrun(c: Context, overrun: Int) = held(c, "overrun", { it.copy(overrun = overrun) }, { it.overrun == overrun }) {
        send(c, "SET_OVERRUN", mapOf("overrun" to overrun)) }
    fun setVolume(c: Context, volume: Int): Boolean {
        val v = volume.coerceIn(0, 100)
        return held(c, "volume", { it.copy(volume = v) }, { it.volume == v }) { send(c, "SET_VOLUME", mapOf("volume" to v)) }
    }
    fun setProfiles(c: Context, on: Boolean) = held(c, "profiles", { it.copy(profiles = on) }, { it.profiles == on }) {
        send(c, "SET_PROFILES", mapOf("profiles" to on)) }

    /** The setting held before [sending] (so the listeners told by [send] show it); dropped if nothing was sent. */
    private fun held(c: Context, key: String, value: (State) -> State, confirmed: (State) -> Boolean, sending: () -> Boolean): Boolean {
        hold(key, value, confirmed)
        return sending().also { if (!it) held.remove(key) }
    }

    /** MG4Zorst's own screen. */
    fun open(c: Context): Boolean = try {
        c.packageManager.getLaunchIntentForPackage(PKG)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } ?: false
    } catch (e: Exception) { Log.w(TAG, "open: ${e.message}"); false }

    // ── Steering-wheel star: on / off with its answer told ──

    private object Wheel
    /** 0 idle, 1 waiting for the state, 2 waiting for the answer to START / STOP. */
    @Volatile internal var wheelStep = 0; private set

    /**
     * The star's action: STATE listened to for the time of the exchange; a fresh state first, then START or STOP, and
     * MG4Dash's message says what MG4Zorst answered. Ignored in maintenance mode.
     */
    fun wheel(c: Context) {
        val app = c.applicationContext
        if (!offered(app) || wheelStep != 0) return
        wheelStep = 1
        listen(app, Wheel) { wheelStep(app) }
        if (!owners.containsKey(Wheel)) wheelStep = 0
    }

    /** The command the star sent, and how long its answer is waited for once MG4Zorst has acknowledged it. */
    private var wheelSent = Tap.WAIT
    internal const val WHEEL_SETTLE_MS = 3_000L
    private var wheelApp: Context? = null
    private val wheelDeadline = Runnable { wheelApp?.let { if (wheelStep == 2) wheelDone(it, wheelMessage(it, status(), final = true)) } }

    private fun wheelStep(c: Context) {
        if (pending() || wheelStep == 0) return
        val st = status()
        when {
            st == Status.UNAVAILABLE -> wheelDone(c, c.getString(R.string.zs_no_answer_title))
            st == Status.WAITING -> {}
            wheelStep == 1 -> {
                wheelSent = toggle(c)
                if (wheelSent == Tap.START || wheelSent == Tap.STOP) {
                    wheelStep = 2; wheelApp = c
                    main.removeCallbacks(wheelDeadline); main.postDelayed(wheelDeadline, TIMEOUT_MS + WHEEL_SETTLE_MS)
                } else wheelDone(c, null)
            }
            else -> wheelMessage(c, st, final = false)?.let { wheelDone(c, it) }
        }
    }

    /**
     * The star's message for [st] after its command: the sound on or off once MG4Zorst says so. An acknowledgement
     * still showing the former state (the player opening, the fade) waits for the next STATE, until the deadline.
     */
    private fun wheelMessage(c: Context, st: Status, final: Boolean): String? = when {
        st == Status.RUNNING && (wheelSent == Tap.START || final) -> c.getString(R.string.zs_toast_on, last?.engineLabel.orEmpty())
        (st == Status.STOPPED || st == Status.STOPPING) && (wheelSent == Tap.STOP || final) -> c.getString(R.string.zs_toast_off)
        st == Status.NOT_ALLOWED -> c.getString(R.string.zs_allow_title)
        final -> c.getString(R.string.zs_no_answer_title)
        else -> null
    }

    private fun wheelDone(c: Context, msg: String?) {
        msg?.let { Toasts.show(c, it) }
        wheelStep = 0; wheelSent = Tap.WAIT; wheelApp = null
        main.removeCallbacks(wheelDeadline)
        unlisten(Wheel)
    }
}
