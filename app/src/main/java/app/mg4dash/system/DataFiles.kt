package app.mg4dash.system

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper

/**
 * Trip, consumption and battery data, out of the settings file (#111). Android rewrites a whole preferences file at
 * each save, so a settings file that also holds a year of history was rewritten every few seconds while driving.
 *
 * - [LIVE]: the small running values (totals since the charge, learned powers, battery health sums, % references).
 * - [HISTORY]: what grows (trips, readings, consumption curves, 12 months) and the trip in progress.
 *
 * Both are [Buffered]: `apply()` keeps the change in memory and the file is written at most every [MAX_DELAY_MS], only
 * if something really changed; `commit()` writes at once (period starts, resets). [flushAll] writes everything at
 * once: called when the car stops (out of READY, P, plugged in). A normal stop loses nothing, a power cut 2 min at most.
 */
object DataFiles {
    const val LIVE = "mg4dash_live"
    const val HISTORY = "mg4dash_history"
    const val MAX_DELAY_MS = 120_000L
    private const val SETTINGS = "mg4launcher"
    private const val MIGRATED = "migrated_v1"
    private const val TAG = "DataFiles"

    private val HISTORY_KEYS = setOf("trip_log", "trip_cur", "trip_readings", "em_months")
    private val LIVE_KEYS = setOf("soh_kwh", "soh_drop", "soh_km", "cap_current", "cap_current_drop", "ref_km", "ref_soc", "ref_low")
    /**
     * Stay in the settings file: settings among the data prefixes, and "cap_samples", read there by MG4Link (cross-app
     * contract, see SohContractTest); it changes only when a capacity measurement ends, a few times a month.
     */
    private val SETTINGS_KEYS = setOf("cc_stopped", "cap_samples")

    /** The data file of [key], null for a setting (it stays in mg4launcher.xml). */
    fun fileOf(key: String): String? = when {
        key in SETTINGS_KEYS -> null
        key in HISTORY_KEYS || key.startsWith("cc_") || key.startsWith("trip_") -> HISTORY
        key in LIVE_KEYS || key.startsWith("em_") -> LIVE
        else -> null
    }

    @Volatile private var live: Buffered? = null
    @Volatile private var history: Buffered? = null
    /** The application the files were opened for (a new one per test: its files are opened again). */
    @Volatile private var openedFor: Context? = null

    fun live(c: Context): Buffered = files(c).let { live!! }
    fun history(c: Context): Buffered = files(c).let { history!! }

    private fun files(c: Context) {
        val app = c.applicationContext
        if (openedFor === app && live != null) return
        synchronized(this) {
            if (openedFor === app && live != null) return
            live?.cancel(); history?.cancel()
            live = open(app, LIVE); history = open(app, HISTORY); openedFor = app
        }
    }
    fun of(c: Context, name: String): Buffered = if (name == LIVE) live(c) else history(c)

