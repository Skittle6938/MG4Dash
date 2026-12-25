package app.mg4dash.ui

import app.mg4dash.system.Prefs

/** The gauges the driver chose to have after the tyres, on their tab of the Vehicle page; off until then. The keys are saved: never renamed. */
class GaugeSet(prefs: Prefs) {
    private val raw = prefs.raw

    /** Turned on, a gauge is what is seen, whatever the tab was left on. */
    var on: Boolean
        get() = raw.getBoolean(ON, false)
        set(v) { raw.edit().putBoolean(ON, v).apply(); if (v) onTyres = false }

    /** The gauges to go through, in their own order; never none. */
    var gauges: List<Gauge>
        get() = raw.getString(SET, null).orEmpty().split(',').mapNotNull(Gauge::of).distinct().sorted().ifEmpty { listOf(Gauge.ARC) }
        set(v) { if (v.isNotEmpty()) raw.edit().putString(SET, v.distinct().sorted().joinToString(",") { it.id }).apply() }

    var look: GaugeLook
        get() = GaugeLook.decode(raw.getString(LOOK, null))
        set(v) = raw.edit().putString(LOOK, v.encode()).apply()

    /** The gauge shown: the last one that was, if it is still one of them. */
    var now: Gauge
        get() = gauges.let { all -> Gauge.of(raw.getString(NOW, null))?.takeIf { it in all } ?: all.first() }
        set(v) { raw.edit().putString(NOW, v.id).apply(); onTyres = false }

    /** The tab was left on the tyres themselves, not on a gauge. */
    var onTyres: Boolean
        get() = raw.getBoolean(ON_TYRES, false)
        set(v) = raw.edit().putBoolean(ON_TYRES, v).apply()

    /** Everything about them, to come back to. */
    data class Saved(val on: Boolean, val gauges: List<Gauge>, val now: Gauge, val look: GaugeLook)
    var all: Saved
        get() = Saved(on, gauges, now, look)
        set(v) { on = v.on; gauges = v.gauges; now = v.now; look = v.look }

    private companion object {
        const val ON = "gauge_other_on"
        const val SET = "gauge_set"
        const val NOW = "gauge_other_now"
        const val LOOK = "gauge_look"
        const val ON_TYRES = "gauge_on_tyres"
    }
}
