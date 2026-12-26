package app.mg4dash.system

import android.content.Context
import android.provider.Settings
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.TrueSoc

/**
 * True SOC at run time ([TrueSoc] for the rules): the bands learnt while driving (always, the option on or off), kept
 * with the data written every 30 s ([DataFiles.live], no write of its own), the table, the option, and the shared key
 * Settings.Global [TrueSoc.KEY] written for MG4Link. Nothing learnt nor written in maintenance mode.
 *
 * The one place that tells what % is shown: [shown] (the true SOC with the option on, else the car's). What is sent
 * to the car, recorded, or used for the capacity, health and learning keeps the car's % ([car]).
 *
 * Two tables: [table], learnt and recomputed every 30 s (learning, the details page's bands), and [shared], the one in
 * use: the table of the key, as MG4Link reads it (rewritten at most once an hour, [TrueSoc.rewrite]). Every % shown
 * goes through [shared], so Dash and MG4Link show the same figure.
 */
object TrueSocStore {
    private const val TAG = "TrueSoc"
    private const val DATA = "tsoc_bins"
    const val PREF = "true_soc"

    @Volatile private var bins: TrueSoc.Bins? = null
    /** The table learnt, recomputed at each save: for the learning and the details page's bands. */
    @Volatile var table: FloatArray = TrueSoc.IDENTITY; private set
    /**
     * The table in use for every % shown: the one written to the key by [sync] (only once written), else the key's
     * as read back; at start the key's (read in maintenance too), or the learnt one without a valid key.
     */
    @Volatile var shared: FloatArray = TrueSoc.IDENTITY; private set
    /** The option, cached (read on every frame shown). */
    @Volatile var on: Boolean = false; private set
    @Volatile private var started = false
    private var lastWrite = 0L
    private var dirty = false
    private val lastVoltAt = LongArray(TrueSoc.BANDS)

    /** At start: the bands read back, the table made, the option read, the key brought up to date. */
    fun start(c: Context) {
        if (started) return
        started = true
        on = Prefs(c).raw.getBoolean(PREF, false)
        load(c)
        recompute(c)
        // The key's table first (what MG4Link shows), read only, maintenance mode included
        shared = read(c)?.table ?: table
        sync(c)
    }

    private fun load(c: Context): TrueSoc.Bins = bins ?: synchronized(this) {
        bins ?: TrueSoc.Bins.decode(DataFiles.live(c).getString(DATA, null)).also { bins = it }
    }

    /** The bands as learnt so far (a copy, for the details page). */
    fun bins(c: Context): TrueSoc.Bins = synchronized(this) { TrueSoc.Bins.decode(load(c).encode()) }

    fun capacity(c: Context): Float = Prefs(c).batteryKwh
    fun model(c: Context): Int = try { BatteryStore.used(c) } catch (_: Exception) { Prefs(c).batteryModel }

    /** Each band's value now, for the details page. */
    fun bands(c: Context): List<TrueSoc.Band> = TrueSoc.bands(bins(c), capacity(c), model(c))

    private fun recompute(c: Context) {
        val b = synchronized(this) { load(c) }
        table = synchronized(this) { TrueSoc.table(TrueSoc.bands(b, capacity(c), model(c))) }
    }

    /** One second driven (EnergyMonitor, as for the capacity): at the car's [soc], [kwh] out, [drop] %, [tenth]. */
    fun drove(c: Context, soc: Float, kwh: Float, drop: Float, tenth: Boolean) {
        if (Maintenance.blocks(c, TAG)) return
        synchronized(this) {
            val b = load(c)
            val before = b.updated
            b.add(soc, kwh, drop, tenth, System.currentTimeMillis())
            if (b.updated != before) dirty = true
        }
    }

    /** One voltage reading while driving or parked (not charging), at the car's [soc]. */
    fun voltage(c: Context, soc: Float, volts: Float, amps: Float) {
        if (Maintenance.blocks(c, TAG)) return
        if (!soc.isFinite() || !volts.isFinite() || !amps.isFinite() || Math.abs(amps) >= TrueSoc.LOW_AMPS || volts !in 250f..500f) return
        val now = System.currentTimeMillis()
        synchronized(this) {
            val b = load(c)
            val idx = TrueSoc.band(soc)
            val count = b.readings[idx]
            if (count >= TrueSoc.MIN_VOLT_READINGS && now - lastVoltAt[idx] in 0L until 30_000L) return
            val before = b.readings[idx]
            b.volt(soc, volts, amps, now)
            if (b.readings[idx] != before) {
                lastVoltAt[idx] = now
                dirty = true
            }
        }
    }