    private fun open(c: Context, name: String): Buffered {
        migrate(c)
        return Buffered(c.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE), name)
    }

    /** Everything kept in memory written now: the car stops, or MG4Dash is going away. */
    fun flushAll(why: String) {
        app.mg4dash.map.TileCache.flush()
        Log.flush()
        val n = listOfNotNull(live, history).count { it.flush(sync = false) }
        if (n > 0) Log.i(TAG, "written now ($why): $n file(s)")
    }

    /** Tests: the next [live] / [history] read the files again. */
    internal fun resetForTest() { synchronized(this) { live?.cancel(); history?.cancel(); live = null; history = null; openedFor = null } }

    /**
     * Once, before the first read: the data keys move out of the settings file. The new files are written and read
     * back before anything is removed from the settings; a mismatch leaves the settings as they were (tried again at
     * the next start).
     */
    @Synchronized internal fun migrate(c: Context) {
        val app = c.applicationContext
        val liveFile = app.getSharedPreferences(LIVE, Context.MODE_PRIVATE)
        if (liveFile.getBoolean(MIGRATED, false)) return
        val settings = app.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
        val moving = settings.all.filterKeys { fileOf(it) != null }
        val byFile = moving.entries.groupBy { fileOf(it.key)!! }
        for ((name, entries) in byFile) {
            val e = app.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            entries.forEach { (k, v) -> put(e, k, v) }
            if (!e.commit()) { Log.w(TAG, "move to $name not written: settings kept"); return }
        }
        val bad = moving.filter { (k, v) -> app.getSharedPreferences(fileOf(k)!!, Context.MODE_PRIVATE).all[k] != v }
        if (bad.isNotEmpty()) { Log.w(TAG, "move not confirmed for ${bad.keys}: settings kept"); return }
        if (!liveFile.edit().putBoolean(MIGRATED, true).commit()) return
        if (moving.isNotEmpty()) settings.edit().apply { moving.keys.forEach { remove(it) } }.commit()
        Log.i(TAG, "${moving.size} data key(s) moved out of the settings: " + byFile.entries.joinToString { "${it.key} ${it.value.size}" })
    }

    internal fun put(e: SharedPreferences.Editor, k: String, v: Any?) {
        @Suppress("UNCHECKED_CAST")
        when (v) {
            null -> e.remove(k)
            is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); is Long -> e.putLong(k, v)
            is Float -> e.putFloat(k, v); is String -> e.putString(k, v); is Set<*> -> e.putStringSet(k, v as Set<String>)
        }
    }

    /** Size of each file and the settings, for the log at start (#111: to check it at users'). */
    fun sizes(c: Context): String = listOf(SETTINGS, LIVE, HISTORY).joinToString { n ->
        "$n ${java.io.File(c.applicationContext.dataDir, "shared_prefs/$n.xml").length() / 1024} kB"
    }

    /**
     * The memory chip's own wear report, read-only (#111): life_time ("0x01 0x01": 0 to 10 % of its life used, each
     * step 10 %) and pre_eol_info (1 normal, 2 warning, 3 urgent). Null when the system refuses it.
     */
    fun emmcHealth(): String? = try {
        java.io.File("/sys/class/mmc_host").listFiles()?.flatMap { h -> h.listFiles { f -> f.name.contains(':') }?.toList().orEmpty() }
            ?.mapNotNull { d ->
                val v = listOf("name", "manfid", "date", "life_time", "pre_eol_info").mapNotNull { n ->
                    try { java.io.File(d, n).readText().trim().takeIf { it.isNotEmpty() }?.let { "$n=$it" } } catch (_: Exception) { null }
                }
                if (v.isEmpty()) null else "${d.name}: ${v.joinToString(" ")}"
            }?.takeIf { it.isNotEmpty() }?.joinToString(" | ")
    } catch (_: Exception) { null }

    /**
     * What each ext4 partition was sent since it was formatted and since this boot (#111), in MB, read-only:
     * lifetime_write_kbytes and session_write_kbytes. Null when the system refuses it (the adb shell is refused).
     */
    fun ext4Writes(): String? = try {
        java.io.File("/sys/fs/ext4").listFiles { f -> f.name.startsWith("mmcblk") || f.name.startsWith("dm-") }?.sortedBy { it.name }
            ?.mapNotNull { d ->
                fun mb(n: String) = try { java.io.File(d, n).readText().trim().toLong() / 1024 } catch (_: Exception) { null }
                val life = mb("lifetime_write_kbytes") ?: return@mapNotNull null
                "${d.name} ${life} MB (boot ${mb("session_write_kbytes") ?: "?"} MB)"
            }?.takeIf { it.isNotEmpty() }?.joinToString(", ")
    } catch (_: Exception) { null }

    /** Writes of each data file since the last call (the hourly log line). */
    fun writesSinceLast(): String = listOfNotNull(live, history).joinToString { "${it.name} ${it.takeWrites()}" }

    /** The car stopping: true once when it leaves READY, goes into P or is plugged in (unknown readings never count). */
    class Stops {
        private var ready: Boolean? = null; private var park: Boolean? = null; private var plugged: Boolean? = null
        fun step(ready: Boolean?, park: Boolean?, plugged: Boolean?): Boolean {
            val stop = this.ready == true && ready == false || this.park == false && park == true || this.plugged == false && plugged == true
            if (ready != null) this.ready = ready
            if (park != null) this.park = park
            if (plugged != null) this.plugged = plugged
            return stop
        }
    }

    /**
     * A preferences file whose `apply()` only changes memory: written at most every [MAX_DELAY_MS] after the first
     * change, and not at all when the values end up as stored. `commit()` and [flush] write at once.
     */
    class Buffered(private val file: SharedPreferences, val name: String) : SharedPreferences {
        private val lock = Any()
        /** Changes not written yet; a null value is a removal. */
        private val pending = HashMap<String, Any?>()
        private var cleared = false
        private var writes = 0
        private val main = Handler(Looper.getMainLooper())
        private val later = Runnable { flush(sync = false) }
        private var scheduled = false

        fun takeWrites(): Int = synchronized(lock) { writes.also { writes = 0 } }
        internal fun dirty(): Boolean = synchronized(lock) { cleared || pending.isNotEmpty() }
        private fun nothingToWrite(): Boolean = !dirty()
        internal fun cancel() { main.removeCallbacks(later) }

        /** Writes the changes kept in memory; false when there was nothing to write or the file refused them (kept then). */
        fun flush(sync: Boolean): Boolean {
            val ok: Boolean
            synchronized(lock) {
                main.removeCallbacks(later); scheduled = false
                if (!cleared && pending.isEmpty()) return false
                val e = file.edit()
                if (cleared) e.clear()
                pending.forEach { (k, v) -> put(e, k, v) }
                writes++
                ok = if (sync) e.commit() else { e.apply(); true }
                // Refused (a full disk): kept in memory for the next write
                if (ok) { pending.clear(); cleared = false }
            }
            return ok
        }

        /** [k] from memory when changed there (null value: removed), from the file otherwise. */
        private inline fun <T> read(k: String, d: T, fromFile: () -> T): T = synchronized(lock) {
            @Suppress("UNCHECKED_CAST")
            when { pending.containsKey(k) -> (pending[k] as T?) ?: d; cleared -> d; else -> fromFile() }
        }

        override fun getAll(): MutableMap<String, *> = synchronized(lock) {
            HashMap<String, Any?>(if (cleared) emptyMap() else file.all).apply {
                pending.forEach { (k, v) -> if (v == null) remove(k) else put(k, v) }
            }
        }
        override fun getString(k: String, d: String?): String? = read(k, d) { file.getString(k, d) }
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(k: String, d: MutableSet<String>?): MutableSet<String>? =
            read<Set<String>?>(k, d) { file.getStringSet(k, d) }?.toMutableSet()
        override fun getInt(k: String, d: Int): Int = read(k, d) { file.getInt(k, d) }
        override fun getLong(k: String, d: Long): Long = read(k, d) { file.getLong(k, d) }
        override fun getFloat(k: String, d: Float): Float = read(k, d) { file.getFloat(k, d) }
        override fun getBoolean(k: String, d: Boolean): Boolean = read(k, d) { file.getBoolean(k, d) }
        override fun contains(k: String): Boolean = synchronized(lock) { if (pending.containsKey(k)) pending[k] != null else !cleared && file.contains(k) }
        override fun edit(): SharedPreferences.Editor = Edit()
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = file.registerOnSharedPreferenceChangeListener(l)
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = file.unregisterOnSharedPreferenceChangeListener(l)

        private fun take(changes: Map<String, Any?>, clear: Boolean) = synchronized(lock) {
            val stored = file.all
            if (clear) { pending.clear(); cleared = cleared || stored.isNotEmpty() }
            changes.forEach { (k, v) -> pending[k] = v }
            // Back to what the file holds: nothing to write for that key
            if (!cleared) pending.keys.filter { k -> pending[k] == stored[k] }.forEach { pending.remove(it) }
            if ((cleared || pending.isNotEmpty()) && !scheduled) { scheduled = true; main.postDelayed(later, MAX_DELAY_MS) }
        }

        private inner class Edit : SharedPreferences.Editor {
            private val changes = LinkedHashMap<String, Any?>()
            private var clear = false
            override fun putString(k: String, v: String?) = apply { changes[k] = v }
            override fun putStringSet(k: String, v: MutableSet<String>?) = apply { changes[k] = v?.toSet() }
            override fun putInt(k: String, v: Int) = apply { changes[k] = v }
            override fun putLong(k: String, v: Long) = apply { changes[k] = v }
            override fun putFloat(k: String, v: Float) = apply { changes[k] = v }
            override fun putBoolean(k: String, v: Boolean) = apply { changes[k] = v }
            override fun remove(k: String) = apply { changes[k] = null }
            override fun clear() = apply { clear = true }  // as Android: the clear comes before this editor's puts
            /** Kept in memory, written within [MAX_DELAY_MS] (or at the next stop). */
            override fun apply() = take(changes, clear)
            /** Written now, with every change kept before it. */
            // Another thread may write them between the two: nothing left to write is a success too
            override fun commit(): Boolean { take(changes, clear); return nothingToWrite() || flush(sync = true) || nothingToWrite() }
        }
    }
}
