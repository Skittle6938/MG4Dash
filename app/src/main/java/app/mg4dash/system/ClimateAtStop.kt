package app.mg4dash.system

import android.content.Context
import android.os.SystemClock
import app.mg4dash.car.VehicleState

/**
 * The climate at start (#179, request of 05/12): nothing done (the default), as it was left, always on or always off. Some
 * firmwares turn the climate on at every start whatever its state when the car was switched off. With "as it was left":
 * - the climate as it was while READY (on or off, auto, set point, A/C, fan, airflow, recirculation; not the defrosts)
 *   is saved when the car leaves READY, in the data file, once per stop and only if it changed;
 * - when the car is READY again after a real stop (as #176) or at the first READY after the head unit started, it is
 *   put back through the profile's own application (only what differs is sent, read back, sent once more), then
 *   checked again a little later in case the car turns the climate on after MG4Dash;
 * - never after a short stop, never while "Keep climate on" runs; a change by the driver (the climate key under the
 *   screen, MG4Dash's climate controls) stops it for this start;
 * - a start profile that sets the climate (Comfort ticked, climate on or off) wins: nothing is put back.
 * "Always on" and "always off" put only the climate's on/off at the same moments, with the same rules.
 */
object ClimateAtStop {
    private const val TAG = "ClimAtStop"
    const val KEY = "climate_at_start"
    /** The on/off switch it replaces (never in a beta): on means [LAST]. */
    const val OLD_KEY = "climate_restore"
    const val NOTHING = 0
    const val LAST = 1
    const val ON = 2
    const val OFF = 3
    internal const val SAVED = "clim_at_stop"

    val FIELDS = listOf(PresetField.HVAC, PresetField.AUTO, PresetField.TEMPERATURE, PresetField.AC, PresetField.FAN,
        PresetField.AIRFLOW, PresetField.RECIRC)
    /** How long the climate to put back is merged into the profile's applications after READY. */
    const val WINDOW_MS = 60_000L
    /** Second looks after READY: the car may turn the climate on after MG4Dash put it back. */
    val RECHECK_MS = longArrayOf(15_000L, 45_000L)

    fun mode(c: Context) = Prefs(c).climateAtStart
    fun wanted(c: Context) = mode(c) != NOTHING

    /** The climate now, null while its state is unknown. */
    fun snapshot(s: VehicleState): Map<PresetField, Int>? =
        FIELDS.mapNotNull { f -> f.read(s)?.let { f to it } }.toMap().takeIf { PresetField.HVAC in it }

    internal fun encode(m: Map<PresetField, Int>) = FIELDS.filter { it in m }.joinToString(";") { "${it.name}=${m[it]}" }

    internal fun decode(s: String?): Map<PresetField, Int>? = s?.split(';')?.mapNotNull { part ->
        val (k, v) = part.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
        val f = FIELDS.firstOrNull { it.name == k } ?: return@mapNotNull null
        v.toIntOrNull()?.takeIf { f.accepts(it) }?.let { f to it }
    }?.toMap()?.takeIf { PresetField.HVAC in it }

    /** The car left READY: [last] (the climate while it was READY) saved, if the option is on and it changed. */
    fun remember(c: Context, last: Map<PresetField, Int>?) {
        if (mode(c) != LAST || last == null || keepOnRunning()) return
        val e = encode(last)
        val f = DataFiles.live(c)
        if (f.getString(SAVED, null) == e) return
        f.edit().putString(SAVED, e).apply()
        Log.i(TAG, "climate at the stop saved: $e")
    }

    fun saved(c: Context): Map<PresetField, Int>? = decode(DataFiles.live(c).getString(SAVED, null))

    /** The start profile sets the climate itself (Comfort ticked with the climate on or off): it wins. */
    fun profileSetsClimate(c: Context, id: String) =
        Profiles.enabled(c, id, ProfileCategory.COMFORT) && PresetField.HVAC in Profiles.values(c, id, ProfileCategory.COMFORT)

    /** What to put back: only "off" when it was off (the rest does not apply), empty when nothing is to be done. */
    internal fun targets(saved: Map<PresetField, Int>?): Map<PresetField, Int> = when {
        saved == null -> emptyMap()
        saved[PresetField.HVAC] == 0 -> mapOf(PresetField.HVAC to 0)
        else -> saved
    }

    @Volatile private var armed: Map<PresetField, Int> = emptyMap()
    @Volatile private var armedUntil = 0L

    /** READY after a real stop or after the head unit started: the climate to put back, armed for [WINDOW_MS]. */
    fun arm(c: Context, profileId: String, why: String, now: Long = SystemClock.elapsedRealtime()): Map<PresetField, Int> {
        armed = emptyMap(); armedUntil = 0L
        val mode = mode(c)
        if (mode == NOTHING) return emptyMap()
        if (keepOnRunning()) { Log.i(TAG, "READY ($why): Keep climate on runs, climate left as it is"); return emptyMap() }
        if (profileSetsClimate(c, profileId)) { Log.i(TAG, "READY ($why): the profile sets the climate, it wins"); return emptyMap() }
        val t = when (mode) {
            ON -> mapOf(PresetField.HVAC to 1)
            OFF -> mapOf(PresetField.HVAC to 0)
            else -> targets(saved(c))
        }
        if (t.isEmpty()) { Log.i(TAG, "READY ($why): no climate saved yet"); return t }
        armed = t; armedUntil = now + WINDOW_MS
        Log.i(TAG, "READY ($why): climate ${listOf("", "put back as at the stop", "always on", "always off")[mode]}: ${encode(t)}")
        return t
    }

    /** For the profile's application: the armed climate while its window is open, unless the profile sets the climate. */
    fun pending(c: Context, profileId: String, now: Long = SystemClock.elapsedRealtime()): Map<PresetField, Int> =
        if (now < armedUntil && !profileSetsClimate(c, profileId)) armed else emptyMap()

    /** A second look: true when the car's climate on/off differs from the one put back (it turned it on again). */
    fun drifted(s: VehicleState, now: Long = SystemClock.elapsedRealtime()): Boolean {
        if (now >= armedUntil) return false
        val want = armed[PresetField.HVAC] ?: return false
        val have = PresetField.HVAC.read(s) ?: return false
        return want != have
    }

    fun disarm() { armed = emptyMap(); armedUntil = 0L }

    /**
     * The driver changed the climate (a key, the card, the Climate page, the wheel's pop-up): nothing more is put back
     * at this start, the checks after READY included. Profile writes are not the driver's (CarBridge tells them apart).
     */
    fun userTouched(how: String) {
        if (armedUntil == 0L) return
        Log.i(TAG, "climate changed by the driver ($how): not put back again at this start")
        disarm()
    }

    private fun keepOnRunning() = app.mg4dash.climate.ClimateHold.status.value.phase.let {
        it == app.mg4dash.climate.ClimateHold.Phase.ARMED || it == app.mg4dash.climate.ClimateHold.Phase.WAITING ||
            it == app.mg4dash.climate.ClimateHold.Phase.ON
    }
}
