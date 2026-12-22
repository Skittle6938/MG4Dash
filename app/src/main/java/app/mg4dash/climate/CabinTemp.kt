package app.mg4dash.climate

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import app.mg4dash.system.WifiFirst
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.OffsetDateTime
import kotlin.math.roundToInt

/**
 * The temperature inside the car, shown with the climate (idea from #251). The car does not give it to its screen (no
 * property has it), so it comes from the source chosen in the settings: the car's MG iSMART account, a Home Assistant
 * sensor or a Bluetooth thermometer. None by default: nothing shown, nothing read.
 *
 * A value of its own, never mixed with another: neither the outside temperature nor the weather ever stands in for it.
 * Without a reading, or with one too old, a dash.
 *
 * Read only while a screen shows it ([follow]), once for all the screens.
 */
object CabinTemp {
    private const val TAG = "CabinTemp"
    private const val MIN = 60_000L

    /** [everyMs]: between two readings. [keepMs]: how old a reading may be and still be shown. */
    enum class Source(val id: Int, val everyMs: Long, val keepMs: Long) {
        OFF(0, 0, 0),
        ISMART(1, 5 * MIN, 30 * MIN),
        HA(2, MIN, 60 * MIN),
        BLE(3, MIN, 10 * MIN);

        companion object { fun of(id: Int) = values().firstOrNull { it.id == id } ?: OFF }
    }

    /** Why no new reading comes in, said in the settings. */
    enum class Trouble { NONE, NOT_SET, OFFLINE, NO_WIFI, NO_VALUE, REFUSED, TAKEN, NO_BLUETOOTH, SILENT }

    /** A source that gave nothing, and why. */
    open class Failed(val why: Trouble) : IOException(why.name)

    /** [at]: when it was measured, on the clock that never jumps ([SystemClock.elapsedRealtime]). */
    data class Reading(val tempC: Float, val at: Long, val source: Source) {
        val ageMs get() = SystemClock.elapsedRealtime() - at
        val usable get() = ageMs <= source.keepMs
    }

    /** The last reading, kept while the source fails; [trouble] says why nothing newer came. */
    data class State(val reading: Reading? = null, val trouble: Trouble = Trouble.NONE, val busy: Boolean = false)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** Counts the changes of the settings: each one drops the reading under way and starts again. */
    private val settings = MutableStateFlow(0)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var due = 0L
    private var failures = 0
    @Volatile private var asked = false
    private var loop: SharedFlow<Unit>? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The simulated car has no source to read. Replaced by the tests. */
    internal var mock = BuildConfig.MOCK
    private const val MOCK_C = 21f

    /** After failures in a row (server out of reach, account refused): 1, 5, then 15 min. */
    private val PAUSES = longArrayOf(MIN, 5 * MIN, 15 * MIN)
    private const val NO_BLUETOOTH_PAUSE_MS = 15_000L
    /** How long the readings go on once nothing shows them: a page closed and another opened start nothing again. */
    private const val LINGER_MS = 10_000L
    /** How often the text shown is looked at again, for a reading grown too old. */
    private const val TICK_MS = 30_000L

    fun source(c: Context) = Source.of(Prefs(c).cabinTempSource)

    /**
     * To run as long as a screen shows the temperature: it is what makes it read. [show] gets the text to write each time
     * it changes ("21°", a dash without a value), null when no source is chosen: nothing is then shown at all.
     */
    suspend fun follow(c: Context, show: (String?) -> Unit) = settings.collectLatest {
        if (source(c) == Source.OFF) show(null)
        else coroutineScope {
            launch { loop(c).collect {} }
            val tick = flow { while (true) { emit(Unit); delay(TICK_MS) } }
            combine(state, tick) { s, _ -> label(c, s) }.distinctUntilChanged().collect { show(it) }
        }
    }

    /** What is written for [s]; null with no source chosen. Never another temperature than the source's own. */
    internal fun label(c: Context, s: State = state.value): String? {
        val source = source(c)
        if (source == Source.OFF) return null
        val r = s.reading?.takeIf { it.source == source && it.usable } ?: return c.getString(R.string.no_data)
        return "${r.tempC.roundToInt()}°"
    }

    /** The source, its sensor or its account changed: the old readings are forgotten, a new one is made at once. */
    @Synchronized fun changed() {
        _state.value = State()
        due = 0; failures = 0; asked = false
        settings.value++
    }

    /** Asked by hand in the settings: a reading now, whatever the pauses. */
    fun refresh() {
        asked = true
        wake.trySend(Unit)
    }

    @Synchronized private fun loop(c: Context): SharedFlow<Unit> = loop
        ?: flow<Unit> { keepReading(c.applicationContext) }.shareIn(scope, SharingStarted.WhileSubscribed(LINGER_MS)).also { loop = it }

    private suspend fun keepReading(c: Context) = settings.collectLatest {
        while (true) {
            val wait = step(c) ?: break
            withTimeoutOrNull(wait) { wake.receive() }
        }
    }

