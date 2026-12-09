package app.mg4dash.system

import java.util.concurrent.ConcurrentHashMap

/** One job at a time per key, for the whole process (a download's file, an app's install), whatever screen asks. */
object Jobs {
    private val held = ConcurrentHashMap.newKeySet<String>()

    /** [block] if no job holds [key], null otherwise (another one is running). */
    inline fun <T> exclusive(key: String, block: () -> T): T? = if (!take(key)) null else try { block() } finally { give(key) }

    fun take(key: String): Boolean = held.add(key)
    fun give(key: String) { held.remove(key) }
}
