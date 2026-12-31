package app.mg4dash.energy

import app.mg4dash.system.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The charge history on disk (01/12/2026): one small file per session in MG4Dash's private folder, plus an index of
 * their summaries for the lists, and the session in progress apart, so that it survives a restart of MG4Dash.
 *
 * Everything is kept (Q10), within [MAX_BYTES]: beyond it, the oldest sessions' curves are thinned (one point out
 * of two, their figures untouched), never deleted.
 */
class ChargeStore(private val dir: File) {
    companion object {
        private const val TAG = "ChargeStore"
        /** 10 MB (01/12/2026): about 400 sessions with their whole curves, many more once the oldest are thinned. */
        const val MAX_BYTES = 10L * 1024 * 1024
        /** A curve is never thinned below this many points. */
        const val MIN_POINTS = 60
        private const val INDEX = "index.json"
        private const val CURRENT = "current.json"
    }

    private val lock = Any()
    private var index: MutableList<ChargeSession>? = null

    private fun file(id: Long) = File(dir, "$id.json")

    /** The summaries, the newest first. */
    fun list(): List<ChargeSession> = synchronized(lock) { loadIndex().sortedByDescending { it.start } }

    private fun loadIndex(): MutableList<ChargeSession> {
        index?.let { return it }
        val f = File(dir, INDEX)
        val list = try {
            if (f.exists()) JSONArray(f.readText()).let { a -> (0 until a.length()).map { ChargeSession.fromJson(a.getJSONObject(it)) } }.toMutableList() else null
        } catch (e: Exception) { Log.w(TAG, "index: ${e.message}"); null }
        // No index or a broken one: rebuilt from the sessions' own files
        val l = list ?: rebuild()
        index = l
        return l
    }

    private fun rebuild(): MutableList<ChargeSession> {
        val l = dir.listFiles { f -> f.name.endsWith(".json") && f.name[0].isDigit() }?.mapNotNull { f ->
            try { ChargeSession.fromJson(JSONObject(f.readText())).summary() } catch (e: Exception) { Log.w(TAG, "${f.name}: ${e.message}"); null }
        }.orEmpty().toMutableList()
        if (l.isNotEmpty()) Log.i(TAG, "index rebuilt: ${l.size} sessions")
        writeIndex(l)
        return l
    }

    private fun writeIndex(l: List<ChargeSession>) {
        dir.mkdirs()
        atomic(File(dir, INDEX), JSONArray().apply { l.forEach { put(it.toJson(withPoints = false)) } }.toString())
    }

    private fun atomic(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    /** The whole session, curve included; null when it is gone. */
    fun load(id: Long): ChargeSession? = synchronized(lock) {
        val f = file(id)
        try { if (f.exists()) ChargeSession.fromJson(JSONObject(f.readText())) else null } catch (e: Exception) { Log.w(TAG, "load $id: ${e.message}"); null }
    }

    /** Saves a finished session (or one changed from the history: name, price). */
    fun save(s: ChargeSession) = synchronized(lock) {
        dir.mkdirs()
        atomic(file(s.id), s.copy(open = false).toJson().toString())
        val l = loadIndex()
        l.removeAll { it.id == s.id }
        l += s.copy(open = false).summary()
        writeIndex(l)
        trim()
    }

    /** Changes a saved session: its figures in the index and its file, the curve kept. */
    fun update(id: Long, change: (ChargeSession) -> ChargeSession): ChargeSession? = synchronized(lock) {
        val s = load(id) ?: return null
        change(s).also { save(it) }
    }

    fun delete(id: Long) = synchronized(lock) {
        file(id).delete()
        val l = loadIndex()
        if (l.removeAll { it.id == id }) writeIndex(l)
    }

    fun deleteAll() = synchronized(lock) {
        dir.listFiles { f -> f.name != CURRENT }?.forEach { it.delete() }
        index = mutableListOf()
        writeIndex(emptyList())
    }

    /** Replaces all finished sessions from a settings backup without touching any live session file. */
    fun replaceAllForRestore(sessions: List<ChargeSession>) = synchronized(lock) {
        dir.mkdirs()
        val summaries = mutableListOf<ChargeSession>()
        val keepNames = HashSet<String>().apply { add(CURRENT); add(INDEX) }
        val seen = HashSet<Long>()
        try {
            for (s in sessions) {
                if (s.id <= 0L || !seen.add(s.id)) continue
                val closed = s.copy(open = false)
                val target = file(closed.id)
                atomic(target, closed.toJson().toString())
                keepNames.add(target.name)
                summaries += closed.summary()
            }
            dir.listFiles { f -> f.name !in keepNames }?.forEach { it.delete() }
            index = summaries
            writeIndex(summaries)
            trim()
        } catch (e: Exception) {
            index = null
            throw e
        }
    }

    // ── The session in progress ──

    fun saveCurrent(s: ChargeSession?): Unit = synchronized(lock) {
        val f = File(dir, CURRENT)
        if (s == null) { f.delete(); return }
        dir.mkdirs()
        try { atomic(f, s.copy(open = true).toJson().toString()) } catch (e: Exception) { Log.w(TAG, "current: ${e.message}") }
    }

    fun loadCurrent(): ChargeSession? = synchronized(lock) {
        val f = File(dir, CURRENT)
        try { if (f.exists()) ChargeSession.fromJson(JSONObject(f.readText())) else null } catch (e: Exception) { Log.w(TAG, "current: ${e.message}"); null }
    }

    // ── Size ──

    fun bytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    /** Over [max]: the oldest sessions' curves thinned, one point out of two, until it fits (or nothing is left to thin). */
    internal fun trim(max: Long = MAX_BYTES) {
        var total = bytes()
        if (total <= max) return
        for (s in loadIndex().sortedBy { it.start }) {
            if (total <= max) break
            val full = load(s.id) ?: continue
            if (full.points.size <= MIN_POINTS) continue
            val before = file(s.id).length()
            val thin = full.copy(points = thin(full.points))
            atomic(file(s.id), thin.toJson().toString())
            total += file(s.id).length() - before
            Log.i(TAG, "session ${s.id} thinned to ${thin.points.size} points")
        }
    }

    /** Every other point, keeping the first, the last and those that start or end a gap. */
    internal fun thin(p: List<ChargePoint>): List<ChargePoint> = p.filterIndexed { i, q ->
        i == 0 || i == p.lastIndex || i % 2 == 0 || q.gap || p.getOrNull(i + 1)?.gap == true
    }
}