    /** One reading if it is time for one. How long to wait before the next; null when there is nothing to read. */
    internal suspend fun step(c: Context): Long? {
        val source = source(c)
        if (source == Source.OFF || Maintenance.blocks(c, TAG)) return null
        val turn = settings.value
        val wait = due - SystemClock.elapsedRealtime()
        if (wait > 0 && !asked) return wait
        val byHand = asked
        asked = false
        if (byHand) failures = 0
        note(turn) { it.copy(busy = true) }
        var pause = source.everyMs
        try {
            val r = if (mock) Reading(MOCK_C, SystemClock.elapsedRealtime(), source) else read(c, source, byHand)
            failures = 0
            note(turn) { State(r) }
        } catch (e: CancellationException) {
            // The settings changed or the last screen closed: not a failure, the reading is simply made again
            note(turn) { it.copy(busy = false) }
            throw e
        } catch (e: Exception) {
            val why = why(e)
            pause = pauseAfter(source, why, failures++)
            if (why != state.value.trouble) Log.i(TAG, "$source: no reading ($why, ${e.javaClass.simpleName}), again in ${pause / 1000} s")
            note(turn) { State(it.reading, why) }
        }
        plan(turn, pause)
        return pause
    }

    private suspend fun read(c: Context, source: Source, byHand: Boolean): Reading = when (source) {
        Source.ISMART -> Ismart.read(c, byHand)
        Source.HA -> readHa(c)
        else -> BleThermometer.read(c, byHand)
    }

    /** What a reading left, unless the settings changed meanwhile: it is then nobody's. */
    @Synchronized private fun note(turn: Int, next: (State) -> State) { if (turn == settings.value) _state.value = next(_state.value) }
    @Synchronized private fun plan(turn: Int, pause: Long) { if (turn == settings.value) due = SystemClock.elapsedRealtime() + pause }

    internal fun why(e: Exception): Trouble = when {
        e is Failed -> e.why
        e is WifiFirst.NoWifi -> Trouble.NO_WIFI
        // Home Assistant knows no such sensor any more
        e.message == "HTTP 404" -> Trouble.NO_VALUE
        else -> Trouble.OFFLINE
    }

    /** A source that answers, or that costs nothing to look at again, keeps its pace; the others are left alone longer and longer. */
    internal fun pauseAfter(source: Source, why: Trouble, before: Int): Long = when {
        why == Trouble.NO_BLUETOOTH -> NO_BLUETOOTH_PAUSE_MS
        why == Trouble.NO_WIFI || source == Source.BLE || (source == Source.HA && why == Trouble.NO_VALUE) -> MIN
        else -> PAUSES[before.coerceAtMost(PAUSES.size - 1)]
    }

    private suspend fun readHa(c: Context): Reading {
        val prefs = Prefs(c)
        val sensor = prefs.cabinHaEntity
        if (sensor.isNullOrEmpty() || !prefs.haConfigured) throw Failed(Trouble.NOT_SET)
        val answer = withContext(Dispatchers.IO) { Shortcuts.request(prefs, "GET", "/api/states/" + Uri.encode(sensor), null) }
        return ofHa(JSONObject(answer)) ?: throw Failed(Trouble.NO_VALUE)
    }

    /** The value of a Home Assistant sensor and when it dates from; null when it has none ("unavailable", "unknown", a text). */
    internal fun ofHa(o: JSONObject, now: Long = System.currentTimeMillis()): Reading? {
        val value = o.optString("state").trim().toFloatOrNull() ?: return null
        val unit = o.optJSONObject("attributes")?.optString("unit_of_measurement").orEmpty()
        val t = plausible(if ('F' in unit) (value - 32) * 5 / 9 else value) ?: return null
        // A value that stays the same is still reported (since Home Assistant 2024.4): not an old one
        val at = o.optString("last_reported").ifEmpty { o.optString("last_updated") }
        val reported = try { OffsetDateTime.parse(at).toInstant().toEpochMilli() } catch (_: Exception) { now }
        return Reading(t, measured(reported, now), Source.HA)
    }

    /** A temperature sensor of Home Assistant and what it gives now. */
    data class Sensor(val id: String, val name: String, val value: String)

    private val CAR_WORDS = listOf("interior", "inside", "cabin", "habitacle", "car_", "mg4", "mg_", "saic", "vehicle", "voiture")

    /** The temperature sensors among all that Home Assistant knows, those that sound like a car's first. */
    internal fun sensors(states: JSONArray): List<Sensor> = (0 until states.length()).mapNotNull { i ->
        val o = states.optJSONObject(i) ?: return@mapNotNull null
        val id = o.optString("entity_id")
        val more = o.optJSONObject("attributes") ?: JSONObject()
        val unit = more.optString("unit_of_measurement")
        if (!id.startsWith("sensor.") || (more.optString("device_class") != "temperature" && unit != "°C" && unit != "°F")) return@mapNotNull null
        Sensor(id, more.optString("friendly_name").ifEmpty { id }, "${o.optString("state")} $unit".trim())
    }.sortedWith(compareBy({ s -> CAR_WORDS.none { it in s.id } }, { it.name.lowercase() }))

    /** A moment of the clock on the wall, said on the one that never jumps; never later than now. */
    internal fun measured(at: Long, now: Long = System.currentTimeMillis()): Long =
        SystemClock.elapsedRealtime() - (now - at).coerceAtLeast(0)

    /** A temperature a car can have inside. MG sends 87 (asleep) and -128 (none), directly or through Home Assistant: out. */
    internal fun plausible(t: Float): Float? = t.takeIf { it in -40f..85f }

    /** One line for the compatibility report: the source and how it goes, nothing about the account or the sensor. */
    fun report(c: Context): String {
        val s = state.value
        val age = s.reading?.let { " (${it.ageMs / 1000} s old)" }.orEmpty()
        return "${source(c)}$age, ${s.trouble}"
    }

    /** For the tests: as at the start, nothing left running from the test before. */
    @Synchronized internal fun reset() { scope.coroutineContext.cancelChildren(); loop = null; changed(); mock = BuildConfig.MOCK }
}