    /** With the data written every 30 s: the bands into that write, the table again, the key if it must be. */
    fun save(c: Context, e: android.content.SharedPreferences.Editor) {
        if (Maintenance.blocks(c, TAG)) return
        val b = bins ?: return
        val encoded = synchronized(this) {
            if (!dirty) null
            else b.encode().also { dirty = false }
        }
        if (encoded != null) e.putString(DATA, encoded)
        recompute(c)
        sync(c)
    }

    /** The option turned on or off (Battery settings): kept, the key written at once. */
    fun setOn(c: Context, value: Boolean) {
        Prefs(c).raw.edit().putBoolean(PREF, value).apply()
        on = value
        Log.i(TAG, "option ${if (value) "on" else "off"}")
        sync(c, force = true)
    }

    /** The table learnt again from nothing (details page, after a confirmation). */
    fun reset(c: Context) {
        if (Maintenance.blocks(c, TAG)) return
        synchronized(this) { load(c).clear(); dirty = false; lastVoltAt.fill(0L) }
        DataFiles.live(c).edit().remove(DATA).apply()
        recompute(c)
        Log.i(TAG, "table reset")
        sync(c, force = true)
    }

    /** The key read back. */
    fun read(c: Context): TrueSoc.Key? = try { TrueSoc.parseKey(Settings.Global.getString(c.contentResolver, TrueSoc.KEY)) } catch (_: Exception) { null }

    /** The key written when it must be ([TrueSoc.rewrite]); [force]: the option changed or the table was reset. */
    @Synchronized
    fun sync(c: Context, force: Boolean = false) {
        if (Maintenance.blocks(c, TAG)) return
        val t = table; val now = System.currentTimeMillis()
        val written = read(c)
        if (!force && !TrueSoc.rewrite(written, on, t, lastWrite, now)) { written?.let { shared = it.table }; return }
        val text = TrueSoc.keyText(on, t)
        try {
            if (!Settings.Global.putString(c.contentResolver, TrueSoc.KEY, text)) throw IllegalStateException("refused")
            lastWrite = now; shared = t.copyOf()
            Log.i(TAG, "key written $text")
        } catch (e: Throwable) { Log.w(TAG, "key not written: $e") }
    }

    /** The car's % now, to the tenth when the car gives it (and agrees with the whole %). */
    fun car(s: VehicleState): Float? =
        s.socPrecise?.takeIf { v -> s.batteryPercent == null || Math.abs(v - s.batteryPercent) < 1.5f } ?: s.batteryPercent?.toFloat()

    /** The % shown: the true SOC with the option on, else the car's. */
    fun shown(s: VehicleState): Float? = car(s)?.let { shown(it) }

    /** A car's % ([soc], recorded or read) in the scale shown. */
    fun shown(soc: Float): Float = if (on) TrueSoc.toTrue(soc, shared) else soc

    /** A car's whole % in the scale shown, rounded. */
    fun shown(soc: Int): Int = if (on) Math.round(TrueSoc.toTrue(soc.toFloat(), shared)) else soc

    /** The trip's start (EnergyMonitor, the car's %) in the scale shown: the gauges' start marker. */
    fun tripStart(): Float? = app.mg4dash.energy.EnergyMonitor.tripStartSoc.value?.let { shown(it.toFloat()) }

    /** The whole % shown now. */
    fun shownPercent(s: VehicleState): Int? = if (!on) s.batteryPercent else shown(s)?.let { Math.round(it) }

    /** A battery % from MG4Link ([linkTrue]: in its true scale) in the scale shown. */
    fun fromLink(pct: Int?, linkTrue: Boolean): Int? = pct?.let { TrueSoc.fromLink(it, linkTrue, on, shared) }

    /** The compatibility report's line: both % (the true one with the table in use), the table in use and the one learnt. */
    fun report(s: VehicleState): String = "True SOC: option=${if (on) "on" else "off"} car=${car(s)?.let { String.format(java.util.Locale.ROOT, "%.1f", it) } ?: "—"} " +
        "true=${car(s)?.let { String.format(java.util.Locale.ROOT, "%.1f", TrueSoc.toTrue(it, shared)) } ?: "—"} " +
        "shared=${TrueSoc.keyText(on, shared).substringAfterLast(';')} learnt=${TrueSoc.keyText(on, table).substringAfterLast(';')}"

    /** Tests: back to nothing known. */
    internal fun forTests(onValue: Boolean = false, t: FloatArray = TrueSoc.IDENTITY) {
        on = onValue; table = t; shared = t; bins = null; started = false; lastWrite = 0L; dirty = false; lastVoltAt.fill(0L)
    }

    /** Tests: the learnt table moved (as a save would), the key left alone. */
    internal fun learntForTests(t: FloatArray) { table = t }
}
